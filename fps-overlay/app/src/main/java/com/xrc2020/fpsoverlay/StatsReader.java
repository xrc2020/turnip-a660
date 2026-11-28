package com.xrc2020.fpsoverlay;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.app.ActivityManager;
import android.content.pm.PackageManager;
import android.os.BatteryManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Reads game FPS (via SurfaceFlinger) and device temperatures. Call from a background thread. */
final class StatsReader {

    static final class Stats {
        int fps = -1;          // -1 = unknown
        boolean fpsAllowed;
        float cpu = Float.NaN;
        float gpu = Float.NaN;
        float battery = Float.NaN;
        int batteryPct = -1;
        float ramUsedGb = Float.NaN;
        float ramTotalGb = Float.NaN;
    }

    private final Context ctx;
    private final List<File> cpuZones = new ArrayList<>();
    private final List<File> gpuZones = new ArrayList<>();
    private List<String> layers = new ArrayList<>();
    private String bestLayer;
    private long lastLayerScan;

    StatsReader(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        findThermalZones();
    }

    static boolean hasFpsPermission(Context c) {
        return c.checkSelfPermission("android.permission.DUMP") == PackageManager.PERMISSION_GRANTED;
    }

    Stats read() {
        Stats s = new Stats();
        s.fpsAllowed = hasFpsPermission(ctx);
        if (s.fpsAllowed) s.fps = readFps();
        s.cpu = maxTemp(cpuZones);
        s.gpu = maxTemp(gpuZones);
        readBattery(s);
        readRam(s);
        return s;
    }

    // ---------- temperature ----------

    private void findThermalZones() {
        File[] zones = new File("/sys/class/thermal").listFiles();
        if (zones == null) return;
        for (File z : zones) {
            if (!z.getName().startsWith("thermal_zone")) continue;
            String type = readLine(new File(z, "type"));
            if (type == null) continue;
            type = type.toLowerCase(Locale.US);
            File temp = new File(z, "temp");
            if (Float.isNaN(parseTemp(readLine(temp)))) continue; // not readable
            if (type.startsWith("cpu") || type.contains("cpuss") || type.startsWith("apc")) {
                cpuZones.add(temp);
            } else if (type.startsWith("gpu")) {
                gpuZones.add(temp);
            }
        }
    }

    private static float maxTemp(List<File> files) {
        float max = Float.NaN;
        for (File f : files) {
            float t = parseTemp(readLine(f));
            if (!Float.isNaN(t) && (Float.isNaN(max) || t > max)) max = t;
        }
        return max;
    }

    private static float parseTemp(String raw) {
        if (raw == null) return Float.NaN;
        try {
            float v = Float.parseFloat(raw.trim());
            if (Math.abs(v) > 1000) v /= 1000f;   // millidegrees
            if (v < -30 || v > 150) return Float.NaN;
            return v;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    private void readBattery(Stats s) {
        Intent i = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return;
        int t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        if (t != Integer.MIN_VALUE) s.battery = t / 10f;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level >= 0 && scale > 0) s.batteryPct = Math.round(level * 100f / scale);
    }

    private void readRam(Stats s) {
        ActivityManager am = ctx.getSystemService(ActivityManager.class);
        if (am == null) return;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        float gb = 1024f * 1024f * 1024f;
        s.ramTotalGb = mi.totalMem / gb;
        s.ramUsedGb = (mi.totalMem - mi.availMem) / gb;
    }

    // ---------- FPS ----------

    private int readFps() {
        long now = System.nanoTime();
        if (now - lastLayerScan > 4_000_000_000L || layers.isEmpty()) {
            layers = listGameLayers();
            lastLayerScan = now;
        }
        // Try the layer that worked last time first.
        if (bestLayer != null) {
            int f = framesInLastSecond(bestLayer);
            if (f > 0) return f;
        }
        int best = 0;
        String bestName = null;
        for (String layer : layers) {
            int f = framesInLastSecond(layer);
            if (f > best) { best = f; bestName = layer; }
        }
        bestLayer = bestName;
        return best;
    }

    private static List<String> listGameLayers() {
        List<String> out = new ArrayList<>();
        List<String> fallback = new ArrayList<>();
        for (String line : run("dumpsys", "SurfaceFlinger", "--list")) {
            String l = line.trim();
            if (l.isEmpty()) continue;
            if (l.contains("SurfaceView") && !l.contains("Background")) {
                out.add(l);
            } else if (l.contains("/") && !l.startsWith("com.android.systemui")
                    && !l.contains("StatusBar") && !l.contains("NavigationBar")
                    && !l.contains("com.xrc2020.fpsoverlay") && !l.contains("Wallpaper")) {
                fallback.add(l);
            }
        }
        if (out.isEmpty()) out = fallback;
        return out.size() > 6 ? new ArrayList<>(out.subList(0, 6)) : out;
    }

    /** Counts frames the layer presented during the last second. */
    private static int framesInLastSecond(String layer) {
        List<String> lines = run("dumpsys", "SurfaceFlinger", "--latency", layer);
        if (lines.size() < 2) return 0;
        long cutoff = System.nanoTime() - 1_000_000_000L;
        int count = 0;
        for (int i = 1; i < lines.size(); i++) {
            String[] p = lines.get(i).trim().split("\\s+");
            if (p.length < 3) continue;
            try {
                long present = Long.parseLong(p[1]);
                if (present == 0 || present == Long.MAX_VALUE) continue;
                if (present > cutoff) count++;
            } catch (NumberFormatException ignored) {}
        }
        return count;
    }

    // ---------- helpers ----------

    private static String readLine(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return r.readLine();
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> run(String... cmd) {
        List<String> out = new ArrayList<>();
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) out.add(line);
            }
            p.waitFor();
        } catch (Exception ignored) {
        } finally {
            if (p != null) p.destroy();
        }
        return out;
    }
}
