package local.tgs2.qwenvoice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

public final class FirmwareWakeReceiver extends BroadcastReceiver {
    static final String ACTION = "local.tgs2.home.FIRMWARE_WAKE";
    static final String SHORTCUT = "local.tgs2.home.FIRMWARE_SHORTCUT";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!ACTION.equals(action) && !(SHORTCUT.equals(action) && WakeService.ownsHardwareTurn())) return;
        long when = intent.getLongExtra("when", 0);
        long age = SystemClock.elapsedRealtime() - when;
        if (when <= 0 || age < 0 || age > 1800) return;
        context.startForegroundService(new Intent(context, WakeService.class)
            .setAction(action).putExtra("when", when));
    }
}
