#!/bin/sh
set -eu

config_dir="$HOME/.ssh/tgs7-remote"
host=${1:-$(cat "$config_dir/address")}
endpoint=127.0.0.1:15567

if ! ssh -F /dev/null -p 2222 -S "$config_dir/control" -O check "adb@$host" >/dev/null 2>&1; then
    ssh -F /dev/null -p 2222 -i "$config_dir/client" -S "$config_dir/control" \
        -o ControlMaster=yes -o ExitOnForwardFailure=yes -o ConnectTimeout=7 \
        -o ServerAliveInterval=20 -o ServerAliveCountMax=3 \
        -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=yes \
        -o UserKnownHostsFile="$config_dir/known_hosts" -o HostKeyAlias=tgs7-remote \
        -L "$endpoint:127.0.0.1:5567" -fNT "adb@$host"
fi

adb connect "$endpoint"
adb -s "$endpoint" get-state
