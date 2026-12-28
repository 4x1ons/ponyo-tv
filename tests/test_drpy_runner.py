#!/usr/bin/env python3
import json
import sqlite3
import pytest
from ponyo_source_manager.probes.drpy_runner import run_drpy_search, run_drpy_detail, run_drpy_episode, run_drpy_playurl, run_full_chain, save_results, select_rule_path


def mock_runner(rule, action, params):
    if action == "search":
        return {"list": [{"id": "123", "vod_name": "测试影片"}]}
    elif action == "detail":
        return {"title": "测试影片", "vod_id": "123"}
    elif action == "episode":
        return {"list": [{"url": "http://example.com/play/1.m3u8"}]}
    elif action == "play":
        return {"url": "http://example.com/stream/1.m3u8"}
    return {}


def test_drpy_full_chain(monkeypatch):
    from ponyo_source_manager.probes import playback
    from ponyo_source_manager.probes import media_quality
    monkeypatch.setattr(playback, "verify_playback", lambda u, **k: {"success": 1, "m3u8_ok": 1, "segments_total": 1, "segments_checked": 1, "latency_ms": 100, "error": None})
    monkeypatch.setattr(media_quality, "probe_and_save", lambda fp, u, **k: {"success": 1})
    results = run_full_chain("rule.js", "测试", runner=mock_runner)
    assert len(results) == 5
    assert all(r["success"] == 1 for r in results)


def test_ffprobe_decoupled_from_playback(monkeypatch):
    """有可播地址时 ffprobe 应执行，即使真实播放验证失败（解耦）。"""
    from ponyo_source_manager.probes import playback
    from ponyo_source_manager.probes import media_quality
    monkeypatch.setattr(
        playback, "verify_playback",
        lambda u, **k: {"success": 0, "error": "non-media payload", "m3u8_ok": 0},
    )
    calls = []
    monkeypatch.setattr(
        media_quality, "probe_and_save",
        lambda *a, **k: calls.append(a) or {"success": 1, "ffprobe_success": 1},
    )
    results = run_full_chain(
        "rule.js", "测试", db_path=":memory:", fp="fp1", runner=mock_runner
    )
    test_types = [r["test_type"] for r in results]
    assert "ffprobe" in test_types, "有可播地址时 ffprobe 应执行，即使 playback 失败"
    assert "playback" in test_types
    assert calls, "probe_and_save 应被调用"

def test_save_results(tmp_path, monkeypatch):
    from ponyo_source_manager.probes import playback
    from ponyo_source_manager.probes import media_quality
    monkeypatch.setattr(playback, "verify_playback", lambda u, **k: {"success": 1, "m3u8_ok": 1, "segments_total": 1, "segments_checked": 1, "latency_ms": 100, "error": None})
    monkeypatch.setattr(media_quality, "probe_and_save", lambda fp, u, **k: {"success": 1})
    db_path = tmp_path / "test.db"
    con = sqlite3.connect(str(db_path))
    con.execute("""
        CREATE TABLE drpy_test_result (
            id INTEGER PRIMARY KEY, fingerprint TEXT, test_type TEXT,
            keyword TEXT, success INT, result_count INT, latency_ms INT,
            error TEXT, tested_at TEXT
        )
    """)
    con.commit()
    con.close()

    chain = run_full_chain("rule.js", "测试", runner=mock_runner)
    count = save_results(db_path, "fp_drpy", chain, now="2026-07-25T10:00:00Z")
    assert count == 5

    con = sqlite3.connect(str(db_path))
    rows = con.execute("SELECT test_type FROM drpy_test_result WHERE fingerprint='fp_drpy'").fetchall()
    con.close()
    assert len(rows) == 5


def test_production_runner_rejects_placeholder_response(monkeypatch):
    from types import SimpleNamespace
    from ponyo_source_manager.probes import drpy_runner

    monkeypatch.setattr(
        drpy_runner.subprocess,
        "run",
        lambda *a, **k: SimpleNamespace(
            returncode=0,
            stdout='{"url":"http://example.com/mock.m3u8"}',
            stderr="",
        ),
    )
    result = drpy_runner._run_drpy("rule.js", "play", {"flag": "x"})
    assert result["success"] is False
    assert "placeholder" in result["error"]


def test_node_bridge_requires_real_adapter():
    from pathlib import Path

    bridge = Path(__file__).resolve().parents[1] / "drpy2" / "index.js"
    text = bridge.read_text(encoding="utf-8")
    assert "DRPY2_ADAPTER" in text
    assert "example.com/mock.m3u8" not in text


def test_select_rule_path_uses_resolved_drpy2_ext():
    assert select_rule_path(
        "./libs/drpy2.min.js",
        "./js/儿童.js",
        "https://raw.example/box/config/main.json",
    ) == "https://raw.example/box/config/js/儿童.js"


def test_select_rule_path_keeps_drpys_endpoint():
    endpoint = "http://127.0.0.1:5757/api/影视?pwd=secret"
    assert select_rule_path(endpoint, "./unused.js", endpoint) == endpoint


