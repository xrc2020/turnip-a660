package com.xrc2020.fpsoverlay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Locale;

/**
 * Floating stats overlay.
 * Drag = move, tap = next color, long-press = lock / unlock.
 */
public class OverlayService extends Service implements SharedPreferences.OnSharedPreferenceChangeListener {

    static volatile boolean running;

    static final String ACTION_TOGGLE_HIDE = "toggle_hide";
    static final String ACTION_RESET = "reset_stats";
    static final String ACTION_STOP = "stop";
    private static final String CHANNEL = "overlay";

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private SharedPreferences prefs;

    private LinearLayout root, fpsBox;
    private View dot;
    private TextView fpsText, fpsLabel, minAvgText, cpuText, gpuText, batText, ramText, pingText;

    private HandlerThread worker, pinger;
    private Handler workHandler, pingHandler;
    private final Handler main = new Handler(Looper.getMainLooper());
    private StatsReader reader;

    private StatsReader.Stats last = new StatsReader.Stats();
    private volatile int pingMs = -2;   // -2 = not measured yet, -1 = offline
    private float fit = 1f;          // text scale used to keep the overlay on screen
    private int minFps = Integer.MAX_VALUE;
    private long fpsSum, fpsCount;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        prefs = Prefs.get(this);
        startForeground(1, buildNotification());

        prefs.registerOnSharedPreferenceChangeListener(this);
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        buildView();
        applyStyle();

        reader = new StatsReader(this);
        worker = new HandlerThread("stats");
        worker.start();
        workHandler = new Handler(worker.getLooper());
        workHandler.post(poll);

        pinger = new HandlerThread("ping");
        pinger.start();
        pingHandler = new Handler(pinger.getLooper());
        pingHandler.post(ping);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent == null ? null : intent.getAction();
        if (ACTION_TOGGLE_HIDE.equals(a)) {
            prefs.edit().putBoolean(Prefs.HIDDEN, !Prefs.on(prefs, Prefs.HIDDEN)).apply();
        } else if (ACTION_RESET.equals(a)) {
            resetFpsStats();
            render();
        } else if (ACTION_STOP.equals(a)) {
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (workHandler != null) workHandler.removeCallbacksAndMessages(null);
        if (pingHandler != null) pingHandler.removeCallbacksAndMessages(null);
        if (worker != null) worker.quitSafely();
        if (pinger != null) pinger.quitSafely();
        if (root != null) {
            try { wm.removeView(root); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }

    // ---------- background work ----------

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            final StatsReader.Stats s = reader.read();
            main.post(() -> {
                last = s;
                if (s.fps > 0) {
                    minFps = Math.min(minFps, s.fps);
                    fpsSum += s.fps;
                    fpsCount++;
                }
                render();
            });
            workHandler.postDelayed(this, 1000);
        }
    };

    /** Internet delay: time to open a TCP connection to Cloudflare (fallback Google DNS). */
    private final Runnable ping = new Runnable() {
        @Override public void run() {
            if (Prefs.on(prefs, Prefs.SHOW_PING) && !Prefs.on(prefs, Prefs.HIDDEN)) {
                int ms = connectTime("1.1.1.1", 443);
                if (ms < 0) ms = connectTime("8.8.8.8", 53);
                pingMs = ms;
            }
            pingHandler.postDelayed(this, 2000);
        }
    };

    private static int connectTime(String ip, int port) {
        try (Socket s = new Socket()) {
            long t0 = System.nanoTime();
            s.connect(new InetSocketAddress(ip, port), 1500);
            return (int) ((System.nanoTime() - t0) / 1_000_000L);
        } catch (Exception e) {
            return -1;
        }
    }

    private void resetFpsStats() {
        minFps = Integer.MAX_VALUE;
        fpsSum = 0;
        fpsCount = 0;
    }

    // ---------- drawing values ----------

