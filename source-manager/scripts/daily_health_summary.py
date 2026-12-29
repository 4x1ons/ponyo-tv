#!/usr/bin/env python3
"""Generate a daily pipeline health & HD promotion funnel summary JSON."""

from __future__ import annotations

import argparse
import json
import shutil
import sqlite3
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from ponyo_source_manager.core.alerts import send_webhook_alert
from ponyo_source_manager.core.common import DATA_DIR, REPORT_DIR


def build_health_summary(db_path: str | Path) -> dict[str, Any]:
    now = datetime.now(timezone.utc).isoformat()
    con = sqlite3.connect(str(db_path))
    try:
        list_states = dict(
            con.execute(
                "SELECT state, COUNT(*) FROM list_state GROUP BY state"
            ).fetchall()
        )
        total_raw = con.execute("SELECT COUNT(*) FROM raw_source").fetchone()[0]

        media_tiers: dict[str, int] = {}
        hd_fps = 0
        fhd_fps = 0
        uhd_fps = 0
        try:
            media_tiers = dict(
                con.execute(
                    "SELECT COALESCE(quality_tier, 'unknown'), COUNT(*) "
                    "FROM media_probe WHERE success = 1 GROUP BY 1"
                ).fetchall()
            )
            hd_fps = con.execute(
                "SELECT COUNT(DISTINCT fingerprint) FROM media_probe "
                "WHERE success = 1 AND quality_tier IN ('hd','fhd','uhd')"
            ).fetchone()[0]
            fhd_fps = con.execute(
                "SELECT COUNT(DISTINCT fingerprint) FROM media_probe "
                "WHERE success = 1 AND quality_tier IN ('fhd','uhd')"
            ).fetchone()[0]
            uhd_fps = con.execute(
                "SELECT COUNT(DISTINCT fingerprint) FROM media_probe "
                "WHERE success = 1 AND quality_tier = 'uhd'"
            ).fetchone()[0]
        except sqlite3.OperationalError:
            pass

        hard_pass_fps = 0
        candidate_hard_pass = 0
        candidate_hard_pass_new_hosts = 0
        latest_scored = 0
        try:
            row = con.execute(
                "SELECT COUNT(*), SUM(CASE WHEN hard_pass = 1 THEN 1 ELSE 0 END) FROM ("
                "  SELECT fingerprint, hard_pass, "
                "         ROW_NUMBER() OVER(PARTITION BY fingerprint ORDER BY scored_at DESC) rn "
                "  FROM score_snapshot"
                ") WHERE rn = 1"
            ).fetchone()
            latest_scored = int(row[0] or 0)
            hard_pass_fps = int(row[1] or 0)
            candidate_hard_pass = int(
                con.execute(
                    "SELECT COUNT(*) FROM ("
                    "  SELECT fingerprint, hard_pass, "
                    "         ROW_NUMBER() OVER(PARTITION BY fingerprint ORDER BY scored_at DESC) rn "
                    "  FROM score_snapshot"
                    ") s LEFT JOIN list_state ls ON ls.fingerprint = s.fingerprint "
                    "WHERE s.rn = 1 AND s.hard_pass = 1 AND COALESCE(ls.state, 'candidate') = 'candidate'"
                ).fetchone()[0] or 0
            )
            try:
                from ponyo_source_manager.core.source_filters import canonical_api_key
                allow_keys = {
                    canonical_api_key(str(a or ""))
                    for (a,) in con.execute(
                        "SELECT r.api FROM list_state ls "
                        "JOIN norm_source n ON n.fingerprint = ls.fingerprint "
                        "JOIN raw_source r ON r.id = n.raw_id WHERE ls.state = 'allow'"
                    ).fetchall()
                }
                allow_keys.discard("")
                cand_keys = {
                    canonical_api_key(str(a or ""))
                    for (a,) in con.execute(
                        "SELECT r.api FROM ("
                        "  SELECT fingerprint, hard_pass, "
                        "         ROW_NUMBER() OVER(PARTITION BY fingerprint ORDER BY scored_at DESC) rn "
                        "  FROM score_snapshot"
                        ") s LEFT JOIN list_state ls ON ls.fingerprint = s.fingerprint "
                        "JOIN norm_source n ON n.fingerprint = s.fingerprint "
                        "JOIN raw_source r ON r.id = n.raw_id "
                        "WHERE s.rn = 1 AND s.hard_pass = 1 AND COALESCE(ls.state, 'candidate') = 'candidate'"
                    ).fetchall()
                }
                cand_keys.discard("")
                candidate_hard_pass_new_hosts = len(cand_keys - allow_keys)
            except Exception:
                candidate_hard_pass_new_hosts = 0
        except sqlite3.OperationalError:
            pass

        jar_approvals: dict[str, Any] = {"active": 0, "expiring_soon": [], "expired_count": 0}
        try:
            from datetime import timedelta
            now_dt = datetime.now(timezone.utc)
            warn_dt = now_dt + timedelta(days=14)
            for sha, status, exp_raw in con.execute(
                "SELECT content_sha256, status, expires_at FROM dependency_asset_approval "
                "WHERE asset_type = 'jar'"
            ).fetchall():
                if status != "approved" or not exp_raw:
                    continue
                try:
                    exp_dt = datetime.fromisoformat(str(exp_raw).replace("Z", "+00:00"))
                    if exp_dt.tzinfo is None:
                        exp_dt = exp_dt.replace(tzinfo=timezone.utc)
                except ValueError:
                    continue
                if exp_dt <= now_dt:
                    jar_approvals["expired_count"] += 1
                else:
                    jar_approvals["active"] += 1
                    if exp_dt <= warn_dt:
                        jar_approvals["expiring_soon"].append({
                            "sha256": str(sha),
                            "expires_at": str(exp_raw),
                        })
        except sqlite3.OperationalError:
            pass

        adapters: dict[str, dict[str, Any]] = {}
        ad_suspected_count = 0
        try:
            for adapter, total, ok in con.execute(
                "SELECT COALESCE(adapter_version, 'legacy'), COUNT(*), "
                "SUM(CASE WHEN success = 1 THEN 1 ELSE 0 END) "
                "FROM drpy_test_result GROUP BY 1"
            ).fetchall():
                ok_i = int(ok or 0)
                total_i = int(total or 0)
                adapters[str(adapter)] = {
                    "total": total_i,
                    "ok": ok_i,
                    "pass_rate": round(ok_i / total_i, 4) if total_i else 0.0,
                }
            ad_suspected_count = con.execute(
                "SELECT COUNT(*) FROM drpy_test_result "
                "WHERE test_type = 'playback' AND evidence_json LIKE '%\"ad_suspected\": true%'"
            ).fetchone()[0]
        except sqlite3.OperationalError:
            pass

        return {
            "generated_at": now,
            "total_raw_sources": int(total_raw),
            "list_states": list_states,
            "funnel": {
                "latest_scored": latest_scored,
                "hard_pass": hard_pass_fps,
                "candidate_hard_pass": candidate_hard_pass,
                "candidate_hard_pass_new_hosts": candidate_hard_pass_new_hosts,
                "allow": int(list_states.get("allow", 0)),
            },
            "jar_approvals": jar_approvals,
            "media_quality": {
                "tiers": media_tiers,
                "distinct_hd_plus": int(hd_fps),
                "distinct_fhd_plus": int(fhd_fps),
                "distinct_uhd": int(uhd_fps),
            },
            "ad_suspected_playback_rows": int(ad_suspected_count),
            "adapters": adapters,
        }
    finally:
        con.close()


