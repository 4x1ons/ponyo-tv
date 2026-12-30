"""Tests for v3.2.11 deep upgrades across source-manager (#1, #2, #6-#12)."""
from __future__ import annotations

import base64
import importlib.util
import json
import sqlite3
from datetime import datetime, timedelta, timezone
from pathlib import Path

from ponyo_source_manager.core import db as sm_db
from ponyo_source_manager.core import initdb
from ponyo_source_manager.probes import drpy_runner, http_spider_probe, live, live_registry, playback
from ponyo_source_manager.scheduler import generate_crontab
from ponyo_source_manager.scoring import promote_demote

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load_script(name: str):
    path = SCRIPTS_DIR / f"{name}.py"
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_promote_demote_daily_count_ignores_candidate_deny_cleanup(tmp_path: Path):
    con = sm_db.connect(tmp_path / "p.db")
    con.execute(
        "CREATE TABLE promotion_log ("
        "id INTEGER PRIMARY KEY, fingerprint TEXT, action TEXT, "
        "old_state TEXT, new_state TEXT, reason TEXT, acted_at TEXT)"
    )
    now = datetime.now(timezone.utc).isoformat()
    con.executemany(
        "INSERT INTO promotion_log(fingerprint,action,old_state,new_state,reason,acted_at) "
        "VALUES (?,?,?,?,?,?)",
        [
            ("c1", "demote", "candidate", "deny", "blocked_or_dead_host", now),
            ("c2", "demote", "candidate", "deny", "blocked_or_dead_host", now),
            ("a1", "promote", "candidate", "allow", "ok", now),
            ("a2", "demote", "allow", "deny", "failed", now),
        ],
    )
    con.commit()
    today = now[:10]
    assert promote_demote.get_daily_change_count(con, today) == 2
    con.close()


def test_live_registry_probation_and_bulk_banned_set(tmp_path: Path):
    reg = live_registry.LiveRegistry(tmp_path / "live.db")
    # Default behavior preserved: first fail -> dead
    assert reg.record_route_fail("CCTV1", "http://d1.example/a.m3u8", source_key="s1") == "dead"
    # Opt-in probation: first fail -> grace, subsequent fails -> dead
    assert (
        reg.record_route_fail(
            "上海纪实人文",
            "http://p1.example/a.m3u8",
            source_key="s1",
            max_consec_fails=3,
            allow_probation=True,
        )
        == "grace"
    )
    assert (
        reg.record_route_fail(
            "上海纪实人文",
            "http://p1.example/a.m3u8",
            source_key="s1",
            max_consec_fails=3,
            allow_probation=True,
        )
        == "dead"
    )
    reg.ban_route("CCTV1", "http://b1.example/b.m3u8", "mismatch")
    blocked = reg.get_banned_or_dead_urls("CCTV1")
    assert "http://d1.example/a.m3u8" in blocked
    assert "http://b1.example/b.m3u8" in blocked


def test_live_aliases_and_chaoqing_strip_and_official_hosts():
    assert live._normalize_channel_name("鳳凰衛視香港") == "凤凰香港"
    assert live._normalize_channel_name("CQTV纪实") == "重庆纪实"
    assert live._normalize_channel_name("SMG纪实") == "上海纪实人文"
    assert live._normalize_channel_name("东方纪实人文") == "上海纪实人文"
    assert live._normalize_channel_name("广东卫视超清") == "广东卫视"

    agg = _load_script("aggregate_live")
    for host in ("fengshows.cn", "hebtv.com", "hljtv.com", "cctv.cn", "voc.com.cn"):
        assert host in agg.TRUSTED_HOSTS


def test_playback_fetch_direct_sample_accepts_retries_and_fallback(monkeypatch):
    calls = []

    def legacy_mock(url, headers):
        calls.append(url)
        return {"data": b"ID3...", "content_type": "audio/mpeg", "final_url": url}

    monkeypatch.setattr(playback, "fetch_direct_sample", legacy_mock)
    res = playback.verify_playback("https://cdn.example/test.mp3", timeout=3.0, retries=1)
    assert res["success"] == 1
    assert calls == ["https://cdn.example/test.mp3"]


def test_drpy_runner_evidence_includes_quality_fields():
    ev = json.loads(
        drpy_runner._evidence_json(
            {
                "first_frame_ms": 420,
                "ad_suspected": False,
                "discontinuity_count": 2,
                "latency_ms": 800,
            }
        )
    )
    assert ev["first_frame_ms"] == 420
    assert ev["ad_suspected"] is False
    assert ev["discontinuity_count"] == 2


