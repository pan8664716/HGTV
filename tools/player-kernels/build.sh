#!/usr/bin/env bash
# Build the dynamic playback kernels (.hgtvk) used by HGTV.
# Exo / System are also built as plugins here; the APK keeps the same code as the
# built-in fallback, so a plugin only wins when its versionCode is higher.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
KROOT="$ROOT/tools/player-kernels"
WORK="$KROOT/work"
OUT="$KROOT/output"
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
PLAYER_API_JAR="$ROOT/android/player-api/build/intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar"
PLAYER_EXO_JAR="$ROOT/android/player-exo/build/intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar"
PLAYER_SYSTEM_JAR="$ROOT/android/player-system/build/intermediates/compile_library_classes_jar/debug/bundleLibCompileToJarDebug/classes.jar"
PLUGIN_VERSIONS="$KROOT/plugin-versions.json"
ENGINE_LIST="$WORK/engine-paths.txt"

if [[ ! -f "$ANDROID_JAR" ]]; then
  echo "android.jar not found: $ANDROID_JAR" >&2
  exit 1
fi
if [[ ! -f "$PLAYER_API_JAR" || ! -f "$PLAYER_EXO_JAR" || ! -f "$PLAYER_SYSTEM_JAR" ]]; then
  echo "编译 :player-api / :player-exo / :player-system …"
  JAVA_HOME="${JAVA_HOME:-/opt/homebrew/Cellar/openjdk@17/17.0.20.1/libexec/openjdk.jdk/Contents/Home}" \
    "$ROOT/android/gradlew" -p "$ROOT/android" \
    :player-api:assembleDebug :player-exo:assembleDebug :player-system:assembleDebug \
    --console=plain
fi

# 版本号只以各内核工厂为准：发布脚本递增工厂里的 versionName / versionCode，
# 这里读同一份值写进 kernel.json 与目录，避免两处版本对不上。
kernel_src() {
  local java="$ROOT/android/player-$1/src/main/java/com/hgtv/kernel/$1"
  if [[ -d "$java" ]]; then
    echo "$java"
  else
    echo "$ROOT/android/player-$1/src/main/kotlin/com/hgtv/kernel/$1"
  fi
}
factory_file() {
  local dir
  dir="$(kernel_src "$1")"
  if [[ -f "$dir/$2.java" ]]; then
    echo "$dir/$2.java"
  elif [[ -f "$dir/$2.kt" ]]; then
    echo "$dir/$2.kt"
  else
    echo "$dir/$2.java"
  fi
}
factory_version_name() {
  sed -n 's/.*\.versionName("\([^"]*\)").*/\1/p' "$(factory_file "$1" "$2")" | head -1
}
factory_version_code() {
  sed -n 's/.*\.versionCode(\([0-9][0-9]*\)L\{0,1\}).*/\1/p' "$(factory_file "$1" "$2")" | head -1
}
# Exo / System 同时是内置内核：插件版本不能跟工厂版本共用，否则改插件版本
# 会把 APK 里的内置版本一起抬高，客户端永远看不到更新。这里从独立配置读取。
plugin_version_field() {
  [[ -f "$PLUGIN_VERSIONS" ]] || return 0
  python3 - "$PLUGIN_VERSIONS" "$1" "$2" <<'PY'
import json, sys
try:
    data = json.load(open(sys.argv[1], encoding="utf-8"))
    value = data["kernels"][sys.argv[2]][sys.argv[3]]
    print(value)
except Exception:
    pass
PY
}
IJK_VERSION="$(factory_version_name ijk IjkKernelFactory)"
IJK_VERSION_CODE="$(factory_version_code ijk IjkKernelFactory)"
MEDIA3_VERSION="$(factory_version_name media3 Media3KernelFactory)"
MEDIA3_VERSION_CODE="$(factory_version_code media3 Media3KernelFactory)"
MPV_VERSION="$(factory_version_name mpv MpvKernelFactory)"
MPV_VERSION_CODE="$(factory_version_code mpv MpvKernelFactory)"
EXO_VERSION="$(plugin_version_field exo versionName)"
EXO_VERSION="${EXO_VERSION:-$(factory_version_name exo ExoKernelFactory)}"
EXO_VERSION_CODE="$(plugin_version_field exo versionCode)"
EXO_VERSION_CODE="${EXO_VERSION_CODE:-$(factory_version_code exo ExoKernelFactory)}"
SYSTEM_VERSION="$(plugin_version_field system versionName)"
SYSTEM_VERSION="${SYSTEM_VERSION:-$(factory_version_name system SystemKernelFactory)}"
SYSTEM_VERSION_CODE="$(plugin_version_field system versionCode)"
SYSTEM_VERSION_CODE="${SYSTEM_VERSION_CODE:-$(factory_version_code system SystemKernelFactory)}"
for pair in \
  "ijk:$IJK_VERSION:$IJK_VERSION_CODE" \
  "media3:$MEDIA3_VERSION:$MEDIA3_VERSION_CODE" \
  "mpv:$MPV_VERSION:$MPV_VERSION_CODE" \
  "exo:$EXO_VERSION:$EXO_VERSION_CODE" \
  "system:$SYSTEM_VERSION:$SYSTEM_VERSION_CODE"; do
  IFS=: read -r name version code <<< "$pair"
  if [[ -z "$version" || -z "$code" ]]; then
    echo "读不到 $name 的版本号（android/player-$name/**/*KernelFactory）" >&2
    exit 1
  fi