    private void render() {
        if (root == null) return;
        StatsReader.Stats s = last;
        int accent = accent();

        // FPS
        boolean showFps = Prefs.on(prefs, Prefs.SHOW_FPS);
        fpsBox.setVisibility(showFps ? View.VISIBLE : View.GONE);
        if (s.fpsAllowed && s.fps >= 0) {
            fpsText.setText(String.valueOf(s.fps));
            fpsText.setTextColor(Prefs.on(prefs, Prefs.FPS_COLORS) ? fpsColor(s.fps, accent) : accent);
        } else {
            fpsText.setText("--");
            fpsText.setTextColor(accent);
        }

        // Min / average FPS
        if (Prefs.on(prefs, Prefs.SHOW_MINAVG) && s.fpsAllowed && fpsCount > 0) {
            minAvgText.setText(String.format(Locale.US, "MIN %d  AVG %d", minFps, Math.round((double) fpsSum / fpsCount)));
            minAvgText.setVisibility(View.VISIBLE);
        } else {
            minAvgText.setVisibility(View.GONE);
        }

        // Temperatures
        setTemp(cpuText, "CPU", s.cpu, Prefs.SHOW_CPU);
        setTemp(gpuText, "GPU", s.gpu, Prefs.SHOW_GPU);

        // Battery temp + percent
        StringBuilder b = new StringBuilder();
        boolean showBatTemp = Prefs.on(prefs, Prefs.SHOW_BAT) && !Float.isNaN(s.battery);
        boolean showBatPct = Prefs.on(prefs, Prefs.SHOW_BATPCT) && s.batteryPct >= 0;
        if (showBatTemp || showBatPct) {
            b.append("BAT");
            if (showBatPct) b.append(' ').append(s.batteryPct).append('%');
            if (showBatTemp) b.append(' ').append(temp(s.battery));
        }
        batText.setText(b);
        batText.setVisibility(b.length() > 0 ? View.VISIBLE : View.GONE);

        // RAM
        if (Prefs.on(prefs, Prefs.SHOW_RAM) && !Float.isNaN(s.ramUsedGb)) {
            ramText.setText(String.format(Locale.US, "RAM %.1f/%.0fG", s.ramUsedGb, s.ramTotalGb));
            ramText.setVisibility(View.VISIBLE);
        } else {
            ramText.setVisibility(View.GONE);
        }

        // Ping
        if (Prefs.on(prefs, Prefs.SHOW_PING)) {
            int p = pingMs;
            if (p == -2) { pingText.setText("PING …"); pingText.setTextColor(0xE6FFFFFF); }
            else if (p < 0) { pingText.setText("PING offline"); pingText.setTextColor(Prefs.BAD); }
            else {
                pingText.setText("PING " + p + "ms");
                pingText.setTextColor(p < 80 ? Prefs.GOOD : p < 150 ? Prefs.WARN : Prefs.BAD);
            }
            pingText.setVisibility(View.VISIBLE);
        } else {
            pingText.setVisibility(View.GONE);
        }

        // Heat dot
        float hot = Float.NaN;
        for (float v : new float[]{s.cpu, s.gpu}) {
            if (!Float.isNaN(v) && (Float.isNaN(hot) || v > hot)) hot = v;
        }
        int c;
        if (!Float.isNaN(hot)) c = hot >= 75 ? Prefs.BAD : hot >= 55 ? Prefs.WARN : Prefs.GOOD;
        else if (!Float.isNaN(s.battery)) c = s.battery >= 45 ? Prefs.BAD : s.battery >= 40 ? Prefs.WARN : Prefs.GOOD;
        else c = 0xFF9E9E9E;
        ((GradientDrawable) dot.getBackground()).setColor(c);

        fixSpacing();
        autoFit();
    }

    // ---------- keep it on screen ----------

