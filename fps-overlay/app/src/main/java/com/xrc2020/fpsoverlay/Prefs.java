package com.xrc2020.fpsoverlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings shared by the settings screen and the overlay. */
final class Prefs {
    static final String NAME = "overlay_settings";

    // Look
    static final String ACCENT = "accent";       // index into ACCENTS
    static final String BG = "bg";               // index into BG_COLORS
    static final String SIZE = "size";           // text size in sp
    static final String OPACITY = "opacity";     // 20..100 (%)
    static final String VERTICAL = "vertical";
    static final String FAHRENHEIT = "fahrenheit";
    static final String FPS_COLORS = "fps_colors";

    // Behaviour
    static final String LOCKED = "locked";
    static final String SNAP = "snap";
    static final String HIDDEN = "hidden";
    static final String X = "x";
    static final String Y = "y";

    // What to show
    static final String SHOW_FPS = "show_fps";
    static final String SHOW_MINAVG = "show_minavg";
    static final String SHOW_CPU = "show_cpu";
    static final String SHOW_GPU = "show_gpu";
    static final String SHOW_BAT = "show_bat";
    static final String SHOW_BATPCT = "show_batpct";
    static final String SHOW_RAM = "show_ram";
    static final String SHOW_PING = "show_ping";

    static boolean def(String key) {
        switch (key) {
            case SHOW_FPS: case SHOW_CPU: case SHOW_GPU: case SHOW_BAT:
            case SHOW_BATPCT: case FPS_COLORS: case SNAP:
                return true;
            default:
                return false;
        }
    }

    static boolean on(SharedPreferences p, String key) {
        return p.getBoolean(key, def(key));
    }

    static final int[] ACCENTS = {
            0xFF00E5FF, // cyan
            0xFF76FF03, // lime
            0xFFFF4081, // pink
            0xFFFFAB40, // orange
            0xFFB388FF, // purple
            0xFFFFEA00, // yellow
            0xFFFF5252, // red
            0xFFFFFFFF, // white
    };
    static final String[] ACCENT_NAMES = {
            "Cyan", "Lime", "Pink", "Orange", "Purple", "Yellow", "Red", "White"
    };

    static final int[] BG_COLORS = {
            0xFF101418, // dark glass
            0xFF000000, // black
            0xFF1A237E, // deep blue
            0x00000000, // clear
    };
    static final String[] BG_NAMES = { "Dark glass", "Black", "Deep blue", "Clear" };

    static final int GOOD = 0xFF00E676;
    static final int WARN = 0xFFFFC400;
    static final int BAD = 0xFFFF5252;

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    private Prefs() {}
}
