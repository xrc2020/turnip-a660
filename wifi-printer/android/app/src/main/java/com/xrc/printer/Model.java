package com.xrc.printer;

import android.content.Context;
import android.content.SharedPreferences;

import com.xrc.printer.core.Printing;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Saved printers, paper sizes and driver profiles. */
final class Model {
    private Model() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("printer", Context.MODE_PRIVATE);
    }

    // ---------------- Printers ----------------

    static final class Printer {
        String name;
        String uri;          // ipp://host:631/ipp/print  or  raw://host:9100
        String ssid;         // Wi-Fi Direct network name (null for normal Wi-Fi)
        String password;     // Wi-Fi Direct password
        String p2pAddress;   // Wi-Fi Direct peer MAC (P2P mode)
        String model;

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("uri", uri);
            if (ssid != null) o.put("ssid", ssid);
            if (password != null) o.put("password", password);
            if (p2pAddress != null) o.put("p2p", p2pAddress);
            if (model != null) o.put("model", model);
            return o;
        }

        static Printer from(JSONObject o) {
            Printer p = new Printer();
            p.name = o.optString("name", "Printer");
            p.uri = o.optString("uri", "");
            p.ssid = o.has("ssid") ? o.optString("ssid") : null;
            p.password = o.has("password") ? o.optString("password") : null;
            p.p2pAddress = o.has("p2p") ? o.optString("p2p") : null;
            p.model = o.has("model") ? o.optString("model") : null;
            return p;
        }

        boolean isDirect() {
            return ssid != null || p2pAddress != null;
        }
    }

    static List<Printer> printers(Context c) {
        List<Printer> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("printers", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Printer.from(a.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
        return out;
    }

    static void savePrinter(Context c, Printer p) {
        List<Printer> all = printers(c);
        JSONArray a = new JSONArray();
        try {
            a.put(p.json());
            for (Printer q : all) if (!q.uri.equals(p.uri)) a.put(q.json());
        } catch (JSONException ignored) {
        }
        prefs(c).edit().putString("printers", a.toString()).putString("selected", p.uri).apply();
    }

    static void forgetPrinter(Context c, String uri) {
        JSONArray a = new JSONArray();
        try {
            for (Printer q : printers(c)) if (!q.uri.equals(uri)) a.put(q.json());
        } catch (JSONException ignored) {
        }
        SharedPreferences.Editor e = prefs(c).edit().putString("printers", a.toString());
        if (uri.equals(prefs(c).getString("selected", ""))) e.remove("selected");
        e.apply();
    }

    static Printer selected(Context c) {
        String uri = prefs(c).getString("selected", null);
        List<Printer> all = printers(c);
        for (Printer p : all) if (p.uri.equals(uri)) return p;
        return all.isEmpty() ? null : all.get(0);
    }

    static Printer byUri(Context c, String uri) {
        for (Printer p : printers(c)) if (p.uri.equals(uri)) return p;
        return null;
    }

    // ---------------- Paper ----------------

    static final class Paper {
        final String label, keyword;
        final float wMm, hMm;

        Paper(String label, String keyword, float wMm, float hMm) {
            this.label = label;
            this.keyword = keyword;
            this.wMm = wMm;
            this.hMm = hMm;
        }
    }

    static final Paper[] PAPERS = {
            new Paper("A4", "iso_a4_210x297mm", 210, 297),
            new Paper("Letter", "na_letter_8.5x11in", 215.9f, 279.4f),
            new Paper("Legal", "na_legal_8.5x14in", 215.9f, 355.6f),
            new Paper("A5", "iso_a5_148x210mm", 148, 210),
            new Paper("4x6 photo", "na_index-4x6_4x6in", 101.6f, 152.4f),
            new Paper("5x7 photo", "na_5x7_5x7in", 127, 177.8f),
            new Paper("A6", "iso_a6_105x148mm", 105, 148),
    };

    /** Closest paper for a size in mm (used by Android's print menu). */
    static Paper paperFor(float wMm, float hMm) {
        float w = Math.min(wMm, hMm), h = Math.max(wMm, hMm);
        Paper best = PAPERS[0];
        float bestD = Float.MAX_VALUE;
        for (Paper p : PAPERS) {
            float d = Math.abs(p.wMm - w) + Math.abs(p.hMm - h);
            if (d < bestD) {
                bestD = d;
                best = p;
            }
        }
        return best;
    }

    // ---------------- Driver profiles ----------------

    /** A "driver": how to talk to a printer and what to send it. Importable as JSON. */
    static final class Driver {
        String name = "Auto (recommended)";
        String protocol = "ipp";
        int port = 0;
        String path = "";
        String format = "auto";
        int dpi = 300;
        int quality = 4;
        float marginMm = 4;
        String mediaType = "stationery";
        boolean sendOptions = true;
        boolean builtIn;

        static Driver from(JSONObject o) {
            Driver d = new Driver();
            d.name = o.optString("name", "Imported driver");
            d.protocol = o.optString("protocol", "ipp").toLowerCase();
            d.port = o.optInt("port", 0);
            d.path = o.optString("path", "");
            d.format = normFormat(o.optString("format", "auto"));
            d.dpi = o.optInt("dpi", 300);
            String q = o.optString("quality", "normal").toLowerCase();
            d.quality = q.equals("draft") ? 3 : q.equals("high") ? 5 : 4;
            d.marginMm = (float) o.optDouble("margins_mm", 4);
            d.mediaType = o.optString("media_type", "stationery");
            d.sendOptions = o.optBoolean("send_options", true);
            return d;
        }

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("name", name);
            o.put("protocol", protocol);
            if (port > 0) o.put("port", port);
            if (!path.isEmpty()) o.put("path", path);
            o.put("format", format);
            o.put("dpi", dpi);
            o.put("quality", quality == 3 ? "draft" : quality == 5 ? "high" : "normal");
            o.put("margins_mm", marginMm);
            o.put("media_type", mediaType);
            o.put("send_options", sendOptions);
            return o;
        }

        String summary() {
            String f = format.equals("auto") ? "auto format" : format.replace("image/", "").replace("application/", "");
            return protocol.toUpperCase() + " · " + f + " · " + dpi + " dpi";
        }

        void apply(Printing.Options o) {
            o.protocol = protocol;
            o.format = format;
            o.dpi = dpi;
            o.quality = quality;
            o.mediaType = mediaType;
            o.sendJobOptions = sendOptions;
            if (port > 0) o.rawPort = port;
        }
    }

    static String normFormat(String f) {
        f = f.toLowerCase().trim();
        if (f.equals("pdf")) return Printing.PDF;
        if (f.equals("pwg") || f.equals("pwg-raster") || f.equals("raster")) return Printing.PWG;
        if (f.equals("jpg") || f.equals("jpeg")) return Printing.JPEG;
        return f;
    }

    static List<Driver> builtInDrivers() {
        List<Driver> out = new ArrayList<>();
        Driver d = new Driver();
        d.builtIn = true;
        out.add(d);

        d = new Driver();
        d.name = "Epson · standard (360 dpi raster)";
        d.format = Printing.PWG;
        d.dpi = 360;
        d.builtIn = true;
        out.add(d);

        d = new Driver();
        d.name = "Epson · photo (720 dpi, high quality)";
        d.format = Printing.PWG;
        d.dpi = 720;
        d.quality = 5;
        d.mediaType = "photographic-glossy";
        d.marginMm = 3;
        d.builtIn = true;
        out.add(d);

        d = new Driver();
        d.name = "Send as JPEG";
        d.format = Printing.JPEG;
        d.builtIn = true;
        out.add(d);

        d = new Driver();
        d.name = "Send PDF directly";
        d.format = Printing.PDF;
        d.builtIn = true;
        out.add(d);

        d = new Driver();
        d.name = "Basic (for picky printers)";
        d.sendOptions = false;
        d.builtIn = true;
        out.add(d);
        return out;
    }

    static List<Driver> allDrivers(Context c) {
        List<Driver> out = builtInDrivers();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("drivers", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(Driver.from(a.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
        return out;
    }

    /** Imports one driver object or an array of them. Returns how many were added. */
    static int importDrivers(Context c, String json) throws JSONException {
        json = json.trim();
        List<JSONObject> list = new ArrayList<>();
        if (json.startsWith("[")) {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) list.add(a.getJSONObject(i));
        } else {
            list.add(new JSONObject(json));
        }
        JSONArray saved = new JSONArray(prefs(c).getString("drivers", "[]"));
        JSONArray out = new JSONArray();
        for (int i = 0; i < saved.length(); i++) {
            JSONObject s = saved.getJSONObject(i);
            boolean replaced = false;
            for (JSONObject n : list) if (n.optString("name").equals(s.optString("name"))) replaced = true;
            if (!replaced) out.put(s);
        }
        for (JSONObject n : list) {
            Driver d = Driver.from(n); // validates + normalises
            if (!d.protocol.equals("ipp") && !d.protocol.equals("raw")) {
                throw new JSONException("protocol must be \"ipp\" or \"raw\"");
            }
            out.put(d.json());
        }
        prefs(c).edit().putString("drivers", out.toString()).apply();
        return list.size();
    }

    static void deleteDriver(Context c, String name) {
        try {
            JSONArray saved = new JSONArray(prefs(c).getString("drivers", "[]"));
            JSONArray out = new JSONArray();
            for (int i = 0; i < saved.length(); i++) {
                if (!saved.getJSONObject(i).optString("name").equals(name)) out.put(saved.getJSONObject(i));
            }
            prefs(c).edit().putString("drivers", out.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    static Driver currentDriver(Context c) {
        String name = prefs(c).getString("driver", "");
        for (Driver d : allDrivers(c)) if (d.name.equals(name)) return d;
        return builtInDrivers().get(0);
    }

    static final String TEMPLATE = "{\n"
            + "  \"name\": \"My Epson (photo 720dpi)\",\n"
            + "  \"protocol\": \"ipp\",\n"
            + "  \"format\": \"pwg\",\n"
            + "  \"dpi\": 720,\n"
            + "  \"quality\": \"high\",\n"
            + "  \"margins_mm\": 3,\n"
            + "  \"media_type\": \"photographic-glossy\",\n"
            + "  \"send_options\": true\n"
            + "}\n\n"
            + "protocol: ipp or raw (raw = port 9100)\n"
            + "format: auto, pdf, pwg, jpeg\n"
            + "quality: draft, normal, high\n";

    /** Turns the driver + printer into the URI to use (raw drivers switch to port 9100). */
    static String uriFor(Printer p, Driver d) {
        String host = hostOf(p.uri);
        if (d.protocol.equals("raw")) return "raw://" + host + ":" + (d.port > 0 ? d.port : 9100);
        if (p.uri.startsWith("raw://")) return "ipp://" + host + ":631/ipp/print";
        if (d.port > 0 || !d.path.isEmpty()) {
            int port = d.port > 0 ? d.port : 631;
            String path = d.path.isEmpty() ? "/ipp/print" : (d.path.startsWith("/") ? d.path : "/" + d.path);
            return "ipp://" + host + ":" + port + path;
        }
        return p.uri;
    }

    static String hostOf(String uri) {
        String s = uri.replaceFirst("^[a-z]+://", "");
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        if (s.startsWith("[")) return s.substring(0, s.indexOf(']') + 1);
        int colon = s.lastIndexOf(':');
        return colon > 0 ? s.substring(0, colon) : s;
    }
}
