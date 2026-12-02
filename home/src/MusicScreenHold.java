package local.tgs2.home;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.util.List;

final class MusicScreenHold extends AudioManager.AudioPlaybackCallback {
    private final AudioManager audio;
    private final PowerManager.WakeLock screen;
    private boolean running;

    MusicScreenHold(Context context) {
        audio = context.getSystemService(AudioManager.class);
        PowerManager power = context.getSystemService(PowerManager.class);
        screen = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "local.tgs2.home:music-screen");
        screen.setReferenceCounted(false);
    }

    void start() {
        running = true;
        audio.registerAudioPlaybackCallback(this, new Handler(Looper.getMainLooper()));
        onPlaybackConfigChanged(audio.getActivePlaybackConfigurations());
    }

    void stop() {
        running = false;
        audio.unregisterAudioPlaybackCallback(this);
        if (screen.isHeld()) screen.release();
    }

    @Override
    public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> activePlayback) {
        if (!running) return;

        // Android exposes only active players to apps using the public playback callback.
        boolean musicPlaying = activePlayback.stream().anyMatch(player -> {
            AudioAttributes attributes = player.getAudioAttributes();
            return attributes.getUsage() == AudioAttributes.USAGE_MEDIA
                && attributes.getContentType() == AudioAttributes.CONTENT_TYPE_MUSIC;
        });
        if (musicPlaying == screen.isHeld()) return;
        if (musicPlaying) screen.acquire();
        else screen.release();
    }
}
