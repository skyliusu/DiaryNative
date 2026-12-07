#!/usr/bin/env bash
# 拾光统一打包：Rust 接管包 release APK（v2/v3 签名），产物汇总到 dist/。
# 回滚包另跑：gradle --no-daemon packageLegacy
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

GRADLE_CMD="${GRADLE_CMD:-/c/Users/Administrator/gradle-8.11.1/bin/gradle.bat}"
export JAVA_HOME="${JDK21_WIN:-C:/Users/Administrator/Java/jdk21}"
export PATH="${JDK21_BASH:-/c/Users/Administrator/Java/jdk21}/bin:$PATH"

echo "==> 构建接管包（:app-rs:assembleRelease）"
"$GRADLE_CMD" --no-daemon --console=plain packageAll

echo "==> 签名并汇总 dist/"
bash "$ROOT/.workbuddy/pack-dist.sh"

echo "==> DONE: dist/shiguang-release.apk"
