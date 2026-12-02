package com.xrc.printer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import com.xrc.printer.core.Page;
import com.xrc.printer.core.Printing;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Turns photos, PDFs and typed text into page images for the driver. */
final class Docs {
    private Docs() {}

    /** Keeps page bitmaps to a sane size; bigger output is upscaled row by row. */
    private static final long MAX_PIXELS = 16_000_000L;

    /** A bitmap page, stretched to the target size while it is read. */
    static final class BitmapPage implements Page {
        final Bitmap bmp;
        final int w, h;
        private int[] src;
        private int[] xmap;
        private int cachedY = -1;

        BitmapPage(Bitmap bmp, int w, int h) {
            this.bmp = bmp;
            this.w = w;
            this.h = h;
        }

        @Override
        public int width() {
            return w;
        }

        @Override
        public int height() {
            return h;
        }

        @Override
        public void row(int y, int[] argb) {
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            if (bw == w && bh == h) {
                bmp.getPixels(argb, 0, w, 0, y, w, 1);
                return;
            }
            if (src == null) {
                src = new int[bw];
                xmap = new int[w];
                for (int x = 0; x < w; x++) xmap[x] = Math.min(bw - 1, (int) ((long) x * bw / w));
            }
            int sy = Math.min(bh - 1, (int) ((long) y * bh / h));
            if (sy != cachedY) {
                bmp.getPixels(src, 0, bw, 0, sy, bw, 1);
                cachedY = sy;
            }
            for (int x = 0; x < w; x++) argb[x] = src[xmap[x]];
        }
    }

