package local.tgs2.qwenvoice;

final class VoiceEcho implements AutoCloseable {
    static final int FRAME_SAMPLES = QwenRealtime.INPUT_RATE / 50;

    static {
        System.loadLibrary("qwen_echo");
    }

    private final long state;
    private int referenceTail;

    VoiceEcho() {
        state = create();
        if (state == 0) {
            throw new IllegalStateException("Could not create echo filter");
        }
    }

    void process(short[] microphone, short[] speaker, short[] filtered) {
        filter(state, microphone, speaker, filtered);
    }

    short[] cleanInput(short[] microphone, short[] speaker, short[] filtered, int referenceDb, boolean replying) {
        // This return channel also carries QQ Music and the native assistant, even outside our own turn.
        if (referenceDb > -54) referenceTail = 12;
        else if (referenceTail > 0) referenceTail--;
        if (!replying && referenceTail == 0) return microphone;
        process(microphone, speaker, filtered);
        return filtered;
    }

    @Override public void close() {
        release(state);
    }

    private static native long create();
    private static native void filter(long state, short[] microphone, short[] speaker, short[] filtered);
    private static native void release(long state);
}
