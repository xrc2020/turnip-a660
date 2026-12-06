package com.xrc.babycam.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

/**
 * Records clips on the tablet: by hand (Record button) or when motion is seen.
 * Keeps the newest clips and deletes the oldest when space runs low.
 */
public final class Recorder {
    public static final long MOTION_TAIL_MS = 10_000;     // keep recording 10 s after motion stops
    public static final long MAX_CLIP_MS = 10 * 60_000;   // split long recordings every 10 min
    public static final long MIN_CLIP_GAP_MS = 2_000;

    private final File dir;
    private final long maxTotalBytes, minFreeBytes;
    private final int sampleRate;

    private AviWriter writer;
    private File current;
    private boolean manual, motionArmed, motionClip, wantOpen;
    private long lastMotionMs, lastClosedMs;
    private int fps = 10;
    private String lastError;

    public Recorder(File dir, long maxTotalBytes, long minFreeBytes, int sampleRate) {
        this.dir = dir;
        this.maxTotalBytes = maxTotalBytes;
        this.minFreeBytes = minFreeBytes;
        this.sampleRate = sampleRate;
        dir.mkdirs();
        // A clip left open by a crash has no index; it still plays in VLC, so keep it.
    }

    public File dir() {
        return dir;
    }

    public synchronized void setFps(int fps) {
        this.fps = Math.max(1, fps);
    }

    // ---------------- State ----------------

    public synchronized boolean isRecording() {
        return writer != null || wantOpen;
    }

    public synchronized boolean isManual() {
        return manual;
    }

    public synchronized boolean isMotionArmed() {
        return motionArmed;
    }

    public synchronized String currentName() {
        return current == null ? "" : current.getName();
    }

    public synchronized String error() {
        return lastError;
    }

    /** True when frames should be encoded for recording. */
    public synchronized boolean needsFrames() {
        return writer != null || wantOpen;
    }

    public synchronized void setManual(boolean on) {
        if (on == manual) return;
        manual = on;
        if (on) {
            if (writer == null) wantOpen = true;
            motionClip = false;
        } else {
            close();
        }
    }

    public synchronized void setMotionArmed(boolean on) {
        motionArmed = on;
        if (!on && motionClip && !manual) close();
    }

    /** Motion detector says something moved. */
    public synchronized void motion() {
        lastMotionMs = System.currentTimeMillis();
        if (!motionArmed || manual) return;
        if (writer == null && !wantOpen && lastMotionMs - lastClosedMs > MIN_CLIP_GAP_MS) {
            wantOpen = true;
            motionClip = true;
        }
    }

    // ---------------- Data ----------------

    public synchronized void frame(byte[] jpeg, int w, int h) {
        long now = System.currentTimeMillis();
        try {
            if (wantOpen && writer == null) open(w, h);
            if (writer == null) return;
            writer.video(jpeg);
            if (motionClip && !manual && now - lastMotionMs > MOTION_TAIL_MS) {
                close();
            } else if (writer.durationMs() > MAX_CLIP_MS) {
                boolean wasMotion = motionClip;
                close();
                wantOpen = manual || (wasMotion && now - lastMotionMs <= MOTION_TAIL_MS);
                motionClip = wasMotion && !manual;
                if (wantOpen) open(w, h);
            }
        } catch (IOException e) {
            lastError = "Recording: " + e.getMessage();
            close();
        }
    }

    public synchronized void audio(byte[] pcm) {
        if (writer == null) return;
        try {
            writer.audio(pcm);
        } catch (IOException e) {
            lastError = "Recording: " + e.getMessage();
            close();
        }
    }

    /** Called every second or so; ends motion clips even if the camera stops sending frames. */
    public synchronized void tick() {
        if (writer != null && motionClip && !manual && System.currentTimeMillis() - lastMotionMs > MOTION_TAIL_MS + 3000) {
            close();
        }
    }

    private void open(int w, int h) throws IOException {
        wantOpen = false;
        makeRoom();
        String stamp = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date());
        current = new File(dir, stamp + (motionClip ? "_motion" : "_rec") + ".avi");
        writer = new AviWriter(current, w, h, fps, sampleRate);
        lastError = null;
    }

    public synchronized void close() {
        wantOpen = false;
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                lastError = "Recording: " + e.getMessage();
            }
            if (writer.frames() == 0 && current != null) current.delete();
            writer = null;
            lastClosedMs = System.currentTimeMillis();
        }
        current = null;
        motionClip = false;
    }

    // ---------------- Files ----------------

    private File[] clips() {
        File[] fs = dir.listFiles();
        if (fs == null) return new File[0];
        int n = 0;
        for (File f : fs) if (f.getName().endsWith(".avi")) fs[n++] = f;
        File[] out = Arrays.copyOf(fs, n);
        Arrays.sort(out, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return b.getName().compareTo(a.getName()); // newest first
            }
        });
        return out;
    }

    /** Deletes the oldest clips until there is room. */
    private void makeRoom() {
        File[] all = clips();
        long total = 0;
        for (File f : all) total += f.length();
        for (int i = all.length - 1; i >= 0; i--) {
            boolean lowSpace = dir.getUsableSpace() < minFreeBytes;
            if (total <= maxTotalBytes && !lowSpace) break;
            if (all[i].equals(current)) continue;
            total -= all[i].length();
            all[i].delete();
        }
    }

    public synchronized File clip(String name) {
        if (name == null || name.contains("/") || name.contains("\\") || name.startsWith(".") || !name.endsWith(".avi")) return null;
        File f = new File(dir, name);
        return f.isFile() ? f : null;
    }

    public synchronized boolean delete(String name) {
        File f = clip(name);
        if (f == null || f.equals(current)) return false;
        return f.delete();
    }

    /** JSON list of clips, newest first. */
    public synchronized String listJson() {
        StringBuilder sb = new StringBuilder("{\"clips\":[");
        boolean first = true;
        for (File f : clips()) {
            if (!first) sb.append(',');
            first = false;
            boolean live = f.equals(current);
            long secs = live && writer != null ? writer.durationMs() / 1000 : durationSecs(f);
            sb.append("{\"name\":\"").append(f.getName()).append("\",\"size\":").append(f.length())
                    .append(",\"seconds\":").append(secs)
                    .append(",\"motion\":").append(f.getName().contains("_motion"))
                    .append(",\"recording\":").append(live).append('}');
        }
        sb.append("],\"free\":").append(dir.getUsableSpace()).append('}');
        return sb.toString();
    }

    /** Reads frame count and frame time from the AVI header. */
    static long durationSecs(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            if (r.length() < 64) return 0;
            r.seek(32);
            long us = readLe32(r);
            r.seek(48);
            long frames = readLe32(r);
            return us * frames / 1_000_000L;
        } catch (IOException e) {
            return 0;
        }
    }

    private static long readLe32(RandomAccessFile r) throws IOException {
        int a = r.read(), b = r.read(), c = r.read(), d = r.read();
        return (a & 0xFFL) | ((b & 0xFFL) << 8) | ((c & 0xFFL) << 16) | ((d & 0xFFL) << 24);
    }
}
