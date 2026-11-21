package local.tgs2.home;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class HomeActivity extends Activity {
    private static final String QQ_MUSIC_HD = "com.tencent.qqmusicpad";
    private static final String QQ_MUSIC = "com.tencent.qqmusic";
    private static final String QWEN_VOICE = "local.tgs2.qwenvoice";
    private static final String GENIE_IOT = "com.alibaba.ailabs.genie.iot";
    private static final int INK = Color.rgb(231, 239, 235);
    private static final int SOFT = Color.rgb(164, 185, 177);
    private static final int MINT = Color.rgb(118, 211, 183);
    private static final int BACKGROUND = Color.rgb(16, 22, 21);

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setNavigationBarColor(BACKGROUND);
        makeHome();
    }

    private void makeHome() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BACKGROUND);
        page.setGravity(Gravity.CENTER);
        page.setPadding(dp(36), dp(18), dp(36), dp(18));

        TextClock clock = clock("HH:mm", 84, INK);
        clock.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clock.setIncludeFontPadding(false);
        page.addView(clock);
        page.addView(clock("M月d日  EEEE", 20, SOFT));

        LinearLayout shortcuts = new LinearLayout(this);
        shortcuts.setOrientation(LinearLayout.HORIZONTAL);
        shortcuts.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(78));
        row.topMargin = dp(34);
        page.addView(shortcuts, row);

        Button music = tile(shortcuts, "QQ 音乐", this::openMusic);
        if (packageLaunchIntent(QWEN_VOICE) != null) {
            tile(shortcuts, "千问对话", () -> openPackage(QWEN_VOICE));
        }
        tile(shortcuts, "家电", () -> openPackage(GENIE_IOT));
        tile(shortcuts, "音量", this::showVolume);

        LinearLayout utility = new LinearLayout(this);
        utility.setOrientation(LinearLayout.HORIZONTAL);
        utility.setGravity(Gravity.CENTER);
        utility.addView(utilityButton("设置", this::openSettings));
        utility.addView(utilityButton("应用", this::showApps));
        LinearLayout.LayoutParams footer = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(45));
        footer.topMargin = dp(18);
        page.addView(utility, footer);

        setContentView(page);
        music.requestFocus();
    }

    private TextClock clock(String format, int size, int color) {
        TextClock view = new TextClock(this);
        view.setFormat12Hour(format);
        view.setFormat24Hour(format);
        view.setTextColor(color);
        view.setTextSize(size);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private Button tile(LinearLayout row, String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextSize(21);
        button.setAllCaps(false);
        button.setTextColor(INK);
        button.setBackground(tileBackground());
        button.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        slot.setMargins(dp(6), 0, dp(6), 0);
        row.addView(button, slot);
        return button;
    }

    private Button utilityButton(String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setTextColor(SOFT);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setBackground(tileBackground());
        button.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(dp(82),
            LinearLayout.LayoutParams.MATCH_PARENT);
        slot.setMargins(dp(5), 0, dp(5), 0);
        button.setLayoutParams(slot);
        return button;
    }

    private StateListDrawable tileBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {android.R.attr.state_pressed},
            rounded(Color.rgb(43, 77, 67), MINT));
        states.addState(new int[] {android.R.attr.state_focused},
            rounded(Color.rgb(34, 60, 52), MINT));
        states.addState(new int[0], rounded(Color.rgb(29, 39, 36), Color.rgb(52, 71, 64)));
        return states;
    }

    private GradientDrawable rounded(int color, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(12));
        background.setStroke(dp(1), stroke);
        return background;
    }

    private void openMusic() {
        Intent intent = packageLaunchIntent(QQ_MUSIC_HD);
        if (intent == null) intent = packageLaunchIntent(QQ_MUSIC);
        launch(intent, "QQ 音乐暂时无法打开");
    }

    private void openPackage(String name) {
        launch(packageLaunchIntent(name), "应用暂时无法打开");
    }

    private Intent packageLaunchIntent(String name) {
        PackageManager manager = getPackageManager();
        Intent intent = manager.getLeanbackLaunchIntentForPackage(name);
        return intent != null ? intent : manager.getLaunchIntentForPackage(name);
    }

    private void openSettings() {
        Intent intent = new Intent(Settings.ACTION_SETTINGS);
        if (intent.resolveActivity(getPackageManager()) != null) {
            launch(intent, "设置暂时无法打开");
        } else {
            openPackage("com.android.settings");
        }
    }

    private void launch(Intent intent, String error) {
        if (intent != null) {
            try {
                startActivity(intent);
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException ignored) {
                // An app may be removed or disabled while the home screen is running.
            }
        }
        Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
    }

    private void showApps() {
        PackageManager manager = getPackageManager();
        Map<String, ResolveInfo> unique = new LinkedHashMap<>();
        for (String category : new String[] {
            Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER
        }) {
            Intent request = new Intent(Intent.ACTION_MAIN).addCategory(category);
            for (ResolveInfo entry : manager.queryIntentActivities(request, 0)) {
                ApplicationInfo app = entry.activityInfo.applicationInfo;
                if (showInDrawer(app)) unique.putIfAbsent(app.packageName, entry);
            }
        }
        List<ResolveInfo> apps = new ArrayList<>(unique.values());
        Collator labels = Collator.getInstance(Locale.SIMPLIFIED_CHINESE);
        apps.sort((left, right) -> labels.compare(left.loadLabel(manager), right.loadLabel(manager)));
        CharSequence[] names = new CharSequence[apps.size()];
        for (int i = 0; i < names.length; i++) names[i] = apps.get(i).loadLabel(manager);
        new AlertDialog.Builder(this).setTitle("应用")
            .setItems(names, (dialog, index) -> {
                ResolveInfo app = apps.get(index);
                launch(new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(
                    app.activityInfo.packageName, app.activityInfo.name)), "应用暂时无法打开");
            })
            .setNegativeButton("返回", null).show();
    }

    private boolean showInDrawer(ApplicationInfo app) {
        String name = app.packageName;
        if (name.equals(getPackageName()) || name.equals("com.tencent.qqmusictv")
                || name.equals("cn.cmvideo.car.play")) return false;
        if ((app.flags & ApplicationInfo.FLAG_SYSTEM) == 0) return true;
        return name.equals("com.estrongs.android.pop") || name.equals("com.topjohnwu.magisk");
    }

    private void showVolume() {
        AudioManager audio = getSystemService(AudioManager.class);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(25), dp(14), dp(25), dp(10));
        volumeRow(panel, audio, AudioManager.STREAM_MUSIC, "媒体");
        volumeRow(panel, audio, AudioManager.STREAM_ALARM, "闹钟");
        new AlertDialog.Builder(this).setTitle("音量").setView(panel)
            .setPositiveButton("完成", null).show();
    }

    private void volumeRow(LinearLayout panel, AudioManager audio, int stream, String name) {
        TextView value = new TextView(this);
        value.setTextSize(17);
        panel.addView(value);
        SeekBar slider = new SeekBar(this);
        slider.setMax(audio.getStreamMaxVolume(stream));
        slider.setProgress(audio.getStreamVolume(stream));
        slider.setProgressTintList(ColorStateList.valueOf(MINT));
        slider.setThumbTintList(ColorStateList.valueOf(MINT));
        slider.setContentDescription(name + "音量");
        value.setText(name + "  " + slider.getProgress());
        slider.setOnSeekBarChangeListener(new VolumeListener(audio, stream, name, value));
        panel.addView(slider, new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54)));
    }

    private static final class VolumeListener implements SeekBar.OnSeekBarChangeListener {
        private final AudioManager audio;
        private final int stream;
        private final String name;
        private final TextView value;

        VolumeListener(AudioManager audio, int stream, String name, TextView value) {
            this.audio = audio;
            this.stream = stream;
            this.name = name;
            this.value = value;
        }

        @Override
        public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
            if (fromUser) {
                try {
                    audio.setStreamVolume(stream, progress, 0);
                } catch (SecurityException denied) {
                    bar.setProgress(audio.getStreamVolume(stream));
                }
            }
            value.setText(name + "  " + bar.getProgress());
        }

        @Override public void onStartTrackingTouch(SeekBar bar) { }
        @Override public void onStopTrackingTouch(SeekBar bar) { }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
