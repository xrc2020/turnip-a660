package com.xrc.printer.core;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * The built-in "driver": looks at what the printer understands and turns the
 * document into that (PDF passthrough, PWG raster pages, or JPEG pages), then
 * sends it over IPP (or raw port 9100 when a driver profile says so).
 */
public final class Printing {
    public static final String PDF = "application/pdf";
    public static final String PWG = "image/pwg-raster";
    public static final String JPEG = "image/jpeg";

    private Printing() {}

    /** What the app wants to print. Implemented on Android with Bitmaps. */
    public interface Document {
        int pageCount();

        /** Renders page i to a white page of pxW x pxH (margins included). */
        Page render(int i, int pxW, int pxH) throws IOException;

        /** Writes page i as JPEG (pxW x pxH). */
        void writeJpeg(int i, int pxW, int pxH, OutputStream out) throws IOException;

        /** The original PDF, or null if this isn't a PDF. */
        File pdfFile();

        /** Called after each page so big bitmaps can be freed. */
        void release(int i);
    }

    public interface Progress {
        void update(String message);
    }

    /** Settings for one print job (mixes the driver profile and the user's choices). */
    public static final class Options {
        public String jobName = "Android print";
        public String format = "auto";          // auto | application/pdf | image/pwg-raster | image/jpeg
        public String protocol = "ipp";         // ipp | raw
        public int rawPort = 9100;
        public int dpi = 300;
        public boolean color = true;
        public int copies = 1;
        public int quality = 4;                 // 3 draft, 4 normal, 5 high
        public String media = "iso_a4_210x297mm";
        public float widthMm = 210, heightMm = 297;
        public String mediaType = "stationery";
        public boolean sendJobOptions = true;   // some old printers dislike extra options
    }

    /** What the printer told us about itself. */
    public static final class Caps {
        public String uri;
        public String model = "Printer";
        public String state = "";
        public List<String> formats = new ArrayList<>();
        public List<String> pwgTypes = new ArrayList<>();
        public List<Integer> pwgDpis = new ArrayList<>();
        public List<String> media = new ArrayList<>();
        public List<String> colorModes = new ArrayList<>();
        public List<String> markerNames = new ArrayList<>();
        public List<Integer> markerLevels = new ArrayList<>();
        public List<String> markerColors = new ArrayList<>();
        public boolean copies;
        public boolean quality;

        public static Caps from(String uri, Ipp.Response r) {
            Caps c = new Caps();
            c.uri = uri;
            String m = r.str("printer-make-and-model");
            if (m == null) m = r.str("printer-info");
            if (m == null) m = r.str("printer-name");
            if (m != null) c.model = m;
            int st = r.integer("printer-state", 0);
            c.state = st == 3 ? "Ready" : st == 4 ? "Printing" : st == 5 ? "Stopped" : "";
            List<String> reasons = r.strings("printer-state-reasons");
            for (String s : reasons) {
                if (!s.equals("none") && !s.isEmpty()) c.state += (c.state.isEmpty() ? "" : " · ") + s;
            }
            c.formats = r.strings("document-format-supported");
            c.pwgTypes = r.strings("pwg-raster-document-type-supported");
            for (Object o : r.values("pwg-raster-document-resolution-supported")) {
                if (o instanceof Ipp.Resolution) c.pwgDpis.add(((Ipp.Resolution) o).dpi());
            }
            c.media = r.strings("media-supported");
            c.colorModes = r.strings("print-color-mode-supported");
            c.markerNames = r.strings("marker-names");
            c.markerColors = r.strings("marker-colors");
            for (Object o : r.values("marker-levels")) if (o instanceof Integer) c.markerLevels.add((Integer) o);
            c.copies = r.attrs.containsKey("copies-supported");
            c.quality = r.attrs.containsKey("print-quality-supported");
            return c;
        }

        public boolean supports(String fmt) {
            for (String f : formats) if (f.equalsIgnoreCase(fmt)) return true;
            return false;
        }
    }

