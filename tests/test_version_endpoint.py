from __future__ import annotations

import asyncio
import json
from pathlib import Path

import pytest
from fastapi import HTTPException

from ponyo_source_manager.api import children


def test_version_json_endpoint_returns_manifest_no_store(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    manifest = {
        "version_code": 202612251,
        "version_name": "Ponyo-20261225-jx3.0.3",
        "apk_url": "https://github.com/darkings/lat3ncy-tvbox/releases/latest",
        "sha256": "0" * 64,
        "notes": "test",
        "force": False,
    }
    target = tmp_path / "version.json"
    target.write_text(json.dumps(manifest), encoding="utf-8")
    monkeypatch.setattr(children, "SUB_DIR", tmp_path)

    resp = asyncio.run(children.app_version_manifest())
    assert resp.status_code == 200
    assert resp.headers.get("cache-control") == "no-store"
    assert Path(resp.path) == target


def test_version_json_endpoint_404_when_missing(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(children, "SUB_DIR", tmp_path)

    with pytest.raises(HTTPException) as exc:
        asyncio.run(children.app_version_manifest())
    assert exc.value.status_code == 404


def test_release_apk_endpoint_serves_valid_apk_and_blocks_traversal(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    rel_dir = tmp_path / "releases"
    rel_dir.mkdir()
    apk = rel_dir / "PonyoTV-3.0.4-20261228-java64-release.apk"
    apk.write_bytes(b"PK\x03\x04dummy")
    monkeypatch.setattr(children, "SUB_DIR", tmp_path)

    resp = asyncio.run(children.download_release_apk(apk.name))
    assert resp.status_code == 200
    assert resp.media_type == "application/vnd.android.package-archive"
    assert Path(resp.path) == apk

    with pytest.raises(HTTPException) as exc_bad:
        asyncio.run(children.download_release_apk("../ponyo.json"))
    assert exc_bad.value.status_code == 400

    with pytest.raises(HTTPException) as exc_404:
        asyncio.run(children.download_release_apk("PonyoTV-9.9.9-missing.apk"))
    assert exc_404.value.status_code == 404


def test_epg_proxy_caches_and_falls_back_cleanly(monkeypatch: pytest.MonkeyPatch) -> None:
    children._EPG_CACHE.clear()
    calls: list[tuple[str, str]] = []

    async def fake_fetch(ch: str, date_str: str):
        calls.append((ch, date_str))
        if ch == "CCTV1":
            return {"channel_name": "CCTV1", "date": date_str, "epg_data": [{"title": "新闻联播", "start": "19:00", "end": "19:30"}]}
        return None

    monkeypatch.setattr(children, "_fetch_epg_upstream", fake_fetch)

    r1 = asyncio.run(children.epg_diyp_proxy(ch="CCTV1", date="2026-12-28"))
    r2 = asyncio.run(children.epg_diyp_proxy(ch="CCTV1", date="2026-12-28"))
    assert r1.status_code == 200
    assert r2.status_code == 200
    assert json.loads(r1.body.decode("utf-8"))["epg_data"][0]["title"] == "新闻联播"
    assert len(calls) == 1  # second call served from TTL cache

    r_empty = asyncio.run(children.epg_diyp_proxy(ch="MISSING", date="2026-12-28"))
    assert r_empty.status_code == 200
    body = json.loads(r_empty.body.decode("utf-8"))
    assert body == {"channel_name": "MISSING", "date": "2026-12-28", "epg_data": []}
    assert r_empty.headers.get("cache-control") == "public, max-age=60"
