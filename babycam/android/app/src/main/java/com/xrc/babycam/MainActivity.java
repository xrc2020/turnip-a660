package com.xrc.babycam;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/** First screen: is this device the camera (tablet) or the viewer (your phone)? */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences prefs = getSharedPreferences("babycam", MODE_PRIVATE);
        String role = prefs.getString("role", "");
        if (!getIntent().getBooleanExtra("choose", false)) {
            if (role.equals("camera")) {
                open(CamActivity.class);
                return;
            }
            if (role.equals("viewer")) {
                open(FindActivity.class);
                return;
            }
        }

        LinearLayout col = Ui.column(this);
        col.setBackgroundColor(Ui.BG);
        col.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 24);
        col.setPadding(p, p, p, p);
        TextView title = Ui.text(this, "Baby Cam", 32, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        TextView sub = Ui.text(this, "What is this device for?", 16, Ui.DIM);
        sub.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 24));
        col.addView(sub);

        TextView camera = Ui.key(this, "📷  Camera\nPut this one near the baby");
        TextView viewer = Ui.key(this, "📱  Viewer\nWatch and listen on this one");
        for (TextView t : new TextView[]{camera, viewer}) {
            t.setTextSize(18);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 110));
            lp.setMargins(0, 0, 0, Ui.dp(this, 14));
            col.addView(t, lp);
        }
        Ui.tap(camera, new Runnable() {
            @Override
            public void run() {
                open(CamActivity.class);
            }
        });
        Ui.tap(viewer, new Runnable() {
            @Override
            public void run() {
                open(FindActivity.class);
            }
        });
        setContentView(col);
    }

    private void open(Class<?> c) {
        startActivity(new Intent(this, c));
        finish();
    }
}
