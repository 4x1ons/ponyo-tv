#!/usr/bin/env python3
"""Tests for DEX process-exit / System.exit detection across server audit scripts."""

from __future__ import annotations

import importlib.util
import io
import struct
import zipfile
from pathlib import Path

_SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"


def _load(name: str):
    spec = importlib.util.spec_from_file_location(name, _SCRIPTS_DIR / f"{name}.py")
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


_AUDIT = _load("audit_type3_sources")
_SYNC = _load("sync_spider_jar")
_GEN = _load("generate_temp_subscription")


def _build_minimal_dex(target_class: str, target_method: str) -> bytes:
    strings = ["Lcom/github/catvod/spider/Init;", target_class, target_method]
    header_size = 0x70
    str_off = header_size
    type_off = str_off + len(strings) * 4
    meth_off = type_off + 2 * 4
    tail_base = meth_off + 8

    tail = bytearray()
    str_data_offs = []
    for s in strings:
        str_data_offs.append(tail_base + len(tail))
        raw = s.encode("utf-8")
        tail.append(len(raw))
        tail.extend(raw)
        tail.append(0)

    buf = bytearray(tail_base + len(tail))
    buf[0:8] = b"dex\n035\x00"
    struct.pack_into("<II", buf, 0x38, len(strings), str_off)
    struct.pack_into("<II", buf, 0x40, 2, type_off)
    struct.pack_into("<II", buf, 0x58, 1, meth_off)

    for i, off in enumerate(str_data_offs):
        struct.pack_into("<I", buf, str_off + i * 4, off)
    struct.pack_into("<II", buf, type_off, 0, 1)
    struct.pack_into("<HHI", buf, meth_off, 1, 0, 2)
    buf[tail_base:] = tail
    return bytes(buf)


def _wrap_jar(dex_bytes: bytes) -> bytes:
    bio = io.BytesIO()
    with zipfile.ZipFile(bio, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("classes.dex", dex_bytes)
    return bio.getvalue()


def test_detects_system_exit_and_runtime_halt():
    sys_exit_jar = _wrap_jar(_build_minimal_dex("Ljava/lang/System;", "exit"))
    assert _AUDIT.is_dangerous_jar_bytes(sys_exit_jar) == (True, True, False)

    halt_jar = _wrap_jar(_build_minimal_dex("Ljava/lang/Runtime;", "halt"))
    assert _AUDIT.is_dangerous_jar_bytes(halt_jar) == (True, True, False)

    benign_jar = _wrap_jar(_build_minimal_dex("Ljava/lang/System;", "currentTimeMillis"))
    assert _AUDIT.is_dangerous_jar_bytes(benign_jar) == (True, False, False)


def test_sync_spider_jar_rejects_system_exit_dex():
    sys_exit_jar = _wrap_jar(_build_minimal_dex("Ljava/lang/System;", "exit"))
    report = _SYNC.audit_spider_jar(sys_exit_jar)
    assert report["approved"] is False
    assert any(f["rule_id"] == "jar-protected-init-killprocess" for f in report["findings"])


def test_dangerous_external_jar_patterns_block_pg_and_fxz():
    patterns = _GEN.DANGEROUS_EXTERNAL_JAR_PATTERNS
    assert any(p in "https://raw.githubusercontent.com/gaotianliuyun/gao/master/jar/pg.jar" for p in patterns)
    assert any(p in "https://gh-proxy.com/https://raw.githubusercontent.com/maoystv/6/refs/heads/main/jar/fxz250711.jar" for p in patterns)
