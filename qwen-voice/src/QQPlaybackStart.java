package local.tgs2.qwenvoice;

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

/** Keeps a cold QQ player alive in the foreground until its playback service accepts play. */
final class QQPlaybackStart extends AudioManager.AudioPlaybackCallback implements Runnable {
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
        start.audio.registerAudioPlaybackCallback(start, start.main);
        try {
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
        if (pending == this && musicPlaying(players)) cancel();
    }

    @Override public void run() {
        if (pending != this) return;
        if (musicPlaying(audio.getActivePlaybackConfigurations())) { cancel(); return; }
        try {
            if (attempts == 0) {
                Intent launch = app.getPackageManager().getLaunchIntentForPackage(QQTrackPicker.QQ);
                if (launch == null) throw new IllegalStateException("QQ HD launcher unavailable");
                app.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