def test_http_spider_probe_marks_via_playback_when_no_duration_and_emits_chain(tmp_path: Path, monkeypatch):
    db_path = tmp_path / "hs.db"
    initdb.init_db(str(db_path))
    con = sm_db.connect(db_path)
    con.execute(
        "INSERT INTO raw_source(id, import_batch, origin, site_key, name, type, api, ext, raw_json) "
        "VALUES (1, 'b1', 'https://o.example/sub.json', 'k1', 'TestApp', 3, 'csp_AppYsV2', 'https://app.example/api.php/app/', '{}')"
    )
    con.execute(
        "INSERT INTO norm_source(id, raw_id, fingerprint) VALUES (1, 1, 'fp_app')"
    )
    con.commit()
    con.close()

    monkeypatch.setattr(
        http_spider_probe,
        "probe_app_ys",
        lambda *_a, **_kw: {
            "success": 1,
            "keyword": "斗罗大陆",
            "latency_ms": 500,
            "playback": {
                "success": 1,
                "final_url": "https://cdn.example/1.m3u8",
                "video_width": 1920,
                "video_height": 1080,
                "throughput_kbps": 2000,
                "ffprobe_valid": 1,
                "hls_duration_s": None,
            },
        },
    )
    http_spider_probe.run_http_spider_probe(db_path, limit=5)

    con = sqlite3.connect(str(db_path))
    mp = con.execute("SELECT error, ffprobe_success FROM media_probe WHERE fingerprint='fp_app'").fetchone()
    types = {
        r[0]
        for r in con.execute(
            "SELECT test_type FROM drpy_test_result WHERE fingerprint='fp_app' AND success=1"
        ).fetchall()
    }
    con.close()
    assert mp == ("via_playback_http_spider", 0)
    assert {"playback", "search", "detail", "episode"}.issubset(types)


def test_db_prune_extra_tables_and_scheduler_maintenance_crontab(tmp_path: Path):
    db_path = tmp_path / "m.db"
    initdb.init_db(str(db_path))
    con = sm_db.connect(db_path)
    old_ts = (datetime.now(timezone.utc) - timedelta(days=45)).isoformat()
    fresh_ts = datetime.now(timezone.utc).isoformat()
    con.execute(
        "INSERT INTO promotion_log(fingerprint,action,old_state,new_state,reason,acted_at) "
        "VALUES ('old','demote','candidate','deny','r',?)",
        (old_ts,),
    )
    con.execute(
        "INSERT INTO promotion_log(fingerprint,action,old_state,new_state,reason,acted_at) "
        "VALUES ('new','promote','candidate','allow','r',?)",
        (fresh_ts,),
    )
    con.execute(
        "INSERT INTO health_snapshot(site_key,verdict,urls,captured_at) VALUES ('s_old','bad','[]',?)",
        (old_ts,),
    )
    con.commit()
    deleted = sm_db.prune_old_history(con, retention_days=14)
    assert deleted.get("promotion_log", 0) == 1
    assert deleted.get("health_snapshot", 0) == 1
    remaining = con.execute("SELECT fingerprint FROM promotion_log").fetchall()
    assert [r[0] for r in remaining] == ["new"]
    con.close()

    cron = generate_crontab("/opt/ponyo-source-manager/data/sources.db", python="/usr/bin/python3")
    assert "--phase maintenance" in cron


def test_force_blocked_keys_bypass_protected_whitelist(tmp_path: Path):
    gts = _load_script("generate_temp_subscription")
    data_dir = tmp_path / "data"
    data_dir.mkdir()
    (data_dir / "type3-auto-block.json").write_text(
        json.dumps(
            {
                "generated_at": datetime.now(timezone.utc).isoformat(),
                "blocked_keys": ["快映", "普通死源"],
                "force_blocked_keys": ["快映"],
            },
            ensure_ascii=False,
        ),
        encoding="utf-8",
    )
    blocked = gts._load_auto_blocked_keys(tmp_path)
    assert "普通死源" in blocked
    assert "快映" in blocked


def test_jx_parse_server_private_url_guard_and_drain_state():
    jx = _load_script("jx_parse_server")
    assert jx._is_private_or_local_url("http://127.0.0.1:8001/healthz") is True
    assert jx._is_private_or_local_url("http://169.254.169.254/latest/meta-data/") is True
    assert jx._is_private_or_local_url("http://10.0.0.1/secret") is True
    assert jx._is_private_or_local_url("http://172.19.0.1:8001/") is True
    assert jx._is_private_or_local_url("https://v.qq.com/x/cover/abc.html") is False
    assert hasattr(jx, "_browser_draining")


def test_children_episode_token_matches_drpys_contract():
    raw = {"flag": "儿童专线", "play": "ep-123"}
    encoded = base64.urlsafe_b64encode(
        json.dumps(raw, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    ).rstrip(b"=").decode("ascii")
    padded = encoded + "=" * (-len(encoded) % 4)
    decoded = json.loads(base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8"))
    assert decoded == raw
