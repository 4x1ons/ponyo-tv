#!/usr/bin/env python3
"""Backfill list_state='deny' for legacy adult sources already present in sources.db."""

from __future__ import annotations

import argparse
import json
import sqlite3
from datetime import datetime, timezone
from pathlib import Path

from ponyo_source_manager.core.common import DATA_DIR
from ponyo_source_manager.core.source_filters import (
    ALLOWED_OUTPUT_CATEGORIES,
    MUSIC_ALLOWED_CATEGORIES,
    is_adult_category_list,
    is_adult_source,
    is_music_exempt_site,
)


def cleanup_adult_sources(
    db_path: str | Path,
    *,
    dry_run: bool = False,
    now: str | None = None,
    cache_path: str | Path | None = None,
) -> dict:
    ts = now or datetime.now(timezone.utc).isoformat()
    con = sqlite3.connect(str(db_path))
    try:
        cols = {r[1] for r in con.execute("PRAGMA table_info(raw_source)").fetchall()}
        has_raw_json = "raw_json" in cols
        has_site_key = "site_key" in cols
        select_extra = (
            (", COALESCE(r.site_key, '')" if has_site_key else ", ''")
            + (", COALESCE(r.raw_json, '')" if has_raw_json else ", ''")
        )
        rows = con.execute(
            f"SELECT DISTINCT n.fingerprint, COALESCE(r.name, ''), COALESCE(r.api, ''), "
            f"COALESCE(ls.state, 'candidate'){select_extra} "
            "FROM norm_source n "
            "JOIN raw_source r ON r.id = n.raw_id "
            "LEFT JOIN list_state ls ON ls.fingerprint = n.fingerprint"
        ).fetchall()
        to_deny: dict[str, str] = {}
        previously_allow = 0
        for fp, name, api, state, site_key, raw_json in rows:
            if state == "deny":
                continue
            bad = is_adult_source(str(name), str(api), key=str(site_key))
            if not bad and raw_json:
                try:
                    obj = json.loads(raw_json)
                    cats = obj.get("categories") if isinstance(obj, dict) else None
                    if isinstance(cats, list) and cats:
                        is_music = is_music_exempt_site(
                            name=str(name), key=str(site_key), api=str(api), categories=cats
                        )
                        bad, _ = is_adult_category_list(cats, is_music_exempt=is_music)
                except Exception:
                    pass
            if bad:
                to_deny[str(fp)] = str(name)
                if state == "allow":
                    previously_allow += 1

        if to_deny and not dry_run:
            con.executemany(
                "INSERT OR REPLACE INTO list_state(fingerprint, state, reason, updated_at) "
                "VALUES(?, 'deny', 'adult_backfill', ?)",
                [(fp, ts) for fp in to_deny],
            )
            con.commit()

        cache_purged = 0
        cpath = Path(cache_path) if cache_path is not None else (Path(db_path).resolve().parent / "category-cache.json")
        if cpath.is_file():
            try:
                cache = json.loads(cpath.read_text(encoding="utf-8"))
                if isinstance(cache, dict):
                    keep: dict = {}
                    for api_url, entry in cache.items():
                        cats = entry.get("cats") if isinstance(entry, dict) else (entry if isinstance(entry, list) else [])
                        is_music = is_music_exempt_site(api=str(api_url), categories=cats)
                        allowed_set = MUSIC_ALLOWED_CATEGORIES if is_music else ALLOWED_OUTPUT_CATEGORIES
                        bad_c = is_adult_source("", str(api_url))
                        if not bad_c and cats:
                            bad_c, _ = is_adult_category_list(cats, is_music_exempt=is_music)
                        if not bad_c and cats and not all(str(c).strip() in allowed_set for c in cats):
                            bad_c = True
                        if bad_c:
                            cache_purged += 1
                        else:
                            keep[api_url] = entry
                    if cache_purged and not dry_run:
                        cpath.write_text(json.dumps(keep, ensure_ascii=False), encoding="utf-8")
            except Exception:
                pass

        return {
            "scanned": len(rows),
            "marked_deny": len(to_deny),
            "previously_allow": previously_allow,
            "cache_purged": cache_purged,
            "dry_run": dry_run,
            "samples": list(to_deny.values())[:10],
        }
    finally:
        con.close()


def main() -> None:
    p = argparse.ArgumentParser(description="回填历史成人源为 deny")
    p.add_argument("--db", default=str(DATA_DIR / "sources.db"))
    p.add_argument("--dry-run", action="store_true")
    args = p.parse_args()
    print(json.dumps(cleanup_adult_sources(args.db, dry_run=args.dry_run), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
