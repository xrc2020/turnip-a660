package com.xrc.babycam;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/** List of recordings saved on the tablet: play, save to phone, delete. */
public class ClipsActivity extends Activity {
    private String base, pin;
    private LinearLayout list;
    private TextView info;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        base = getIntent().getStringExtra("base");
        pin = getIntent().getStringExtra("pin");
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(Ui.BG);
            getWindow().setNavigationBarColor(Ui.BG);
        }
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout col = Ui.column(this);
        int p = Ui.dp(this, 18);
        col.setPadding(p, Ui.dp(this, 32), p, p);
        sv.addView(col);
        TextView title = Ui.text(this, "Recordings", 26, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        info = Ui.text(this, "Saved on the tablet. Tap to play · long-press for more.", 13, Ui.DIM);
        info.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 14));
        col.addView(info);
        list = Ui.column(this);
        col.addView(list);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private HttpURLConnection open(String path) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(base + path).openConnection();
        h.setConnectTimeout(5000);
        h.setReadTimeout(15000);
        h.setRequestProperty("Authorization", Net.auth(pin));
        return h;
    }

    private void load() {
        list.removeAllViews();
        list.addView(Ui.text(this, "Loading…", 15, Ui.DIM));
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    HttpURLConnection h = open("/clips");
                    InputStream in = h.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    h.disconnect();
                    final JSONObject j = new JSONObject(bo.toString("UTF-8"));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            show(j);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            list.removeAllViews();
                            list.addView(Ui.text(ClipsActivity.this, "Couldn't load: " + e.getMessage(), 15, Ui.RED));
                        }
                    });
                }
            }
        }).start();
    }

    static String nice(String n) {
        // 2026-12-06_20-55-36_motion.avi -> 12/06 20:55 · motion
        try {
            String d = n.substring(5, 7) + "/" + n.substring(8, 10) + "  " + n.substring(11, 13) + ":" + n.substring(14, 16);
            return d + (n.contains("_motion") ? "  · motion" : "");
        } catch (Exception e) {
            return n;
        }
    }

    private void show(JSONObject j) {
        list.removeAllViews();
        JSONArray a = j.optJSONArray("clips");
        if (a == null || a.length() == 0) {
            list.addView(Ui.text(this, "No recordings yet.", 15, Ui.DIM));
        }
        for (int i = 0; a != null && i < a.length(); i++) {
            final JSONObject c = a.optJSONObject(i);
            final String name = c.optString("name");
            long secs = c.optLong("seconds");
            String sub = (secs / 60) + ":" + String.format("%02d", secs % 60) + "  ·  "
                    + String.format("%.1f MB", c.optLong("size") / 1048576.0)
                    + (c.optBoolean("recording") ? "  ·  recording now" : "");
            TextView t = Ui.key(this, (c.optBoolean("motion") ? "🏃 " : "⏺ ") + nice(name) + "\n" + sub);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setTypeface(Typeface.DEFAULT);
            t.setTextSize(15);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, Ui.dp(this, 8));
            list.addView(t, lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent i = new Intent(ClipsActivity.this, PlayerActivity.class);
                    i.putExtra("url", base + "/clip/" + enc(name));
                    i.putExtra("pin", pin);
                    i.putExtra("title", nice(name));
                    startActivity(i);
                }
            });
            final boolean live = c.optBoolean("recording");
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    menu(name, live);
                    return true;
                }
            });
        }
        long free = j.optLong("free");
        TextView f = Ui.text(this, String.format("Free space on tablet: %.1f GB", free / 1073741824.0), 13, Ui.DIM);
        f.setPadding(0, Ui.dp(this, 8), 0, 0);
        list.addView(f);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }

    private void menu(final String name, boolean live) {
        String[] items = live ? new String[]{"Save to phone"} : new String[]{"Save to phone", "Delete"};
        new AlertDialog.Builder(this)
                .setTitle(nice(name))
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) save(name);
                        else delete(name);
                    }
                }).show();
    }

    private void delete(final String name) {
        new AlertDialog.Builder(this)
                .setTitle("Delete this clip?")
                .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    HttpURLConnection h = open("/delete?name=" + enc(name));
                                    h.getResponseCode();
                                    h.disconnect();
                                } catch (Exception ignored) {
                                }
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        load();
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Downloads the clip into the phone's Download/Baby Cam folder. */
    private void save(final String name) {
        Toast.makeText(this, "Saving…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String msg;
                try {
                    HttpURLConnection h = open("/clip/" + enc(name));
                    h.setReadTimeout(30000);
                    InputStream in = h.getInputStream();
                    OutputStream out;
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.MediaColumns.DISPLAY_NAME, "baby-" + name);
                        v.put(MediaStore.MediaColumns.MIME_TYPE, "video/x-msvideo");
                        v.put("relative_path", "Download/Baby Cam");
                        Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                        out = getContentResolver().openOutputStream(uri);
                        msg = "Saved to Download/Baby Cam (plays in VLC)";
                    } else {
                        File dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
                        File f = new File(dir, "baby-" + name);
                        out = new FileOutputStream(f);
                        msg = "Saved: " + f.getAbsolutePath();
                    }
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.close();
                    h.disconnect();
                } catch (Exception e) {
                    msg = "Couldn't save: " + e.getMessage();
                }
                final String m = msg;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(ClipsActivity.this, m, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }
}
