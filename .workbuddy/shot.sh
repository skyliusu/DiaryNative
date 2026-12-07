#!/usr/bin/env bash
# 把静态快照渲染出来的 index.html 用 Edge 无头模式截成 PNG（不需要安卓设备）。
#
#   bash .workbuddy/shot.sh rust/target/preview/index.html .workbuddy/shots/p1-home.png [宽] [高]
#
# 默认 412x915 = Pixel 7 的 CSS 视口，带 2x 设备像素比，量出来的间距能直接搬到真机。
set -euo pipefail

HTML="${1:?用法: shot.sh <html> <png> [宽 高]}"
PNG="${2:?用法: shot.sh <html> <png> [宽 高]}"
W="${3:-412}"
H="${4:-915}"
SCALE="${SCALE:-2}"

EDGE="/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
[ -x "$EDGE" ] || { echo "找不到 Edge: $EDGE" >&2; exit 1; }

# Edge 需要 windows 路径；MSYS 的相对/绝对路径都转一下。
HTML_WIN="$(cygpath -w "$(cd "$(dirname "$HTML")" && pwd)/$(basename "$HTML")")"
PNG_WIN="$(cygpath -w "$(cd "$(dirname "$PNG")" 2>/dev/null || mkdir -p "$(dirname "$PNG")" && cd "$(dirname "$PNG")" && pwd)/$(basename "$PNG")")"

# 头部多留 0 像素：截图就是整页视口，和真机 WebView 一致。
"$EDGE" \
  --headless=new \
  --disable-gpu \
  --hide-scrollbars \
  --force-device-scale-factor="$SCALE" \
  --window-size="$W,$H" \
  --screenshot="$PNG_WIN" \
  --virtual-time-budget=1200 \
  "file:///$HTML_WIN" 2>/dev/null || true

[ -s "$PNG" ] || { echo "截图失败：$PNG" >&2; exit 1; }
echo "OK $PNG"
