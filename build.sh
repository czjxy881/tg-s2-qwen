#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "$0")" && pwd)
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
tools=${ANDROID_BUILD_TOOLS:-"$sdk/build-tools/34.0.0"}
platform=${ANDROID_PLATFORM_JAR:-"$sdk/platforms/android-27/android.jar"}
export ANDROID_NDK_ROOT=${ANDROID_NDK_ROOT:-"$sdk/ndk/27.2.12479018"}

if [[ ! -x "$tools/aapt2" || ! -f "$platform" || ! -d "$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt" ]]; then
    echo 'Set ANDROID_HOME to an Android SDK with platform 27, Build Tools 34.0.0, and NDK 27.2.12479018.' >&2
    exit 1
fi

python3 "$project/scripts/fetch-deps.py"
bash "$project/home/build.sh" "$tools" "$platform"
bash "$project/qwen-voice/build.sh" "$tools" "$platform"
printf 'Built %s\n' "$project/home/TG-S2-Home.apk" "$project/qwen-voice/QwenVoice.apk"
