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


def test_mainstream_cms_with_minor_adult_subcats_not_false_positive():
    jisu = [
        "电视剧", "电影", "欧美剧", "香港剧", "韩剧", "日剧", "马泰剧", "伦理片", "动作片", "爱情片",
        "喜剧片", "科幻片", "恐怖片", "剧情片", "战争片", "记录片", "动漫", "内地剧", "动画片", "中国动漫",
        "日本动漫", "欧美动漫", "综艺", "台湾剧", "体育赛事", "大陆综艺", "日韩综艺", "港台综艺", "欧美综艺",
        "灾难片", "悬疑片", "犯罪片", "奇幻片", "短剧", "预告片", "足球", "篮球", "台球", "其他赛事",
        "古装仙侠", "现代都市", "穿越年代", "言情总裁", "重生民国", "反转爽剧", "脑洞悬疑", "擦边短剧", "AI漫剧",
    ]
    zuid = [
        "电影", "电视剧", "综艺", "动漫", "动作片", "喜剧片", "爱情片", "科幻片", "恐怖片", "剧情片",
        "战争片", "国产剧", "欧美剧", "韩剧", "日剧", "港剧", "台剧", "泰剧", "纪录片", "海外剧",
        "大陆综艺", "日韩综艺", "港台综艺", "欧美综艺", "国产动漫", "日韩动漫", "欧美动漫", "动画片", "港台动漫",
        "海外动漫", "演唱会", "体育赛事", "篮球", "足球", "预告片", "斯诺克", "影视解说", "爽文短剧",
        "伦理", "港台三级", "韩国伦理", "西方伦理", "日本伦理", "两性课堂", "写真热舞", "4K电影", "有声动漫",
        "女频恋爱", "反转爽剧", "古装仙侠", "年代穿越", "脑洞悬疑", "现代都市", "邵氏电影", "Netflix电影",
        "Netflix自制剧", "擦边短剧", "科普学习", "漫剧",
    ]
    modu = [
        "国产动漫", "日韩动漫", "欧美动漫", "港台动漫", "动漫电影", "里番动漫", "电影", "连续剧", "综艺",
        "动作片", "喜剧片", "爱情片", "科幻片", "恐怖片", "剧情片", "战争片", "惊悚片", "家庭片", "古装片",
        "历史片", "悬疑片", "犯罪片", "灾难片", "记录片", "短片", "国产剧", "香港剧", "韩国剧", "欧美剧",
        "台湾剧", "日本剧", "海外剧", "泰国剧", "大陆综艺", "港台综艺", "日韩综艺", "欧美综艺", "短剧",
        "伦理片", "体育", "足球", "AI漫剧",
    ]
    for sample in (jisu, zuid, modu):
        assert is_adult_category_list(sample) == (False, "")

    # Pure adult sources remain strictly blocked
    assert is_adult_category_list(["国产自拍", "欧美极品", "动漫", "HEYZO", "独家DMM"])[0] is True
    assert is_adult_category_list(["视频一区", "视频二区", "视频三区"])[0] is True


def test_wujinapi_mirrors_deduplicated():
    sites = [
        {"key": "w1", "name": "无尽1", "api": "https://api.wujinapi.cc/api.php/provide/vod/"},
        {"key": "w2", "name": "无尽2", "api": "https://api.wujinapi.me/api.php/provide/vod"},
    ]
    deduped = gs._apply_site_dedup(sites)
    assert len(deduped) == 1
    assert deduped[0]["key"] == "w1"


def test_self_host_custom_jars_handles_404_rescue_and_drop(tmp_path: Path):
    import urllib.error

    gts = _load_script("generate_temp_subscription")
    sites = [
        {"key": "rescue", "api": "csp_XBPQ", "jar": "https://dead.example/404.jpg;md5;1111"},
        {"key": "drop", "api": "csp_Missing", "jar": "https://dead.example/404.jpg;md5;1111"},
    ]

    def _raise_404(u: str) -> bytes:
        raise urllib.error.HTTPError(u, 404, "Not Found", {}, None)

    stats = gts._self_host_custom_jars(
        sites, tmp_path, None, fetch_fn=_raise_404, spider_classes={"XBPQ"}
    )
    assert stats["rescued_404"] == 1
    assert stats["dropped_404"] == 1
    assert [s["key"] for s in sites] == ["rescue"]
    assert "jar" not in sites[0]

