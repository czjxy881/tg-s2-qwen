package local.tgs2.qwenvoice;

import android.content.ContentProviderClient;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.RemoteException;

import org.json.JSONObject;
import org.json.JSONArray;
import org.json.JSONException;

final class NativeGenie {
    static final String TOOL = "delegate_to_genie";
    static final String PACKAGE = "com.alibaba.ailabs.genie.smartapp";
    private static final String AUTHORITY = "com.alibaba.ailabs.genie.assistant.provider";
    private static final Uri API = Uri.parse("content://" + AUTHORITY + "/GenieApi");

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

    static void submit(Context context, String command) throws RemoteException {
        send(context, 15, command); // GenieApi.skillAttempt
    }

    static boolean speak(Context context, String text) throws RemoteException, JSONException {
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
