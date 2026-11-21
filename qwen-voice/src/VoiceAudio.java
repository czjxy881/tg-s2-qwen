package local.tgs2.qwenvoice;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.IntConsumer;

final class VoiceAudio {
    static final int NO_INPUT_DB = -90;
    static final int INPUT_CHANNELS = 4;
    private static final int LEVEL_INTERVAL_MS = 150;
    private static final int RESIDUAL_ECHO_DB = -46;
    private static final int WARMUP_ECHO_GATE_DB = -32;
    private static final int STEADY_ECHO_GATE_DB = -41;
    private static final int ACTIVE_REFERENCE_DB = -43;
    private static final int ECHO_WARMUP_FRAMES = 38;
    private static final int ECHO_REFERENCE_MARGIN_DB = 8;
    private static final int ECHO_REFERENCE_DECAY_DB = 3;
    private static final int PLAYBACK_TAIL_MS = 260;
    private static final byte[] TURN_END = new byte[0];
    private static final byte[] INTERRUPT = new byte[0];

    private static final class PlaybackFrame {
        final byte[] pcm;
        final int generation;

        PlaybackFrame(byte[] pcm, int generation) {
            this.pcm = pcm;
            this.generation = generation;
        }
    }

    private final LinkedBlockingQueue<PlaybackFrame> queue = new LinkedBlockingQueue<>(128);
    private final QwenRealtime connection;
    private final WakeMicrophone.Reader wakeInput;
    private final IntConsumer onInputLevel;
    private final IntConsumer onPlaybackPosition;
    private final Runnable onPlaybackEnd;
    private final Runnable onFailure;
    private final Thread playback;
    private volatile boolean running = true;
    private volatile int generation;
    private volatile long speakerUntil;

    VoiceAudio(QwenRealtime connection, WakeMicrophone.Reader wakeInput, IntConsumer onInputLevel,
               IntConsumer onPlaybackPosition, Runnable onPlaybackEnd, Runnable onFailure) {
        this.connection = connection;
        this.wakeInput = wakeInput;
        this.onInputLevel = onInputLevel;
        this.onPlaybackPosition = onPlaybackPosition;
        this.onPlaybackEnd = onPlaybackEnd;
        this.onFailure = onFailure;
        playback = new Thread(this::play, "qwen-playback");
    }

    void start() {
        playback.start();
        new Thread(this::capture, "qwen-capture").start();
    }

    boolean isListening() { return running; }

    synchronized void offer(byte[] pcm) {
        if (running && !queue.offer(new PlaybackFrame(pcm, generation))) {
            onFailure.run();
        }
    }

    void finishTurn() { offer(TURN_END); }

    synchronized void interruptPlayback() {
        generation++;
        queue.clear();
        if (running) {
            queue.offer(new PlaybackFrame(INTERRUPT, generation));
        }
    }

    void close() {
        running = false;
        queue.clear();
        playback.interrupt();
    }

