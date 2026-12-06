package com.xrc.babycam;

import android.content.Context;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.util.Base64;

import com.xrc.babycam.core.CamServer;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Network helpers: this device's IP, and finding baby cams on the Wi-Fi. */
final class Net {
    private Net() {}

    static final class Cam {
        String name, host;
        int port;
    }

    @SuppressWarnings("deprecation")
    static String ip(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip != 0) {
                return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
            }
        } catch (Exception ignored) {
        }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return "no Wi-Fi";
    }

    static String auth(String pin) {
        return "Basic " + Base64.encodeToString(("baby:" + pin).getBytes(), Base64.NO_WRAP);
    }

    @SuppressWarnings("deprecation")
    private static List<InetAddress> broadcasts(Context c) {
        List<InetAddress> out = new ArrayList<>();
        try {
            out.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            DhcpInfo d = wm.getDhcpInfo();
            if (d != null && d.ipAddress != 0) {
                int mask = d.netmask != 0 ? d.netmask : 0x00FFFFFF;
                int bc = (d.ipAddress & mask) | ~mask;
                byte[] q = new byte[4];
                for (int k = 0; k < 4; k++) q[k] = (byte) ((bc >> (k * 8)) & 0xFF);
                out.add(InetAddress.getByAddress(q));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Asks the Wi-Fi "any baby cams here?" and collects answers. Blocking (~2 s). */
    static List<Cam> discover(Context c) {
        List<Cam> found = new ArrayList<>();
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket();
            ds.setBroadcast(true);
            ds.setSoTimeout(300);
            byte[] msg = "BABYCAM_DISCOVER".getBytes("UTF-8");
            List<InetAddress> targets = broadcasts(c);
            long end = System.currentTimeMillis() + 2200, nextSend = 0;
            byte[] buf = new byte[256];
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() >= nextSend) {
                    for (InetAddress a : targets) {
                        try {
                            ds.send(new DatagramPacket(msg, msg.length, a, CamServer.DISCOVERY_PORT));
                        } catch (Exception ignored) {
                        }
                    }
                    nextSend = System.currentTimeMillis() + 700;
                }
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    ds.receive(p);
                    String r = new String(p.getData(), 0, p.getLength(), "UTF-8").trim();
                    if (!r.startsWith("BABYCAM_HERE|")) continue;
                    String[] parts = r.split("\\|");
                    String host = p.getAddress().getHostAddress();
                    boolean dup = false;
                    for (Cam x : found) if (x.host.equals(host)) dup = true;
                    if (dup) continue;
                    Cam cam = new Cam();
                    cam.host = host;
                    cam.name = parts.length > 1 ? parts[1] : host;
                    cam.port = CamServer.HTTP_PORT;
                    try {
                        if (parts.length > 2) cam.port = Integer.parseInt(parts[2]);
                    } catch (NumberFormatException ignored) {
                    }
                    found.add(cam);
                } catch (java.net.SocketTimeoutException ignored) {
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (ds != null) ds.close();
        }
        return found;
    }
}
