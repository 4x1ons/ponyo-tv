"""Tests for v3.2.10 deep upgrades across source-manager."""
from __future__ import annotations

import importlib.util
import sqlite3
from pathlib import Path
from unittest.mock import patch

from fastapi import Request

from ponyo_source_manager.api import children
from ponyo_source_manager.core import initdb
from ponyo_source_manager.probes import http_spider_probe, live

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load_script(name: str):
    path = SCRIPTS_DIR / f"{name}.py"
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_http_spider_probe_inserts_valid_media_probe_schema(tmp_path: Path):
    db_path = tmp_path / "sources.db"
    initdb.init_db(db_path)
    con = sqlite3.connect(str(db_path))
    con.execute(
        "INSERT INTO raw_source (import_batch, origin, site_key, name, type, api, ext, raw_json) "
        "VALUES ('b1', 'https://example.com/sub.json', 'test_appys', 'TestAppYs', 3, 'csp_AppYsV2', 'https://app.example.com/api.php/app/', '{}')"
    )
    raw_id = con.execute("SELECT last_insert_rowid()").fetchone()[0]
    con.execute(
        "INSERT INTO norm_source (raw_id, fingerprint, api_host, category) "
        "VALUES (?, 'fp_appys_test', 'app.example.com', '点播')",
        (raw_id,),
    )
    con.commit()
    con.close()

    def fake_probe_app_ys(*args, **kwargs):
        return {
            "success": 1,
            "stage": None,
            "keyword": "庆余年",
            "play_url": "https://cdn.example.com/index.m3u8",
            "playback": {
                "success": 1,
                "final_url": "https://cdn.example.com/index.m3u8",
                "video_width": 1920,
                "video_height": 1080,
                "video_codec": "h264",
                "throughput_kbps": 3200,
                "hls_duration_s": 2400.0,
                "ffprobe_valid": 1,
            },
            "latency_ms": 200,
            "error": None,
        }

    with patch.object(http_spider_probe, "probe_app_ys", side_effect=fake_probe_app_ys):
        http_spider_probe.run_http_spider_probe(db_path, limit=5)

    con = sqlite3.connect(str(db_path))
    row = con.execute(
        "SELECT fingerprint, play_url, content_title, width, height, video_bitrate, duration_s, duration_pass, ffprobe_success, success "
        "FROM media_probe WHERE fingerprint='fp_appys_test'"
    ).fetchone()
    con.close()
    assert row == (
        "fp_appys_test",
        "https://cdn.example.com/index.m3u8",
        "庆余年",
        1920,
        1080,
        3200,
        2400.0,
        1,
        1,
        1,
    )


def test_refresh_parsers_rejects_short_vod_from_inspect_hls_duration():
    rp = _load_script("refresh_parsers")
    with patch(
        "ponyo_source_manager.probes.playback.inspect_hls_duration",
        return_value={"ok": False, "duration_s": 30.0, "is_vod": True, "reason": "short vod"},
    ):
        assert rp._is_real_media_url("https://cdn.example.com/preview.m3u8") is False
    with patch(
        "ponyo_source_manager.probes.playback.inspect_hls_duration",
        return_value={"ok": True, "duration_s": 2400.0, "is_vod": True, "reason": "ok"},
    ):
        assert rp._is_real_media_url("https://cdn.example.com/full.m3u8") is True


def test_aggregate_live_scheme_dedup_and_mismatch_guard():
    agg = _load_script("aggregate_live")
    assert "zohi.tv" not in agg.OFFICIAL_CDN_HOSTS
    assert agg._is_mismatched_channel_url("甘肃卫视", "http://live.zohi.tv/video/s10001-fztv-3/index.m3u8") is True
    assert agg._is_mismatched_channel_url("陕西卫视", "http://shangyan-livod-cdn.cmsrict.com/gitv_live/G_SHANXI-HQ/G_SHANXI-HQ.m3u8") is True
    assert agg._is_mismatched_channel_url("山西卫视", "https://shangyan-livod-cdn.cmsrict.com/gitv_live/G_SHANXI-HQ/G_SHANXI-HQ.m3u8") is False

    built = [
        {"channel": "山西卫视", "routes": [{"url": "https://cdn.example.com/G_SHANXI-HQ.m3u8"}]},
        {"channel": "陕西卫视", "routes": [{"url": "http://cdn.example.com/G_SHANXI-HQ.m3u8"}]},
    ]
    cleaned = agg.deduplicate_cross_channel_urls(built)
    assert [c["channel"] for c in cleaned] == ["山西卫视"]


def test_probe_live_channel_reads_m3u8_height():
    with patch(
        "ponyo_source_manager.probes.playback.verify_playback",
        return_value={"success": 1, "m3u8_height": 1080, "resolution": "1920x1080", "latency_ms": 120},
    ), patch.object(live, "_ffprobe_height") as mock_ff:
        res = live.probe_live_channel("https://cdn.example.com/live.m3u8", probe_resolution=True)
        assert res["height"] == 1080
        mock_ff.assert_not_called()


def test_children_rate_limit_cap_and_rightmost_xff(tmp_path: Path, monkeypatch):
    children._JX_RATE_BUCKETS.clear()
    monkeypatch.setattr(children, "_JX_RATE_MAX_BUCKETS", 10)
    for i in range(25):
        assert children._check_jx_rate_limit(f"203.0.113.{i}", now=100.0 + i, limit=30) is True
    assert len(children._JX_RATE_BUCKETS) <= 10
    children._JX_RATE_BUCKETS.clear()

    scope = {
        "type": "http",
        "method": "GET",
        "path": "/jx/parse",
        "headers": [(b"x-forwarded-for", b"1.1.1.1, 198.51.100.42")],
        "client": ("172.19.0.1", 1234),
    }
    assert children._extract_client_ip(Request(scope)) == "198.51.100.42"