def test_backoff_marks_search_ok_with_failed_playback_as_failed(tmp_path):
    """连续 3 轮出现 search=1 但 playback=0/ffprobe=0 时，必须进入退避集合。"""
    import sqlite3
    from datetime import datetime, timezone
    from ponyo_source_manager.probes.drpy_runner import _backoff_fingerprints

    db = tmp_path / "drpy.db"
    now = datetime.now(timezone.utc).isoformat()
    con = sqlite3.connect(str(db))
    con.execute(
        "CREATE TABLE drpy_test_result ("
        "id INTEGER PRIMARY KEY AUTOINCREMENT, fingerprint TEXT, test_type TEXT, "
        "keyword TEXT, success INT, result_count INT, latency_ms INT, error TEXT, "
        "tested_at TEXT, failure_stage TEXT, run_id TEXT, adapter_version TEXT, evidence_json TEXT)"
    )
    for run_id in ("r1", "r2", "r3"):
        con.execute(
            "INSERT INTO drpy_test_result (fingerprint,test_type,success,tested_at,run_id) VALUES (?,?,?,?,?)",
            ("fp_bad_pb", "search", 1, now, run_id),
        )
        con.execute(
            "INSERT INTO drpy_test_result (fingerprint,test_type,success,tested_at,run_id) VALUES (?,?,?,?,?)",
            ("fp_bad_pb", "playback", 0, now, run_id),
        )
        # 端到端通过（playback=1 且 ffprobe=1）不应进入退避
        con.execute(
            "INSERT INTO drpy_test_result (fingerprint,test_type,success,tested_at,run_id) VALUES (?,?,?,?,?)",
            ("fp_good", "search", 1, now, run_id),
        )
        con.execute(
            "INSERT INTO drpy_test_result (fingerprint,test_type,success,tested_at,run_id) VALUES (?,?,?,?,?)",
            ("fp_good", "playback", 1, now, run_id),
        )
        con.execute(
            "INSERT INTO drpy_test_result (fingerprint,test_type,success,tested_at,run_id) VALUES (?,?,?,?,?)",
            ("fp_good", "ffprobe", 1, now, run_id),
        )
    con.commit()
    con.close()

    backed_off = _backoff_fingerprints(db, min_fails=3, hours=72)
    assert "fp_bad_pb" in backed_off
    assert "fp_good" not in backed_off


def test_batch_route_circuit_breaker_skips_dead_route(tmp_path, monkeypatch):
    import sqlite3
    from ponyo_source_manager.probes import drpy_runner

    db = tmp_path / "drpy_cb.db"
    con = sqlite3.connect(str(db))
    con.execute("CREATE TABLE raw_source (id INT, origin TEXT, site_key TEXT, name TEXT, type INT, api TEXT, ext TEXT, raw_json TEXT)")
    con.execute("CREATE TABLE norm_source (raw_id INT, fingerprint TEXT)")
    con.execute("CREATE TABLE list_state (fingerprint TEXT, state TEXT)")
    con.execute(
        "CREATE TABLE drpy_test_result ("
        "id INTEGER PRIMARY KEY AUTOINCREMENT, fingerprint TEXT, test_type TEXT, "
        "keyword TEXT, success INT, result_count INT, latency_ms INT, error TEXT, "
        "tested_at TEXT, failure_stage TEXT, run_id TEXT, adapter_version TEXT, evidence_json TEXT)"
    )
    for i in range(1, 6):
        con.execute(
            "INSERT INTO raw_source VALUES (?,?,?,?,?,?,?,?)",
            (i, "http://127.0.0.1:5757/config/1", f"k{i}", f"源{i}", 3, f"http://127.0.0.1:5757/api/s{i}", "", "{}"),
        )
        con.execute("INSERT INTO norm_source VALUES (?,?)", (i, f"fp{i}"))
        con.execute("INSERT INTO list_state VALUES (?,?)", (f"fp{i}", "candidate"))
    con.commit()
    con.close()

    kw_file = tmp_path / "kw.json"
    kw_file.write_text(json.dumps({"profiles": {"general": ["庆余年", "流浪地球", "熊出没"]}}), encoding="utf-8")

    monkeypatch.setenv("PONYO_DRPY_ROUTE_CIRCUIT_FAILS", "2")
    monkeypatch.setattr(drpy_runner, "_backoff_fingerprints", lambda *_a, **_k: set())
    calls = []

    def always_fail(rule, action, params):
        calls.append(rule)
        return {"error": "ECONNRESET"}

    summary = drpy_runner.run_batch_test(db, kw_file, runner=always_fail)
    assert summary["tested"] == 2
    assert summary["passed"] == 0
    assert summary["failed"] == 2
    assert summary["skipped_route_circuit"] == 3
    assert summary["circuit_broken_routes"] == [drpy_runner.DRPY_EXECUTION_ROUTE]
    assert len(calls) == 6
