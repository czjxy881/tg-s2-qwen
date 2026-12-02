package local.tgs2.qwenvoice;

import android.content.ContentProviderClient;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import org.json.JSONObject;
import org.json.JSONArray;
import org.json.JSONException;

final class NativeGenie {
    static final String TOOL = "delegate_to_genie";
    static final String LOCAL_WEATHER = "get_local_weather";
    static final String PACKAGE = "com.alibaba.ailabs.genie.smartapp";
    private static final String AUTHORITY = "com.alibaba.ailabs.genie.assistant.provider";
    private static final Uri API = Uri.parse("content://" + AUTHORITY + "/GenieApi");
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Runnable musicDismissal;

    static String command(JSONObject arguments) {
        String kind = arguments.optString("category");
        if (!("home".equals(kind) || "timer".equals(kind) || "alarm".equals(kind))) return null;
        String operation = arguments.optString("operation");
        if ("home".equals(kind)) {
            if (!("control".equals(operation) || "query".equals(operation))) return null;
        } else if ("timer".equals(kind) && "count_aloud".equals(operation)) {
            long seconds = arguments.optLong("seconds", 0);
            if (seconds <= 0 || seconds > Integer.MAX_VALUE || seconds != arguments.optDouble("seconds")) return null;
            // The original counted exercise supplies its own cadence and ends when interrupted.
            return "设置" + seconds + "秒倒计时";
        } else if (!("create".equals(operation) || "query".equals(operation) || "cancel".equals(operation))) {
            return null;
        }
        String text = arguments.optString("request").trim();
        if (text.isEmpty() || text.length() > 180 || text.contains("\n")) return null;
        return text;
    }

    static String weatherCommand(JSONObject arguments) {
        String period = arguments.optString("period", "今天");
        switch (period) {
            case "现在":
            case "昨天":
            case "今天":
            case "明天":
            case "后天":
            case "未来一周":
                break;
            default:
                return null;
        }
        switch (arguments.optString("detail", "概况")) {
            case "概况": return period + "天气怎么样";
            case "降雨": return period + "会下雨吗";
            case "气温": return period + "的气温是多少";
            case "最高气温": return period + "的最高气温是多少";
            case "最低气温": return period + "的最低气温是多少";
            case "空气质量": return period + "的空气质量怎么样";
            case "风力": return period + "的风力有多大";
            default: return null;
        }
    }

    // Send the user's heard wording, including questions and negation, to the paired-device executor.
    static String householdCommand(String transcript, String requested, String targetQuote, boolean query) {
        String spoken = transcript.trim().replaceFirst("^(?:天?猫精灵[，。！？,.!?\\s]*|精灵[，,\\s]+)", "");
        if (spoken.isEmpty() || spoken.length() > 180 || spoken.contains("\n")) return null;
        String words = compact(spoken);
        String request = compact(requested);
        String target = compact(targetQuote);
        boolean verbatim = request.length() >= 2 && words.contains(request);
        if (verbatim || (!target.isEmpty() && words.contains(target))) return spoken;
        // Read-only status queries commonly abbreviate “客房的灯” as “客房灯”.
        // The executor always receives the actual question in full.
        if (query) {
            for (int i = 0; i + 3 <= request.length(); i++) {
                if (words.contains(request.substring(i, i + 3))) return spoken;
            }
        }
        return null;
    }

    private static String compact(String value) {
        return value.replaceAll("[的\\p{P}\\p{Z}\\s]+", "").toLowerCase(java.util.Locale.ROOT);
    }

    static boolean isRetryPrompt(String transcript) {
        String words = compact(transcript).replaceFirst("^天猫精灵", "");
        return words.startsWith("主人我没有听清") || words.startsWith("主人我没听清");
    }

    private static ContentProviderClient open(Context context) {
        ProviderInfo provider = context.getPackageManager().resolveContentProvider(AUTHORITY, 0);
        if (provider == null || !provider.exported || !PACKAGE.equals(provider.packageName)) {
            throw new IllegalStateException("原生助手接口不可用");
        }
        ContentProviderClient client = context.getContentResolver().acquireUnstableContentProviderClient(API);
        if (client == null) throw new IllegalStateException("原生助手未连接");
        return client;
    }