done
export IJK_VERSION IJK_VERSION_CODE MEDIA3_VERSION MEDIA3_VERSION_CODE MPV_VERSION MPV_VERSION_CODE
export EXO_VERSION EXO_VERSION_CODE SYSTEM_VERSION SYSTEM_VERSION_CODE

if [[ ! -s "$ENGINE_LIST" ]]; then
  mkdir -p "$WORK"
  JAVA_HOME="${JAVA_HOME:-/opt/homebrew/Cellar/openjdk@17/17.0.20.1/libexec/openjdk.jdk/Contents/Home}" \
    "$ROOT/android/gradlew" -p "$KROOT/resolver" printEngine --console=plain \
    | grep '^/' > "$ENGINE_LIST"
fi

rm -rf "$WORK/build" "$OUT"
mkdir -p "$WORK/build/jars" "$OUT"

ENGINES=()
while IFS= read -r line; do
  [[ "$line" == /* ]] && ENGINES+=("$line")
done < "$ENGINE_LIST"
IJK_JAVA_AAR=""
IJK_SO_AAR=""
MPV_AAR=""

for file in "${ENGINES[@]}"; do
  name="$(basename "$file")"
  case "$file" in
    *.aar)
      key="${name%.aar}"
      mkdir -p "$WORK/build/jars"
      if unzip -p "$file" classes.jar > "$WORK/build/jars/$key.jar" 2>/dev/null; then
        :
      else
        rm -f "$WORK/build/jars/$key.jar"
      fi
      ;;
    *.jar)
      cp "$file" "$WORK/build/jars/$name"
      ;;
  esac
  case "$name" in
    ijkplayer-java-*.aar) IJK_JAVA_AAR="$file" ;;
    ijkplayer-ex_so-*.aar) IJK_SO_AAR="$file" ;;
    libmpv-*.aar) MPV_AAR="$file" ;;
  esac
done

if [[ -z "$IJK_JAVA_AAR" || -z "$IJK_SO_AAR" || -z "$MPV_AAR" ]]; then
  echo "engine AARs missing (ijk/java, ijk/so, mpv)" >&2
  exit 1
fi

IJK_JAR="$WORK/build/jars/$(basename "$IJK_JAVA_AAR" .aar).jar"
MPV_JAR="$WORK/build/jars/$(basename "$MPV_AAR" .aar).jar"

MEDIA3_JARS=()
for jar in "$WORK/build/jars"/*.jar; do
  base="$(basename "$jar")"
  case "$base" in
    kotlin-stdlib*) continue ;;
    ijkplayer-*) continue ;;
    libmpv-*) continue ;;
  esac
  MEDIA3_JARS+=("$jar")
done

compile_plugin_classes() {
  local name="$1"
  local classpath="$2"
  # 源码放在 android/player-<id> 下，与 :player-exo 同一套模块形状；
  # 这些模块**不注册**到 settings.gradle.kts，只由本脚本编译。
  local src="$ROOT/android/player-$name/src/main/java/com/hgtv/kernel/$name"
  local classes="$WORK/build/$name/classes"
  mkdir -p "$classes"
  javac -source 8 -target 8 -Xlint:-options \
    -classpath "$ANDROID_JAR:$PLAYER_API_JAR:$classpath" \
    -d "$classes" "$src"/*.java
  jar cf "$WORK/build/$name/plugin.jar" -C "$classes" .
}

dex_plugin() {
  local name="$1"
  local min_api="$2"
  local classpath="$3"
  shift 3
  local dex="$WORK/build/$name/dex"
  mkdir -p "$dex"
  local -a inputs=("$WORK/build/$name/plugin.jar")
  inputs+=("$@")
  # d8 的 --classpath 只接受单个路径；依赖 jar 作为输入一起 dex。
  d8 --min-api "$min_api" --lib "$ANDROID_JAR" --classpath "$PLAYER_API_JAR" --output "$dex" \
    "${inputs[@]}"
}

compile_plugin() {
  local name="$1"
  local min_api="$2"
  local classpath="$3"
  compile_plugin_classes "$name" "$classpath"
  local -a cp_array
  IFS=':' read -r -a cp_array <<< "$classpath"
  dex_plugin "$name" "$min_api" "$classpath" "${cp_array[@]}"
}

package_kernel() {
  local name="$1"
  local version="$2"
  local min_api="$3"
  local abis="$4"
  local capabilities="$5"
  local version_code_override="${6:-}"
  local pkg="$WORK/build/$name/pkg"
  local display version_code entry vendor desc
  case "$name" in
    ijk)
      display="IJKPlayer"; entry="IjkKernelFactory"
      vendor="blankyn / Bilibili ijkplayer"; desc="IJKPlayer 软硬解内核" ;;
    media3)
      display="Media3"; entry="Media3KernelFactory"
      vendor="AndroidX Media3"; desc="AndroidX Media3 内核" ;;
    mpv)
      display="MPV"; entry="MpvKernelFactory"
      vendor="mpv-android / jdtech"; desc="libmpv 内核（Android 8.0+）" ;;
    exo)
      display="ExoPlayer"; entry="ExoKernelFactory"
      vendor="Google"; desc="ExoPlayer 插件版" ;;
    system)
      display="系统"; entry="SystemKernelFactory"
      vendor="Android"; desc="系统 MediaPlayer 插件版" ;;
  esac
  if [[ -n "$version_code_override" ]]; then
    version_code="$version_code_override"
  else
    version_code="$(factory_version_code "$name" "$entry")"
  fi
  rm -rf "$pkg"
  mkdir -p "$pkg"
  cp "$WORK/build/$name/dex/classes.dex" "$pkg/classes.dex"
  cat > "$pkg/kernel.json" <<EOF
{
  "schema": 2,
  "id": "$name",
  "name": "$display",
  "versionName": "$version",
  "versionCode": $version_code,
  "apiVersion": 1,
  "minSdk": $min_api,
  "abis": [$abis],
  "entryClass": "com.hgtv.kernel.$name.$entry",
  "vendor": "$vendor",
  "capabilities": [$capabilities],
  "behavior": $(kernel_behavior_json "$name"),
  "description": "$desc"
}
EOF
  if [[ -d "$WORK/build/$name/native" ]]; then
    cp -R "$WORK/build/$name/native/." "$pkg/"
  fi
  (cd "$pkg" && zip -qr "$OUT/$name-$version.hgtvk" .)
}

# schema 2：behavior 全字段显式声明，宿主不再按内核 id 推断。
# 取值必须与对应 *KernelFactory.descriptor() 的声明保持一致——
# 改工厂行为时同步改这里，宿主的 KernelModels 等元数据消费点才不会漂移。
kernel_behavior_json() {
  case "$1" in
    exo|media3)
      echo '{"seamless":"native","supportsDirectStreamProvider":true,"supportsConcurrentInstances":true,"instantNativeFrame":true,"needsFrameHeartbeat":false,"legacyHostDualSeamless":false}' ;;
    mpv)
      echo '{"seamless":"native","supportsDirectStreamProvider":false,"supportsConcurrentInstances":false,"requiresSurfaceBeforePrepare":true,"instantNativeFrame":false,"needsFrameHeartbeat":true,"legacyHostDualSeamless":false}' ;;
    ijk)
      echo '{"seamless":"host_dual","supportsDirectStreamProvider":true,"supportsConcurrentInstances":true,"instantNativeFrame":true,"needsFrameHeartbeat":true,"legacyHostDualSeamless":true}' ;;
    system)
      # directStream 的 SDK>=M 条件由运行时工厂描述符表达；manifest 层声明 true
      # 只作为元数据（片源构建始终读工厂真值，不读 manifest）。
      echo '{"seamless":"host_dual","supportsDirectStreamProvider":true,"supportsConcurrentInstances":true,"instantNativeFrame":true,"needsFrameHeartbeat":true,"legacyHostDualSeamless":true}' ;;
    *)
      echo '{"seamless":"none","supportsDirectStreamProvider":false,"supportsConcurrentInstances":true,"instantNativeFrame":false,"needsFrameHeartbeat":false,"legacyHostDualSeamless":false}' ;;
  esac
}

# IJK
IJK_CLASSES="$IJK_JAR"
compile_plugin ijk 19 "$IJK_CLASSES"
mkdir -p "$WORK/build/ijk/native/lib/arm64-v8a" "$WORK/build/ijk/native/lib/armeabi-v7a"
unzip -j -o "$IJK_SO_AAR" 'jni/arm64-v8a/*.so' -d "$WORK/build/ijk/native/lib/arm64-v8a" >/dev/null
unzip -j -o "$IJK_SO_AAR" 'jni/armeabi-v7a/*.so' -d "$WORK/build/ijk/native/lib/armeabi-v7a" >/dev/null
package_kernel ijk "$IJK_VERSION" 19 '"armeabi-v7a","arm64-v8a"' '"mp4","hls","hevc","speed","surface","audio_focus"'

# Media3：内核逻辑 100% 复用 ExoPlaybackKernel（P1-05），
# 这里从 Exo 源码生成，只换 import 前缀 / 类名 / 一个常量引用，
# 保证两个内核永远不会漂移；描述符与元数据仍在 Media3KernelFactory.java 手写。
generate_media3_kernel() {
  local src="$ROOT/android/player-exo/src/main/java/com/hgtv/kernel/exo/ExoPlaybackKernel.java"
  local dst="$ROOT/android/player-media3/src/main/java/com/hgtv/kernel/media3/Media3PlaybackKernel.java"
  mkdir -p "$(dirname "$dst")"
  python3 - "$src" "$dst" <<'GENEOF'
import sys

src, dst = sys.argv[1], sys.argv[2]
with open(src, 'r') as f:
    content = f.read()

# import 替换：从最具体的路径开始，避免部分前缀误匹配
replacements = [
    ('com.google.android.exoplayer2.source.hls.HlsMediaSource', 'androidx.media3.exoplayer.hls.HlsMediaSource'),
    ('com.google.android.exoplayer2.video.VideoSize', 'androidx.media3.common.VideoSize'),
    ('com.google.android.exoplayer2.video.', 'androidx.media3.exoplayer.video.'),
    ('com.google.android.exoplayer2.analytics.', 'androidx.media3.exoplayer.analytics.'),
    ('com.google.android.exoplayer2.audio.AudioAttributes', 'androidx.media3.common.AudioAttributes'),
    ('com.google.android.exoplayer2.decoder.', 'androidx.media3.exoplayer.'),
    ('com.google.android.exoplayer2.mediacodec.', 'androidx.media3.exoplayer.mediacodec.'),
    ('com.google.android.exoplayer2.source.', 'androidx.media3.exoplayer.source.'),
    ('com.google.android.exoplayer2.upstream.', 'androidx.media3.datasource.'),
    ('com.google.android.exoplayer2.util.MimeTypes', 'androidx.media3.common.MimeTypes'),
    ('com.google.android.exoplayer2.video.', 'androidx.media3.exoplayer.video.'),
    ('com.google.android.exoplayer2.DefaultLoadControl', 'androidx.media3.exoplayer.DefaultLoadControl'),
    ('com.google.android.exoplayer2.DefaultRenderersFactory', 'androidx.media3.exoplayer.DefaultRenderersFactory'),
    ('com.google.android.exoplayer2.ExoPlayer', 'androidx.media3.exoplayer.ExoPlayer'),
    ('com.google.android.exoplayer2.SeekParameters', 'androidx.media3.exoplayer.SeekParameters'),
    ('com.google.android.exoplayer2.C;', 'androidx.media3.common.C;'),
    ('com.google.android.exoplayer2.Format', 'androidx.media3.common.Format'),
    ('com.google.android.exoplayer2.MediaItem', 'androidx.media3.common.MediaItem'),
    ('com.google.android.exoplayer2.PlaybackException', 'androidx.media3.common.PlaybackException'),
    ('com.google.android.exoplayer2.PlaybackParameters', 'androidx.media3.common.PlaybackParameters'),
    ('com.google.android.exoplayer2.Player;', 'androidx.media3.common.Player;'),
]

for old, new in replacements:
    content = content.replace(old, new)

# 类名 / 包名 / 常量
content = content.replace('package com.hgtv.kernel.exo;', 'package com.hgtv.kernel.media3;')
content = content.replace('ExoPlaybackKernel', 'Media3PlaybackKernel')
content = content.replace(
    'DataSourceException.POSITION_OUT_OF_RANGE',
    'PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE',
)
content = content.replace(
    'ExoPlayer 2.19.1 播放内核实现',
    'Media3 1.4.1 播放内核实现',
)
content = content.replace(
    '// SPDX-License-Identifier: GPL-3.0-only\n',
    '// SPDX-License-Identifier: GPL-3.0-only\n'
    '// DO NOT EDIT: generated from player-exo/ExoPlaybackKernel.java by tools/player-kernels/build.sh\n',
    1,
)

with open(dst, 'w') as f:
    f.write(content)
print(f"Generated {dst} from {src}")
GENEOF
}

generate_media3_kernel

# Media3
MEDIA3_CP="$(IFS=:; echo "${MEDIA3_JARS[*]}")"
compile_plugin media3 21 "$MEDIA3_CP"
package_kernel media3 "$MEDIA3_VERSION" 21 '"armeabi-v7a","arm64-v8a"' '"mp4","hls","dash","hevc","av1","hdr","subtitle","speed","live","drm","surface","texture","audio_focus"'

# MPV
compile_plugin mpv 26 "$MPV_JAR"
mkdir -p "$WORK/build/mpv/native/lib/arm64-v8a" "$WORK/build/mpv/native/lib/armeabi-v7a"
unzip -j -o "$MPV_AAR" 'jni/arm64-v8a/*.so' -d "$WORK/build/mpv/native/lib/arm64-v8a" >/dev/null
unzip -j -o "$MPV_AAR" 'jni/armeabi-v7a/*.so' -d "$WORK/build/mpv/native/lib/armeabi-v7a" >/dev/null
package_kernel mpv "$MPV_VERSION" 26 '"armeabi-v7a","arm64-v8a"' '"mp4","hls","hevc","av1","hdr","subtitle","speed","live","surface","audio_focus"'

# Exo：插件 dex 里带一份 ExoPlayer，子优先 classloader 会让它覆盖宿主内置的 2.19.1。
# 内置版本仍是默认；只有插件 versionCode 更高时才会被选中。
EXO_DEX_JARS=()
for jar in "$WORK/build/jars"/exoplayer-*.jar; do
  [[ -f "$jar" ]] && EXO_DEX_JARS+=("$jar")
done
# Exo 的接口在 desugaring 后会直接引用 Guava；把 Guava 一起放进插件，
# 插件就自带完整运行时，不依赖宿主 R8 是否保留了这些类。
for jar in "$WORK/build/jars"/guava-*.jar "$WORK/build/jars"/failureaccess-*.jar "$WORK/build/jars"/listenablefuture-*.jar; do
  [[ -f "$jar" ]] && EXO_DEX_JARS+=("$jar")
done
if [[ ${#EXO_DEX_JARS[@]} -eq 0 ]]; then
  echo "ExoPlayer jars missing" >&2
  exit 1
fi
compile_plugin_classes exo "$MEDIA3_CP"
dex_plugin exo 19 "$MEDIA3_CP" "${EXO_DEX_JARS[@]}"
package_kernel exo "$EXO_VERSION" 19 '"armeabi-v7a","arm64-v8a"' '"mp4","hls","dash","hevc","av1","subtitle","speed","live","drm","surface","texture","audio_focus"' "$EXO_VERSION_CODE"

# System：Kotlin 源码由 Gradle 编成 classes.jar，这里只负责 dex + 打包。
mkdir -p "$WORK/build/system"
cp "$PLAYER_SYSTEM_JAR" "$WORK/build/system/plugin.jar"
dex_plugin system 19 ""
package_kernel system "$SYSTEM_VERSION" 19 '"armeabi-v7a","arm64-v8a"' '"mp4","surface","speed","audio_focus"' "$SYSTEM_VERSION_CODE"

python3 - "$OUT" <<'PY'
import datetime, hashlib, json, os, sys
out = sys.argv[1]
base = os.environ.get(
    "KERNEL_BASE_URL",
    "https://gh-proxy.org/https://raw.githubusercontent.com/pan8664716/HGTV-player-kernels/main",
)
kernels = []
versions = {
    name: (os.environ[f"{name.upper()}_VERSION"], int(os.environ[f"{name.upper()}_VERSION_CODE"]))
    for name in ("ijk", "media3", "mpv", "exo", "system")
}
for name, min_sdk, abis, caps, desc in [
    ("ijk", 19, ["armeabi-v7a", "arm64-v8a"], ["mp4", "hls", "hevc", "speed", "surface", "audio_focus"], "IJKPlayer 软硬解内核"),
    ("media3", 21, ["armeabi-v7a", "arm64-v8a"], ["mp4", "hls", "dash", "hevc", "av1", "hdr", "subtitle", "speed", "live", "drm", "surface", "texture", "audio_focus"], "AndroidX Media3 内核"),
    ("mpv", 26, ["armeabi-v7a", "arm64-v8a"], ["mp4", "hls", "hevc", "av1", "hdr", "subtitle", "speed", "live", "surface", "audio_focus"], "libmpv 内核（Android 8.0+）"),
    ("exo", 19, ["armeabi-v7a", "arm64-v8a"], ["mp4", "hls", "dash", "hevc", "av1", "subtitle", "speed", "live", "drm", "surface", "texture", "audio_focus"], "ExoPlayer 2.19.1 插件版"),
    ("system", 19, ["armeabi-v7a", "arm64-v8a"], ["mp4", "surface", "speed", "audio_focus"], "系统 MediaPlayer 插件版"),
]:
    version, version_code = versions[name]
    path = os.path.join(out, f"{name}-{version}.hgtvk")
    data = open(path, "rb").read()
    kernels.append({
        "id": name,
        "name": {"ijk": "IJKPlayer", "media3": "Media3", "mpv": "MPV", "exo": "ExoPlayer", "system": "系统"}[name],
        "versionName": version,
        "versionCode": version_code,
        "apiVersion": 1,
        "minSdk": min_sdk,
        "abis": abis,
        "entryClass": f"com.hgtv.kernel.{name}.{ {'ijk':'IjkKernelFactory','media3':'Media3KernelFactory','mpv':'MpvKernelFactory','exo':'ExoKernelFactory','system':'SystemKernelFactory'}[name] }",
        "vendor": {"ijk": "blankyn / Bilibili ijkplayer", "media3": "AndroidX Media3", "mpv": "mpv-android / jdtech", "exo": "Google", "system": "Android"}[name],
        "capabilities": caps,
        "sizeBytes": len(data),
        "sha256": hashlib.sha256(data).hexdigest(),
        "url": f"{base}/{name}-{version}.hgtvk",
        "description": desc,
    })
catalog = {
    "schema": 1,
    "updatedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "kernels": kernels,
}
with open(os.path.join(out, "player-kernels.json"), "w", encoding="utf-8") as f:
    json.dump(catalog, f, ensure_ascii=False, indent=2)
    f.write("\n")
with open(os.path.join(out, "SHA256SUMS"), "w", encoding="utf-8") as f:
    for k in kernels:
        f.write(f"{k['sha256']}  {os.path.basename(k['url'])}\n")
PY

echo "Built:"
ls -lh "$OUT"

# 构建期冒烟：包结构、入口类、native 依赖与版本一致性。
# 任何一项失败都让这次构建失败，避免把坏包推到内核仓库。
python3 "$KROOT/verify_kernels.py" "$OUT" "$ROOT"
