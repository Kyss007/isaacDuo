package io.github.kyss007.isaacduo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.util.Log;

/**
 * Starts the bottom screen when triggered from Isaac's launch option via `am broadcast`.
 * Apps with SYSTEM_ALERT_WINDOW granted are exempt from Android's background FGS start restriction.
 */
public class LaunchReceiver extends BroadcastReceiver {
    private static final String TAG = "isaacDuo";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Settings.canDrawOverlays(context) && !BottomScreenService.running) {
            try {
                Intent i = new Intent(context, LaunchActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
            } catch (Throwable t) {
                Log.e(TAG, "LaunchReceiver failed to start LaunchActivity", t);
            }
        }
    }
}