def check_health_alerts(
    summary: dict[str, Any],
    *,
    min_allow: int = 5,
    min_hard_pass: int = 0,
    max_disk_pct: float = 85.0,
    disk_path: str | Path = "/",
    alert_fn=send_webhook_alert,
) -> list[str]:
    """Emit webhook alerts if allow/hard_pass pool drops too low or disk nears capacity."""
    issues: list[str] = []
    funnel = summary.get("funnel") or {}
    allow_count = int(funnel.get("allow", 0))
    if allow_count < min_allow:
        issues.append(f"allow 源数量过低: {allow_count} < {min_allow}")
    hard_pass_count = int(funnel.get("hard_pass", 0))
    if min_hard_pass > 0 and hard_pass_count < min_hard_pass:
        issues.append(f"hard_pass 源数量过低: {hard_pass_count} < {min_hard_pass}")
    expiring_jars = (summary.get("jar_approvals") or {}).get("expiring_soon") or []
    if expiring_jars:
        shas = ", ".join(str(j.get("sha256", ""))[:12] for j in expiring_jars[:5])
        issues.append(f"JAR 审批即将在14天内过期 ({len(expiring_jars)} 个): {shas}")
    try:
        usage = shutil.disk_usage(str(disk_path))
        if usage.total > 0:
            pct = (usage.used / usage.total) * 100.0
            if pct >= max_disk_pct:
                issues.append(f"磁盘使用率过高 ({disk_path}): {pct:.1f}% >= {max_disk_pct:.1f}%")
    except OSError:
        pass
    if issues and alert_fn is not None:
        alert_fn("Ponyo 源管理健康告警", "\n".join(issues), level="warning")
    return issues


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--db", default=str(DATA_DIR / "sources.db"))
    p.add_argument("--output", default=str(REPORT_DIR / "daily-health-summary.json"))
    p.add_argument("--alert", action="store_true")
    p.add_argument("--min-allow", type=int, default=5)
    p.add_argument("--max-disk-pct", type=float, default=85.0)
    args = p.parse_args()
    summary = build_health_summary(args.db)
    out = Path(args.output)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if args.alert:
        check_health_alerts(summary, min_allow=args.min_allow, max_disk_pct=args.max_disk_pct)
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
