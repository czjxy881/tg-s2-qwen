package local.tgs2.qwenvoice;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;

import okhttp3.Call;

public class MainActivity extends Activity {
    private static final int BACKGROUND = Color.rgb(16, 22, 21);
    private static final int INK = Color.rgb(231, 239, 235);
    private static final int SOFT = Color.rgb(164, 185, 177);
    private static final int MINT = Color.rgb(118, 211, 183);
    private static final int RECORD_REQUEST = 17;
    private static final int LEVEL_MIN_DB = -72;
    private static final int LEVEL_RANGE_DB = 60;
    private static final long LISTEN_IDLE_MS = 14000;
    private static final long TURN_STALL_MS = 45000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Button action;
    private TextView status;
    private ProgressBar microphoneLevel;
    private TextView microphoneReading;
    private TextView user;
    private TextView reply;
    private TextView sources;
    private ScrollView transcript;
    private AudioManager audioManager;
    private AudioFocusRequest focus;
    private Dialog dialog;
    private boolean fromWake;
    private NativeCaption caption;
    private SpeechCaptions speechCaptions;
    protected boolean usesNativeWindow() { return false; }

    private final Runnable idle = () -> {
        if (fromWake && dialog != null) {
            stop("对话已结束");
            finish();
        }
    };
    private final Runnable dismissIfIdle = () -> {
        if (dialog == null && !isFinishing()) finish();
    };

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        audioManager = getSystemService(AudioManager.class);
        if (usesNativeWindow()) {
            if (!WakeService.matches(getIntent().getLongExtra("wake", 0))) {
                finish();
                return;
            }
            caption = new NativeCaption(this);
            // Android 8's input dispatcher still requires a focused window for the
            // resumed activity, even though the stock bubble handles all touches.
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            FrameLayout surface = new FrameLayout(this);
            speechCaptions = new SpeechCaptions(surface);
            setContentView(surface);
        } else {
            getWindow().setStatusBarColor(BACKGROUND);
            getWindow().setNavigationBarColor(BACKGROUND);
            buildScreen();
        }
        startForegroundService(new Intent(this, WakeService.class));
        handleWake(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleWake(intent);
    }

    private void handleWake(Intent intent) {
        if (intent == null || !WakeService.WAKE.equals(intent.getAction())
                || !WakeService.matches(intent.getLongExtra("wake", 0))) return;
        WakeMicrophone.Reader input = WakeService.takeInput();
        setTurnScreenOn(true);
        setShowWhenLocked(true);
        fromWake = true;
        if (speechCaptions != null) speechCaptions.reset();
        if (caption != null) caption.set("请说");
        if (dialog != null) {
            if (dialog.audio != null) dialog.audio.interruptPlayback();
            resetIdle();
            return;
        }
        begin(input);
    }

    private void resetIdle() {
        resetIdle(LISTEN_IDLE_MS);
    }

    private void resetIdle(long timeoutMs) {
        main.removeCallbacks(idle);
        if (fromWake) main.postDelayed(idle, timeoutMs);
    }

    @Override protected void onStop() {
        // A hardware turn uses the system bubble above the current app. The clock
        // may regain the foreground as the original launcher wakes from its dream.
        if (dialog != null && (!fromWake || isFinishing())) stop("点开始对话后直接说话");
        super.onStop();
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(idle);
        main.removeCallbacks(dismissIfIdle);
        if (dialog != null) stop("对话已结束");
        if (caption != null) caption.close();
        super.onDestroy();
    }

