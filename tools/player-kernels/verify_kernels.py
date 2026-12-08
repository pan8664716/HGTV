#!/usr/bin/env python3
"""Build-time smoke checks for .hgtvk packages and player-kernels.json."""

import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path


def fail(message: str) -> None:
    raise SystemExit(message)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while True:
            block = stream.read(64 * 1024)
            if not block:
                break
            digest.update(block)
    return digest.hexdigest()


def factory_file(root: Path, kernel: str) -> Path | None:
    name = {"ijk": "IjkKernelFactory", "media3": "Media3KernelFactory", "mpv": "MpvKernelFactory",
            "exo": "ExoKernelFactory", "system": "SystemKernelFactory"}[kernel]
    base = root / "android" / f"player-{kernel}"
    for suffix in (".java", ".kt"):
        path = base / "src" / "main" / ("java" if kernel != "system" else "kotlin") / "com" / "hgtv" / "kernel" / kernel / f"{name}{suffix}"
        if path.is_file():
            return path
    return None


def expected_seamless(kernel: str) -> str:
    return {"exo": "native", "media3": "native", "mpv": "native",
            "system": "host_dual", "ijk": "host_dual"}[kernel]


def main(out_dir: str, repo_root: str) -> None:
    out = Path(out_dir)
    root = Path(repo_root)
    catalog_path = out / "player-kernels.json"
    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    seen = set()
    for entry in catalog.get("kernels", []):
        kernel_id = entry["id"]
        if kernel_id in seen:
            fail(f"目录里有重复内核：{kernel_id}")
        seen.add(kernel_id)
        package = out / Path(entry["url"]).name
        if not package.is_file():
            fail(f"缺少内核包：{package}")
        actual_hash = sha256(package)
        if actual_hash != entry["sha256"]:
            fail(f"SHA256 不一致：{package}")
        if package.stat().st_size != entry["sizeBytes"]:
            fail(f"sizeBytes 不一致：{package}")
        with zipfile.ZipFile(package) as archive:
            names = set(archive.namelist())
            for required in ("kernel.json", "classes.dex"):
                if required not in names:
                    fail(f"{package.name} 缺少 {required}")
            manifest = json.loads(archive.read("kernel.json").decode("utf-8"))
            fields = (
                ("id", kernel_id), ("versionName", entry["versionName"]),
                ("versionCode", entry["versionCode"]), ("apiVersion", entry["apiVersion"]),
                ("minSdk", entry["minSdk"]), ("entryClass", entry["entryClass"]),
            )
            for field, expected in fields:
                if manifest.get(field) != expected:
                    fail(f"{package.name} manifest.{field}={manifest.get(field)}，目录={expected}")
            if manifest.get("abis") != entry["abis"]:
                fail(f"{package.name} ABI 不一致")
            if manifest.get("capabilities") != entry["capabilities"]:
                fail(f"{package.name} capabilities 不一致")
            behavior = manifest.get("behavior") or {}
            if behavior.get("seamless") != expected_seamless(kernel_id):
                fail(f"{package.name} seamless 行为不一致")
            factory = factory_file(root, kernel_id)
            if factory is None:
                fail(f"找不到 {kernel_id} KernelFactory")
            source = factory.read_text(encoding="utf-8")
            # Exo/System 的插件版本刻意独立于内置工厂版本，改插件版本不能抬高 APK 内置版本。
            if kernel_id not in {"exo", "system"}:
                version_name = re.search(r"\.versionName\(\"([^\"]+)\"\)", source)
                version_code = re.search(r"\.versionCode\(([0-9]+)L?\)", source)
                if version_name and manifest["versionName"] != version_name.group(1):
                    fail(f"{kernel_id} factory versionName 与 manifest 不一致")
                if version_code and str(manifest["versionCode"]) != version_code.group(1):
                    fail(f"{kernel_id} factory versionCode 与 manifest 不一致")
            if manifest["entryClass"].split(".")[:-1] != ["com", "hgtv", "kernel", kernel_id]:
                fail(f"{package.name} entryClass 包名不正确")
            if kernel_id in {"ijk", "mpv"}:
                native = [name for name in names if name.startswith("lib/arm64-v8a/") and name.endswith(".so")]
                if not native:
                    fail(f"{package.name} 缺少 arm64-v8a native 库")
            if entry["minSdk"] >= 26 and not {"arm64-v8a", "armeabi-v7a"}.issubset(entry["abis"]):
                fail(f"{kernel_id} ABI 列表不完整")
    expected_ids = {"exo", "system", "ijk", "media3", "mpv"}
    missing = expected_ids - seen
    if missing:
        fail(f"目录缺少内核：{sorted(missing)}")
    print(f"kernels verified: {len(seen)} packages")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("usage: verify_kernels.py <output-dir> <repo-root>")
    main(sys.argv[1], sys.argv[2])
