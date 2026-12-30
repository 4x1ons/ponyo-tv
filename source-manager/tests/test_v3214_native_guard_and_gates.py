#!/usr/bin/env python3
"""Tests for v3.2.14 native Guard JAR blocking, type=1 category gate, content filter, and report cleanup."""

from __future__ import annotations

import importlib.util
import io
import os
import struct
import time
import zipfile
from pathlib import Path

from ponyo_source_manager.core import db as core_db
from ponyo_source_manager.core import source_filters

_SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load(name: str):
    spec = importlib.util.spec_from_file_location(name, _SCRIPTS_DIR / f"{name}.py")
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


_AUDIT = _load("audit_type3_sources")
_GEN = _load("generate_temp_subscription")


def _wrap_dex_jar(marker: bytes) -> bytes:
    buf = bytearray(0x80)
    buf[0:8] = b"dex\n035\x00"
    buf.extend(marker)
    bio = io.BytesIO()
    with zipfile.ZipFile(bio, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("classes.dex", bytes(buf))
    return bio.getvalue()


def test_audit_detects_native_guard_jars():
    dex_native = _wrap_dex_jar(b"Lcom/github/catvod/spider/DexNative;")
    base_guard = _wrap_dex_jar(b"Lcom/github/catvod/spider/BaseSpiderGuard;")
    normal_jar = _wrap_dex_jar(b"Lcom/github/catvod/spider/NormalSpider;")

    assert _AUDIT.is_native_guard_jar_bytes(dex_native) is True
    assert _AUDIT.is_native_guard_jar_bytes(base_guard) is True
    assert _AUDIT.is_native_guard_jar_bytes(normal_jar) is False


def test_audit_subscription_blocks_native_guard_even_if_rescued():
    guard_jar = _wrap_dex_jar(b"Lcom/github/catvod/spider/DexNative;")

    def fake_fetch(url, timeout=8):
        if url.endswith(".jar"):
            return 200, "application/java-archive", guard_jar
        return 200, "text/html", b"x" * 300

    sub = {
        "spider": "https://api.ponyo.fun/assets/jar/spider.jar",
        "sites": [
            {
                "key": "WexAiWenCai",
                "name": "[王二小] 文才-秒播",
                "type": 3,
                "api": "csp_WexAiWenCaiGuard",
                "jar": "https://api.ponyo.fun/assets/jar/5284ad.jar",
            }
        ],
    }
    report = _AUDIT.audit_subscription(sub, main_jar_bytes=b"", fetch_fn=fake_fetch)
    assert report["blocked_keys"] == ["WexAiWenCai"]
    assert "native_guard_dexnative" in report["issues"][0]["reasons"]

    newly_blocked, _ = _AUDIT.apply_consecutive_block_policy(report["issues"], {})
    assert newly_blocked == ["WexAiWenCai"]


def test_generate_temp_subscription_drops_external_guard_jars():
    sites = [
        {
            "key": "WexAiWenCai",
            "name": "[王二小] 文才-秒播",
            "type": 3,
            "api": "csp_WexAiWenCaiGuard",
            "jar": "https://api.ponyo.fun/assets/jar/5284ad.jar",
        },
        {
            "key": "cms_ok",
            "name": "正常源",
            "type": 1,
            "api": "https://example.com/api.php/provide/vod/",
        },
    ]
    kept, _rescued, dropped = _GEN._sanitize_and_filter_sites(sites, set())
    assert [s["key"] for s in kept] == ["cms_ok"]
    assert any("native_guard_jar" in d for d in dropped)


def test_source_filters_blocks_ecchi_and_sports_replays():
    assert source_filters.is_filtered_vod_title("女友的朋友") is True
    assert source_filters.is_filtered_vod_title("无修正动漫合集") is True
    assert source_filters.is_filtered_vod_title("12月30日26-27赛季英超联赛埃弗顿vs曼城") is True
    assert source_filters.is_filtered_vod_title("灌篮高手") is False
    assert source_filters.is_filtered_vod_title("三体") is False


def test_cleanup_old_reports_respects_keep_latest_and_age(tmp_path: Path):
    now = time.time()
    for i in range(5):
        p = tmp_path / f"report-{i}.json"
        p.write_text("{}", encoding="utf-8")
        age_days = 20 if i < 3 else 2
        ts = now - age_days * 86400
        os.utime(p, (ts, ts))
    removed = core_db.cleanup_old_reports(tmp_path, keep_days=14, keep_latest=2)
    assert removed == 3
    remaining = sorted(p.name for p in tmp_path.iterdir())
    assert remaining == ["report-3.json", "report-4.json"]


def test_qiyou_and_landing_page_blocked():
    assert _AUDIT.is_bad_target_page(200, ("<html>奇优影院永久地址发布页" + "x" * 250).encode("utf-8")) == "BAD_PAGE:地址发布页"
    assert _AUDIT.is_bad_target_page(200, ("<html><title>正在跳转</title>" + "x" * 250).encode("utf-8")) == "BAD_PAGE:正在跳转"
    sites = [
        {"key": "奇优", "name": "奇优", "type": 3, "api": "csp_XBPQ"},
        {"key": "csp_Qiyou", "name": "奇优影视", "type": 3, "api": "csp_Qiyou"},
        {"key": "cms_ok", "name": "正常源", "type": 1, "api": "https://example.com/api.php/provide/vod/"},
    ]
    kept, _rescued, dropped = _GEN._sanitize_and_filter_sites(sites, set())
    assert [s["key"] for s in kept] == ["cms_ok"]
    assert len(dropped) == 2
