package com.xrc.printer.core;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * PWG Raster writer (PWG 5102.4) - the page-image format IPP Everywhere
 * printers accept. Each page = 1796-byte header + compressed pixel rows.
 */
public final class Pwg {
    public static final int SGRAY = 18, SRGB = 19;

    private Pwg() {}

    public static void writeFileHeader(OutputStream out) throws IOException {
        out.write("RaS2".getBytes(StandardCharsets.US_ASCII));
    }

    /**
     * @param colorSpace SRGB or SGRAY
     * @param quality    3 draft, 4 normal, 5 high
     */
    public static void writePage(OutputStream out, Page page, int dpi, float widthPt, float heightPt,
                                 int colorSpace, int totalPages, int quality, String mediaType,
                                 String sizeName) throws IOException {
        int w = page.width(), h = page.height();
        int bpp = colorSpace == SRGB ? 3 : 1;
        int bytesPerLine = w * bpp;

        ByteBuffer b = ByteBuffer.allocate(1796); // big-endian, zero filled
        putStr(b, 0, "PwgRaster");
        putStr(b, 128, mediaType == null ? "" : mediaType);
        b.putInt(276, dpi);              // HWResolution x
        b.putInt(280, dpi);              // HWResolution y
        b.putInt(340, 1);                // NumCopies
        b.putInt(352, Math.round(widthPt));   // PageSize (points)
        b.putInt(356, Math.round(heightPt));
        b.putInt(372, w);                // Width
        b.putInt(376, h);                // Height
        b.putInt(384, 8);                // BitsPerColor
        b.putInt(388, bpp * 8);          // BitsPerPixel
        b.putInt(392, bytesPerLine);     // BytesPerLine
        b.putInt(396, 0);                // ColorOrder: chunky
        b.putInt(400, colorSpace);       // ColorSpace
        b.putInt(420, bpp);              // NumColors
        b.putInt(452, totalPages);       // TotalPageCount
        b.putInt(456, 1);                // CrossFeedTransform
        b.putInt(460, 1);                // FeedTransform
        b.putInt(484, quality);          // PrintQuality
        putStr(b, 1732, sizeName == null ? "" : sizeName); // PageSizeName
        out.write(b.array());

        int[] argb = new int[w];
        byte[] cur = new byte[bytesPerLine];
        byte[] prev = new byte[bytesPerLine];
        byte[] enc = new byte[bytesPerLine + bytesPerLine / 64 + 16];
        boolean havePrev = false;
        int repeat = 0;

        for (int y = 0; y < h; y++) {
            page.row(y, argb);
            toBytes(argb, w, cur, bpp);
            if (havePrev && repeat < 255 && java.util.Arrays.equals(cur, prev)) {
                repeat++;
                continue;
            }
            if (havePrev) writeLine(out, prev, bpp, repeat, enc);
            byte[] t = prev;
            prev = cur;
            cur = t;
            havePrev = true;
            repeat = 0;
        }
        if (havePrev) writeLine(out, prev, bpp, repeat, enc);
    }

    private static void putStr(ByteBuffer b, int off, String s) {
        byte[] v = s.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < v.length && i < 63; i++) b.put(off + i, v[i]);
    }

    static void toBytes(int[] argb, int w, byte[] out, int bpp) {
        for (int x = 0, o = 0; x < w; x++) {
            int p = argb[x];
            int a = (p >>> 24) & 0xFF;
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, bl = p & 0xFF;
            if (a != 0xFF) { // blend transparency onto white paper
                r = (r * a + 255 * (255 - a)) / 255;
                g = (g * a + 255 * (255 - a)) / 255;
                bl = (bl * a + 255 * (255 - a)) / 255;
            }
            if (bpp == 3) {
                out[o++] = (byte) r;
                out[o++] = (byte) g;
                out[o++] = (byte) bl;
            } else {
                out[o++] = (byte) ((r * 299 + g * 587 + bl * 114) / 1000);
            }
        }
    }

    /** PWG/CUPS PackBits-style line: repeat count, then runs of whole pixels. */
    private static void writeLine(OutputStream out, byte[] line, int bpp, int repeat, byte[] enc) throws IOException {
        int n = 0;
        enc[n++] = (byte) repeat;
        int pixels = line.length / bpp;
        int i = 0;
        while (i < pixels) {
            // count identical pixels starting at i
            int run = 1;
            while (i + run < pixels && run < 128 && samePixel(line, i, i + run, bpp)) run++;
            if (run > 1) {
                enc[n++] = (byte) (run - 1);
                System.arraycopy(line, i * bpp, enc, n, bpp);
                n += bpp;
                i += run;
            } else {
                // literal run until the next repeat starts
                int start = i;
                int lit = 1;
                i++;
                while (i < pixels && lit < 128 && !(i + 1 < pixels && samePixel(line, i, i + 1, bpp))) {
                    lit++;
                    i++;
                }
                if (n + 1 + lit * bpp > enc.length) {
                    out.write(enc, 0, n);
                    n = 0;
                }
                enc[n++] = (byte) (257 - lit);
                System.arraycopy(line, start * bpp, enc, n, lit * bpp);
                n += lit * bpp;
            }
            if (n > enc.length - 512) {
                out.write(enc, 0, n);
                n = 0;
            }
        }
        out.write(enc, 0, n);
    }

    private static boolean samePixel(byte[] l, int a, int b, int bpp) {
        int x = a * bpp, y = b * bpp;
        for (int k = 0; k < bpp; k++) if (l[x + k] != l[y + k]) return false;
        return true;
    }
}
