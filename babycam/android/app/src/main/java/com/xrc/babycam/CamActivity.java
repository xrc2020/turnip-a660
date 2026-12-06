package com.xrc.babycam;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xrc.babycam.core.CamServer;

import java.util.ArrayList;
import java.util.List;

/**
 * The tablet's screen. Before starting: shows address + PIN and settings.
 * While running: the camera works in the background; the tablet can be used normally.
 * Optional clock screen.
 */
public class CamActivity extends Activity {
    private static final String[] QUALITY = {"Low (saves Wi-Fi)", "Medium", "High"};

    private SharedPreferences prefs;
    private final Handler handler = new Handler();
    private FrameLayout root;
    private View setupView;
    private FrameLayout darkView;
    private TextView darkStatus;
    private LinearLayout darkControls;
    private boolean dark;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("babycam", MODE_PRIVATE);
        prefs.edit().putString("role", "camera").apply();
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        setContentView(root);
        buildDark();
        showSetup();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!dark) showSetup(); // refresh running status
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }

    // ---------------- Setup screen ----------------

    private void showSetup() {
        dark = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        handler.removeCallbacks(statusTick);
        setBrightness(-1f);
        getWindow().getDecorView().setSystemUiVisibility(0);
        if (setupView != null) root.removeView(setupView);
        darkView.setVisibility(View.GONE);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout col = Ui.column(this);
        int p = Ui.dp(this, 22);
        col.setPadding(p, Ui.dp(this, 32), p, p);
        sv.addView(col);

        TextView title = Ui.text(this, "Baby Cam", 30, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        col.addView(Ui.text(this, "This tablet is the camera. Put it near the baby and keep it plugged in.", 15, Ui.DIM));

        LinearLayout card = Ui.column(this);
        card.setBackgroundDrawable(Ui.rounded(this, Ui.CARD, 16));
        card.setPadding(p, p, p, p);
        card.addView(Ui.text(this, "On your phone, open the app (Viewer) or Chrome:", 14, Ui.DIM));
        TextView addr = Ui.text(this, "http://" + Net.ip(this) + ":" + CamServer.HTTP_PORT, 22, Ui.ACCENT);
        addr.setTypeface(Typeface.DEFAULT_BOLD);
        addr.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 12));
        card.addView(addr);
        card.addView(Ui.text(this, "PIN (password)", 14, Ui.DIM));
        TextView pin = Ui.text(this, CamService.pin(this), 40, Ui.TEXT);
        pin.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(pin);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
        cl.setMargins(0, Ui.dp(this, 18), 0, Ui.dp(this, 10));
        col.addView(card, cl);

        if (CamService.instance != null) {
            TextView run = Ui.text(this, "● Running in the background\nYou can press Home and use the tablet normally (clock, YouTube…). "
                    + "The camera keeps working.", 15, Ui.GREEN);
            run.setPadding(Ui.dp(this, 4), 0, 0, Ui.dp(this, 10));
            col.addView(run);
        }

        int cams = Camera.getNumberOfCameras();
        if (cams > 1) {
            final int cur = prefs.getInt("camera", 0);
            TextView camBtn = option(col, "Camera", cameraName(cur));
            Ui.tap(camBtn, new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putInt("camera", (cur + 1) % Camera.getNumberOfCameras()).apply();
                    reload();
                    showSetup();
                }
            });
        }
        final int q = prefs.getInt("quality", 1);
        TextView qBtn = option(col, "Picture", QUALITY[q]);
        Ui.tap(qBtn, new Runnable() {
            @Override
            public void run() {
                prefs.edit().putInt("quality", (q + 1) % QUALITY.length).apply();
                reload();
                showSetup();
            }
        });
        final boolean auto = prefs.getBoolean("autostart", true);
        TextView aBtn = option(col, "Auto start", auto ? "On — starts when the tablet turns on" : "Off");
        Ui.tap(aBtn, new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("autostart", !auto).apply();
                reload();
                showSetup();
            }
        });
        final boolean mot = prefs.getBoolean("motionRec", false);
        TextView mBtn = option(col, "Motion rec", (mot ? "☑ On" : "☐ Off") + " — record when something moves");
        Ui.tap(mBtn, new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("motionRec", !mot).apply();
                reload();
                showSetup();
            }
        });
        if (mot) {
            final int sens = prefs.getInt("sens", 1);
            final String[] names = {"Low (only big movement)", "Medium", "High (small movement)"};
            TextView sBtn = option(col, "Sensitivity", names[sens]);
            Ui.tap(sBtn, new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putInt("sens", (sens + 1) % 3).apply();
                    reload();
                    showSetup();
                }
            });
        }
        final boolean hideN = prefs.getBoolean("hideNotif", false);
        TextView nBtn = option(col, "Notification", CamService.canHideNotification()
                ? (hideN ? "Hidden" : "Shown")
                : "Hide… (opens Android settings)");
        Ui.tap(nBtn, new Runnable() {
            @Override
            public void run() {
                if (CamService.canHideNotification()) {
                    prefs.edit().putBoolean("hideNotif", !hideN).apply();
                    if (CamService.instance != null) CamService.instance.applyNotification();
                    showSetup();
                } else {
                    openNotificationSettings();
                }
            }
        });
        TextView newPin = option(col, "PIN", "Make a new PIN");
        Ui.tap(newPin, new Runnable() {
            @Override
            public void run() {
                prefs.edit().remove("pin").apply();
                CamService.pin(CamActivity.this);
                reload();
                showSetup();
            }
        });

        boolean running = CamService.instance != null;
        TextView start = Ui.key(this, running ? "🕒 Show clock screen" : "Start baby cam");
        start.setTextSize(20);
        start.setTextColor(Ui.BG);
        start.setBackgroundDrawable(Ui.rounded(this, Ui.ACCENT, 14));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 66));
        sl.setMargins(0, Ui.dp(this, 18), 0, 0);
        col.addView(start, sl);
        Ui.tap(start, new Runnable() {
            @Override
            public void run() {
                if (CamService.instance != null) {
                    goDark();
                } else if (askPermissions()) {
                    startCam();
                }
            }
        });

        if (running) {
            TextView stop = Ui.key(this, "Stop baby cam");
            stop.setTextColor(Ui.RED);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 54));
            tl.setMargins(0, Ui.dp(this, 10), 0, 0);
            col.addView(stop, tl);
            Ui.tap(stop, new Runnable() {
                @Override
                public void run() {
                    CamService.scheduleWatchdog(CamActivity.this, false);
                    stopService(new Intent(CamActivity.this, CamService.class));
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            showSetup();
                        }
                    }, 400);
                }
            });
        }

        TextView viewer = Ui.text(this, "Use this device as a Viewer instead ›", 14, Ui.DIM);
        viewer.setPadding(0, Ui.dp(this, 22), 0, 0);
        viewer.setGravity(Gravity.CENTER);
        col.addView(viewer, new LinearLayout.LayoutParams(-1, -2));
        viewer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CamService.scheduleWatchdog(CamActivity.this, false);
                stopService(new Intent(CamActivity.this, CamService.class));
                prefs.edit().putString("role", "viewer").apply();
                startActivity(new Intent(CamActivity.this, FindActivity.class));
                finish();
            }
        });

        setupView = sv;
        root.addView(sv, 0, new FrameLayout.LayoutParams(-1, -1));
    }

    private String cameraName(int id) {
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(id, info);
            return info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT ? "Front camera" : "Back camera";
        } catch (Exception e) {
            return "Camera " + (id + 1);
        }
    }

    private TextView option(LinearLayout col, String label, String value) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.text(this, label, 15, Ui.DIM), new LinearLayout.LayoutParams(Ui.dp(this, 100), -2));
        TextView v = Ui.key(this, value);
        v.setTextSize(15);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        row.addView(v, Ui.weight(this, 1, 52));
        col.addView(row);
        return v;
    }

    // ---------------- Start / permissions ----------------

    private boolean askPermissions() {
        if (Build.VERSION.SDK_INT < 23) return true;
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.POST_NOTIFICATIONS");
        }
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[0]), 1);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        for (int i = 0; i < perms.length; i++) {
            if (perms[i].equals(Manifest.permission.CAMERA) && res[i] != PackageManager.PERMISSION_GRANTED) {
                android.widget.Toast.makeText(this, "The camera permission is needed", android.widget.Toast.LENGTH_LONG).show();
                return;
            }
        }
        startCam();
    }

    private void startCam() {
        Intent i = new Intent(this, CamService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                showSetup();
                android.widget.Toast.makeText(CamActivity.this,
                        "Baby cam is running. You can press Home now.", android.widget.Toast.LENGTH_LONG).show();
            }
        }, 800);
    }

    /** Applies changed settings to the running camera. */
    private void reload() {
        if (CamService.instance != null) CamService.instance.reloadSettings();
    }

    private void openNotificationSettings() {
        android.widget.Toast.makeText(this, "Turn OFF \"Baby cam\" here. The camera keeps running.",
                android.widget.Toast.LENGTH_LONG).show();
        try {
            Intent i = new Intent("android.settings.CHANNEL_NOTIFICATION_SETTINGS");
            i.putExtra("android.provider.extra.APP_PACKAGE", getPackageName());
            i.putExtra("android.provider.extra.CHANNEL_ID", "cam");
            startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent("android.settings.APP_NOTIFICATION_SETTINGS");
                i.putExtra("android.provider.extra.APP_PACKAGE", getPackageName());
                startActivity(i);
            } catch (Exception ignored) {
            }
        }
    }

    // ---------------- Clock screen (optional) ----------------

    private TextView clockTime, clockDate;
    private boolean dim;

    private void buildDark() {
        darkView = new FrameLayout(this);
        darkView.setBackgroundColor(0xFF000000);

        LinearLayout center = Ui.column(this);
        center.setGravity(Gravity.CENTER);
        clockTime = Ui.text(this, "", 96, 0xFFE6E8EB);
        clockTime.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockTime.setGravity(Gravity.CENTER);
        clockDate = Ui.text(this, "", 22, Ui.DIM);
        clockDate.setGravity(Gravity.CENTER);
        center.addView(clockTime);
        center.addView(clockDate);
        darkView.addView(center, new FrameLayout.LayoutParams(-1, -1));

        darkStatus = Ui.text(this, "", 12, 0xFF5A6068);
        darkStatus.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        sl.bottomMargin = Ui.dp(this, 20);
        darkView.addView(darkStatus, sl);

        darkControls = Ui.row(this);
        darkControls.setGravity(Gravity.CENTER);
        darkControls.setVisibility(View.GONE);
        TextView settings = Ui.key(this, "Settings");
        TextView dimBtn = Ui.key(this, "Dim / bright");
        darkControls.addView(settings, new LinearLayout.LayoutParams(Ui.dp(this, 160), Ui.dp(this, 56)));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(Ui.dp(this, 160), Ui.dp(this, 56));
        dl.leftMargin = Ui.dp(this, 12);
        darkControls.addView(dimBtn, dl);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        cl.topMargin = Ui.dp(this, 40);
        darkView.addView(darkControls, cl);
        Ui.tap(settings, new Runnable() {
            @Override
            public void run() {
                showSetup();
            }
        });
        Ui.tap(dimBtn, new Runnable() {
            @Override
            public void run() {
                dim = !dim;
                prefs.edit().putBoolean("clockDim", dim).apply();
                applyDim();
            }
        });

        darkView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                wake();
            }
        });
        darkView.setVisibility(View.GONE);
        root.addView(darkView, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Big clock that keeps the screen on. The camera runs either way. */
    private void goDark() {
        dark = true;
        if (setupView != null) {
            root.removeView(setupView);
            setupView = null;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        darkView.setVisibility(View.VISIBLE);
        darkControls.setVisibility(View.GONE);
        dim = prefs.getBoolean("clockDim", true);
        applyDim();
        hideBars();
        updateDarkStatus();
    }

    private void applyDim() {
        setBrightness(dim ? 0.05f : -1f);
        clockTime.setTextColor(dim ? 0xFF8A9099 : 0xFFE6E8EB);
    }

    /** Tap the clock: show buttons for a few seconds. */
    private void wake() {
        darkControls.setVisibility(View.VISIBLE);
        handler.removeCallbacks(backToDark);
        handler.postDelayed(backToDark, 6000);
    }

    private final Runnable backToDark = new Runnable() {
        @Override
        public void run() {
            if (dark) darkControls.setVisibility(View.GONE);
        }
    };

    private void updateDarkStatus() {
        handler.removeCallbacks(statusTick);
        if (!dark) return;
        java.util.Date now = new java.util.Date();
        clockTime.setText(android.text.format.DateFormat.getTimeFormat(this).format(now));
        clockDate.setText(new java.text.SimpleDateFormat("EEEE, MMMM d", java.util.Locale.getDefault()).format(now));
        CamService s = CamService.instance;
        String st;
        if (s == null) {
            st = "Baby cam is off";
        } else {
            int v = s.viewerCount();
            st = (s.recorder.isRecording() ? "⏺ REC   " : "") + "● Baby cam on"
                    + (v > 0 ? "   ·   " + v + " watching" : "")
                    + (CamService.lastError != null ? "\n" + CamService.lastError : "");
        }
        darkStatus.setText(st);
        handler.postDelayed(statusTick, 1000);
    }

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            updateDarkStatus();
        }
    };

    private void setBrightness(float v) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = v < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : v;
        getWindow().setAttributes(lp);
    }

    private void hideBars() {
        int flags = View.SYSTEM_UI_FLAG_LOW_PROFILE | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN;
        if (Build.VERSION.SDK_INT >= 19) flags |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    @Override
    public void onBackPressed() {
        if (dark) {
            showSetup();
        } else {
            super.onBackPressed(); // leaves the app; the camera keeps running
        }
    }
}
