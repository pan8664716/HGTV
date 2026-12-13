#!/usr/bin/env python3
"""
Build local `.hgtvc` (content plugins) and, when enabled, `.hgtvk` (player
kernels) into an assets directory for Android debug builds
(`assets/debug-plugins/{content,kernels}/`).

This avoids needing to run release/publish flows or bump `versionCode` during
local development while preserving the production `DexClassLoader` boundary.

当前阶段动态播放内核已关闭，Gradle 调用时传 `--skip-kernels`：只打包内容插件，
内核源码与下面的 `build_kernels` 保留，恢复多内核时去掉该参数即可。
"""

from __future__ import annotations

import argparse
import base64
import glob
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile


KERNEL_SPECS = (
    {
        "id": "ijk",
        "factory": "IjkKernelFactory",
        "min_sdk": 19,
        "display": "IJKPlayer",
        "vendor": "blankyn / Bilibili ijkplayer",
        "desc": "IJKPlayer 软硬解内核",
        "abis": ["armeabi-v7a", "arm64-v8a"],
        "capabilities": ["mp4", "hls", "hevc", "speed", "surface", "texture", "audio_focus"],
        "behavior": {"seamless": "host_dual"},
    },
    {
        "id": "media3",
        "factory": "Media3KernelFactory",
        "min_sdk": 21,
        "display": "Media3",
        "vendor": "AndroidX Media3",
        "desc": "AndroidX Media3 内核",
        "abis": ["armeabi-v7a", "arm64-v8a"],
        "capabilities": [
            "mp4", "hls", "dash", "hevc", "av1", "hdr",
            "subtitle", "speed", "live", "drm", "surface", "texture", "audio_focus",
        ],
        "behavior": {"seamless": "native"},
    },
    {
        "id": "mpv",
        "factory": "MpvKernelFactory",
        "min_sdk": 26,
        "display": "MPV",
        "vendor": "mpv-android / jdtech",
        "desc": "libmpv 内核（Android 8.0+）",
        "abis": ["armeabi-v7a", "arm64-v8a"],
        "capabilities": [
            "mp4", "hls", "hevc", "av1", "hdr",
            "subtitle", "speed", "live", "surface", "texture", "audio_focus",
        ],
        "behavior": {"supportsConcurrentInstances": False, "seamless": "native"},
    },
)


def find_d8(sdk_dir: pathlib.Path, explicit: str | None) -> pathlib.Path:
    if explicit:
        candidate = pathlib.Path(explicit)
        if candidate.is_file():
            return candidate
    build_tools = sdk_dir / "build-tools"
    if build_tools.is_dir():
        versions = sorted(build_tools.iterdir(), key=lambda p: p.name, reverse=True)
        for ver_dir in versions:
            for name in ("d8", "d8.bat"):
                candidate = ver_dir / name
                if candidate.is_file():
                    return candidate
    which = shutil.which("d8")
    if which:
        return pathlib.Path(which)
    raise FileNotFoundError(f"Could not locate Android build-tools d8 under {sdk_dir}")


def run_d8(
    d8: pathlib.Path,
    min_api: int,
    android_jar: pathlib.Path,
    classpaths: list[pathlib.Path],
    inputs: list[pathlib.Path],
    dex_out_dir: pathlib.Path,
) -> pathlib.Path:
    dex_out_dir.mkdir(parents=True, exist_ok=True)
    cmd: list[str] = [str(d8), "--min-api", str(min_api), "--lib", str(android_jar)]
    for cp in classpaths:
        cmd.extend(["--classpath", str(cp)])
    cmd.extend(["--output", str(dex_out_dir)])
    cmd.extend(str(p) for p in inputs)
    subprocess.run(cmd, check=True)
    dex = dex_out_dir / "classes.dex"
    if not dex.is_file():
        raise RuntimeError(f"d8 did not produce classes.dex in {dex_out_dir}")
    return dex


