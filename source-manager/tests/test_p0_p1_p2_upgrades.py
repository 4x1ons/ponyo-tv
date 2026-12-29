# -*- coding: utf-8 -*-
"""Regression tests for P0/P1/P2 server upgrades."""

from __future__ import annotations

import importlib.util
import io
import json
import sqlite3
import zipfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

from ponyo_source_manager.publishing import children_aggregate as ca

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"


def _load_script(name: str):
    path = SCRIPTS_DIR / f"{name}.py"
    spec = importlib.util.spec_from_file_location(f"_test_p012_{name}", path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def _make_jar(dex_payload: bytes) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("classes.dex", dex_payload)
    return buf.getvalue()


def test_audit_type3_sources_helpers():
    mod = _load_script("audit_type3_sources")
    clean_jar = _make_jar(b"Lcom/github/catvod/spider/PanWebShare;")
    assert mod.is_dangerous_jar_bytes(clean_jar) == (False, False, False)
    assert mod.jar_has_spider_class(clean_jar, "PanWebShare") is True
    assert mod.jar_has_spider_class(clean_jar, "Missing") is False

    danger_jar = _make_jar(
        b"Lcom/github/catvod/spider/Init;Landroid/os/Process;killProcess"
    )
    assert mod.is_dangerous_jar_bytes(danger_jar) == (True, True, False)

    assert mod.is_bad_target_page(403, b"x" * 500) == "HTTP_403"
    assert mod.is_bad_target_page(200, b"tiny") == "TINY_4B"
    assert mod.is_bad_target_page(200, ("<html>人机验证" + "a" * 300).encode("utf-8")) == "BAD_PAGE:人机验证"
    assert mod.is_bad_target_page(200, ("<html>正常影视站" + "x" * 400).encode("utf-8")) is None


def test_auto_blocked_keys_loading_and_protection(tmp_path: Path):
    gts = _load_script("generate_temp_subscription")
    data_dir = tmp_path / "data"
    data_dir.mkdir(parents=True)
    block_file = data_dir / "type3-auto-block.json"

    # Fresh blocklist protects rescued 4K keys
    now_iso = datetime.now(timezone.utc).isoformat()
    block_file.write_text(
        json.dumps({"generated_at": now_iso, "blocked_keys": ["bad_a", "快映", "指南"]}, ensure_ascii=False),
        encoding="utf-8",
    )
    loaded = gts._load_auto_blocked_keys(tmp_path)
    assert loaded == {"bad_a"}

    # Stale blocklist is ignored
    old_iso = (datetime.now(timezone.utc) - timedelta(days=10)).isoformat()
    block_file.write_text(
        json.dumps({"generated_at": old_iso, "blocked_keys": ["bad_a"]}, ensure_ascii=False),
        encoding="utf-8",
    )
    assert gts._load_auto_blocked_keys(tmp_path) == set()

    # _sanitize_and_filter_sites respects extra_blocked_keys
    sites = [
        {"key": "bad_a", "name": "坏站", "type": 3, "api": "csp_XBPQ"},
        {"key": "ok_a", "name": "好站", "type": 3, "api": "csp_XBPQ"},
    ]
    kept, _, dropped = gts._sanitize_and_filter_sites(sites, {"XBPQ"}, extra_blocked_keys={"bad_a"})
    assert [s["key"] for s in kept] == ["ok_a"]
    assert len(dropped) == 1


def test_daily_health_summary_jar_expiry_alert(tmp_path: Path):
    dhs = _load_script("daily_health_summary")
    db = tmp_path / "h.db"
    con = sqlite3.connect(db)
    con.execute("CREATE TABLE raw_source (id INT)")
    con.execute("CREATE TABLE list_state (fingerprint TEXT, state TEXT)")
    con.execute("CREATE TABLE score_snapshot (fingerprint TEXT, hard_pass INT, scored_at TEXT)")
    con.execute(
        "CREATE TABLE dependency_asset_approval "
        "(content_sha256 TEXT, asset_type TEXT, status TEXT, expires_at TEXT)"
    )
    soon = (datetime.now(timezone.utc) + timedelta(days=5)).isoformat()
    expired = (datetime.now(timezone.utc) - timedelta(days=2)).isoformat()
    far = (datetime.now(timezone.utc) + timedelta(days=90)).isoformat()
    con.executemany("INSERT INTO raw_source VALUES(?)", [(1,), (2,)])
    con.executemany("INSERT INTO list_state VALUES(?,?)", [("a", "allow"), ("b", "candidate")])
    con.executemany("INSERT INTO score_snapshot VALUES(?,?,?)", [("a", 1, soon), ("b", 1, soon)])
    con.executemany(
        "INSERT INTO dependency_asset_approval VALUES(?,?,?,?)",
        [
            ("1" * 64, "jar", "approved", soon),
            ("2" * 64, "jar", "approved", expired),
            ("3" * 64, "jar", "approved", far),
        ],
    )
    con.commit()
    con.close()

    summary = dhs.build_health_summary(db)
    assert summary["funnel"]["candidate_hard_pass"] == 1
    assert summary["jar_approvals"]["active"] == 2
    assert summary["jar_approvals"]["expired_count"] == 1
    assert len(summary["jar_approvals"]["expiring_soon"]) == 1

    alerts = []
    issues = dhs.check_health_alerts(
        summary,
        min_allow=1,
        max_disk_pct=100.0,
        disk_path=tmp_path,
        alert_fn=lambda t, b, level="warning": alerts.append((t, b, level)),
    )
    assert any("14天内过期" in i for i in issues)
    assert len(alerts) == 1


def test_refresh_parsers_skips_ad_parser():
    rp = _load_script("refresh_parsers")
    assert rp._is_ad_parser("广告", "https://example.com/?url=") is True
    assert rp._is_ad_parser("正常解析", "https://yparse.ik9.cc/index.php?url=") is True
    assert rp._is_ad_parser("七七", "https://jx.77flv.cc/?url=") is False


def test_children_extra_sources_and_markers():
    fps = {s["fingerprint"] for s in ca.EXTRA_MACCMS_KIDS_SOURCES}
    assert "maccms:api.guangsuapi.com" in fps
    assert "maccms:apibfzy.com" in fps
    assert ca._class_mode("动漫电影") == "whitelist"
    assert ca._class_mode("中国动漫") == "whitelist"
    assert ca.is_children_title("恐龙大冒险") is True
    assert ca.is_children_title("神奇校车第一季") is True


def test_promote_demote_blocks_dead_hosts_and_consecutive_type3_policy(tmp_path: Path):
    from ponyo_source_manager.core.initdb import init_db
    from ponyo_source_manager.core.source_filters import is_blocked_or_dead_api
    from ponyo_source_manager.scoring import promote_demote as pd

    assert is_blocked_or_dead_api("https://www.hongniuzy2.com/api.php/provide/vod/") is True
    assert is_blocked_or_dead_api("https://demo.sg2.agentos-app.run/api.php/provide/vod/") is True
    assert is_blocked_or_dead_api("http://rise.eu.org/api.php/provide/vod/") is True
    assert is_blocked_or_dead_api("https://bfzyapi.com/api.php/provide/vod/") is False

    db = tmp_path / "pd.db"
    init_db(str(db))
    con = sqlite3.connect(str(db))
    con.execute(
        "INSERT INTO raw_source(id,import_batch,origin,site_key,name,type,api,ext,raw_json) "
        "VALUES(1,'b','o','hn','红牛',1,'https://www.hongniuzy2.com/api.php/provide/vod/','','{}')"
    )
    con.execute("INSERT INTO norm_source(raw_id,fingerprint,required_urls) VALUES(1,'fp-hn','[]')")
    con.execute("INSERT INTO list_state(fingerprint,state,reason,updated_at) VALUES('fp-hn','candidate','','2026-12-01')")
    con.commit()
    ev_p = pd.evaluate_promotion(con, "fp-hn")
    assert ev_p["action"] == "hold"
    con.execute("UPDATE list_state SET state='allow' WHERE fingerprint='fp-hn'")
    con.commit()
    ev_d = pd.evaluate_demotion(con, "fp-hn")
    assert ev_d["action"] == "demote" and ev_d["target_state"] == "deny"
    con.close()

    # Consecutive block policy
    aud = _load_script("audit_type3_sources")
    issues = [
        {"key": "hard_site", "reasons": ["jar_fetch:HTTP_404"]},
        {"key": "flaky_site", "reasons": ["ext_err:<urlopen error _ssl.c:999>"]},
    ]
    b1, s1 = aud.apply_consecutive_block_policy(issues, {})
    assert b1 == ["hard_site"]
    assert s1["flaky_site"] == 1
    b2, s2 = aud.apply_consecutive_block_policy(issues, s1)
    assert b2 == ["flaky_site", "hard_site"]
    assert s2["flaky_site"] == 2
    b3, s3 = aud.apply_consecutive_block_policy([], s2)
    assert b3 == [] and s3 == {}

    gts = _load_script("generate_temp_subscription")
    assert gts._is_dead_maccms_api("http://rise.eu.org/api.php/provide/vod/") is True
    assert "gao_drpy_js_B站影视" in gts.BLOCKED_KEYS
    assert "gao_drpy_js_落攻阁影视" in gts.BLOCKED_KEYS

    jx_text = (SCRIPTS_DIR / "jx_parse_server.py").read_text(encoding="utf-8")
    assert '@app.get("/health")' in jx_text


def test_generate_temp_subscription_dedups_before_truncating_pool():
    gts_text = (SCRIPTS_DIR / "generate_temp_subscription.py").read_text(encoding="utf-8")
    assert "_load_sites(con, max(args.limit * 12, 1200))" in gts_text
    dedup_pos = gts_text.index("vod_sites = _apply_site_dedup(vod_sites)")
    pre_adult_pos = gts_text.index("vod_sites, _pre_adult_dropped = _gs._filter_adult_sites(")
    slice_pos = gts_text.index("vod_sites = vod_sites[: args.limit * 2]")
    assert dedup_pos < pre_adult_pos < slice_pos

    gts = _load_script("generate_temp_subscription")
    dup_sites = [
        {"key": f"dup_{i}", "name": f"重复{i}", "type": 1, "api": "https://mirror.example.com/api.php/provide/vod/"}
        for i in range(30)
    ]
    unique_sites = [
        {"key": f"uniq_{i}", "name": f"唯一{i}", "type": 1, "api": f"https://site{i}.example.com/api.php/provide/vod/"}
        for i in range(5)
    ]
    deduped = gts._apply_site_dedup(dup_sites + unique_sites)
    assert len(deduped) == 6


def test_v325_server_hardening_guards(tmp_path: Path):
    import json
    from ponyo_source_manager.core.source_filters import is_adult_source, is_blocked_or_dead_api
    from ponyo_source_manager.api.children import clean_epg_program_title, normalize_epg_channel_name

    # Adult leak & unified blocklist
    assert is_adult_source("黄AV资源", "https://www.pgxdy.com/api/json.php") is True
    assert is_blocked_or_dead_api("https://www.pgxdy.com/api/json.php") is True
    assert is_blocked_or_dead_api("https://www.xxibaozyw.com/api.php/provide/vod/at/xml/") is True
    assert is_adult_source("WebDAV网盘", "https://dav.example.com/dav") is False

    # EPG proxy helpers
    assert clean_epg_program_title("新闻联播 --免费使用") == "新闻联播"
    assert normalize_epg_channel_name("CCTV5P") == "CCTV5+"
    assert normalize_epg_channel_name("湖南卫视 高清") == "湖南卫视"

    # daily_publish circuit breaker
    dp = _load_script("daily_publish")
    prev = tmp_path / "prev.json"
    prev.write_text(json.dumps({"sites": [{"key": f"s{i}"} for i in range(80)]}), encoding="utf-8")
    try:
        dp.validate_publish_safety({"sites": [{"key": f"s{i}"} for i in range(23)]}, prev)
        assert False, "expected circuit breaker"
    except RuntimeError:
        pass
    dp.validate_publish_safety({"sites": [{"key": f"s{i}"} for i in range(70)]}, prev)

    # type3 cooldown anti-oscillation
    aud = _load_script("audit_type3_sources")
    b1, until1 = aud.merge_blocked_with_cooldown(["site_x"], {}, now_iso="2026-12-29T00:00:00+00:00", cooldown_days=7)
    assert b1 == ["site_x"]
    # Day 2: site_x disappeared from ponyo.json so newly_blocked=[]
    b2, _ = aud.merge_blocked_with_cooldown([], until1, now_iso="2026-12-30T00:00:00+00:00", cooldown_days=7)
    assert b2 == ["site_x"]
    # Day 9: cooldown expired
    b3, _ = aud.merge_blocked_with_cooldown([], until1, now_iso="2027-01-08T00:00:00+00:00", cooldown_days=7)
    assert b3 == []

    # aggregate_live hostname diversity
    agg = _load_script("aggregate_live")
    routes = [
        {"url": "http://h1.example.com/1.m3u8"},
        {"url": "http://h1.example.com/2.m3u8"},
        {"url": "http://h2.example.com/1.m3u8"},
        {"url": "http://h3.example.com/1.m3u8"},
    ]
    picked = agg.pick_diverse_routes(routes, max_keep=3)
    assert [r["url"] for r in picked] == [
        "http://h1.example.com/1.m3u8",
        "http://h2.example.com/1.m3u8",
        "http://h3.example.com/1.m3u8",
    ]

    # maccms_collector fast-fail contains "search"
    mc_text = (
        Path(__file__).resolve().parents[1] / "src" / "ponyo_source_manager" / "discovery" / "maccms_collector.py"
    ).read_text(encoding="utf-8")
    assert '"search",' in mc_text
