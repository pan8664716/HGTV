#!/usr/bin/env bash
# 构建红果动态内容插件（.hgtvc）与仓库目录。
#
# 产物：
#   tools/content-plugins/output/hongguo-<version>.hgtvc
#   tools/content-plugins/output/content-plugins.json
#   tools/content-plugins/output/SHA256SUMS
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
PROOT="$ROOT/tools/content-plugins"
WORK="$PROOT/work"
OUT="$PROOT/output"
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
API_JAR="$ROOT/android/content-api/build/libs/content-api.jar"
PLUGIN_JAR="$ROOT/android/content-plugin-hongguo/build/libs/content-plugin-hongguo.jar"
SIGN_JAR="$ROOT/android/hongguo-sign/build/libs/hongguo-sign.jar"
CORE_JAR="$ROOT/android/core/build/libs/core.jar"
PLUGIN_SIGNING_PROPERTIES="$PROOT/plugin-signing.properties"

if [[ ! -f "$ANDROID_JAR" ]]; then
  echo "android.jar not found: $ANDROID_JAR" >&2
  exit 1
fi

echo "构建 content-api / core / 签名 / 红果插件 jar"
"$ROOT/android/gradlew" -p "$ROOT/android" \
  :content-api:jar :core:jar :hongguo-sign:jar :content-plugin-hongguo:jar --console=plain

if [[ ! -f "$API_JAR" || ! -f "$PLUGIN_JAR" || ! -f "$SIGN_JAR" || ! -f "$CORE_JAR" ]]; then
  echo "jar 不存在：$API_JAR / $PLUGIN_JAR / $SIGN_JAR / $CORE_JAR" >&2
  exit 1
fi

rm -rf "$WORK" "$OUT"
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT"

# 插件 dex 打包插件 jar 全量 class（适配器 + 红果协议实现）与全部请求签名算法；
# 宿主 APK 自 P1.6c 起不编译任何红果实现，运行时由 trusted ClassLoader
# 按「插件 dex 优先、宿主 core 兜底」解析 com.hgtv.star.core.*。
(cd "$WORK/classes" && unzip -q "$PLUGIN_JAR" 'com/hgtv/star/content/plugin/hongguo/*')
(cd "$WORK/classes" && unzip -q "$PLUGIN_JAR" 'com/hgtv/star/core/*')
(cd "$WORK/classes" && unzip -q "$SIGN_JAR")

# 双类审计：插件 dex 里 com.hgtv.star.core.* 的类不得同时存在于宿主 core jar，
# 否则 trusted 子优先 ClassLoader 会以插件版本遮蔽宿主版本，造成会话 / 状态分叉。
python3 - "$WORK/classes" "$CORE_JAR" <<'PYAUDIT'
import sys, zipfile, pathlib
classes = pathlib.Path(sys.argv[1])
names = sorted(p.relative_to(classes).as_posix() for p in classes.rglob("*.class")
               if "$" not in p.name and p.name != "R.class")
with zipfile.ZipFile(sys.argv[2]) as jar:
    core = set(n[:-4] for n in jar.namelist()
               if n.endswith(".class") and n.startswith("com/hgtv/star/core/"))
overlap = [n for n in names if n[:-4] in core]
if overlap:
    print("插件 dex 与宿主 core 类名冲突：", file=sys.stderr)
    for n in overlap:
        print("  " + n, file=sys.stderr)
    sys.exit(1)
print(f"duplicate audit ok: {len(names)} plugin classes, no overlap with host core")
PYAUDIT

CLASSES=()
while IFS= read -r file; do
  CLASSES+=("$file")
