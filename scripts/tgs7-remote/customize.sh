[ "$(getprop ro.product.device)" = ailabs_s7 ] || abort "This module is for the AILABS S7."
set_perm "$MODPATH/tgs7-ssh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755

old_key="$NVBASE/modules/tgs7_ssh_adb/host-key"
if [ -s "$old_key" ]; then
    cp -p "$old_key" "$MODPATH/host-key" || abort "Unable to retain the existing SSH host key."
fi
public_key=$("$MODPATH/tgs7-ssh" -initialize -host-key "$MODPATH/host-key") || abort "Unable to create the SSH host key."
set_perm "$MODPATH/host-key" 0 0 0600
/system/bin/log -p i -t TGS7Remote "SSH host public key $public_key"
ui_print "SSH host public key $public_key"
