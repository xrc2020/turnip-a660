package com.xrc.trackpad;

import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** One connection to the PC receiver. Sends one text command per line. */
final class Net {
    static final Net I = new Net();

    interface Listener {
        void onStatus(boolean connected, String message);
    }

    interface AuthResult {
        void done(boolean ok, String message);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>();

    private volatile Socket socket;
    private volatile boolean wanted;      // true while the control screen is open
    private volatile boolean connected;
    private volatile Listener listener;
    private Thread worker;
    private volatile int gen;            // bumps on every start/stop so old threads exit

    String host;
    int port;
    String pin;
    String name;

    private Net() {}

    void setListener(Listener l) {
        listener = l;
        if (l != null) l.onStatus(connected, connected ? "Connected" : "Connecting…");
    }

    boolean isConnected() {
        return connected;
    }

    /** Opens a socket and checks the PIN. Returns null when OK, otherwise the error text. */
    private static String open(Socket s, String host, int port, String pin) {
        try {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(host, port), 3000);
            s.setSoTimeout(4000);
            OutputStream out = s.getOutputStream();
            out.write(("AUTH " + pin + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String reply = in.readLine();
            if ("OK".equals(reply)) return null;
            if ("BAD".equals(reply)) return "BAD_PIN";
            return "No answer from PC";
        } catch (Exception e) {
            return "Can't reach PC (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** First connection from the PC list: checks the PIN, then keeps the link alive. */
    void start(final String name, final String host, final int port, final String pin, final AuthResult result) {
        stop();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Socket s = new Socket();
                final String err = open(s, host, port, pin);
                if (err != null) {
                    closeQuietly(s);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            result.done(false, err);
                        }
                    });
                    return;
                }
                Net.this.name = name;
                Net.this.host = host;
                Net.this.port = port;
                Net.this.pin = pin;
                wanted = true;
                socket = s;
                queue.clear();
                launchWorker(s);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        result.done(true, null);
                    }
                });
            }
        }).start();
    }

    private synchronized void launchWorker(final Socket first) {
        final int my = ++gen;
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                Socket s = first;
                while (alive(my)) {
                    if (s == null) {
                        s = new Socket();
                        String err = open(s, host, port, pin);
                        if (err != null) {
                            closeQuietly(s);
                            s = null;
                            status(false, "Reconnecting…");
                            sleep(1500);
                            continue;
                        }
                    }
                    socket = s;
                    connected = true;
                    status(true, "Connected");
                    pump(s, my);          // returns when the link breaks
                    connected = false;
                    closeQuietly(s);
                    s = null;
                    if (alive(my)) status(false, "Reconnecting…");
                }
                closeQuietly(s);
            }
        }, "trackpad-net");
        worker.start();
    }

    /** Writes queued commands until the socket fails. */
    private void pump(Socket s, int my) {
        try {
            s.setSoTimeout(0);
            OutputStream out = s.getOutputStream();
            // Drain the PC's replies (PONG) so its buffer never fills.
            final Socket rs = s;
            Thread reader = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BufferedReader in = new BufferedReader(new InputStreamReader(rs.getInputStream(), StandardCharsets.UTF_8));
                        while (in.readLine() != null) { /* ignore */ }
                    } catch (Exception ignored) {
                    }
                    closeQuietly(rs);
                }
            });
            reader.setDaemon(true);
            reader.start();

            StringBuilder batch = new StringBuilder();
            while (alive(my)) {
                String line = queue.poll(4, TimeUnit.SECONDS);
                if (line == null) line = "P"; // keep-alive
                batch.setLength(0);
                batch.append(line).append('\n');
                String more;
                while ((more = queue.poll()) != null) batch.append(more).append('\n');
                out.write(batch.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (Exception ignored) {
        }
    }

    private boolean alive(int my) {
        return wanted && gen == my;
    }

    void stop() {
        gen++;
        wanted = false;
        connected = false;
        closeQuietly(socket);
        socket = null;
        queue.clear();
    }

    /** Queue one command. Dropped while disconnected so nothing fires late. */
    void send(String line) {
        if (connected) queue.offer(line);
    }

    private void status(final boolean ok, final String msg) {
        main.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onStatus(ok, msg);
            }
        });
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private static void closeQuietly(Socket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (Exception ignored) {
        }
    }
}
