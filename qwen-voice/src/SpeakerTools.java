package local.tgs2.qwenvoice;

import android.content.ActivityNotFoundException;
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
import java.util.concurrent.ThreadLocalRandom;

final class SpeakerTools {
    static final String PLAY_MUSIC = "play_music";
    static final String PLAY_MUSIC_SELECTION = "play_music_selection";
    static final String PLAY_MUSIC_FAVORITES = "play_music_favorites";
    static final String CONTROL_MUSIC = "control_music";
    private static final String MUSIC_SLEEP_TIMER = "music_sleep_timer";
    private static final String POMODORO_TIMER = "pomodoro_timer";
    private static final String RANDOM_DRAW = "random_draw";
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
        JSONObject sleepTimer = new JSONObject()
            .put("action", property("string", "设置、查询或取消 QQ 音乐定时停止。")
                .put("enum", new JSONArray().put("create").put("query").put("cancel")))
            .put("seconds", property("integer", "设置时填写用户指定的总秒数。"));
        JSONObject pomodoro = new JSONObject()
            .put("action", property("string", "开始专注、开始休息、查询或取消番茄钟。")
                .put("enum", new JSONArray().put("focus").put("break").put("query").put("cancel")))
            .put("seconds", property("integer", "用户指定时填写总秒数。省略时专注 25 分钟，休息 5 分钟。"));
        JSONObject draw = new JSONObject()
            .put("action", property("string", "抛硬币、掷六面骰子或从选项中抽一个。")
                .put("enum", new JSONArray().put("coin").put("dice").put("choose")))
            .put("choices", property("array", "抽签时逐项填写用户明确给出的 2 至 12 个选项。")
                .put("items", new JSONObject().put("type", "string")));
        JSONObject localWeather = new JSONObject()
            .put("period", property("string", "用户要查询的时间，未说明时用今天。")
                .put("enum", new JSONArray().put("现在").put("昨天").put("今天").put("明天").put("后天").put("未来一周")))
            .put("compare_with", property("string", "明确要求比较两个日期时，在同一次调用里填写另一个日期。其他情况下省略。")
                .put("enum", new JSONArray().put("昨天").put("今天").put("明天").put("后天")))
            .put("detail", property("string", "用户关心的天气项目。需要带伞时用降雨，普通天气问询用概况。")
                .put("enum", new JSONArray().put("概况").put("降雨").put("气温").put("最高气温")
                    .put("最低气温").put("空气质量").put("风力")));
        JSONObject nativeRequest = new JSONObject()
            .put("category", property("string", "home 为已绑定家电，timer 为倒计时，alarm 为闹钟。")
                .put("enum", new JSONArray().put("home").put("timer").put("alarm")))
            .put("operation", property("string", "query 查询，create 新建普通倒计时或闹钟，cancel 取消，control 控制家电。仅在用户希望倒数时出声报数或明确指定原生倒计时时，对 timer 使用 count_aloud。")
                .put("enum", new JSONArray().put("query").put("create").put("cancel").put("control").put("count_aloud")))
            .put("seconds", property("integer", "新建倒计时或原生倒数报数必须填写总秒数。查询或取消时，仅在用户指定原始时长时填写。"))
            .put("label", property("string", "新建、查询、取消倒计时时填用户明确说的名称，例如煮面、烧水，只填名称。没有名称时省略。"))
            .put("all", property("boolean", "只有用户明确说取消所有倒计时时填 true。"))
            .put("target_quote", property("string", "家电操作逐字填写用户本轮说出的设备或场景名称，例如灯。倒计时、闹钟填空字符串。"))
            .put("request", property("string", "一句可直接执行的中文指令。保留用户说的房间、设备、时间、动作或查询。没说房间就直接保留原话，比如‘开灯’。"));
        return new JSONArray()
            .put(function(PLAY_MUSIC, "在 QQ 音乐 HD 播放一首明确指定的歌曲。", music, new JSONArray()))
            .put(function(PLAY_MUSIC_SELECTION, "从符合用户全部条件的候选中筛选并在 QQ 音乐 HD 连续播放。",
                selection, new JSONArray().put("title").put("tracks")))
            .put(function(PLAY_MUSIC_FAVORITES, "播放当前 QQ 音乐 HD 账号在「我的收藏 → 歌曲」中收藏的歌曲。适用「播放我收藏的歌」「播放我喜欢的音乐」。",
                new JSONObject(), new JSONArray()))
            .put(function(CONTROL_MUSIC, "对 QQ 音乐 HD 当前队列执行播放、继续、暂停、停止或切歌。未指定歌曲、选歌条件或收藏的普通放音乐使用 resume。", transport, new JSONArray().put("action")))
            .put(function(MUSIC_SLEEP_TIMER, "像‘二十分钟后停歌’这样设置 QQ 音乐的睡眠定时，也可查询或取消。", sleepTimer, new JSONArray().put("action")))
            .put(function(POMODORO_TIMER, "开始、查询或取消番茄钟，支持专注和休息。", pomodoro, new JSONArray().put("action")))
            .put(function(RANDOM_DRAW, "真实随机抛硬币、掷骰子或从用户给出的选项中抽签。", draw, new JSONArray().put("action")))
            .put(function(SET_VOLUME, "改变音箱媒体音量。只填 percent 或 adjust_by 其中一个。", volume, new JSONArray()))
            .put(function(NativeGenie.LOCAL_WEATHER, "一次查音箱所在地的天气，支持两个日期的温差和穿衣建议。指定其他城市时使用联网查询。",
                localWeather, new JSONArray().put("period").put("detail")))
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

