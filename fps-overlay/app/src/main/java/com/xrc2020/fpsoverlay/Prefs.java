package com.xrc2020.fpsoverlay;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings shared by the settings screen and the overlay. */
final class Prefs {
    static final String NAME = "overlay_settings";

    static final String ACCENT = "accent";       // index into ACCENTS
    static final String BG = "bg";               // index into BG_COLORS
    static final String SIZE = "size";           // text size in sp
    static final String OPACITY = "opacity";     // 20..100 (%)
    static final String SHOW_FPS = "show_fps";
    static final String SHOW_CPU = "show_cpu";
    static final String SHOW_GPU = "show_gpu";
    static final String SHOW_BAT = "show_bat";
    static final String X = "x";
    static final String Y = "y";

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

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    private Prefs() {}
}
