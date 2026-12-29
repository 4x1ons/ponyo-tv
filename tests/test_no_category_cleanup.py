# -*- coding: utf-8 -*-
"""Regression tests for rescuing live 4K pan sites and filtering no-category broken sites."""

from __future__ import annotations

import importlib.util
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def _load_script(name: str):
    path = ROOT / "scripts" / f"{name}.py"
    spec = importlib.util.spec_from_file_location(f"_test_{name}", path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_wogg_removed_from_pinned_sites():
    gen = _load_script("generate_temp_subscription")
    pinned_keys = {s["key"] for s in gen.PINNED_SITES}
    assert "玩偶" not in pinned_keys
    assert "drpyS_哔哩影视[官]" in pinned_keys


def test_sanitize_rescues_live_4k_pan_sites():
    gen = _load_script("generate_temp_subscription")
    danger_jar = "https://gitee.com/xiayede/tvbox/raw/master/spider.jar"
    sites = [
        {
            "key": "快映",
            "name": "快映｜4K",
            "type": 3,
            "api": "csp_PanWebShare",
            "jar": danger_jar,
            "ext": {"site": ["http://xsayang.fun:12512"]},
        },
        {
            "key": "虎斑",
            "name": "虎斑｜4K",
            "type": 3,
            "api": "csp_PanWebShare",
            "jar": danger_jar,
            "ext": {"site": ["http://38.76.197.172:16969"]},
        },
        {
            "key": "指南",
            "name": "指南｜4K",
            "type": 3,
            "api": "csp_4KZhinan",
            "jar": danger_jar,
        },
    ]
    kept, rescued, dropped = gen._sanitize_and_filter_sites(
        sites, {"PanWebShare", "4KZhinan"}
    )
    assert not dropped
    assert len(kept) == 3
    assert len(rescued) == 3
    by_key = {s["key"]: s for s in kept}
    for k in ("快映", "虎斑", "指南"):
        assert "jar" not in by_key[k]
    assert by_key["快映"]["ext"]["site"] == [
        "http://xsayang.fun:12512",
        "http://38.76.197.172:12521",
    ]
    assert by_key["指南"]["ext"] == {"site": ["https://4kzn.cc", "https://4kzn.com"]}


def test_sanitize_drops_all_broken_categories_and_keeps_valid_sites():
    gen = _load_script("generate_temp_subscription")
    danger_jar = "https://gitee.com/xiayede/tvbox/raw/master/spider.jar"
    sites = [
        {"key": "KafeiLive1", "name": "咖啡-体育", "type": 3, "api": "./lib/py/kfzhibo.py"},
        {"key": "py_4KAV", "name": "4KAV[py]", "type": 3, "api": "./py/4KAV.py"},
        {
            "key": "py_jieyingshi",
            "name": "分享界影",
            "type": 3,
            "api": "https://gh-proxy.com/https://raw.githubusercontent.com/maoystv/6/main/PY/py_jieyingshi.py",
        },
        {
            "key": "csp_xBPQ睛天影视",
            "name": "睛天影视",
            "type": 3,
            "api": "csp_XBPQ",
            "ext": "./json/睛天影视.json",
        },
        {
            "key": "xiaohezi_4k",
            "name": "小盒子4K",
            "type": 3,
            "api": "http://xhztv.top/4k.json",
        },
        {
            "key": "csp_BBB",
            "name": "哔哩哔哩",
            "type": 3,
            "api": "csp_Bili",
            "ext": "http://45.125.46.61/box/Bili/%E5%93%94%E5%93%A9%E5%A5%97%E9%A4%90.json",
        },
        {
            "key": "hijacked_bili_alt",
            "name": "B站外链",
            "type": 3,
            "api": "csp_Bili",
            "ext": "http://45.125.46.61/other.json",
        },
        {"key": "push_agent", "name": "手机｜推送", "type": 3, "api": "csp_Push", "jar": danger_jar},
        {"key": "any_push", "name": "推送工具", "type": 3, "api": "csp_Push"},
        {"key": "弹幕1", "name": "弹幕测试.", "type": 3, "api": "csp_SecureDanmu"},
        {"key": "csp_wogg1", "name": "接口失效", "type": 3, "api": "csp_Duopan"},
        {"key": "csp_woog2", "name": "关注公众号", "type": 3, "api": "csp_Duopan"},
        {"key": "notice_dup", "name": "接口失效提示", "type": 3, "api": "csp_XBPQ"},
        {"key": "木偶", "name": "木偶｜4K", "type": 3, "api": "csp_PanWebShare", "jar": danger_jar},
        {"key": "多多", "name": "多多｜4K", "type": 3, "api": "csp_PanWebShare", "jar": danger_jar},
        {"key": "二小", "name": "二小｜4K", "type": 3, "api": "csp_PanWebShare", "jar": danger_jar},
        {
            "key": "unrescuable",
            "name": "未知危险源",
            "type": 3,
            "api": "csp_NotInMainJar",
            "jar": danger_jar,
        },
        # Valid sites that must remain untouched
        {
            "key": "drpy_js_豆瓣",
            "name": "豆瓣推荐",
            "type": 3,
            "api": "https://cdn.jsdelivr.net/gh/qist/tvbox@master/lib/drpy2.min.js",
            "ext": "https://cdn.jsdelivr.net/gh/qist/tvbox@master/js/drpy.js",
        },
        {
            "key": "csp_Ikanbot",
            "name": "分享机器",
            "type": 3,
            "api": "csp_Ikanbot",
            "jar": "https://gh-proxy.com/https://raw.githubusercontent.com/maoystv/TV/refs/heads/master/jar/Xiang.txt",
            "ext": "https://v.aikanbot.com",
        },
        {
            "key": "bfzy",
            "name": "暴风",
            "type": 1,
            "api": "https://bfzyapi.com/api.php/provide/vod/",
        },
    ]
    kept, rescued, dropped = gen._sanitize_and_filter_sites(
        sites, {"PanWebShare", "4KZhinan"}
    )
    assert [s["key"] for s in kept] == ["drpy_js_豆瓣", "csp_Ikanbot", "bfzy"]
    assert not rescued
    assert len(dropped) == 17


def test_dead_maccms_hosts_include_six_confirmed_failures():
    gen = _load_script("generate_temp_subscription")
    for dead in (
        "https://dd.jzcbed.xyz/api.php/provide/vod/",
        "https://www.gnpt.net/api.php/provide/vod/",
        "https://collect.wolongzyw.com/api.php/provide/vod/",
        "http://api.000zy.com/provide/vod/",
        "http://api.dbyunzy.com/api.php/provide/vod/",
        "http://ukuzy.com/api.php/provide/vod/",
        "https://8day.icu/api.php/provide/vod/",
        "http://haowywz.com/api.php/provide/vod/at/xml",
        "https://pz.v88.qzz.io/?url=https%3A%2F%2Flovedan.net%2Fapi.php%2Fprovide%2Fvod",
    ):
        assert gen._is_dead_maccms_api(dead), f"expected dead: {dead}"
    assert not gen._is_dead_maccms_api("https://bfzyapi.com/api.php/provide/vod/")
    assert "JD" in gen.BLOCKED_KEYS
    assert "韩圈" in gen.BLOCKED_KEYS


def test_deep_probed_dead_type3_keys_and_duplicate_blocked():
    gen = _load_script("generate_temp_subscription")
    expected_blocked = (
        "gao_七夜",
        "drpy_js_飞兔影视",
        "csp_酒吧影视",
        "xhz_短视频",
        "XBPQ_星辰",
        "gao_drpy_js_蛋蛋剧",
        "csp_红狐狸影视",
        "永乐",
        "小鸭",
        "淘剧",
    )
    for k in expected_blocked:
        assert k in gen.BLOCKED_KEYS, f"expected blocked key: {k}"
    sites = [
        {"key": k, "name": k, "type": 3, "api": "csp_XBPQ"}
        for k in expected_blocked
    ] + [{"key": "小镇", "name": "小镇-BPQ", "type": 3, "api": "csp_XBPQ"}]
    kept, _, dropped = gen._sanitize_and_filter_sites(sites, {"XBPQ"})
    assert [s["key"] for s in kept] == ["小镇"]
    assert len(dropped) == len(expected_blocked)
