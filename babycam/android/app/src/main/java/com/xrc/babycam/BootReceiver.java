package com.xrc.babycam;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/** Restarts the baby cam after the tablet reboots (e.g. after a power cut). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        SharedPreferences p = c.getSharedPreferences("babycam", Context.MODE_PRIVATE);
        if (!"camera".equals(p.getString("role", "")) || !p.getBoolean("autostart", true)) return;
        try {
            Intent s = new Intent(c, CamService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
        } catch (Exception ignored) {
        }
        try {
            Intent a = new Intent(c, CamActivity.class);
            a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(a);
        } catch (Exception ignored) {
        }
    }
}
