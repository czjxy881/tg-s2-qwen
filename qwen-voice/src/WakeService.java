package local.tgs2.qwenvoice;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;

public final class WakeService extends Service {
    static final String WAKE = "local.tgs2.qwenvoice.VOICE_WAKE";
    static final String TAG = "TGS2Route";
    private static final String CHANNEL = "local-wake";
    private final Handler main = new Handler(Looper.getMainLooper());
    private static WakeMicrophone microphone;
    private static WakeMicrophone.Reader pendingInput;
    private static long pendingWake;
    private static long candidate;
    private static boolean hardwareDialog;
    private long lastClaim;
    private final Runnable claim = this::claimWake;
    private final Runnable releaseShortcut = this::releaseNativeShortcut;

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "语音唤醒", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("天猫精灵语音唤醒")
            .setContentText("在音箱本地等待唤醒词").setOngoing(true).build());
        CountdownReceiver.restore(this);
        // The firmware now owns keyword recognition. Reclaim the extracted 2.4.x model on upgrade.
        File oldModel = new File(getNoBackupFilesDir(), "wenetspeech-kws-20240101-v1");
        File[] modelFiles = oldModel.listFiles();
        if (modelFiles != null) {
            for (File file : modelFiles) if (file.isFile()) file.delete();
            oldModel.delete();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            if (microphone == null) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                        || VoiceCredentials.read(this) == null) {
                    stopSelf();
                    return START_NOT_STICKY;
                }
                microphone = new WakeMicrophone();
            }
            if (intent != null && FirmwareWakeReceiver.ACTION.equals(intent.getAction())) {
                Log.i(TAG, "firmware wake received");
                try {
                    wakeDetected(intent.getLongExtra("when", 0));
                } catch (RemoteException | RuntimeException unavailable) {
                    Log.w(TAG, "native wake unavailable: " + unavailable.getClass().getSimpleName());
                }
            } else if (intent != null && FirmwareWakeReceiver.SHORTCUT.equals(intent.getAction()) && ownsHardwareTurn()) {
                // The stock bubble also recognizes in-page quick commands during a spoken sentence.
                // Release that recorder only while Qwen owns this turn, before native delegation.
                Log.i(TAG, "native in-dialog shortcut released");
                releaseNativeShortcut();
                main.removeCallbacks(releaseShortcut);
                main.postDelayed(releaseShortcut, 160);
            }
            return START_STICKY;
        } catch (Exception unavailable) {
            Log.w(TAG, "wake setup unavailable");
        }
        stopSelf();
        return START_NOT_STICKY;
    }

    private void wakeDetected(long when) throws RemoteException {
        long now = SystemClock.elapsedRealtime();
        if (when <= 0 || when > now || now - when > 1800 || (candidate != 0 && now - candidate <= 1800)
                || (lastClaim != 0 && (now - lastClaim < 1100 || when <= lastClaim + 250))
                || getSystemService(AudioManager.class).isMicrophoneMute()) return;
        NativeGenie.cancelMusicDismissal();
        // On this firmware the native recorder may start just after wake arbitration.
        // Release it immediately, then again when handing the buffered command to Qwen.
        NativeGenie.takeVoiceTurn(this);
        candidate = when;
        Log.i(TAG, "native wake input released");
        main.removeCallbacks(claim);
        main.postDelayed(claim, 320);
    }

    private void claimWake() {
        if (candidate == 0 || microphone == null) return;
        if (SystemClock.elapsedRealtime() - candidate > 1800 || getSystemService(AudioManager.class).isMicrophoneMute()) {
            candidate = 0;
            return;
        }
        try {
            WakeMicrophone.Reader reader = microphone.since(candidate - 1050);
            if (reader == null) {
                main.postDelayed(claim, 50);
                return;
            }
            QQPlaybackStart.cancel();
            QQTrackPicker.cancelSelection();
            NativeGenie.takeVoiceTurn(this);
            NativeGenie.hideUi(this);
            lastClaim = SystemClock.elapsedRealtime();
            candidate = 0;
            pendingWake = lastClaim;
            pendingInput = reader;
            Log.i(TAG, "physical wake claimed");
            startActivity(new Intent(this, WakeActivity.class).setAction(WAKE).putExtra("wake", lastClaim)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP));
            long id = lastClaim;
            main.postDelayed(() -> { if (pendingWake == id) takeInput(); }, 4000);
        } catch (RemoteException | RuntimeException failure) {
            candidate = 0;
            Log.w(TAG, "native wake unavailable: " + failure.getClass().getSimpleName());
        }
    }

    static boolean ownsHardwareTurn() { return candidate != 0 || pendingWake != 0 || hardwareDialog; }
    static void setHardwareDialog(boolean active) { hardwareDialog = active; }

    private void releaseNativeShortcut() {
        if (!ownsHardwareTurn()) return;
        try { NativeGenie.endVoiceTurn(this); }
        catch (RemoteException | RuntimeException unavailable) { Log.w(TAG, "native shortcut release unavailable"); }
    }

    static WakeMicrophone.Reader liveInput() {
        return microphone == null ? null : microphone.since(SystemClock.elapsedRealtime());
    }

    static boolean matches(long request) { return request != 0 && request == pendingWake; }

    static WakeMicrophone.Reader takeInput() {
        WakeMicrophone.Reader input = pendingInput;
        pendingInput = null;
        pendingWake = 0;
        return input;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        candidate = 0;
        hardwareDialog = false;
        if (microphone != null) microphone.close();
        microphone = null;
        takeInput();
        super.onDestroy();
    }
}
