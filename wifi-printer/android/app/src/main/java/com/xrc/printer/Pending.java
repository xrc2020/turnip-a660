package com.xrc.printer;

import android.net.Uri;

import java.util.ArrayList;
import java.util.List;

/** Hands the picked files from the home screen to the print screen. */
final class Pending {
    static String kind;              // images | pdf | text
    static List<Uri> uris = new ArrayList<>();
    static String text;

    private Pending() {}

    static void set(String k, List<Uri> u, String t) {
        kind = k;
        uris = new ArrayList<>(u);
        text = t;
    }
}
