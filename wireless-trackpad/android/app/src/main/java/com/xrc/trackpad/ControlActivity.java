package com.xrc.trackpad;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** The control screen with 4 tabs: Trackpad, Keyboard, Media, Game. */
public class ControlActivity extends Activity {
    private static final String[] TABS = {"Trackpad", "Keyboard", "Media", "Game"};

    private SharedPreferences prefs;
    private TextView statusDot, statusText;
    private final View[] pages = new View[4];
    private final TextView[] tabs = new TextView[4];
    private EditText typeBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("trackpad", MODE_PRIVATE);
        TrackpadView.sensitivity = prefs.getFloat("sens", 1.0f);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        int p = Ui.dp(this, 12);
        root.setPadding(p, Ui.dp(this, 28), p, p);

        // Top bar
        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        statusDot = Ui.text(this, "●", 14, Ui.DIM);
        top.addView(statusDot);
        statusText = Ui.text(this, Net.I.name == null ? "" : Net.I.name, 15, Ui.TEXT);
        statusText.setPadding(Ui.dp(this, 8), 0, 0, 0);
        top.addView(statusText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView leave = Ui.key(this, "Disconnect");
        leave.setTextSize(13);
        top.addView(leave, new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 38)));
        Ui.tap(leave, new Runnable() {
            @Override
            public void run() {
                finish();
            }
        });
        root.addView(top);

        // Pages
        FrameLayout content = new FrameLayout(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        clp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 8));
        root.addView(content, clp);
        pages[0] = trackpadPage();
        pages[1] = keyboardPage();
        pages[2] = mediaPage();
        pages[3] = gamePage();
        for (View v : pages) content.addView(v, new FrameLayout.LayoutParams(-1, -1));

        // Tab bar
        LinearLayout bar = Ui.row(this);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            tabs[i] = Ui.key(this, TABS[i]);
            tabs[i].setTextSize(13);
            bar.addView(tabs[i], Ui.weight(this, 1, 46));
            Ui.tap(tabs[i], new Runnable() {
                @Override
                public void run() {
                    show(idx);
                }
            });
        }
        root.addView(bar);

        setContentView(root);
        show(prefs.getInt("tab", 0));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Net.I.setListener(new Net.Listener() {
            @Override
            public void onStatus(boolean connected, String message) {
                statusDot.setTextColor(connected ? Ui.GREEN : Ui.RED);
                String n = Net.I.name == null ? "PC" : Net.I.name;
                statusText.setText(connected ? n : n + " · " + message);
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        Net.I.setListener(null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Net.I.stop();
    }

    private void show(int idx) {
        prefs.edit().putInt("tab", idx).apply();
        for (int i = 0; i < 4; i++) {
            pages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabs[i].setSelected(i == idx);
            tabs[i].setTextColor(i == idx ? Ui.ACCENT : Ui.DIM);
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (idx == 1) {
            typeBox.requestFocus();
            imm.showSoftInput(typeBox, InputMethodManager.SHOW_IMPLICIT);
        } else if (typeBox != null) {
            imm.hideSoftInputFromWindow(typeBox.getWindowToken(), 0);
            typeBox.clearFocus();
        }
    }

    private static void send(String s) {
        Net.I.send(s);
    }

    private Runnable cmd(final String s) {
        return new Runnable() {
            @Override
            public void run() {
                send(s);
            }
        };
    }

    // ---------- Trackpad ----------

    private View trackpadPage() {
        LinearLayout page = Ui.column(this);

        LinearLayout sensRow = Ui.row(this);
        sensRow.setGravity(Gravity.CENTER_VERTICAL);
        sensRow.addView(Ui.text(this, "Speed", 13, Ui.DIM));
        SeekBar sens = new SeekBar(this);
        sens.setMax(30);                                         // 0.25x .. 3.25x
        sens.setProgress(Math.round((TrackpadView.sensitivity - 0.25f) * 10));
        sens.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                TrackpadView.sensitivity = 0.25f + v / 10f;
                prefs.edit().putFloat("sens", TrackpadView.sensitivity).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        sensRow.addView(sens, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(sensRow);

        page.addView(new TrackpadView(this, "tap = click · 2 fingers = scroll / right-click"),
                new LinearLayout.LayoutParams(-1, 0, 1f));
        page.addView(mouseButtons());
        return page;
    }

    private LinearLayout mouseButtons() {
        LinearLayout row = Ui.row(this);
        TextView l = Ui.key(this, "Left");
        TextView m = Ui.key(this, "Middle");
        TextView r = Ui.key(this, "Right");
        row.addView(l, Ui.weight(this, 2, 64));
        row.addView(m, Ui.weight(this, 1, 64));
        row.addView(r, Ui.weight(this, 2, 64));
        Ui.hold(l, cmd("D L"), cmd("U L"));
        Ui.hold(m, cmd("D M"), cmd("U M"));
        Ui.hold(r, cmd("D R"), cmd("U R"));
        return row;
    }

    // ---------- Keyboard ----------

    private String lastTyped = "";
    private boolean resetting;

    private View keyboardPage() {
        LinearLayout page = Ui.column(this);

        typeBox = new EditText(this);
        typeBox.setHint("Tap here and type — it appears on your PC");
        typeBox.setHintTextColor(Ui.DIM);
        typeBox.setTextColor(Ui.TEXT);
        typeBox.setBackground(Ui.rounded(this, Ui.CARD, 12));
        int pad = Ui.dp(this, 14);
        typeBox.setPadding(pad, pad, pad, pad);
        typeBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        typeBox.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        typeBox.setMaxLines(3);
        typeBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                if (resetting) return;
                String now = e.toString();
                // Send only what changed: backspaces for removed text, then the new text.
                int same = 0;
                int max = Math.min(now.length(), lastTyped.length());
                while (same < max && now.charAt(same) == lastTyped.charAt(same)) same++;
                for (int i = same; i < lastTyped.length(); i++) send("K backspace");
                String added = now.substring(same);
                lastTyped = now;
                if (!added.isEmpty()) {
                    String[] lines = added.split("\n", -1);
                    for (int i = 0; i < lines.length; i++) {
                        if (i > 0) send("K enter");
                        if (!lines[i].isEmpty()) send("T " + lines[i]);
                    }
                }
                if (now.length() > 200 || now.endsWith("\n")) clearBox();
            }
        });
        typeBox.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int action, KeyEvent ev) {
                send("K enter");
                clearBox();
                return true;
            }
        });
        // Backspace with an empty box (hardware-style key events)
        typeBox.setOnKeyListener(new View.OnKeyListener() {
            @Override
            public boolean onKey(View v, int code, KeyEvent ev) {
                if (ev.getAction() == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_DEL && lastTyped.isEmpty()) {
                    send("K backspace");
                    return true;
                }
                return false;
            }
        });
        page.addView(typeBox, new LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT));

        String[][] rows = {
                {"Esc", "esc", "Tab", "tab", "⌫", "backspace", "Enter", "enter"},
                {"←", "left", "↑", "up", "↓", "down", "→", "right"},
                {"Copy", "ctrl+c", "Paste", "ctrl+v", "Undo", "ctrl+z", "All", "ctrl+a"},
                {"Win", "win", "Alt+Tab", "alt+tab", "Del", "delete", "Clear", ""},
        };
        for (String[] r : rows) {
            LinearLayout row = Ui.row(this);
            for (int i = 0; i < r.length; i += 2) {
                final String label = r[i], key = r[i + 1];
                TextView k = Ui.key(this, label);
                k.setTextSize(14);
                row.addView(k, Ui.weight(this, 1, 50));
                if (key.isEmpty()) {
                    Ui.tap(k, new Runnable() {
                        @Override
                        public void run() {
                            clearBox();
                        }
                    });
                } else if (key.equals("backspace") || key.equals("left") || key.equals("right")
                        || key.equals("up") || key.equals("down") || key.equals("delete")) {
                    Ui.repeat(k, cmd("K " + key));
                } else {
                    Ui.tap(k, cmd("K " + key));
                }
            }
            page.addView(row);
        }

        // Small trackpad under the keys so you can click where to type.
        page.addView(new TrackpadView(this, null), new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    private void clearBox() {
        resetting = true;
        typeBox.setText("");
        lastTyped = "";
        resetting = false;
    }

    // ---------- Media ----------

    private View mediaPage() {
        LinearLayout page = Ui.column(this);
        String[][] rows = {
                {"⏮", "prev", "⏯", "playpause", "⏭", "next"},
                {"🔉", "voldown", "🔇", "volmute", "🔊", "volup"},
        };
        for (String[] r : rows) {
            LinearLayout row = Ui.row(this);
            for (int i = 0; i < r.length; i += 2) {
                TextView k = Ui.key(this, r[i]);
                k.setTextSize(30);
                row.addView(k, Ui.weight(this, 1, 96));
                String key = r[i + 1];
                if (key.startsWith("vol") && !key.equals("volmute")) Ui.repeat(k, cmd("K " + key));
                else Ui.tap(k, cmd("K " + key));
            }
            page.addView(row);
        }
        LinearLayout row = Ui.row(this);
        String[][] extra = {{"Space", "space"}, {"Full screen (F)", "f"}, {"Esc", "esc"}};
        for (String[] x : extra) {
            TextView k = Ui.key(this, x[0]);
            k.setTextSize(13);
            row.addView(k, Ui.weight(this, 1, 52));
            Ui.tap(k, cmd("K " + x[1]));
        }
        page.addView(row);
        page.addView(new TrackpadView(this, "trackpad"), new LinearLayout.LayoutParams(-1, 0, 1f));
        return page;
    }

    // ---------- Game ----------

    private boolean editMode;

    private static final String[][] GAME_DEFAULTS = {
            // slot, default key
            {"up", "w"}, {"left", "a"}, {"down", "s"}, {"right", "d"},
            {"a1", "space"}, {"a2", "shift"}, {"a3", "e"}, {"a4", "f"},
            {"a5", "r"}, {"a6", "q"}, {"a7", "ctrl"}, {"a8", "esc"},
            {"n1", "1"}, {"n2", "2"}, {"n3", "3"}, {"n4", "4"}, {"n5", "tab"}, {"n6", "m"},
    };

    private String keyFor(String slot) {
        for (String[] d : GAME_DEFAULTS) {
            if (d[0].equals(slot)) return prefs.getString("game_" + slot, d[1]);
        }
        return "space";
    }

    private TextView gameKey(final String slot) {
        final TextView k = Ui.key(this, keyFor(slot).toUpperCase());
        k.setTextSize(15);
        final boolean[] down = {false};
        Ui.hold(k, new Runnable() {
            @Override
            public void run() {
                if (editMode) return;
                down[0] = true;
                send("KD " + keyFor(slot));
            }
        }, new Runnable() {
            @Override
            public void run() {
                if (editMode) {
                    changeKey(slot, k);
                    return;
                }
                if (down[0]) send("KU " + keyFor(slot));
                down[0] = false;
            }
        });
        return k;
    }

    private void changeKey(final String slot, final TextView label) {
        final EditText e = new EditText(this);
        e.setText(keyFor(slot));
        e.setTextColor(Ui.TEXT);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Key for this button")
                .setMessage("Examples: w, space, shift, ctrl, alt, e, 1, f5, tab, esc, enter, up, left")
                .setView(e)
                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String v = e.getText().toString().trim().toLowerCase();
                        if (v.isEmpty()) return;
                        prefs.edit().putString("game_" + slot, v).apply();
                        label.setText(v.toUpperCase());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private View gamePage() {
        LinearLayout page = Ui.column(this);

        LinearLayout head = Ui.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        final TextView info = Ui.text(this, "Hold a button = hold the key", 13, Ui.DIM);
        head.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final TextView edit = Ui.key(this, "Edit keys");
        edit.setTextSize(13);
        head.addView(edit, new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 38)));
        Ui.tap(edit, new Runnable() {
            @Override
            public void run() {
                editMode = !editMode;
                edit.setText(editMode ? "Done" : "Edit keys");
                edit.setTextColor(editMode ? Ui.ACCENT : Ui.TEXT);
                info.setText(editMode ? "Tap a button to change its key" : "Hold a button = hold the key");
            }
        });
        page.addView(head);

        // Movement pad (left) + action buttons (right)
        LinearLayout top = Ui.row(this);

        LinearLayout pad = Ui.column(this);
        LinearLayout r1 = Ui.row(this), r2 = Ui.row(this);
        r1.addView(new View(this), Ui.weight(this, 1, 58));
        r1.addView(gameKey("up"), Ui.weight(this, 1, 58));
        r1.addView(new View(this), Ui.weight(this, 1, 58));
        r2.addView(gameKey("left"), Ui.weight(this, 1, 58));
        r2.addView(gameKey("down"), Ui.weight(this, 1, 58));
        r2.addView(gameKey("right"), Ui.weight(this, 1, 58));
        pad.addView(r1);
        pad.addView(r2);
        top.addView(pad, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));

        LinearLayout actions = Ui.column(this);
        String[][] act = {{"a1", "a2"}, {"a3", "a4"}, {"a5", "a6"}, {"a7", "a8"}};
        for (String[] pair : act) {
            LinearLayout r = Ui.row(this);
            r.addView(gameKey(pair[0]), Ui.weight(this, 1, 44));
            r.addView(gameKey(pair[1]), Ui.weight(this, 1, 44));
            actions.addView(r);
        }
        top.addView(actions, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(top);

        // Aim / camera area
        page.addView(new TrackpadView(this, "aim / look"), new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout nums = Ui.row(this);
        for (String s : new String[]{"n1", "n2", "n3", "n4", "n5", "n6"}) {
            nums.addView(gameKey(s), Ui.weight(this, 1, 46));
        }
        page.addView(nums);

        LinearLayout clicks = Ui.row(this);
        TextView l = Ui.key(this, "Shoot (L)");
        TextView r = Ui.key(this, "Aim (R)");
        clicks.addView(l, Ui.weight(this, 1, 56));
        clicks.addView(r, Ui.weight(this, 1, 56));
        Ui.hold(l, cmd("D L"), cmd("U L"));
        Ui.hold(r, cmd("D R"), cmd("U R"));
        page.addView(clicks);
        return page;
    }
}
