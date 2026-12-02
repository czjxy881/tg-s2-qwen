package local.tgs2.qwenvoice;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

/** Starts a verified song feed or the signed-in account's favorites in QQ Music HD. */
public final class QQTrackPicker extends AccessibilityService {
    static final String QQ = "com.tencent.qqmusicpad";
    private static final String VIEW = "com.tencent.qqmusiccar.app.activity.DispacherActivityForThird";
    private static final String PAGE_TITLE = "common_secondary_page_title";
    private static final long SELECTION_TIMEOUT_MS = 22000;
    // QQ HD throttles consecutive page transitions for 450 ms.
    private static final long PLAYER_NAVIGATION_DELAY_MS = 600;
    private static volatile QQTrackPicker connected;

    private enum Selection { TRACKS, WAIT_FOR_TRACKS, FAVORITES, WAIT_FOR_FAVORITES }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable select = this::selectTrack;
    private Lookup lookup;
    private Selection selection;
    private List<QQCatalog.Track> waiting = Collections.emptyList();
    private String waitingTitle;
    private long deadline;
    private long openPlayerAfter;

    @Override protected void onServiceConnected() { connected = this; }

    static boolean isConnected() { return connected != null; }

    static String unavailableMessage(Context context) {
        String services = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (services != null && Settings.Secure.getInt(context.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1) {
            ComponentName picker = new ComponentName(context, QQTrackPicker.class);
            for (String service : services.split(":")) {
                if (picker.equals(ComponentName.unflattenFromString(service))) return "QQ 音乐点歌服务暂未连接";
            }
        }
        return "请在辅助功能中开启 QQ 音乐 HD 点歌";
    }

    static boolean request(String song, String artist) {
        return request(Collections.singletonList(new QQCatalog.Query(song, artist)), 1, "");
    }

    static boolean request(List<QQCatalog.Query> candidates, int limit, String title) {
        QQTrackPicker picker = connected;
        if (picker == null) return false;
        picker.clear();
        picker.lookup = picker.new Lookup(candidates.size(), limit, title);
        picker.lookup.start(candidates);
        return true;
    }

    static boolean requestFavorites() {
        QQTrackPicker picker = connected;
        if (picker == null) return false;
        picker.clear();
        QQPlaybackStart.openFavorites(picker);
        picker.waitFor(Selection.FAVORITES);
        picker.main.postDelayed(picker.select, 300);
        return true;
    }

    private final class Lookup {
        private final List<Call> calls = new ArrayList<>();
        private final QQCatalog.Track[] matches;
        private final int limit;
        private final String title;
        private int remaining;
        private boolean failed;

        Lookup(int size, int limit, String title) {
            this.matches = new QQCatalog.Track[size];
            this.remaining = size;
            this.limit = limit;
            this.title = title;
        }

        void start(List<QQCatalog.Query> candidates) {
            for (int i = 0; i < candidates.size(); i++) {
                int slot = i;
                QQCatalog.Query query = candidates.get(i);
                Call call = QQCatalog.search(query);
                calls.add(call);
                call.enqueue(new Callback() {
                    @Override public void onFailure(Call unused, IOException failure) {
                        main.post(() -> complete(slot, null, true));
                    }

                    @Override public void onResponse(Call unused, Response response) {
                        try (Response result = response) {
                            if (!result.isSuccessful() || result.body() == null) throw new IOException("Catalog unavailable");
                            QQCatalog.Track track = QQCatalog.match(result.body().string(), query);
                            main.post(() -> complete(slot, track, false));
                        } catch (IOException | JSONException problem) {
                            main.post(() -> complete(slot, null, true));
                        }
                    }
                });
            }
        }

        private void complete(int slot, QQCatalog.Track track, boolean error) {
            if (lookup != this) return;
            failed |= error;
            matches[slot] = track;
            if (--remaining != 0) return;
            lookup = null;
            List<QQCatalog.Track> queue = new ArrayList<>();
            Set<Long> ids = new HashSet<>();
            for (QQCatalog.Track match : matches) {
                if (match != null && ids.add(match.id)) queue.add(match);
                if (queue.size() == limit) break;
            }
            if (queue.isEmpty()) {
                report(failed ? "暂时无法读取 QQ 音乐曲库" : "QQ 音乐没有找到匹配的歌曲或歌手");
            } else {
                open(queue, title.isEmpty() ? queue.get(0).title : title);
            }
        }

        void cancel() { for (Call call : calls) call.cancel(); }
    }

    private void open(List<QQCatalog.Track> tracks, String title) {
        List<Long> ids = new ArrayList<>();
        for (QQCatalog.Track track : tracks) ids.add(track.id);
        Uri link = new Uri.Builder().scheme("qqmusiccar").authority("qqmusic.com").appendPath("FeedSongFragment")
            .appendQueryParameter("songs", TextUtils.join(",", ids)).appendQueryParameter("title", title).build();
        try {
            waiting = tracks;
            waitingTitle = QQCatalog.normalized(title);
            startActivity(new Intent(Intent.ACTION_VIEW, link).setClassName(QQ, VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor(Selection.TRACKS);
            main.postDelayed(select, 300);
        } catch (RuntimeException unavailable) {
            report("无法打开 QQ 音乐 HD 的选曲页面");
        }
    }

    private void waitFor(Selection next) {
        selection = next;
        long now = SystemClock.uptimeMillis();
        deadline = now + SELECTION_TIMEOUT_MS;
        openPlayerAfter = now + PLAYER_NAVIGATION_DELAY_MS;
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (selection == null || !QQ.equals(String.valueOf(event.getPackageName()))) return;
        main.removeCallbacks(select);
        main.post(select);
    }

    private static String textById(AccessibilityNodeInfo row, String id) {
        List<AccessibilityNodeInfo> nodes = row.findAccessibilityNodeInfosByViewId(QQ + ":id/" + id);
        String text = nodes.size() == 1 && nodes.get(0).getText() != null ? nodes.get(0).getText().toString() : "";
        for (AccessibilityNodeInfo node : nodes) node.recycle();
        return QQCatalog.normalized(text);
    }

    private void selectTrack() {
        main.removeCallbacks(select);
        if (selection == null) return;
        boolean favorites = selection == Selection.FAVORITES || selection == Selection.WAIT_FOR_FAVORITES;
        if (SystemClock.uptimeMillis() >= deadline) {
            report(favorites ? "QQ 音乐未能播放收藏歌曲，请检查登录状态和收藏列表"
                : selection == Selection.TRACKS ? "QQ 音乐未显示可播放的选曲" : "QQ 音乐未开始播放所选歌曲");
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            try {
                if (QQ.equals(String.valueOf(root.getPackageName()))) {
                    if ((selection == Selection.WAIT_FOR_TRACKS || selection == Selection.WAIT_FOR_FAVORITES)
                            && playerIsVisible(root)) clear();
                    else if (favorites) selectFavorites(root);
                    else advanceSongSelection(root);
                }
            } finally { root.recycle(); }
        }
        if (selection != null) main.postDelayed(select, 350);
    }

    private static boolean playerIsVisible(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> containers = root.findAccessibilityNodeInfosByViewId(QQ + ":id/player_fragment_container");
        try {
            for (AccessibilityNodeInfo container : containers) {
                if (container.isVisibleToUser()) return true;
            }
            return false;
        } finally { for (AccessibilityNodeInfo container : containers) container.recycle(); }
    }

    private void selectFavorites(AccessibilityNodeInfo root) {
        if (!"我的收藏".equals(textById(root, PAGE_TITLE))) return;
        List<AccessibilityNodeInfo> buttons = root.findAccessibilityNodeInfosByViewId(QQ + ":id/tvPlayAll");
        try {
            if (buttons.size() != 1) return;
            AccessibilityNodeInfo button = buttons.get(0);
            if (!button.isVisibleToUser()) return;
            String label = String.valueOf(button.getText());
            // On this page the pause label confirms QQ is playing the favorites queue.
            if ("暂停播放".equals(label)) {
                showPlayer();
            } else if (selection == Selection.FAVORITES && ("播放全部".equals(label) || "继续播放".equals(label))
                    && !textById(root, "tvCount").isEmpty() && click(button)) {
                waitFor(Selection.WAIT_FOR_FAVORITES);
                Log.i(WakeService.TAG, "QQ favorites play requested");
            }
        } finally { for (AccessibilityNodeInfo button : buttons) button.recycle(); }
    }

    private void advanceSongSelection(AccessibilityNodeInfo root) {
        if (!waitingTitle.equals(textById(root, PAGE_TITLE))) return;
        if (selection == Selection.TRACKS) {
            if (clickMatchingQueue(root)) {
                waitFor(Selection.WAIT_FOR_TRACKS);
                int size = waiting.size();
                Log.i(WakeService.TAG, size == 1 ? "QQ track selected" : "QQ selected " + size + " tracks");
            }
            return;
        }
        String title = textById(root, "songName");
        String singer = textById(root, "singerName");
        for (QQCatalog.Track track : waiting) {
            if (title.equals(QQCatalog.normalized(track.title)) && singer.contains(QQCatalog.normalized(track.singer))
                    && getSystemService(AudioManager.class).isMusicActive()) {
                showPlayer();
                return;
            }
        }
    }

    private void showPlayer() {
        if (SystemClock.uptimeMillis() < openPlayerAfter) return;
        clear();
        QQPlaybackStart.openPlayer(this);
    }

    private static boolean click(AccessibilityNodeInfo node) {
        return node.isVisibleToUser() && node.isClickable() && node.isEnabled()
            && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private boolean clickMatchingQueue(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> lists = root.findAccessibilityNodeInfosByViewId(QQ + ":id/feed_song_list_rv");
        try {
            if (lists.size() != 1) return false;
            AccessibilityNodeInfo list = lists.get(0);
            int visible = list.getChildCount();
            if (visible < Math.min(2, waiting.size()) || visible > waiting.size()) return false;
            for (int i = 0; i < visible; i++) {
                AccessibilityNodeInfo row = list.getChild(i);
                if (row == null) return false;
                try {
                    QQCatalog.Track track = waiting.get(i);
                    if (!textById(row, "song_info_item_name").equals(QQCatalog.normalized(track.title))
                            || !textById(row, "song_info_item_singer").contains(QQCatalog.normalized(track.singer))) return false;
                } finally { row.recycle(); }
            }
            AccessibilityNodeInfo row = list.getChild(0);
            if (row == null) return false;
            try { return click(row); }
            finally { row.recycle(); }
        } finally { for (AccessibilityNodeInfo list : lists) list.recycle(); }
    }

    static void cancelSelection() { if (connected != null) connected.clear(); }

    private void clear() {
        selection = null;
        waiting = Collections.emptyList();
        waitingTitle = null;
        main.removeCallbacks(select);
        if (lookup != null) {
            Lookup active = lookup;
            lookup = null;
            active.cancel();
        }
    }

    private void report(String text) {
        clear();
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
        Log.i(WakeService.TAG, text);
    }

    @Override public void onInterrupt() { clear(); }
    @Override public void onDestroy() {
        clear();
        if (connected == this) connected = null;
        super.onDestroy();
    }
}
