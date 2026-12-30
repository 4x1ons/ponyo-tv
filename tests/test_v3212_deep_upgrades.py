"""Tests for v3.2.12 deep upgrades (#1, #2, #5, #6, #9, #11)."""
from __future__ import annotations

import importlib.util
import io
import sqlite3
import time
from datetime import datetime, timedelta, timezone
from pathlib import Path

from ponyo_source_manager.api import direct_parse
from ponyo_source_manager.core import db as sm_db
from ponyo_source_manager.core import initdb
from ponyo_source_manager.probes import drpy_runner

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load_script(name: str):
    path = SCRIPTS_DIR / f"{name}.py"
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_jx_and_refresh_reject_short_direct_mp4_and_kjjsaas(monkeypatch):
    jx = _load_script("jx_parse_server")
    rp = _load_script("refresh_parsers")

    fake_kjjsaas = "https://kjjsaas-sh.oss-cn-shanghai.aliyuncs.com/u/1/fake.mp4"
    assert jx._media_usable(fake_kjjsaas) is False
    assert rp._is_real_media_url(fake_kjjsaas) is False

    class _FakeResp(io.BytesIO):
        def __init__(self, status: int, headers: dict[str, str], body: bytes):
            super().__init__(body)
            self.status = status
            self.headers = headers

        def getcode(self):
            return self.status

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

    monkeypatch.setattr(
        jx.urllib.request,
        "urlopen",
        lambda req, timeout=5: _FakeResp(
            206,
            {"Content-Type": "video/mp4", "Content-Range": "bytes 0-2047/784109"},
            b"\x00\x00\x00\x18ftypmp42" + b"\x00" * 64,
        ),
    )
    # 3.08s placeholder MP4 -> reject
    monkeypatch.setattr(jx, "_probe_direct_duration_s", lambda url, timeout=5.0: 3.08)
    assert jx._probe_direct_media("https://cdn.example.com/placeholder.mp4") is False
    # Unknown duration on small (<5MB) MP4 -> reject
    monkeypatch.setattr(jx, "_probe_direct_duration_s", lambda url, timeout=5.0: None)
    assert jx._probe_direct_media("https://cdn.example.com/small-unknown.mp4") is False
    # Full movie duration >= 180s -> accept
    monkeypatch.setattr(jx, "_probe_direct_duration_s", lambda url, timeout=5.0: 5400.0)
    assert jx._probe_direct_media("https://cdn.example.com/movie.mp4") is True


def test_aggregate_live_content_fingerprint_ignores_bare_timestamp_prefix():
    agg = _load_script("aggregate_live")
    m3u8_a = "#EXTM3U\n#EXTINF:6,\n20260521152145-01-1001.ts\n"
    m3u8_b = "#EXTM3U\n#EXTINF:6,\n20260521152145-01-1001.ts\n"
    fp_a = agg.content_fingerprint(m3u8_a, base_url="http://cdn.example/ch_a/index.m3u8")
    fp_b = agg.content_fingerprint(m3u8_b, base_url="http://cdn.example/ch_b/index.m3u8")
    assert fp_a != "ts:20260521152145-01"
    assert fp_a != fp_b


def test_drpy_runner_empty_search_does_not_trip_route_circuit(tmp_path: Path, monkeypatch):
    db_path = tmp_path / "drpy.db"
    initdb.init_db(str(db_path))
    kw_path = tmp_path / "kw.json"
    kw_path.write_text('["庆余年", "狂飙", "三体"]', encoding="utf-8")

    con = sm_db.connect(db_path)
    for i in range(5):
        con.execute(
            "INSERT INTO raw_source(id, import_batch, origin, site_key, name, type, api, ext, raw_json) "
            "VALUES (?, 'b1', 'https://o.example/sub.json', ?, ?, 3, 'http://127.0.0.1:5757/api/s" + str(i) + "', '', '{}')",
            (i + 1, f"k{i}", f"Source{i}"),
        )
        con.execute("INSERT INTO norm_source(id, raw_id, fingerprint) VALUES (?, ?, ?)", (i + 1, i + 1, f"fp_{i}"))
    con.commit()
    con.close()

    monkeypatch.setenv("PONYO_DRPY_ROUTE_CIRCUIT_FAILS", "2")
    res = drpy_runner.run_batch_test(
        str(db_path),
        str(kw_path),
        runner=lambda *_a, **_kw: {"list": [], "error": "drpy2 search returned an empty list"},
    )
    assert res["tested"] == 5
    assert res["skipped_route_circuit"] == 0
    assert res["circuit_broken_routes"] == []


def test_db_prune_cleans_deny_snapshots_and_findings_immediately(tmp_path: Path):
    db_path = tmp_path / "p.db"
    initdb.init_db(str(db_path))
    con = sm_db.connect(db_path)
    now = datetime.now(timezone.utc).isoformat()
    con.execute("INSERT INTO list_state(fingerprint, state, reason, updated_at) VALUES ('fp_deny', 'deny', 'bad', ?)", (now,))
    con.execute("INSERT INTO list_state(fingerprint, state, reason, updated_at) VALUES ('fp_allow', 'allow', 'ok', ?)", (now,))
    for _ in range(3):
        con.execute("INSERT INTO score_snapshot(fingerprint, total_score, scored_at) VALUES ('fp_deny', 10, ?)", (now,))
        con.execute("INSERT INTO score_snapshot(fingerprint, total_score, scored_at) VALUES ('fp_allow', 90, ?)", (now,))
        con.execute(
            "INSERT INTO security_finding(fingerprint, target_url, asset_type, rule_id, severity, evidence, scanned_at) "
            "VALUES ('fp_deny', 'https://u.example/a', 'json', 'r1', 'low', 'e', ?)",
            (now,),
        )
    con.commit()

    deleted = sm_db.prune_old_history(con, retention_days=14)
    assert deleted.get("score_snapshot", 0) == 2
    assert deleted.get("security_finding", 0) == 2
    assert con.execute("SELECT COUNT(*) FROM score_snapshot WHERE fingerprint='fp_deny'").fetchone()[0] == 1
    assert con.execute("SELECT COUNT(*) FROM score_snapshot WHERE fingerprint='fp_allow'").fetchone()[0] == 3
    con.close()


def test_direct_parse_cache_evicts_oldest_without_full_clear():
    direct_parse._DIRECT_RESOLVE_CACHE.clear()
    base = time.monotonic()
    for i in range(256):
        direct_parse._DIRECT_RESOLVE_CACHE[f"k{i}"] = (base + 100.0 + i, {"url": f"u{i}"})
    direct_parse._store_direct_cache("new_key", {"url": "u_new"})
    assert "new_key" in direct_parse._DIRECT_RESOLVE_CACHE
    assert len(direct_parse._DIRECT_RESOLVE_CACHE) == 220
    assert "k0" not in direct_parse._DIRECT_RESOLVE_CACHE
    assert "k255" in direct_parse._DIRECT_RESOLVE_CACHE