def write_zip_package(
    dest: pathlib.Path,
    manifest_name: str,
    manifest_obj: dict,
    dex_file: pathlib.Path,
    native_root: pathlib.Path | None = None,
    extra_files: dict[str, bytes] | None = None,
) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".tmp")
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.writestr(manifest_name, json.dumps(manifest_obj, ensure_ascii=False, indent=2) + "\n")
        zf.write(dex_file, "classes.dex")
        for name, data in (extra_files or {}).items():
            zf.writestr(name, data)
        if native_root is not None and native_root.is_dir():
            for path in sorted(native_root.rglob("*.so")):
                rel = path.relative_to(native_root).as_posix()
                zf.write(path, rel)
    tmp.replace(dest)


def content_plugin_private_key(repo_root: pathlib.Path) -> str:
    key = os.environ.get("HGTV_CONTENT_PLUGIN_PRIVATE_KEY", "").strip()
    if key:
        return key
    props = repo_root / "tools/content-plugins/plugin-signing.properties"
    if not props.is_file():
        return ""
    for line in props.read_text(encoding="utf-8").splitlines():
        if line.startswith("privateKey="):
            return line.split("=", 1)[1].strip()
    return ""


def sign_content_dex(
    repo_root: pathlib.Path,
    dex_file: pathlib.Path,
    work: pathlib.Path,
) -> str | None:
    """按宿主 PluginTrust 的格式签名：SHA256withRSA + Base64 文本。"""
    key_b64 = content_plugin_private_key(repo_root)
    if not key_b64:
        print(
            "WARNING: content plugin signing key missing; hongguo debug plugin will be untrusted",
            file=sys.stderr,
        )
        return None
    key_der = base64.b64decode(key_b64)
    pem = work / "content-plugin-signing.pem"
    sig_der = work / "content-plugin.sig.der"
    pub_pem = work / "content-plugin-pub.pem"
    try:
        pem.write_bytes(
            b"-----BEGIN PRIVATE KEY-----\n"
            + base64.encodebytes(key_der).replace(b"\n", b"")
            + b"\n-----END PRIVATE KEY-----\n"
        )
        subprocess.run(
            ["openssl", "dgst", "-sha256", "-sign", str(pem), "-out", str(sig_der), str(dex_file)],
            check=True,
        )
        subprocess.run(
            ["openssl", "pkey", "-in", str(pem), "-pubout", "-out", str(pub_pem)],
            check=True,
        )
        subprocess.run(
            ["openssl", "dgst", "-sha256", "-verify", str(pub_pem), "-signature", str(sig_der), str(dex_file)],
            check=True,
        )
        return base64.b64encode(sig_der.read_bytes()).decode("ascii")
    except (OSError, subprocess.CalledProcessError) as error:
        # debug 包不应因为本机缺 openssl 或密钥损坏而整体构建失败；
        # 发布包的严格验签在 tools/content-plugins/build.sh 里。
        print(f"WARNING: content plugin signing failed: {error}", file=sys.stderr)
        return None
    finally:
        for path in (pem, sig_der, pub_pem):
            path.unlink(missing_ok=True)


def audit_hongguo_overlap(classes_dir: pathlib.Path, core_jar: pathlib.Path) -> None:
    plugin_classes = sorted(
        p.relative_to(classes_dir).as_posix()
        for p in classes_dir.rglob("*.class")
        if "$" not in p.name and p.name != "R.class"
    )
    with zipfile.ZipFile(core_jar) as jar:
        core_names = {
            n[:-4]
            for n in jar.namelist()
            if n.endswith(".class") and n.startswith("com/hgtv/star/core/")
        }
    overlap = [n for n in plugin_classes if n[:-4] in core_names]
    if overlap:
        raise RuntimeError("Plugin dex overlaps host core classes: " + ", ".join(overlap))