    /** Size of the bitmap we actually draw into for a w x h page. */
    static int[] drawSize(int w, int h) {
        long px = (long) w * h;
        if (px <= MAX_PIXELS) return new int[]{w, h};
        double s = Math.sqrt((double) MAX_PIXELS / px);
        return new int[]{Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s))};
    }

    static Bitmap whitePage(int w, int h) {
        int[] d = drawSize(w, h);
        Bitmap b = Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        return b;
    }

    /** Shared base: JPEG output from the rendered page. */
    abstract static class Base implements Printing.Document {
        final float marginMm;
        final float pageWmm;
        Bitmap last;

        Base(float marginMm, float pageWmm) {
            this.marginMm = marginMm;
            this.pageWmm = pageWmm;
        }

        abstract Bitmap draw(int i, int w, int h) throws IOException;

        @Override
        public Page render(int i, int w, int h) throws IOException {
            last = draw(i, w, h);
            return new BitmapPage(last, w, h);
        }

        @Override
        public void writeJpeg(int i, int w, int h, OutputStream out) throws IOException {
            Bitmap b = draw(i, w, h);
            b.compress(Bitmap.CompressFormat.JPEG, 92, out);
            b.recycle();
        }

        @Override
        public void release(int i) {
            if (last != null) last.recycle();
            last = null;
        }

        @Override
        public File pdfFile() {
            return null;
        }

        /** Margin in pixels for a bitmap that is bw pixels wide. */
        float marginPx(int bw) {
            return marginMm / pageWmm * bw;
        }
    }

    // ---------------- Photos ----------------

    static final class Images extends Base {
        final Context ctx;
        final List<Uri> uris;
        final boolean fill;

        Images(Context ctx, List<Uri> uris, boolean fill, float marginMm, float pageWmm) {
            super(marginMm, pageWmm);
            this.ctx = ctx;
            this.uris = uris;
            this.fill = fill;
        }

        @Override
        public int pageCount() {
            return uris.size();
        }

        @Override
        Bitmap draw(int i, int w, int h) throws IOException {
            Bitmap page = whitePage(w, h);
            int pw = page.getWidth(), ph = page.getHeight();
            float m = marginPx(pw);
            Bitmap img = loadImage(ctx, uris.get(i), pw, ph);
            // Turn landscape photos sideways on portrait paper (and the other way round).
            boolean imgLand = img.getWidth() > img.getHeight();
            boolean pageLand = pw > ph;
            Matrix mx = new Matrix();
            float iw = img.getWidth(), ih = img.getHeight();
            if (imgLand != pageLand) {
                mx.postRotate(90);
                mx.postTranslate(ih, 0);
                float t = iw;
                iw = ih;
                ih = t;
            }
            float areaW = pw - 2 * m, areaH = ph - 2 * m;
            float s = fill ? Math.max(areaW / iw, areaH / ih) : Math.min(areaW / iw, areaH / ih);
            mx.postScale(s, s);
            mx.postTranslate(m + (areaW - iw * s) / 2f, m + (areaH - ih * s) / 2f);
            Canvas c = new Canvas(page);
            c.clipRect(m, m, pw - m, ph - m);
            c.drawBitmap(img, mx, new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
            img.recycle();
            return page;
        }
    }

    /** Decodes a photo at about the needed size, upright (EXIF rotation applied). */
    static Bitmap loadImage(Context ctx, Uri uri, int wantW, int wantH) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        if (o.outWidth <= 0) throw new IOException("Can't read this image");
        int longSide = Math.max(o.outWidth, o.outHeight);
        int want = Math.max(wantW, wantH);
        int sample = 1;
        while (longSide / (sample * 2) >= want) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        Bitmap b;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            b = BitmapFactory.decodeStream(in, null, o2);
        }
        if (b == null) throw new IOException("Can't read this image");
        int rot = 0;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            ExifInterface ex = new ExifInterface(in);
            int or = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            rot = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (Exception ignored) {
        }
        if (rot != 0) {
            Matrix m = new Matrix();
            m.postRotate(rot);
            Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            if (r != b) b.recycle();
            b = r;
        }
        return b;
    }

    // ---------------- PDF ----------------

    static final class Pdf extends Base {
        final File file;
        private PdfRenderer renderer;
        private ParcelFileDescriptor fd;

        Pdf(File file, float marginMm, float pageWmm) throws IOException {
            super(marginMm, pageWmm);
            this.file = file;
            fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            try {
                renderer = new PdfRenderer(fd);
            } catch (Exception e) {
                fd.close();
                throw new IOException("This PDF can't be opened (it may be password protected)");
            }
        }

        @Override
        public int pageCount() {
            return renderer.getPageCount();
        }

        @Override
        public File pdfFile() {
            return file;
        }

        @Override
        Bitmap draw(int i, int w, int h) {
            Bitmap page = whitePage(w, h);
            int pw = page.getWidth(), ph = page.getHeight();
            float m = marginPx(pw);
            PdfRenderer.Page p = renderer.openPage(i);
            try {
                float sw = p.getWidth(), sh = p.getHeight(); // points
                Matrix mx = new Matrix();
                boolean srcLand = sw > sh, dstLand = pw > ph;
                if (srcLand != dstLand) { // rotate landscape pages to fit portrait paper
                    mx.postRotate(90);
                    mx.postTranslate(sh, 0);
                    float t = sw;
                    sw = sh;
                    sh = t;
                }
                float areaW = pw - 2 * m, areaH = ph - 2 * m;
                float s = Math.min(areaW / sw, areaH / sh);
                mx.postScale(s, s);
                mx.postTranslate(m + (areaW - sw * s) / 2f, m + (areaH - sh * s) / 2f);
                p.render(page, null, mx, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            } finally {
                p.close();
            }
            return page;
        }

        void close() {
            try {
                renderer.close();
                fd.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------------- Typed text ----------------

    static final class Text extends Base {
        private static final int LAYOUT_DPI = 150;
        final String text;
        final float fontPt;
        final float pageHmm;
        private StaticLayout layout;
        private final List<int[]> pages = new ArrayList<>(); // [firstLine, lastLineExclusive]

        Text(String text, float fontPt, float marginMm, float pageWmm, float pageHmm) {
            super(marginMm, pageWmm);
            this.text = text;
            this.fontPt = fontPt;
            this.pageHmm = pageHmm;
            paginate();
        }

        private int px(float mm) {
            return Math.round(mm / 25.4f * LAYOUT_DPI);
        }

        private void paginate() {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.BLACK);
            tp.setTextSize(fontPt / 72f * LAYOUT_DPI);
            int width = px(pageWmm - 2 * Math.max(marginMm, 10));
            layout = StaticLayout.Builder.obtain(text, 0, text.length(), tp, Math.max(50, width))
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0, 1.15f)
                    .build();
            int usable = px(pageHmm - 2 * Math.max(marginMm, 10));
            int line = 0, n = layout.getLineCount();
            while (line < n) {
                int top = layout.getLineTop(line);
                int end = line;
                while (end < n && layout.getLineBottom(end) - top <= usable) end++;
                if (end == line) end = line + 1;
                pages.add(new int[]{line, end});
                line = end;
            }
            if (pages.isEmpty()) pages.add(new int[]{0, 0});
        }

        @Override
        public int pageCount() {
            return pages.size();
        }

        @Override
        Bitmap draw(int i, int w, int h) {
            Bitmap page = whitePage(w, h);
            float scale = page.getWidth() / (pageWmm / 25.4f * LAYOUT_DPI);
            int[] r = pages.get(i);
            Canvas c = new Canvas(page);
            c.scale(scale, scale);
            float m = px(Math.max(marginMm, 10));
            if (r[1] > r[0]) {
                int top = layout.getLineTop(r[0]);
                int bottom = layout.getLineBottom(r[1] - 1);
                c.translate(m, m - top);
                c.clipRect(new RectF(0, top, layout.getWidth(), bottom));
                layout.draw(c);
            }
            return page;
        }
    }

    /** Copies a picked file into the app's cache so it can be reopened freely. */
    static File copyToCache(Context ctx, Uri uri, String name) throws IOException {
        File f = new File(ctx.getCacheDir(), name);
        try (InputStream in = ctx.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(f)) {
            if (in == null) throw new IOException("Can't open file");
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
        return f;
    }
}
