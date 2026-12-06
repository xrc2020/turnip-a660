package com.xrc.babycam;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Build;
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

import com.xrc.babycam.core.CamServer;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;

/** Viewer: finds the baby cam on the Wi-Fi, asks for the PIN once, then opens the live view. */
public class FindActivity extends Activity {
    private SharedPreferences prefs;
    private LinearLayout list;
    private TextView status;
    private ProgressBar spinner;
    private boolean searching, autoTried;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("babycam", MODE_PRIVATE);
        prefs.edit().putString("role", "viewer").apply();
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(Ui.BG);
            getWindow().setNavigationBarColor(Ui.BG);
        }

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout col = Ui.column(this);
        int p = Ui.dp(this, 22);
        col.setPadding(p, Ui.dp(this, 40), p, p);
        sv.addView(col);

        TextView title = Ui.text(this, "Baby Cam", 30, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        TextView sub = Ui.text(this, "Start the camera on the tablet. Both must be on the same Wi-Fi.", 14, Ui.DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 20));
        col.addView(sub);

        LinearLayout sr = Ui.row(this);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new ProgressBar(this);
        sr.addView(spinner, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        status = Ui.text(this, "", 15, Ui.DIM);
        status.setPadding(Ui.dp(this, 10), 0, 0, 0);
        sr.addView(status);
        col.addView(sr);

        list = Ui.column(this);
        list.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 8));
        col.addView(list);

        LinearLayout buttons = Ui.row(this);
        TextView again = Ui.key(this, "Search again");
        TextView manual = Ui.key(this, "Enter IP");
        buttons.addView(again, Ui.weight(this, 1, 54));
        buttons.addView(manual, Ui.weight(this, 1, 54));
        col.addView(buttons);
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

        TextView cam = Ui.text(this, "Use this device as the Camera instead ›", 14, Ui.DIM);
        cam.setGravity(Gravity.CENTER);
        cam.setPadding(0, Ui.dp(this, 26), 0, 0);
        col.addView(cam, new LinearLayout.LayoutParams(-1, -2));
        cam.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(FindActivity.this, CamActivity.class));
                finish();
            }
        });

        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        search();
    }

    private void search() {
        if (searching) return;
        searching = true;
        list.removeAllViews();
        spinner.setVisibility(View.VISIBLE);
        status.setText("Looking for the baby cam…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Net.Cam> found = Net.discover(FindActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        searching = false;
                        spinner.setVisibility(View.GONE);
                        for (Net.Cam c : found) add(c);
                        String last = prefs.getString("last_host", null);
                        if (found.isEmpty()) {
                            status.setText("No baby cam found. Is it started on the tablet?");
                            if (last != null) {
                                Net.Cam c = new Net.Cam();
                                c.host = last;
                                c.port = prefs.getInt("last_port", CamServer.HTTP_PORT);
                                c.name = prefs.getString("last_name", last) + " (last used)";
                                add(c);
                            }
                        } else {
                            status.setText("Tap the camera to watch");
                            if (!autoTried && found.size() == 1 && prefs.getString("pin_" + found.get(0).host, null) != null) {
                                autoTried = true;
                                open(found.get(0));
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private void add(final Net.Cam c) {
        TextView t = Ui.key(this, "📷  " + c.name + "\n" + c.host);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTypeface(Typeface.DEFAULT);
        t.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 76));
        lp.setMargins(0, 0, 0, Ui.dp(this, 10));
        list.addView(t, lp);
        Ui.tap(t, new Runnable() {
            @Override
            public void run() {
                open(c);
            }
        });
    }

    private void open(Net.Cam c) {
        String pin = prefs.getString("pin_" + c.host, null);
        if (pin == null) askPin(c);
        else check(c, pin);
    }

    /** Tries the PIN by asking the camera for its status. */
    private void check(final Net.Cam c, final String pin) {
        spinner.setVisibility(View.VISIBLE);
        status.setText("Connecting to " + c.name + "…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int code;
                try {
                    HttpURLConnection h = (HttpURLConnection) new URL("http://" + c.host + ":" + c.port + "/status").openConnection();
                    h.setConnectTimeout(4000);
                    h.setReadTimeout(5000);
                    h.setRequestProperty("Authorization", Net.auth(pin));
                    code = h.getResponseCode();
                    h.disconnect();
                } catch (Exception e) {
                    code = -1;
                }
                final int fc = code;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        spinner.setVisibility(View.GONE);
                        if (fc == 200) {
                            prefs.edit().putString("pin_" + c.host, pin).putString("last_host", c.host)
                                    .putInt("last_port", c.port).putString("last_name", c.name.replace(" (last used)", "")).apply();
                            Intent i = new Intent(FindActivity.this, WatchActivity.class);
                            i.putExtra("host", c.host);
                            i.putExtra("port", c.port);
                            i.putExtra("pin", pin);
                            i.putExtra("name", c.name.replace(" (last used)", ""));
                            startActivity(i);
                            status.setText("Tap the camera to watch");
                        } else if (fc == 401) {
                            prefs.edit().remove("pin_" + c.host).apply();
                            Toast.makeText(FindActivity.this, "Wrong PIN", Toast.LENGTH_SHORT).show();
                            askPin(c);
                        } else {
                            status.setText("Can't reach " + c.host + ". Is the baby cam running?");
                        }
                    }
                });
            }
        }).start();
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextSize(22);
        e.setGravity(Gravity.CENTER);
        return e;
    }

    private void askPin(final Net.Cam c) {
        final EditText e = field("PIN", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle("PIN for " + c.name)
                .setMessage("It's shown on the tablet screen (tap the black screen, then Settings).")
                .setView(e)
                .setPositiveButton("Watch", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        check(c, e.getText().toString().trim());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void askIp() {
        final EditText e = field("192.168.1.5", InputType.TYPE_CLASS_PHONE);
        e.setText(prefs.getString("last_host", ""));
        new AlertDialog.Builder(this)
                .setTitle("Tablet IP address")
                .setMessage("Shown on the tablet screen.")
                .setView(e)
                .setPositiveButton("Next", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String ip = e.getText().toString().trim().replace("http://", "");
                        if (ip.isEmpty()) return;
                        Net.Cam c = new Net.Cam();
                        int colon = ip.indexOf(':');
                        c.port = CamServer.HTTP_PORT;
                        if (colon > 0) {
                            try {
                                c.port = Integer.parseInt(ip.substring(colon + 1).replace("/", ""));
                            } catch (NumberFormatException ignored) {
                            }
                            ip = ip.substring(0, colon);
                        }
                        c.host = ip;
                        c.name = ip;
                        open(c);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
