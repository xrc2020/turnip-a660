package com.xrc.printer;

import android.content.Context;

import com.xrc.printer.core.Printing;

import java.io.IOException;

/** Runs a print job (blocking - call from a background thread). */
final class Jobs {
    private Jobs() {}

    /** Asks the printer what it supports, trying the usual IPP paths. */
    static Printing.Caps query(String uri) throws IOException {
        try {
            return Printing.query(uri);
        } catch (IOException first) {
            if (!uri.startsWith("ipp://")) throw first;
            String host = Model.hostOf(uri);
            String rest = uri.substring(6 + host.length());
            String port = rest.startsWith(":") ? rest.substring(0, rest.indexOf('/') < 0 ? rest.length() : rest.indexOf('/')) : ":631";
            for (String path : new String[]{"/ipp/print", "/ipp/printer", "/ipp", "/"}) {
                String alt = "ipp://" + host + port + path;
                if (alt.equals(uri)) continue;
                try {
                    return Printing.query(alt);
                } catch (IOException ignored) {
                }
            }
            throw first;
        }
    }

    /** Finds an IPP printer at a bare IP address. */
    static Printing.Caps probeHost(String host) throws IOException {
        return query("ipp://" + host + ":631/ipp/print");
    }

    static String run(Context c, Model.Printer printer, Model.Driver driver, Printing.Options o,
                      Printing.Document doc, Printing.Progress p) throws IOException {
        String uri = Model.uriFor(printer, driver);
        Printing.Caps caps;
        if (uri.startsWith("raw://")) {
            caps = new Printing.Caps();
            caps.uri = uri;
            if ("auto".equals(o.format)) o.format = doc.pdfFile() != null ? Printing.PDF : Printing.PWG;
        } else {
            p.update("Checking printer…");
            try {
                caps = query(uri);
            } catch (IOException e) {
                throw new IOException("Can't reach the printer. Is it on and on the same Wi-Fi?\n(" + e.getMessage() + ")");
            }
        }
        return Printing.print(caps, o, doc, c.getCacheDir(), p);
    }
}
