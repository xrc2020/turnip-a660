package com.xrc.babycam.core;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Small web server that runs on the tablet. Plain Java (no Android classes) so it
 * can be tested on a computer. Everything needs the PIN (HTTP Basic login).
 *
 *   /              web viewer page
 *   /stream        live video (MJPEG)
 *   /snapshot.jpg  one picture
 *   /audio.pcm     live sound (16 kHz, 16-bit, mono, little-endian)
 *   /status        JSON status
 *   /ctl?...       change settings (night=1, torch=1, cam=1, quality=0..2, record=1, motion=1, sens=0..2)
 *   /clips         JSON list of recordings
 *   /clip/NAME     a recording (AVI); add ?dl=1 to download it
 *   /delete?name=  delete a recording
 */
public final class CamServer {
    public static final int HTTP_PORT = 8080;
    public static final int DISCOVERY_PORT = 50510;
    public static final int SAMPLE_RATE = 16000;

    /** The camera side (Android) implements this. */
    public interface Backend {
        String statusJson();

        /** Applies settings from the query string, returns new status JSON. */
        String control(Map<String, String> q);

        /** Number of people watching video changed (start/stop encoding frames). */
        void videoViewers(int count);

        /** Number of people listening changed (start/stop the microphone). */
        void audioListeners(int count);

        void log(String msg);

        /** JSON list of recorded clips. */
        String clipsJson();

        /** The clip file, or null if there is no such clip. */
        java.io.File clipFile(String name);

        boolean deleteClip(String name);
    }

    private final Backend backend;
    private final String html;
    private volatile String pin;
    private volatile String name;

    private final Object frameLock = new Object();
    private byte[] frame;
    private long frameNo;

    private final CopyOnWriteArrayList<LinkedBlockingQueue<byte[]>> listeners = new CopyOnWriteArrayList<>();
    private int videoCount;

    private volatile boolean running;
    private ServerSocket server;
    private DatagramSocket discovery;

    public CamServer(Backend backend, String html, String pin, String name) {
        this.backend = backend;
        this.html = html;
        this.pin = pin;
        this.name = name;
    }

    public void setPin(String pin) {
        this.pin = pin;
    }

    // ---------------- Data in ----------------

    public void publishFrame(byte[] jpeg) {
        synchronized (frameLock) {
            frame = jpeg;
            frameNo++;
            frameLock.notifyAll();
        }
    }

    public void publishAudio(byte[] pcm) {
        for (LinkedBlockingQueue<byte[]> q : listeners) {
            if (!q.offer(pcm)) { // listener too slow: drop old audio, keep it live
                q.clear();
                q.offer(pcm);
            }
        }
    }

    // ---------------- Start / stop ----------------

