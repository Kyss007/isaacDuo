package io.github.kyss007.isaacduo;

import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

/**
 * Starts the bottom screen when triggered from Isaac's launch option via `am broadcast`.
 * Bounces through invisible LaunchActivity on the secondary display (so it never pauses or races
 * with the game launcher on Display 0) using SYSTEM_ALERT_WINDOW's BAL exemption.
 */
public class LaunchReceiver extends BroadcastReceiver {
    private static final String TAG = "isaacDuo";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Settings.canDrawOverlays(context) || BottomScreenService.running) return;
        try {
            Intent i = new Intent(context, LaunchActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Bundle opts = null;
            DisplayManager dm = context.getSystemService(DisplayManager.class);
            if (dm != null) {
                for (Display d : dm.getDisplays()) {
                    if (d.getDisplayId() != Display.DEFAULT_DISPLAY) {
                        opts = ActivityOptions.makeBasic().setLaunchDisplayId(d.getDisplayId()).toBundle();
                        break;
                    }
                }
            }
            context.startActivity(i, opts);
        } catch (Throwable t) {
            Log.e(TAG, "LaunchReceiver failed to start LaunchActivity", t);
        }
    }
}
