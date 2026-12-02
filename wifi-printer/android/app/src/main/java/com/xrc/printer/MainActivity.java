package com.xrc.printer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.xrc.printer.core.Printing;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Home screen: pick a printer, see ink, start printing, manage drivers. */
public class MainActivity extends Activity {
    static final int REQ_PHOTO = 1, REQ_PDF = 2, REQ_DRIVER = 3, REQ_PERMS = 4;

    private LinearLayout card, results, saved;
    private TextView findStatus, driverText;
    private ProgressBar spinner;
    private Finder finder;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 18);
        root.setPadding(p, Ui.dp(this, 36), p, Ui.dp(this, 36));
        sv.addView(root);

        TextView title = Ui.text(this, "Wi-Fi Printer", 28, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        // Selected printer
        card = Ui.column(this);
        card.setBackground(Ui.rounded(this, Ui.CARD, 16));
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.setMargins(0, Ui.dp(this, 16), 0, Ui.dp(this, 8));
        root.addView(card, clp);

        // Print buttons
        LinearLayout printRow = Ui.row(this);
        TextView photo = Ui.key(this, "🖼  Photo");
        TextView pdf = Ui.key(this, "📄  PDF");
        TextView text = Ui.key(this, "✏️  Text");
        printRow.addView(photo, Ui.weight(this, 1, 64));
        printRow.addView(pdf, Ui.weight(this, 1, 64));
        printRow.addView(text, Ui.weight(this, 1, 64));
        root.addView(printRow);
        Ui.tap(photo, new Runnable() {
            @Override
            public void run() {
                pick("image/*", true, REQ_PHOTO);
            }
        });
        Ui.tap(pdf, new Runnable() {
            @Override
            public void run() {
                pick("application/pdf", false, REQ_PDF);
            }
        });
        Ui.tap(text, new Runnable() {
            @Override
            public void run() {
                Pending.set("text", new ArrayList<Uri>(), "");
                startActivity(new Intent(MainActivity.this, PrintActivity.class));
            }
        });

        // Find printers
        root.addView(header("Find printers"));
        LinearLayout findRow = Ui.row(this);
        TextView wifi = Ui.key(this, "This Wi-Fi");
        TextView direct = Ui.key(this, "Wi-Fi Direct");
        TextView ip = Ui.key(this, "Add by IP");
        for (TextView t : new TextView[]{wifi, direct, ip}) {
            t.setTextSize(14);
            findRow.addView(t, Ui.weight(this, 1, 52));
        }
        root.addView(findRow);
        LinearLayout statusRow = Ui.row(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        statusRow.addView(spinner, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        findStatus = Ui.text(this, "", 13, Ui.DIM);
        findStatus.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), 0, Ui.dp(this, 6));
        statusRow.addView(findStatus);
        root.addView(statusRow);
        results = Ui.column(this);
        root.addView(results);
        Ui.tap(wifi, new Runnable() {
            @Override
            public void run() {
                searchWifi();
            }
        });
        Ui.tap(direct, new Runnable() {
            @Override
            public void run() {
                if (askPermissions()) searchDirect();
            }
        });
        Ui.tap(ip, new Runnable() {
            @Override
            public void run() {
                addByIp();
            }
        });

        // Saved printers
        root.addView(header("My printers"));
        saved = Ui.column(this);
        root.addView(saved);

        // Driver
        root.addView(header("Driver"));
        driverText = Ui.text(this, "", 14, Ui.TEXT);
        driverText.setBackground(Ui.rounded(this, Ui.CARD, 12));
        driverText.setPadding(p, Ui.dp(this, 12), p, Ui.dp(this, 12));
        root.addView(driverText, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout drvRow = Ui.row(this);
        TextView choose = Ui.key(this, "Choose");
        TextView imp = Ui.key(this, "Import file");
        TextView tpl = Ui.key(this, "Template");
        for (TextView t : new TextView[]{choose, imp, tpl}) {
            t.setTextSize(14);
            drvRow.addView(t, Ui.weight(this, 1, 50));
        }
        root.addView(drvRow);
        Ui.tap(choose, new Runnable() {
            @Override
            public void run() {
                chooseDriver();
            }
        });
        Ui.tap(imp, new Runnable() {
            @Override
            public void run() {
                pick("*/*", false, REQ_DRIVER);
            }
        });
        Ui.tap(tpl, new Runnable() {
            @Override
            public void run() {
                showTemplate();
            }
        });

        // Android print menu
        root.addView(header("Print from any app"));
        TextView info = Ui.text(this, "Turn on \"Wi-Fi Printer\" in Android's printing settings. Then use Print in "
                + "Chrome, Gallery, Docs and other apps. You can also Share a photo or PDF to this app.", 13, Ui.DIM);
        root.addView(info);
        TextView settings = Ui.key(this, "Open printing settings");
        settings.setTextSize(14);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 50));
        slp.setMargins(0, Ui.dp(this, 8), 0, 0);
        root.addView(settings, slp);
        Ui.tap(settings, new Runnable() {
            @Override
            public void run() {
                try {
                    startActivity(new Intent(Settings.ACTION_PRINT_SETTINGS));
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                }
            }
        });

        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (finder != null) finder.stop();
    }

    private TextView header(String s) {
        TextView t = Ui.text(this, s, 13, Ui.ACCENT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(Ui.dp(this, 2), Ui.dp(this, 24), 0, Ui.dp(this, 8));
        return t;
    }

    // ---------------- Selected printer card ----------------

    private void refresh() {
        final Model.Printer pr = Model.selected(this);
        card.removeAllViews();
        Model.Driver d = Model.currentDriver(this);
        driverText.setText(d.name + "\n" + d.summary());

        if (pr == null) {
            card.addView(Ui.text(this, "No printer yet", 18, Ui.TEXT));
            card.addView(Ui.text(this, "Tap \"This Wi-Fi\" or \"Wi-Fi Direct\" below to find your Epson.", 13, Ui.DIM));
        } else {
            TextView name = Ui.text(this, pr.name, 18, Ui.TEXT);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(name);
            final TextView state = Ui.text(this, (pr.isDirect() ? "Wi-Fi Direct · " : "") + Model.hostOf(pr.uri) + " · checking…", 13, Ui.DIM);
            card.addView(state);
            final LinearLayout ink = Ui.column(this);
            ink.setPadding(0, Ui.dp(this, 8), 0, 0);
            card.addView(ink);
            if (pr.uri.startsWith("raw://")) {
                state.setText(Model.hostOf(pr.uri) + " · raw port");
            } else {
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final Printing.Caps caps = Jobs.query(Model.uriFor(pr, Model.currentDriver(MainActivity.this)));
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    state.setText(caps.model + (caps.state.isEmpty() ? "" : " · " + caps.state));
                                    showInk(ink, caps);
                                }
                            });
                        } catch (final Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    state.setText(pr.isDirect() ? "Not connected (it connects when you print)" : "Offline / not reachable");
                                }
                            });
                        }
                    }
                }).start();
            }
        }

        saved.removeAllViews();
        List<Model.Printer> all = Model.printers(this);
        if (all.isEmpty()) saved.addView(Ui.text(this, "None saved yet", 13, Ui.DIM));
        for (final Model.Printer q : all) {
            boolean sel = pr != null && q.uri.equals(pr.uri);
            TextView t = Ui.key(this, (sel ? "✓  " : "") + q.name + "\n" + (q.isDirect() ? "Wi-Fi Direct" : Model.hostOf(q.uri)));
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setTextSize(14);
            t.setTypeface(Typeface.DEFAULT);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(0, 0, 0, Ui.dp(this, 8));
            saved.addView(t, lp);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Model.prefs(MainActivity.this).edit().putString("selected", q.uri).apply();
                    refresh();
                }
            });
            t.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    new AlertDialog.Builder(MainActivity.this, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Remove " + q.name + "?")
                            .setPositiveButton("Remove", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    Model.forgetPrinter(MainActivity.this, q.uri);
                                    refresh();
                                }
                            })
                            .setNegativeButton("Cancel", null).show();
                    return true;
                }
            });
        }
        if (!all.isEmpty()) saved.addView(Ui.text(this, "Tap to use · long-press to remove", 12, Ui.DIM));
    }

    private void showInk(LinearLayout ink, Printing.Caps caps) {
        ink.removeAllViews();
        int n = Math.min(caps.markerNames.size(), caps.markerLevels.size());
        for (int i = 0; i < n; i++) {
            int level = caps.markerLevels.get(i);
            int color = Ui.ACCENT;
            if (i < caps.markerColors.size()) {
                String c = caps.markerColors.get(i);
                int hash = c.indexOf('#');
                if (hash >= 0) {
                    try {
                        color = Color.parseColor(c.substring(hash, Math.min(c.length(), hash + 7)));
                    } catch (Exception ignored) {
                    }
                }
            }
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = Ui.text(this, caps.markerNames.get(i), 12, Ui.DIM);
            row.addView(label, new LinearLayout.LayoutParams(Ui.dp(this, 90), -2));
            LinearLayout track = Ui.row(this);
            track.setBackground(Ui.rounded(this, 0xFF2A2D33, 4));
            View fill = new View(this);
            fill.setBackground(Ui.rounded(this, color, 4));
            float f = level < 0 ? 0 : Math.min(100, level) / 100f;
            track.addView(fill, new LinearLayout.LayoutParams(0, Ui.dp(this, 8), f));
            track.addView(new View(this), new LinearLayout.LayoutParams(0, Ui.dp(this, 8), 1f - f));
            row.addView(track, new LinearLayout.LayoutParams(0, Ui.dp(this, 8), 1f));
            TextView pct = Ui.text(this, level < 0 ? "?" : level + "%", 12, Ui.DIM);
            pct.setGravity(Gravity.END);
            row.addView(pct, new LinearLayout.LayoutParams(Ui.dp(this, 44), -2));
            row.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
            ink.addView(row);
        }
    }

    // ---------------- Finding printers ----------------

    private void busy(String msg) {
        spinner.setVisibility(View.VISIBLE);
        findStatus.setText(msg);
    }

    private void idle(String msg) {
        spinner.setVisibility(View.GONE);
        findStatus.setText(msg == null ? "" : msg);
    }

    private Finder.Listener listInto() {
        return new Finder.Listener() {
            @Override
            public void found(final Finder.Found f) {
                TextView t = Ui.key(MainActivity.this, f.name + "\n" + f.kind);
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setTextSize(14);
                t.setTypeface(Typeface.DEFAULT);
                t.setPadding(Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 10), Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 10));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.setMargins(0, 0, 0, Ui.dp(MainActivity.this, 8));
                results.addView(t, lp);
                Ui.tap(t, new Runnable() {
                    @Override
                    public void run() {
                        choose(f);
                    }
                });
            }

            @Override
            public void done(String message) {
                idle(message != null ? message : "Tap a printer to add it");
            }
        };
    }

    private void searchWifi() {
        if (finder != null) finder.stop();
        finder = new Finder(this);
        results.removeAllViews();
        busy("Looking for printers on this Wi-Fi…");
        finder.searchWifi(listInto());
    }

    private void searchDirect() {
        if (finder != null) finder.stop();
        finder = new Finder(this);
        results.removeAllViews();
        busy("Looking for Wi-Fi Direct printers…");
        finder.searchDirect(listInto());
    }

    private boolean askPermissions() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.NEARBY_WIFI_DEVICES") != PackageManager.PERMISSION_GRANTED) {
            need.add("android.permission.NEARBY_WIFI_DEVICES");
        }
        if (need.isEmpty()) return true;
        requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code != REQ_PERMS) return;
        for (int r : res) {
            if (r != PackageManager.PERMISSION_GRANTED) {
                idle("Wi-Fi Direct search needs the Location permission (Android rule for Wi-Fi scanning).");
                return;
            }
        }
        searchDirect();
    }

    private void choose(final Finder.Found f) {
        if (f.ssid != null) {
            Model.Printer old = null;
            for (Model.Printer q : Model.printers(this)) if (f.ssid.equals(q.ssid)) old = q;
            askPassword(f.ssid, old == null ? "" : old.password);
        } else if (f.p2p != null) {
            busy("Connecting to " + f.name + "… accept on the printer if it asks");
            new Finder(this).connectP2p(f.p2p, new Finder.Connected() {
                @Override
                public void result(String host, String error) {
                    if (host == null) {
                        idle(error);
                        return;
                    }
                    addHost(host, f.name, null, null, f.p2p);
                }
            });
        } else {
            busy("Checking " + f.name + "…");
            final String uri = f.uri;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Printing.Caps caps = null;
                    String err = null;
                    if (!uri.startsWith("raw://")) {
                        try {
                            caps = Jobs.query(uri);
                        } catch (Exception e) {
                            err = e.getMessage();
                        }
                    }
                    final Printing.Caps fc = caps;
                    final String fe = err;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (fe != null) {
                                idle("Couldn't talk to it: " + fe + "\nTip: try Add by IP with the address from the printer's network settings.");
                                return;
                            }
                            Model.Printer p = new Model.Printer();
                            p.name = fc != null ? fc.model : f.name;
                            p.model = fc != null ? fc.model : null;
                            p.uri = fc != null ? fc.uri : uri;
                            Model.savePrinter(MainActivity.this, p);
                            idle("Added " + p.name);
                            results.removeAllViews();
                            refresh();
                        }
                    });
                }
            }).start();
        }
    }

    private void askPassword(final String ssid, String saved) {
        final EditText e = new EditText(this);
        e.setText(saved == null ? "" : saved);
        e.setTextColor(Ui.TEXT);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(ssid)
                .setMessage("Wi-Fi Direct password. Epson: print a Network Status sheet or check the printer's screen.")
                .setView(e)
                .setPositiveButton("Connect", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        final String pw = e.getText().toString();
                        busy("Joining " + ssid + "… approve the pop-up");
                        Finder.connectSsid(MainActivity.this, ssid, pw, new Finder.Connected() {
                            @Override
                            public void result(String host, String error) {
                                if (host == null) idle(error);
                                else addHost(host, ssid, ssid, pw, null);
                            }
                        });
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Asks the printer at host what it is, then saves it. */
    private void addHost(final String host, final String fallbackName, final String ssid, final String pw, final String p2p) {
        busy("Talking to printer at " + host + "…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                Printing.Caps caps = null;
                String err = null;
                for (int attempt = 0; attempt < 3 && caps == null; attempt++) {
                    try {
                        caps = Jobs.probeHost(host);
                    } catch (Exception e) {
                        err = e.getMessage();
                        try {
                            Thread.sleep(1500);
                        } catch (InterruptedException ignored) {
                        }
                    }
                }
                final Printing.Caps fc = caps;
                final String fe = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Model.Printer p = new Model.Printer();
                        p.ssid = ssid;
                        p.password = pw;
                        p.p2pAddress = p2p;
                        if (fc != null) {
                            p.name = fc.model;
                            p.model = fc.model;
                            p.uri = fc.uri;
                        } else {
                            // No IPP answer: keep it as a raw (port 9100) printer.
                            p.name = fallbackName;
                            p.uri = "raw://" + host + ":9100";
                            Toast.makeText(MainActivity.this, "Printer didn't answer IPP (" + fe + "). Saved as raw printer.", Toast.LENGTH_LONG).show();
                        }
                        Model.savePrinter(MainActivity.this, p);
                        idle("Added " + p.name);
                        results.removeAllViews();
                        refresh();
                    }
                });
            }
        }).start();
    }

    private void addByIp() {
        final EditText e = new EditText(this);
        e.setHint("192.168.1.20");
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.DIM);
        e.setInputType(InputType.TYPE_CLASS_PHONE);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Printer IP address")
                .setMessage("Epson: Settings > Network Status on the printer, or print a network status sheet.")
                .setView(e)
                .setPositiveButton("Add", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String h = e.getText().toString().trim();
                        if (!h.isEmpty()) addHost(h, "Printer " + h, null, null, null);
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------------- Files ----------------

    private void pick(String type, boolean multiple, int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(type);
        if (multiple) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, req);
        } catch (Exception ex) {
            Toast.makeText(this, "No file picker found", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            ClipData cd = data.getClipData();
            for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;

        if (req == REQ_DRIVER) {
            importDriver(uris.get(0));
            return;
        }
        Pending.set(req == REQ_PHOTO ? "images" : "pdf", uris, null);
        startActivity(new Intent(this, PrintActivity.class));
    }

    // ---------------- Drivers ----------------

    private void importDriver(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while (in != null && (n = in.read(b)) > 0 && bo.size() < 256 * 1024) bo.write(b, 0, n);
            int count = Model.importDrivers(this, new String(bo.toByteArray(), StandardCharsets.UTF_8));
            Toast.makeText(this, "Imported " + count + " driver" + (count == 1 ? "" : "s"), Toast.LENGTH_SHORT).show();
            chooseDriver();
        } catch (Exception e) {
            new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Not a valid driver file")
                    .setMessage(e.getMessage() + "\n\nTap Template to see the format.")
                    .setPositiveButton("OK", null).show();
        }
    }

    private void chooseDriver() {
        final List<Model.Driver> all = Model.allDrivers(this);
        String cur = Model.currentDriver(this).name;
        String[] names = new String[all.size()];
        int checked = 0;
        for (int i = 0; i < all.size(); i++) {
            Model.Driver d = all.get(i);
            names[i] = d.name + (d.builtIn ? "" : "  (imported)") + "\n" + d.summary();
            if (d.name.equals(cur)) checked = i;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Driver")
                .setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Model.prefs(MainActivity.this).edit().putString("driver", all.get(w).name).apply();
                        d.dismiss();
                        refresh();
                    }
                })
                .setNeutralButton("Delete imported…", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        deleteDriverDialog();
                    }
                })
                .setNegativeButton("Close", null).show();
    }

    private void deleteDriverDialog() {
        final List<String> names = new ArrayList<>();
        for (Model.Driver d : Model.allDrivers(this)) if (!d.builtIn) names.add(d.name);
        if (names.isEmpty()) {
            Toast.makeText(this, "No imported drivers", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Delete which driver?")
                .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        Model.deleteDriver(MainActivity.this, names.get(w));
                        refresh();
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void showTemplate() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Driver file format (.json)")
                .setMessage(Model.TEMPLATE)
                .setPositiveButton("Copy", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        String json = Model.TEMPLATE.substring(0, Model.TEMPLATE.indexOf('}') + 1);
                        cm.setPrimaryClip(ClipData.newPlainText("driver", json));
                        Toast.makeText(MainActivity.this, "Copied", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", null).show();
    }
}
