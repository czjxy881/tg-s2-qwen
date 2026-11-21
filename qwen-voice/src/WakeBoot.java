package local.tgs2.qwenvoice;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class WakeBoot extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        context.startForegroundService(new Intent(context, WakeService.class));
    }
}