    private void buildScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(BACKGROUND);
        screen.setPadding(dp(32), dp(20), dp(32), dp(20));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(32, INK);
        title.setText("千问对话");
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button back = button("返回", false);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(82), dp(44)));
        screen.addView(header, new LinearLayout.LayoutParams(-1, -2));

        status = text(18, SOFT);
        status.setPadding(0, dp(13), 0, dp(12));
        status.setText("点开始对话后直接说话");
        screen.addView(status, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout microphone = new LinearLayout(this);
        microphone.setGravity(Gravity.CENTER_VERTICAL);
        microphone.setPadding(0, 0, 0, dp(12));
        TextView microphoneLabel = text(16, SOFT);
        microphoneLabel.setText("麦克风");
        microphone.addView(microphoneLabel, new LinearLayout.LayoutParams(dp(64), -2));
        microphoneLevel = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        microphoneLevel.setMax(LEVEL_RANGE_DB);
        microphoneLevel.setProgressTintList(ColorStateList.valueOf(MINT));
        microphoneLevel.setContentDescription("麦克风输入电平");
        microphone.addView(microphoneLevel, new LinearLayout.LayoutParams(0, dp(18), 1));
        microphoneReading = text(15, SOFT);
        microphoneReading.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        microphone.addView(microphoneReading, new LinearLayout.LayoutParams(dp(107), -2));
        resetMicrophone("未开启");
        screen.addView(microphone, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout messages = new LinearLayout(this);
        messages.setOrientation(LinearLayout.VERTICAL);
        user = text(19, SOFT);
        reply = text(25, INK);
        reply.setLineSpacing(dp(4), 1f);
        reply.setPadding(0, dp(10), dp(8), dp(12));
        messages.addView(user, new LinearLayout.LayoutParams(-1, -2));
        messages.addView(reply, new LinearLayout.LayoutParams(-1, -2));
        sources = text(16, SOFT);
        sources.setLinkTextColor(MINT);
        sources.setMovementMethod(LinkMovementMethod.getInstance());
        messages.addView(sources, new LinearLayout.LayoutParams(-1, -2));
        transcript = new ScrollView(this);
        transcript.addView(messages);
        screen.addView(transcript, new LinearLayout.LayoutParams(-1, 0, 1));

        action = button("开始对话", true);
        action.setOnClickListener(view -> {
            if (dialog == null) {
                begin(null);
            } else {
                stop("对话已结束");
            }
        });
        LinearLayout.LayoutParams actionLayout = new LinearLayout.LayoutParams(dp(190), dp(56));
        actionLayout.gravity = Gravity.CENTER_HORIZONTAL;
        screen.addView(action, actionLayout);
        setContentView(screen);
    }

    private TextView text(int size, int color) {
        TextView label = new TextView(this);
        label.setTextSize(size);
        label.setTextColor(color);
        return label;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(primary ? 20 : 16);
        button.setAllCaps(false);
        button.setTextColor(primary ? BACKGROUND : INK);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(12));
        background.setColor(primary ? MINT : Color.rgb(35, 48, 44));
        button.setBackground(background);
        return button;
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void showStatus(String message) {
        if (status != null) status.setText(message);
    }

    private void fail(String message) {
        stop(message);
        if (caption != null) {
            caption.set(message);
            main.removeCallbacks(dismissIfIdle);
            main.postDelayed(dismissIfIdle, 4500);
        }
    }

    private void resetMicrophone(String message) {
        if (microphoneLevel == null) return;
        microphoneLevel.setProgress(0);
        microphoneReading.setText(message);
    }

    private void showInputLevel(int decibels) {
        if (microphoneLevel == null) return;
        microphoneLevel.setProgress(Math.max(0, Math.min(LEVEL_RANGE_DB, decibels - LEVEL_MIN_DB)));
        microphoneReading.setText(decibels == VoiceAudio.NO_INPUT_DB ? "无可测信号" : decibels + " dBFS");
    }

    private void openSource(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (ActivityNotFoundException noBrowser) {
            AlertDialog source = new AlertDialog.Builder(this)
                .setTitle("网页来源")
                .setMessage(uri.toString())
                .setPositiveButton("关闭", null)
                .show();
            TextView address = source.findViewById(android.R.id.message);
            address.setTextIsSelectable(true);
        }
    }

    private void begin(WakeMicrophone.Reader input) {
        main.removeCallbacks(dismissIfIdle);
        NativeGenie.cancelMusicDismissal();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, RECORD_REQUEST);
            return;
        }
        VoiceCredentials credentials;
        try {
            credentials = VoiceCredentials.read(this);
        } catch (Exception unreadable) {
            fail("千问授权无法读取，请通过 Mac 重新配置");
            return;
        }
        if (credentials == null) {
            fail("等待 Mac 完成千问 Token Plan 授权");
            return;
        }
        if (!requestFocus()) {
            if (fromWake) Log.i(WakeService.TAG, "wake audio focus unavailable");
            fail("暂时无法取得音频焦点，请重试");
            return;
        }

        Dialog next = new Dialog(new ConversationLog(this, fromWake ? "wake_word" : "manual"));
        dialog = next;
        if (fromWake) WakeService.setHardwareDialog(true);
        if (action != null) action.setText("结束对话");
        showStatus("正在连接千问");
        if (user != null) {
            user.setText("");
            reply.setText("");
            sources.setText("");
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        next.connection.start(credentials);
        next.startAudio(input == null ? WakeService.liveInput() : input);
        main.postDelayed(() -> {
            if (dialog == next && !next.ready) {
                fail("连接超时，请确认音箱网络后重试");
            }
        }, 18000);
    }

    private boolean requestFocus() {
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(VoiceAudio.playbackAttributes())
            .setOnAudioFocusChangeListener(change -> {
                if (change < 0 && dialog != null) {
                    if (fromWake) Log.i(WakeService.TAG, "wake audio focus lost " + change);
                    fail("音频被其他应用占用，对话已结束");
                }
            }, main).build();
        if (audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return true;
        focus = null;
        return false;
    }

    private void releaseFocus() {
        if (focus != null) {
            audioManager.abandonAudioFocusRequest(focus);
            focus = null;
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grant) {
        super.onRequestPermissionsResult(request, permissions, grant);
        if (request == RECORD_REQUEST) {
            if (grant.length > 0 && grant[0] == PackageManager.PERMISSION_GRANTED && dialog == null) {
                startForegroundService(new Intent(this, WakeService.class));
                begin(null);
            } else if (grant.length == 0 || grant[0] != PackageManager.PERMISSION_GRANTED) {
                showStatus("请允许麦克风权限后再开始对话");
            }
        }
    }

    private void stop(String message) {
        main.removeCallbacks(idle);
        Dialog current = dialog;
        dialog = null;
        if (fromWake) WakeService.setHardwareDialog(false);
        if (current != null) {
            current.connection.close(message);
            current.stopAudio();
        }
        releaseFocus();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (action != null) action.setText("开始对话");
        showStatus(message);
        if (caption != null) caption.close();
        if (speechCaptions != null) speechCaptions.reset();
        resetMicrophone("未开启");
    }

    private final class Dialog implements QwenRealtime.Events {
        final ConversationLog conversationLog;
        final QwenRealtime connection;
        volatile VoiceAudio audio;
        volatile int receivedFrames;
        volatile boolean allAudioReceived;
        final StringBuilder answer = new StringBuilder();
        String currentUtterance = "";
        String confirmedUtterance = "";
        Runnable awaitingTranscript;
        Call weatherLookup;
        String weatherReply;
        boolean ready;
        boolean handledToolRequest;
        boolean wideReply;
        boolean responding;
        boolean turnInProgress;

        Dialog(ConversationLog conversationLog) {
            this.conversationLog = conversationLog;
            connection = new QwenRealtime(this, conversationLog);
        }

        private void update(Runnable change) {
            main.post(() -> {
                if (dialog == this) {
                    change.run();
                }
            });
        }

        @Override public void onReady() {
            update(() -> {
                if (ready) {
                    return;
                }
                ready = true;
                Log.i(WakeService.TAG, "qwen ready");
                showStatus("正在听");
                resetIdle();
            });
        }

        private void startAudio(WakeMicrophone.Reader input) {
            audio = new VoiceAudio(connection, input,
                decibels -> update(() -> {
                    if (audio != null && audio.isListening()) showInputLevel(decibels);
                }),
                speechCaptions == null ? null : this::showSpokenCaption,
                () -> update(() -> {
                    if (weatherLookup != null) return;
                    turnInProgress = false;
                    finishCaption();
                    showStatus("正在听，可以继续问");
                    resetIdle();
                }),
                () -> update(() -> fail("音频暂时不可用，请重新开始对话")));
            resetMicrophone("等待输入");
            audio.start();
        }

        private void stopAudio() {
            cancelWeatherLookup();
            cancelTranscriptWait();
            VoiceAudio streams = audio;
            audio = null;
            if (streams != null) streams.close();
        }

        private void cancelWeatherLookup() {
            if (weatherLookup == null) return;
            weatherLookup.cancel();
            weatherLookup = null;
        }

        @Override public void onSpeechStarted() {
            onInterrupted();
            update(() -> {
                handledToolRequest = false;
                currentUtterance = "";
                confirmedUtterance = "";
                weatherReply = null;
                turnInProgress = true;
                resetIdle(TURN_STALL_MS);
                answer.setLength(0);
                wideReply = false;
                responding = false;
                if (caption != null) caption.endHold();
                if (user != null) {
                    user.setText("");
                    reply.setText("");
                    sources.setText("");
                }
                showStatus("正在听");
            });
        }

        @Override public void onInterrupted() {
            VoiceAudio streams = audio;
            if (streams != null) {
                streams.interruptPlayback();
            }
            update(() -> {
                cancelWeatherLookup();
                cancelTranscriptWait();
                turnInProgress = false;
                resetIdle();
                if (speechCaptions != null) speechCaptions.reset();
                showStatus("正在听");
            });
        }

        @Override public void onThinking() {
            receivedFrames = 0;
            allAudioReceived = false;
            update(() -> {
                answer.setLength(0);
                wideReply = false;
                responding = true;
                turnInProgress = true;
                if (caption != null) caption.close();
                if (speechCaptions != null) speechCaptions.reset();
                resetIdle(TURN_STALL_MS);
                showStatus("千问正在回复，可以插话");
            });
        }

        @Override public void onUserText(String text, boolean complete) {
            if (!text.isEmpty()) {
                update(() -> {
                    if (turnInProgress) resetIdle(TURN_STALL_MS);
                    currentUtterance = text;
                    if (complete) confirmedUtterance = text;
                    if (caption != null) {
                        if (!responding) caption.set(text);
                    } else user.setText("你说  " + text);
                    if (complete && awaitingTranscript != null) {
                        Runnable send = awaitingTranscript;
                        main.removeCallbacks(send);
                        send.run();
                    }
                });
            }
        }

        @Override public void onReplyText(String text, boolean complete) {
            if (text.isEmpty()) {
                return;
            }
            update(() -> {
                if (turnInProgress) resetIdle(TURN_STALL_MS);
                if (complete) {
                    answer.setLength(0);
                }
                answer.append(text);
                if (caption != null) {
                    if (!wideReply) {
                        wideReply = answer.codePointCount(0, answer.length()) > SpeechCaptions.COMPACT_LIMIT;
                        if (wideReply) caption.close();
                        else if (complete) caption.set(answer.toString());
                    }
                } else {
                    reply.setText(answer.toString());
                    transcript.post(() -> transcript.fullScroll(View.FOCUS_DOWN));
                }
            });
        }

        @Override public void onAudio(byte[] pcm) {
            receivedFrames += pcm.length / 2;
            VoiceAudio streams = audio;
            if (streams != null) {
                streams.offer(pcm);
            }
        }

        private void showSpokenCaption(int playedFrames) {
            if (dialog != this) return;
            if (turnInProgress) resetIdle(TURN_STALL_MS);
            if (wideReply) speechCaptions.follow(answer.toString(), playedFrames, receivedFrames, allAudioReceived);
        }

        private void finishCaption() {
            if (caption == null || answer.length() == 0) return;
            String text = answer.toString();
            if (wideReply) {
                speechCaptions.finish(text);
            } else {
                caption.finishAnswer(text);
            }
        }

        private void delegate(String callId, String category, String command) {
            stop("正在交给天猫精灵");
            try {
                NativeGenie.submit(MainActivity.this, command);
                conversationLog.handoff(callId, command, true);
                Log.i(WakeService.TAG, "delegated " + category);
                if ("weather".equals(category)) RecentConversation.remember(
                    confirmedUtterance.isEmpty() ? command : confirmedUtterance, "已请求音箱所在地的天气。");
                showStatus("已交给天猫精灵");
                if (fromWake) finish();
            } catch (RemoteException | RuntimeException unavailable) {
                conversationLog.handoff(callId, command, false);
                fail("无法确认原生助手是否收到指令");
            }
        }

        private void cancelTranscriptWait() {
            if (awaitingTranscript == null) return;
            main.removeCallbacks(awaitingTranscript);
            awaitingTranscript = null;
        }

        private void afterTranscript(String responseId, Runnable action) {
            Runnable check = () -> {
                awaitingTranscript = null;
                if (dialog == this && connection.isCurrentResponse(responseId)) action.run();
            };
            if (confirmedUtterance.isEmpty()) {
                awaitingTranscript = check;
                main.postDelayed(check, 1800);
            } else check.run();
        }

        private void delegateHousehold(String callId, String requested, JSONObject args) {
            String command = NativeGenie.householdCommand(confirmedUtterance, requested, args.optString("target_quote"),
                "query".equals(args.optString("operation")));
            if (command != null) {
                delegate(callId, "home", command);
                return;
            }
            Log.i(WakeService.TAG, "household request needs clarification");
            try {
                connection.sendToolResult(callId, new JSONObject().put("ok", false)
                    .put("message", "没有听清明确的家电指令。请用户再说一次设备名称和想做的事。"));
                connection.continueAfterTools();
            } catch (JSONException failure) { fail("请再说一次家电指令"); }
        }

        private void sendWeatherResult(List<QwenRealtime.ToolCall> calls, String report, String unavailable) {
            try {
                JSONObject result = new JSONObject().put("ok", report != null);
                weatherReply = report == null ? unavailable : report;
                if (report == null) {
                    result.put("message", unavailable);
                } else {
                    RecentConversation.remember(confirmedUtterance, report);
                    result.put("weather_report", report).put("source", "Open-Meteo");
                    Log.i(WakeService.TAG, "local weather report delivered");
                }
                for (QwenRealtime.ToolCall call : calls) connection.sendToolResult(call.id, result);
                connection.continueAfterTools();
            } catch (JSONException failure) { fail("天气结果暂时无法处理"); }
        }

        private void queryWeather(String responseId, List<QwenRealtime.ToolCall> calls) {
            if (!LocalWeather.requested(confirmedUtterance)) {
                sendWeatherResult(calls, null, "没听清要查的天气，请再说一次。");
                return;
            }
            QwenRealtime.ToolCall call = calls.get(0);
            try {
                JSONObject args = new JSONObject(call.arguments);
                LocalWeather.Comparison comparison = LocalWeather.comparison(args, confirmedUtterance);
                if (comparison != null) {
                    showStatus("正在对比" + comparison.primary.label + "和" + comparison.baseline.label + "的天气");
                    weatherLookup = LocalWeather.compare(MainActivity.this, comparison, report -> update(() -> {
                        if (!connection.isCurrentResponse(responseId) || weatherLookup == null) return;
                        weatherLookup = null;
                        sendWeatherResult(calls, report, "暂时取不到指定日期的本地气温，无法对比。");
                    }));
                    if (weatherLookup != null) return;
                    if (comparison.explicit) {
                        sendWeatherResult(calls, null, "音箱还没设置天气地区，暂时无法比较。");
                        return;
                    }
                }
                String nativeCommand = NativeGenie.weatherCommand(args);
                if (nativeCommand != null && calls.size() == 1) {
                    delegate(call.id, "weather", nativeCommand);
                } else {
                    sendWeatherResult(calls, null, "请再说一次要查的天气和日期。");
                }
            } catch (JSONException failure) { fail("天气工具参数暂时无法处理"); }
        }

        private void announceWeatherResult(String callId) {
            String report = weatherReply;
            boolean voiceActive = audio != null;
            stop("本地天气");
            if (reply != null) reply.setText(report);
            if (speechCaptions != null) speechCaptions.showReport(report);
            boolean submitted = false;
            try { if (voiceActive) submitted = NativeGenie.speak(MainActivity.this, report); }
            catch (RemoteException | RuntimeException | JSONException unavailable) {
                Log.w(WakeService.TAG, "Native weather speech unavailable");
            }
            conversationLog.handoff(callId, report, submitted);
            if (!submitted) showStatus("天气已显示，语音暂时不可用");
            if (fromWake) main.postDelayed(dismissIfIdle, 20000);
        }

        @Override public void onTools(String responseId, List<QwenRealtime.ToolCall> calls) {
            update(() -> {
                if (!connection.isCurrentResponse(responseId) || calls.isEmpty()) return;
                try {
                    if (handledToolRequest && weatherReply != null) {
                        announceWeatherResult(calls.get(0).id);
                        return;
                    }
                    if (!handledToolRequest && calls.stream().allMatch(call -> NativeGenie.LOCAL_WEATHER.equals(call.name))) {
                        handledToolRequest = true;
                        afterTranscript(responseId, () -> queryWeather(responseId, calls));
                        return;
                    }
                    if (handledToolRequest || calls.size() > 1) {
                        boolean first = !handledToolRequest;
                        handledToolRequest = true;
                        for (QwenRealtime.ToolCall call : calls) {
                            connection.sendToolResult(call.id, new JSONObject().put("ok", false)
                                .put("message", "请等待用户确认下一条指令。"));
                        }
                        if (first) connection.continueAfterTools();
                        else resetIdle();
                        return;
                    }
                    // A result can generate a second model response for the same utterance.
                    handledToolRequest = true;
                    QwenRealtime.ToolCall call = calls.get(0);
                    if (NativeGenie.TOOL.equals(call.name)) {
                        JSONObject args = new JSONObject(call.arguments);
                        String command = NativeGenie.command(args);
                        if (command != null && "timer".equals(args.optString("category"))
                                && !"count_aloud".equals(args.optString("operation"))) {
                            JSONObject result = CountdownReceiver.execute(MainActivity.this, args, currentUtterance);
                            connection.sendToolResult(call.id, result);
                            connection.continueAfterTools();
                            return;
                        }
                        if (command != null) {
                            String category = args.getString("category");
                            if ("home".equals(category)) {
                                afterTranscript(responseId, () -> delegateHousehold(call.id, command, args));
                            } else delegate(call.id, category, command);
                            return;
                        }
                        connection.sendToolResult(call.id, new JSONObject().put("ok", false)
                            .put("message", "请核对指令的类型和内容"));
                    } else if (SpeakerTools.isMusicTool(call.name)) {
                        stop("正在交给 QQ 音乐 HD");
                        JSONObject result = SpeakerTools.execute(MainActivity.this, call.name, call.arguments);
                        conversationLog.toolResult(call.id, result);
                        showStatus(result.optString("message"));
                        if (result.optBoolean("ok")) {
                            NativeGenie.dismissMusicUi(MainActivity.this);
                            Log.i(WakeService.TAG, "delegated " + call.name);
                            if (fromWake) finish();
                        } else if (fromWake) fail(result.optString("message"));
                        return;
                    } else {
                        connection.sendToolResult(call.id, SpeakerTools.execute(MainActivity.this, call.name, call.arguments));
                    }
                    connection.continueAfterTools();
                } catch (JSONException failure) {
                    fail("工具参数暂时无法处理");
                }
            });
        }

        @Override public void onSearchResults(JSONArray results) {
            Log.i(WakeService.TAG, "web sources " + results.length());
            if (sources == null) return;
            update(() -> {
                SpannableStringBuilder links = new SpannableStringBuilder();
                int shown = 0;
                for (int index = 0; index < results.length() && shown < 3; index++) {
                    JSONObject item = results.optJSONObject(index);
                    if (item == null) {
                        continue;
                    }
                    Uri uri = Uri.parse(item.optString("url"));
                    if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                        continue;
                    }
                    String label = item.optString("title", uri.getHost()).trim();
                    if (label.isEmpty()) {
                        label = uri.getHost();
                    }
                    links.append(shown == 0 ? "网页来源\n" : "\n");
                    int start = links.length();
                    links.append(label);
                    links.setSpan(new URLSpan(uri.toString()) {
                        @Override public void onClick(View view) {
                            openSource(uri);
                        }
                    }, start, links.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    shown++;
                }
                sources.setText(links);
                if (shown > 0) {
                    transcript.post(() -> transcript.fullScroll(View.FOCUS_DOWN));
                }
            });
        }

        @Override public void onTurnDone() {
            allAudioReceived = true;
            if (audio != null) {
                audio.finishTurn();
            }
        }

        @Override public void onClosed(String message) {
            update(() -> fail(message));
        }
    }
}
