package com.xrc.printer.core;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal IPP/2.0 client (RFC 8010/8011). This is the "driver-less" language
 * that Epson, Canon, HP and Brother Wi-Fi printers understand.
 * Pure Java so it can be tested off the phone.
 */
public final class Ipp {
    // Operations
    public static final int PRINT_JOB = 0x0002;
    public static final int GET_JOB_ATTRIBUTES = 0x0009;
    public static final int GET_PRINTER_ATTRIBUTES = 0x000B;

    // Group tags
    static final int OPERATION = 0x01, JOB = 0x02, END = 0x03, PRINTER = 0x04;

    // Value tags
    public static final int INTEGER = 0x21, BOOLEAN = 0x22, ENUM = 0x23, RESOLUTION = 0x32, RANGE = 0x33,
            TEXT = 0x41, NAME = 0x42, KEYWORD = 0x44, URI = 0x45, CHARSET = 0x47, LANGUAGE = 0x48, MIME = 0x49;

    private static int requestIds = 1;

    private Ipp() {}

    /** An IPP resolution value. */
    public static final class Resolution {
        public final int x, y, units; // units 3 = dots per inch

        Resolution(int x, int y, int units) {
            this.x = x;
            this.y = y;
            this.units = units;
        }

        public int dpi() {
            return units == 4 ? Math.round(x * 2.54f) : x;
        }

        @Override
        public String toString() {
            return x + "x" + y + (units == 4 ? "dpcm" : "dpi");
        }
    }

    /** Request builder. */
    public static final class Request {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        private final DataOutputStream out = new DataOutputStream(buf);
        private int group = -1;

        public Request(int operation, String printerUri) {
            try {
                out.writeShort(0x0200);
                out.writeShort(operation);
                out.writeInt(requestIds++);
            } catch (IOException ignored) {
            }
            group(OPERATION);
            string(CHARSET, "attributes-charset", "utf-8");
            string(LANGUAGE, "attributes-natural-language", "en");
            string(URI, "printer-uri", printerUri);
            string(NAME, "requesting-user-name", "android");
        }

        public Request group(int tag) {
            if (tag != group) {
                buf.write(tag);
                group = tag;
            }
            return this;
        }

        private void header(int tag, String name) throws IOException {
            byte[] n = name.getBytes(StandardCharsets.UTF_8);
            out.writeByte(tag);
            out.writeShort(n.length);
            out.write(n);
        }

        public Request string(int tag, String name, String... values) {
            try {
                for (int i = 0; i < values.length; i++) {
                    header(tag, i == 0 ? name : "");
                    byte[] v = values[i].getBytes(StandardCharsets.UTF_8);
                    out.writeShort(v.length);
                    out.write(v);
                }
            } catch (IOException ignored) {
            }
            return this;
        }

        public Request integer(int tag, String name, int value) {
            try {
                header(tag, name);
                out.writeShort(4);
                out.writeInt(value);
            } catch (IOException ignored) {
            }
            return this;
        }

        public byte[] bytes() {
            buf.write(END);
            return buf.toByteArray();
        }
    }

    /** Parsed response: status code plus all attributes (all groups merged, first group wins). */
    public static final class Response {
        public int status;
        public final Map<String, List<Object>> attrs = new LinkedHashMap<>();

        public boolean ok() {
            return status >= 0 && status < 0x0100;
        }

        public String str(String name) {
            List<Object> v = attrs.get(name);
            return v == null || v.isEmpty() ? null : String.valueOf(v.get(0));
        }

        public int integer(String name, int def) {
            List<Object> v = attrs.get(name);
            if (v == null || v.isEmpty() || !(v.get(0) instanceof Integer)) return def;
            return (Integer) v.get(0);
        }

        public List<String> strings(String name) {
            List<String> out = new ArrayList<>();
            List<Object> v = attrs.get(name);
            if (v != null) for (Object o : v) if (!(o instanceof Ipp.Collection)) out.add(String.valueOf(o));
            return out;
        }

        public List<Object> values(String name) {
            List<Object> v = attrs.get(name);
            return v == null ? new ArrayList<Object>() : v;
        }
    }

    /** Placeholder for collection values (we skip their contents). */
    public static final class Collection {
        @Override
        public String toString() {
            return "{collection}";
        }
    }

    public static Response parse(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(raw);
        Response r = new Response();
        in.readUnsignedShort(); // version
        r.status = in.readUnsignedShort();
        in.readInt(); // request id
        String last = null;
        int depth = 0; // collection nesting
        while (true) {
            int tag = in.read();
            if (tag < 0 || tag == END) break;
            if (tag < 0x10) { // new group
                last = null;
                continue;
            }
            int nameLen = in.readUnsignedShort();
            byte[] nb = new byte[nameLen];
            in.readFully(nb);
            int valLen = in.readUnsignedShort();
            byte[] vb = new byte[valLen];
            in.readFully(vb);

            if (tag == 0x34) { // begCollection
                if (depth == 0) {
                    String name = nameLen > 0 ? new String(nb, StandardCharsets.UTF_8) : last;
                    if (name != null) {
                        if (nameLen > 0 && !r.attrs.containsKey(name)) r.attrs.put(name, new ArrayList<Object>());
                        if (r.attrs.containsKey(name)) r.attrs.get(name).add(new Collection());
                        last = name;
                    }
                }
                depth++;
                continue;
            }
            if (tag == 0x37) { // endCollection
                depth = Math.max(0, depth - 1);
                continue;
            }
            if (depth > 0) continue; // inside a collection: skip members

            String name = nameLen > 0 ? new String(nb, StandardCharsets.UTF_8) : last;
            if (name == null) continue;
            Object value = decode(tag, vb);
            List<Object> list = r.attrs.get(name);
            if (list == null) {
                list = new ArrayList<>();
                r.attrs.put(name, list);
            } else if (nameLen > 0) {
                // Same attribute name again in a later group: keep the first.
                last = null;
                continue;
            }
            list.add(value);
            last = name;
        }
        return r;
    }

