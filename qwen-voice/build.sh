#!/bin/bash
set -euo pipefail

project=$(cd -- "$(dirname -- "$0")" && pwd)
tools_dir=${1:?Pass the Android SDK build-tools directory}
android_jar=${2:?Pass the Android API 27 android.jar}
work=$(mktemp -d)
trap 'find "$work" -depth -delete' EXIT
umask 077

signing="$project/.signing"
dependencies="$project/.dependencies"
native_library="$dependencies/lib/armeabi-v7a/libqwen_echo.so"
if [[ ! -f "$native_library" || "$project/native/voice_echo.c" -nt "$native_library" \
        || "$project/native/build.sh" -nt "$native_library" ]]; then
    bash "$project/native/build.sh"
fi
mkdir -p "$work/lib/armeabi-v7a" "$work/assets/licenses" "$work/res"
cp "$native_library" "$work/lib/armeabi-v7a/"
cp "$project/../LICENSE" "$work/assets/licenses/MIT.txt"
cp "$dependencies/speexdsp-1.2.1/COPYING" "$work/assets/licenses/speexdsp.txt"
cp "$project/../licenses/"*.txt "$work/assets/licenses/"
cp "$project/../THIRD_PARTY_NOTICES.md" "$work/assets/licenses/"
cp -R "$project/res/." "$work/res/"
mkdir -p "$work/res/raw"
python3 "$project/../scripts/generate-chime.py" "$work/res/raw/countdown_chime.wav"
r8="$dependencies/tools/r8-9.5.33.jar"
dexer=("$tools_dir/d8")
if [[ -f "$r8" ]]; then
    dexer=(java -cp "$r8" com.android.tools.r8.D8)
fi
mkdir -p "$signing" "$work/classes"
if [[ ! -f "$signing/voice.p12" ]]; then
    openssl rand -hex 32 > "$signing/password"
    keytool -genkeypair -noprompt -keystore "$signing/voice.p12" \
        -storetype PKCS12 -storepass:file "$signing/password" \
        -alias tgs2voice -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=TG S2 Qwen Voice' >/dev/null
fi

javac --release 8 -encoding UTF-8 -cp "$android_jar:$dependencies/*" \
    -d "$work/classes" "$project"/src/*.java
jar cf "$work/app.jar" -C "$work/classes" .
"${dexer[@]}" --release --min-api 27 --lib "$android_jar" --output "$work" "$work/app.jar" \
    "$dependencies"/okhttp-*.jar "$dependencies"/okio-jvm-*.jar \
    "$dependencies"/kotlin-stdlib-*.jar "$dependencies"/annotations-*.jar
"$tools_dir/aapt2" compile --dir "$work/res" -o "$work/resources.zip"
"$tools_dir/aapt2" link --manifest "$project/AndroidManifest.xml" -A "$work/assets" \
    -I "$android_jar" -o "$work/unsigned.apk" "$work/resources.zip"
(cd "$work" && zip -q unsigned.apk classes*.dex lib/armeabi-v7a/*.so)
"$tools_dir/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
"$tools_dir/apksigner" sign --ks "$signing/voice.p12" --ks-pass "file:$signing/password" \
    --out "$work/signed.apk" "$work/aligned.apk"
"$tools_dir/apksigner" verify --min-sdk-version 27 "$work/signed.apk"
cp "$work/signed.apk" "$project/QwenVoice.apk"