def build_hongguo(args: argparse.Namespace, work: pathlib.Path, out_dir: pathlib.Path, d8: pathlib.Path) -> None:
    ver_data = json.loads((args.repo_root / "tools/content-plugins/version.json").read_text(encoding="utf-8"))
    version = str(ver_data["version"])
    version_code = int(ver_data["versionCode"])

    classes_dir = work / "hongguo" / "classes"
    classes_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.hongguo_plugin_jar) as zf:
        for name in zf.namelist():
            if not name.endswith("/") and (
                name.startswith("com/hgtv/star/content/plugin/hongguo/")
                or name.startswith("com/hgtv/star/core/")
            ):
                target = classes_dir / name
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(zf.read(name))
    with zipfile.ZipFile(args.hongguo_sign_jar) as zf:
        zf.extractall(classes_dir)

    audit_hongguo_overlap(classes_dir, args.core_jar)
    class_files = sorted(classes_dir.rglob("*.class"))
    if not class_files:
        raise RuntimeError("No classes found for hongguo content plugin")

    dex_file = run_d8(
        d8=d8,
        min_api=19,
        android_jar=args.android_jar,
        classpaths=[args.content_api_jar, args.hongguo_plugin_jar, args.hongguo_sign_jar, args.core_jar],
        inputs=class_files,
        dex_out_dir=work / "hongguo" / "dex",
    )
    manifest = {
        "id": "hongguo",
        "name": "红果短剧",
        "version": version,
        "versionCode": version_code,
        "apiVersion": 1,
        "minSdk": 19,
        "entryClass": "com.hgtv.star.content.plugin.hongguo.HongguoPlugin",
        "trusted": True,
        "capabilities": [
            "home", "catalog", "detail", "search", "suggest", "hot_search",
            "filters", "related", "playback", "danmaku", "account",
            "recommend", "rank", "author", "reservation", "settings",
        ],
        "description": "红果短剧内容源；首页、分类、详情、搜索、播放、弹幕与账号能力由插件实现。",
        "homepage": "https://github.com/pan8664716/HGTV-content-plugins",
    }
    signature = sign_content_dex(args.repo_root, dex_file, work / "hongguo")
    write_zip_package(
        out_dir / "hongguo.hgtvc",
        "plugin.json",
        manifest,
        dex_file,
        extra_files={"plugin.sig": signature.encode("ascii")} if signature else None,
    )


def build_huangguo(args: argparse.Namespace, work: pathlib.Path, out_dir: pathlib.Path, d8: pathlib.Path) -> None:
    ver_data = json.loads((args.repo_root / "tools/huangguo-content-plugin/version.json").read_text(encoding="utf-8"))
    version = str(ver_data["version"])
    version_code = int(ver_data["versionCode"])

    classes_dir = work / "huangguo" / "classes"
    classes_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.huangguo_plugin_jar) as zf:
        zf.extractall(classes_dir)
    class_files = sorted(classes_dir.rglob("*.class"))
    if not class_files:
        raise RuntimeError("No classes found for huangguo content plugin")

    dex_file = run_d8(
        d8=d8,
        min_api=19,
        android_jar=args.android_jar,
        classpaths=[args.content_api_jar, args.huangguo_plugin_jar],
        inputs=class_files,
        dex_out_dir=work / "huangguo" / "dex",
    )
    manifest = {
        "id": "huangguo",
        "name": "黄果短剧",
        "version": version,
        "versionCode": version_code,
        "apiVersion": 1,
        "minSdk": 19,
        "entryClass": "com.hgtv.star.content.plugin.huangguo.HuangguoPlugin",
        "trusted": False,
        "capabilities": [
            "home", "catalog", "detail", "search", "suggest", "hot_search",
            "filters", "related", "playback", "recommend", "rank",
        ],
        "description": "黄果短剧官方内容源。",
        "homepage": "https://github.com/pan8664716/HGTV-content-plugins",
    }
    write_zip_package(out_dir / "huangguo.hgtvc", "plugin.json", manifest, dex_file)


