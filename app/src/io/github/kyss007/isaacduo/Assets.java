package io.github.kyss007.isaacduo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Game art for the bottom screen. It is read from the player's own Isaac install (the packed
 * resource archives) and never shipped with the app. Decoded files are cached in the app's cache
 * folder; bitmaps are kept in memory once loaded, and misses are remembered too.
 */
final class Assets {
    static final String ISAAC_REL =
        "Android/data/com.droiddeck.launcher/files/steam/steamapps/common/The Binding of Isaac Rebirth";

    /** Droid Deck's Isaac install (SD card or internal storage), or null. */
    static File isaacDir() {
        File[] mounts = new File("/storage").listFiles();
        if (mounts != null) {
            for (File m : mounts) {
                File d = new File(m, ISAAC_REL);
                if (new File(d, "isaac-ng.exe").exists()) return d;
            }
        }
        File d = new File(Environment.getExternalStorageDirectory(), ISAAC_REL);
        return new File(d, "isaac-ng.exe").exists() ? d : null;
    }

    private final File cacheDir;
    private IsaacArchives archives;
    private final Map<String, Bitmap> bitmaps = new HashMap<>();
    private final BitmapFactory.Options opts = new BitmapFactory.Options();
    final Typeface font;

    Assets(Context ctx) {
        cacheDir = new File(ctx.getCacheDir(), "art");
        opts.inScaled = false;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Typeface tf = Typeface.MONOSPACE;
        try { tf = Typeface.createFromAsset(ctx.getAssets(), "fonts/PixelMplus10-Regular.ttf"); } catch (Exception ignored) {}
        font = tf;
    }

    /** A game file such as "gfx/ui/minimap2.png" as a bitmap, or null if the game doesn't have it. */
    Bitmap get(String gamePath) {
        if (gamePath == null || gamePath.isEmpty()) return null;
        String key = gamePath.toLowerCase();
        if (bitmaps.containsKey(key)) return bitmaps.get(key);
        Bitmap b = null;
        File cached = new File(cacheDir, key.replace('/', '_'));
        if (cached.exists()) b = BitmapFactory.decodeFile(cached.getPath(), opts);
        if (b == null) {
            if (archives == null) archives = IsaacArchives.open(isaacDir());
            byte[] data = archives.read(key);
            if (data != null) {
                b = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
                if (b != null) {
                    cacheDir.mkdirs();
                    try (FileOutputStream out = new FileOutputStream(cached)) { out.write(data); } catch (Exception ignored) {}
                }
            }
        }
        bitmaps.put(key, b);
        return b;
    }

    Bitmap ui(String name) { return get("gfx/ui/" + name); }
    Bitmap collectible(String gfx) { return get("gfx/items/collectibles/" + gfx); }
    Bitmap trinket(String gfx) { return get("gfx/items/trinkets/" + gfx); }
}
