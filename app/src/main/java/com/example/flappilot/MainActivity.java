package com.example.flappilot;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int CAPTURE = 1;
    private SharedPreferences prefs;
    private LinearLayout column;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad * 2, pad, pad);

        text("Flap Pilot\n\nDo steps 1 to 3, then open the game. Press SETUP (top right) "
                + "while a pipe is on screen, then START.");
        button("1. Allow display over other apps", v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        button("2. Turn on auto-tap (Accessibility)",
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        CheckBox auto = new CheckBox(this);
        auto.setText("Tap for me (untick to only show a TAP cue)");
        auto.setChecked(prefs.getBoolean("auto", true));
        auto.setOnCheckedChangeListener((view, on) -> prefs.edit().putBoolean("auto", on).apply());
        column.addView(auto);

        slider("Aim (higher number = fly lower in the gap)", "aim", 50, 90, 72);
        slider("React earlier, ms", "lead", 0, 200, 70);
        slider("Colour tolerance", "tol", 10, 90, 35);
        button("3. Start", v -> start());

        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
    }

    private TextView text(String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(16);
        view.setPadding(0, 16, 0, 16);
        column.addView(view);
        return view;
    }

    private void button(String label, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(action);
        column.addView(button);
    }

    private void slider(String label, String key, int min, int max, int fallback) {
        int current = prefs.getInt(key, fallback);
        TextView title = text(label + ": " + current);
        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(current - min);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seek, int progress, boolean fromUser) {
                title.setText(label + ": " + (min + progress));
                prefs.edit().putInt(key, min + progress).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seek) { }

            @Override
            public void onStopTrackingTouch(SeekBar seek) { }
        });
        column.addView(bar);
    }

    private void start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Do step 1 first", Toast.LENGTH_SHORT).show();
            return;
        }
        if (prefs.getBoolean("auto", true) && TapService.instance == null) {
            Toast.makeText(this, "Do step 2 first, or untick auto-tap", Toast.LENGTH_LONG).show();
            return;
        }
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        Intent ask = Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        startActivityForResult(ask, CAPTURE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != CAPTURE || result != RESULT_OK || data == null) return;
        startForegroundService(new Intent(this, CaptureService.class)
                .putExtra("code", result)
                .putExtra("data", data));
        moveTaskToBack(true);
    }
}