def parse_kernel_factory_version(factory_path: pathlib.Path) -> tuple[str, int]:
    text = factory_path.read_text(encoding="utf-8")
    ver_match = re.search(r'\.versionName\("([^"]+)"\)', text)
    code_match = re.search(r'\.versionCode\((\d+)L?\)', text)
    if not ver_match or not code_match:
        raise RuntimeError(f"Failed to read versionName/versionCode from {factory_path}")
    return ver_match.group(1), int(code_match.group(1))


def kernel_dep_jars(spec_id: str, jars_dir: pathlib.Path) -> list[pathlib.Path]:
    if not jars_dir.is_dir():
        return []
    jars = sorted(jars_dir.glob("*.jar"))
    if spec_id == "ijk":
        return [j for j in jars if j.name.startswith("ijkplayer-java-")]
    if spec_id == "mpv":
        return [j for j in jars if j.name.startswith("libmpv-")]
    if spec_id == "media3":
        return [
            j for j in jars
            if not j.name.startswith(("kotlin-stdlib", "ijkplayer-", "libmpv-"))
        ]
    return []


def resolve_kernel_native_dir(
    repo_root: pathlib.Path,
    spec_id: str,
    work: pathlib.Path,
) -> pathlib.Path | None:
    if spec_id not in ("ijk", "mpv"):
        return None
    cached = repo_root / "tools/player-kernels/work/build" / spec_id / "native"
    if cached.is_dir() and any(cached.rglob("*.so")):
        return cached
    engine_list = repo_root / "tools/player-kernels/work/engine-paths.txt"
    if engine_list.is_file():
        aar_prefix = "ijkplayer-ex_so-" if spec_id == "ijk" else "libmpv-"
        for line in engine_list.read_text(encoding="utf-8").splitlines():
            p = pathlib.Path(line.strip())
            if p.name.startswith(aar_prefix) and p.name.endswith(".aar") and p.is_file():
                native_out = work / spec_id / "native"
                with zipfile.ZipFile(p) as zf:
                    for name in zf.namelist():
                        for abi in ("arm64-v8a", "armeabi-v7a"):
                            prefix = f"jni/{abi}/"
                            if name.startswith(prefix) and name.endswith(".so"):
                                dst = native_out / "lib" / abi / pathlib.Path(name).name
                                dst.parent.mkdir(parents=True, exist_ok=True)
                                dst.write_bytes(zf.read(name))
                if native_out.is_dir() and any(native_out.rglob("*.so")):
                    return native_out
    prebuilt = sorted((repo_root / "tools/player-kernels/output").glob(f"{spec_id}-*.hgtvk"))
    if prebuilt:
        native_out = work / spec_id / "native"
        with zipfile.ZipFile(prebuilt[-1]) as zf:
            for name in zf.namelist():
                if name.startswith("lib/") and name.endswith(".so"):
                    dst = native_out / name
                    dst.parent.mkdir(parents=True, exist_ok=True)
                    dst.write_bytes(zf.read(name))
        if native_out.is_dir() and any(native_out.rglob("*.so")):
            return native_out
    return None


