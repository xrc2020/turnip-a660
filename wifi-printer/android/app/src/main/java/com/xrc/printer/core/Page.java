package com.xrc.printer.core;

/** One rendered page, read row by row (ARGB pixels). */
public interface Page {
    int width();

    int height();

    /** Fills argb (length >= width) with row y. */
    void row(int y, int[] argb);
}
