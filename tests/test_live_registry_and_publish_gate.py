#!/usr/bin/env python3
"""Unit tests for LiveRegistry lifecycle, target-channel filtering, and publish gates."""

from __future__ import annotations

import importlib.util
import sys
from pathlib import Path

from ponyo_source_manager.probes.live_registry import LiveRegistry

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"


def _load_agg():
    path = SCRIPTS_DIR / "aggregate_live.py"
    spec = importlib.util.spec_from_file_location("_agg_live_reg_test", path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = mod
    spec.loader.exec_module(mod)
    return mod


def test_registry_source_cooldown_and_retirement(tmp_path):
    reg = LiveRegistry(tmp_path / "live_reg.db")
    cu = "https://example.com/list.m3u"
    reg.upsert_source(canonical_url=cu, url=cu, key="s1", name="TestList", origin="vod_mined", pinned=False)

    assert reg.record_fetch_result(cu, ok=False, max_fetch_fails=3) == "active"
    assert reg.record_fetch_result(cu, ok=False, max_fetch_fails=3) == "active"
    assert reg.record_fetch_result(cu, ok=False, max_fetch_fails=3) == "cooldown"
    assert reg.list_active_sources() == []

    # Pinned source cannot be retired by zero yield
    pcu = "https://pinned.example/list.m3u"
    reg.upsert_source(canonical_url=pcu, url=pcu, key="p1", name="Pinned", origin="configured", pinned=True)
    for _ in range(5):
        st = reg.record_yield_result(pcu, verified_count=0, max_zero_yield=5)
    assert st == "active"

    # Unpinned source retires after 5 zero-yield rounds
    zcu = "https://zero.example/list.m3u"
    reg.upsert_source(canonical_url=zcu, url=zcu, key="z1", name="Zero", origin="vod_mined", pinned=False)
    for _ in range(5):
        zst = reg.record_yield_result(zcu, verified_count=0, max_zero_yield=5)
    assert zst == "retired"


def test_registry_route_verified_grace_dead_and_ban(tmp_path):
    reg = LiveRegistry(tmp_path / "live_routes.db")
    ch, url = "CCTV1", "https://cdn.example/cctv1.m3u8"
    reg.record_route_ok(ch, url, source_key="s1", latency_ms=250, res_tier=3000, res_label="1080p")
    assert len(reg.get_cached_good_routes(ch)) == 1
    assert reg.is_banned_or_dead(ch, url) is False

    assert reg.record_route_fail(ch, url, max_consec_fails=3) == "grace"
    assert len(reg.get_cached_good_routes(ch)) == 1
    assert reg.record_route_fail(ch, url, max_consec_fails=3) == "grace"
    assert reg.record_route_fail(ch, url, max_consec_fails=3) == "dead"
    assert reg.is_banned_or_dead(ch, url) is True
    assert reg.get_cached_good_routes(ch) == []

    bad = "https://cdn.example/fake.mp4"
    reg.ban_route(ch, bad, "mp4_ftyp_magic")
    assert reg.is_banned_or_dead(ch, bad) is True


def test_check_publish_gate_blocks_below_min_and_avalanche(tmp_path):
    agg = _load_agg()
    prev_m3u = tmp_path / "aggregated-live.m3u"
    prev_lines = ["#EXTM3U"]
    for i in range(50):
        prev_lines.append(f'#EXTINF:-1 tvg-name="CH{i}",CH{i}')
        prev_lines.append(f"https://cdn.example/ch{i}.m3u8")
    prev_m3u.write_text("\n".join(prev_lines) + "\n", encoding="utf-8")

    # Too few total
    small = [{"channel": f"CH{i}", "routes": [{"url": f"https://cdn.example/{i}.m3u8"}]} for i in range(10)]
    ok, reason = agg.check_publish_gate(small, prev_m3u, min_channels=25, max_drop_ratio=0.35)
    assert not ok and "below_min_channels" in reason

    # Avalanche drop (28 < 50 * 0.65 = 32)
    drop = [{"channel": f"CH{i}", "routes": [{"url": f"https://cdn.example/{i}.m3u8"}]} for i in range(28)]
    ok, reason = agg.check_publish_gate(drop, prev_m3u, min_channels=25, max_drop_ratio=0.35)
    assert not ok and "avalanche_drop" in reason

    # Healthy (42 >= 32)
    healthy = [{"channel": f"CH{i}", "routes": [{"url": f"https://cdn.example/{i}.m3u8"}]} for i in range(42)]
    ok, reason = agg.check_publish_gate(healthy, prev_m3u, min_channels=25, max_drop_ratio=0.35)
    assert ok and reason == "ok"


def test_collect_routes_filters_to_target_set(monkeypatch):
    agg = _load_agg()
    sample_m3u = (
        "#EXTM3U\n"
        "#EXTINF:-1,CCTV-1\nhttps://cdn.example/cctv1.m3u8\n"
        "#EXTINF:-1,无关地方台\nhttps://cdn.example/random.m3u8\n"
        "#EXTINF:-1,湖南卫视\nhttps://cdn.example/hunan.m3u8\n"
    )
    monkeypatch.setattr(agg, "fetch_source_content", lambda _u: sample_m3u)
    pool = agg.collect_routes(
        [{"key": "t", "name": "Test", "url": "https://cdn.example/list.m3u"}],
        target_set={"CCTV1"},
    )
    assert list(pool.keys()) == ["CCTV1"]


def test_render_m3u_uses_reliable_logo_cdn_and_encodes_cctv5p(monkeypatch, tmp_path):
    agg = _load_agg()
    # 无本地镜像时回退 jsDelivr CDN
    monkeypatch.setattr(agg, "TV_LOGO_LOCAL_DIR", tmp_path / "empty")
    m3u_fallback = agg.render_m3u(
        [
            {"channel": "CCTV17", "group": "央视", "logo_name": "cctv17", "routes": [{"url": "https://cdn.example/17.m3u8"}]},
            {"channel": "CCTV5P", "group": "央视", "logo_name": "cctv5p", "routes": [{"url": "https://cdn.example/5p.m3u8"}]},
            {"channel": "湖南卫视", "group": "卫视", "logo_name": "湖南卫视", "routes": [{"url": "https://cdn.example/hn.m3u8"}]},
        ],
        epg_url="https://api.ponyo.fun/epg",
    )
    assert "logo.wyfc.qzz.io" not in m3u_fallback
    assert "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV17.png" in m3u_fallback
    assert "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/CCTV5%2B.png" in m3u_fallback
    assert "https://gcore.jsdelivr.net/gh/fanmingming/live@main/tv/%E6%B9%96%E5%8D%97%E5%8D%AB%E8%A7%86.png" in m3u_fallback

    # 存在本地自托管镜像时优先使用 api.ponyo.fun/assets/tv-logos/
    mirror = tmp_path / "tv-logos"
    mirror.mkdir()
    for name in ("CCTV17.png", "CCTV5+.png", "湖南卫视.png"):
        (mirror / name).write_bytes(b"\x89PNG\r\n\x1a\n")
    monkeypatch.setattr(agg, "TV_LOGO_LOCAL_DIR", mirror)
    m3u_local = agg.render_m3u(
        [
            {"channel": "CCTV17", "group": "央视", "logo_name": "cctv17", "routes": [{"url": "https://cdn.example/17.m3u8"}]},
            {"channel": "CCTV5P", "group": "央视", "logo_name": "cctv5p", "routes": [{"url": "https://cdn.example/5p.m3u8"}]},
            {"channel": "湖南卫视", "group": "卫视", "logo_name": "湖南卫视", "routes": [{"url": "https://cdn.example/hn.m3u8"}]},
        ],
        epg_url="https://api.ponyo.fun/epg",
    )
    assert "https://api.ponyo.fun/assets/tv-logos/CCTV17.png" in m3u_local
    assert "https://api.ponyo.fun/assets/tv-logos/CCTV5%2B.png" in m3u_local
    assert "https://api.ponyo.fun/assets/tv-logos/%E6%B9%96%E5%8D%97%E5%8D%AB%E8%A7%86.png" in m3u_local


def test_order_channels_keeps_cctv_from_1_and_groups_cleanly():
    agg = _load_agg()
    items = [
        {"channel": "湖南卫视", "group": "卫视", "best_status": "verified", "best_official_cdn": True, "best_latency_ms": 80},
        {"channel": "CCTV13", "group": "央视", "best_status": "verified", "best_official_cdn": True, "best_latency_ms": 90},
        {"channel": "CCTV14", "group": "央视", "best_status": "verified", "best_official_cdn": True, "best_latency_ms": 100},
        {"channel": "CCTV5P", "group": "央视", "best_status": "verified", "best_official_cdn": False, "best_latency_ms": 400},
        {"channel": "CCTV1", "group": "央视", "best_status": "verified", "best_official_cdn": False, "best_latency_ms": 900},
        {"channel": "CCTV5", "group": "央视", "best_status": "verified", "best_official_cdn": False, "best_latency_ms": 500},
        {"channel": "CCTV2", "group": "央视", "best_status": "candidate", "best_official_cdn": False, "best_latency_ms": 1500},
        {"channel": "金鹰卡通", "group": "少儿", "best_status": "verified", "best_official_cdn": True, "best_latency_ms": 60},
    ]
    ordered = [c["channel"] for c in agg.order_channels(items)]
    assert ordered == ["CCTV1", "CCTV2", "CCTV5", "CCTV5P", "CCTV13", "CCTV14", "湖南卫视", "金鹰卡通"]
