#!/usr/bin/env bash
# 把构建产物汇总到 dist/ 并签名（v2/v3），然后写 manifest.txt。
#   shiguang-release.apk    Rust 接管包（com.diary.app，4.0.0，与 Kotlin 版同签名，覆盖安装）
#   shiguang-legacy.apk     Kotlin 回滚包（存在 app/ 的 release 产物时才生成）
#   shiguang-rs-debug.apk   Rust 开发壳（com.diary.app.rs，debug 签名，可与接管包并存）
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JDK21_WIN:-C:/Users/Administrator/Java/jdk21}"
TOOLS="${TOOLS:-C:/Users/Administrator/AppData/Local/Android/Sdk/build-tools/36.0.0}"
APKSIGNER="${APKSIGNER:-$TOOLS/apksigner.bat}"
KS="${DEBUG_KEYSTORE:-C:/Users/Administrator/.android/debug.keystore}"

mkdir -p dist

sign_one() { # $1=source $2=output
  [ -f "$1" ] || return 0
  rm -f "$2" "$2.idsig"
  "$APKSIGNER" sign \
    --ks "$KS" \
    --ks-key-alias androiddebugkey \
    --ks-pass pass:android \
    --key-pass pass:android \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --out "$2" "$1"
  rm -f "$2.idsig"
  "$APKSIGNER" verify --verbose "$2" | head -4
}

# 接管包：app-rs release（gradle packageAll 已拷到 dist/）
cp -f app-rs/build/outputs/apk/release/app-rs-release-unsigned.apk dist/shiguang-release-unsigned.apk
sign_one dist/shiguang-release-unsigned.apk dist/shiguang-release.apk

# 回滚包：Kotlin release（gradle packageLegacy 已拷到 dist/）
cp -f app/build/outputs/apk/release/app-release-unsigned.apk dist/shiguang-legacy-unsigned.apk 2>/dev/null || true
sign_one dist/shiguang-legacy-unsigned.apk dist/shiguang-legacy.apk

# 开发壳：debug 签名，applicationId 带 .rs 后缀
cp -f app-rs/build/outputs/apk/debug/app-rs-debug.apk dist/shiguang-rs-debug.apk 2>/dev/null || true

now="$(date '+%Y-%m-%d %H:%M:%S')"
main_size=$(stat -c %s dist/shiguang-release.apk 2>/dev/null || echo 0)
legacy_line=""
if [ -f dist/shiguang-legacy.apk ]; then
  legacy_line="回滚包:   shiguang-legacy.apk ($(stat -c %s dist/shiguang-legacy.apk) bytes, Kotlin 3.22.32, 同签名，禁止卸载后重装)"
fi
rs_line=""
if [ -f dist/shiguang-rs-debug.apk ]; then
  rs_line="开发壳:   shiguang-rs-debug.apk ($(stat -c %s dist/shiguang-rs-debug.apk) bytes, applicationId com.diary.app.rs, 与接管包并存)"
fi
cat > dist/manifest.txt <<EOF
拾光 DiaryNative 打包产物
生成时间: ${now}
接管包:   shiguang-release.apk (${main_size} bytes, v2/v3 签名, com.diary.app, Rust 4.0.0)
${legacy_line}
${rs_line}
Rust 核心: libpronto_core.so ×4 ABI（16KB 页对齐），libpronto_ui.so ×arm64-v8a（Dioxus + 系统 WebView）
数据:     覆盖安装接管 shiguang.db（Room schema v7，不改指纹）；勿卸载重装（会连带删除 /data/data 下的库）
MCP 服务: 内置于 App（设置 → AI 与 MCP → 本地 MCP 服务）
EOF
ls -la dist/
