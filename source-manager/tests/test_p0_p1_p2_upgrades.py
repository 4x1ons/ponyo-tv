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
