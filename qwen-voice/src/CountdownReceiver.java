package local.tgs2.qwenvoice;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.RemoteException;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Android owns each deadline. A new voice session cannot dismiss a running timer. */
public final class CountdownReceiver extends BroadcastReceiver {
    private static final String EXPIRE = "local.tgs2.qwenvoice.COUNTDOWN_DUE";
    private static final String CHANNEL = "countdowns";
    private static final String MUSIC_TIMER = "qq-music-stop";
    private static final String POMODORO_TIMER = "pomodoro";

    private static SharedPreferences store(Context context) {
        return context.getSharedPreferences("countdowns", Context.MODE_PRIVATE);
    }

    private static PendingIntent signal(Context context, String id) {
        Intent intent = new Intent(context, CountdownReceiver.class).setAction(EXPIRE)
            .setData(Uri.fromParts("countdown", id, null));
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private static int boot(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static long deadline(Context context, JSONObject timer) throws JSONException {
        int current = boot(context);
        if (current >= 0 && current == timer.getInt("boot")) return timer.getLong("elapsed");
        return SystemClock.elapsedRealtime() + timer.getLong("wall") - System.currentTimeMillis();
    }

    private static void arm(Context context, String id, long elapsed) {
        context.getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, Math.max(elapsed, SystemClock.elapsedRealtime()), signal(context, id));
    }

    // The monotonic clock drives live timers. The wall-clock copy is only needed across a reboot.
    static void restore(Context context) {
        SharedPreferences saved = store(context);
        SharedPreferences.Editor updated = saved.edit();
        for (String id : saved.getAll().keySet()) {
            try {
                JSONObject timer = new JSONObject(saved.getString(id, ""));
                long elapsed = deadline(context, timer);
                long wall = System.currentTimeMillis() + elapsed - SystemClock.elapsedRealtime();
                timer.put("boot", boot(context)).put("elapsed", elapsed).put("wall", wall);
                updated.putString(id, timer.toString());
                arm(context, id, elapsed);
            } catch (JSONException | RuntimeException failure) {
                Log.w(WakeService.TAG, "could not restore countdown", failure);
            }
        }
        updated.apply();
    }

    private static String duration(long seconds) {
        StringBuilder text = new StringBuilder();
        if (seconds >= 3600) text.append(seconds / 3600).append("小时");
        if (seconds / 60 % 60 > 0) text.append(seconds / 60 % 60).append("分");
        if (seconds % 60 > 0 || text.length() == 0) text.append(seconds % 60).append("秒");
        return text.toString();
    }

    private static JSONObject result(boolean ok, String message) throws JSONException {
        return new JSONObject().put("ok", ok).put("message", message);
    }

    private static String timerName(String label) {
        return label.trim().replaceFirst("(倒计时|计时器)$", "").trim();
    }

    // Resolve names against saved timers when the model omits the label field but the user said it.
    private static String namedIn(SharedPreferences saved, String utterance) throws JSONException {
        String match = "";
        for (String id : saved.getAll().keySet()) {
            if (MUSIC_TIMER.equals(id)) continue;
            String name = timerName(new JSONObject(saved.getString(id, "")).getString("label"));
            if (name.isEmpty() || !utterance.contains(name)) continue;
            if (!match.isEmpty() && !match.equals(name)) return "";
            match = name;
        }
        return match;
    }

    private static JSONObject start(Context context, SharedPreferences saved, String id, String label,
                                    long seconds, String confirmation) throws JSONException {
        long elapsed = SystemClock.elapsedRealtime() + seconds * 1000;
        JSONObject timer = new JSONObject().put("label", label).put("seconds", seconds)
            .put("boot", boot(context)).put("elapsed", elapsed).put("wall", System.currentTimeMillis() + seconds * 1000);
        String previous = saved.getString(id, null);
        if (!saved.edit().putString(id, timer.toString()).commit()) return result(false, "音箱无法保存这次计时。");
        try {
            arm(context, id, elapsed);
        } catch (RuntimeException failure) {
            saved.edit().putString(id, previous).commit();
            return result(false, "系统未能启动计时。");
        }
        Log.i(WakeService.TAG, "countdown scheduled " + seconds + "s");
        return result(true, confirmation);
    }

    static JSONObject executePreset(Context context, JSONObject args, boolean music) throws JSONException {
        String action = args.optString("action");
        String id = music ? MUSIC_TIMER : POMODORO_TIMER;
        String name = music ? "QQ 音乐的睡眠定时" : "番茄钟";
        SharedPreferences saved = store(context);
        String entry = saved.getString(id, null);
        switch (action) {
            case "query":
                if (entry == null) return result(true, "没有正在运行的" + name + "。");
                JSONObject timer = new JSONObject(entry);
                long left = Math.max(0, deadline(context, timer) - SystemClock.elapsedRealtime());
                String label = music ? name : name + "的" + timer.getString("label") + "时间";
                return result(true, label + "还剩" + duration((left + 999) / 1000) + "。");
            case "cancel":
                if (entry == null) return result(true, "没有正在运行的" + name + "。");
                if (!saved.edit().remove(id).commit()) return result(false, "未能保存取消操作。");
                context.getSystemService(AlarmManager.class).cancel(signal(context, id));
                return result(true, "已取消" + name + "。");
            default:
                boolean isBreak = "break".equals(action);
                if (music ? !"create".equals(action) : !isBreak && !"focus".equals(action)) {
                    return result(false, "无法识别计时操作。");
                }
                long defaultSeconds = music ? 0 : isBreak ? 300 : 1500;
                long seconds = args.optLong("seconds", defaultSeconds);
                if (seconds <= 0 || seconds > 86400 || seconds != args.optDouble("seconds", defaultSeconds)) {
                    return result(false, "请给一个不超过 24 小时的计时时长。");
                }
                String phase = isBreak ? "休息" : "专注";
                String confirmation = music ? duration(seconds) + "后会停止 QQ 音乐。"
                    : duration(seconds) + "的" + phase + "计时已经开始。";
                return start(context, saved, id, music ? "" : phase, seconds, confirmation);
        }
    }

    static JSONObject execute(Context context, JSONObject args, String utterance) throws JSONException {
        String operation = args.getString("operation");
        String label = timerName(args.optString("label"));
        if (label.length() > 60 || label.contains("\n")) return result(false, "请给倒计时起一个短名称。");
        long seconds = args.optLong("seconds", 0);
        if (args.has("seconds") && (seconds <= 0 || seconds > Integer.MAX_VALUE
                || seconds != args.optDouble("seconds"))) return result(false, "请给出正整数秒的时长。");
        SharedPreferences saved = store(context);
        if ("create".equals(operation)) {
            if (seconds == 0) return result(false, "请告诉我倒计时时长。");
            return start(context, saved, UUID.randomUUID().toString(), label, seconds,
                duration(seconds) + label + "倒计时已经开始。");
        }

        JSONArray matches = new JSONArray();
        List<String> ids = new ArrayList<>();
        if (label.isEmpty() && !args.optBoolean("all")) {
            label = namedIn(saved, utterance.isEmpty() ? args.optString("request") : utterance);
        }
        for (String id : saved.getAll().keySet()) {
            if (MUSIC_TIMER.equals(id)) continue;
            JSONObject timer = new JSONObject(saved.getString(id, ""));
            String name = timerName(timer.getString("label"));
            long total = timer.getLong("seconds");
            if ((!label.isEmpty() && !label.equals(name)) || (seconds != 0 && seconds != total)) continue;
            long left = Math.max(0, deadline(context, timer) - SystemClock.elapsedRealtime());
            ids.add(id);
            matches.put(new JSONObject().put("label", name).put("duration_seconds", total)
                .put("remaining_seconds", (left + 999) / 1000));
        }
        if (ids.isEmpty()) return result(true, "没有找到对应的运行中倒计时。");
        if ("query".equals(operation)) {
            Log.i(WakeService.TAG, "countdown queried " + matches.getJSONObject(0).getLong("remaining_seconds") + "s");
            if (ids.size() == 1) return result(true, label + "倒计时还剩" + duration(matches.getJSONObject(0).getLong("remaining_seconds")) + "。");
            return result(true, "当前有" + ids.size() + "个倒计时。请按列表报告。").put("timers", matches);
        }
        if (!"cancel".equals(operation)) return result(false, "无法识别计时操作。");
        if (ids.size() > 1 && !args.optBoolean("all")) {
            return result(false, "有多个倒计时。请用名称或原始时长确认要取消哪一个。").put("timers", matches);
        }
        SharedPreferences.Editor edit = saved.edit();
        for (String id : ids) edit.remove(id);
        if (!edit.commit()) return result(false, "未能保存取消操作。");
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        for (String id : ids) alarms.cancel(signal(context, id));
        Log.i(WakeService.TAG, "countdown canceled " + ids.size());
        return result(true, "已取消" + ids.size() + "个倒计时。");
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_TIME_CHANGED.equals(intent.getAction())) {
            restore(context);
            return;
        }
        if (!EXPIRE.equals(intent.getAction()) || intent.getData() == null) return;
        String id = intent.getData().getSchemeSpecificPart();
        SharedPreferences saved = store(context);
        String entry = saved.getString(id, null);
        if (entry == null) return;  // A canceled or already delivered alarm.
        try {
            JSONObject timer = new JSONObject(entry);
            long due = deadline(context, timer);
            if (due > SystemClock.elapsedRealtime()) {
                arm(context, id, due);
                return;
            }
            saved.edit().remove(id).commit();
            if (MUSIC_TIMER.equals(id)) {
                JSONObject result = SpeakerTools.execute(context, SpeakerTools.CONTROL_MUSIC, "{\"action\":\"pause\"}");
                Log.i(WakeService.TAG, result.optBoolean("ok") ? "music sleep timer paused QQ HD" : "music sleep timer could not pause QQ HD");
                return;
            }
            String message = timer.getString("label") + "倒计时结束了。";
            Log.i(WakeService.TAG, "countdown expired");
            // A local chime works even when the vendor's speech service is offline.
            try {
                notifyElapsed(context, id, message);
            } catch (RuntimeException unavailable) {
                Log.w(WakeService.TAG, "countdown notification unavailable", unavailable);
            }
            boolean accepted = NativeGenie.speak(context, message);
            Log.i(WakeService.TAG, accepted ? "countdown native speech accepted" : "countdown chime only");
        } catch (JSONException | RemoteException | RuntimeException failure) {
            Log.w(WakeService.TAG, "countdown delivery error", failure);
        }
    }

    private static void notifyElapsed(Context context, String id, String message) {
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "倒计时提醒", NotificationManager.IMPORTANCE_HIGH);
        Uri sound = Uri.parse("android.resource://" + context.getPackageName() + "/raw/countdown_chime");
        channel.setSound(sound, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        notifications.createNotificationChannel(channel);
        Notification notice = new Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(message)
            .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setTimeoutAfter(60000).build();
        notifications.notify(id, 2, notice);
    }
}
