package com.xrc2020.fpsoverlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Floating, draggable FPS / temperature pill. Tap it to change color. */
public class OverlayService extends Service implements SharedPreferences.OnSharedPreferenceChangeListener {

    static volatile boolean running;
    private static final String CHANNEL = "overlay";

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout root;
    private TextView fpsText, fpsLabel, tempText;
    private View dot;
    private SharedPreferences prefs;

    private HandlerThread worker;
    private Handler workHandler;
    private final Handler main = new Handler(Looper.getMainLooper());
    private StatsReader reader;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        startForeground(1, buildNotification());

        prefs = Prefs.get(this);
        prefs.registerOnSharedPreferenceChangeListener(this);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        buildView();
        applyStyle();

        reader = new StatsReader(this);
        worker = new HandlerThread("stats");
        worker.start();
        workHandler = new Handler(worker.getLooper());
        workHandler.post(poll);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (workHandler != null) workHandler.removeCallbacksAndMessages(null);
        if (worker != null) worker.quitSafely();
        if (root != null) {
            try { wm.removeView(root); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    // ---------- polling ----------

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            final StatsReader.Stats s = reader.read();
            main.post(() -> show(s));
            workHandler.postDelayed(this, 1000);
        }
    };

    private void show(StatsReader.Stats s) {
        if (root == null) return;
        if (!s.fpsAllowed) {
            fpsText.setText("--");
        } else {
            fpsText.setText(s.fps < 0 ? "--" : String.valueOf(s.fps));
        }

        StringBuilder t = new StringBuilder();
        if (prefs.getBoolean(Prefs.SHOW_CPU, true) && !Float.isNaN(s.cpu)) append(t, "CPU", s.cpu);
        if (prefs.getBoolean(Prefs.SHOW_GPU, true) && !Float.isNaN(s.gpu)) append(t, "GPU", s.gpu);
        if (prefs.getBoolean(Prefs.SHOW_BAT, true) && !Float.isNaN(s.battery)) append(t, "BAT", s.battery);
        tempText.setText(t.toString());
        tempText.setVisibility(t.length() == 0 ? View.GONE : View.VISIBLE);

        // Status dot: green / amber / red by the hottest reading.
        float hot = Float.NaN;
        for (float v : new float[]{s.cpu, s.gpu, s.battery}) {
            if (!Float.isNaN(v) && (Float.isNaN(hot) || v > hot)) hot = v;
        }
        int c = Float.isNaN(hot) ? 0xFF9E9E9E : hot >= 75 ? 0xFFFF5252 : hot >= 55 ? 0xFFFFC400 : 0xFF00E676;
        // Battery alone runs cooler, so use tighter limits when it is the only reading.
        if (Float.isNaN(s.cpu) && Float.isNaN(s.gpu) && !Float.isNaN(s.battery)) {
            c = hot >= 45 ? 0xFFFF5252 : hot >= 40 ? 0xFFFFC400 : 0xFF00E676;
        }
        ((GradientDrawable) dot.getBackground()).setColor(c);
    }

    private static void append(StringBuilder b, String label, float v) {
        if (b.length() > 0) b.append("  ");
        b.append(label).append(' ').append(String.format(Locale.US, "%.0f°", v));
    }

    // ---------- view ----------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void buildView() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(12), dp(6), dp(14), dp(6));

        dot = new View(this);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0xFF9E9E9E);
        dot.setBackground(d);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(8);
        root.addView(dot, dotLp);

        fpsText = new TextView(this);
        fpsText.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        fpsText.setText("--");
        root.addView(fpsText);

        fpsLabel = new TextView(this);
        fpsLabel.setText(" FPS");
        fpsLabel.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        root.addView(fpsLabel);

        tempText = new TextView(this);
        tempText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tempText.setTextColor(0xE6FFFFFF);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.leftMargin = dp(10);
        root.addView(tempText, tLp);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = prefs.getInt(Prefs.X, dp(16));
        lp.y = prefs.getInt(Prefs.Y, dp(48));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }

        root.setOnTouchListener(new View.OnTouchListener() {
            int startX, startY;
            float downX, downY;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x; startY = lp.y;
                        downX = e.getRawX(); downY = e.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4)) moved = true;
                        lp.x = startX + (int) dx;
                        lp.y = startY + (int) dy;
                        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            prefs.edit().putInt(Prefs.X, lp.x).putInt(Prefs.Y, lp.y).apply();
                        } else {
                            int next = (prefs.getInt(Prefs.ACCENT, 0) + 1) % Prefs.ACCENTS.length;
                            prefs.edit().putInt(Prefs.ACCENT, next).apply();
                        }
                        return true;
                }
                return false;
            }
        });

        wm.addView(root, lp);
    }

    private void applyStyle() {
        int accent = Prefs.ACCENTS[clamp(prefs.getInt(Prefs.ACCENT, 0), Prefs.ACCENTS.length)];
        int bgIdx = clamp(prefs.getInt(Prefs.BG, 0), Prefs.BG_COLORS.length);
        int size = prefs.getInt(Prefs.SIZE, 16);
        int opacity = prefs.getInt(Prefs.OPACITY, 80);

        int bgBase = Prefs.BG_COLORS[bgIdx];
        int alpha = Color.alpha(bgBase) == 0 ? 0 : Math.round(255 * opacity / 100f);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(40));
        bg.setColor((alpha << 24) | (bgBase & 0x00FFFFFF));
        if (alpha > 0) bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x66000000);
        root.setBackground(bg);

        boolean clear = alpha == 0;
        for (TextView tv : new TextView[]{fpsText, fpsLabel, tempText}) {
            if (clear) tv.setShadowLayer(dp(3), 0, dp(1), 0xFF000000);
            else tv.setShadowLayer(0, 0, 0, 0);
        }

        fpsText.setTextColor(accent);
        fpsLabel.setTextColor((accent & 0x00FFFFFF) | 0xB3000000);
        fpsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, size + 4);
        fpsLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, size - 4);
        tempText.setTextSize(TypedValue.COMPLEX_UNIT_SP, size - 2);

        int fpsVis = prefs.getBoolean(Prefs.SHOW_FPS, true) ? View.VISIBLE : View.GONE;
        fpsText.setVisibility(fpsVis);
        fpsLabel.setVisibility(fpsVis);
    }

    private static int clamp(int i, int n) { return i < 0 || i >= n ? 0 : i; }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (Prefs.X.equals(key) || Prefs.Y.equals(key)) return;
        main.post(this::applyStyle);
    }

    // ---------- notification ----------

    private Notification buildNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Overlay", NotificationManager.IMPORTANCE_MIN);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("FPS Overlay is running")
                .setContentText("Tap to change colors or stop it")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }
}
