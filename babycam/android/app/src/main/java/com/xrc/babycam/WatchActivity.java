package com.xrc.babycam;

import android.app.Activity;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.xrc.babycam.core.CamServer;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Live view on the phone: video, sound, night boost, light, switch camera, rotate, photo. */
public class WatchActivity extends Activity {
    private String base, pin, name;
    private SharedPreferences prefs;
    private final Handler handler = new Handler();

    private ImageView video;
    private TextView top;
    private LinearLayout bar;
    private TextView bSound, bNight, bLight, bCam, bRec, bMotion;

    private volatile boolean alive = true, soundOn;
    private volatile int rotation;
    private boolean night;
    private Bitmap current;
    private JSONObject status = new JSONObject();
    private String liveText = "Connecting…";
    private Thread videoThread, audioThread;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("babycam", MODE_PRIVATE);
        String host = getIntent().getStringExtra("host");
        int port = getIntent().getIntExtra("port", CamServer.HTTP_PORT);
        base = "http://" + host + ":" + port;
        pin = getIntent().getStringExtra("pin");
        name = getIntent().getStringExtra("name");
        rotation = prefs.getInt("rot", 0);
        night = prefs.getBoolean("viewNight", false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF000000);
            getWindow().setNavigationBarColor(Ui.BG);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);

        LinearLayout col = Ui.column(this);
        FrameLayout videoBox = new FrameLayout(this);
        video = new ImageView(this);
        video.setScaleType(ImageView.ScaleType.FIT_CENTER);
        videoBox.addView(video, new FrameLayout.LayoutParams(-1, -1));
        top = Ui.text(this, "", 13, 0xFFCFD3D8);
        top.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        top.setBackgroundColor(0x66000000);
        videoBox.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        col.addView(videoBox, new LinearLayout.LayoutParams(-1, 0, 1f));
        video.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = bar.getVisibility() != View.VISIBLE;
                bar.setVisibility(show ? View.VISIBLE : View.GONE);
                top.setVisibility(show ? View.VISIBLE : View.GONE);
            }
        });

        bar = Ui.column(this);
        bar.setBackgroundColor(Ui.BG);
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 10));
        LinearLayout r1 = Ui.row(this), r2 = Ui.row(this), r3 = Ui.row(this);
        bSound = button(r1, "🔊 Sound");
        bNight = button(r1, "🌙 Night");
        bLight = button(r1, "🔦 Light");
        bCam = button(r2, "📷 Switch");
        TextView bRot = button(r2, "↻ Rotate");
        TextView bPhoto = button(r2, "💾 Photo");
        bRec = button(r3, "⏺ Record");
        bMotion = button(r3, "☐ Motion rec");
        TextView bClips = button(r3, "🎞 Clips");
        bar.addView(r1);
        bar.addView(r2);
        bar.addView(r3);
        col.addView(bar);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        Ui.tap(bSound, new Runnable() {
            @Override
            public void run() {
                soundOn = !soundOn;
                if (soundOn) startAudio();
                refreshButtons();
            }
        });
        Ui.tap(bNight, new Runnable() {
            @Override
            public void run() {
                night = !night;
                prefs.edit().putBoolean("viewNight", night).apply();
                applyNightFilter();
                control("night=" + (night ? 1 : 0));
            }
        });
        Ui.tap(bLight, new Runnable() {
            @Override
            public void run() {
                control("torch=" + (status.optBoolean("torch") ? 0 : 1));
            }
        });
        Ui.tap(bCam, new Runnable() {
            @Override
            public void run() {
                int n = Math.max(1, status.optInt("cameras", 1));
                control("cam=" + (status.optInt("camera", 0) + 1) % n);
            }
        });
        Ui.tap(bRot, new Runnable() {
            @Override
            public void run() {
                rotation = (rotation + 90) % 360;
                prefs.edit().putInt("rot", rotation).apply();
            }
        });
        Ui.tap(bRec, new Runnable() {
            @Override
            public void run() {
                control("record=" + (status.optBoolean("manual") ? 0 : 1));
            }
        });
        Ui.tap(bMotion, new Runnable() {
            @Override
            public void run() {
                control("motion=" + (status.optBoolean("motion") ? 0 : 1));
            }
        });
        Ui.tap(bClips, new Runnable() {
            @Override
            public void run() {
                android.content.Intent i = new android.content.Intent(WatchActivity.this, ClipsActivity.class);
                i.putExtra("base", base);
                i.putExtra("pin", pin);
                startActivity(i);
            }
        });
        Ui.tap(bPhoto, new Runnable() {
            @Override
            public void run() {
                savePhoto();
            }
        });

        applyNightFilter();
        refreshButtons();
        startVideo();
        handler.post(statusTick);
    }

    @Override
    protected void onDestroy() {
        alive = false;
        soundOn = false;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private TextView button(LinearLayout row, String label) {
        TextView t = Ui.key(this, label);
        t.setTextSize(14);
        row.addView(t, Ui.weight(this, 1, 52));
        return t;
    }

    private void refreshButtons() {
        bSound.setTextColor(soundOn ? Ui.ACCENT : Ui.TEXT);
        bSound.setSelected(soundOn);
        bNight.setTextColor(night ? Ui.ACCENT : Ui.TEXT);
        bNight.setSelected(night);
        boolean torchOk = status.optBoolean("torchSupported");
        bLight.setAlpha(torchOk ? 1f : 0.35f);
        bLight.setEnabled(torchOk);
        boolean torch = status.optBoolean("torch");
        bLight.setTextColor(torch ? Ui.ACCENT : Ui.TEXT);
        bLight.setSelected(torch);
        boolean manual = status.optBoolean("manual");
        bRec.setText(manual ? "⏹ Stop rec" : "⏺ Record");
        bRec.setTextColor(manual ? 0xFFFF8A80 : Ui.TEXT);
        bRec.setSelected(manual);
        boolean mot = status.optBoolean("motion");
        bMotion.setText((mot ? "☑" : "☐") + " Motion rec");
        bMotion.setTextColor(mot ? Ui.ACCENT : Ui.TEXT);
        bMotion.setSelected(mot);
        boolean two = status.optInt("cameras", 1) > 1;
        bCam.setAlpha(two ? 1f : 0.35f);
        bCam.setEnabled(two);
    }

    /** Brighter, higher-contrast picture for a dark room (done on the phone). */
    private void applyNightFilter() {
        if (!night) {
            video.setColorFilter(null);
        } else {
            float s = 1.9f, c = 1.25f, t = (1f - c) * 128f + 12f;
            ColorMatrix m = new ColorMatrix();
            m.setSaturation(0.6f);
            ColorMatrix boost = new ColorMatrix(new float[]{
                    s * c, 0, 0, 0, t,
                    0, s * c, 0, 0, t,
                    0, 0, s * c, 0, t,
                    0, 0, 0, 1, 0});
            m.postConcat(boost);
            video.setColorFilter(new ColorMatrixColorFilter(m));
        }
        refreshButtons();
    }

    private void updateTop() {
        String bat = "";
        int b = status.optInt("battery", -1);
        if (b >= 0) bat = "   🔋 " + b + "%" + (status.optBoolean("charging") ? " ⚡" : "");
        String err = status.optString("error", "");
        String rec = status.optBoolean("recording") ? "⏺ REC   " : "";
        top.setText(rec + liveText + "   " + (name == null ? "" : name) + bat + (err.isEmpty() ? "" : "\n⚠ " + err));
    }

    // ---------------- Network ----------------

    private HttpURLConnection open(String path, int readTimeout) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(base + path).openConnection();
        h.setConnectTimeout(5000);
        h.setReadTimeout(readTimeout);
        h.setRequestProperty("Authorization", Net.auth(pin));
        return h;
    }

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            control(null);
            handler.postDelayed(this, 5000);
        }
    };

    /** Sends a setting change (or just reads status when q is null). */
    private void control(final String q) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    HttpURLConnection h = open(q == null ? "/status" : "/ctl?" + q, 8000);
                    InputStream in = h.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] b = new byte[4096];
                    int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                    h.disconnect();
                    final JSONObject j = new JSONObject(bo.toString("UTF-8"));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            status = j;
                            refreshButtons();
                            updateTop();
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    private void startVideo() {
        videoThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (alive) {
                    try {
                        readStream();
                    } catch (Exception e) {
                        live("● Reconnecting…");
                    }
                    if (!alive) break;
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        }, "babycam-video");
        videoThread.start();
    }

    private void live(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                liveText = text;
                updateTop();
            }
        });
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return sb.toString();
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 4096) throw new IOException("bad stream");
        }
        throw new IOException("stream ended");
    }

    /** Reads the MJPEG stream: --boundary, headers, JPEG bytes, repeat. */
    private void readStream() throws IOException {
        HttpURLConnection h = open("/stream", 10000);
        if (h.getResponseCode() == 401) {
            live("● Wrong PIN — go back and enter it again");
            alive = false;
            return;
        }
        InputStream in = new BufferedInputStream(h.getInputStream(), 64 * 1024);
        live("● Live");
        try {
            while (alive) {
                String l = line(in);
                if (!l.startsWith("--")) continue;
                int len = -1;
                while (!(l = line(in)).isEmpty()) {
                    if (l.toLowerCase().startsWith("content-length:")) len = Integer.parseInt(l.substring(15).trim());
                }
                if (len <= 0 || len > 8 * 1024 * 1024) continue;
                byte[] jpg = new byte[len];
                int off = 0;
                while (off < len) {
                    int n = in.read(jpg, off, len - off);
                    if (n < 0) throw new IOException("stream ended");
                    off += n;
                }
                Bitmap bmp = BitmapFactory.decodeByteArray(jpg, 0, len);
                if (bmp == null) continue;
                int rot = rotation;
                if (rot != 0) {
                    Matrix m = new Matrix();
                    m.postRotate(rot);
                    Bitmap r = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                    if (r != bmp) bmp.recycle();
                    bmp = r;
                }
                final Bitmap show = bmp;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!alive) {
                            show.recycle();
                            return;
                        }
                        Bitmap old = current;
                        current = show;
                        video.setImageBitmap(show);
                        if (old != null && old != show) old.recycle();
                    }
                });
            }
        } finally {
            h.disconnect();
        }
    }

    private void startAudio() {
        if (audioThread != null && audioThread.isAlive()) return;
        audioThread = new Thread(new Runnable() {
            @Override
            public void run() {
                int rate = CamServer.SAMPLE_RATE;
                int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                @SuppressWarnings("deprecation")
                AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate / 2), AudioTrack.MODE_STREAM);
                track.play();
                try {
                    while (soundOn && alive) {
                        HttpURLConnection h = null;
                        try {
                            h = open("/audio.pcm", 10000);
                            InputStream in = h.getInputStream();
                            byte[] buf = new byte[1600];
                            int carry = -1;
                            while (soundOn && alive) {
                                int n = in.read(buf, carry >= 0 ? 1 : 0, buf.length - 1);
                                if (n < 0) break;
                                if (carry >= 0) {
                                    buf[0] = (byte) carry;
                                    n++;
                                    carry = -1;
                                }
                                if ((n & 1) == 1) {
                                    carry = buf[n - 1] & 0xFF;
                                    n--;
                                }
                                // 2x louder (baby sounds are quiet), clipped
                                for (int i = 0; i < n; i += 2) {
                                    int s = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
                                    s *= 2;
                                    if (s > 32767) s = 32767;
                                    if (s < -32768) s = -32768;
                                    buf[i] = (byte) s;
                                    buf[i + 1] = (byte) (s >> 8);
                                }
                                track.write(buf, 0, n);
                            }
                        } catch (Exception e) {
                            try {
                                Thread.sleep(1500);
                            } catch (InterruptedException ignored) {
                            }
                        } finally {
                            if (h != null) h.disconnect();
                        }
                    }
                } finally {
                    track.stop();
                    track.release();
                }
            }
        }, "babycam-audio");
        audioThread.start();
    }

    // ---------------- Photo ----------------

    private void savePhoto() {
        final Bitmap b = current;
        if (b == null || b.isRecycled()) {
            Toast.makeText(this, "No picture yet", Toast.LENGTH_SHORT).show();
            return;
        }
        final Bitmap copy = b.copy(Bitmap.Config.ARGB_8888, false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String fileName = "baby-" + System.currentTimeMillis() + ".jpg";
                String msg;
                try {
                    OutputStream out;
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                        v.put("relative_path", "Pictures/Baby Cam");
                        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                        out = getContentResolver().openOutputStream(uri);
                        msg = "Saved to Pictures/Baby Cam";
                    } else {
                        File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
                        File f = new File(dir, fileName);
                        out = new FileOutputStream(f);
                        msg = "Saved: " + f.getAbsolutePath();
                    }
                    copy.compress(Bitmap.CompressFormat.JPEG, 92, out);
                    out.close();
                } catch (Exception e) {
                    msg = "Couldn't save: " + e.getMessage();
                }
                copy.recycle();
                final String m = msg;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(WatchActivity.this, m, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }
}
