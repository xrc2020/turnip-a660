package com.xrc.printer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xrc.printer.core.Printing;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Print options + preview + the Print button. Also receives "Share" from other apps. */
public class PrintActivity extends Activity {
    private static final String[] QUALITY = {"Driver default", "Draft", "Normal", "High"};
    private static final int[] QUALITY_VAL = {0, 3, 4, 5};

    private String kind = "images";
    private List<Uri> uris = new ArrayList<>();
    private String sharedText;

    private SharedPreferences prefs;
    private int paper, quality, copies = 1;
    private boolean color, fill, photoPaper;
    private float fontPt;

    private LinearLayout options;
    private ImageView preview;
    private EditText textBox;
    private TextView status, printBtn;
    private ProgressBar spinner;
    private volatile boolean printing;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        prefs = Model.prefs(this);
        paper = prefs.getInt("paper", 0);
        quality = prefs.getInt("quality", 0);
        color = prefs.getBoolean("color", true);
        fill = prefs.getBoolean("fill", false);
        photoPaper = prefs.getBoolean("photoPaper", false);
        fontPt = prefs.getFloat("fontPt", 12);
        readInput(getIntent());

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        int p = Ui.dp(this, 18);
        root.setPadding(p, Ui.dp(this, 32), p, Ui.dp(this, 32));
        sv.addView(root);

