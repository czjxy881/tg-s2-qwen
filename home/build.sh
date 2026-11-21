#!/bin/bash
set -euo pipefail

project_dir=$(cd -- "$(dirname -- "$0")" && pwd)
build_tools_dir=${1:?Pass the Android SDK build-tools directory}
android_jar=${2:?Pass the Android API 27 android.jar path}
work_dir=$(mktemp -d)
trap 'find "$work_dir" -depth -delete' EXIT

umask 077
signing_dir="$project_dir/.signing"
mkdir -p "$signing_dir" "$work_dir/classes" "$work_dir/assets/licenses"
cp "$project_dir/../LICENSE" "$work_dir/assets/licenses/MIT.txt"
if [[ ! -f "$signing_dir/home.p12" ]]; then
    openssl rand -hex 32 > "$signing_dir/password"
    keytool -genkeypair -noprompt -keystore "$signing_dir/home.p12" \
        -storetype PKCS12 -storepass:file "$signing_dir/password" \
        -alias tgs2home -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=TG S2 Local Home' >/dev/null
fi

javac --release 8 -encoding UTF-8 -cp "$android_jar" \
    -d "$work_dir/classes" "$project_dir"/src/*.java
jar cf "$work_dir/classes.jar" -C "$work_dir/classes" .
"$build_tools_dir/d8" --min-api 23 --lib "$android_jar" \
    --output "$work_dir" "$work_dir/classes.jar"
"$build_tools_dir/aapt2" compile --dir "$project_dir/res" -o "$work_dir/resources.zip"
"$build_tools_dir/aapt2" link --manifest "$project_dir/AndroidManifest.xml" -A "$work_dir/assets" \
    -I "$android_jar" -o "$work_dir/unsigned.apk" "$work_dir/resources.zip"
(cd "$work_dir" && zip -q unsigned.apk classes.dex)
"$build_tools_dir/zipalign" -f 4 "$work_dir/unsigned.apk" "$work_dir/aligned.apk"
"$build_tools_dir/apksigner" sign --ks "$signing_dir/home.p12" \
    --ks-pass "file:$signing_dir/password" --out "$work_dir/signed.apk" "$work_dir/aligned.apk"
"$build_tools_dir/apksigner" verify --min-sdk-version 23 "$work_dir/signed.apk"
cp "$work_dir/signed.apk" "$project_dir/TG-S2-Home.apk"