    private void setSizes(float f) {
        float size = prefs.getInt(Prefs.SIZE, 16);
        for (TextView tv : new TextView[]{minAvgText, cpuText, gpuText, batText, ramText, pingText}) {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, (size - 2) * f);
        }
        fpsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (size + 4) * f);
        fpsLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, (size - 4) * f);
        int d = Math.max(4, Math.round(8 * f));
        LinearLayout.LayoutParams dl = (LinearLayout.LayoutParams) dot.getLayoutParams();
        if (dl.width != dp(d)) {
            dl.width = dp(d); dl.height = dp(d);
            dot.setLayoutParams(dl);
        }
    }

    private int[] measure() {
        int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        root.measure(spec, spec);
        return new int[]{root.getMeasuredWidth(), root.getMeasuredHeight()};
    }

    /** Shrinks the text when the overlay would be wider/taller than the screen. */
    private void autoFit() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int availW = dm.widthPixels - dp(8);
        int availH = dm.heightPixels - dp(8);

        setSizes(1f);
        int[] m = measure();
        float target = 1f;
        for (int pass = 0; pass < 4; pass++) {
            float ratio = Math.min((float) availW / Math.max(1, m[0]), (float) availH / Math.max(1, m[1]));
            if (ratio >= 1f) break;
            target = Math.max(0.35f, target * ratio * 0.97f);
            setSizes(target);
            m = measure();
            if (target <= 0.35f) break;
        }
        // Shrink right away; only grow back when there is clear room (stops flicker).
        if (target < fit || target > fit + 0.06f) fit = target;
        setSizes(fit);
        m = measure();

        // Keep the whole overlay inside the screen.
        int maxX = Math.max(0, dm.widthPixels - m[0]);
        int maxY = Math.max(0, dm.heightPixels - m[1]);
        int nx = Math.max(0, Math.min(lp.x, maxX));
        int ny = Math.max(0, Math.min(lp.y, maxY));
        if (nx != lp.x || ny != lp.y) {
            lp.x = nx; lp.y = ny;
            try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        main.postDelayed(this::applyStyle, 300);   // phone rotated: refit
    }

    private void setTemp(TextView tv, String label, float v, String key) {
        if (Prefs.on(prefs, key) && !Float.isNaN(v)) {
            tv.setText(label + " " + temp(v));
            tv.setVisibility(View.VISIBLE);
        } else {
            tv.setVisibility(View.GONE);
        }
    }

    private String temp(float celsius) {
        if (Prefs.on(prefs, Prefs.FAHRENHEIT)) {
            return String.format(Locale.US, "%.0f°F", celsius * 9f / 5f + 32f);
        }
        return String.format(Locale.US, "%.0f°C", celsius);
    }

    private static int fpsColor(int fps, int accent) {
        if (fps <= 0) return accent;
        return fps >= 50 ? Prefs.GOOD : fps >= 30 ? Prefs.WARN : Prefs.BAD;
    }

    private int accent() {
        return Prefs.ACCENTS[clamp(prefs.getInt(Prefs.ACCENT, 0), Prefs.ACCENTS.length)];
    }

    // ---------- view ----------

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private TextView item() {
        TextView t = new TextView(this);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(0xE6FFFFFF);
        t.setSingleLine(true);
        root.addView(t, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private void buildView() {
        root = new LinearLayout(this);

        fpsBox = new LinearLayout(this);
        fpsBox.setOrientation(LinearLayout.HORIZONTAL);
        fpsBox.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(this);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0xFF9E9E9E);
        dot.setBackground(d);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(8);
        fpsBox.addView(dot, dotLp);
        fpsText = new TextView(this);
        fpsText.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        fpsText.setText("--");
        fpsBox.addView(fpsText);
        fpsLabel = new TextView(this);
        fpsLabel.setText(" FPS");
        fpsLabel.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        fpsBox.addView(fpsLabel);
        root.addView(fpsBox);

        minAvgText = item();
        cpuText = item();
        gpuText = item();
        batText = item();
        ramText = item();
        pingText = item();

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
            boolean moved, longPressed;
            final Runnable longPress = () -> {
                longPressed = true;
                boolean lock = !Prefs.on(prefs, Prefs.LOCKED);
                prefs.edit().putBoolean(Prefs.LOCKED, lock).apply();
                Toast.makeText(OverlayService.this,
                        lock ? "Overlay locked" : "Overlay unlocked", Toast.LENGTH_SHORT).show();
            };

            @Override public boolean onTouch(View v, MotionEvent e) {
                boolean locked = Prefs.on(prefs, Prefs.LOCKED);
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x; startY = lp.y;
                        downX = e.getRawX(); downY = e.getRawY();
                        moved = false;
                        longPressed = false;
                        main.postDelayed(longPress, 600);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                            moved = true;
                            main.removeCallbacks(longPress);
                        }
                        if (moved && !locked && !longPressed) {
                            lp.x = startX + (int) dx;
                            lp.y = startY + (int) dy;
                            try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        main.removeCallbacks(longPress);
                        if (longPressed || locked) return true;
                        if (moved) {
                            if (Prefs.on(prefs, Prefs.SNAP)) snapToEdge();
                            prefs.edit().putInt(Prefs.X, lp.x).putInt(Prefs.Y, lp.y).apply();
                        } else if (e.getAction() == MotionEvent.ACTION_UP) {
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

    /** Moves the overlay to the nearest left/right edge and keeps it on screen. */
    private void snapToEdge() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        int w = root.getWidth(), h = root.getHeight();
        int margin = dp(6);
        int center = lp.x + w / 2;
        lp.x = center < dm.widthPixels / 2 ? margin : Math.max(margin, dm.widthPixels - w - margin);
        lp.y = Math.max(0, Math.min(lp.y, dm.heightPixels - h));
        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
    }

    private void applyStyle() {
        int accent = accent();
        int bgIdx = clamp(prefs.getInt(Prefs.BG, 0), Prefs.BG_COLORS.length);
        int opacity = prefs.getInt(Prefs.OPACITY, 80);
        boolean vertical = Prefs.on(prefs, Prefs.VERTICAL);

        root.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        root.setGravity(vertical ? Gravity.START : Gravity.CENTER_VERTICAL);
        if (vertical) root.setPadding(dp(14), dp(10), dp(16), dp(10));
        else root.setPadding(dp(12), dp(6), dp(14), dp(6));

        int bgBase = Prefs.BG_COLORS[bgIdx];
        int alpha = Color.alpha(bgBase) == 0 ? 0 : Math.round(255 * opacity / 100f);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(vertical ? dp(18) : dp(40));
        bg.setColor((alpha << 24) | (bgBase & 0x00FFFFFF));
        if (alpha > 0) bg.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x66000000);
        root.setBackground(bg);

        boolean clear = alpha == 0;
        TextView[] all = {fpsText, fpsLabel, minAvgText, cpuText, gpuText, batText, ramText, pingText};
        for (TextView tv : all) {
            if (clear) tv.setShadowLayer(dp(3), 0, dp(1), 0xFF000000);
            else tv.setShadowLayer(0, 0, 0, 0);
        }
        fpsText.setTextColor(accent);
        fpsLabel.setTextColor((accent & 0x00FFFFFF) | 0xB3000000);
        fit = 1f;
        minAvgText.setTextColor((accent & 0x00FFFFFF) | 0xCC000000);

        root.setVisibility(Prefs.on(prefs, Prefs.HIDDEN) ? View.GONE : View.VISIBLE);
        render();
    }

    /** Gap between items: beside each other when horizontal, stacked when vertical. */
    private void fixSpacing() {
        boolean vertical = root.getOrientation() == LinearLayout.VERTICAL;
        boolean first = true;
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v.getVisibility() != View.VISIBLE) continue;
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
            int l = (!vertical && !first) ? dp(10) : 0;
            int t = (vertical && !first) ? dp(2) : 0;
            if (p.leftMargin != l || p.topMargin != t) {
                p.leftMargin = l;
                p.topMargin = t;
                v.setLayoutParams(p);
            }
            first = false;
        }
    }

    private static int clamp(int i, int n) { return i < 0 || i >= n ? 0 : i; }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (Prefs.X.equals(key) || Prefs.Y.equals(key) || Prefs.LOCKED.equals(key)) return;
        if (Prefs.HIDDEN.equals(key)) {
            getSystemService(NotificationManager.class).notify(1, buildNotification());
        }
        if (Prefs.SHOW_PING.equals(key) && Prefs.on(prefs, Prefs.SHOW_PING)) pingMs = -2;
        main.post(this::applyStyle);
    }

    // ---------- notification ----------

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, OverlayService.class).setAction(a);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification buildNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Overlay", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);

        boolean hidden = Prefs.on(prefs, Prefs.HIDDEN);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle(hidden ? "FPS Overlay is hidden" : "FPS Overlay is running")
                .setContentText("Tap for settings")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, hidden ? "Show" : "Hide",
                        action(ACTION_TOGGLE_HIDE, 1)).build())
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Reset FPS stats",
                        action(ACTION_RESET, 2)).build())
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null, "Stop",
                        action(ACTION_STOP, 3)).build())
                .build();
    }
}
