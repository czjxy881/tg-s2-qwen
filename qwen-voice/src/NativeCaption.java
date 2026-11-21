package local.tgs2.qwenvoice;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;

final class NativeCaption {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable draw = this::draw;
    private long lastDraw;
    private long holdUntil;
    private String pending;
    private String displayed;

    NativeCaption(Context context) { this.context = context; }

    void set(String text) {
        set(text, false);
    }

    void finishAnswer(String text) {
        set(text, true);
    }

    private void set(String text, boolean hold) {
        String next = text.trim();
        if (next.isEmpty()) return;
        int count = next.codePointCount(0, next.length());
        if (count > 80) next = "…" + next.substring(next.offsetByCodePoints(0, count - 79));
        if (next.equals(pending) && !hold) return;
        holdUntil = hold ? SystemClock.uptimeMillis() + 4800 : 0;
        pending = next;
        main.removeCallbacks(draw);
        if (hold || !next.equals(displayed)) main.postAtTime(draw, Math.max(SystemClock.uptimeMillis(), lastDraw + 220));
    }

    private void draw() {
        if (pending == null) return;
        try {
            boolean holding = SystemClock.uptimeMillis() < holdUntil;
            if (!NativeGenie.caption(context, pending, holding || !pending.equals(displayed))) return;
            displayed = pending;
        } catch (RemoteException | RuntimeException | JSONException unavailable) {
            Log.w(WakeService.TAG, "native caption unavailable");
        }
        lastDraw = SystemClock.uptimeMillis();
        if (lastDraw + 550 < holdUntil) main.postDelayed(draw, 550);
    }

    void endHold() {
        holdUntil = 0;
        main.removeCallbacks(draw);
    }

    void close() {
        endHold();
        pending = null;
        if (displayed == null) return;
        displayed = null;
        try { NativeGenie.hideUi(context); }
        catch (RemoteException | RuntimeException unavailable) { Log.w(WakeService.TAG, "native caption closed"); }
    }
}
