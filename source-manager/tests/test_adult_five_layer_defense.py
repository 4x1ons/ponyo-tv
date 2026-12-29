"""Tests for the five-layer adult-source defense pipeline."""
from __future__ import annotations

import importlib.util
import json
import sqlite3
from pathlib import Path

import pytest

from ponyo_source_manager.core.source_filters import (
    is_adult_category_list,
    is_adult_source,
    is_adult_vod_sample,
    is_music_exempt_site,
)
from ponyo_source_manager.publishing import generate_subscription as gs

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load_script(name: str):
    path = SCRIPTS_DIR / f"{name}.py"
    spec = importlib.util.spec_from_file_location(name, path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_leaked_adult_sources_blocked_across_layers():
    # Host-level blocking
    assert is_adult_source("蝙蝠", "http://api.11bat.com/api.php/provide/vod/", key="蝙蝠") is True
    assert is_adult_source("影视 • 迅游", "https://api.xyzyapi.com/api.php/provide/vod", key="迅游采集") is True
    assert is_adult_source("越南", "https://api.vnzyz.com/api.php/provide/vod/", key="api_vnzyz_com") is True

    # Category allowlist + hard veto blocking
    bat_cats = ["国产自拍", "欧美极品", "中文字幕", "动漫", "人妖视频", "重咸口味", "HEYZO", "独家DMM", "高潮喷吹"]
    xunyou_cats = ["国产视频", "中文字幕", "国产传媒", "其他", "极品媚黑", "女同性恋", "人妖系列", "玩偶姐姐", "换脸明星"]
    vn_cats = ["视频一区", "视频二区", "视频三区"]

    assert is_adult_category_list(bat_cats)[0] is True
    assert is_adult_category_list(xunyou_cats)[0] is True
    assert is_adult_category_list(vn_cats) == (True, "no_standard_video_categories")

    # Even without any deny tokens, low standard video ratio (<45%) must be rejected
    wild_cats = ["动漫"] + [f"神秘区{i}" for i in range(10)]
    bad, reason = is_adult_category_list(wild_cats)
    assert bad is True
    assert reason.startswith("low_standard_video_ratio:")


def test_disguised_adult_vod_sample_rejected(monkeypatch):
    items = [
        {"vod_name": "SSIS-123 中文", "type_name": "电影"},
        {"vod_name": "MD-0123 剧情", "type_name": "电影"},
        {"vod_name": "FC2-PPV-1234567", "type_name": "电影"},
        {"vod_name": "普通电影", "type_name": "电影"},
    ]
    bad, reason = is_adult_vod_sample(items)
    assert bad is True
    assert reason.startswith("adult_vod_sample:")

    gs.PURE_ADULT_APIS.clear()
    fake_api = "https://disguised.example/api.php/provide/vod/"
    monkeypatch.setattr(
        gs,
        "_fetch_json",
        lambda url, timeout=5: {
            "class": [
                {"type_id": 1, "type_name": "电影"},
                {"type_id": 2, "type_name": "电视剧"},
            ],
            "list": items,
        },
    )
    assert gs._detect_top_categories(fake_api) is None
    assert fake_api in gs.PURE_ADULT_APIS
    gs.PURE_ADULT_APIS.discard(fake_api)


def test_legitimate_sources_pass_and_wild_category_stripped(monkeypatch):
    assert is_adult_source("极速", "https://jisuzy.com/api.php/provide/vod") is False
    assert is_adult_source("暴风", "https://bfzyapi.com/api.php/provide/vod") is False
    assert is_adult_source("WebDAV网盘", "https://dav.example.com/dav") is False

    # 淘片 (2 standard cats) passes
    assert is_adult_category_list(["动漫", "纪录片"])[0] is False
    # 巨量 (6 standard + 1 wild) passes category gate
    assert is_adult_category_list(["电影", "电视剧", "动漫", "综艺", "短剧", "体育", "AI制作"])[0] is False
    # 酷我音乐 exempted only when categories are music categories
    kuwo_cats = ["排行榜", "歌手", "歌单"]
    assert is_music_exempt_site(name="酷我｜音乐", key="kuwo", api="https://xy.183933.xyz/php/kuwo.php/provide/vod", categories=kuwo_cats) is True
    assert is_adult_category_list(kuwo_cats, is_music_exempt=True)[0] is False

    # _detect_top_categories strips unmapped wild category 'AI制作' instead of passing it through
    api = "https://legit.example/api.php/provide/vod/"
    monkeypatch.setattr(
        gs,
        "_fetch_json",
        lambda url, timeout=5: (
            {
                "class": [
                    {"type_id": 1, "type_pid": 0, "type_name": "电影"},
                    {"type_id": 2, "type_pid": 0, "type_name": "电视剧"},
                    {"type_id": 3, "type_pid": 0, "type_name": "AI制作"},
                ],
                "list": [
                    {"vod_name": "沙丘2", "type_name": "电影"},
                    {"vod_name": "狂飙", "type_name": "电视剧"},
                    {"vod_name": "流浪地球2", "type_name": "电影"},
                ],
            }
            if "ac=list" in url
            else {"list": [{"vod_name": "沙丘2"}]}
        ),
    )
    cats = gs._detect_top_categories(api)
    assert cats == ["电影", "电视剧"]


def test_poisoned_cache_entry_rejected(monkeypatch):
    gts = _load_script("generate_temp_subscription")
    from datetime import datetime, timezone

    poisoned = {
        "cats": ["视频一区", "视频二区", "视频三区"],
        "at": datetime.now(timezone.utc).isoformat(),
        "is_json": True,
    }
    monkeypatch.setattr(gts, "_probe_cms_status_and_format", lambda api: (False, True, None))
    called = {"detect": False}

    def _fake_detect(api):
        called["detect"] = True
        return None

    monkeypatch.setattr(gts, "_detect_top_categories", _fake_detect)
    cats, is_dead, is_json, err = gts._detect_cms_site("https://vn.example/api.php/provide/vod/", poisoned)
    assert called["detect"] is True
    assert cats is None


def test_cleanup_adult_sources_catches_category_only_and_cleans_cache(tmp_path: Path):
    mod = _load_script("cleanup_adult_sources")
    db_path = tmp_path / "sources.db"
    cache_path = tmp_path / "category-cache.json"
    con = sqlite3.connect(str(db_path))
    con.execute("CREATE TABLE raw_source (id INTEGER PRIMARY KEY, name TEXT, api TEXT, site_key TEXT, raw_json TEXT)")
    con.execute("CREATE TABLE norm_source (raw_id INTEGER, fingerprint TEXT)")
    con.execute("CREATE TABLE list_state (fingerprint TEXT PRIMARY KEY, state TEXT, reason TEXT, updated_at TEXT)")
    con.execute(
        "INSERT INTO raw_source VALUES (1, '中性名', 'https://clean.example/api', 'k1', ?)",
        (json.dumps({"categories": ["视频一区", "视频二区", "视频三区"]}, ensure_ascii=False),),
    )
    con.execute(
        "INSERT INTO raw_source VALUES (2, '正常站', 'https://ok.example/api', 'k2', ?)",
        (json.dumps({"categories": ["电影", "电视剧", "综艺"]}, ensure_ascii=False),),
    )
    con.execute("INSERT INTO norm_source VALUES (1, 'fp_bad'), (2, 'fp_ok')")
    con.execute("INSERT INTO list_state VALUES ('fp_bad', 'allow', 'legacy', '2026-01-01T00:00:00+00:00')")
    con.commit()
    con.close()

    cache_path.write_text(
        json.dumps(
            {
                "https://clean.example/api": {"cats": ["视频一区", "视频二区"]},
                "https://ok.example/api": {"cats": ["电影", "电视剧"]},
            },
            ensure_ascii=False,
        ),
        encoding="utf-8",
    )

    res = mod.cleanup_adult_sources(db_path, cache_path=cache_path)
    assert res["marked_deny"] == 1
    assert res["previously_allow"] == 1
    assert res["cache_purged"] == 1

    con = sqlite3.connect(str(db_path))
    assert con.execute("SELECT state FROM list_state WHERE fingerprint='fp_bad'").fetchone()[0] == "deny"
    assert con.execute("SELECT state FROM list_state WHERE fingerprint='fp_ok'").fetchone() is None
    con.close()
    cleaned_cache = json.loads(cache_path.read_text(encoding="utf-8"))
    assert list(cleaned_cache.keys()) == ["https://ok.example/api"]


def test_daily_publish_validate_blocks_adult_and_wild_categories():
    dp = _load_script("daily_publish")

    with pytest.raises(RuntimeError, match="成人源"):
        dp.validate({"sites": [{"key": "蝙蝠", "name": "蝙蝠", "type": 1, "api": "http://api.11bat.com/api.php/provide/vod/"}]})

    with pytest.raises(RuntimeError, match="异常/成人分类"):
        dp.validate({"sites": [{"key": "vn", "name": "影视", "type": 1, "api": "https://foo.example/api", "categories": ["视频一区", "视频二区"]}]})

    with pytest.raises(RuntimeError, match="非白名单分类"):
        dp.validate({"sites": [{"key": "wild", "name": "影视", "type": 1, "api": "https://foo.example/api", "categories": ["电影", "电视剧", "AI制作"]}]})

    # Legitimate sites pass
    summary = dp.validate(
        {
            "sites": [
                {"key": "jisu", "name": "极速", "type": 1, "api": "https://jisuzy.com/api.php/provide/vod", "categories": ["电影", "电视剧", "综艺", "动漫"]},
                {"key": "kuwo", "name": "酷我｜音乐", "type": 1, "api": "https://xy.183933.xyz/php/kuwo.php/provide/vod", "categories": ["排行榜", "歌手", "歌单"]},
            ]
        }
    )
    assert "总源 2" in summary