    public static Caps query(String uri) throws IOException {
        Ipp.Response r = Ipp.getPrinterAttributes(uri);
        if (!r.ok()) throw new IOException("Printer said: " + Ipp.statusText(r.status));
        return Caps.from(uri, r);
    }

    /** Picks the format the built-in driver will send. */
    public static String chooseFormat(Caps caps, Options o, Document d) throws IOException {
        if (!"auto".equals(o.format)) return o.format;
        if (d.pdfFile() != null && caps.supports(PDF)) return PDF;
        if (caps.supports(PWG)) return PWG;
        if (caps.supports(JPEG)) return JPEG;
        throw new IOException("This printer doesn't accept PDF, PWG raster or JPEG over Wi-Fi.\n"
                + "It says it accepts: " + caps.formats);
    }

    static int pickDpi(Caps caps, int wanted) {
        if (caps == null || caps.pwgDpis.isEmpty()) return wanted;
        int best = caps.pwgDpis.get(0);
        for (int d : caps.pwgDpis) if (Math.abs(d - wanted) < Math.abs(best - wanted)) best = d;
        return best;
    }

    /** Prints the whole document. Returns a short success message. */
    public static String print(Caps caps, Options o, Document d, File tmpDir, Progress p) throws IOException {
        String fmt = chooseFormat(caps, o, d);
        int pages = d.pageCount();
        if (pages <= 0) throw new IOException("Nothing to print");

        if (PDF.equals(fmt)) {
            if (d.pdfFile() == null) throw new IOException("PDF format chosen, but this isn't a PDF");
            p.update("Sending PDF…");
            return submit(caps, o, PDF, d.pdfFile(), p);
        }

        int dpi = PWG.equals(fmt) ? pickDpi(caps, o.dpi) : o.dpi;
        int pxW = Math.round(o.widthMm / 25.4f * dpi);
        int pxH = Math.round(o.heightMm / 25.4f * dpi);

        if (PWG.equals(fmt)) {
            boolean rgb = o.color && (caps == null || caps.pwgTypes.isEmpty() || caps.pwgTypes.contains("srgb_8")
                    || caps.pwgTypes.contains("sRGB_8"));
            File f = new File(tmpDir, "job.pwg");
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(f), 256 * 1024)) {
                Pwg.writeFileHeader(out);
                for (int i = 0; i < pages; i++) {
                    p.update("Preparing page " + (i + 1) + " of " + pages + "…");
                    Page pg = d.render(i, pxW, pxH);
                    Pwg.writePage(out, pg, dpi, o.widthMm / 25.4f * 72f, o.heightMm / 25.4f * 72f,
                            rgb ? Pwg.SRGB : Pwg.SGRAY, pages, o.quality, o.mediaType, o.media);
                    d.release(i);
                }
            }
            p.update("Sending " + pages + " page" + (pages > 1 ? "s" : "") + "…");
            try {
                return submit(caps, o, PWG, f, p);
            } finally {
                f.delete();
            }
        }

        if (JPEG.equals(fmt)) {
            String last = null;
            for (int i = 0; i < pages; i++) {
                File f = new File(tmpDir, "page" + i + ".jpg");
                p.update("Preparing page " + (i + 1) + " of " + pages + "…");
                try (OutputStream out = new BufferedOutputStream(new FileOutputStream(f))) {
                    d.writeJpeg(i, pxW, pxH, out);
                }
                d.release(i);
                p.update("Sending page " + (i + 1) + " of " + pages + "…");
                try {
                    last = submit(caps, o, JPEG, f, p);
                } finally {
                    f.delete();
                }
            }
            return last;
        }
        throw new IOException("Unknown format " + fmt);
    }

    /** Sends one file as one job. */
    static String submit(Caps caps, Options o, String fmt, File file, Progress p) throws IOException {
        if ("raw".equals(o.protocol)) {
            String host = hostOf(caps.uri);
            for (int c = 0; c < Math.max(1, o.copies); c++) rawSend(host, o.rawPort, file);
            return "Sent to printer (raw)";
        }
        int jobsNeeded = 1;
        boolean copiesAttr = o.copies > 1 && caps.copies;
        if (o.copies > 1 && !copiesAttr) jobsNeeded = o.copies;

        String msg = null;
        for (int j = 0; j < jobsNeeded; j++) {
            Ipp.Response r = Ipp.send(caps.uri, printJob(caps, o, fmt, copiesAttr, o.sendJobOptions), file);
            if (!r.ok() && o.sendJobOptions && (r.status == 0x040B || r.status == 0x0400)) {
                p.update("Retrying with basic settings…");
                r = Ipp.send(caps.uri, printJob(caps, o, fmt, false, false), file);
            }
            if (!r.ok()) throw new IOException("Printer refused the job: " + Ipp.statusText(r.status));
            int jobId = r.integer("job-id", -1);
            msg = waitForJob(caps.uri, jobId, p);
        }
        return msg;
    }

    static byte[] printJob(Caps caps, Options o, String fmt, boolean copiesAttr, boolean options) {
        Ipp.Request q = new Ipp.Request(Ipp.PRINT_JOB, caps.uri);
        q.string(Ipp.NAME, "job-name", o.jobName);
        q.string(Ipp.MIME, "document-format", fmt);
        if (options) {
            q.group(Ipp.JOB);
            if (copiesAttr) q.integer(Ipp.INTEGER, "copies", o.copies);
            if (caps.media.isEmpty() || caps.media.contains(o.media)) q.string(Ipp.KEYWORD, "media", o.media);
            String cm = o.color ? "color" : "monochrome";
            if (caps.colorModes.isEmpty() || caps.colorModes.contains(cm)) q.string(Ipp.KEYWORD, "print-color-mode", cm);
            if (caps.quality) q.integer(Ipp.ENUM, "print-quality", o.quality);
            if (JPEG.equals(fmt)) q.string(Ipp.KEYWORD, "print-scaling", "fit");
        }
        return q.bytes();
    }

    static String waitForJob(String uri, int jobId, Progress p) {
        if (jobId < 0) return "Sent to printer";
        long end = System.currentTimeMillis() + 120000;
        while (System.currentTimeMillis() < end) {
            try {
                Ipp.Request q = new Ipp.Request(Ipp.GET_JOB_ATTRIBUTES, uri);
                q.integer(Ipp.INTEGER, "job-id", jobId);
                q.string(Ipp.KEYWORD, "requested-attributes", "job-state", "job-state-reasons");
                Ipp.Response r = Ipp.send(uri, q.bytes(), null);
                int st = r.integer("job-state", 0);
                if (st == 9) return "Printed ✓";
                if (st == 7) return "Job was canceled on the printer";
                if (st == 8) return "Printer stopped the job: " + r.strings("job-state-reasons");
                if (st == 6) p.update("Printer paused: " + r.strings("job-state-reasons"));
                else if (st == 5) p.update("Printing…");
                else p.update("Waiting for printer…");
                if (st == 0) return "Sent to printer";
            } catch (IOException e) {
                return "Sent to printer";
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                return "Sent to printer";
            }
        }
        return "Sent to printer (still printing)";
    }

    static String hostOf(String uri) {
        String s = uri.replaceFirst("^[a-z]+://", "");
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        if (s.startsWith("[")) return s.substring(1, s.indexOf(']'));
        int colon = s.lastIndexOf(':');
        return colon > 0 ? s.substring(0, colon) : s;
    }

    static void rawSend(String host, int port, File f) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 6000);
            OutputStream out = s.getOutputStream();
            byte[] b = new byte[64 * 1024];
            try (InputStream in = new java.io.FileInputStream(f)) {
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            out.flush();
        }
    }
}
