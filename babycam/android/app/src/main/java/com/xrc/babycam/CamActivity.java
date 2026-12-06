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
 * While running: the screen stays black (camera runs in the background).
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
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        setContentView(root);
        buildDark();
        showSetup();
        if (CamService.instance != null) goDark();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
    }

    // ---------------- Setup screen ----------------

    private void showSetup() {
        dark = false;
        setBrightness(-1f);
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

        int cams = Camera.getNumberOfCameras();
        if (cams > 1) {
            final int cur = prefs.getInt("camera", 0);
            TextView camBtn = option(col, "Camera", cameraName(cur));
            Ui.tap(camBtn, new Runnable() {
                @Override
                public void run() {
                    prefs.edit().putInt("camera", (cur + 1) % Camera.getNumberOfCameras()).apply();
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
                showSetup();
            }
        });
        final boolean auto = prefs.getBoolean("autostart", true);
        TextView aBtn = option(col, "Auto start", auto ? "On — starts when the tablet turns on" : "Off");
        Ui.tap(aBtn, new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("autostart", !auto).apply();
                showSetup();
            }
        });
        final boolean mot = prefs.getBoolean("motionRec", false);
        TextView mBtn = option(col, "Motion rec", (mot ? "☑ On" : "☐ Off") + " — record when something moves");
        Ui.tap(mBtn, new Runnable() {
            @Override
            public void run() {
                prefs.edit().putBoolean("motionRec", !mot).apply();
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
                    showSetup();
                }
            });
        }
        TextView newPin = option(col, "PIN", "Make a new PIN");
        Ui.tap(newPin, new Runnable() {
            @Override
            public void run() {
                prefs.edit().remove("pin").apply();
                CamService.pin(CamActivity.this);
                showSetup();
            }
        });

        boolean running = CamService.instance != null;
        TextView start = Ui.key(this, running ? "Back to dark screen" : "Start baby cam");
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
                    CamService.instance.reloadSettings();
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
                goDark();
            }
        }, 600);
    }

    // ---------------- Dark screen ----------------

    private void buildDark() {
        darkView = new FrameLayout(this);
        darkView.setBackgroundColor(0xFF000000);
        darkStatus = Ui.text(this, "", 12, 0xFF2E3238);
        darkStatus.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        sl.bottomMargin = Ui.dp(this, 24);
        darkView.addView(darkStatus, sl);

        darkControls = Ui.column(this);
        darkControls.setGravity(Gravity.CENTER);
        darkControls.setVisibility(View.GONE);
        TextView settings = Ui.key(this, "Settings / Stop");
        darkControls.addView(settings, new LinearLayout.LayoutParams(Ui.dp(this, 240), Ui.dp(this, 60)));
        TextView hint = Ui.text(this, "The camera keeps running while the screen is dark.\nYou can also press the power button.", 13, Ui.DIM);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, Ui.dp(this, 14), 0, 0);
        darkControls.addView(hint);
        darkView.addView(darkControls, new FrameLayout.LayoutParams(-1, -1));
        Ui.tap(settings, new Runnable() {
            @Override
            public void run() {
                showSetup();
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

    private void goDark() {
        dark = true;
        if (setupView != null) {
            root.removeView(setupView);
            setupView = null;
        }
        darkView.setVisibility(View.VISIBLE);
        darkControls.setVisibility(View.GONE);
        setBrightness(0.01f);
        hideBars();
        updateDarkStatus();
    }

    /** Tap on the black screen: show controls for a few seconds. */
    private void wake() {
        setBrightness(-1f);
        darkControls.setVisibility(View.VISIBLE);
        handler.removeCallbacks(backToDark);
        handler.postDelayed(backToDark, 8000);
    }

    private final Runnable backToDark = new Runnable() {
        @Override
        public void run() {
            if (dark) goDark();
        }
    };

    private void updateDarkStatus() {
        handler.removeCallbacks(statusTick);
        if (!dark) return;
        CamService s = CamService.instance;
        String st;
        if (s == null) {
            st = "Starting…";
        } else {
            int v = s.viewerCount();
            st = (s.recorder.isRecording() ? "⏺ REC   " : "") + "● Live   " + Net.ip(this) + ":" + CamServer.HTTP_PORT + "   PIN " + CamService.pin(this)
                    + (v > 0 ? "   " + v + " watching" : "")
                    + (CamService.lastError != null ? "\n" + CamService.lastError : "");
        }
        darkStatus.setText(st + "\ntap to show controls");
        handler.postDelayed(statusTick, 2000);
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
            wake();
        } else if (CamService.instance != null) {
            goDark();
        } else {
            super.onBackPressed();
        }
    }
}
