package com.xrc2020.fpsoverlay;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Settings screen: permissions, start/stop, colors, size, what to show. */
public class MainActivity extends Activity {

    static final String GRANT_CMD = "adb shell pm grant com.xrc2020.fpsoverlay android.permission.DUMP";

    private static final int BG = 0xFF0D1014;
    private static final int CARD = 0xFF171C22;
    private static final int TEXT = 0xFFECEFF1;
    private static final int MUTED = 0xFF90A4AE;

    private SharedPreferences prefs;
    private LinearLayout content;
    private TextView overlayStatus, fpsStatus;
    private Button overlayBtn, startBtn;
    private LinearLayout swatchRow, bgRow;
    private Switch lockToggle;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = Prefs.get(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(24), dp(18), dp(32));
        scroll.addView(content);
        setContentView(scroll);

        TextView title = text("FPS Overlay", 26, TEXT);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        content.addView(title);
        TextView sub = text("Drag the overlay to move it. Tap it to switch color. Long-press it to lock.", 14, MUTED);
        sub.setPadding(0, dp(4), 0, dp(12));
        content.addView(sub);

        // --- Overlay permission + start/stop
        LinearLayout c1 = card("Overlay");
        overlayStatus = text("", 14, MUTED);
        c1.addView(overlayStatus);
        overlayBtn = button("Allow \"display over other apps\"", v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        c1.addView(overlayBtn);
        startBtn = button("Start overlay", v -> toggleOverlay());
        c1.addView(startBtn);

        // --- Colors
        LinearLayout c2 = card("Color");
        swatchRow = new LinearLayout(this);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        c2.addView(swatchRow);
        buildSwatches();

        TextView bgLabel = text("Background", 14, MUTED);
        bgLabel.setPadding(0, dp(14), 0, dp(6));
        c2.addView(bgLabel);
        bgRow = new LinearLayout(this);
        bgRow.setOrientation(LinearLayout.HORIZONTAL);
        c2.addView(bgRow);
        buildBgChips();

        // --- Layout & behaviour
        LinearLayout c3 = card("Layout");
        c3.addView(label("Direction"));
        c3.addView(boolChips(new String[]{"Horizontal", "Vertical"}, Prefs.VERTICAL));
        c3.addView(label("Temperature unit"));
        c3.addView(boolChips(new String[]{"°C", "°F"}, Prefs.FAHRENHEIT));
        c3.addView(slider("Size", Prefs.SIZE, 16, 10, 28));
        c3.addView(slider("Background opacity", Prefs.OPACITY, 80, 20, 100));
        c3.addView(toggle("FPS color by speed (green / yellow / red)", Prefs.FPS_COLORS));
        c3.addView(toggle("Snap to screen edge", Prefs.SNAP));
        lockToggle = (Switch) toggle("Lock position (or long-press the overlay)", Prefs.LOCKED);
        c3.addView(lockToggle);

        // --- What to show
        LinearLayout c4 = card("Show");
        c4.addView(toggle("FPS", Prefs.SHOW_FPS));
        c4.addView(toggle("Min / average FPS", Prefs.SHOW_MINAVG));
        c4.addView(toggle("CPU temperature", Prefs.SHOW_CPU));
        c4.addView(toggle("GPU temperature", Prefs.SHOW_GPU));
        c4.addView(toggle("Battery temperature", Prefs.SHOW_BAT));
        c4.addView(toggle("Battery %", Prefs.SHOW_BATPCT));
        c4.addView(toggle("RAM usage", Prefs.SHOW_RAM));
        c4.addView(toggle("Ping (ms)", Prefs.SHOW_PING));
        TextView note = text("Ping measures your internet delay (to Cloudflare 1.1.1.1), so a high "
                + "number means your connection is the cause of lag. Min / average FPS can be "
                + "reset from the notification.", 12, MUTED);
        note.setPadding(0, dp(6), 0, 0);
        c4.addView(note);

        // --- FPS setup
        LinearLayout c5 = card("FPS counter setup (one time)");
        fpsStatus = text("", 14, MUTED);
        c5.addView(fpsStatus);
        TextView how = text("Android only lets an app read the game's FPS after you grant one "
                + "permission with ADB. Run this once from a computer (or an on-phone ADB app "
                + "using Wireless debugging):", 13, MUTED);
        how.setPadding(0, dp(6), 0, dp(6));
        c5.addView(how);
        TextView cmd = text(GRANT_CMD, 13, 0xFF00E5FF);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setTextIsSelectable(true);
        c5.addView(cmd);
        c5.addView(button("Copy command", v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("adb", GRANT_CMD));
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        buildSwatches();
        lockToggle.setChecked(Prefs.on(prefs, Prefs.LOCKED));
        boolean canDraw = Settings.canDrawOverlays(this);
        overlayStatus.setText(canDraw ? "✓ Permission granted" : "Permission needed to draw over games");
        overlayStatus.setTextColor(canDraw ? 0xFF00E676 : 0xFFFFC400);
        overlayBtn.setVisibility(canDraw ? View.GONE : View.VISIBLE);
        startBtn.setEnabled(canDraw);
        startBtn.setText(OverlayService.running ? "Stop overlay" : "Start overlay");

        boolean fps = StatsReader.hasFpsPermission(this);
        fpsStatus.setText(fps ? "✓ FPS counter enabled" : "FPS counter not enabled yet (shows --)");
        fpsStatus.setTextColor(fps ? 0xFF00E676 : 0xFFFFC400);
    }

    private void toggleOverlay() {
        Intent i = new Intent(this, OverlayService.class);
        if (OverlayService.running) {
            stopService(i);
            OverlayService.running = false;
        } else {
            startForegroundService(i);
            OverlayService.running = true;
        }
        refresh();
    }

    // ---------- color pickers ----------

    private void buildSwatches() {
        swatchRow.removeAllViews();
        int sel = prefs.getInt(Prefs.ACCENT, 0);
        for (int i = 0; i < Prefs.ACCENTS.length; i++) {
            final int idx = i;
            View s = new View(this);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(Prefs.ACCENTS[i]);
            if (i == sel) d.setStroke(dp(3), 0xFFFFFFFF);
            s.setBackground(d);
            s.setContentDescription(Prefs.ACCENT_NAMES[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            s.setOnClickListener(v -> {
                prefs.edit().putInt(Prefs.ACCENT, idx).apply();
                buildSwatches();
            });
            swatchRow.addView(s, lp);
        }
    }

    private void buildBgChips() {
        bgRow.removeAllViews();
        int sel = prefs.getInt(Prefs.BG, 0);
        for (int i = 0; i < Prefs.BG_NAMES.length; i++) {
            final int idx = i;
            TextView chip = text(Prefs.BG_NAMES[i], 13, i == sel ? 0xFF000000 : TEXT);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(8), dp(4), dp(8));
            GradientDrawable d = new GradientDrawable();
            d.setCornerRadius(dp(20));
            d.setColor(i == sel ? 0xFF00E5FF : 0xFF263038);
            chip.setBackground(d);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            chip.setOnClickListener(v -> {
                prefs.edit().putInt(Prefs.BG, idx).apply();
                buildBgChips();
            });
            bgRow.addView(chip, lp);
        }
    }

    // ---------- small UI helpers ----------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(16));
        d.setColor(CARD);
        c.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        content.addView(c, lp);

        TextView h = text(title, 16, TEXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, 0, 0, dp(8));
        c.addView(h);
        return c;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(0xFF000000);
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(24));
        d.setColor(0xFF00E5FF);
        b.setBackground(d);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
        lp.topMargin = dp(10);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView label(String s) {
        TextView t = text(s, 14, MUTED);
        t.setPadding(0, dp(10), 0, dp(6));
        return t;
    }

    /** Two chips for an on/off setting: names[0] = off, names[1] = on. */
    private LinearLayout boolChips(String[] names, String key) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        fillBoolChips(row, names, key);
        return row;
    }