        TextView title = Ui.text(this, "Print", 26, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        String what = kind.equals("text") ? "Typed text"
                : kind.equals("pdf") ? "PDF document"
                : uris.size() + " photo" + (uris.size() == 1 ? "" : "s");
        root.addView(Ui.text(this, what, 14, Ui.DIM));

        if (kind.equals("text")) {
            textBox = new EditText(this);
            textBox.setHint("Type what you want to print…");
            textBox.setHintTextColor(Ui.DIM);
            textBox.setTextColor(Ui.TEXT);
            textBox.setGravity(Gravity.TOP);
            textBox.setMinLines(8);
            textBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            textBox.setBackground(Ui.rounded(this, Ui.CARD, 12));
            textBox.setPadding(p, p, p, p);
            if (sharedText != null) textBox.setText(sharedText);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
            tl.setMargins(0, Ui.dp(this, 12), 0, 0);
            root.addView(textBox, tl);
        } else {
            preview = new ImageView(this);
            preview.setBackground(Ui.rounded(this, Ui.CARD, 12));
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int pad = Ui.dp(this, 10);
            preview.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 280));
            pl.setMargins(0, Ui.dp(this, 12), 0, 0);
            root.addView(preview, pl);
        }

        options = Ui.column(this);
        options.setPadding(0, Ui.dp(this, 8), 0, 0);
        root.addView(options);

        printBtn = Ui.key(this, "Print");
        printBtn.setTextSize(20);
        printBtn.setTextColor(Ui.BG);
        printBtn.setBackground(Ui.rounded(this, Ui.ACCENT, 14));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 64));
        bl.setMargins(0, Ui.dp(this, 16), 0, 0);
        root.addView(printBtn, bl);
        Ui.tap(printBtn, new Runnable() {
            @Override
            public void run() {
                startPrint();
            }
        });

        LinearLayout sr = Ui.row(this);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setPadding(0, Ui.dp(this, 12), 0, 0);
        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        sr.addView(spinner, new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22)));
        status = Ui.text(this, "", 15, Ui.TEXT);
        status.setPadding(Ui.dp(this, 10), 0, 0, 0);
        sr.addView(status, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(sr);

        setContentView(sv);
        buildOptions();
        if (uris.isEmpty() && !kind.equals("text")) {
            status.setText("Nothing to print");
            printBtn.setEnabled(false);
        } else {
            makePreview();
        }
    }

    @SuppressWarnings("deprecation")
    private void readInput(Intent in) {
        String action = in.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            String type = in.getType() == null ? "" : in.getType();
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) {
                uris.add(u);
                kind = type.contains("pdf") || u.toString().toLowerCase().endsWith(".pdf") ? "pdf" : "images";
            } else {
                kind = "text";
                CharSequence t = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
                sharedText = t == null ? "" : t.toString();
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> list = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
            kind = "images";
            String type = in.getType() == null ? "" : in.getType();
            if (type.contains("pdf") && !uris.isEmpty()) {
                kind = "pdf";
                Uri first = uris.get(0);
                uris.clear();
                uris.add(first);
            }
        } else if (Pending.kind != null) {
            kind = Pending.kind;
            uris = new ArrayList<>(Pending.uris);
            sharedText = Pending.text;
        }
    }

    // ---------------- Options ----------------

    private void option(String label, String value, final Runnable onTap) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = Ui.text(this, label, 14, Ui.DIM);
        row.addView(l, new LinearLayout.LayoutParams(Ui.dp(this, 96), -2));
        TextView v = Ui.key(this, value);
        v.setTextSize(14);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        row.addView(v, Ui.weight(this, 1, 48));
        Ui.tap(v, onTap);
        options.addView(row);
    }

    private void buildOptions() {
        options.removeAllViews();
        Model.Printer pr = Model.selected(this);
        option("Printer", pr == null ? "None — add one first" : pr.name + "  ▸", new Runnable() {
            @Override
            public void run() {
                choosePrinter();
            }
        });
        option("Paper", Model.PAPERS[paper].label + "  ▸", new Runnable() {
            @Override
            public void run() {
                String[] names = new String[Model.PAPERS.length];
                for (int i = 0; i < names.length; i++) names[i] = Model.PAPERS[i].label;
                pickFrom("Paper size", names, paper, new Picked() {
                    @Override
                    public void picked(int i) {
                        paper = i;
                        save();
                        makePreview();
                    }
                });
            }
        });
        option("Color", color ? "Color" : "Black & white", new Runnable() {
            @Override
            public void run() {
                color = !color;
                save();
            }
        });
        option("Copies", "−      " + copies + "      +", new Runnable() {
            @Override
            public void run() {
                pickFrom("Copies", new String[]{"1", "2", "3", "4", "5", "10"}, -1, new Picked() {
                    @Override
                    public void picked(int i) {
                        copies = new int[]{1, 2, 3, 4, 5, 10}[i];
                        buildOptions();
                    }
                });
            }
        });
        option("Quality", QUALITY[quality], new Runnable() {
            @Override
            public void run() {
                quality = (quality + 1) % QUALITY.length;
                save();
            }
        });
        option("Paper type", photoPaper ? "Photo paper" : "Plain paper", new Runnable() {
            @Override
            public void run() {
                photoPaper = !photoPaper;
                save();
            }
        });
        if (kind.equals("images")) {
            option("Photo", fill ? "Fill page (crop edges)" : "Fit whole photo", new Runnable() {
                @Override
                public void run() {
                    fill = !fill;
                    save();
                    makePreview();
                }
            });
        }
        if (kind.equals("text")) {
            option("Text size", Math.round(fontPt) + " pt", new Runnable() {
                @Override
                public void run() {
                    final int[] sizes = {9, 10, 11, 12, 14, 16, 20, 28};
                    String[] n = new String[sizes.length];
                    for (int i = 0; i < n.length; i++) n[i] = sizes[i] + " pt";
                    pickFrom("Text size", n, -1, new Picked() {
                        @Override
                        public void picked(int i) {
                            fontPt = sizes[i];
                            save();
                        }
                    });
                }
            });
        }
        option("Driver", Model.currentDriver(this).name + "  ▸", new Runnable() {
            @Override
            public void run() {
                final List<Model.Driver> all = Model.allDrivers(PrintActivity.this);
                String[] n = new String[all.size()];
                int cur = 0;
                for (int i = 0; i < n.length; i++) {
                    n[i] = all.get(i).name;
                    if (n[i].equals(Model.currentDriver(PrintActivity.this).name)) cur = i;
                }
                pickFrom("Driver", n, cur, new Picked() {
                    @Override
                    public void picked(int i) {
                        prefs.edit().putString("driver", all.get(i).name).apply();
                        buildOptions();
                    }
                });
            }
        });
    }

    private void save() {
        prefs.edit().putInt("paper", paper).putInt("quality", quality).putBoolean("color", color)
                .putBoolean("fill", fill).putBoolean("photoPaper", photoPaper).putFloat("fontPt", fontPt).apply();
        buildOptions();
    }

    interface Picked {
        void picked(int i);
    }

    private void pickFrom(String title, String[] items, int checked, final Picked cb) {
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(title);
        DialogInterface.OnClickListener l = new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int w) {
                d.dismiss();
                cb.picked(w);
            }
        };
        if (checked >= 0) b.setSingleChoiceItems(items, checked, l);
        else b.setItems(items, l);
        b.setNegativeButton("Cancel", null).show();
    }

    private void choosePrinter() {
        final List<Model.Printer> all = Model.printers(this);
        if (all.isEmpty()) {
            startActivity(new Intent(this, MainActivity.class));
            return;
        }
        String[] n = new String[all.size()];
        int cur = 0;
        Model.Printer sel = Model.selected(this);
        for (int i = 0; i < n.length; i++) {
            n[i] = all.get(i).name;
            if (sel != null && sel.uri.equals(all.get(i).uri)) cur = i;
        }
        pickFrom("Printer", n, cur, new Picked() {
            @Override
            public void picked(int i) {
                prefs.edit().putString("selected", all.get(i).uri).apply();
                buildOptions();
            }
        });
    }

    // ---------------- Preview ----------------

    private int previewGen;

    private void makePreview() {
        if (preview == null) return;
        final int gen = ++previewGen;
        final Model.Paper pp = Model.PAPERS[paper];
        final float margin = Model.currentDriver(this).marginMm;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Docs.Base doc = buildDoc(pp, margin);
                    int w = Math.round(pp.wMm / 25.4f * 60), h = Math.round(pp.hMm / 25.4f * 60);
                    final Bitmap bmp = doc.draw(0, w, h);
                    if (doc instanceof Docs.Pdf) ((Docs.Pdf) doc).close();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (gen == previewGen) preview.setImageBitmap(bmp);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            status.setText(e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private File pdfCopy;

    private Docs.Base buildDoc(Model.Paper pp, float margin) throws Exception {
        if (kind.equals("pdf")) {
            synchronized (this) {
                if (pdfCopy == null) pdfCopy = Docs.copyToCache(this, uris.get(0), "print.pdf");
            }
            return new Docs.Pdf(pdfCopy, margin, pp.wMm);
        }
        if (kind.equals("text")) {
            String t = textBox == null ? "" : textBox.getText().toString();
            return new Docs.Text(t, fontPt, margin, pp.wMm, pp.hMm);
        }
        return new Docs.Images(this, uris, fill, margin, pp.wMm);
    }

    // ---------------- Printing ----------------

    private void setBusy(boolean b, String msg) {
        printing = b;
        spinner.setVisibility(b ? View.VISIBLE : View.GONE);
        printBtn.setEnabled(!b);
        printBtn.setAlpha(b ? 0.5f : 1f);
        status.setTextColor(Ui.TEXT);
        if (msg != null) status.setText(msg);
    }

    private void fail(String msg) {
        setBusy(false, null);
        status.setTextColor(Ui.RED);
        status.setText(msg);
    }

    private void startPrint() {
        if (printing) return;
        final Model.Printer pr = Model.selected(this);
        if (pr == null) {
            fail("Add a printer first (home screen → This Wi-Fi / Wi-Fi Direct).");
            return;
        }
        if (kind.equals("text") && (textBox == null || textBox.getText().toString().trim().isEmpty())) {
            fail("Type something first");
            return;
        }
        setBusy(true, "Starting…");

        if (pr.ssid != null && !Finder.directActive()) {
            setBusy(true, "Joining " + pr.ssid + "… approve the pop-up");
            Finder.connectSsid(this, pr.ssid, pr.password, new Finder.Connected() {
                @Override
                public void result(String host, String error) {
                    if (host == null) {
                        fail(error);
                        return;
                    }
                    pr.uri = pr.uri.replace(Model.hostOf(pr.uri), host);
                    Model.savePrinter(PrintActivity.this, pr);
                    doPrint(pr);
                }
            });
            return;
        }
        if (pr.p2pAddress != null) {
            // Wi-Fi Direct (P2P): reconnect if the printer isn't answering.
            new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean ok = true;
                    if (!pr.uri.startsWith("raw://")) {
                        try {
                            Jobs.query(pr.uri);
                        } catch (Exception e) {
                            ok = false;
                        }
                    }
                    final boolean reachable = ok;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (reachable) {
                                doPrint(pr);
                                return;
                            }
                            setBusy(true, "Connecting Wi-Fi Direct… accept on the printer if asked");
                            new Finder(PrintActivity.this).connectP2p(pr.p2pAddress, new Finder.Connected() {
                                @Override
                                public void result(String host, String error) {
                                    if (host == null) {
                                        fail(error);
                                        return;
                                    }
                                    pr.uri = pr.uri.replace(Model.hostOf(pr.uri), host);
                                    Model.savePrinter(PrintActivity.this, pr);
                                    doPrint(pr);
                                }
                            });
                        }
                    });
                }
            }).start();
            return;
        }
        doPrint(pr);
    }

    private void doPrint(final Model.Printer pr) {
        final Model.Paper pp = Model.PAPERS[paper];
        final Model.Driver d = Model.currentDriver(this);
        final Printing.Options o = new Printing.Options();
        d.apply(o);
        o.media = pp.keyword;
        o.widthMm = pp.wMm;
        o.heightMm = pp.hMm;
        o.color = color;
        o.copies = copies;
        if (QUALITY_VAL[quality] != 0) o.quality = QUALITY_VAL[quality];
        if (photoPaper) o.mediaType = "photographic-glossy";
        o.jobName = kind.equals("pdf") ? "PDF" : kind.equals("text") ? "Text" : "Photo";

        new Thread(new Runnable() {
            @Override
            public void run() {
                Docs.Base doc = null;
                try {
                    doc = buildDoc(pp, d.marginMm);
                    final String msg = Jobs.run(PrintActivity.this, pr, d, o, doc, new Printing.Progress() {
                        @Override
                        public void update(final String m) {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    status.setText(m);
                                }
                            });
                        }
                    });
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false, msg);
                            status.setTextColor(Ui.GREEN);
                        }
                    });
                } catch (final Throwable e) {
                    final String m = e instanceof OutOfMemoryError ? "Out of memory — try a lower-dpi driver"
                            : e.getMessage() == null ? e.toString() : e.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            fail(m);
                        }
                    });
                } finally {
                    if (doc instanceof Docs.Pdf) ((Docs.Pdf) doc).close();
                }
            }
        }).start();
    }
}
