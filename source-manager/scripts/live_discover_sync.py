#!/usr/bin/env python3
"""自动发现并预检新直播源，写入持久化 live_registry.db。

三通道发现：
A. 点播源上游配置挖掘（sources.db 中 Top N origin 的 lives[]）
B. 精选活跃开源 IPTV 仓库巡检
C. config/live_candidates.json 人工固定源（标记 pinned=1）
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

from ponyo_source_manager.core.common import CONFIG_DIR, DATA_DIR
from ponyo_source_manager.probes.live import (
    _classify_live_source,
    _normalize_channel_name,
    load_configured_live_candidates,
    parse_live_channel_routes,
)
from ponyo_source_manager.probes.live_registry import DEFAULT_REGISTRY_DB, LiveRegistry

SCRIPTS_DIR = Path(__file__).resolve().parent
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import extract_lives_from_vod as vod_extract  # noqa: E402
import screen_lives  # noqa: E402

CURATED_REPOS = [
    ("iptv_org_cn", "IPTV-Org China", "https://iptv-org.github.io/iptv/countries/cn.m3u"),
    ("suxuang_ipv4", "suxuang IPv4", "https://cdn.jsdelivr.net/gh/suxuang/myIPTV@main/ipv4.m3u"),
    ("zhoujie_ipv4", "zhoujie IPv4", "https://live.zhoujie218.top/tv/iptv4.m3u"),
    ("aptv_ipv4", "APTV IPv4", "https://cdn.jsdelivr.net/gh/Kimentanm/aptv@master/m3u/iptv.m3u"),
    ("guovin_iptv_api", "Guovin IPTV API", "https://gh-proxy.com/https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/result.m3u"),
    ("vbskycn_iptv4", "vbskycn IPv4", "https://gh-proxy.com/https://raw.githubusercontent.com/vbskycn/iptv/master/tv/iptv4.m3u"),
    ("guovin_ipv4", "Guovin IPv4", "https://gh-proxy.com/https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/ipv4/result.m3u"),
    ("peterh_cntv4", "peterhchina CNTV IPv4", "https://gh-proxy.com/https://raw.githubusercontent.com/peterhchina/iptv/main/CNTV-V4.m3u"),
    ("ibert_o_cn", "iBert CN", "https://m3u.ibert.me/txt/o_cn.txt"),
    ("collect_tv_m3u", "收集天下M3U", "https://cdn.jsdelivr.net/gh/kimwang1978/collect-tv-txt@main/assets/m3u/m3u_all.m3u"),
    ("yang_gather", "YanG Gather", "https://cdn.jsdelivr.net/gh/YanG-1989/m3u@main/Gather.m3u"),
    ("yuechan_iptv", "YueChan IPTV", "https://cdn.jsdelivr.net/gh/YueChan/Live@main/IPTV.m3u"),
]


def load_target_channel_set(plan_path: Path | None = None) -> set[str]:
    p = plan_path or (CONFIG_DIR / "live_channel_plan.json")
    if not p.is_file():
        return set()
    data = json.loads(p.read_text(encoding="utf-8"))
    out: set[str] = set()
    for tier in (data.get("tiers") or {}).values():
        for ch in tier.get("channels") or []:
            norm = _normalize_channel_name(ch)
            if norm:
                out.add(norm)
    return out


def _canonical(url: str) -> str:
    return screen_lives.real_url(str(url or "").strip())


def _short_key(prefix: str, url: str) -> str:
    return f"{prefix}_{hashlib.sha1(url.encode('utf-8')).hexdigest()[:8]}"


def _screen_candidate(item: dict, target_set: set[str], timeout: int = 12, min_hits: int = 5) -> dict:
    url = str(item.get("url") or "").strip()
    name = str(item.get("name") or url)
    content = screen_lives.fetch_entry(url, timeout=timeout)
    if not content:
        return {**item, "ok": False, "reason": "fetch_failed", "target_hits": 0}
    reject = _classify_live_source(name, url, content)
    if reject in ("ipv6_only", "carousel_rooms", "fetch_failed"):
        return {**item, "ok": False, "reason": reject, "target_hits": 0}
    routes = parse_live_channel_routes(content)
    if target_set:
        hits = sum(1 for ch in routes.keys() if _normalize_channel_name(ch) in target_set)
    else:
        hits = len(routes)
    if hits < min_hits:
        return {**item, "ok": False, "reason": f"low_target_hits:{hits}", "target_hits": hits}
    return {**item, "ok": True, "reason": None, "target_hits": hits}


def main() -> int:
    p = argparse.ArgumentParser(description="自动发现并预检新直播源写入 live_registry.db")
    p.add_argument("--db", default=str(DATA_DIR / "sources.db"))
    p.add_argument("--registry-db", default=str(DEFAULT_REGISTRY_DB))
    p.add_argument("--plan", default=str(CONFIG_DIR / "live_channel_plan.json"))
    p.add_argument("--top-origins", type=int, default=60)
    p.add_argument("--workers", type=int, default=12)
    p.add_argument("--timeout", type=int, default=12)
    p.add_argument("--min-target-hits", type=int, default=5)
    args = p.parse_args()

    registry = LiveRegistry(args.registry_db)
    target_set = load_target_channel_set(Path(args.plan))
    print(f"=== 直播源自动发现 (目标频道: {len(target_set)}) ===")

    # Channel C: pinned configured candidates
    configured = load_configured_live_candidates()
    for src in configured:
        url = str(src.get("url") or "").strip()
        if not url:
            continue
        registry.upsert_source(
            canonical_url=_canonical(url),
            url=url,
            key=str(src.get("key") or _short_key("cfg", url)),
            name=str(src.get("name") or url),
            origin="configured",
            pinned=True,
        )

    candidates: dict[str, dict] = {}
    # Channel B: curated active repos
    for key, name, url in CURATED_REPOS:
        cu = _canonical(url)
        candidates[cu] = {"key": key, "name": name, "url": url, "origin": "curated_repo", "canonical_url": cu}

    # Channel A: mine lives[] from active VOD origins (parallel to avoid serial timeout stalls)
    vod_db = Path(args.db)
    vod_entries = 0
    if vod_db.is_file():
        origins = vod_extract.load_top_origins(str(vod_db), args.top_origins)
        print(f"正在并发扫描点播源上游配置 ({len(origins)} 个)...", flush=True)
        vod_timeout = min(5, args.timeout)

        def _mine_one(origin: str) -> list[dict]:
            content = vod_extract.fetch_with_fallback(origin, timeout=vod_timeout)
            if not content:
                return []
            return vod_extract.extract_lives(content, origin)

        with ThreadPoolExecutor(max_workers=min(10, max(1, args.workers))) as ex:
            vod_futs = [ex.submit(_mine_one, origin) for origin, _cnt in origins]
            for fut in as_completed(vod_futs):
                try:
                    mined = fut.result()
                except Exception:
                    mined = []
                for lv in mined:
                    u = str(lv.get("url") or "").strip()
                    if not u:
                        continue
                    cu = _canonical(u)
                    if cu not in candidates:
                        candidates[cu] = {
                            "key": _short_key("vod", cu),
                            "name": str(lv.get("name") or "vod_live"),
                            "url": u,
                            "origin": "vod_mined",
                            "canonical_url": cu,
                        }
                        vod_entries += 1
    print(f"候选汇总: 精选仓库 {len(CURATED_REPOS)} + 点播挖掘新增 {vod_entries} = {len(candidates)}", flush=True)

    added = 0
    skipped = 0
    with ThreadPoolExecutor(max_workers=max(1, args.workers)) as ex:
        futs = [
            ex.submit(_screen_candidate, item, target_set, args.timeout, args.min_target_hits)
            for item in candidates.values()
        ]
        for fut in as_completed(futs):
            res = fut.result()
            if res["ok"]:
                registry.upsert_source(
                    canonical_url=res["canonical_url"],
                    url=res["url"],
                    key=res["key"],
                    name=res["name"],
                    origin=res["origin"],
                    pinned=False,
                )
                registry.record_fetch_result(res["canonical_url"], ok=True, target_routes_found=res["target_hits"])
                added += 1
                print(f"  [OK] {res['origin']:12s} hits={res['target_hits']:>3} {res['name'][:18]} ({res['url'][:60]})")
            else:
                skipped += 1

    print(f"\n发现完成: 预检通过入池={added}, 跳过={skipped}, 注册表汇总={registry.summary()}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
