package io.github.kyss007.isaacduo;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.AssetManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {
    private static final String MOD_DIR = "mods/isaacduo";
    private static final String OLD_MOD_DIR = "mods/isaac_3ds_dualscreen"; // pre-rename versions
    private static final String LAUNCHER_DIR = "REPENTOGONLauncher";
    /** Auto-launches isaacDuo's bottom screen + official REPENTOGON Linux recipe + our flags. */
    static final String LAUNCH_OPTION =
        "/system/bin/am broadcast --user 0 -n io.github.kyss007.isaacduo/.LaunchReceiver >/dev/null 2>&1; "
        + "echo \"%command% --luadebug --stealth-mode\" | sed 's|isaac-ng.exe|REPENTOGONLauncher/REPENTOGONLauncher.exe|' | sh";

    private static WeakReference<MainActivity> current = new WeakReference<>(null);
    private TextView status;

    /** Called by the service when the game closes. */
    static void finishIfOpen() {
        MainActivity a = current.get();
        if (a != null) a.finishAndRemoveTask();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = new WeakReference<>(this);
        getWindow().setStatusBarColor(0xFF120E0D);
        getWindow().setNavigationBarColor(0xFF120E0D);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF120E0D);
        root.setPadding(dp(28), dp(28), dp(28), dp(28));
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("isaacDuo");
        title.setTextColor(0xFFF5EBD8);
        title.setTextSize(26);
        title.setPadding(0, 0, 0, dp(16));
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(0xFFB5A392);
        status.setTextSize(15);
        status.setPadding(0, 0, 0, dp(20));
        root.addView(status);

        root.addView(button("Launch Bottom Screen", 0xFF2F5A27, v -> launch()));
        root.addView(button("Close Bottom Screen", 0xFF4A2A26, v -> {
            stopService(new Intent(this, BottomScreenService.class));
            refresh();
        }));
        root.addView(button("Install / Update Isaac Mod", 0xFF3A3029, v -> installMod()));

        TextView optLabel = new TextView(this);
        optLabel.setText("One-time setup: in Droid Deck, set Isaac's launch options to:");
        optLabel.setTextColor(0xFFB5A392);
        optLabel.setTextSize(15);
        optLabel.setPadding(0, dp(12), 0, dp(6));
        root.addView(optLabel);
        TextView opt = new TextView(this);
        opt.setText(LAUNCH_OPTION);
        opt.setTextIsSelectable(true);
        opt.setTypeface(android.graphics.Typeface.MONOSPACE);
        opt.setTextColor(0xFFF5EBD8);
        opt.setTextSize(13);
        opt.setBackgroundColor(0xFF1C1614);
        opt.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(opt);
        Button copy = button("Copy Launch Option", 0xFF3A3029, v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Isaac launch option", LAUNCH_OPTION));
            status.setText("Launch option copied.");
        });
        ((LinearLayout.LayoutParams) copy.getLayoutParams()).topMargin = dp(8);
        root.addView(copy);
        root.addView(button("Overlay Permission", 0xFF2A2420, v -> startActivity(new Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))));
        root.addView(button("Files Permission", 0xFF2A2420, v -> startActivity(new Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())))));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF120E0D);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (current.get() == this) current.clear();
        super.onDestroy();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private Button button(String label, int color, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextColor(0xFFF5EBD8);
        btn.setTextSize(17);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(6));
        bg.setStroke(dp(2), 0xFF443731);
        btn.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(360), dp(56));
        lp.bottomMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(l);
        return btn;
    }

    private void refresh() {
        StringBuilder sb = new StringBuilder();
        sb.append(Settings.canDrawOverlays(this) ? "Overlay: granted\n" : "Overlay: NOT granted\n");
        sb.append(Environment.isExternalStorageManager() ? "Files: granted\n" : "Files: NOT granted\n");
        sb.append(Assets.isaacDir() != null ? "Isaac: found\n" : "Isaac: not found (install it in Droid Deck)\n");
        Boolean rg = BottomScreenService.repentogon;
        sb.append(rg == null ? "REPENTOGON: unknown (start a run)\n"
            : rg ? "REPENTOGON: running\n" : "REPENTOGON: NOT running - set the launch option below\n");
        sb.append(BottomScreenService.running ? "Bottom screen: running" : "Bottom screen: stopped");
        status.setText(sb);
    }

    private void launch() {
        if (!Settings.canDrawOverlays(this)) {
            status.setText("Grant the overlay permission first.");
            return;
        }
        startForegroundService(new Intent(this, BottomScreenService.class));
        // Close this window so input focus (and the controller) goes straight back to the game.
        finishAndRemoveTask();
    }

    private void installMod() {
        if (!Environment.isExternalStorageManager()) {
            status.setText("Grant the files permission first.");
            return;
        }
        File isaac = Assets.isaacDir();
        if (isaac == null) {
            status.setText("Isaac install not found under Droid Deck.");
            return;
        }
        File dir = new File(isaac, MOD_DIR);
        try {
            // Leftovers from the old version that must not stay active.
            deleteTree(new File(isaac, OLD_MOD_DIR));
            deleteTree(new File(dir, "resources"));
            deleteTree(new File(dir, "resources-dlc3"));
            copyAssetDir(getAssets(), "mod", dir);
            // The launcher keeps itself and REPENTOGON up to date, so only install it when missing.
            File launcher = new File(isaac, LAUNCHER_DIR);
            boolean freshLauncher = !new File(launcher, "REPENTOGONLauncher.exe").exists();
            if (freshLauncher) unzipAsset(getAssets(), "REPENTOGONLauncher.zip", launcher);
            status.setText("Installed:\n" + dir.getPath()
                + (freshLauncher ? "\n" + launcher.getPath() : "\nREPENTOGON Launcher already present")
                + "\n\nRestart Isaac to load it.");
        } catch (Exception e) {
            status.setText("Install failed: " + e.getMessage());
        }
    }

    private static void copyAssetDir(AssetManager am, String path, File out) throws Exception {
        String[] children = am.list(path);
        if (children == null || children.length == 0) {
            out.getParentFile().mkdirs();
            try (InputStream in = am.open(path); OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            return;
        }
        out.mkdirs();
        for (String c : children) copyAssetDir(am, path + "/" + c, new File(out, c));
    }

    private static void unzipAsset(AssetManager am, String asset, File outDir) throws Exception {
        String root = outDir.getCanonicalPath() + File.separator;
        try (ZipInputStream zin = new ZipInputStream(am.open(asset))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = zin.getNextEntry()) != null) {
                File out = new File(outDir, e.getName());
                if (!out.getCanonicalPath().startsWith(root)) throw new SecurityException("bad zip entry " + e.getName());
                if (e.isDirectory()) { out.mkdirs(); continue; }
                out.getParentFile().mkdirs();
                try (OutputStream os = new FileOutputStream(out)) {
                    int n;
                    while ((n = zin.read(buf)) > 0) os.write(buf, 0, n);
                }
            }
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
