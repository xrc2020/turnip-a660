package com.xrc.printer;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pDeviceList;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finds printers: on the current Wi-Fi (mDNS/Bonjour) and over Wi-Fi Direct. */
final class Finder {
    static final class Found {
        String name, uri, kind, ssid, p2p;
    }

    interface Listener {
        void found(Found f);

        void done(String message);
    }

    interface Connected {
        /** host = printer IP, or null with an error message. */
        void result(String host, String error);
    }

    private final Handler MAIN = new Handler(Looper.getMainLooper());

    // ---------------- Printers on this Wi-Fi ----------------

    private final Context ctx;
    private NsdManager nsd;
    private final ArrayDeque<NsdServiceInfo> toResolve = new ArrayDeque<>();
    private boolean resolving;
    private final Set<String> seen = new HashSet<>();
    private NsdManager.DiscoveryListener ippListener, rawListener;
    private Listener listener;

    Finder(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    void searchWifi(Listener l) {
        stop();
        listener = l;
        seen.clear();
        toResolve.clear();
        resolving = false;
        nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        ippListener = discovery();
        rawListener = discovery();
        try {
            nsd.discoverServices("_ipp._tcp", NsdManager.PROTOCOL_DNS_SD, ippListener);
            nsd.discoverServices("_pdl-datastream._tcp", NsdManager.PROTOCOL_DNS_SD, rawListener);
        } catch (Exception e) {
            l.done("Search failed: " + e.getMessage());
            return;
        }
        scanSubnet();
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                Listener cur = listener;
                stop();
                if (cur != null) cur.done(seen.isEmpty() ? "No printers found on this Wi-Fi. Try Add by IP." : null);
            }
        }, 12000);
    }

    /** Shows a result once per address (main thread). */
    private void post(final Found f, final String key) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (listener == null || seen.contains(key)) return;
                seen.add(key);
                listener.found(f);
            }
        });
    }

    /**
     * Knocks on port 631 (IPP) of every address on this Wi-Fi. Finds printers even when
     * the router blocks Bonjour/mDNS, and always gives a normal IPv4 address.
     */
    private void scanSubnet() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.net.Inet4Address me = null;
                try {
                    ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                    Network n = cm.getActiveNetwork();
                    LinkProperties lp = n == null ? null : cm.getLinkProperties(n);
                    if (lp != null) {
                        for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                            if (la.getAddress() instanceof java.net.Inet4Address) me = (java.net.Inet4Address) la.getAddress();
                        }
                    }
                } catch (Exception ignored) {
                }
                if (me == null) return;
                final byte[] base = me.getAddress();
                final int self = base[3] & 0xFF;
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(48);
                for (int i = 1; i < 255; i++) {
                    if (i == self) continue;
                    final int last = i;
                    pool.execute(new Runnable() {
                        @Override
                        public void run() {
                            String ip = (base[0] & 0xFF) + "." + (base[1] & 0xFF) + "." + (base[2] & 0xFF) + "." + last;
                            if (!portOpen(ip, 631)) return;
                            Found f = new Found();
                            try {
                                com.xrc.printer.core.Printing.Caps caps = Jobs.query("ipp://" + ip + ":631/ipp/print");
                                f.name = caps.model;
                                f.uri = caps.uri;
                            } catch (Exception e) {
                                f.name = "Printer at " + ip;
                                f.uri = "ipp://" + ip + ":631/ipp/print";
                            }
                            f.kind = "Wi-Fi · " + ip;
                            post(f, ip + "#ipp");
                        }
                    });
                }
                pool.shutdown();
            }
        }).start();
    }

    private static boolean portOpen(String ip, int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(ip, port), 600);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    void stop() {
        MAIN.removeCallbacksAndMessages(null);
        if (nsd != null) {
            try {
                if (ippListener != null) nsd.stopServiceDiscovery(ippListener);
            } catch (Exception ignored) {
            }
            try {
                if (rawListener != null) nsd.stopServiceDiscovery(rawListener);
            } catch (Exception ignored) {
            }
        }
        ippListener = rawListener = null;
        listener = null;
    }

    private NsdManager.DiscoveryListener discovery() {
        return new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String t, int e) {
            }

            @Override
            public void onStopDiscoveryFailed(String t, int e) {
            }

            @Override
            public void onDiscoveryStarted(String t) {
            }

            @Override
            public void onDiscoveryStopped(String t) {
            }

            @Override
            public void onServiceFound(final NsdServiceInfo info) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        toResolve.add(info);
                        resolveNext();
                    }
                });
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
            }
        };
    }

    /** Android can only resolve one service at a time, so queue them. */
    @SuppressWarnings("deprecation")
    private void resolveNext() {
        if (resolving || toResolve.isEmpty() || nsd == null) return;
        resolving = true;
        final NsdServiceInfo next = toResolve.poll();
        nsd.resolveService(next, new NsdManager.ResolveListener() {
            @Override
            public void onResolveFailed(NsdServiceInfo i, int e) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        resolving = false;
                        resolveNext();
                    }
                });
            }

            @Override
            public void onServiceResolved(final NsdServiceInfo i) {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        resolving = false;
                        handleResolved(i);
                        resolveNext();
                    }
                });
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void handleResolved(NsdServiceInfo i) {
        InetAddress a = i.getHost();
        if (a == null || listener == null) return;
        if (a instanceof Inet6Address) return; // the network scan finds its IPv4 address instead
        String host = a.getHostAddress();
        boolean raw = i.getServiceType().contains("pdl-datastream");
        String uri;
        if (raw) {
            uri = "raw://" + host + ":" + i.getPort();
        } else {
            String rp = "ipp/print";
            Map<String, byte[]> txt = i.getAttributes();
            if (txt != null && txt.get("rp") != null) rp = new String(txt.get("rp"), StandardCharsets.UTF_8);
            uri = "ipp://" + host + ":" + i.getPort() + "/" + rp;
        }
        String key = host + (raw ? "#raw" : "#ipp");
        if (seen.contains(key)) return;
        // Prefer IPP; only show raw-only printers.
        if (raw && seen.contains(host + "#ipp")) return;
        seen.add(key);
        Found f = new Found();
        f.name = i.getServiceName();
        f.uri = uri;
        f.kind = raw ? "Wi-Fi · raw port " + i.getPort() : "Wi-Fi · " + host;
        listener.found(f);
    }

    // ---------------- Wi-Fi Direct ----------------

    private WifiP2pManager p2p;
    private WifiP2pManager.Channel channel;
    private BroadcastReceiver p2pReceiver;
    private static ConnectivityManager.NetworkCallback directCallback;

    @SuppressLint("MissingPermission")
    void searchDirect(final Listener l) {
        final Set<String> shown = new HashSet<>();
        listener = l;

        // 1) Printer access points named DIRECT-xx-EPSON-... (Epson "Wi-Fi Direct" / Simple AP)
        final WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
        final Runnable showScan = new Runnable() {
            @Override
            public void run() {
                try {
                    List<ScanResult> res = wm.getScanResults();
                    for (ScanResult r : res) {
                        @SuppressWarnings("deprecation") String ssid = r.SSID;
                        if (ssid == null || !ssid.toUpperCase().startsWith("DIRECT-")) continue;
                        if (!shown.add("ssid:" + ssid)) continue;
                        Found f = new Found();
                        f.name = ssid;
                        f.ssid = ssid;
                        f.kind = "Wi-Fi Direct network";
                        l.found(f);
                    }
                } catch (SecurityException e) {
                    l.done("Allow Location permission to see Wi-Fi Direct printers");
                }
            }
        };
        try {
            //noinspection deprecation
            wm.startScan();
        } catch (Exception ignored) {
        }
        showScan.run();
        MAIN.postDelayed(showScan, 3500);
        MAIN.postDelayed(showScan, 7000);

        // 2) Wi-Fi Direct (P2P) printers
        p2p = (WifiP2pManager) ctx.getSystemService(Context.WIFI_P2P_SERVICE);
        if (p2p != null) {
            if (channel == null) channel = p2p.initialize(ctx, Looper.getMainLooper(), null);
            unregisterP2p();
            p2pReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (!WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(intent.getAction())) return;
                    try {
                        p2p.requestPeers(channel, new WifiP2pManager.PeerListListener() {
                            @Override
                            public void onPeersAvailable(WifiP2pDeviceList list) {
                                for (WifiP2pDevice d : list.getDeviceList()) {
                                    String type = d.primaryDeviceType == null ? "" : d.primaryDeviceType;
                                    boolean printer = type.startsWith("3-") || d.deviceName.toUpperCase().contains("EPSON")
                                            || d.deviceName.toUpperCase().contains("PRINT");
                                    if (!printer || !shown.add("p2p:" + d.deviceAddress)) continue;
                                    Found f = new Found();
                                    f.name = d.deviceName.isEmpty() ? d.deviceAddress : d.deviceName;
                                    f.p2p = d.deviceAddress;
                                    f.kind = "Wi-Fi Direct";
                                    l.found(f);
                                }
                            }
                        });
                    } catch (SecurityException ignored) {
                    }
                }
            };
            IntentFilter flt = new IntentFilter(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
            ctx.registerReceiver(p2pReceiver, flt);
            try {
                p2p.discoverPeers(channel, new WifiP2pManager.ActionListener() {
                    @Override
                    public void onSuccess() {
                    }

                    @Override
                    public void onFailure(int reason) {
                    }
                });
            } catch (SecurityException ignored) {
            }
        }

        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                unregisterP2p();
                if (listener == l) l.done(shown.isEmpty()
                        ? "No Wi-Fi Direct printers found. Turn on Wi-Fi Direct on the printer and make sure Location is on."
                        : null);
            }
        }, 10000);
    }

    private void unregisterP2p() {
        if (p2pReceiver != null) {
            try {
                ctx.unregisterReceiver(p2pReceiver);
            } catch (Exception ignored) {
            }
            p2pReceiver = null;
        }
    }

    /** Joins a DIRECT-xx network and finds the printer's address on it. Android 10+. */
    static void connectSsid(Context c, final String ssid, String password, final Connected cb) {
        final Handler MAIN = new Handler(Looper.getMainLooper());
        if (Build.VERSION.SDK_INT < 29) {
            cb.result(null, "Connect to " + ssid + " in Android Wi-Fi settings first, then search again.");
            return;
        }
        final ConnectivityManager cm = (ConnectivityManager) c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        if (directCallback != null) {
            try {
                cm.unregisterNetworkCallback(directCallback);
            } catch (Exception ignored) {
            }
            cm.bindProcessToNetwork(null);
        }
        WifiNetworkSpecifier.Builder sb = new WifiNetworkSpecifier.Builder().setSsid(ssid);
        if (password != null && !password.isEmpty()) sb.setWpa2Passphrase(password);
        NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(sb.build())
                .build();
        final boolean[] answered = {false};
        directCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                cm.bindProcessToNetwork(network); // send print jobs through the printer's Wi-Fi
                String host = null;
                LinkProperties lp = cm.getLinkProperties(network);
                if (lp != null) {
                    for (RouteInfo r : lp.getRoutes()) {
                        if (r.hasGateway() && r.getGateway() instanceof java.net.Inet4Address) {
                            host = r.getGateway().getHostAddress();
                            break;
                        }
                    }
                    if (host == null && Build.VERSION.SDK_INT >= 30 && lp.getDhcpServerAddress() != null) {
                        host = lp.getDhcpServerAddress().getHostAddress();
                    }
                }
                if (host == null) host = "192.168.223.1"; // Epson's usual Wi-Fi Direct address
                final String h = host;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!answered[0]) {
                            answered[0] = true;
                            cb.result(h, null);
                        }
                    }
                });
            }

            @Override
            public void onUnavailable() {
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!answered[0]) {
                            answered[0] = true;
                            cb.result(null, "Couldn't join " + ssid + ". Check the password.");
                        }
                    }
                });
            }

            @Override
            public void onLost(Network network) {
                cm.bindProcessToNetwork(null);
            }
        };
        cm.requestNetwork(req, directCallback, 60000);
    }

    static boolean directActive() {
        return directCallback != null;
    }

    /** Leaves the printer's Wi-Fi Direct network and goes back to normal Wi-Fi. */
    static void disconnectSsid(Context c) {
        if (directCallback == null) return;
        ConnectivityManager cm = (ConnectivityManager) c.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        cm.bindProcessToNetwork(null);
        try {
            cm.unregisterNetworkCallback(directCallback);
        } catch (Exception ignored) {
        }
        directCallback = null;
    }

    /** Connects to a Wi-Fi Direct (P2P) printer and returns its IP. */
    @SuppressLint("MissingPermission")
    void connectP2p(String address, final Connected cb) {
        p2p = (WifiP2pManager) ctx.getSystemService(Context.WIFI_P2P_SERVICE);
        if (p2p == null) {
            cb.result(null, "This phone doesn't support Wi-Fi Direct");
            return;
        }
        if (channel == null) channel = p2p.initialize(ctx, Looper.getMainLooper(), null);
        final boolean[] answered = {false};
        final BroadcastReceiver[] holder = new BroadcastReceiver[1];
        holder[0] = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                p2p.requestConnectionInfo(channel, new WifiP2pManager.ConnectionInfoListener() {
                    @Override
                    public void onConnectionInfoAvailable(WifiP2pInfo info) {
                        if (answered[0] || info == null || !info.groupFormed || info.groupOwnerAddress == null) return;
                        answered[0] = true;
                        try {
                            ctx.unregisterReceiver(holder[0]);
                        } catch (Exception ignored) {
                        }
                        if (info.isGroupOwner) {
                            cb.result(null, "Connected, but the phone became the host. Try again.");
                        } else {
                            cb.result(info.groupOwnerAddress.getHostAddress(), null);
                        }
                    }
                });
            }
        };
        ctx.registerReceiver(holder[0], new IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION));

        WifiP2pConfig cfg = new WifiP2pConfig();
        cfg.deviceAddress = address;
        cfg.groupOwnerIntent = 0; // let the printer be the host
        try {
            p2p.connect(channel, cfg, new WifiP2pManager.ActionListener() {
                @Override
                public void onSuccess() {
                }

                @Override
                public void onFailure(int reason) {
                    if (!answered[0]) {
                        answered[0] = true;
                        try {
                            ctx.unregisterReceiver(holder[0]);
                        } catch (Exception ignored) {
                        }
                        cb.result(null, "Wi-Fi Direct connection failed (code " + reason + ")");
                    }
                }
            });
        } catch (SecurityException e) {
            cb.result(null, "Allow Location / Nearby devices permission first");
            return;
        }
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!answered[0]) {
                    answered[0] = true;
                    try {
                        ctx.unregisterReceiver(holder[0]);
                    } catch (Exception ignored) {
                    }
                    cb.result(null, "No answer. Accept the connection on the printer's screen and try again.");
                }
            }
        }, 45000);
    }
}
