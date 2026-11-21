package local.tgs2.qwenvoice;

import android.os.SystemClock;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Text from recent completed exchanges in this process, shared across connections. */
final class RecentConversation {
    private static final int MAX_EXCHANGES = 6;
    private static final int MAX_MESSAGE_CHARACTERS = 800;
    private static final long MAX_AGE_MS = TimeUnit.MINUTES.toMillis(10);
    private static final ArrayDeque<Exchange> exchanges = new ArrayDeque<>();

    static final class Exchange {
        final long time;
        final String user;
        final String assistant;

        Exchange(long time, String user, String assistant) {
            this.time = time;
            this.user = user;
            this.assistant = assistant;
        }
    }

    static synchronized void remember(String user, String assistant) {
        String question = limit(user.trim());
        String answer = limit(assistant.trim());
        if (question.isEmpty() || answer.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        discardExpired(now);
        if (exchanges.size() == MAX_EXCHANGES) exchanges.removeFirst();
        exchanges.addLast(new Exchange(now, question, answer));
    }

    static synchronized List<Exchange> snapshot() {
        discardExpired(SystemClock.elapsedRealtime());
        return new ArrayList<>(exchanges);
    }

    private static void discardExpired(long now) {
        while (!exchanges.isEmpty() && now - exchanges.getFirst().time >= MAX_AGE_MS) {
            exchanges.removeFirst();
        }
    }

    private static String limit(String text) {
        if (text.codePointCount(0, text.length()) <= MAX_MESSAGE_CHARACTERS) return text;
        return text.substring(0, text.offsetByCodePoints(0, MAX_MESSAGE_CHARACTERS)) + "…";
    }
}