    private void fillBoolChips(LinearLayout row, String[] names, String key) {
        row.removeAllViews();
        int sel = Prefs.on(prefs, key) ? 1 : 0;
        for (int i = 0; i < names.length; i++) {
            final boolean value = i == 1;
            TextView chip = text(names[i], 14, i == sel ? 0xFF000000 : TEXT);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(9), dp(4), dp(9));
            GradientDrawable d = new GradientDrawable();
            d.setCornerRadius(dp(20));
            d.setColor(i == sel ? 0xFF00E5FF : 0xFF263038);
            chip.setBackground(d);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            chip.setOnClickListener(v -> {
                prefs.edit().putBoolean(key, value).apply();
                fillBoolChips(row, names, key);
            });
            row.addView(chip, lp);
        }
    }

    private View slider(String label, String key, int def, int min, int max) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(4), 0, dp(4));
        TextView t = text(label + ": " + prefs.getInt(key, def), 14, MUTED);
        box.addView(t);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(prefs.getInt(key, def) - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                int v = p + min;
                t.setText(label + ": " + v);
                prefs.edit().putInt(key, v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(sb);
        return box;
    }

    private View toggle(String label, String key) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextColor(TEXT);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        s.setChecked(Prefs.on(prefs, key));
        s.setPadding(0, dp(6), 0, dp(6));
        s.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(key, on).apply());
        return s;
    }
}