def build_kernels(args: argparse.Namespace, work: pathlib.Path, out_dir: pathlib.Path, d8: pathlib.Path) -> None:
    jars_dir = args.repo_root / "tools/player-kernels/work/build/jars"
    out_dir.mkdir(parents=True, exist_ok=True)
    for spec in KERNEL_SPECS:
        spec_id = spec["id"]
        src_dir = args.repo_root / "android" / f"player-{spec_id}" / "src/main/java/com/hgtv/kernel" / spec_id
        java_files = sorted(src_dir.glob("*.java"))
        deps = kernel_dep_jars(spec_id, jars_dir)
        native_dir = resolve_kernel_native_dir(args.repo_root, spec_id, work)
        needs_native = spec_id in ("ijk", "mpv")

        if java_files and deps and (not needs_native or native_dir is not None):
            classes_dir = work / spec_id / "classes"
            classes_dir.mkdir(parents=True, exist_ok=True)
            cp = os.pathsep.join([str(args.android_jar), str(args.player_api_jar), *(str(d) for d in deps)])
            subprocess.run(
                [
                    "javac", "-source", "8", "-target", "8", "-encoding", "UTF-8",
                    "-Xlint:-options", "-classpath", cp, "-d", str(classes_dir),
                    *(str(f) for f in java_files),
                ],
                check=True,
            )
            plugin_jar = work / spec_id / "plugin.jar"
            with zipfile.ZipFile(plugin_jar, "w", compression=zipfile.ZIP_STORED) as zf:
                for cls in sorted(classes_dir.rglob("*.class")):
                    zf.write(cls, cls.relative_to(classes_dir).as_posix())
            dex_file = run_d8(
                d8=d8,
                min_api=spec["min_sdk"],
                android_jar=args.android_jar,
                classpaths=[args.player_api_jar],
                inputs=[plugin_jar, *deps],
                dex_out_dir=work / spec_id / "dex",
            )
            ver_name, ver_code = parse_kernel_factory_version(src_dir / f"{spec['factory']}.java")
            manifest = {
                "schema": 1,
                "id": spec_id,
                "name": spec["display"],
                "versionName": ver_name,
                "versionCode": ver_code,
                "apiVersion": 1,
                "minSdk": spec["min_sdk"],
                "abis": spec["abis"],
                "entryClass": f"com.hgtv.kernel.{spec_id}.{spec['factory']}",
                "vendor": spec["vendor"],
                "capabilities": spec["capabilities"],
                "description": spec["desc"],
            }
            if "behavior" in spec:
                manifest["behavior"] = spec["behavior"]
            write_zip_package(
                out_dir / f"{spec_id}.hgtvk",
                "kernel.json",
                manifest,
                dex_file,
                native_root=native_dir,
            )
            continue

        prebuilt = sorted((args.repo_root / "tools/player-kernels/output").glob(f"{spec_id}-*.hgtvk"))
        if prebuilt:
            shutil.copy2(prebuilt[-1], out_dir / f"{spec_id}.hgtvk")
        else:
            raise RuntimeError(
                f"Cannot build or find prebuilt debug kernel plugin for '{spec_id}'. "
                "Run tools/player-kernels/build.sh once to cache engine dependencies."
            )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo-root", type=pathlib.Path, required=True)
    parser.add_argument("--sdk-dir", type=pathlib.Path, required=True)
    parser.add_argument("--android-jar", type=pathlib.Path, required=True)
    parser.add_argument("--d8", default=None)
    parser.add_argument("--content-api-jar", type=pathlib.Path, required=True)
    parser.add_argument("--core-jar", type=pathlib.Path, required=True)
    parser.add_argument("--hongguo-sign-jar", type=pathlib.Path, required=True)
    parser.add_argument("--hongguo-plugin-jar", type=pathlib.Path, required=True)
    parser.add_argument("--huangguo-plugin-jar", type=pathlib.Path, required=True)
    parser.add_argument("--player-api-jar", type=pathlib.Path)
    parser.add_argument(
        "--skip-kernels",
        action="store_true",
        help="只打包内容插件；动态播放内核当前阶段不进入 debug assets",
    )
    parser.add_argument("--output-dir", type=pathlib.Path, required=True)
    args = parser.parse_args()

    d8 = find_d8(args.sdk_dir, args.d8)
    content_out = args.output_dir / "debug-plugins" / "content"
    kernels_out = args.output_dir / "debug-plugins" / "kernels"

    with tempfile.TemporaryDirectory(prefix="hgtv-debug-plugins-") as tmp:
        work = pathlib.Path(tmp)
        build_hongguo(args, work, content_out, d8)
        build_huangguo(args, work, content_out, d8)
        if not args.skip_kernels:
            if args.player_api_jar is None:
                parser.error("--player-api-jar is required unless --skip-kernels is set")
            build_kernels(args, work, kernels_out, d8)

    return 0


if __name__ == "__main__":
    sys.exit(main())
