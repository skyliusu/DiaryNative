#!/usr/bin/env bash
# 构建 Android 用的 Rust 产物（pronto-core / pronto-ui 通用）。
# 用法: [PKG=pronto-ui] bash .workbuddy/build-android.sh [abi...]   默认 arm64-v8a
# 产物: rust/target/<triple>/release/lib<name>.so，并拷进 JNILIBS_DIR（默认 app/src/main/jniLibs）
set -euo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="/c/Users/Administrator/.cargo/bin:$PATH"
# ring/cc 在 Windows 上用 TEMP 做中间文件；默认 temp 可能无权限。
# 必须传 Windows 风格路径：cargo 会把 POSIX 的 /c/... 当成 C:\c\... 导致
# "系统找不到指定的路径 (os error 3) at path C:\c\Users\...\cargo-argfile.*"。
export TEMP="$(cygpath -w "$REPO/rust/target/cc-tmp")"
export TMP="$TEMP"
mkdir -p "$TEMP"
NDK="${NDK:-C:/Users/Administrator/ndk/android-ndk-r27c}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/windows-x86_64"
API=24

# 目标 crate 与产物落点（pronto-core 进 app/，pronto-ui 进 app-rs/）
PKG="${PKG:-pronto-core}"
LIBNAME="${PKG//-/_}"
JNILIBS_DIR="${JNILIBS_DIR:-$REPO/app/src/main/jniLibs}"

# Dioxus/wry 的 Android 胶水层（Kotlin）：wry 的 build.rs 会在交叉编译时把
# src/android/kotlin/*.kt 里的 {{package}} / {{library}} 替换后写到
# WRY_ANDROID_KOTLIN_FILES_OUT_DIR（目录必须已存在，wry 会 canonicalize），
# 再由 Gradle 一起编进 app-rs。包名必须是 dev.dioxus.main —— tao 把 JNI 符号
# 硬编码成 Java_dev_dioxus_main_WryActivity_*，改不了。
if [ "$PKG" = "pronto-ui" ]; then
  export WRY_ANDROID_PACKAGE=dev.dioxus.main
  export WRY_ANDROID_LIBRARY=pronto_ui
  export WRY_ANDROID_KOTLIN_FILES_OUT_DIR="$(cygpath -w "$REPO/app-rs/src/main/kotlin/dev/dioxus/main")"
  mkdir -p "$WRY_ANDROID_KOTLIN_FILES_OUT_DIR"
fi

ABIS=("$@")
if [ ${#ABIS[@]} -eq 0 ]; then
  ABIS=(arm64-v8a)
fi

# NDK 在 Windows 上只提供 *-clang.cmd 包装脚本，CreateProcess 不能直接跑 .cmd，
# 所以 CC / linker 都指向 clang.exe，目标和 API level 用 --target 传：
# - 链接：走 RUSTFLAGS 的 link-arg；
# - C 源码（rusqlite bundled 的 SQLite）：走 CFLAGS_<target>（cc crate 会按空格拆分）。
export CC_aarch64_linux_android="$TOOLCHAIN/bin/clang.exe"
export CFLAGS_aarch64_linux_android="--target=aarch64-linux-android$API"
export AR_aarch64_linux_android="$TOOLCHAIN/bin/llvm-ar.exe"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TOOLCHAIN/bin/clang.exe"

export CC_armv7_linux_androideabi="$TOOLCHAIN/bin/clang.exe"
export CFLAGS_armv7_linux_androideabi="--target=armv7a-linux-androideabi$API"
export AR_armv7_linux_androideabi="$TOOLCHAIN/bin/llvm-ar.exe"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$TOOLCHAIN/bin/clang.exe"

export CC_x86_64_linux_android="$TOOLCHAIN/bin/clang.exe"
export CFLAGS_x86_64_linux_android="--target=x86_64-linux-android$API"
export AR_x86_64_linux_android="$TOOLCHAIN/bin/llvm-ar.exe"
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER="$TOOLCHAIN/bin/clang.exe"

export CC_i686_linux_android="$TOOLCHAIN/bin/clang.exe"
export CFLAGS_i686_linux_android="--target=i686-linux-android$API"
export AR_i686_linux_android="$TOOLCHAIN/bin/llvm-ar.exe"
export CARGO_TARGET_I686_LINUX_ANDROID_LINKER="$TOOLCHAIN/bin/clang.exe"

for abi in "${ABIS[@]}"; do
  case "$abi" in
    arm64-v8a)   triple=aarch64-linux-android;           upper=AARCH64_LINUX_ANDROID ;;
    armeabi-v7a) triple=armv7-linux-androideabi;         upper=ARMV7_LINUX_ANDROIDEABI ;;
    x86_64)      triple=x86_64-linux-android;            upper=X86_64_LINUX_ANDROID ;;
    x86)         triple=i686-linux-android;              upper=I686_LINUX_ANDROID ;;
    *) echo "unknown abi: $abi" >&2; exit 2 ;;
  esac
  echo "== $abi ($triple)"
  # 16KB page size：Android 15 起有 16KB 页设备，targetSdk 35+ 的 APK 里
  # .so 必须按 16KB 对齐，否则 dlopen 直接失败（Play 也强制要求）。
  # 我们直接调 clang 链接，r27 的默认 spec 没带上来，这里显式补上。
  extra=()
  case "$abi" in
    arm64-v8a)   extra=(-C link-arg=--target=aarch64-linux-android$API -C link-arg=-Wl,-z,max-page-size=16384) ;;
    armeabi-v7a) extra=(-C link-arg=--target=armv7a-linux-androideabi$API) ;;
    x86_64)      extra=(-C link-arg=--target=x86_64-linux-android$API -C link-arg=-Wl,-z,max-page-size=16384) ;;
    x86)         extra=(-C link-arg=--target=i686-linux-android$API) ;;
  esac
  RUSTFLAGS="${extra[*]:-}" cargo build \
    --manifest-path "$REPO/rust/Cargo.toml" \
    -p "$PKG" --release --target "$triple"
  out="$REPO/rust/target/$triple/release/lib$LIBNAME.so"
  mkdir -p "$JNILIBS_DIR/$abi"
  cp "$out" "$JNILIBS_DIR/$abi/lib$LIBNAME.so"
  ls -l "$JNILIBS_DIR/$abi/lib$LIBNAME.so"
done
echo "OK"
