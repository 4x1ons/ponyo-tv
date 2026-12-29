#!/usr/bin/env python3
"""Shared source URL canonicalization and adult content pre-filtering helpers."""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Iterable
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit

from ponyo_source_manager.core.common import CONFIG_DIR

_GITHUB_PROXY_HOSTS = (
    "ghproxy.net",
    "gh-proxy.org",
    "gh-proxy.com",
    "ghfast.top",
    "mirror.ghproxy.com",
    "github.moeyy.xyz",
    "gh.927223.xyz",
)

_WEBDAV_HINT = re.compile(
    r"web\s*dav|webdav|dav\.|davcom|网盘|云盘|云盤|\[盘\]|\[盤\]", re.I
)

PURE_ADULT_HOST_SUBSTRINGS = (
    "apidanaizi",
    "shayuzy",
    "shayuapi",
    "jkunzyapi",
    "slapibf",
    "dadiapi",
    "18av",
    "sezy",
    "avzy",
    "madou",
    "hanime",
    "missav",
    "xingba222",
    "jipinvip",
    "mujiziyuan",
    "hsckzy",
    "apiyutu",
)

_MACCMS_HTTP_RE = re.compile(r"provide/vod|api\.php/provide", re.I)


def is_maccms_http_source(raw_type: object, raw_api: object) -> bool:
    """Return True when a source is an HTTP(S) MacCMS endpoint, including dirty type values."""
    api = str(raw_api or "").strip()
    if not api.lower().startswith(("http://", "https://")):
        return False
    type_str = str(raw_type).strip().lower() if raw_type is not None else ""
    if type_str in ("0", "1"):
        return True
    if type_str in ("", "none", "cms") and _MACCMS_HTTP_RE.search(api):
        return True
    return False

_NON_CONTENT_DENY_TOKENS = {"戏曲", "京剧", "越剧", "豫剧", "黄梅戏", "广场舞"}

_ADULT_TOKENS_CACHE: list[str] | None = None


def strip_github_proxy(url: str) -> str:
    """Unwrap common GitHub acceleration proxy URLs to canonical raw.githubusercontent.com."""
    raw = str(url or "").strip()
    if not raw:
        return raw
    try:
        parts = urlsplit(raw)
    except ValueError:
        return raw
    host = (parts.hostname or "").lower()
    if host == "raw.kkgithub.com":
        return urlunsplit(("https", "raw.githubusercontent.com", parts.path, parts.query, ""))
    if host in _GITHUB_PROXY_HOSTS:
        inner = parts.path.lstrip("/")
        if inner.startswith(("https://", "http://")):
            return strip_github_proxy(inner)
        if inner.startswith(("https:/", "http:/")):
            fixed = re.sub(r"^(https?:)/+", r"\1//", inner, count=1)
            return strip_github_proxy(fixed)
        if inner.startswith("raw.githubusercontent.com/"):
            return urlunsplit(("https", "raw.githubusercontent.com", "/" + inner.split("/", 1)[1], parts.query, ""))
    return raw


def canonical_api_key(api: str) -> str:
    """Return a canonical host+path key for deduplicating MacCMS / HTTP API mirrors."""
    raw = strip_github_proxy(str(api or "").strip())
    if not raw:
        return ""
    try:
        parts = urlsplit(raw)
    except ValueError:
        return raw.lower().rstrip("/")
    if parts.scheme not in ("http", "https") or not parts.hostname:
        return raw.lower().rstrip("/")
    host = parts.hostname.lower().removeprefix("www.")
    netloc = host if parts.port in (None, 80, 443) else f"{host}:{parts.port}"
    path = re.sub(r"/from/[^/]+", "", parts.path.lower())
    path = re.sub(r"/at/(?:json|xml)", "", path)
    path = path.rstrip("/")
    ignored_q = {"ac", "action", "wd", "ids", "pg", "page", "limit", "from", "at"}
    kept_q = [
        (k.lower(), v)
        for k, v in parse_qsl(parts.query)
        if k.lower() not in ignored_q
    ]
    query = urlencode(sorted(kept_q))
    return f"{netloc}{path}" + (f"?{query}" if query else "")


