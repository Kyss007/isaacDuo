package io.github.kyss007.isaacduo;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * EID's inline icon sheet, read straight from the user's installed External Item Descriptions mod
 * (eid_inline_icons.png + .anm2); nothing is bundled. Maps (animation, frame) to a crop rectangle.
 */
final class EidIcons {
    Bitmap sheet;
    private final Map<String, List<Rect>> frames = new HashMap<>();

    static EidIcons load() {
        EidIcons e = new EidIcons();
        try {
            File isaac = Assets.isaacDir();
            File[] mods = isaac == null ? null : new File(isaac, "mods").listFiles();
            if (mods == null) return e;
            for (File m : mods) {
                if (!m.getName().toLowerCase().startsWith("external item descriptions")) continue;
                File gfx = new File(m, "resources/gfx");
                File png = new File(gfx, "eid_inline_icons.png"), anm = new File(gfx, "eid_inline_icons.anm2");
                if (!png.exists() || !anm.exists()) continue;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                e.sheet = BitmapFactory.decodeFile(png.getPath(), o);
                e.parse(new String(Files.readAllBytes(anm.toPath()), StandardCharsets.UTF_8));
                break;
            }
        } catch (Exception ignored) {
            // descriptions just render without icons
        }
        return e;
    }

    private static final Pattern ANIM = Pattern.compile("<Animation Name=\"([^\"]*)\"(.*?)</Animation>", Pattern.DOTALL);
    private static final Pattern LAYER = Pattern.compile("<LayerAnimation [^>]*>(.*?)</LayerAnimation>", Pattern.DOTALL);
    private static final Pattern FRAME = Pattern.compile("<Frame ([^>]*)/>");

    private static int attr(String a, String name) {
        Matcher m = Pattern.compile("\\b" + name + "=\"(-?[0-9.]+)\"").matcher(a);
        return m.find() ? (int) Double.parseDouble(m.group(1)) : 0;
    }

    /** Expands each animation's first non-empty layer into one crop per timeline frame (Delay respected). */
    private void parse(String xml) {
        Matcher am = ANIM.matcher(xml);
        while (am.find()) {
            Matcher lm = LAYER.matcher(am.group(2));
            while (lm.find()) {
                List<Rect> timeline = new ArrayList<>();
                Matcher fm = FRAME.matcher(lm.group(1));
                while (fm.find()) {
                    String a = fm.group(1);
                    int x = attr(a, "XCrop"), y = attr(a, "YCrop"), w = attr(a, "Width"), h = attr(a, "Height");
                    int delay = Math.max(1, attr(a, "Delay"));
                    for (int d = 0; d < delay; d++) timeline.add(new Rect(x, y, x + w, y + h));
                }
                if (!timeline.isEmpty()) { frames.put(am.group(1), timeline); break; }
            }
        }
    }

    Rect crop(String anim, int frame) {
        List<Rect> t = frames.get(anim);
        if (t == null || t.isEmpty()) return null;
        return t.get(Math.max(0, Math.min(frame, t.size() - 1)));
    }
}