    private void capture() {
        AudioRecord input = null;
        try (VoiceEcho echo = new VoiceEcho()) {
            if (!running) {
                return;
            }
            if (wakeInput == null) {
                input = newInput();
                input.startRecording();
                if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("Microphone did not start");
                }
            }
            short[] microphone = new short[VoiceEcho.FRAME_SAMPLES];
            short[] array = new short[microphone.length * INPUT_CHANNELS];
            short[] speaker = new short[microphone.length];
            short[] filtered = new short[microphone.length];
            byte[] pcm = new byte[microphone.length * 2];
            InterruptionGate gate = new InterruptionGate(pcm.length, frame -> connection.append(frame, frame.length));
            int windowLevel = NO_INPUT_DB;
            int speakerLevel = NO_INPUT_DB;
            int referenceFrames = 0;
            long nextLevel = 0;
            while (running) {
                if (wakeInput != null) {
                    if (!wakeInput.read(array)) throw new IllegalStateException("Wake audio no longer available");
                } else {
                    int count = 0;
                    while (running && count < array.length) {
                        int read = input.read(array, count, array.length - count, AudioRecord.READ_BLOCKING);
                        if (read <= 0) throw new IllegalStateException("Microphone read failed");
                        count += read;
                    }
                }
                if (!running) {
                    break;
                }
                splitInput(array, microphone, speaker);
                long now = SystemClock.elapsedRealtime();
                boolean playbackNearby = now < speakerUntil;
                int referenceDb = inputLevel(speaker);
                short[] accepted = echo.cleanInput(microphone, speaker, filtered, referenceDb, playbackNearby);
                if (playbackNearby) {
                    speakerLevel = Math.max(referenceDb, speakerLevel - ECHO_REFERENCE_DECAY_DB);
                    if (speakerLevel > ACTIVE_REFERENCE_DB && referenceFrames < ECHO_WARMUP_FRAMES) {
                        referenceFrames++;
                    }
                } else {
                    speakerLevel = NO_INPUT_DB;
                    referenceFrames = 0;
                }
                int level = inputLevel(accepted);
                encode(accepted, pcm);
                if (playbackNearby) {
                    // The adaptive filter needs a run of actual speaker signal to settle.
                    int cap = referenceFrames < ECHO_WARMUP_FRAMES ? WARMUP_ECHO_GATE_DB : STEADY_ECHO_GATE_DB;
                    int echoGate = Math.max(RESIDUAL_ECHO_DB,
                        Math.min(cap, speakerLevel - ECHO_REFERENCE_MARGIN_DB));
                    gate.append(pcm, level > echoGate);
                } else {
                    gate.reset();
                    connection.append(pcm, pcm.length);
                }
                windowLevel = Math.max(windowLevel, level);
                if (now >= nextLevel) {
                    onInputLevel.accept(windowLevel);
                    windowLevel = NO_INPUT_DB;
                    nextLevel = now + LEVEL_INTERVAL_MS;
                }
            }
        } catch (RuntimeException | UnsatisfiedLinkError failure) {
            if (running) {
                onFailure.run();
            }
        } finally {
            if (input != null) {
                input.release();
            }
        }
    }

    static AudioRecord newInput() {
        // TG_S2's four-channel route includes two microphones and a copy of the speaker signal.
        AudioFormat format = new AudioFormat.Builder().setSampleRate(QwenRealtime.INPUT_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelIndexMask(0x0f).build();
        return new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format).setBufferSizeInBytes(32768).build();
    }

    static void splitInput(short[] array, short[] microphone, short[] speaker) {
        for (int i = 0; i < microphone.length; i++) {
            microphone[i] = array[INPUT_CHANNELS * i];
            // The HAL provides a low-level, time-aligned copy of the far-end audio.
            int reference = (array[INPUT_CHANNELS * i + 2] - 1) * 16;
            speaker[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, reference));
        }
    }

    static int inputLevel(short[] pcm) {
        long sum = 0;
        long squares = 0;
        for (int sample : pcm) {
            sum += sample;
            squares += (long) sample * sample;
        }
        double average = sum / (double) pcm.length;
        double energy = squares / (double) pcm.length - average * average;
        if (energy <= 0) {
            return NO_INPUT_DB;
        }
        int decibels = (int) Math.round(10 * Math.log10(energy / (32768.0 * 32768.0)));
        return Math.max(NO_INPUT_DB, decibels);
    }

    private static void encode(short[] samples, byte[] pcm) {
        for (int i = 0; i < samples.length; i++) {
            pcm[2 * i] = (byte) samples[i];
            pcm[2 * i + 1] = (byte) (samples[i] >> 8);
        }
    }

    private void play() {
        AudioTrack output = null;
        int written = 0;
        int activeGeneration = -1;
        try {
            while (running) {
                PlaybackFrame frame = queue.take();
                if (output != null && activeGeneration != generation) {
                    AudioTrack stale = output;
                    output = null;
                    stopOutput(stale);
                    written = 0;
                }
                if (frame.generation != generation || frame.pcm == INTERRUPT) {
                    continue;
                }
                if (frame.pcm == TURN_END) {
                    if (output != null) {
                        write(output, tailPadding(output, written), activeGeneration);
                        waitUntilPlayed(output, written, activeGeneration);
                        AudioTrack finished = output;
                        output = null;
                        stopOutput(finished);
                        written = 0;
                    }
                    if (running && frame.generation == generation) {
                        onPlaybackEnd.run();
                    }
                    continue;
                }
                if (output == null) {
                    output = newOutput();
                    activeGeneration = frame.generation;
                    watchPosition(output, activeGeneration);
                    speakerUntil = Long.MAX_VALUE;
                    output.play();
                }
                written += write(output, frame.pcm, activeGeneration);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            if (running) {
                onFailure.run();
            }
        } finally {
            if (output != null) {
                stopOutput(output);
            }
        }
    }

    private void stopOutput(AudioTrack output) {
        speakerUntil = SystemClock.elapsedRealtime() + PLAYBACK_TAIL_MS;
        try {
            output.pause();
            output.flush();
        } finally {
            output.release();
        }
    }

    private void watchPosition(AudioTrack output, int activeGeneration) {
        if (onPlaybackPosition == null) return;
        output.setPlaybackPositionUpdateListener(new AudioTrack.OnPlaybackPositionUpdateListener() {
            @Override public void onMarkerReached(AudioTrack track) { }

            @Override public void onPeriodicNotification(AudioTrack track) {
                if (running && generation == activeGeneration && track.getState() == AudioTrack.STATE_INITIALIZED) {
                    onPlaybackPosition.accept(track.getPlaybackHeadPosition());
                }
            }
        }, new Handler(Looper.getMainLooper()));
        output.setPositionNotificationPeriod(QwenRealtime.OUTPUT_RATE / 5);
    }

    private int write(AudioTrack output, byte[] data, int activeGeneration) throws InterruptedException {
        int offset = 0;
        long deadline = SystemClock.elapsedRealtime() + 2500;
        while (offset < data.length && running && generation == activeGeneration) {
            int count = output.write(data, offset, data.length - offset, AudioTrack.WRITE_NON_BLOCKING);
            if (count < 0) {
                throw new IllegalStateException("Speaker write failed");
            }
            if (count == 0) {
                if (SystemClock.elapsedRealtime() >= deadline) {
                    throw new IllegalStateException("Speaker write timed out");
                }
                Thread.sleep(8);
                continue;
            }
            offset += count;
            deadline = SystemClock.elapsedRealtime() + 2500;
        }
        return offset;
    }

    static byte[] tailPadding(AudioTrack output, int spokenBytes) {
        // Older mixers may wait for a full initial buffer and retire their final frames in blocks.
        int minimum = output.getBufferSizeInFrames() * 2;
        return new byte[Math.max(QwenRealtime.OUTPUT_RATE * 2 / 50, minimum - spokenBytes)];
    }

    private void waitUntilPlayed(AudioTrack output, int bytes, int activeGeneration) throws InterruptedException {
        int target = bytes / 2;
        long deadline = SystemClock.elapsedRealtime()
            + Math.max(0, target - output.getPlaybackHeadPosition()) * 1000L / QwenRealtime.OUTPUT_RATE + 2000;
        while (running && generation == activeGeneration && output.getPlaybackHeadPosition() < target) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw new IllegalStateException("Speaker delivery timed out");
            }
            Thread.sleep(30);
        }
    }

    static AudioAttributes playbackAttributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    static AudioTrack newOutput() {
        int minimum = AudioTrack.getMinBufferSize(QwenRealtime.OUTPUT_RATE,
            AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) {
            throw new IllegalStateException("Unsupported playback format");
        }
        return new AudioTrack.Builder()
            .setAudioAttributes(playbackAttributes())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(QwenRealtime.OUTPUT_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(Math.max(4096, minimum))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build();
    }
}
