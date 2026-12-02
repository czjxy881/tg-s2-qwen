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
picker='local.tgs2.qwenvoice/local.tgs2.qwenvoice.QQTrackPicker'
services_key=enabled_accessibility_services
services=$("${device[@]}" shell settings --user 0 get secure enabled_accessibility_services | tr -d '\r')
if [[ "$services" == null ]]; then services=; fi
for component in \
    'local.tgs2.home/local.tgs2.home.HomeRedirectService' \
    "$picker"; do
    if [[ ":$services:" != *":$component:"* ]]; then
        services="${services:+$services:}$component"
    fi
done
"${device[@]}" shell settings --user 0 put secure "$services_key" "$services"
"${device[@]}" shell settings --user 0 put secure accessibility_enabled 1

picker_connected() {
    local status
    status=$("${device[@]}" shell content call --uri content://local.tgs2.qwenvoice.setup --method status)
    [[ "$status" == *qq_picker_connected=true* ]]
}

if ! picker_connected; then
    # A package replacement can leave the service enabled but without a live binding.
    without_picker=
    IFS=: read -r -a enabled <<< "$services"
    for component in "${enabled[@]}"; do
        if [[ "$component" != "$picker" ]]; then
            without_picker="${without_picker:+$without_picker:}$component"
        fi
    done
    trap '"${device[@]}" shell settings --user 0 put secure "$services_key" "$services"' EXIT
    "${device[@]}" shell settings --user 0 put secure "$services_key" "$without_picker"
    sleep 1
    "${device[@]}" shell settings --user 0 put secure "$services_key" "$services"
    trap - EXIT
fi

for attempt in 1 2 3 4 5; do
    if picker_connected; then break; fi
    if [[ "$attempt" == 5 ]]; then
        echo 'QQ 音乐 HD 点歌已启用，Android 尚未连接点歌服务。' >&2
        exit 1
    fi
    sleep 1
done
"${device[@]}" shell am start --user 0 -n local.tgs2.home/.HomeActivity
