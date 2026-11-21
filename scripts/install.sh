#!/usr/bin/env bash
set -euo pipefail

project=$(cd -- "$(dirname -- "$0")/.." && pwd)
serial=${1:?Usage: scripts/install.sh DEVICE_SERIAL}
device=(adb -s "$serial")
home_apk="$project/home/TG-S2-Home.apk"
voice_apk="$project/qwen-voice/QwenVoice.apk"

if [[ ! -f "$home_apk" || ! -f "$voice_apk" ]]; then
    echo 'Build both APKs first with ./build.sh.' >&2
    exit 1
fi

"${device[@]}" get-state
"${device[@]}" install -r -g "$home_apk"
"${device[@]}" install -r -g "$voice_apk"

# Preserve existing accessibility integrations on the speaker.
services=$("${device[@]}" shell settings --user 0 get secure enabled_accessibility_services | tr -d '\r')
if [[ "$services" == null ]]; then services=; fi
for component in \
    'local.tgs2.home/local.tgs2.home.HomeRedirectService' \
    'local.tgs2.qwenvoice/local.tgs2.qwenvoice.QQTrackPicker'; do
    if [[ ":$services:" != *":$component:"* ]]; then
        services="${services:+$services:}$component"
    fi
done
"${device[@]}" shell settings --user 0 put secure enabled_accessibility_services "$services"
"${device[@]}" shell settings --user 0 put secure accessibility_enabled 1
"${device[@]}" shell am start --user 0 -n local.tgs2.home/.HomeActivity
