package com.xrc.trackpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Start screen: finds PCs on the Wi-Fi and connects. */
public class MainActivity extends Activity {
    static final int DISCOVERY_PORT = 50505;
    static final int CONTROL_PORT = 50506;

    private LinearLayout list;
    private TextView status;
    private ProgressBar spinner;
    private SharedPreferences prefs;
    private boolean searching;
    private boolean autoConnectTried;

    /** Found PC: name -> ip:port */
    private final Map<String, String> found = new LinkedHashMap<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("trackpad", MODE_PRIVATE);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int p = Ui.dp(this, 24);
        root.setPadding(p, Ui.dp(this, 48), p, p);

        TextView title = Ui.text(this, "Wireless Trackpad", 28, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = Ui.text(this, "Run TrackpadReceiver.exe on your PC.\nPhone and PC must be on the same Wi-Fi.", 14, Ui.DIM);
        sub.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 24));
        root.addView(sub);

        LinearLayout statusRow = Ui.row(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new ProgressBar(this);
        statusRow.addView(spinner, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        status = Ui.text(this, "Looking for your PC…", 15, Ui.DIM);
        status.setPadding(Ui.dp(this, 10), 0, 0, 0);
        statusRow.addView(status);
        root.addView(statusRow);

        ScrollView sv = new ScrollView(this);
        list = Ui.column(this);
        list.setPadding(0, Ui.dp(this, 12), 0, 0);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout buttons = Ui.row(this);
        TextView again = Ui.key(this, "Search again");
        TextView manual = Ui.key(this, "Enter IP");
        buttons.addView(again, Ui.weight(this, 1, 52));
        buttons.addView(manual, Ui.weight(this, 1, 52));
        root.addView(buttons);

        Ui.tap(again, new Runnable() {
            @Override
            public void run() {
                search();
            }
        });
        Ui.tap(manual, new Runnable() {
            @Override
            public void run() {
                askIp();
            }
        });

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        search();
    }

    // ---------- Auto-detect ----------

    private void search() {
        if (searching) return;
        searching = true;
        found.clear();
        list.removeAllViews();
        spinner.setVisibility(View.VISIBLE);
        status.setText("Looking for your PC…");

        new Thread(new Runnable() {
            @Override
            public void run() {
                DatagramSocket ds = null;
                try {
                    ds = new DatagramSocket();
                    ds.setBroadcast(true);
                    ds.setSoTimeout(300);
                    byte[] msg = "TRACKPAD_DISCOVER".getBytes(StandardCharsets.UTF_8);
                    long end = System.currentTimeMillis() + 2200;
                    long nextSend = 0;
                    byte[] buf = new byte[256];
                    while (System.currentTimeMillis() < end) {
                        if (System.currentTimeMillis() >= nextSend) {
                            for (InetAddress a : broadcastAddresses()) {
                                try {
                                    ds.send(new DatagramPacket(msg, msg.length, a, DISCOVERY_PORT));
                                } catch (Exception ignored) {
                                }
                            }
                            nextSend = System.currentTimeMillis() + 700;
                        }
                        try {
                            DatagramPacket pk = new DatagramPacket(buf, buf.length);
                            ds.receive(pk);
                            String r = new String(pk.getData(), 0, pk.getLength(), StandardCharsets.UTF_8).trim();
                            if (r.startsWith("TRACKPAD_HERE|")) {
                                String[] parts = r.split("\\|");
                                final String name = parts.length > 1 ? parts[1] : pk.getAddress().getHostAddress();
                                int port = CONTROL_PORT;
                                try {
                                    if (parts.length > 2) port = Integer.parseInt(parts[2]);
                                } catch (NumberFormatException ignored) {
                                }
                                final String addr = pk.getAddress().getHostAddress() + ":" + port;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        addPc(name, addr);
                                    }
                                });
                            }
                        } catch (java.net.SocketTimeoutException ignored) {
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (ds != null) ds.close();
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        searchDone();
                    }
                });
            }
        }).start();
    }

    private InetAddress[] broadcastAddresses() {
        java.util.ArrayList<InetAddress> out = new java.util.ArrayList<>();
        try {
            out.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            DhcpInfo d = wm.getDhcpInfo();
            if (d != null && d.ipAddress != 0) {
                int mask = d.netmask != 0 ? d.netmask : 0x00FFFFFF; // little-endian /24
                int bc = (d.ipAddress & mask) | ~mask;
                byte[] q = new byte[4];
                for (int k = 0; k < 4; k++) q[k] = (byte) ((bc >> (k * 8)) & 0xFF);
                out.add(InetAddress.getByAddress(q));
            }
        } catch (Exception ignored) {
        }
        return out.toArray(new InetAddress[0]);
    }

    private void addPc(final String name, final String addr) {
        if (found.containsKey(name)) return;
        found.put(name, addr);

        TextView item = Ui.key(this, "");
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        item.setText("🖥   " + name + "\n" + addr);
        item.setTextSize(16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 72));
        lp.setMargins(0, 0, 0, Ui.dp(this, 10));
        list.addView(item, lp);
        Ui.tap(item, new Runnable() {
            @Override
            public void run() {
                choose(name, addr);
            }
        });
    }

    private void searchDone() {
        searching = false;
        spinner.setVisibility(View.GONE);
        if (found.isEmpty()) {
            status.setText("No PC found. Is TrackpadReceiver running?\nIf Windows asked about the firewall, allow it.");
        } else {
            status.setText("Tap your PC to connect");
            // One PC that we already know the PIN for: connect straight away.
            if (found.size() == 1 && !autoConnectTried) {
                autoConnectTried = true;
                Map.Entry<String, String> e = found.entrySet().iterator().next();
                if (prefs.getString("pin_" + e.getKey(), null) != null) {
                    choose(e.getKey(), e.getValue());
                }
            }
        }
    }

    // ---------- Connect ----------

    private void choose(String name, String addr) {
        String pin = prefs.getString("pin_" + name, null);
        if (pin == null) askPin(name, addr);
        else connect(name, addr, pin);
    }

    private void connect(final String name, final String addr, final String pin) {
        String host = addr;
        int port = CONTROL_PORT;
        int colon = addr.lastIndexOf(':');
        if (colon > 0) {
            host = addr.substring(0, colon);
            try {
                port = Integer.parseInt(addr.substring(colon + 1));
            } catch (NumberFormatException ignored) {
            }
        }
        status.setText("Connecting to " + name + "…");
        spinner.setVisibility(View.VISIBLE);
        Net.I.start(name, host, port, pin, new Net.AuthResult() {
            @Override
            public void done(boolean ok, String message) {
                spinner.setVisibility(View.GONE);
                if (ok) {
                    prefs.edit().putString("pin_" + name, pin).apply();
                    status.setText("Connected");
                    startActivity(new Intent(MainActivity.this, ControlActivity.class));
                } else if ("BAD_PIN".equals(message)) {
                    prefs.edit().remove("pin_" + name).apply();
                    Toast.makeText(MainActivity.this, "Wrong PIN", Toast.LENGTH_SHORT).show();
                    askPin(name, addr);
                } else {
                    status.setText(message);
                }
            }
        });
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.DIM);
        e.setTextSize(22);
        e.setGravity(Gravity.CENTER);
        return e;
    }

    private void askPin(final String name, final String addr) {
        final EditText e = field("4-digit PIN", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("PIN for " + name)
                .setMessage("Type the PIN shown in the TrackpadReceiver window on your PC.")
                .setView(e)
                .setPositiveButton("Connect", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        connect(name, addr, e.getText().toString().trim());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void askIp() {
        final EditText e = field("192.168.1.10", InputType.TYPE_CLASS_PHONE);
        e.setText(prefs.getString("last_ip", ""));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("PC IP address")
                .setMessage("Shown in the TrackpadReceiver window.")
                .setView(e)
                .setPositiveButton("Next", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String ip = e.getText().toString().trim();
                        if (ip.isEmpty()) return;
                        prefs.edit().putString("last_ip", ip).apply();
                        String addr = ip.contains(":") ? ip : ip + ":" + CONTROL_PORT;
                        choose(ip, addr);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