    private static Bundle query(ContentProviderClient client, int method) throws RemoteException {
        try (Cursor cursor = client.query(API, null, "{\"method\":" + method + "}", null, null)) {
            return cursor == null ? Bundle.EMPTY : cursor.getExtras();
        }
    }

    static void endVoiceTurn(Context context) throws RemoteException {
        send(context, 11, context.getPackageName()); // GenieApi.exitSession
    }

    static void takeVoiceTurn(Context context) throws RemoteException {
        try (ContentProviderClient client = open(context)) {
            // A prior native reply can leave a confirmation such as “打开” listening,
            // independently of the ordinary recorder. End that dialog before taking a new turn.
            ContentValues dialog = new ContentValues();
            dialog.put("method", 19); // GenieApi.cancelMultiDialog
            client.insert(API, dialog);
            ContentValues page = new ContentValues();
            page.put("method", 6); // GenieApi.updatePageWakeupWordType
            page.put("wakeupType", WakeActivity.class.getName());
            page.put("pkg", context.getPackageName());
            client.insert(API, page);
        }
        endVoiceTurn(context);
    }

    static boolean caption(Context context, String text, boolean showIfHidden) throws RemoteException, JSONException {
        try (ContentProviderClient client = open(context)) {
            if (!query(client, 2).getBoolean("data")) {
                if (!showIfHidden) return false;
                ContentValues show = new ContentValues();
                show.put("method", 1);
                show.put("isShow", true);
                client.insert(API, show);
            }
            ContentValues line = new ContentValues();
            line.put("method", 3);
            line.put("param", new JSONObject().put("type", 10004).put("data", new JSONArray().put(text)).toString());
            client.insert(API, line);
            return true;
        }
    }

    static void hideUi(Context context) throws RemoteException {
        ContentValues values = new ContentValues();
        values.put("method", 1);
        values.put("isShow", false);
        try (ContentProviderClient client = open(context)) { client.insert(API, values); }
    }

    static void dismissMusicUi(Context context) {
        cancelMusicDismissal();
        Context app = context.getApplicationContext();
        dismissUi(app);
        // The stock wake animation can finish after the voice activity has handed off playback.
        musicDismissal = () -> {
            musicDismissal = null;
            if (!WakeService.ownsHardwareTurn()) dismissUi(app);
        };
        MAIN.postDelayed(musicDismissal, 800);
    }

    static void cancelMusicDismissal() {
        if (musicDismissal != null) MAIN.removeCallbacks(musicDismissal);
        musicDismissal = null;
    }

    private static void dismissUi(Context context) {
        try { hideUi(context); }
        catch (RemoteException | RuntimeException unavailable) { Log.w(WakeService.TAG, "native music UI unavailable"); }
    }

    static void submit(Context context, String command) throws RemoteException {
        cancelMusicDismissal();
        send(context, 15, command); // GenieApi.skillAttempt
    }

    static boolean speak(Context context, String text) throws RemoteException, JSONException {
        cancelMusicDismissal();
        // GenieApi.playTTS starts a native announcement without reopening the microphone.
        JSONObject speech = new JSONObject().put("sessionId", -1).put("tts", text)
            .put("pkg", context.getPackageName()).put("wakeupType", 1).put("secretKey", "")
            .put("isOpenMic", false).put("ignoreMute", false).put("feedback", true);
        String request = new JSONObject().put("method", 4).put("data", speech).toString();
        try (ContentProviderClient client = open(context);
             Cursor result = client.query(API, null, request, null, null)) {
            return result != null && result.getExtras().getInt("data", -1) > 0;
        }
    }

    private static void send(Context context, int method, String text) throws RemoteException {
        ContentValues values = new ContentValues();
        values.put("method", method);
        values.put("data", text);
        try (ContentProviderClient client = open(context)) {
            client.insert(API, values);
        }
    }
}
