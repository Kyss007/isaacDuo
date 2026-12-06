package io.github.kyss007.isaacduo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.WindowManager;

import java.util.List;

/**
 * Shows the bottom screen on the secondary display and runs the link to the game.
 * Started only by the user from MainActivity. Closes itself (and the activity) when the
 * game's connection drops and doesn't come back — i.e. Isaac / Droid Deck was closed.
 */
public class BottomScreenService extends Service implements Link.Listener {
    private static final String TAG = "isaacDuo";
    private static final String CHANNEL = "isaacduo";
    private static final long RECONNECT_GRACE_MS = 4000; // covers `luamod` reloads

    static volatile boolean running;
    /** Last REPENTOGON status reported by the game (null = no game seen yet). */
    static volatile Boolean repentogon;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final GameState state = new GameState();
    private Link link;
    private WindowManager wm;
    private BottomScreenView view;

    private final Runnable gameGone = () -> {
        Log.i(TAG, "game connection gone, closing");
        stopSelf();
        MainActivity.finishIfOpen();
    };

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "isaacDuo", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        PendingIntent pi = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
            .setContentTitle("isaacDuo")
            .setContentText("Bottom screen active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
        startForeground(101, n);

        showOverlay();
        link = new Link(this);
        link.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        main.removeCallbacksAndMessages(null);
        if (link != null) link.stop();
        if (view != null && wm != null) {
            try { wm.removeViewImmediate(view); } catch (Exception ignored) {}
        }
        view = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void showOverlay() {
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        DisplayManager dm = getSystemService(DisplayManager.class);
        Display target = null;
        for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() != Display.DEFAULT_DISPLAY) { target = d; break; }
        }
        if (target == null) { Log.w(TAG, "no secondary display"); stopSelf(); return; }

        // Android 12+: a window context is required to add an overlay to another display from a service.
        Context wctx = createWindowContext(target, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        wm = wctx.getSystemService(WindowManager.class);
        view = new BottomScreenView(wctx, state, new Assets(wctx), cmd -> link.send(cmd));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE        // gamepad input stays with the game
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        wm.addView(view, lp);
    }

    // ------------------------------------------------------------------ Link.Listener (main thread)

    @Override
    public void onConnected() {
        main.removeCallbacks(gameGone);
    }

    @Override
    public void onLines(List<String> lines) {
        boolean dirty = false;
        for (String l : lines) dirty |= state.apply(l);
        if (dirty && view != null) view.stateChanged();
    }

    @Override
    public void onDisconnected() {
        main.postDelayed(gameGone, RECONNECT_GRACE_MS);
    }
}
