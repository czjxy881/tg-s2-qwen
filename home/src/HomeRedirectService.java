package local.tgs2.home;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

public final class HomeRedirectService extends AccessibilityService {
    private static final String STOCK_PACKAGE = "com.alibaba.ailabs.genie.launcher";
    private static final String S7_STOCK_PACKAGE = "com.alibaba.ailabs.genie.children";
    private static final String STOCK_HOME = STOCK_PACKAGE + ".activity.AdultHomeActivity";
    private long lastLaunch = -1000;
    private MusicScreenHold musicScreenHold;
    private FirmwareWake firmwareWake;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && musicScreenHold == null) {
            musicScreenHold = new MusicScreenHold(this);
            musicScreenHold.start();
            firmwareWake = new FirmwareWake(this);
            firmwareWake.start();
            NightDisplay.apply(this);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        String eventPackage = String.valueOf(event.getPackageName());
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || !(STOCK_PACKAGE.equals(eventPackage) || S7_STOCK_PACKAGE.equals(eventPackage))
                || !STOCK_HOME.equals(String.valueOf(event.getClassName()))) return;

        long now = SystemClock.elapsedRealtime();
        if (now - lastLaunch < 700) return;
        lastLaunch = now;
        Intent home = new Intent(this, HomeActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(home);
            Log.i("TGS2Home", "Returned to the simple home screen");
        } catch (RuntimeException failure) {
            Log.w("TGS2Home", "Android declined to open the home screen", failure);
        }
    }

    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (firmwareWake != null) firmwareWake.close();
        if (musicScreenHold != null) musicScreenHold.stop();
        super.onDestroy();
    }
}
