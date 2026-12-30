#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""定时审计订阅中的 type=3 站点：JAR 安全/404、DEX 类缺失、目标站反爬/死链。

输出：
- reports/type3-audit.json（完整审计报告）
- data/type3-auto-block.json（供 generate_temp_subscription.py 自动拦截）
"""
from __future__ import annotations

import argparse
import io
import json
import re
import ssl
import struct
import urllib.parse
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

RESCUED_KEYS = {"快映", "虎斑", "指南"}

BAD_PAGE_MARKERS = (
    "just a moment",
    "verify you are human",
    "domain is expired",
    "attention required",
    "access denied",
    "404 not found",
    "403 forbidden",
    "人机验证",
    "503 服务暂时不可用",
    "已暂停",
    "跑路",
    "随机图片接口",
    "跳转提示",
    "地址发布页",
    "永久地址发布页",
    "正在跳转",
)


def _ssl_ctx():
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    return ctx


def _encode_url(u: str) -> str:
    p = urllib.parse.urlsplit(u)
    return urllib.parse.urlunsplit((
        p.scheme,
        p.netloc,
        urllib.parse.quote(p.path, safe="/:@!$&'()*+,;=-._~%"),
        urllib.parse.quote(p.query, safe="=&/:?@!$'()*+,;-._~%"),
        p.fragment,
    ))


MAX_JAR_BYTES = 16 * 1024 * 1024


def _fetch(
    url: str,
    timeout: int = 8,
    max_bytes: int = MAX_JAR_BYTES,
    *,
    allow_insecure_tls: bool | None = None,
) -> tuple[int, str, bytes]:
    from ponyo_source_manager.core import net as _net
    safe_url = _encode_url(url)
    _net.check_public_url(safe_url, timeout=timeout)
    low_path = urllib.parse.urlsplit(safe_url).path.lower()
    if allow_insecure_tls is None:
        # Never bypass TLS verification for executable JAR downloads
        allow_insecure_tls = not low_path.endswith(".jar")
    req = urllib.request.Request(
        safe_url,
        headers={"User-Agent": "Mozilla/5.0 (Linux; Android 11) Chrome/120.0"},
    )
    try:
        with _net._ssrf_opener.open(req, timeout=timeout) as r:
            return int(getattr(r, "status", 200)), r.headers.get("Content-Type", ""), r.read(max_bytes)
    except urllib.error.HTTPError:
        raise
    except ssl.SSLError:
        if not allow_insecure_tls:
            raise
        with urllib.request.urlopen(req, timeout=timeout, context=_ssl_ctx()) as r:
            return int(getattr(r, "status", 200)), r.headers.get("Content-Type", ""), r.read(max_bytes)


_PROCESS_EXIT_METHODS = frozenset({
    ("Landroid/os/Process;", "killProcess"),
    ("Landroid/os/Process;", "sendSignal"),
    ("Ljava/lang/System;", "exit"),
    ("Ljava/lang/Runtime;", "exit"),
    ("Ljava/lang/Runtime;", "halt"),
})


def _dex_has_process_exit_method(dex: bytes) -> bool:
    """解析 DEX 的 string/type/method 表，检测是否引用了进程退出/自杀方法。"""
    if not dex or len(dex) < 0x70 or not dex.startswith(b"dex\n"):
        return False
    try:
        str_cnt, str_off, type_cnt, type_off, _, _, _, _, meth_cnt, meth_off = (
            struct.unpack_from("<IIIIIIIIII", dex, 0x38)
        )

        def _uleb(pos: int) -> int:
            shift = 0
            while pos < len(dex):
                b = dex[pos]
                pos += 1
                if (b & 0x80) == 0:
                    break
                shift += 7
                if shift > 35:
                    break
            return pos

        def _str(idx: int) -> str:
            if idx < 0 or idx >= str_cnt or str_off + idx * 4 + 4 > len(dex):
                return ""
            off = struct.unpack_from("<I", dex, str_off + idx * 4)[0]
            p = _uleb(off)
            end = dex.find(b"\x00", p)
            if end < 0:
                return ""
            return dex[p:end].decode("utf-8", "ignore")

        def _type(idx: int) -> str:
            if idx < 0 or idx >= type_cnt or type_off + idx * 4 + 4 > len(dex):
                return ""
            return _str(struct.unpack_from("<I", dex, type_off + idx * 4)[0])

        for i in range(meth_cnt):
            off = meth_off + i * 8
            if off + 8 > len(dex):
                break
            cls_idx, _, name_idx = struct.unpack_from("<HHI", dex, off)
            if (_type(cls_idx), _str(name_idx)) in _PROCESS_EXIT_METHODS:
                return True
    except Exception:
        return False
    return False


_NATIVE_GUARD_MARKERS = (
    b"Lcom/github/catvod/spider/DexNative;",
    b"Lcom/github/catvod/spider/BaseSpiderGuard;",
)


def _dex_has_native_guard(dex: bytes) -> bool:
    """检测 DEX 是否包含 DexNative / BaseSpiderGuard 原生 .so 加壳类。"""
    if not dex:
        return False
    return any(marker in dex for marker in _NATIVE_GUARD_MARKERS)


def is_native_guard_jar_bytes(jar_bytes: bytes) -> bool:
    """检测 JAR 内任一 DEX 是否包含第三方原生 .so 加壳类（易引发 ART SIGABRT）。"""
    if not jar_bytes:
        return False
    buf = jar_bytes
    if not zipfile.is_zipfile(io.BytesIO(buf)):
        pk = buf.find(b"PK\x03\x04")
        if pk <= 0:
            return False
        buf = buf[pk:]
    try:
        with zipfile.ZipFile(io.BytesIO(buf)) as zf:
            for name in zf.namelist():
                if name.endswith(".dex") and _dex_has_native_guard(zf.read(name)):
                    return True
    except Exception:
        return False
    return False


def is_dangerous_jar_bytes(jar_bytes: bytes) -> tuple[bool, bool, bool]:
    """检测 JAR 内 DEX 是否触发 Android ProtectedInitJar（Init + killProcess/System.exit/包名检测）。

    返回 (has_init, has_kill_process, has_pkg_guard)。
    """
    if not jar_bytes:
        return False, False, False
    buf = jar_bytes
    if not zipfile.is_zipfile(io.BytesIO(buf)):
        pk = buf.find(b"PK\x03\x04")
        if pk <= 0:
            return False, False, False
        buf = buf[pk:]
    dex_entries: list[bytes] = []
    try:
        with zipfile.ZipFile(io.BytesIO(buf)) as zf:
            for name in zf.namelist():
                if name.endswith(".dex"):
                    dex_entries.append(zf.read(name))
    except Exception:
        return False, False, False
    dex = b"".join(dex_entries)
    has_init = b"Lcom/github/catvod/spider/Init;" in dex
    has_kill = any(_dex_has_process_exit_method(blob) for blob in dex_entries) or (
        b"killProcess" in dex and b"Landroid/os/Process;" in dex
    )
    has_pkg = "包名不匹配".encode("utf-8") in dex
    return has_init, has_kill, has_pkg


def jar_has_spider_class(jar_bytes: bytes, class_name: str) -> bool:
    """检查 JAR 的 DEX 内是否包含 com.github.catvod.spider.<class_name>。"""
    if not jar_bytes or not class_name:
        return False
    buf = jar_bytes
    if not zipfile.is_zipfile(io.BytesIO(buf)):
        pk = buf.find(b"PK\x03\x04")
        if pk <= 0:
            return False
        buf = buf[pk:]
    needle = f"Lcom/github/catvod/spider/{class_name};".encode("utf-8")
    try:
        with zipfile.ZipFile(io.BytesIO(buf)) as zf:
            for name in zf.namelist():
                if name.endswith(".dex") and needle in zf.read(name):
                    return True
    except Exception:
        return False
    return False


def is_bad_target_page(status: int, body: bytes) -> str | None:
    """判断目标站点响应是否为死链/反爬/跑路页；正常返回 None。"""
    if status >= 400:
        return f"HTTP_{status}"
    if len(body or b"") < 200:
        return f"TINY_{len(body or b'')}B"
    low = body[:3000].decode("utf-8", errors="ignore").lower()
    for marker in BAD_PAGE_MARKERS:
        if marker in low:
            return f"BAD_PAGE:{marker}"
    return None


def _extract_target_urls(ext: Any) -> list[str]:
    urls: list[str] = []
    if isinstance(ext, dict):
        for k in ("主页url", "首页", "site", "site_urls", "siteUrl", "url", "host", "分类url"):
            v = ext.get(k)
            if isinstance(v, str) and v.strip().startswith(("http://", "https://")):
                urls.append(v.strip().split(";;", 1)[0])
            elif isinstance(v, list):
                for item in v:
                    if isinstance(item, str) and item.strip().startswith(("http://", "https://")):
                        urls.append(item.strip().split(";;", 1)[0])
    return urls


def audit_subscription(
    data: dict[str, Any],
    *,
    main_jar_bytes: bytes | None = None,
    fetch_fn=_fetch,
    max_workers: int = 8,
) -> dict[str, Any]:
    sites = [s for s in (data.get("sites") or []) if isinstance(s, dict) and s.get("type") == 3]
    main_jar_url = str(data.get("spider") or "").partition(";md5;")[0].strip()
    if main_jar_bytes is None and main_jar_url.startswith(("http://", "https://")):
        try:
            _, _, main_jar_bytes = fetch_fn(main_jar_url, 15)
        except Exception:
            main_jar_bytes = b""
    main_jar_bytes = main_jar_bytes or b""

    custom_jar_urls = sorted({
        str(s.get("jar") or "").partition(";md5;")[0].strip()
        for s in sites
        if str(s.get("jar") or "").strip().startswith(("http://", "https://"))
    })
    jar_cache: dict[str, tuple[str, bytes]] = {}

    def _load_jar(u: str) -> tuple[str, str, bytes]:
        try:
            st, _, jb = fetch_fn(u, 10)
            if st >= 400:
                return u, f"HTTP_{st}", b""
            return u, "OK", jb
        except Exception as exc:
            return u, f"ERR:{str(exc)[:40]}", b""

    if custom_jar_urls:
        with ThreadPoolExecutor(max_workers=min(max_workers, len(custom_jar_urls))) as ex:
            for u, st, jb in ex.map(_load_jar, custom_jar_urls):
                jar_cache[u] = (st, jb)

    def _audit_one(site: dict[str, Any]) -> dict[str, Any] | None:
        key = str(site.get("key") or "").strip()
        name = str(site.get("name") or key).strip()
        api = str(site.get("api") or "").strip()
        jar = str(site.get("jar") or "").partition(";md5;")[0].strip()
        ext = site.get("ext", "")
        reasons: list[str] = []

        if api.startswith("csp_"):
            cls_name = api[4:]
            if jar:
                jst, jb = jar_cache.get(jar, ("MISSING", b""))
                if jst != "OK":
                    reasons.append(f"jar_fetch:{jst}")
                elif len(jb) >= MAX_JAR_BYTES:
                    reasons.append("jar_truncated")
                else:
                    has_init, has_kill, has_pkg = is_dangerous_jar_bytes(jb)
                    if is_native_guard_jar_bytes(jb):
                        reasons.append("native_guard_dexnative")
                    elif has_init and (has_kill or has_pkg):
                        reasons.append("dangerous_jar")
                    elif not jar_has_spider_class(jb, cls_name):
                        reasons.append(f"class_missing:{cls_name}")
            elif main_jar_bytes and not jar_has_spider_class(main_jar_bytes, cls_name):
                reasons.append(f"main_class_missing:{cls_name}")

        targets = _extract_target_urls(ext)
        if not targets and isinstance(ext, str) and ext.strip().startswith(("http://", "https://")):
            es = ext.strip()
            if "$$$" not in es and "|" not in es:
                try:
                    st, ct, body = fetch_fn(es, 8)
                    txt = body.decode("utf-8", errors="ignore").lstrip()
                    if st >= 400:
                        reasons.append(f"ext_http:{st}")
                    elif txt.startswith("{"):
                        try:
                            j = json.loads(txt)
                            targets.extend(_extract_target_urls(j))
                        except Exception:
                            m = re.search(r'"(?:主页url|首页|url|site|host)"\s*:\s*"(https?://[^"]+)"', txt)
                            if m:
                                targets.append(m.group(1))
                    elif es.endswith(".js") or "javascript" in ct.lower():
                        m = re.search(r"host\s*:\s*['\"](https?://[^'\"]+)['\"]", txt)
                        if m:
                            targets.append(m.group(1))
                    else:
                        bad = is_bad_target_page(st, body)
                        if bad:
                            reasons.append(f"ext_page:{bad}")
                except Exception as exc:
                    reasons.append(f"ext_err:{str(exc)[:40]}")

        if targets:
            # 跳过带模板占位符的分类url
            probe_urls = [u for u in targets if "{" not in u][:3]
            if probe_urls:
                alive = 0
                last_bad = ""
                for u in probe_urls:
                    try:
                        st, _, body = fetch_fn(u, 8)
                        bad = is_bad_target_page(st, body)
                        if bad is None:
                            alive += 1
                            break
                        last_bad = bad
                    except Exception as exc:
                        last_bad = f"ERR:{str(exc)[:40]}"
                if alive == 0:
                    reasons.append(f"target_down:{last_bad}")

        if reasons:
            return {"key": key, "name": name, "api": api, "reasons": reasons}
        return None

    with ThreadPoolExecutor(max_workers=max_workers) as ex:
        issues = [r for r in ex.map(_audit_one, sites) if r is not None]

    blocked_keys = sorted({
        item["key"]
        for item in issues
        if item["key"] and (
            item["key"] not in RESCUED_KEYS
            or _has_hard_block_reason(item.get("reasons") or [])
        )
    })
    return {
        "generated_at": datetime.now(timezone.utc).isoformat(),
        "total_type3": len(sites),
        "issue_count": len(issues),
        "issues": issues,
        "blocked_keys": blocked_keys,
    }


_HARD_BLOCK_REASONS = frozenset({"dangerous_jar", "native_guard_dexnative"})


def _has_hard_block_reason(reasons: list[str] | tuple[str, ...]) -> bool:
    return any(r in _HARD_BLOCK_REASONS for r in (reasons or ()))


TRANSIENT_REASON_PREFIXES = ("ext_err:", "target_down:ERR:", "jar_fetch:ERR:")


def is_hard_failure_reason(reason: str) -> bool:
    """区分确定性硬伤（立即拦截）与瞬态网络/TLS抖动（需连续2次失败才拦截）。"""
    r = str(reason or "").strip()
    return not any(r.startswith(p) for p in TRANSIENT_REASON_PREFIXES)


def apply_consecutive_block_policy(
    issues: list[dict[str, Any]],
    prev_streaks: dict[str, int],
    *,
    transient_threshold: int = 2,
) -> tuple[list[str], dict[str, int]]:
    blocked: set[str] = set()
    new_streaks: dict[str, int] = {}
    for item in issues:
        key = str(item.get("key") or "").strip()
        reasons = [str(x) for x in (item.get("reasons") or [])]
        if not key:
            continue
        if key in RESCUED_KEYS and not _has_hard_block_reason(reasons):
            continue
        if any(is_hard_failure_reason(r) for r in reasons):
            blocked.add(key)
            new_streaks[key] = max(transient_threshold, int(prev_streaks.get(key, 0)) + 1)
        else:
            streak = int(prev_streaks.get(key, 0)) + 1
            new_streaks[key] = streak
            if streak >= transient_threshold:
                blocked.add(key)
    return sorted(blocked), new_streaks


def merge_blocked_with_cooldown(
    newly_blocked: list[str],
    prev_blocked_until: dict[str, str],
    *,
    now_iso: str | None = None,
    cooldown_days: int = 7,
    force_block_keys: set[str] | None = None,
) -> tuple[list[str], dict[str, str]]:
    """防隔天震荡：已拉黑站点在冷却期内即使已从 ponyo.json 移除也保持拉黑；dangerous_jar 不受 RESCUED_KEYS 豁免。"""
    from datetime import timedelta
    hard_keys = set(force_block_keys or ())
    now_dt = (
        datetime.fromisoformat(str(now_iso).replace("Z", "+00:00"))
        if now_iso
        else datetime.now(timezone.utc)
    )
    if now_dt.tzinfo is None:
        now_dt = now_dt.replace(tzinfo=timezone.utc)
    new_until_iso = (now_dt + timedelta(days=cooldown_days)).isoformat()
    merged_until: dict[str, str] = {}
    for k, exp_raw in (prev_blocked_until or {}).items():
        key = str(k or "").strip()
        if not key or (key in RESCUED_KEYS and key not in hard_keys):
            continue
        try:
            exp_dt = datetime.fromisoformat(str(exp_raw).replace("Z", "+00:00"))
            if exp_dt.tzinfo is None:
                exp_dt = exp_dt.replace(tzinfo=timezone.utc)
            if exp_dt > now_dt:
                merged_until[key] = exp_dt.isoformat()
        except Exception:
            continue
    for k in newly_blocked:
        key = str(k or "").strip()
        if not key or (key in RESCUED_KEYS and key not in hard_keys):
            continue
        merged_until[key] = new_until_iso
    return sorted(merged_until.keys()), merged_until


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--subscription", default="/opt/ponyo-source-manager/subscription/ponyo.json")
    p.add_argument("--output", default="/opt/ponyo-source-manager/reports/type3-audit.json")
    p.add_argument("--block-out", default="/opt/ponyo-source-manager/data/type3-auto-block.json")
    p.add_argument("--state-file", default="/opt/ponyo-source-manager/data/type3-audit-state.json")
    p.add_argument("--cooldown-days", type=int, default=7)
    args = p.parse_args()

    state_path = Path(args.state_file)
    prev_streaks: dict[str, int] = {}
    prev_blocked_until: dict[str, str] = {}
    if state_path.is_file():
        try:
            prev_payload = json.loads(state_path.read_text(encoding="utf-8"))
            if isinstance(prev_payload.get("streaks"), dict):
                prev_streaks = {str(k): int(v) for k, v in prev_payload["streaks"].items()}
            if isinstance(prev_payload.get("blocked_until"), dict):
                prev_blocked_until = {str(k): str(v) for k, v in prev_payload["blocked_until"].items()}
        except Exception:
            prev_streaks = {}
            prev_blocked_until = {}

    data = json.loads(Path(args.subscription).read_text(encoding="utf-8"))
    report = audit_subscription(data)
    newly_blocked, new_streaks = apply_consecutive_block_policy(report["issues"], prev_streaks)
    danger_keys = {
        str(it.get("key") or "").strip()
        for it in (report.get("issues") or [])
        if _has_hard_block_reason(it.get("reasons") or [])
    }
    blocked_keys, new_blocked_until = merge_blocked_with_cooldown(
        newly_blocked,
        prev_blocked_until,
        now_iso=report["generated_at"],
        cooldown_days=args.cooldown_days,
        force_block_keys=danger_keys,
    )
    report["blocked_keys"] = blocked_keys
    report["newly_blocked_keys"] = newly_blocked
    report["transient_streaks"] = new_streaks

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    state_path.parent.mkdir(parents=True, exist_ok=True)
    state_path.write_text(
        json.dumps(
            {
                "generated_at": report["generated_at"],
                "streaks": new_streaks,
                "blocked_until": new_blocked_until,
            },
            ensure_ascii=False,
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )

    block_path = Path(args.block_out)
    block_path.parent.mkdir(parents=True, exist_ok=True)
    block_path.write_text(
        json.dumps(
            {
                "generated_at": report["generated_at"],
                "blocked_keys": blocked_keys,
                "force_blocked_keys": sorted(danger_keys),
            },
            ensure_ascii=False,
            indent=2,
        ) + "\n",
        encoding="utf-8",
    )
    print(f"[type3-audit] total={report['total_type3']} issues={report['issue_count']} newly_blocked={newly_blocked} auto_blocked={blocked_keys} streaks={new_streaks}")


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        try:
            from ponyo_source_manager.core.alerts import send_webhook_alert
            send_webhook_alert("type3 源审计失败", str(exc), level="error")
        except Exception:
            pass
        raise
