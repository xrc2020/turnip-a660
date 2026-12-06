package com.xrc.babycam;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.YuvImage;
import android.hardware.Camera;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import com.xrc.babycam.core.CamServer;
import com.xrc.babycam.core.Motion;
import com.xrc.babycam.core.Recorder;
import com.xrc.babycam.core.WebPage;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Runs on the tablet in the background: camera (no preview on screen),
 * microphone, and the little web server your phone connects to.
 */
public class CamService extends Service implements CamServer.Backend {
    static volatile CamService instance;
    static volatile String lastError;

    private static final int[][] SIZES = {{320, 240}, {640, 480}, {1280, 720}};
    private static final int[] JPEG_Q = {60, 70, 80};
    private static final int[] FPS = {8, 12, 15};

    private CamServer server;
    Recorder recorder;
    private final Motion motion = new Motion();
    private long lastMotionCheck;
    private SharedPreferences prefs;

    private HandlerThread camThread;
    private Handler cam;
    private Camera camera;
    private SurfaceTexture texture;
    private int width, height;
    private volatile int cameraId, quality;
    private volatile boolean night, torch, torchSupported;
    private volatile int viewers;
    private volatile boolean encoding;
    private long lastEncode;
    private final ExecutorService encoder = Executors.newSingleThreadExecutor();

    private Thread audioThread;
    private volatile int listeners;

    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifiLock;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences("babycam", MODE_PRIVATE);
        cameraId = prefs.getInt("camera", 0);
        quality = prefs.getInt("quality", 1);
        night = prefs.getBoolean("night", false);
        if (cameraId >= Camera.getNumberOfCameras()) cameraId = 0;

