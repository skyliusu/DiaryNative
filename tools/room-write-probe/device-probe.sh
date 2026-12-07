#!/usr/bin/env bash
# P2 写权实验：真机复测「Rust 按 Room 口径写库」。
#
# 做法：把 Kotlin 正式版的 shiguang.db（含 -wal）拷进 app-rs 的沙箱，
# 由 Rust 侧 runDbWriteProbe 在 **VACUUM INTO 出来的副本** 上跑完整写入链路，
# 再核对 room_master_table.identityHash / PRAGMA user_version / integrity_check。
# 全程不写用户库（副本在 cacheDir，跑完即删）。
#
# 前置：adb 有设备；com.diary.app（正式版，debug 变体）与 com.diary.app.rs（调试版）
#       都已安装；宿主已构建带 probe 的 .so（.workbuddy/build-android.sh，PKG=pronto-ui）。
#
# 用法：
#   bash tools/room-write-probe/device-probe.sh
#   APK=... OUT=... bash tools/room-write-probe/device-probe.sh   # 改输入/输出
set -euo pipefail

REPO="$(cd "$(dirname "$0")/../.." && pwd)"
PKG_MAIN="${PKG_MAIN:-com.diary.app}"
PKG_RS="${PKG_RS:-com.diary.app.rs}"
APK="${APK:-$REPO/app-rs/build/outputs/apk/debug/app-rs-debug.apk}"
OUT="${OUT:-$REPO/tools/room-write-probe/device-report.json}"
WORK="${WORK:-$(mktemp -d)}"
REMOTE_STAGE="/data/local/tmp/pronto-probe"
REMOTE_DB="/data/data/$PKG_RS/files/probe/shiguang.db"

say() { printf '\n== %s\n' "$*"; }
die() { printf '✗ %s\n' "$*" >&2; exit 1; }

say "0/7 设备检查"
adb devices | sed -n '2,$p' | grep -q "device$" \
  || die "没有可用设备（adb devices 为空），本实验需要真机或模拟器"

if [[ -f "$APK" ]]; then
  say "1/7 安装 app-rs 调试包"
  adb install -r "$APK" >/dev/null || die "安装失败：$APK"
else
  say "1/7 跳过安装（APK 不存在：$APK），假定已装好"
fi

say "2/7 停掉正式版，避免拷到半写状态"
adb shell am force-stop "$PKG_MAIN" || true

say "3/7 取库快照（db + wal + shm，tar 保证三者同源）"
adb exec-out "run-as $PKG_MAIN sh -c 'cd databases && tar -cf - shiguang.db shiguang.db-wal shiguang.db-shm 2>/dev/null || tar -cf - shiguang.db'" \
  > "$WORK/db.tar"
tar -xf "$WORK/db.tar" -C "$WORK"
[[ -f "$WORK/shiguang.db" ]] || die "取回的 tar 里没有 shiguang.db（正式版不是 debug 变体？run-as 不可用）"
ls -l "$WORK"/shiguang.db* | sed 's/^/    /'

say "4/7 推进 app-rs 沙箱（app-rs 是 debuggable，run-as 可写自己的 filesDir）"
adb shell "mkdir -p $REMOTE_STAGE" >/dev/null
adb push "$WORK"/shiguang.db* "$REMOTE_STAGE/" >/dev/null
adb shell "run-as $PKG_RS sh -c 'mkdir -p files/probe && cp $REMOTE_STAGE/shiguang.db* files/probe/'" \
  || die "拷进沙箱失败"

say "5/7 触发探针（--es probeDbPath 指向沙箱里的副本）"
adb shell am force-stop "$PKG_RS" || true
adb logcat -c || true
adb shell am start -W -n "$PKG_RS/dev.dioxus.main.MainActivity" --es probeDbPath "$REMOTE_DB" \
  | sed 's/^/    /'
sleep 3

say "6/7 取回报告"
adb shell "run-as $PKG_RS cat files/db_write_probe.json" > "$OUT" || die "读不到报告（探针没跑？）"
[[ -s "$OUT" ]] || die "报告为空"
cat "$OUT"
printf '\n    报告：%s\n' "$OUT"

say "7/7 判定"
if grep -q '"ok":true' "$OUT"; then
  echo "✓ 通过：Rust 写入后 Room 指纹未变、完整性检查 ok"
else
  echo "✗ 未通过：看上面的 error / roomInvariantsError 字段"
fi

echo
echo "相关日志："
adb logcat -d -s pronto-ui MainActivity | tail -30 | sed 's/^/    /' || true
