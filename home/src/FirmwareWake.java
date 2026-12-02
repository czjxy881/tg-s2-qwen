package local.tgs2.home;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Delivers the local firmware's accepted physical wake word to the voice app. */
final class FirmwareWake implements AutoCloseable {
    private static final String VOICE = "local.tgs2.qwenvoice";
    private static final String ACTION = "local.tgs2.home.FIRMWARE_WAKE";
    private static final String SHORTCUT = "local.tgs2.home.FIRMWARE_SHORTCUT";
    private static final String FILTER = "startTalk,.*type:active, *wakeupWord:tian mao jing ling"
        + "|completeRequstWakeupInfo,[0-9]+:local dialog wakeup";
    private static final String S7_KEYWORD_FILTER = "completeRequstWakeupInfo,[0-9]+:wakeup word is 天猫精灵, *pinyin is tian mao jing ling";
    private static final String S7_ACCEPTED_FILTER = "onListenStarted,[0-9]+: *-?[0-9]+, *-?[0-9]+, *tian mao jing ling, *天猫精灵";
    private static final long S7_WAKE_WINDOW_MS = 1800;
    // Logd supplies the UID and timestamp. Accept only the system UID and the exact keyword.
    private static final String SYSTEM_EVENT = "^\\s*(\\d+)\\.(\\d{3})\\s+1000\\s+\\d+\\s+\\d+\\s+[DI]\\s+";
    private static final Pattern WAKE = Pattern.compile(SYSTEM_EVENT + "AGSpeechEngineProxy\\s*:\\s*"
        + "startTalk,\\d+:\\[NearbyWakeup\\]\\s*type:active,\\s*wakeupWord:tian mao jing ling"
        + "\\s*(?:[,;].*)?$");
    private static final Pattern DIALOG = Pattern.compile(SYSTEM_EVENT
        + "WakeupManager\\s*:\\s*completeRequstWakeupInfo,\\d+:local dialog wakeup\\s*$");
    private static final Pattern S7_KEYWORD = Pattern.compile(SYSTEM_EVENT + "WakeupManager\\s*:\\s*"
        + S7_KEYWORD_FILTER + "\\s*$");
    private static final Pattern S7_ACCEPTED = Pattern.compile(SYSTEM_EVENT + "AGSpeechEngineProxy\\s*:\\s*"
        + S7_ACCEPTED_FILTER + "\\s*(?:,.*)?$");
    private final Context context;
    private final Thread worker = new Thread(this::listen, "genie-physical-wake");
    private volatile boolean running = true;
    private Process process;

    FirmwareWake(Context context) { this.context = context.getApplicationContext(); }
    void start() { worker.start(); }

    private void listen() {
        while (running) {
            try {
                if (context.checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED) {
                    readWakeEvents();
                }
            } catch (IOException | RuntimeException unavailable) {
                if (running) Log.w("TGS2Home", "Firmware wake listener restarting");
            }
            try { if (running) Thread.sleep(3000); }
            catch (InterruptedException closed) { return; }
        }
    }

    private void readWakeEvents() throws IOException {
        long start = System.currentTimeMillis();
        String from = String.format(Locale.US, "%d.%03d", start / 1000, start % 1000);
        boolean s7 = "ailabs_s7".equals(Build.DEVICE);
        String filter = s7 ? FILTER + "|" + S7_KEYWORD_FILTER + "|" + S7_ACCEPTED_FILTER : FILTER;
        Process reader;
        synchronized (this) {
            if (!running) return;
            reader = new ProcessBuilder("/system/bin/logcat", "-b", "main", "-T", from,
                "-v", "threadtime", "-v", "uid", "-v", "epoch", "-e", filter,
                "AGSpeechEngineProxy:D", "WakeupManager:D", "*:S").redirectErrorStream(true).start();
            process = reader;
        }
        try (BufferedReader input = new BufferedReader(
                new InputStreamReader(reader.getInputStream(), StandardCharsets.UTF_8))) {
            Log.i("TGS2Home", "Firmware wake listener active");
            String line;
            long s7KeywordAt = 0;
            while (running && (line = input.readLine()) != null) {
                Matcher match = WAKE.matcher(line);
                String action = ACTION;
                if (!match.matches()) {
                    // S7 reports the physical keyword before arbitration and acceptance when recording begins.
                    if (s7 && (match = S7_KEYWORD.matcher(line)).matches()) {
                        s7KeywordAt = timestamp(match);
                        continue;
                    }
                    if (s7 && (match = S7_ACCEPTED.matcher(line)).matches()) {
                        long elapsed = timestamp(match) - s7KeywordAt;
                        if (s7KeywordAt < start || elapsed < 0 || elapsed > S7_WAKE_WINDOW_MS) continue;
                        s7KeywordAt = 0;
                    } else {
                        match = DIALOG.matcher(line);
                        if (!match.matches()) continue;
                        action = SHORTCUT;
                    }
                }
                long at = timestamp(match);
                long age = System.currentTimeMillis() - at;
                if (at < start || age < 0 || age > 1500) continue;
                Intent wake = new Intent(action)
                    .setComponent(new ComponentName(VOICE, VOICE + ".FirmwareWakeReceiver"))
                    .putExtra("when", SystemClock.elapsedRealtime() - age);
                context.sendBroadcast(wake);
            }
        } finally {
            synchronized (this) { reader.destroy(); process = null; }
        }
    }

    private static long timestamp(Matcher match) {
        return Long.parseLong(match.group(1)) * 1000 + Long.parseLong(match.group(2));
    }

    @Override public synchronized void close() {
        running = false;
        if (process != null) process.destroy();
        worker.interrupt();
    }
}
