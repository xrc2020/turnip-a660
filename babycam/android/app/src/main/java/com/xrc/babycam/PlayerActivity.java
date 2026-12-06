package com.xrc.babycam;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.xrc.babycam.core.AviReader;
import com.xrc.babycam.core.CamServer;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/** Plays a recording straight from the tablet (picture + sound). */
public class PlayerActivity extends Activity {
    private ImageView video;
    private TextView info, playBtn;
    private volatile boolean alive = true, paused;
    private Bitmap current;
    private int usPerFrame = 100000;
    private int frames;
    private String title;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF000000);
            getWindow().setNavigationBarColor(Ui.BG);
        }
        title = getIntent().getStringExtra("title");
        LinearLayout col = Ui.column(this);
        col.setBackgroundColor(0xFF000000);
        FrameLayout box = new FrameLayout(this);
        video = new ImageView(this);
        video.setScaleType(ImageView.ScaleType.FIT_CENTER);
        box.addView(video, new FrameLayout.LayoutParams(-1, -1));
        info = Ui.text(this, "Loading…", 13, 0xFFCFD3D8);
        info.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        info.setBackgroundColor(0x66000000);
        box.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        col.addView(box, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.BG);
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 10));
        playBtn = Ui.key(this, "⏸ Pause");
        TextView rot = Ui.key(this, "↻ Rotate");
        TextView close = Ui.key(this, "Close");
        bar.addView(playBtn, Ui.weight(this, 1, 52));
        bar.addView(rot, Ui.weight(this, 1, 52));
        bar.addView(close, Ui.weight(this, 1, 52));
        col.addView(bar);
        setContentView(col);

        Ui.tap(playBtn, new Runnable() {
            @Override
            public void run() {
                paused = !paused;
                playBtn.setText(paused ? "▶ Play" : "⏸ Pause");
            }
        });
        Ui.tap(rot, new Runnable() {
            @Override
            public void run() {
                android.content.SharedPreferences p = getSharedPreferences("babycam", MODE_PRIVATE);
                p.edit().putInt("rot", (p.getInt("rot", 0) + 90) % 360).apply();
            }
        });
        Ui.tap(close, new Runnable() {
            @Override
            public void run() {
                finish();
            }
        });

        final String url = getIntent().getStringExtra("url");
        final String pin = getIntent().getStringExtra("pin");
        new Thread(new Runnable() {
            @Override
            public void run() {
                play(url, pin);
            }
        }, "babycam-player").start();
    }

    @Override
    protected void onDestroy() {
        alive = false;
        super.onDestroy();
    }

    private void setInfo(final String s) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                info.setText(s);
            }
        });
    }

    private void play(String url, String pin) {
        int rate = CamServer.SAMPLE_RATE;
        int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        @SuppressWarnings("deprecation")
        final AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 4096), AudioTrack.MODE_STREAM);
        track.play();
        final long[] lastAudio = {0};
        final android.content.SharedPreferences prefs = getSharedPreferences("babycam", MODE_PRIVATE);
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(5000);
            h.setReadTimeout(20000);
            h.setRequestProperty("Authorization", Net.auth(pin));
            AviReader.read(new BufferedInputStream(h.getInputStream(), 128 * 1024), new AviReader.Sink() {
                @Override
                public void header(int us, int w, int hh) {
                    if (us > 1000) usPerFrame = us;
                }

                private void waitIfPaused() {
                    while (paused && alive) SystemClock.sleep(100);
                }

                @Override
                public void video(byte[] jpeg) {
                    waitIfPaused();
                    Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                    if (bmp != null) {
                        int r = prefs.getInt("rot", 0);
                        if (r != 0) {
                            Matrix m = new Matrix();
                            m.postRotate(r);
                            Bitmap rb = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
                            if (rb != bmp) bmp.recycle();
                            bmp = rb;
                        }
                        final Bitmap show = bmp;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                Bitmap old = current;
                                current = show;
                                video.setImageBitmap(show);
                                if (old != null && old != show) old.recycle();
                            }
                        });
                    }
                    frames++;
                    long secs = (long) frames * usPerFrame / 1000000L;
                    setInfo("▶ " + (title == null ? "" : title) + "   " + secs / 60 + ":" + String.format("%02d", secs % 60));
                    // No sound in this part of the clip: keep time with a sleep instead.
                    if (SystemClock.uptimeMillis() - lastAudio[0] > 500) SystemClock.sleep(usPerFrame / 1000);
                }

                @Override
                public void audio(byte[] pcm, int len) {
                    waitIfPaused();
                    track.write(pcm, 0, len & ~1); // blocks at real-time speed = keeps the clip in time
                    lastAudio[0] = SystemClock.uptimeMillis();
                }

                @Override
                public boolean stopped() {
                    return !alive;
                }
            });
            if (alive) setInfo("■ End   " + (title == null ? "" : title));
        } catch (IOException e) {
            if (alive) setInfo("Couldn't play: " + e.getMessage());
        } finally {
            if (h != null) h.disconnect();
            track.stop();
            track.release();
        }
    }
}
