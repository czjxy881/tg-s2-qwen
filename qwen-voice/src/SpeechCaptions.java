package local.tgs2.qwenvoice;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Readable pages for the original wake activity's longer spoken replies. */
final class SpeechCaptions {
    static final int COMPACT_LIMIT = 40;
    private static final int MIN_PAGE = 18;
    private static final int MAX_PAGE = 44;
    private static final int FRAMES_PER_TEXT_UNIT = 4200;
    private static final String SENTENCE_ENDS = "。！？!?；;.";
    private static final String CLAUSE_ENDS = "，、,:：…";
    private static final long FINAL_HOLD_MS = 6500;

    private final TextView strip;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::reset;
    private String source = "";
    private final ArrayList<Page> pages = new ArrayList<>();
    private int totalWeight;
    private int shown;

    SpeechCaptions(FrameLayout surface) {
        strip = new TextView(surface.getContext());
        strip.setTextColor(Color.rgb(247, 249, 253));
        strip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        strip.setGravity(Gravity.CENTER);
        strip.setLineSpacing(dp(4), 1f);
        strip.setMinLines(2);
        strip.setPadding(dp(26), dp(14), dp(26), dp(14));
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.rgb(24, 31, 40));
        background.setCornerRadius(dp(18));
        strip.setBackground(background);
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        layout.setMargins(dp(68), 0, dp(68), dp(30));
        surface.addView(strip, layout);
        strip.setVisibility(View.GONE);
    }

    private int dp(int amount) {
        return Math.round(amount * strip.getResources().getDisplayMetrics().density);
    }

    void follow(String text, int playedFrames, int receivedFrames, boolean allAudioReceived) {
        updatePages(text);
        if (pages.isEmpty()) return;
        // The audio transcript is delivered ahead of the PCM and has no word timings.
        // Estimate sentence positions until the exact output duration becomes available.
        long estimatedFrames = Math.max(receivedFrames, (long) totalWeight * FRAMES_PER_TEXT_UNIT);
        long duration = allAudioReceived && receivedFrames > 0 ? receivedFrames : estimatedFrames;
        long position = (playedFrames + QwenRealtime.OUTPUT_RATE / 5L) * totalWeight / duration;
        int index = Math.min(shown, pages.size() - 1);
        while (index + 1 < pages.size() && pages.get(index + 1).beginWeight <= position) index++;
        show(index);
    }

    void finish(String text) {
        updatePages(text);
        if (pages.isEmpty()) return;
        show(pages.size() - 1);
        main.removeCallbacks(hide);
        main.postDelayed(hide, FINAL_HOLD_MS);
    }

    void showReport(String text) {
        reset();
        strip.setText(text);
        strip.setVisibility(View.VISIBLE);
    }

    void reset() {
        main.removeCallbacks(hide);
        strip.setVisibility(View.GONE);
        strip.setText("");
        pages.clear();
        source = "";
        shown = 0;
        totalWeight = 0;
    }

    private void show(int index) {
        String text = pages.get(index).text;
        if (!text.contentEquals(strip.getText())) strip.setText(text);
        shown = index;
        strip.setVisibility(View.VISIBLE);
    }

    private void updatePages(String text) {
        if (source.equals(text)) return;
        source = text;
        buildPages(text.replaceAll("\\s+", " ").trim(), pages);
        totalWeight = pages.isEmpty() ? 0 : pages.get(pages.size() - 1).endWeight;
    }

    static final class Page {
        final String text;
        final int beginWeight;
        final int endWeight;

        Page(String text, int beginWeight, int endWeight) {
            this.text = text;
            this.beginWeight = beginWeight;
            this.endWeight = endWeight;
        }
    }

    static void buildPages(String text, List<Page> pages) {
        pages.clear();
        int weight = 0;
        for (int start = 0; start < text.length();) {
            int end = pageEnd(text, start);
            String part = text.substring(start, end).trim();
            if (!part.isEmpty()) {
                int nextWeight = weight;
                for (int i = 0; i < part.length();) {
                    int c = part.codePointAt(i);
                    if (SENTENCE_ENDS.indexOf(c) >= 0) nextWeight += 3;
                    else if (CLAUSE_ENDS.indexOf(c) >= 0) nextWeight += 2;
                    else if (!Character.isWhitespace(c)) nextWeight++;
                    i += Character.charCount(c);
                }
                pages.add(new Page(part, weight, nextWeight));
                weight = nextWeight;
            }
            start = end;
        }
    }

    private static int pageEnd(String text, int start) {
        int cursor = start;
        int sentence = -1;
        int clause = -1;
        int space = -1;
        for (int i = 1; i <= MAX_PAGE && cursor < text.length(); i++) {
            int c = text.codePointAt(cursor);
            cursor += Character.charCount(c);
            if (i < MIN_PAGE) continue;
            if (SENTENCE_ENDS.indexOf(c) >= 0) sentence = cursor;
            else if (CLAUSE_ENDS.indexOf(c) >= 0) clause = cursor;
            else if (Character.isWhitespace(c)) space = cursor;
        }
        if (cursor == text.length()) return cursor;
        if (sentence >= 0) return sentence;
        if (clause >= 0) return clause;
        return space >= 0 ? space : cursor;
    }
}
