package local.tgs2.home;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

import java.util.Calendar;

/** Lets Android turn off the physical panel instead of entering the clock dream at night. */
public final class NightDisplay extends BroadcastReceiver {
    private static final int NIGHT_START = 23;
    private static final int MORNING = 7;
    private static final String SCREENSAVER_ENABLED = "screensaver_enabled";
    private static final String BOUNDARY = "local.tgs2.home.NIGHT_DISPLAY_BOUNDARY";

    @Override public void onReceive(Context context, Intent intent) { apply(context); }

    static void apply(Context context) {
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return;
        Calendar now = Calendar.getInstance();
        boolean dark = atNight(now);
        int enabled = dark ? 0 : 1;
        try {
            if (Settings.Secure.getInt(context.getContentResolver(), SCREENSAVER_ENABLED, 1) != enabled) {
                Settings.Secure.putInt(context.getContentResolver(), SCREENSAVER_ENABLED, enabled);
            }
            Intent boundary = new Intent(context, NightDisplay.class).setAction(BOUNDARY);
            PendingIntent alarm = PendingIntent.getBroadcast(context, 0, boundary, PendingIntent.FLAG_IMMUTABLE);
            context.getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, nextBoundary(now).getTimeInMillis(), alarm);
            Log.i("TGS2Home", dark ? "Night standby active" : "Daytime clock active");
        } catch (RuntimeException failure) {
            Log.w("TGS2Home", "Could not apply the standby schedule");
        }
    }

    static boolean atNight(Calendar localTime) {
        int hour = localTime.get(Calendar.HOUR_OF_DAY);
        return hour >= NIGHT_START || hour < MORNING;
    }

    static Calendar nextBoundary(Calendar now) {
        Calendar next = (Calendar) now.clone();
        next.set(Calendar.HOUR_OF_DAY, atNight(now) ? MORNING : NIGHT_START);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (!next.after(now)) next.add(Calendar.DATE, 1);
        return next;
    }
}