        applyNotification();
        scheduleWatchdog(this, true);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "babycam:run");
        wake.acquire();
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        //noinspection deprecation
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "babycam:wifi");
        wifiLock.acquire();

        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        recorder = new Recorder(new File(base, "clips"), 4L * 1024 * 1024 * 1024, 300L * 1024 * 1024, CamServer.SAMPLE_RATE);
        recorder.setFps(FPS[quality]);
        recorder.setMotionArmed(prefs.getBoolean("motionRec", false));
        motion.sensitivity = prefs.getInt("sens", 1);

        camThread = new HandlerThread("babycam-camera");
        camThread.start();
        cam = new Handler(camThread.getLooper());

        server = new CamServer(this, WebPage.HTML, pin(this), deviceName());
        try {
            server.start();
            lastError = null;
        } catch (Exception e) {
            lastError = "Server: " + e.getMessage();
        }

        openCamera();
        cam.postDelayed(ticker, 1000);
    }

    /** Once a second: lets the recorder end motion clips, keeps the mic on while recording. */
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            recorder.tick();
            if (recorder.isRecording()) startAudio();
            cam.postDelayed(this, 1000);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY; // Android restarts it if it gets killed
    }

    static boolean canHideNotification() {
        return Build.VERSION.SDK_INT < 26;
    }

    /** Shows or hides the "Baby cam is on" notification (hiding needs Android 7 or older). */
    void applyNotification() {
        boolean hide = prefs.getBoolean("hideNotif", false) && canHideNotification();
        if (hide) {
            stopForeground(true);
        } else {
            startForeground(1, notification());
        }
    }

    /**
     * Every 5 minutes, asks Android to start the camera service again. If it is still
     * running this does nothing; if Android closed it (low memory), it comes back.
     */
    static void scheduleWatchdog(Context c, boolean on) {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            Intent i = new Intent(c, CamService.class);
            int flags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
            PendingIntent pi = Build.VERSION.SDK_INT >= 26
                    ? PendingIntent.getForegroundService(c, 7, i, flags)
                    : PendingIntent.getService(c, 7, i, flags);
            if (on) {
                am.setInexactRepeating(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        SystemClock.elapsedRealtime() + 5 * 60_000, 5 * 60_000, pi);
            } else {
                am.cancel(pi);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (server != null) server.stop();
        listeners = 0;
        cam.removeCallbacks(ticker);
        cam.post(new Runnable() {
            @Override
            public void run() {
                recorder.close();
                closeCamera();
                camThread.quit();
            }
        });
        encoder.shutdown();
        if (wake != null && wake.isHeld()) wake.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        super.onDestroy();
    }

    static String deviceName() {
        String m = Build.MODEL == null ? "Tablet" : Build.MODEL;
        return m.startsWith("SM-") || m.startsWith("GT-") ? "Samsung " + m : m;
    }

    static String pin(Context c) {
        SharedPreferences p = c.getSharedPreferences("babycam", MODE_PRIVATE);
        String pin = p.getString("pin", null);
        if (pin == null) {
            pin = String.valueOf(1000 + new java.security.SecureRandom().nextInt(9000));
            p.edit().putString("pin", pin).apply();
        }
        return pin;
    }

    private Notification notification() {
        Intent open = new Intent(this, CamActivity.class);
        int flags = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel("cam", "Baby cam", NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
            b = new Notification.Builder(this, "cam");
        } else {
            //noinspection deprecation
            b = new Notification.Builder(this);
        }
        //noinspection deprecation
        b.setPriority(Notification.PRIORITY_MIN);
        return b.setContentTitle("Baby cam is on")
                .setContentText("Watch from your phone: " + Net.ip(this) + ":" + CamServer.HTTP_PORT)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    // ---------------- Camera ----------------

    private void openCamera() {
        cam.post(new Runnable() {
            @Override
            public void run() {
                closeCamera();
                try {
                    camera = Camera.open(cameraId);
                    Camera.Parameters p = camera.getParameters();
                    Camera.Size s = pickSize(p.getSupportedPreviewSizes(), SIZES[quality][0], SIZES[quality][1]);
                    width = s.width;
                    height = s.height;
                    p.setPreviewSize(width, height);
                    p.setPreviewFormat(ImageFormat.NV21);
                    List<String> focus = p.getSupportedFocusModes();
                    if (focus != null && focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) {
                        p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
                    }
                    camera.setParameters(p);
                    List<String> flash = p.getSupportedFlashModes();
                    torchSupported = flash != null && flash.contains(Camera.Parameters.FLASH_MODE_TORCH);
                    applyNightAndTorch();

                    texture = new SurfaceTexture(10); // off-screen: nothing is shown on the tablet
                    camera.setPreviewTexture(texture);
                    int size = width * height * ImageFormat.getBitsPerPixel(ImageFormat.NV21) / 8;
                    for (int i = 0; i < 3; i++) camera.addCallbackBuffer(new byte[size]);
                    camera.setPreviewCallbackWithBuffer(frames);
                    camera.startPreview();
                    lastError = null;
                } catch (Exception e) {
                    lastError = "Camera: " + e.getMessage();
                    closeCamera();
                }
            }
        });
    }

    private void closeCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallbackWithBuffer(null);
                camera.stopPreview();
            } catch (Exception ignored) {
            }
            camera.release();
            camera = null;
        }
        if (texture != null) {
            texture.release();
            texture = null;
        }
    }

    private static Camera.Size pickSize(List<Camera.Size> sizes, int w, int h) {
        Camera.Size best = sizes.get(0);
        long bestD = Long.MAX_VALUE;
        for (Camera.Size s : sizes) {
            long d = Math.abs((long) s.width * s.height - (long) w * h) + (s.width * 3 == s.height * 4 ? 0 : 1);
            if (d < bestD) {
                bestD = d;
                best = s;
            }
        }
        return best;
    }

    /** Must run on the camera thread. */
    private void applyNightAndTorch() {
        if (camera == null) return;
        try {
            Camera.Parameters p = camera.getParameters();
            int max = p.getMaxExposureCompensation();
            p.setExposureCompensation(night ? max : 0);
            List<String> scenes = p.getSupportedSceneModes();
            if (scenes != null) {
                if (night && scenes.contains(Camera.Parameters.SCENE_MODE_NIGHT)) {
                    p.setSceneMode(Camera.Parameters.SCENE_MODE_NIGHT);
                } else if (scenes.contains(Camera.Parameters.SCENE_MODE_AUTO)) {
                    p.setSceneMode(Camera.Parameters.SCENE_MODE_AUTO);
                }
            }
            if (torchSupported) {
                p.setFlashMode(torch ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
            }
            camera.setParameters(p);
        } catch (Exception e) {
            // Some old cameras reject scene modes: try again with just exposure + torch.
            try {
                Camera.Parameters p = camera.getParameters();
                p.setExposureCompensation(night ? p.getMaxExposureCompensation() : 0);
                if (torchSupported) {
                    p.setFlashMode(torch ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
                }
                camera.setParameters(p);
            } catch (Exception ignored) {
            }
        }
    }

    private final Camera.PreviewCallback frames = new Camera.PreviewCallback() {
        @Override
        public void onPreviewFrame(final byte[] data, final Camera c) {
            long now = SystemClock.uptimeMillis();
            if (data == null) return;
            if (recorder.isMotionArmed() && now - lastMotionCheck >= 250) {
                lastMotionCheck = now;
                if (motion.process(data, width, height)) recorder.motion();
            }
            boolean rec = recorder.needsFrames();
            if ((viewers > 0 || rec) && !encoding && now - lastEncode >= 1000 / FPS[quality]) {
                encoding = true;
                lastEncode = now;
                final int w = width, h = height, q = JPEG_Q[quality];
                encoder.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            YuvImage img = new YuvImage(data, ImageFormat.NV21, w, h, null);
                            ByteArrayOutputStream out = new ByteArrayOutputStream(w * h / 4);
                            img.compressToJpeg(new Rect(0, 0, w, h), q, out);
                            byte[] jpg = out.toByteArray();
                            if (viewers > 0) server.publishFrame(jpg);
                            recorder.frame(jpg, w, h);
                        } catch (Exception ignored) {
                        } finally {
                            encoding = false;
                            cam.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (camera == c) c.addCallbackBuffer(data);
                                }
                            });
                        }
                    }
                });
            } else {
                c.addCallbackBuffer(data);
            }
        }
    };

    // ---------------- Microphone ----------------

    private synchronized void startAudio() {
        if (audioThread != null && audioThread.isAlive()) return;
        audioThread = new Thread(new Runnable() {
            @Override
            public void run() {
                int rate = CamServer.SAMPLE_RATE;
                int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                AudioRecord rec = null;
                try {
                    rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate));
                    rec.startRecording();
                    byte[] buf = new byte[1600]; // 50 ms
                    while ((listeners > 0 || recorder.isRecording()) && instance != null) {
                        int n = rec.read(buf, 0, buf.length);
                        if (n > 0) {
                            byte[] chunk = new byte[n];
                            System.arraycopy(buf, 0, chunk, 0, n);
                            if (listeners > 0) server.publishAudio(chunk);
                            recorder.audio(chunk);
                        } else if (n < 0) {
                            lastError = "Microphone busy";
                            break;
                        }
                    }
                } catch (Exception e) {
                    lastError = "Microphone: " + e.getMessage();
                } finally {
                    if (rec != null) {
                        try {
                            rec.stop();
                        } catch (Exception ignored) {
                        }
                        rec.release();
                    }
                }
            }
        }, "babycam-mic");
        audioThread.start();
    }

    // ---------------- CamServer.Backend ----------------

    @Override
    public void videoViewers(int count) {
        viewers = count;
    }

    @Override
    public void audioListeners(int count) {
        listeners = count;
        if (count > 0) startAudio();
    }

    @Override
    public void log(String msg) {
        lastError = msg;
    }

    int viewerCount() {
        return viewers;
    }

    @Override
    public String statusJson() {
        int battery = -1;
        boolean charging = false;
        try {
            Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b != null) {
                int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (level >= 0 && scale > 0) battery = level * 100 / scale;
                charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            }
        } catch (Exception ignored) {
        }
        String le = lastError != null ? lastError : recorder.error();
        String err = le == null ? "" : le.replace("\\", "/").replace("\"", "'");
        return "{\"name\":\"" + deviceName().replace("\"", "'") + "\",\"battery\":" + battery + ",\"charging\":" + charging
                + ",\"camera\":" + cameraId + ",\"cameras\":" + Camera.getNumberOfCameras()
                + ",\"night\":" + night + ",\"torch\":" + torch + ",\"torchSupported\":" + torchSupported
                + ",\"quality\":" + quality + ",\"width\":" + width + ",\"height\":" + height
                + ",\"viewers\":" + viewers + ",\"listeners\":" + listeners
                + ",\"recording\":" + recorder.isRecording() + ",\"manual\":" + recorder.isManual()
                + ",\"motion\":" + recorder.isMotionArmed() + ",\"sens\":" + motion.sensitivity
                + (err.isEmpty() ? "" : ",\"error\":\"" + err + "\"") + "}";
    }

    @Override
    public String control(Map<String, String> q) {
        boolean reopen = false;
        if (q.containsKey("night")) {
            night = "1".equals(q.get("night"));
            prefs.edit().putBoolean("night", night).apply();
        }
        if (q.containsKey("torch")) torch = "1".equals(q.get("torch"));
        if (q.containsKey("record")) {
            recorder.setManual("1".equals(q.get("record")));
            if (recorder.isRecording()) startAudio();
        }
        if (q.containsKey("motion")) {
            boolean on = "1".equals(q.get("motion"));
            recorder.setMotionArmed(on);
            prefs.edit().putBoolean("motionRec", on).apply();
        }
        if (q.containsKey("sens")) {
            try {
                int v = Math.max(0, Math.min(2, Integer.parseInt(q.get("sens"))));
                motion.sensitivity = v;
                prefs.edit().putInt("sens", v).apply();
            } catch (NumberFormatException ignored) {
            }
        }
        if (q.containsKey("cam")) {
            try {
                int c = Integer.parseInt(q.get("cam"));
                if (c >= 0 && c < Camera.getNumberOfCameras() && c != cameraId) {
                    cameraId = c;
                    torch = false;
                    prefs.edit().putInt("camera", c).apply();
                    reopen = true;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (q.containsKey("quality")) {
            try {
                int v = Integer.parseInt(q.get("quality"));
                if (v >= 0 && v < SIZES.length && v != quality) {
                    quality = v;
                    recorder.setFps(FPS[v]);
                    prefs.edit().putInt("quality", v).apply();
                    reopen = true;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (reopen) {
            openCamera();
        } else {
            cam.post(new Runnable() {
                @Override
                public void run() {
                    applyNightAndTorch();
                }
            });
        }
        try {
            Thread.sleep(reopen ? 900 : 150);
        } catch (InterruptedException ignored) {
        }
        return statusJson();
    }

    @Override
    public String clipsJson() {
        return recorder.listJson();
    }

    @Override
    public File clipFile(String name) {
        return recorder.clip(name);
    }

    @Override
    public boolean deleteClip(String name) {
        return recorder.delete(name);
    }

    /** Called from the tablet screen after changing settings there. */
    void reloadSettings() {
        cameraId = prefs.getInt("camera", 0);
        quality = prefs.getInt("quality", 1);
        recorder.setFps(FPS[quality]);
        recorder.setMotionArmed(prefs.getBoolean("motionRec", false));
        motion.sensitivity = prefs.getInt("sens", 1);
        server.setPin(pin(this));
        openCamera();
    }
}
