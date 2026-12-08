#!/usr/bin/env bash
# 构建 Huangguo HPP 桥接内容插件（.hgtvc）。产物只包含 plugin.json 和 classes.dex。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PROOT="$ROOT/tools/huangguo-content-plugin"
WORK="$PROOT/work"
OUT="$PROOT/output"
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
API_JAR="$ROOT/android/content-api/build/libs/content-api.jar"
PLUGIN_JAR="$ROOT/android/content-plugin-huangguo/build/libs/content-plugin-huangguo.jar"

if [[ ! -f "$ANDROID_JAR" ]]; then
  echo "android.jar not found: $ANDROID_JAR" >&2
  exit 1
fi

echo "构建 content-api / Huangguo HPP 桥接插件 jar"
"$ROOT/android/gradlew" -p "$ROOT/android" -PhuangguoAndroidJar="$ANDROID_JAR" \
  :content-api:jar :content-plugin-huangguo:jar --console=plain

rm -rf "$WORK" "$OUT"
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/pkg" "$OUT"
(cd "$WORK/classes" && unzip -q "$PLUGIN_JAR")
CLASSES=()
while IFS= read -r file; do
  CLASSES+=("$file")
done < <(find "$WORK/classes" -name '*.class' -type f)
if [[ ${#CLASSES[@]} -eq 0 ]]; then
  echo "没有找到 Huangguo 插件 class" >&2
  exit 1
fi

d8 --min-api 19 --lib "$ANDROID_JAR" --classpath "$API_JAR" \
  --classpath "$PLUGIN_JAR" \
  --output "$WORK/dex" "${CLASSES[@]}"

VERSION="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["version"])' "$PROOT/version.json")"
VERSION_CODE="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["versionCode"])' "$PROOT/version.json")"
python3 - "$WORK/pkg/plugin.json" "$VERSION" "$VERSION_CODE" <<'PY'
import json, sys
path, version, code = sys.argv[1:4]
data = {
    "id": "huangguo",
    "name": "黄果短剧",
    "version": version,
    "versionCode": int(code),
    "apiVersion": 1,
    "minSdk": 19,
    "entryClass": "com.hgtv.star.content.plugin.huangguo.HuangguoPlugin",
    "trusted": False,
    "capabilities": [
        "home", "catalog", "detail", "search", "suggest", "hot_search",
        "filters", "related", "playback", "recommend", "rank"
    ],
    "description": "黄果短剧官方内容源。",
    "homepage": "https://github.com/pan8664716/HGTV-content-plugins",
}
with open(path, "w", encoding="utf-8") as f:
    json.dump(data, f, ensure_ascii=False, indent=2)
    f.write("\n")
PY

cp "$WORK/dex/classes.dex" "$WORK/pkg/classes.dex"
PACKAGE="$OUT/huangguo-$VERSION.hgtvc"
(cd "$WORK/pkg" && zip -qr "$PACKAGE" plugin.json classes.dex)

python3 - "$OUT" "$PACKAGE" "$VERSION" "$VERSION_CODE" <<'PY'
import hashlib, os, sys
out, package, version, code = sys.argv[1:5]
data = open(package, "rb").read()
sha = hashlib.sha256(data).hexdigest()
with open(os.path.join(out, "SHA256SUMS"), "w", encoding="utf-8") as f:
    f.write(f"{sha}  {os.path.basename(package)}\n")
PY

echo "Built:"
ls -lh "$OUT"
