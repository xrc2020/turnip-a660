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
            if (!uri.startsWith("ipp://") && !uri.startsWith("ipps://")) throw first;
            String host = Model.hostOf(uri);
            // Same printer, other common addresses: secure (ipps) first, then other paths.
            String[] alts = {
                    "ipps://" + host + ":631/ipp/print",
                    "ipps://" + host + ":443/ipp/print",
                    "ipp://" + host + ":631/ipp/print",
                    "ipp://" + host + ":631/ipp/printer",
                    "ipp://" + host + ":631/ipp",
                    "ipp://" + host + ":80/ipp/print",
            };
            boolean refused = first instanceof java.net.ConnectException
                    || first instanceof java.net.NoRouteToHostException
                    || first instanceof java.net.SocketTimeoutException && String.valueOf(first.getMessage()).contains("connect");
            for (String alt : alts) {
                if (alt.equals(uri)) continue;
                if (refused && alt.contains(":631/")) continue; // port 631 itself is unreachable
                try {
                    return Printing.query(alt);
                } catch (IOException ignored) {
                }
            }
            throw new IOException(why(first));
        }
    }

    /** Short, human message for a network error. */
    static String why(Exception e) {
        String m = String.valueOf(e.getMessage());
        if (e instanceof java.net.SocketTimeoutException) return "No answer from printer (timeout)";
        if (e instanceof java.net.ConnectException) return "Printer refused the connection (" + m + ")";
        if (e instanceof java.net.NoRouteToHostException) return "Can't reach that address from this phone";
        return e.getClass().getSimpleName() + ": " + m;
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