    static boolean isMusicTool(String name) {
        return PLAY_MUSIC.equals(name) || PLAY_MUSIC_SELECTION.equals(name)
            || PLAY_MUSIC_FAVORITES.equals(name) || CONTROL_MUSIC.equals(name);
    }

    static JSONObject execute(Context context, String name, String arguments) throws JSONException {
        JSONObject args;
        try {
            args = new JSONObject(arguments);
        } catch (JSONException invalid) {
            return result(false, "工具参数格式无效");
        }
        if (isMusicTool(name)) {
            QQPlaybackStart.cancel();
            QQTrackPicker.cancelSelection();
        }
        switch (name) {
            case PLAY_MUSIC: return playMusic(context, args);
            case PLAY_MUSIC_SELECTION: return playSelection(context, args);
            case PLAY_MUSIC_FAVORITES: return playFavorites(context);
            case CONTROL_MUSIC: return controlMusic(context, args.optString("action"));
            case MUSIC_SLEEP_TIMER: return CountdownReceiver.executePreset(context, args, true);
            case POMODORO_TIMER: return CountdownReceiver.executePreset(context, args, false);
            case RANDOM_DRAW: return randomDraw(args);
            case SET_VOLUME: return setVolume(context.getSystemService(AudioManager.class), args);
            default: return result(false, "此工具暂未接入音箱");
        }
    }

    private static JSONObject randomDraw(JSONObject args) throws JSONException {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        switch (args.optString("action")) {
            case "coin": return result(true, random.nextBoolean() ? "抛到了正面。" : "抛到了反面。");
            case "dice": return result(true, "掷出了" + random.nextInt(1, 7) + "点。");
            case "choose":
                JSONArray choices = args.optJSONArray("choices");
                if (choices == null || choices.length() < 2 || choices.length() > 12) {
                    return result(false, "请给我 2 到 12 个选项。");
                }
                List<String> unique = new ArrayList<>();
                for (int i = 0; i < choices.length(); i++) {
                    if (!(choices.get(i) instanceof String)) return result(false, "选项需要是文字。");
                    String item = choices.getString(i).trim();
                    if (item.isEmpty() || item.length() > 60 || item.contains("\n")) return result(false, "请给我简短的选项。");
                    if (!unique.contains(item)) unique.add(item);
                }
                if (unique.size() < 2) return result(false, "请给我至少两个不同的选项。");
                return result(true, "抽到的是" + unique.get(random.nextInt(unique.size())) + "。");
            default: return result(false, "可以抛硬币、掷骰子，或从给出的选项中抽一个。");
        }
    }

    private static JSONObject controlMusic(Context context, String action) throws JSONException {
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

    private static JSONObject playFavorites(Context context) throws JSONException {
        try {
            return QQTrackPicker.requestFavorites() ? result(true, "正在打开 QQ 音乐的收藏歌曲")
                : result(false, QQTrackPicker.unavailableMessage(context));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return result(false, "无法打开 QQ 音乐 HD 的收藏歌曲");
        }
    }

    private static JSONObject playMusic(Context context, JSONObject args) throws JSONException {
        String song = args.optString("song", "").trim();
        String artist = args.optString("artist", "").trim();
        if ((song.isEmpty() && artist.isEmpty()) || song.length() + artist.length() > 140)
            return result(false, "请提供有效歌名或歌手");
        return QQTrackPicker.request(song, artist) ? result(true, "正在 QQ 音乐中点歌")
            : result(false, QQTrackPicker.unavailableMessage(context));
    }

    private static JSONObject playSelection(Context context, JSONObject args) throws JSONException {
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
        return QQTrackPicker.request(candidates, count, title) ? result(true, "正在 QQ 音乐中匹配并播放选曲")
            : result(false, QQTrackPicker.unavailableMessage(context));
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
