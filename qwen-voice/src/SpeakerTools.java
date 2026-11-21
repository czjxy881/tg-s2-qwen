package local.tgs2.qwenvoice;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SpeakerTools {
    static final String PLAY_MUSIC = "play_music";
    static final String PLAY_MUSIC_SELECTION = "play_music_selection";
    static final String CONTROL_MUSIC = "control_music";
    private static final String SET_VOLUME = "set_volume";
    private static final String QQ_HD = QQTrackPicker.QQ;
    private static final int MAX_CANDIDATES = 10;

    static JSONArray describe() throws JSONException {
        JSONObject music = new JSONObject()
            .put("song", property("string", "完整歌名"))
            .put("artist", property("string", "用户指定的歌手。可省略。"));
        JSONObject candidate = new JSONObject().put("type", "object")
            .put("properties", new JSONObject().put("song", property("string", "这首歌的准确歌名"))
                .put("artist", property("string", "这首歌的实际演唱者")))
            .put("required", new JSONArray().put("song").put("artist"));
        JSONObject selection = new JSONObject()
            .put("title", property("string", "简短歌单标题，体现用户的选歌条件。"))
            .put("artist", property("string", "用户限定单一歌手时照填写该歌手。其他情况省略。"))
            .put("count", property("integer", "要播放的首数，1 到 8。用户说几首就填几首，没说填 5。"))
            .put("tracks", property("array", "最多十个候选，按匹配程度排序。用户明确给了曲目时，只列出这些曲目。其他情况可多给几首备选。")
                .put("items", candidate));
        JSONObject volume = new JSONObject()
            .put("percent", property("integer", "目标音量，0 到 100"))
            .put("adjust_by", property("integer", "增减的百分点。大一点用 10，小一点用 -10。"));
        JSONObject transport = new JSONObject().put("action", property("string", "对当前 QQ 音乐播放队列执行的操作。")
            .put("enum", new JSONArray().put("resume").put("pause").put("stop").put("next").put("previous")));
        JSONObject nativeRequest = new JSONObject()
            .put("category", property("string", "home 为已绑定家电，timer 为倒计时，alarm 为闹钟。")
                .put("enum", new JSONArray().put("home").put("timer").put("alarm")))
            .put("operation", property("string", "query 查询，create 新建普通倒计时或闹钟，cancel 取消，control 控制家电。仅在用户希望倒数时出声报数或明确指定原生倒计时时，对 timer 使用 count_aloud。")
                .put("enum", new JSONArray().put("query").put("create").put("cancel").put("control").put("count_aloud")))
            .put("seconds", property("integer", "新建倒计时或原生倒数报数必须填写总秒数。查询或取消时，仅在用户指定原始时长时填写。"))
            .put("label", property("string", "新建、查询、取消倒计时时填用户明确说的名称，例如煮面、烧水，只填名称。没有名称时省略。"))
            .put("all", property("boolean", "只有用户明确说取消所有倒计时时填 true。"))
            .put("target_quote", property("string", "家电操作逐字填写用户本轮说出的设备或场景名称，例如灯。倒计时、闹钟填空字符串。"))
            .put("request", property("string", "一句可直接执行的中文指令，保留用户说的房间、设备、时间、动作或查询。"));
        return new JSONArray()
            .put(function(PLAY_MUSIC, "在 QQ 音乐 HD 播放一首明确指定的歌曲。", music, new JSONArray()))
            .put(function(PLAY_MUSIC_SELECTION, "从符合用户全部条件的候选中筛选并在 QQ 音乐 HD 连续播放。",
                selection, new JSONArray().put("title").put("tracks")))
            .put(function(CONTROL_MUSIC, "让 QQ 音乐 HD 放音乐、继续、暂停、停止或切歌。没有指定歌曲的放音乐使用 resume。", transport, new JSONArray().put("action")))
            .put(function(SET_VOLUME, "改变音箱媒体音量。只填 percent 或 adjust_by 其中一个。", volume, new JSONArray()))
            .put(function(NativeGenie.TOOL, "使用音箱执行或查询家电、倒计时、闹钟。家电和闹钟由原生助手播报。倒计时返回实际执行结果，请简短读出。",
                nativeRequest, new JSONArray().put("category").put("operation").put("request").put("target_quote")));
    }

    private static JSONObject function(String name, String description, JSONObject properties,
                                       JSONArray required) throws JSONException {
        JSONObject parameters = new JSONObject().put("type", "object")
            .put("properties", properties).put("required", required);
        return new JSONObject().put("type", "function").put("function", new JSONObject()
            .put("name", name).put("description", description).put("parameters", parameters));
    }

    private static JSONObject property(String type, String description) throws JSONException {
        return new JSONObject().put("type", type).put("description", description);
    }

    static JSONObject execute(Context context, String name, String arguments) throws JSONException {
        JSONObject args;
        try {
            args = new JSONObject(arguments);
        } catch (JSONException invalid) {
            return result(false, "工具参数格式无效");
        }
        switch (name) {
            case PLAY_MUSIC: return playMusic(args);
            case PLAY_MUSIC_SELECTION: return playSelection(args);
            case CONTROL_MUSIC: return controlMusic(context, args.optString("action"));
            case SET_VOLUME: return setVolume(context.getSystemService(AudioManager.class), args);
            default: return result(false, "此工具暂未接入音箱");
        }
    }

    private static JSONObject controlMusic(Context context, String action) throws JSONException {
        QQTrackPicker.cancelSelection();
        QQPlaybackStart.cancel();
        int mode;
        switch (action) {
            case "resume": mode = 0; break;
            case "pause":
            case "stop": mode = 1; break;
            case "previous": mode = 2; break;
            case "next": mode = 3; break;
            default: return result(false, "无法识别播放操作");
        }
        // QQ Music HD exposes its queue transport through its third-party receiver.
        Uri uri = new Uri.Builder().scheme("qqmusicpad").authority("player")
            .appendQueryParameter("action", "20").appendQueryParameter("m0", Integer.toString(mode)).build();
        Intent control = new Intent(Intent.ACTION_VIEW, uri)
            .setClassName(QQ_HD, QQ_HD + ".app.reciver.BroadcastReceiverCenterForThird");
        if (context.getPackageManager().queryBroadcastReceivers(control, 0).isEmpty()) {
            return result(false, "QQ 音乐 HD 的播放控制接口不可用");
        }
        try {
            if ("resume".equals(action)) QQPlaybackStart.resume(context, control);
            else context.sendBroadcast(control);
            return result(true, "已将播放控制交给 QQ 音乐 HD");
        } catch (SecurityException failure) {
            return result(false, "QQ 音乐 HD 未接受播放控制");
        }
    }

    private static JSONObject playMusic(JSONObject args) throws JSONException {
        QQPlaybackStart.cancel();
        String song = args.optString("song", "").trim();
        String artist = args.optString("artist", "").trim();
        if ((song.isEmpty() && artist.isEmpty()) || song.length() + artist.length() > 140)
            return result(false, "请提供有效歌名或歌手");
        return QQTrackPicker.request(song, artist) ? result(true, "正在 QQ 音乐中点歌")
            : result(false, "请在辅助功能中开启 QQ 音乐 HD 点歌");
    }

    private static JSONObject playSelection(JSONObject args) throws JSONException {
        String artist = args.optString("artist").trim();
        String title = args.optString("title").trim();
        if (title.codePointCount(0, title.length()) > 28) title = title.substring(0, title.offsetByCodePoints(0, 28));
        if (title.isEmpty()) title = "语音选歌";
        int count = Math.max(1, Math.min(8, args.optInt("count", 5)));
        JSONArray tracks = args.optJSONArray("tracks");
        List<QQCatalog.Query> candidates = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (tracks != null && artist.length() <= 80) {
            String onlySinger = QQCatalog.normalized(artist);
            for (int i = 0; i < Math.min(tracks.length(), MAX_CANDIDATES); i++) {
                JSONObject track = tracks.optJSONObject(i);
                if (track == null) continue;
                String song = track.optString("song").trim();
                String singer = track.optString("artist").trim();
                if (song.isEmpty() || singer.isEmpty() || song.length() + singer.length() > 140) continue;
                String singerKey = QQCatalog.normalized(singer);
                if (!onlySinger.isEmpty() && !onlySinger.equals(singerKey)) continue;
                if (seen.add(QQCatalog.normalized(song) + "\n" + singerKey)) {
                    candidates.add(new QQCatalog.Query(song, singer));
                }
            }
        }
        if (candidates.isEmpty()) return result(false, "没有可核对歌名和歌手的候选歌曲");
        QQPlaybackStart.cancel();
        return QQTrackPicker.request(candidates, count, title) ? result(true, "正在 QQ 音乐中匹配并播放选曲")
            : result(false, "请在辅助功能中开启 QQ 音乐 HD 点歌");
    }

    private static JSONObject setVolume(AudioManager audio, JSONObject args) throws JSONException {
        boolean absolute = args.has("percent");
        if (absolute == args.has("adjust_by")) {
            return result(false, "请提供目标音量或调节幅度");
        }
        int value = args.optInt(absolute ? "percent" : "adjust_by", Integer.MIN_VALUE);
        if (value < (absolute ? 0 : -100) || value > 100) {
            return result(false, "音量参数超出范围");
        }
        int stream = AudioManager.STREAM_MUSIC;
        int maximum = audio.getStreamMaxVolume(stream);
        int current = Math.round(100f * audio.getStreamVolume(stream) / maximum);
        int target = absolute ? value : Math.max(0, Math.min(100, current + value));
        try {
            audio.setStreamVolume(stream, Math.round(target * maximum / 100f), 0);
            int actual = Math.round(100f * audio.getStreamVolume(stream) / maximum);
            return result(true, "媒体音量已调整").put("percent", actual);
        } catch (SecurityException failure) {
            return result(false, "音箱当前不允许调整媒体音量");
        }
    }

    private static JSONObject result(boolean ok, String message) throws JSONException {
        return new JSONObject().put("ok", ok).put("message", message);
    }
}
