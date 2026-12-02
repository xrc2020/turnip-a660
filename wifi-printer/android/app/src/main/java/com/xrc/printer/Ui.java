package com.xrc.printer;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colors and small helpers for the dark minimal look. */
public final class Ui {
    static final int BG = 0xFF0E0F11;
    static final int CARD = 0xFF1A1C20;
    static final int CARD_PRESSED = 0xFF2C3038;
    static final int BORDER = 0xFF2A2D33;
    static final int TEXT = 0xFFE6E8EB;
    static final int DIM = 0xFF8A9099;
    static final int ACCENT = 0xFF4FC3F7;
    static final int RED = 0xFFEF5350;
    static final int GREEN = 0xFF66BB6A;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    static StateListDrawable keyBg(Context c) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, rounded(c, CARD_PRESSED, 12));
        s.addState(new int[]{android.R.attr.state_selected}, rounded(c, 0xFF1F3A47, 12));
        s.addState(new int[]{}, rounded(c, CARD, 12));
        return s;
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    /** A rounded, pressable key. */
    static TextView key(Context c, String label) {
        TextView t = text(c, label, 16, TEXT);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setBackground(keyBg(c));
        t.setClickable(true);
        t.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
        return t;
    }

    static LinearLayout.LayoutParams weight(Context c, float w, int heightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                heightDp > 0 ? dp(c, heightDp) : LinearLayout.LayoutParams.MATCH_PARENT, w);
        int m = dp(c, 4);
        lp.setMargins(m, m, m, m);
        return lp;
    }

    static LinearLayout row(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    static LinearLayout column(Context c) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.VERTICAL);
        return r;
    }

    static void tick(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** Runs down when pressed and up when released (for holding keys). */
    static void hold(final View v, final Runnable down, final Runnable up) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.setPressed(true);
                        tick(view);
                        down.run();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.setPressed(false);
                        up.run();
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    /** Runs the action once, then repeats it while the finger stays down. */
    static void repeat(final View v, final Runnable action) {
        final Runnable[] loop = new Runnable[1];
        loop[0] = new Runnable() {
            @Override
            public void run() {
                action.run();
                MAIN.postDelayed(loop[0], 60);
            }
        };
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.setPressed(true);
                        tick(view);
                        action.run();
                        MAIN.postDelayed(loop[0], 400);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.setPressed(false);
                        MAIN.removeCallbacks(loop[0]);
                        return true;
                    default:
                        return true;
                }
            }
        });
    }

    /** Simple tap action with a small vibration. */
    static void tap(final View v, final Runnable action) {
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                tick(view);
                action.run();
            }
        });
    }
}