    private static Object decode(int tag, byte[] v) {
        switch (tag) {
            case INTEGER:
            case ENUM:
                return v.length == 4 ? ((v[0] & 0xFF) << 24) | ((v[1] & 0xFF) << 16) | ((v[2] & 0xFF) << 8) | (v[3] & 0xFF) : 0;
            case BOOLEAN:
                return v.length > 0 && v[0] != 0;
            case RESOLUTION:
                if (v.length == 9) {
                    int x = ((v[0] & 0xFF) << 24) | ((v[1] & 0xFF) << 16) | ((v[2] & 0xFF) << 8) | (v[3] & 0xFF);
                    int y = ((v[4] & 0xFF) << 24) | ((v[5] & 0xFF) << 16) | ((v[6] & 0xFF) << 8) | (v[7] & 0xFF);
                    return new Resolution(x, y, v[8]);
                }
                return null;
            case RANGE:
                return "range";
            default:
                if (tag >= 0x10 && tag < 0x20) return "(none)";
                return new String(v, StandardCharsets.UTF_8);
        }
    }

    /** Turns ipp://host:port/path into the http:// URL the request is POSTed to. */
    public static String httpUrl(String ippUri) {
        if (ippUri.startsWith("ipps://")) {
            String rest = ippUri.substring(7);
            int slash = rest.indexOf('/');
            String hostPort = slash < 0 ? rest : rest.substring(0, slash);
            String path = slash < 0 ? "/" : rest.substring(slash);
            if (!hostPort.contains(":") || hostPort.endsWith("]")) hostPort += ":631";
            return "https://" + hostPort + path;
        }
        if (ippUri.startsWith("ipp://")) {
            String rest = ippUri.substring(6);
            int slash = rest.indexOf('/');
            String hostPort = slash < 0 ? rest : rest.substring(0, slash);
            String path = slash < 0 ? "/" : rest.substring(slash);
            if (!hostPort.contains(":") || hostPort.endsWith("]")) hostPort += ":631";
            return "http://" + hostPort + path;
        }
        return ippUri;
    }

    /** Sends a request with an optional document file after it. */
    public static Response send(String ippUri, byte[] request, File document) throws IOException {
        return send(ippUri, request, document, document == null ? 10000 : 180000);
    }

    public static Response send(String ippUri, byte[] request, File document, int readTimeoutMs) throws IOException {
        URL url = new URL(httpUrl(ippUri));
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        if (c instanceof javax.net.ssl.HttpsURLConnection) trustLocalPrinter((javax.net.ssl.HttpsURLConnection) c);
        try {
            c.setConnectTimeout(5000);
            c.setReadTimeout(readTimeoutMs);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/ipp");
            long len = request.length + (document == null ? 0 : document.length());
            c.setFixedLengthStreamingMode(len);
            OutputStream out = c.getOutputStream();
            out.write(request);
            if (document != null) {
                byte[] b = new byte[64 * 1024];
                try (InputStream f = new FileInputStream(document)) {
                    int n;
                    while ((n = f.read(b)) > 0) out.write(b, 0, n);
                }
            }
            out.flush();
            int code = c.getResponseCode();
            if (code == 426) throw new IOException("HTTP 426 (printer wants a secure connection)");
            if (code != 200) throw new IOException("Printer answered HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                return parse(in);
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * Printers use self-made (self-signed) certificates for https, so normal
     * certificate checks always fail. Only used for printer addresses on your own network.
     */
    private static void trustLocalPrinter(javax.net.ssl.HttpsURLConnection c) {
        try {
            javax.net.ssl.TrustManager[] all = {new javax.net.ssl.X509TrustManager() {
                @Override
                public void checkClientTrusted(java.security.cert.X509Certificate[] a, String b) {
                }

                @Override
                public void checkServerTrusted(java.security.cert.X509Certificate[] a, String b) {
                }

                @Override
                public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                    return new java.security.cert.X509Certificate[0];
                }
            }};
            javax.net.ssl.SSLContext ctx = javax.net.ssl.SSLContext.getInstance("TLS");
            ctx.init(null, all, new java.security.SecureRandom());
            c.setSSLSocketFactory(ctx.getSocketFactory());
            c.setHostnameVerifier(new javax.net.ssl.HostnameVerifier() {
                @Override
                public boolean verify(String h, javax.net.ssl.SSLSession s) {
                    return true;
                }
            });
        } catch (Exception ignored) {
        }
    }

    public static Response getPrinterAttributes(String ippUri) throws IOException {
        Request r = new Request(GET_PRINTER_ATTRIBUTES, ippUri);
        r.string(KEYWORD, "requested-attributes", "all");
        return send(ippUri, r.bytes(), null);
    }

    public static String statusText(int s) {
        switch (s) {
            case 0x0400: return "bad request";
            case 0x0401: return "forbidden";
            case 0x0402: return "needs login";
            case 0x0406: return "not found";
            case 0x040A: return "file type not supported";
            case 0x040B: return "setting not supported";
            case 0x0500: return "printer internal error";
            case 0x0502: return "printer is busy";
            case 0x0507: return "printer is busy";
            default: return "error 0x" + Integer.toHexString(s);
        }
    }
}