def load_adult_deny_tokens(categories_path: str | Path | None = None) -> list[str]:
    """Load adult deny tokens from config/categories.json (excluding opera/square-dance)."""
    global _ADULT_TOKENS_CACHE
    if categories_path is None and _ADULT_TOKENS_CACHE is not None:
        return _ADULT_TOKENS_CACHE
    path = Path(categories_path) if categories_path else (CONFIG_DIR / "categories.json")
    tokens: list[str] = []
    try:
        doc = json.loads(path.read_text(encoding="utf-8"))
        for item in doc.get("adult_deny") or []:
            tok = str(item).strip()
            if tok and tok not in _NON_CONTENT_DENY_TOKENS:
                tokens.append(tok)
    except Exception:
        pass
    if categories_path is None:
        _ADULT_TOKENS_CACHE = tokens
    return tokens


def is_adult_source(
    name: str = "",
    api: str = "",
    *,
    key: str = "",
    extra_tokens: Iterable[str] = (),
) -> bool:
    """Return True when a source name, key, or API host indicates adult content."""
    if has_explicit_adult_marker(name, key):
        return True
    api_lower = str(api or "").lower()
    try:
        host = (urlsplit(api_lower).hostname or "").lower()
    except ValueError:
        host = api_lower
    if any(marker in host for marker in PURE_ADULT_HOST_SUBSTRINGS):
        return True

    tokens = list(load_adult_deny_tokens())
    tokens.extend(str(t).strip() for t in extra_tokens if str(t).strip())
    if not tokens:
        return False

    text = f"{name or ''} {key or ''}"
    lowered = text.lower()
    matched = [t for t in tokens if t.lower() in lowered]
    if not matched:
        return False
    non_av = [t for t in matched if t.lower() != "av"]
    if not non_av and (_WEBDAV_HINT.search(text) or _WEBDAV_HINT.search(api or "")):
        # Still block explicit adult compounds even if "webdav"/"dav" appears in API/name
        if not any(c in lowered for c in ("黄av", "av资源", "成人av", "日本av", "国产av", "无码av")):
            return False
    return True


_EXPLICIT_ADULT_RE = re.compile(r"(黄\s*av|av\s*资源|成人\s*av|日本\s*av|国产\s*av|无码\s*av)", re.I)


def has_explicit_adult_marker(name: str = "", key: str = "") -> bool:
    return bool(_EXPLICIT_ADULT_RE.search(f"{name or ''} {key or ''}"))


DEAD_OR_BLOCKED_HOSTS = frozenset({
    "agentos-app.run",
    "hongniuzy2.com",
    "p2100.net",
    "subocaiji.com",
    "suboziyuan.net",
    "wyvod.com",
    "cj.jusj.top",
    "cmsyun2.qijiyun.vip",
    "apibdzy.com",
    "dd.jzcbed.xyz",
    "gnpt.net",
    "collect.wolongzyw.com",
    "api.000zy.com",
    "api.dbyunzy.com",
    "ukuzy.com",
    "8day.icu",
    "haowywz.com",
    "pz.v88.qzz.io",
    "rise.eu.org",
    # Live-audit adult & no-category XML dead sites
    "pgxdy.com",
    "xxibaozyw.com",
    "mozhuazy.com",
    "qilinzyz.com",
    # Unified adult/blocked hosts previously duplicated in generate_temp_subscription.py
    "xingba222.com",
    "jipinvip.com",
    "mujiziyuan07.com",
    "mujiziyuan00.com",
    "mujiziyuan.com",
    "hgyx.vip",
    "shayuapi.com",
    "shayuzy.com",
    "19q.cc",
    "hsckzy.xyz",
    "apiyutu.com",
})


def is_blocked_or_dead_api(api: str = "") -> bool:
    """Return True when an API URL matches a known dead or blocked host."""
    raw = str(api or "").strip().lower()
    if not raw.startswith(("http://", "https://")):
        return False
    try:
        host = (urlsplit(raw).hostname or "").lower().removeprefix("www.")
    except ValueError:
        return False
    if not host:
        return False
    return any(host == d or host.endswith("." + d) for d in DEAD_OR_BLOCKED_HOSTS)
