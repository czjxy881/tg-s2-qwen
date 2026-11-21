package local.tgs2.qwenvoice;

import java.util.Arrays;
import java.util.function.Consumer;

final class InterruptionGate {
    // Microphone frames are 20 ms. Keep the start of speech while waiting for sustained evidence.
    private static final int PRE_ROLL_FRAMES = 14;
    private static final int MIN_VOICED_FRAMES = 8;
    private static final int SPEECH_HOLD_FRAMES = 18;

    private final byte[][] history;
    private final byte[] silence;
    private final boolean[] voiced = new boolean[PRE_ROLL_FRAMES];
    private final Consumer<byte[]> send;
    private int cursor;
    private int buffered;
    private int votes;
    private int hold;

    InterruptionGate(int frameBytes, Consumer<byte[]> send) {
        history = new byte[PRE_ROLL_FRAMES][frameBytes];
        silence = new byte[frameBytes];
        this.send = send;
    }

    void append(byte[] pcm, boolean isVoiced) {
        if (hold > 0) {
            hold = isVoiced ? SPEECH_HOLD_FRAMES : hold - 1;
            send.accept(pcm);
            return;
        }

        votes += (isVoiced ? 1 : 0) - (voiced[cursor] ? 1 : 0);
        voiced[cursor] = isVoiced;
        System.arraycopy(pcm, 0, history[cursor], 0, pcm.length);
        cursor = (cursor + 1) % PRE_ROLL_FRAMES;
        buffered = Math.min(buffered + 1, PRE_ROLL_FRAMES);

        if (votes < MIN_VOICED_FRAMES) {
            send.accept(silence);
            return;
        }
        int first = (cursor + PRE_ROLL_FRAMES - buffered) % PRE_ROLL_FRAMES;
        for (int i = 0; i < buffered; i++) {
            send.accept(history[(first + i) % PRE_ROLL_FRAMES]);
        }
        clearHistory();
        hold = SPEECH_HOLD_FRAMES;
    }

    void reset() {
        if (buffered != 0) {
            clearHistory();
        }
        hold = 0;
    }

    private void clearHistory() {
        Arrays.fill(voiced, false);
        cursor = 0;
        buffered = 0;
        votes = 0;
    }
}
