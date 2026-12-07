#!/usr/bin/env bash
# 安装 Rust 工具链（Windows GNU host，避开 Visual Studio/MSVC 依赖）并加 Android target。
# 走清华镜像；static.rust-lang.org 在本机只有约 33KB/s，装完一个 toolchain 要两小时。
set -uo pipefail
LOG=/c/Users/Administrator/rust-setup.log
: > "$LOG"
exec >> "$LOG" 2>&1
set -x
echo "=== $(date) start ==="

TUNA=https://mirrors.tuna.tsinghua.edu.cn/rustup
export RUSTUP_DIST_SERVER="$TUNA"
export RUSTUP_UPDATE_ROOT="$TUNA/rustup"

# 1) rustup-init（GNU host：自带 rust-mingw 链接器，不需要 MSVC）
curl -L --retry 3 --max-time 900 \
  -o /c/Users/Administrator/rustup-init.exe \
  "$TUNA/rustup/dist/x86_64-pc-windows-gnu/rustup-init.exe"
ls -la /c/Users/Administrator/rustup-init.exe

# 2) 装 minimal profile（rustc + cargo + std，不装 docs/clippy 省时间）
/c/Users/Administrator/rustup-init.exe -y \
  --default-host x86_64-pc-windows-gnu \
  --profile minimal \
  --no-modify-path
echo "rustup-init exit=$?"

export PATH="/c/Users/Administrator/.cargo/bin:$PATH"
rustc --version
cargo --version

# 3) Android target：aarch64（主流手机）/ armv7（旧机）/ x86_64（模拟器）
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
echo "targets exit=$?"
rustup target list --installed

echo "=== $(date) done ==="
