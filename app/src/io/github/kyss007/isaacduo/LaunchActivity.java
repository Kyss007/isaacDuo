package io.github.kyss007.isaacduo;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;

/**
 * Invisible entry point that opens the bottom screen and closes right away. Droid Deck starts it from
 * Isaac's launch option (see MainActivity.LAUNCH_OPTION), so the bottom screen appears with the game.
 * An activity is used because Android only lets a foreground app start a foreground service.
 */
public class LaunchActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Settings.canDrawOverlays(this) && !BottomScreenService.running) {
            startForegroundService(new Intent(this, BottomScreenService.class));
        }
        finish();
    }
}
