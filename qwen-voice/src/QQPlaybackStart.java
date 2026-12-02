package local.tgs2.qwenvoice;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.util.List;

/** Starts QQ HD's current queue and brings its full player forward. */
final class QQPlaybackStart extends AudioManager.AudioPlaybackCallback implements Runnable {
    private static final String PAGE = "open_the_first_page";
    private static final int FAVORITES_PAGE = 4;
    private static final int PLAYER_PAGE = 102;
    private static QQPlaybackStart pending;
    private final Context app;
    private final Intent play;
    private final AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int attempts;

    private QQPlaybackStart(Context context, Intent play) {
        app = context.getApplicationContext();
        this.play = play;
        audio = app.getSystemService(AudioManager.class);
    }

    static void resume(Context context, Intent play) {
        cancel();
        QQPlaybackStart start = new QQPlaybackStart(context, play);
        pending = start;
        try {
            start.audio.registerAudioPlaybackCallback(start, start.main);
            start.app.sendBroadcast(play);
            start.main.postDelayed(start, 1400);
        } catch (RuntimeException failure) {
            cancel();
            throw failure;
        }
    }

    private static boolean musicPlaying(List<AudioPlaybackConfiguration> players) {
        for (AudioPlaybackConfiguration player : players) {
            AudioAttributes a = player.getAudioAttributes();
            if (a.getUsage() == AudioAttributes.USAGE_MEDIA && a.getContentType() == AudioAttributes.CONTENT_TYPE_MUSIC)
                return true;
        }
        return false;
    }

    @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> players) {
        if (pending == this && musicPlaying(players)) showPlayingScreen();
    }

    @Override public void run() {
        if (pending != this) return;
        if (musicPlaying(audio.getActivePlaybackConfigurations())) {
            showPlayingScreen();
            return;
        }
        try {
            if (attempts == 0) {
                app.startActivity(launchIntent(app));
                Log.i(WakeService.TAG, "opening cold QQ player");
            } else if (attempts <= 8) {
                app.sendBroadcast(play);
            } else {
                showFailure();
                return;
            }
            attempts++;
            main.postDelayed(this, 2200);
        } catch (RuntimeException failure) { showFailure(); }
    }

    private void showPlayingScreen() {
        cancel();
        openPlayer(app);
    }

    private static Intent launchIntent(Context context) {
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(QQTrackPicker.QQ);
        if (launch == null) throw new ActivityNotFoundException("QQ Music HD");
        return launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static void openFavorites(Context context) {
        context.startActivity(launchIntent(context).putExtra(PAGE, FAVORITES_PAGE));
    }

    static void openPlayer(Context context) {
        try {
            context.startActivity(launchIntent(context).putExtra(PAGE, PLAYER_PAGE));
            Log.i(WakeService.TAG, "opening QQ full player");
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(context, "暂时无法打开 QQ 音乐 HD 的全屏播放器", Toast.LENGTH_LONG).show();
        }
    }

    private void showFailure() {
        cancel();
        Toast.makeText(app, "QQ 音乐的队列暂未开始播放，可以直接点一首歌", Toast.LENGTH_LONG).show();
        Log.i(WakeService.TAG, "QQ queue did not start");
    }

    static void cancel() {
        QQPlaybackStart start = pending;
        if (start == null) return;
        pending = null;
        start.main.removeCallbacks(start);
        start.audio.unregisterAudioPlaybackCallback(start);
    }
}
