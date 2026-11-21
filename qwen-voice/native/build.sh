#!/bin/bash
set -euo pipefail

project=$(cd -- "$(dirname -- "$0")/.." && pwd)
deps="$project/.dependencies"
source="$deps/speexdsp-1.2.1"
ndk=${ANDROID_NDK_ROOT:-"$deps/tools/android-ndk-r27c"}
compilers=("$ndk"/toolchains/llvm/prebuilt/*/bin/armv7a-linux-androideabi27-clang)
clang=${compilers[0]}
toolchain=$(dirname -- "$clang")
work=$(mktemp -d)
trap 'find "$work" -depth -delete' EXIT

test -x "$clang"
test -x "$source/configure"
cd "$work"
CC="$clang" AR="$toolchain/llvm-ar" RANLIB="$toolchain/llvm-ranlib" CFLAGS='-O2 -fPIC' \
    "$source/configure" --host=arm-linux-androideabi --disable-shared --enable-static --enable-fixed-point
make -C libspeexdsp -j4 libspeexdsp.la

library="$deps/lib/armeabi-v7a"
mkdir -p "$library"
"$clang" -O2 -fPIC -shared -I "$source/include" -I "$work/include/speex" \
    -Wl,--exclude-libs,ALL -Wl,-soname,libqwen_echo.so \
    "$project/native/voice_echo.c" libspeexdsp/.libs/libspeexdsp.a -lm -o "$work/libqwen_echo.so"
"$toolchain/llvm-strip" --strip-unneeded "$work/libqwen_echo.so"
cp "$work/libqwen_echo.so" "$library/libqwen_echo.so"