    public void start() throws IOException {
        running = true;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new java.net.InetSocketAddress(HTTP_PORT));
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        final Socket s = server.accept();
                        Thread h = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                handle(s);
                            }
                        }, "babycam-client");
                        h.setDaemon(true);
                        h.start();
                    } catch (IOException e) {
                        if (running) backend.log("accept: " + e);
                    }
                }
            }
        }, "babycam-http");
        t.setDaemon(true);
        t.start();

        Thread d = new Thread(new Runnable() {
            @Override
            public void run() {
                discoveryLoop();
            }
        }, "babycam-discovery");
        d.setDaemon(true);
        d.start();
    }

    public void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        if (discovery != null) discovery.close();
        synchronized (frameLock) {
            frameLock.notifyAll();
        }
    }

    private void discoveryLoop() {
        try {
            discovery = new DatagramSocket(null);
            discovery.setReuseAddress(true);
            discovery.bind(new java.net.InetSocketAddress(DISCOVERY_PORT));
            byte[] buf = new byte[128];
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                discovery.receive(p);
                String msg = new String(p.getData(), 0, p.getLength(), "UTF-8").trim();
                if (msg.equals("BABYCAM_DISCOVER")) {
                    byte[] r = ("BABYCAM_HERE|" + name + "|" + HTTP_PORT).getBytes("UTF-8");
                    discovery.send(new DatagramPacket(r, r.length, p.getAddress(), p.getPort()));
                }
            }
        } catch (IOException e) {
            if (running) backend.log("discovery: " + e);
        }
    }

    // ---------------- HTTP ----------------

    private void handle(Socket s) {
        try {
            s.setSoTimeout(15000);
            s.setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(s.getInputStream());
            String requestLine = readLine(in);
            if (requestLine == null) return;
            Map<String, String> headers = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0) headers.put(line.substring(0, c).trim().toLowerCase(), line.substring(c + 1).trim());
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) return;
            String target = parts[1];
            String path = target;
            Map<String, String> query = new HashMap<>();
            int qm = target.indexOf('?');
            if (qm >= 0) {
                path = target.substring(0, qm);
                for (String kv : target.substring(qm + 1).split("&")) {
                    int eq = kv.indexOf('=');
                    if (eq > 0) query.put(dec(kv.substring(0, eq)), dec(kv.substring(eq + 1)));
                }
            }
            OutputStream out = s.getOutputStream();

            if (!authorized(headers.get("authorization"), query.get("pin"))) {
                send(out, "401 Unauthorized", "text/plain",
                        "WWW-Authenticate: Basic realm=\"Baby Cam - enter the PIN as password\"\r\n",
                        "Enter the PIN shown on the tablet (any user name).".getBytes("UTF-8"));
                return;
            }
            s.setSoTimeout(0);
            switch (path) {
                case "/":
                case "/index.html":
                    send(out, "200 OK", "text/html; charset=utf-8", "", html.getBytes("UTF-8"));
                    break;
                case "/status":
                    send(out, "200 OK", "application/json", "", backend.statusJson().getBytes("UTF-8"));
                    break;
                case "/ctl":
                    send(out, "200 OK", "application/json", "", backend.control(query).getBytes("UTF-8"));
                    break;
                case "/snapshot.jpg":
                    snapshot(out);
                    break;
                case "/stream":
                    stream(out, query.get("fps"));
                    break;
                case "/audio.pcm":
                    audio(out);
                    break;
                case "/clips":
                    send(out, "200 OK", "application/json", "", backend.clipsJson().getBytes("UTF-8"));
                    break;
                case "/delete":
                    boolean ok = backend.deleteClip(query.get("name"));
                    send(out, ok ? "200 OK" : "404 Not Found", "application/json", "", ("{\"ok\":" + ok + "}").getBytes("UTF-8"));
                    break;
                default:
                    if (path.startsWith("/clip/")) {
                        clip(out, dec(path.substring(6)), query.containsKey("dl"));
                    } else {
                        send(out, "404 Not Found", "text/plain", "", "Not found".getBytes("UTF-8"));
                    }
            }
        } catch (IOException ignored) {
        } catch (InterruptedException ignored) {
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private void clip(OutputStream out, String name, boolean download) throws IOException {
        java.io.File f = backend.clipFile(name);
        if (f == null) {
            send(out, "404 Not Found", "text/plain", "", "No such clip".getBytes("UTF-8"));
            return;
        }
        long len = f.length();
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: video/x-msvideo\r\nContent-Length: " + len
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n"
                + (download ? "Content-Disposition: attachment; filename=\"" + name + "\"\r\n" : "")
                + "\r\n").getBytes("UTF-8"));
        java.io.InputStream in = new java.io.FileInputStream(f);
        try {
            byte[] b = new byte[64 * 1024];
            long left = len;
            int n;
            while (left > 0 && (n = in.read(b, 0, (int) Math.min(b.length, left))) > 0) {
                out.write(b, 0, n);
                left -= n;
            }
            out.flush();
        } finally {
            in.close();
        }
    }

    private boolean authorized(String auth, String pinParam) {
        if (pinParam != null && pinParam.equals(pin)) return true;
        if (auth == null || !auth.startsWith("Basic ")) return false;
        try {
            String decoded = new String(Base64.decode(auth.substring(6).trim()), "UTF-8");
            int c = decoded.indexOf(':');
            String pass = c >= 0 ? decoded.substring(c + 1) : decoded;
            return pass.equals(pin);
        } catch (Exception e) {
            return false;
        }
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return s;
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') return sb.toString();
            if (c != '\r') sb.append((char) c);
            if (sb.length() > 8192) throw new IOException("line too long");
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static void send(OutputStream out, String status, String type, String extra, byte[] body) throws IOException {
        String h = "HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n" + extra + "\r\n";
        out.write(h.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private void viewers(int delta) {
        int n;
        synchronized (this) {
            videoCount += delta;
            n = videoCount;
        }
        backend.videoViewers(n);
    }

    private byte[] waitFrame(long after, long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (frameLock) {
            while (running && frameNo <= after) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) return null;
                frameLock.wait(left);
            }
            return frame;
        }
    }

    private void snapshot(OutputStream out) throws IOException, InterruptedException {
        long now;
        synchronized (frameLock) {
            now = frameNo;
        }
        viewers(+1);
        try {
            byte[] f = waitFrame(now, 4000);
            if (f == null) {
                send(out, "503 Service Unavailable", "text/plain", "", "Camera not ready".getBytes("UTF-8"));
            } else {
                send(out, "200 OK", "image/jpeg", "", f);
            }
        } finally {
            viewers(-1);
        }
    }

    private void stream(OutputStream out, String fpsParam) throws IOException, InterruptedException {
        long minGap = 0;
        try {
            if (fpsParam != null) minGap = 1000 / Math.max(1, Integer.parseInt(fpsParam));
        } catch (NumberFormatException ignored) {
        }
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=babycamframe\r\n"
                + "Cache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.flush();
        viewers(+1);
        try {
            long last;
            synchronized (frameLock) {
                last = frameNo - 1; // send the newest frame right away
            }
            long lastSent = 0;
            while (running) {
                byte[] f = waitFrame(last, 5000);
                if (f == null) continue; // camera paused; keep waiting
                synchronized (frameLock) {
                    last = frameNo;
                }
                long now = System.currentTimeMillis();
                if (now - lastSent < minGap) continue;
                lastSent = now;
                out.write(("--babycamframe\r\nContent-Type: image/jpeg\r\nContent-Length: " + f.length + "\r\n\r\n").getBytes("UTF-8"));
                out.write(f);
                out.write("\r\n".getBytes("UTF-8"));
                out.flush();
            }
        } finally {
            viewers(-1);
        }
    }

    private void audio(OutputStream out) throws IOException, InterruptedException {
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nX-Sample-Rate: " + SAMPLE_RATE
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
        out.flush();
        LinkedBlockingQueue<byte[]> q = new LinkedBlockingQueue<>(40); // ~2 s
        listeners.add(q);
        backend.audioListeners(listeners.size());
        try {
            while (running) {
                byte[] b = q.poll(3, TimeUnit.SECONDS);
                if (b == null) {
                    out.write(new byte[320]); // 10 ms of silence keeps the connection alive
                } else {
                    out.write(b);
                }
                out.flush();
            }
        } finally {
            listeners.remove(q);
            backend.audioListeners(listeners.size());
        }
    }

    /** Tiny Base64 decoder (java.util.Base64 is missing on old Android). */
    static final class Base64 {
        static byte[] decode(String s) {
            s = s.replace("=", "");
            byte[] out = new byte[s.length() * 3 / 4];
            int buf = 0, bits = 0, o = 0;
            for (int i = 0; i < s.length(); i++) {
                int v = val(s.charAt(i));
                if (v < 0) continue;
                buf = (buf << 6) | v;
                bits += 6;
                if (bits >= 8) {
                    bits -= 8;
                    if (o < out.length) out[o++] = (byte) ((buf >> bits) & 0xFF);
                }
            }
            byte[] r = new byte[o];
            System.arraycopy(out, 0, r, 0, o);
            return r;
        }

        private static int val(char c) {
            if (c >= 'A' && c <= 'Z') return c - 'A';
            if (c >= 'a' && c <= 'z') return c - 'a' + 26;
            if (c >= '0' && c <= '9') return c - '0' + 52;
            if (c == '+' || c == '-') return 62;
            if (c == '/' || c == '_') return 63;
            return -1;
        }
    }
}
