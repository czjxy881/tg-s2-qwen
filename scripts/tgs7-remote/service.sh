#!/system/bin/sh
set -eu

module=${0%/*}
while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 3; done
[ "$(getprop ro.adb.secure)" = 1 ]
[ -s "$module/host-key" ]
[ -s "$module/client.pub" ]

# Apply both firewall rules before asking adbd to listen.
for tables in /system/bin/iptables /system/bin/ip6tables; do
    "$tables" -w -C INPUT '!' -i lo -p tcp --dport 5567 -j DROP 2>/dev/null ||
        "$tables" -w -I INPUT 1 '!' -i lo -p tcp --dport 5567 -j DROP
done

export GOMAXPROCS=2
"$module/tgs7-ssh" -subnet "$(cat "$module/subnet")" \
    -host-key "$module/host-key" -client-key "$module/client.pub" &
server=$!
sleep 1
kill -0 "$server"
setprop service.adb.tcp.port 5567
setprop ctl.restart adbd
wait "$server"