done < <(find "$WORK/classes" -name '*.class' -type f)
if [[ ${#CLASSES[@]} -eq 0 ]]; then
  echo "没有找到红果适配器 class" >&2
  exit 1
fi

d8 --min-api 19 \
  --lib "$ANDROID_JAR" \
  --classpath "$API_JAR" \
  --classpath "$PLUGIN_JAR" \
  --classpath "$SIGN_JAR" \
  --classpath "$CORE_JAR" \
  --output "$WORK/dex" \
  "${CLASSES[@]}"

if [[ ! -f "$WORK/dex/classes.dex" ]]; then
  echo "d8 没有产出 classes.dex" >&2
  exit 1
fi
strings "$WORK/dex/classes.dex" > "$WORK/dex/strings.txt"
if ! grep -q 'HongguoSignerImpl' "$WORK/dex/strings.txt"; then
  echo "插件 dex 缺少 HongguoSignerImpl" >&2
  exit 1
fi
if ! grep -q 'layout.json' "$WORK/dex/strings.txt"; then
  echo "插件 dex 缺少 layout.json 资源（LayoutManifestProvider 无法读取）" >&2
  exit 1
fi

VERSION="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["version"])' "$PROOT/version.json")"
VERSION_CODE="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["versionCode"])' "$PROOT/version.json")"
PKG="$WORK/pkg"
mkdir -p "$PKG"
cp "$WORK/dex/classes.dex" "$PKG/classes.dex"
# 布局清单（docs/壳布局声明协议-JSON方案.md）：随包分发；与 dex 双源一致自检。
unzip -q -o "$PLUGIN_JAR" 'layout.json' -d "$PKG"
python3 - "$PKG/layout.json" <<'PYLAYOUT'
import json, pathlib, sys
raw = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
root = json.loads(raw)
assert root.get("schemaVersion") == 1, f"layout.json schemaVersion 非法: {root.get('schemaVersion')}"
assert root.get("platform") == "hongguo", f"layout.json platform 非法: {root.get('platform')}"
assert root.get("navigation"), "layout.json navigation 不能为空"
print(f"layout.json ok: {len(root['navigation'])} 个导航页")
PYLAYOUT
SIGNING_KEY_B64="${HGTV_CONTENT_PLUGIN_PRIVATE_KEY:-}"
if [[ -z "$SIGNING_KEY_B64" && -f "$PLUGIN_SIGNING_PROPERTIES" ]]; then
  SIGNING_KEY_B64="$(python3 - "$PLUGIN_SIGNING_PROPERTIES" <<'PY'
import pathlib
import sys
for line in pathlib.Path(sys.argv[1]).read_text().splitlines():
    if line.startswith('privateKey='):
        print(line.split('=', 1)[1].strip())
        break
PY
)"
fi
if [[ -n "$SIGNING_KEY_B64" ]]; then
  SIGNING_KEY_PEM="$WORK/content-plugin-signing.pem"
  python3 - "$SIGNING_KEY_PEM" "$SIGNING_KEY_B64" <<'PY'
import base64, pathlib, sys
path = pathlib.Path(sys.argv[1])
der = base64.b64decode(sys.argv[2])
path.write_bytes(
    b"-----BEGIN PRIVATE KEY-----\n" +
    base64.encodebytes(der).replace(b"\n", b"") +
    b"\n-----END PRIVATE KEY-----\n"
)
PY
  openssl dgst -sha256 -sign "$SIGNING_KEY_PEM" \
    -out "$PKG/plugin.sig.der" "$PKG/classes.dex"
  # 宿主 PluginTrust 读取的是 Base64 文本；直接写 DER 会被 Base64.decode
  # 解成几个字节，签名必然验不过。这里必须编码后再入包。
  openssl base64 -A -in "$PKG/plugin.sig.der" -out "$PKG/plugin.sig"
  # 构建期自检：用私钥导出的公钥先验一遍，避免把坏包发到线上。
  openssl pkey -in "$SIGNING_KEY_PEM" -pubout -out "$WORK/content-plugin-pub.pem"
  openssl dgst -sha256 -verify "$WORK/content-plugin-pub.pem" \
    -signature "$PKG/plugin.sig.der" "$PKG/classes.dex"
  rm -f "$PKG/plugin.sig.der" "$WORK/content-plugin-pub.pem" "$SIGNING_KEY_PEM"
else
  echo "WARNING: HGTV_CONTENT_PLUGIN_PRIVATE_KEY / plugin-signing.properties 未配置，插件将按 untrusted 加载" >&2
fi
python3 - "$PKG/plugin.json" "$VERSION" "$VERSION_CODE" <<'PY'
import json, sys
path, version, code = sys.argv[1:4]
data = {
    "id": "hongguo",
    "name": "红果短剧",
    "version": version,
    "versionCode": int(code),
    "apiVersion": 1,
    "minSdk": 19,
    "entryClass": "com.hgtv.star.content.plugin.hongguo.HongguoPlugin",
    "trusted": True,
    "capabilities": [
        "home", "catalog", "detail", "search", "suggest", "hot_search",
        "filters", "related", "playback", "danmaku", "account",
        "recommend", "rank", "author", "reservation",
        "settings",
    ],
    "description": "红果短剧内容源；首页、分类、详情、搜索、播放、弹幕与账号能力由插件实现。",
    "homepage": "https://github.com/pan8664716/HGTV-content-plugins",
}
with open(path, "w", encoding="utf-8") as f:
    json.dump(data, f, ensure_ascii=False, indent=2)
    f.write("\n")
PY

PACKAGE="$OUT/hongguo-$VERSION.hgtvc"
if [[ -f "$PKG/plugin.sig" ]]; then
  (cd "$PKG" && zip -qr "$PACKAGE" plugin.json classes.dex plugin.sig layout.json)
else
  (cd "$PKG" && zip -qr "$PACKAGE" plugin.json classes.dex layout.json)
fi

# 构建黄果短剧线上插件包（不随包内置，仅进仓库输出目录）。
bash "$ROOT/tools/huangguo-content-plugin/build.sh"
HG_ROOT="$ROOT/tools/huangguo-content-plugin"
HG_VERSION="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["version"])' "$HG_ROOT/version.json")"
HG_VERSION_CODE="$(python3 -c 'import json,sys;print(json.load(open(sys.argv[1]))["versionCode"])' "$HG_ROOT/version.json")"
HG_SRC_PACKAGE="$HG_ROOT/output/huangguo-$HG_VERSION.hgtvc"
HG_PACKAGE="$OUT/huangguo-$HG_VERSION.hgtvc"
cp "$HG_SRC_PACKAGE" "$HG_PACKAGE"

python3 - "$OUT" "$PACKAGE" "$VERSION" "$VERSION_CODE" "$HG_PACKAGE" "$HG_VERSION" "$HG_VERSION_CODE" <<'PY'
import datetime, hashlib, json, os, sys
out, package, version, code, hg_package, hg_version, hg_code = sys.argv[1:8]
base = os.environ.get(
    "CONTENT_PLUGIN_BASE_URL",
    "https://gh-proxy.org/https://github.com/pan8664716/HGTV-content-plugins/releases/download/local",
)

def build_entry(pid, name, pkg, ver, ver_code, desc):
    data = open(pkg, "rb").read()
    sha = hashlib.sha256(data).hexdigest()
    return {
        "id": pid,
        "name": name,
        "version": ver,
        "versionCode": int(ver_code),
        "apiVersion": 1,
        "minHostVersion": "1.5.0",
        "url": f"{base}/{os.path.basename(pkg)}",
        "sha256": sha,
        "size": len(data),
        "description": desc,
    }, sha

hong_entry, hong_sha = build_entry(
    "hongguo", "红果短剧", package, version, code, "红果短剧内容源"
)
hg_entry, hg_sha = build_entry(
    "huangguo", "黄果短剧", hg_package, hg_version, hg_code, "黄果短剧官方内容源。"
)
catalog = {
    "schema": 1,
    "updatedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "plugins": [hong_entry, hg_entry],
}
with open(os.path.join(out, "content-plugins.json"), "w", encoding="utf-8") as f:
    json.dump(catalog, f, ensure_ascii=False, indent=2)
    f.write("\n")
with open(os.path.join(out, "SHA256SUMS"), "w", encoding="utf-8") as f:
    f.write(f"{hong_sha}  {os.path.basename(package)}\n")
    f.write(f"{hg_sha}  {os.path.basename(hg_package)}\n")
PY

echo "Built:"
ls -lh "$OUT"
