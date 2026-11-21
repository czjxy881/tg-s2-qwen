package local.tgs2.qwenvoice;

import android.media.AudioRecord;
import android.os.Process;
import android.os.SystemClock;

import java.util.Arrays;

/** Short, in-memory audio history for the speaker's hardware wake notification latency. */
final class WakeMicrophone implements AutoCloseable {
    private static final int FRAME_MS = 20;
    private static final int CAPACITY = 230;
    private final short[][] frames = new short[CAPACITY][VoiceEcho.FRAME_SAMPLES * VoiceAudio.INPUT_CHANNELS];
    private final long[] times = new long[CAPACITY];
    private long written;
    private long validFrom;
    private boolean recording;
    private volatile boolean running = true;
    private final Thread worker = new Thread(this::capture, "genie-wake-audio");

    WakeMicrophone() { worker.start(); }

    final class Reader {
        private long next;
        private Reader(long next) { this.next = next; }

        boolean read(short[] target) {
            synchronized (WakeMicrophone.this) {
                while (running && recording && next == written) {
                    try { WakeMicrophone.this.wait(FRAME_MS * 4L); }
                    catch (InterruptedException ended) { Thread.currentThread().interrupt(); return false; }
                }
                // Losing the first word can reverse the meaning of an appliance request.
                if (!running || !recording || next < validFrom || next < written - CAPACITY) return false;
                int slot = (int) (next++ % CAPACITY);
                System.arraycopy(frames[slot], 0, target, 0, target.length);
                return true;
            }
        }
    }

    synchronized Reader since(long earliestElapsed) {
        if (!recording || !running) return null;
        long cursor = Math.max(validFrom, written - CAPACITY);
        while (cursor < written && times[(int) (cursor % CAPACITY)] < earliestElapsed) cursor++;
        return new Reader(cursor);
    }

    private void capture() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        short[] block = new short[frames[0].length];
        while (running) {
            AudioRecord input = null;
            try {
                input = VoiceAudio.newInput();
                input.startRecording();
                if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("Microphone unavailable");
                }
                synchronized (this) { recording = true; }
                android.util.Log.i(WakeService.TAG, "wake audio buffer ready");
                while (running) {
                    int offset = 0;
                    while (running && offset < block.length) {
                        int n = input.read(block, offset, block.length - offset, AudioRecord.READ_BLOCKING);
                        if (n <= 0) throw new IllegalStateException("Microphone disconnected");
                        offset += n;
                    }
                    if (!running) break;
                    synchronized (this) {
                        int slot = (int) (written % CAPACITY);
                        System.arraycopy(block, 0, frames[slot], 0, block.length);
                        times[slot] = SystemClock.elapsedRealtime();
                        written++;
                        notifyAll();
                    }
                }
            } catch (RuntimeException unavailable) {
                // A call or another recorder may own the array temporarily.
            } finally {
                synchronized (this) {
                    recording = false;
                    validFrom = written;
                    for (short[] frame : frames) Arrays.fill(frame, (short) 0);
                    notifyAll();
                }
                if (input != null) input.release();
            }
            if (running) SystemClock.sleep(900);
        }
        Arrays.fill(block, (short) 0);
    }

    @Override public synchronized void close() {
        running = false;
        notifyAll();
    }
}
