# -*- coding: utf-8 -*-
from __future__ import annotations

import asyncio
import importlib.util
import io
import json
import zipfile
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock, patch

from ponyo_source_manager.api import children, direct_parse
from ponyo_source_manager.probes import playback

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load_script(name: str):
    path = SCRIPTS_DIR / f"{name}.py"
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_epg_normalize_spaces_and_aliases():
    assert children.normalize_epg_channel_name("CCTV 1") == "CCTV1"
    assert children.normalize_epg_channel_name("CHC 家庭影院") == "CHC家庭影院"
    assert "凤凰卫视中文台" in children._epg_query_candidates("凤凰卫视")
    assert "BRTV纪实科教" in children._epg_query_candidates("北京纪实")


def test_epg_placeholder_detection_and_fallback():
    fake_payload = {
        "channel_name": "CETV4",
        "date": "2026-12-29",
        "epg_data": [
            {"start": "00:00", "end": "01:00", "title": "精彩节目-暂未提供节目预告信息 --免费使用"}
        ],
    }
    real_payload = {
        "channel_name": "CETV4",
        "date": "2026-12-29",
        "epg_data": [
            {"start": "09:00", "end": "10:00", "title": "职业教育新闻"}
        ],
    }
    assert children._is_placeholder_epg_items(fake_payload["epg_data"]) is True
    assert children._is_placeholder_epg_items(real_payload["epg_data"]) is False

    fake_resp = MagicMock(status_code=200)
    fake_resp.json.return_value = fake_payload
    real_resp = MagicMock(status_code=200)
    real_resp.json.return_value = real_payload

    async def fake_get(url, params=None, headers=None):
        return fake_resp if "51zmt" in url else real_resp

    mock_client = MagicMock()
    mock_client.get = AsyncMock(side_effect=fake_get)
    with patch.object(children, "_get_epg_http_client", return_value=mock_client):
        children._EPG_UPSTREAM_FAILS.clear()
        children._EPG_UPSTREAM_SKIP_UNTIL.clear()
        res = asyncio.run(children._fetch_epg_upstream("CETV4", "2026-12-29"))
    assert res is not None
    assert res["epg_data"][0]["title"] == "职业教育新闻"


def test_playback_deep_ffprobe_handles_list_info(monkeypatch):
    monkeypatch.setattr(
        playback,
        "fetch_with_headers",
        lambda url, headers=None, is_bytes=False, max_bytes=0: (
            b"\x47" * 512 if is_bytes else "#EXTM3U\n#EXTINF:6,\nseg1.ts\n"
        ),
    )
    monkeypatch.setattr(
        playback,
        "check_media_with_ffprobe",
        lambda data: {
            "valid": True,
            "info": [
                {"codec_type": "audio", "codec_name": "aac"},
                {"codec_type": "video", "codec_name": "h264", "width": 1920, "height": 1080},
            ],
        },
    )
    res = playback.verify_playback("https://example.com/live/index.m3u8", mode="deep")
    assert res["ffprobe_valid"] == 1
    assert res["video_width"] == 1920
    assert res["video_height"] == 1080
    assert res["video_codec"] == "h264"
    assert "AttributeError" not in res["segment_error_types"]


def test_direct_parse_candidate_score_uses_lang_bucket():
    vod_mandarin = {"vod_name": "小猪佩奇 国语版", "type_name": "动画"}
    vod_cantonese = {"vod_name": "小猪佩奇 粤语版", "type_name": "动画"}
    s_zh = direct_parse._candidate_score(vod_mandarin, "小猪佩奇", lang_bucket="mandarin")
    s_yue = direct_parse._candidate_score(vod_cantonese, "小猪佩奇", lang_bucket="mandarin")
    assert s_zh > s_yue


def test_audit_type3_does_not_rescue_dangerous_jar():
    audit_type3_sources = _load_script("audit_type3_sources")
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("classes.dex", b"dex\n035\x00" + b"Lcom/github/catvod/spider/Init;killProcessLandroid/os/Process;")
    has_init, has_kill, has_pkg = audit_type3_sources.is_dangerous_jar_bytes(buf.getvalue())
    assert has_init and has_kill and not has_pkg

    blocked, _ = audit_type3_sources.apply_consecutive_block_policy(
        [{"key": "快映", "reasons": ["dangerous_jar"]}],
        {},
    )
    assert "快映" in blocked


def test_daily_publish_allows_formal_quota_switch(tmp_path: Path):
    daily_publish = _load_script("daily_publish")
    prev = tmp_path / "prev.json"
    prev.write_text(json.dumps({"sites": [{"key": f"s{i}"} for i in range(95)]}), encoding="utf-8")
    new_data = {"sites": [{"key": f"s{i}"} for i in range(29)]}
    daily_publish.validate_publish_safety(new_data, prev, expected_limit=29)


