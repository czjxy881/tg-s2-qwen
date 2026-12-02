package local.tgs2.qwenvoice;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ConversationLog {
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor();
    private static volatile String writeError;

    private final File file;
    private final String session = UUID.randomUUID().toString();
    private final StringBuilder replyDraft = new StringBuilder();
    private final Map<String, Integer> callTurns = new HashMap<>();
    private String userDraft = "";
    private String responseId = "";
    private boolean ended;
    private int turn;

    ConversationLog(Context context, String entry) {
        file = file(context);
        record("session_started", "entry", entry);
    }

    static File file(Context context) {
        return new File(context.getFilesDir(), "conversation.jsonl");
    }

    static String lastWriteError() {
        return writeError;
    }

    synchronized void userStarted(String inputId) {
        if (ended) return;
        flushUser();
        flushReply();
        responseId = "";
        turn++;
        record("speech_started", "input_id", inputId);
    }

    synchronized void userText(String text, boolean complete) {
        if (ended || text.isEmpty()) return;
        if (complete) {
            record("user_text", "text", text, "final", true);
            userDraft = "";
        } else {
            userDraft = text;
        }
    }

    synchronized void responseStarted(String id) {
        if (ended) return;
        flushReply();
        responseId = id;
        record("response_started", "response_id", id);
    }

    synchronized void transcriptionFailed() {
        if (ended) return;
        flushUser();
        record("transcription_failed");
    }

    synchronized void replyText(String text, boolean complete) {
        if (ended || text.isEmpty()) return;
        if (complete) {
            record("assistant_text", "response_id", responseId, "text", text, "final", true);
            replyDraft.setLength(0);
        } else {
            replyDraft.append(text);
        }
    }

    synchronized void responseFinished(String status) {
        if (ended) return;
        if (!"completed".equals(status)) flushReply();
        record("response_finished", "response_id", responseId, "status", status);
    }

    synchronized void toolCall(QwenRealtime.ToolCall call) {
        if (ended) return;
        callTurns.put(call.id, turn);
        Object arguments = call.arguments;
        try {
            arguments = new JSONObject(call.arguments);
        } catch (JSONException invalid) {
            // Keep the original arguments for calls the dispatcher cannot parse.
        }
        record("tool_call", "response_id", responseId, "call_id", call.id,
            "name", call.name, "arguments", arguments);
    }

    synchronized void toolResult(String id, JSONObject result) {
        record(callTurn(id), "tool_result", "call_id", id, "result", result);
    }

    synchronized void handoff(String id, String command, boolean submitted) {
        record(callTurn(id), "native_handoff", "call_id", id, "command", command, "submitted", submitted);
    }

    synchronized void searchResults(JSONArray results) {
        if (ended || results.length() == 0) return;
        JSONArray sources = new JSONArray();
        try {
            for (int index = 0; index < results.length(); index++) {
                JSONObject item = results.optJSONObject(index);
                if (item == null) continue;
                Uri uri = Uri.parse(item.optString("url"));
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                    continue;
                }
                sources.put(new JSONObject().put("title", item.optString("title"))
                    .put("url", uri.buildUpon().clearQuery().fragment(null).build().toString()));
            }
            record("web_sources", "response_id", responseId, "count", results.length(), "sources", sources);
        } catch (JSONException invalid) {
            Log.w(WakeService.TAG, "Could not encode conversation search sources");
        }
    }

    synchronized void end(String reason) {
        if (ended) return;
        flushUser();
        flushReply();
        record("session_finished", "reason", reason);
        ended = true;
    }

    private void flushUser() {
        if (userDraft.isEmpty()) return;
        record("user_text", "text", userDraft, "final", false);
        userDraft = "";
    }

    private void flushReply() {
        if (replyDraft.length() == 0) return;
        record("assistant_text", "response_id", responseId, "text", replyDraft.toString(), "final", false);
        replyDraft.setLength(0);
    }

    private int callTurn(String id) {
        Integer original = callTurns.remove(id);
        return original != null ? original : turn;
    }

    private void record(String event, Object... fields) {
        record(turn, event, fields);
    }

    private void record(int entryTurn, String event, Object... fields) {
        try {
            JSONObject entry = new JSONObject().put("time", OffsetDateTime.now().toString())
                .put("session", session).put("turn", entryTurn).put("event", event);
            for (int index = 0; index < fields.length; index += 2) {
                entry.put((String) fields[index], fields[index + 1]);
            }
            byte[] line = (entry + "\n").getBytes(StandardCharsets.UTF_8);
            WRITER.execute(() -> append(file, line));
        } catch (JSONException invalid) {
            Log.w(WakeService.TAG, "Could not encode conversation log entry");
        }
    }

    private static void append(File file, byte[] line) {
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            long offset = output.length();
            output.seek(offset);
            try {
                output.write(line);
                output.getFD().sync();
            } catch (IOException failure) {
                // Keep previously recorded lines readable if appending runs out of space.
                output.setLength(offset);
                throw failure;
            }
        } catch (IOException failure) {
            writeError = failure.getClass().getSimpleName();
            Log.w(WakeService.TAG, "Conversation log write failed: " + writeError);
        }
    }
}