def test_generate_temp_subscription_clean_name_and_local_drpys(tmp_path: Path):
    gen_sub = _load_script("generate_temp_subscription")
    assert "\u200d" not in gen_sub.clean_name("\u200d七味-4K\u200d")
    drpys_dir = tmp_path / "drpys" / "js"
    drpys_dir.mkdir(parents=True)
    (drpys_dir / "哔哩影视[官].js").write_text("var rule = {};", encoding="utf-8")
    site = {"type": 4, "api": "http://127.0.0.1:5757/api/哔哩影视[官]?pwd=x"}
    assert gen_sub._is_allowed_local_drpys(site, drpys_dir) is True
    assert gen_sub._is_allowed_local_drpys({"type": 1, "api": "http://127.0.0.1:5757/api/x"}, drpys_dir) is False


def test_aggregate_live_audio_and_hijack_and_groups():
    aggregate_live = _load_script("aggregate_live")
    assert aggregate_live._is_audio_only_live_url("https://example.com/audio/cetv4.m3u8") is True
    assert aggregate_live._is_audio_only_playlist('#EXTM3U\n#EXT-X-STREAM-INF:CODECS="mp4a.40.2"\na.m3u8\n') is True
    assert aggregate_live._is_audio_only_playlist('#EXTM3U\n#EXT-X-STREAM-INF:CODECS="avc1.4d401f,mp4a.40.2"\na.m3u8\n') is False
    assert aggregate_live.group_of("翡翠台") == "港澳"
    assert aggregate_live._is_blocked_live_host("http://a8.061899.xyz/mg/1.m3u8") is True

    built = [
        {"channel": "山西卫视", "routes": [{"url": "http://cdn.test/shanxi.m3u8"}]},
        {"channel": "陕西卫视", "routes": [{"url": "http://cdn.test/shanxi.m3u8"}, {"url": "http://cdn.test/shaanxi.m3u8"}]},
    ]
    deduped = aggregate_live.deduplicate_cross_channel_urls(built)
    assert len(deduped[0]["routes"]) == 1
    assert [r["url"] for r in deduped[1]["routes"]] == ["http://cdn.test/shaanxi.m3u8"]


def test_polyglot_jar_classification_and_cooldown_force_block():
    from ponyo_source_manager.discovery import path_resolver
    audit_type3_sources = _load_script("audit_type3_sources")
    site = {"key": "s1", "type": 3, "api": "csp_Foo", "jar": "http://example.com/a.jpg;md5;1234"}
    assets = path_resolver.collect_dependency_assets("https://example.com/sub.json", site)
    assert any(a["asset_type"] == "jar" and a["source_field"] == "site.jar" for a in assets)

    blocked, _ = audit_type3_sources.merge_blocked_with_cooldown(
        ["快映"], {}, force_block_keys={"快映"}
    )
    assert "快映" in blocked


def test_live_registry_persists_new_dead_route_and_aliases(tmp_path: Path):
    from ponyo_source_manager.probes import live, live_registry
    reg = live_registry.LiveRegistry(tmp_path / "live.db")
    st = reg.record_route_fail("CCTV1", "http://dead.example/1.m3u8", source_key="s1", dead_skip_days=7)
    assert st == "dead"
    assert reg.is_banned_or_dead("CCTV1", "http://dead.example/1.m3u8") is True
    assert live._normalize_channel_name("CETV01") == "CETV1"
    assert live._normalize_channel_name("上海纪实") == "上海纪实人文"
    assert live._normalize_channel_name("嘉佳卡通卫视") == "嘉佳卡通"


def test_direct_parse_prefers_m3u8_line():
    play_url = "第01集$https://share.example/play/1#第02集$https://share.example/play/2$$$第01集$https://cdn.example/1.m3u8#第02集$https://cdn.example/2.m3u8"
    url, ep = direct_parse.pick_episode(play_url, 2)
    assert url == "https://cdn.example/2.m3u8"
    assert ep == "第02集"


def test_db_ensure_hot_indexes(tmp_path: Path):
    import sqlite3
    from ponyo_source_manager.core import db
    con = sqlite3.connect(tmp_path / "t.db")
    con.execute("CREATE TABLE conn_probe(fingerprint TEXT, probed_at TEXT)")
    con.execute("CREATE TABLE raw_source(site_key TEXT, type INT, api TEXT)")
    created = db.ensure_hot_indexes(con)
    assert "idx_conn_probe_fp_at" in created
    assert "idx_raw_source_site_key" in created
    con.close()

