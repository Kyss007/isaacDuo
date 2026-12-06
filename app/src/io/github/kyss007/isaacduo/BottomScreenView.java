package io.github.kyss007.isaacduo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.ReplacementSpan;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.HashMap;
import java.util.Map;

/**
 * The whole bottom screen, drawn on a 1280x960 virtual canvas scaled to fit.
 * Redraws only when the game state changes (and every frame while a slot is being held).
 */
final class BottomScreenView extends View {
    interface CommandSink { void send(String cmd); }

    private static final int W = 1280, H = 960;
    private static final long HOLD_MS = 550;

    // Palette
    private static final int BG_IN = 0xFF241C19, BG_OUT = 0xFF0D0A09;
    private static final int PANEL = 0xEB1C1614, BORDER = 0xFF443731, INNER = 0xFF0F0B0A;
    private static final int TEXT = 0xFFEFE5D5, TEXT_HI = 0xFFF7EEDC, MUTED = 0xFFB5A392;
    private static final int UP = 0xFF7BE07B, DOWN = 0xFFEB7373;
    private static final int READY = 0xFF55B832, HOLD = 0xFFD99B1E;

    // Layout (virtual pixels)
    private static final RectF TOP = new RectF(12, 12, 1268, 88);
    private static final RectF[] PICK = {
        new RectF(12, 100, 244, 196), new RectF(256, 100, 496, 196), new RectF(508, 100, 740, 196) };
    private static final RectF MAP = new RectF(12, 208, 740, 656);
    private static final RectF SLOT_ACTIVE = new RectF(12, 668, 292, 948);
    private static final RectF SLOT_POCKET = new RectF(304, 668, 522, 948);
    private static final RectF SLOT_TRINKET = new RectF(534, 668, 740, 948);
    // Split halves when a second active (Schoolbag) or second trinket (Mom's Purse, Belly Button) is held
    private static final RectF ACTIVE_TOP = new RectF(12, 668, 292, 805), ACTIVE_BOT = new RectF(12, 811, 292, 948);
    private static final RectF TRINKET_TOP = new RectF(534, 668, 740, 805), TRINKET_BOT = new RectF(534, 811, 740, 948);
    private static final RectF STATS = new RectF(752, 100, 1268, 424);
    private static final RectF DESC = new RectF(752, 436, 1268, 948);

    private final GameState s;
    private final Assets assets;
    private final CommandSink sink;

    private final Paint bmp = new Paint();
    private final Paint fill = new Paint();
    private final Paint bg = new Paint();
    private final TextPaint text = new TextPaint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    private float scale = 1, ox, oy;
    private boolean zoomMap;

    // Touch state
    private RectF pressed;
    private long pressStart;
    private boolean holdFired;
    private final Runnable holdTimer = this::fireHold;

    BottomScreenView(Context ctx, GameState state, Assets assets, CommandSink sink) {
        super(ctx);
        this.s = state;
        this.assets = assets;
        this.sink = sink;
        bmp.setFilterBitmap(false);
        bmp.setAntiAlias(false);
        text.setAntiAlias(false);
        text.setTypeface(assets.font);
        setBackgroundColor(BG_OUT);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        scale = Math.min(w / (float) W, h / (float) H);
        ox = (w - W * scale) / 2f;
        oy = (h - H * scale) / 2f;
        bg.setShader(new RadialGradient(w * 0.5f, h * 0.4f, Math.max(w, h) * 0.75f,
            new int[] { BG_IN, 0xFF16110F, BG_OUT }, new float[] { 0f, 0.65f, 1f }, Shader.TileMode.CLAMP));
    }

    // ------------------------------------------------------------------ drawing helpers

    private void panel(Canvas c, RectF r, int border) {
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(PANEL);
        c.drawRect(r, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(2);
        fill.setColor(INNER);
        c.drawRect(r.left + 4, r.top + 4, r.right - 4, r.bottom - 4, fill);
        fill.setStrokeWidth(3);
        fill.setColor(border);
        c.drawRect(r.left + 1.5f, r.top + 1.5f, r.right - 1.5f, r.bottom - 1.5f, fill);
        fill.setStyle(Paint.Style.FILL);
    }

    private void sprite(Canvas c, Bitmap b, int sx, int sy, int sw, int sh, float dx, float dy, float k) {
        if (b == null) return;
        src.set(sx, sy, sx + sw, sy + sh);
        dst.set(dx, dy, dx + sw * k, dy + sh * k);
        c.drawBitmap(b, src, dst, bmp);
    }

    private void whole(Canvas c, Bitmap b, float cx, float cy, float k) {
        if (b == null) return;
        sprite(c, b, 0, 0, b.getWidth(), b.getHeight(), cx - b.getWidth() * k / 2f, cy - b.getHeight() * k / 2f, k);
    }

    private float text(Canvas c, String str, float x, float baseline, int size, int color, Paint.Align align) {
        text.setTextSize(size);
        text.setColor(color);
        text.setTextAlign(align);
        c.drawText(str, x, baseline, text);
        return text.measureText(str);
    }

    // Marquee: text wider than its box pauses, scrolls to the end, pauses, and starts over.
    private static final float MARQUEE_SPEED = 60f;   // virtual px per second
    private static final long MARQUEE_PAUSE = 1200;   // ms at each end
    private static final long MARQUEE_FRAME = 50;     // redraw interval while scrolling (20 fps)
    private boolean marqueeActive;

    /** Draws str in [left, left+width]; centred (or left-aligned) if it fits, scrolling if not. */
    private void marquee(Canvas c, String str, float left, float width, float baseline, int size, int color, boolean center) {
        if (str == null || str.isEmpty()) return;
        text.setTextSize(size);
        float w = text.measureText(str);
        if (w <= width) {
            text(c, str, center ? left + width / 2f : left, baseline, size, color, center ? Paint.Align.CENTER : Paint.Align.LEFT);
            return;
        }
        float travel = w - width;
        long scrollMs = (long) (travel / MARQUEE_SPEED * 1000f);
        long cycle = MARQUEE_PAUSE * 2 + scrollMs;
        long tm = SystemClock.uptimeMillis() % cycle;
        float off = tm < MARQUEE_PAUSE ? 0 : tm < MARQUEE_PAUSE + scrollMs ? (tm - MARQUEE_PAUSE) * MARQUEE_SPEED / 1000f : travel;
        c.save();
        c.clipRect(left, baseline - size * 1.2f, left + width, baseline + size * 0.4f);
        text(c, str, left - Math.round(off), baseline, size, color, Paint.Align.LEFT);
        c.restore();
        marqueeActive = true;
    }

    // ------------------------------------------------------------------ frame

    @Override
    protected void onDraw(Canvas c) {
        marqueeActive = false;
        c.drawPaint(bg);
        c.save();
        c.translate(ox, oy);
        c.scale(scale, scale);
        if (s.inGame) {
            drawTopBar(c);
            drawPickups(c);
            drawMap(c);
            drawSlots(c);
            drawStats(c);
            drawDesc(c);
        } else {
            Bitmap logo = assets.get("gfx/ui/main menu/logo.png");
            if (logo != null) {
                // logo.png stacks the logo above its shadow; draw only the top half
                int lw = logo.getWidth(), lh = logo.getHeight() / 2;
                int k = Math.max(1, (int) Math.min(W * 0.7f / lw, H * 0.6f / lh));
                sprite(c, logo, 0, 0, lw, lh, (W - lw * k) / 2f, (H - lh * k) / 2f, k);
            }
            if (Boolean.FALSE.equals(s.repentogon)) {
                text(c, "REPENTOGON isn't running - finish the setup in the isaacDuo app",
                    W / 2f, H - 60, 30, MUTED, Paint.Align.CENTER);
            }
        }
        c.restore();
        if (pressed != null && !holdFired) postInvalidateOnAnimation();
        else if (marqueeActive) postInvalidateDelayed(MARQUEE_FRAME);
    }

    private static final String[] CURSES = { "Darkness", "Labyrinth", "Lost", "Unknown", "Cursed", "Maze", "Blind", "Giant" };

    private void drawTopBar(Canvas c) {
        panel(c, TOP, BORDER);
        float base = TOP.centerY() + 14;
        float x = TOP.left + 20;
        x += text(c, s.floor, x, base, 40, TEXT_HI, Paint.Align.LEFT) + 28;
        String meta = String.format("%02d:%02d", s.timeSec / 60, s.timeSec % 60);
        if (!s.seed.isEmpty()) meta += "  " + s.seed;
        text(c, meta, x, base - 2, 30, MUTED, Paint.Align.LEFT);

        float rx = TOP.right - 14;
        for (int i = CURSES.length - 1; i >= -1; i--) {
            String tag;
            int bgc, bc, tc;
            if (i == -1) {
                if (!s.paused) continue;
                tag = "PAUSED"; bgc = 0xFF7A1F1F; bc = 0xFFB83B3B; tc = 0xFFFFF2DC;
            } else {
                if ((s.curses & (1 << i)) == 0) continue;
                tag = CURSES[i]; bgc = 0xFF3B1E2D; bc = 0xFF753957; tc = 0xFFF7CDE1;
            }
            text.setTextSize(30);
            float w = text.measureText(tag) + 24;
            RectF r = new RectF(rx - w, TOP.top + 14, rx, TOP.bottom - 14);
            fill.setColor(bgc); c.drawRect(r, fill);
            fill.setStyle(Paint.Style.STROKE); fill.setStrokeWidth(2); fill.setColor(bc);
            c.drawRect(r, fill); fill.setStyle(Paint.Style.FILL);
            text(c, tag, r.centerX(), r.centerY() + 10, 30, tc, Paint.Align.CENTER);
            rx -= w + 8;
        }
    }

    private void drawPickups(Canvas c) {
        Bitmap sheet = assets.ui("hudpickups.png");
        // hudpickups.png: coin (0,0), key (16,0), bomb (0,16), golden key (16,16), golden bomb (32,16)
        int[][] icons = { { 0, 0 }, { s.goldenBomb ? 32 : 0, 16 }, { 16, s.goldenKey ? 16 : 0 } };
        int[] values = { s.coins, s.bombs, s.keys };
        for (int i = 0; i < 3; i++) {
            RectF r = PICK[i];
            panel(c, r, BORDER);
            String v = String.format("%02d", values[i]);
            text.setTextSize(50);
            float tw = text.measureText(v);
            float total = 64 + 14 + tw;
            float x = r.centerX() - total / 2f;
            sprite(c, sheet, icons[i][0], icons[i][1], 16, 16, x, r.centerY() - 32, 4);
            text(c, v, x + 78, r.centerY() + 18, 50, TEXT_HI, Paint.Align.LEFT);
        }
    }

    // ------------------------------------------------------------------ minimap

    // Per RoomShape frame in minimap2.png: {w, h, visitedX, visitedY, currentX, currentY, unvisitedX, unvisitedY}
    private static final int[][] SHAPES = {
        null,
        { 18, 16, 108, 48, 108, 112, 108, 176 }, { 18, 16, 126, 48, 126, 112, 126, 176 },
        { 18, 16, 144, 48, 144, 112, 144, 176 }, { 18, 32, 108, 0, 108, 64, 108, 128 },
        { 18, 32, 126, 0, 126, 64, 126, 128 }, { 36, 16, 108, 32, 108, 96, 108, 160 },
        { 36, 16, 144, 32, 144, 96, 144, 160 }, { 36, 32, 144, 0, 144, 64, 144, 128 },
        { 36, 32, 180, 0, 180, 64, 180, 128 }, { 36, 32, 216, 0, 216, 64, 216, 128 },
        { 36, 32, 180, 32, 180, 96, 180, 160 }, { 36, 32, 216, 32, 216, 96, 216, 160 },
    };

    // RoomType -> minimap_icons.png crop
    private static final Map<Integer, int[]> ICONS = new HashMap<>();
    static {
        ICONS.put(2, new int[] { 0, 0 });     // shop
        ICONS.put(4, new int[] { 64, 0 });    // treasure
        ICONS.put(5, new int[] { 16, 16 });   // boss
        ICONS.put(6, new int[] { 0, 16 });    // miniboss
        ICONS.put(7, new int[] { 16, 0 });    // secret
        ICONS.put(8, new int[] { 32, 0 });    // super secret
        ICONS.put(9, new int[] { 96, 16 });   // arcade
        ICONS.put(10, new int[] { 64, 16 });  // curse
        ICONS.put(11, new int[] { 32, 16 });  // challenge
        ICONS.put(12, new int[] { 48, 0 });   // library
        ICONS.put(13, new int[] { 80, 16 });  // sacrifice
        ICONS.put(14, new int[] { 96, 0 });   // devil
        ICONS.put(15, new int[] { 80, 0 });   // angel
        ICONS.put(17, new int[] { 48, 16 });  // boss rush
        ICONS.put(18, new int[] { 0, 32 });   // isaac's bedroom
        ICONS.put(19, new int[] { 16, 32 });  // barren bedroom
        ICONS.put(20, new int[] { 112, 16 }); // chest
        ICONS.put(21, new int[] { 112, 0 });  // dice
        ICONS.put(24, new int[] { 64, 32 });  // planetarium
        ICONS.put(29, new int[] { 0, 128 });  // ultra secret
    }

    /** Bounding-box cell and icon anchor for a room. LTL (9) has its SafeGridIndex one cell right. */
    private static float[] geom(GameState.Room r) {
        int sh = r.shape < 1 || r.shape > 12 ? 1 : r.shape;
        float bx = r.idx % 13 - (sh == 9 ? 1 : 0), by = r.idx / 13;
        float cw = 1, ch = 1, ix = bx + 0.5f, iy = by + 0.5f;
        switch (sh) {
            case 4: case 5: ch = 2; iy = by + 1; break;
            case 6: case 7: cw = 2; ix = bx + 1; break;
            case 8: cw = 2; ch = 2; ix = bx + 1; iy = by + 1; break;
            case 9: cw = 2; ch = 2; ix = bx + 1.5f; iy = by + 1.5f; break;
            case 10: cw = 2; ch = 2; ix = bx + 0.5f; iy = by + 1.5f; break;
            case 11: cw = 2; ch = 2; ix = bx + 1.5f; iy = by + 0.5f; break;
            case 12: cw = 2; ch = 2; ix = bx + 0.5f; iy = by + 0.5f; break;
        }
        return new float[] { sh, bx, by, cw, ch, ix, iy };
    }

    private void drawMap(Canvas c) {
        fill.setColor(0xFF110D0C);
        c.drawRect(MAP, fill);
        panelBorder(c, MAP);
        c.save();
        c.clipRect(MAP.left + 5, MAP.top + 5, MAP.right - 5, MAP.bottom - 5);
        float w = MAP.width(), h = MAP.height();
        if (s.mapLost) {
            Bitmap q = assets.ui("minimap_questionmark.png");
            if (q != null) sprite(c, q, 0, 0, 32, 32, MAP.centerX() - 64, MAP.centerY() - 64, 4);
            c.restore();
            return;
        }
        if (s.rooms.isEmpty()) { c.restore(); return; }

        float minX = 99, maxX = -1, minY = 99, maxY = -1, curX = 6.5f, curY = 6.5f;
        float[][] g = new float[s.rooms.size()][];
        for (int i = 0; i < g.length; i++) {
            GameState.Room r = s.rooms.get(i);
            float[] q = geom(r);
            g[i] = q;
            minX = Math.min(minX, q[1]); maxX = Math.max(maxX, q[1] + q[3] - 1);
            minY = Math.min(minY, q[2]); maxY = Math.max(maxY, q[2] + q[4] - 1);
            if (r.idx == s.mapCurrent) { curX = q[5]; curY = q[6]; }
        }
        float cols = Math.max(3, maxX - minX + 1), rows = Math.max(3, maxY - minY + 1);
        int fitK = (int) Math.max(1, Math.min(4, Math.min((w - 32) / (cols * 18), (h - 32) / (rows * 16))));
        int k;
        float x0, y0;
        if (zoomMap) {
            k = Math.min(10, Math.max(6, fitK + 2)); // always clearly closer than the fitted view
            x0 = MAP.centerX() - curX * 18 * k;
            y0 = MAP.centerY() - curY * 16 * k;
        } else {
            k = fitK;
            x0 = MAP.left + (w - (maxX - minX + 1) * 18 * k) / 2f - minX * 18 * k;
            y0 = MAP.top + (h - (maxY - minY + 1) * 16 * k) / 2f - minY * 16 * k;
        }
        x0 = Math.round(x0); y0 = Math.round(y0);

        Bitmap sheet = assets.ui("minimap2.png");
        // unvisited, then visited, then current on top
        for (int pass = 0; pass < 3; pass++) {
            for (int i = 0; i < g.length; i++) {
                GameState.Room r = s.rooms.get(i);
                boolean cur = r.idx == s.mapCurrent;
                int layer = cur ? 2 : r.visited ? 1 : 0;
                if (layer != pass) continue;
                if ((r.flags & 3) == 0 && !cur) continue;
                int[] sp = SHAPES[(int) g[i][0]];
                int sx = cur ? sp[4] : r.visited ? sp[2] : sp[6];
                int sy = cur ? sp[5] : r.visited ? sp[3] : sp[7];
                float px = x0 + g[i][1] * 18 * k, py = y0 + g[i][2] * 16 * k;
                if (sheet != null) {
                    sprite(c, sheet, sx, sy, sp[0], sp[1], px, py, k);
                } else {
                    fill.setColor(cur ? 0xFFF0F0F0 : r.visited ? 0xFF8C8C8C : 0xFF404040);
                    c.drawRect(px + k, py + k, px + sp[0] * k - k, py + sp[1] * k - k, fill);
                }
            }
        }
        Bitmap icons = assets.ui("minimap_icons.png");
        for (int i = 0; i < g.length; i++) {
            GameState.Room r = s.rooms.get(i);
            int[] ic = ICONS.get(r.type);
            if (ic == null || (r.flags & 4) == 0) continue;
            float cx = Math.round(x0 + g[i][5] * 18 * k - 8 * k), cy = Math.round(y0 + g[i][6] * 16 * k - 8 * k);
            sprite(c, icons, ic[0], ic[1], 16, 16, cx, cy, k);
        }
        c.restore();
    }

    private void panelBorder(Canvas c, RectF r) {
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(2); fill.setColor(0xFF090706);
        c.drawRect(r.left + 4, r.top + 4, r.right - 4, r.bottom - 4, fill);
        fill.setStrokeWidth(3); fill.setColor(BORDER);
        c.drawRect(r.left + 1.5f, r.top + 1.5f, r.right - 1.5f, r.bottom - 1.5f, fill);
        fill.setStyle(Paint.Style.FILL);
    }

    // ------------------------------------------------------------------ touch slots

    private float holdProgress(RectF slot) {
        if (pressed != slot || holdFired) return 0;
        return Math.min(1f, (SystemClock.uptimeMillis() - pressStart) / (float) HOLD_MS);
    }

    private void slotFrame(Canvas c, RectF r, boolean empty, boolean ready) {
        float p = holdProgress(r);
        int border = p > 0 ? HOLD : ready ? READY : BORDER;
        if (empty) {
            int save = c.saveLayerAlpha(r, 82);
            panel(c, r, BORDER);
            c.restoreToCount(save);
            return;
        }
        panel(c, r, border);
        if (pressed == r) {
            fill.setColor(0x22FFFFFF);
            c.drawRect(r.left + 5, r.top + 5, r.right - 5, r.bottom - 5, fill);
        }
        if (p > 0) {
            fill.setColor(HOLD);
            c.drawRect(r.left + 6, r.bottom - 14, r.left + 6 + (r.width() - 12) * p, r.bottom - 6, fill);
        }
    }

    private void slotName(Canvas c, RectF r, String name) {
        if (name == null || name.isEmpty()) return;
        boolean half = r.height() < 200;
        marquee(c, name, r.left + 14, r.width() - 28, r.bottom - (half ? 18 : 28), 30, TEXT, true);
    }

    /** An active item cell: sprite, charge bar and name; full slot at 4x, split half at 2x. */
    private void activeCell(Canvas c, RectF r, int id, int charge, int battery, boolean primary) {
        GameState.ItemDef act = id > 0 ? s.collectible(id) : null;
        boolean ready = primary && act != null && (act.maxCharge == 0 || charge + battery >= act.maxCharge);
        slotFrame(c, r, id <= 0, ready);
        if (id <= 0 || act == null) return;
        boolean half = r.height() < 200;
        int k = half ? 2 : 4;
        float cy = r.top + (half ? 52 : 108);
        boolean bar = act.maxCharge > 0;
        float cx = r.centerX() - (bar ? 9 * k : 0);
        whole(c, assets.collectible(act.gfx), cx, cy, k);
        if (bar) drawCharge(c, act.maxCharge, charge, battery, cx + 15 * k, cy - 16 * k, k);
        slotName(c, r, act.name);
    }

    private void trinketCell(Canvas c, RectF r, int id) {
        GameState.ItemDef tr = id > 0 ? s.trinket(id) : null;
        slotFrame(c, r, id <= 0, false);
        if (tr == null) return;
        boolean half = r.height() < 200;
        whole(c, assets.trinket(tr.gfx), r.centerX(), r.top + (half ? 52 : 108), half ? 2 : 4);
        slotName(c, r, tr.name);
    }

    private boolean activeSplit() { return s.active2Id > 0; }
    private boolean trinketSplit() { return s.trinket1 > 0; }

    private void drawSlots(Canvas c) {
        if (activeSplit()) {
            activeCell(c, ACTIVE_TOP, s.activeId, s.activeCharge, s.activeBattery, true);
            activeCell(c, ACTIVE_BOT, s.active2Id, s.active2Charge, s.active2Battery, false);
        } else {
            activeCell(c, SLOT_ACTIVE, s.activeId, s.activeCharge, s.activeBattery, true);
        }

        // Pocket: card / pill / pocket active
        boolean pocketEmpty = "none".equals(s.pocketKind);
        slotFrame(c, SLOT_POCKET, pocketEmpty, false);
        if (!pocketEmpty) {
            float cy = SLOT_POCKET.top + 108;
            String name = s.pocketName;
            if ("active".equals(s.pocketKind)) {
                GameState.ItemDef d = s.collectible(s.pocketId);
                if (d != null) { whole(c, assets.collectible(d.gfx), SLOT_POCKET.centerX(), cy, 4); name = d.name; }
            } else {
                int[] crop = "pill".equals(s.pocketKind) ? pillCrop(s.pocketId) : cardCrop(s.pocketId);
                sprite(c, assets.ui("ui_cardspills.png"), crop[0], crop[1], 32, 32,
                    SLOT_POCKET.centerX() - 64, cy - 64, 4);
            }
            slotName(c, SLOT_POCKET, name);
        }

        if (trinketSplit()) {
            trinketCell(c, TRINKET_TOP, s.trinket0);
            trinketCell(c, TRINKET_BOT, s.trinket1);
        } else {
            trinketCell(c, SLOT_TRINKET, s.trinket0);
        }
    }

    // ui_chargebar.png: empty (0,0) and full (16,0) 16x32 frames; green fill spans y = 3..24.
    private static final Map<Integer, int[]> NOTCHES = new HashMap<>();
    static {
        NOTCHES.put(12, new int[] { 32, 0 }); NOTCHES.put(6, new int[] { 48, 0 });
        NOTCHES.put(5, new int[] { 64, 0 }); NOTCHES.put(4, new int[] { 0, 32 });
        NOTCHES.put(3, new int[] { 16, 32 }); NOTCHES.put(2, new int[] { 32, 32 });
        NOTCHES.put(1, new int[] { 48, 32 }); NOTCHES.put(8, new int[] { 64, 32 });
    }

    private void drawCharge(Canvas c, int max, int charge, int battery, float x, float y, int k) {
        Bitmap b = assets.ui("ui_chargebar.png");
        if (b == null) return;
        sprite(c, b, 0, 0, 16, 32, x, y, k);
        int cur = Math.min(charge, max);
        if (cur >= max) {
            sprite(c, b, 16, 0, 16, 32, x, y, k);
        } else if (cur > 0) {
            int fh = Math.max(1, Math.round(22f * cur / max));
            int sy = 25 - fh;
            sprite(c, b, 16, sy, 16, fh, x, y + sy * k, k);
        }
        if (battery > 0) {
            int fh = Math.max(1, Math.round(22f * Math.min(1f, battery / (float) max)));
            fill.setColor(0xB8FFD230);
            c.drawRect(x + 5 * k, y + (25 - fh) * k, x + 11 * k, y + 25 * k, fill);
        }
        int[] n = NOTCHES.get(max);
        if (n != null && n[0] + 16 <= b.getWidth()) sprite(c, b, n[0], n[1], 16, 32, x, y, k);
    }

    // ui_cardspills.png 32x32 crops
    private static final int[][] PILLS = {
        { 0, 0 }, { 0, 0 }, { 32, 0 }, { 64, 0 }, { 0, 32 }, { 32, 32 }, { 64, 32 }, { 0, 64 },
        { 32, 64 }, { 64, 64 }, { 160, 0 }, { 160, 32 }, { 160, 64 }, { 160, 96 }, { 128, 224 } };
    private static final int[][] HORSE_PILLS = {
        { 128, 128 }, { 128, 128 }, { 160, 128 }, { 192, 128 }, { 128, 160 }, { 160, 160 }, { 192, 160 },
        { 128, 192 }, { 160, 192 }, { 192, 192 }, { 224, 128 }, { 224, 160 }, { 224, 192 }, { 224, 224 },
        { 160, 224 } };

    private static int[] pillCrop(int id) {
        boolean horse = (id & 2048) != 0;
        int col = id & 2047;
        int[][] t = horse ? HORSE_PILLS : PILLS;
        return col >= 1 && col < t.length ? t[col] : t[1];
    }

    private static int[] cardCrop(int id) {
        if (id >= 81 && id <= 97) {
            int n = id - 81;
            return new int[] { 256 + (n % 8) * 32, (n / 8) * 32 };
        }
        if (id >= 56 && id <= 77) return new int[] { 32, 128 }; // reversed tarot
        if (id == 78) return new int[] { 96, 128 };              // cracked key
        if (id == 79 || id == 80) return new int[] { 32, 96 };   // queen of hearts / wild card
        if (id >= 32 && id <= 40) return new int[] { 128, 64 };  // runes
        if (id == 41) return new int[] { 192, 64 };              // black rune
        if (id == 42) return new int[] { 0, 192 };               // chaos card
        if (id == 43) return new int[] { 224, 32 };              // credit card
        if (id == 44) return new int[] { 224, 96 };              // rules card
        if (id == 45) return new int[] { 224, 0 };               // card against humanity
        if (id == 46) return new int[] { 32, 96 };               // suicide king
        if (id == 47 || id == 50) return new int[] { 192, 32 };  // get out of jail / emergency contact
        if (id == 48) return new int[] { 192, 96 };              // ? card
        if (id == 49) return new int[] { 192, 0 };               // dice shard
        if (id == 51) return new int[] { 224, 64 };              // holy card
        if (id == 55) return new int[] { 128, 96 };              // rune shard
        if (id >= 23 && id <= 31) return new int[] { 32, 96 };   // playing cards
        return new int[] { 0, 96 };                              // tarot
    }

    // ------------------------------------------------------------------ stats + description

    // hudstats2.png 16x16 icons, in GameState stat order: speed (winged fist), tears (arrows), damage (sword),
    // range (bow), shot speed (tear), luck (clover), devil, angel, planetarium (crystal ball)
    private static final int[][] STAT_ICONS = {
        { 16, 0 }, { 32, 0 }, { 0, 0 }, { 0, 16 }, { 16, 16 }, { 32, 16 }, { 48, 0 }, { 48, 16 }, { 0, 32 } };
    private static final long DELTA_SHOW = 5000, DELTA_FADE = 1000;

    private static String statText(int i, float v) {
        if (i >= 6) return v >= 99.95f ? Math.round(v) + "%" : String.format("%.1f%%", v);
        return String.format("%.2f", v);
    }

    private static String deltaText(int i, float d) {
        String sign = d > 0 ? "+" : "-";
        d = Math.abs(d);
        return i >= 6 ? sign + Math.round(d) + "%" : sign + String.format("%.2f", d);
    }

    /** 3x3 grid in vanilla Found HUD order, one group per row: movement/attack, range/shots/luck, room chances. */
    private void drawStats(Canvas c) {
        panel(c, STATS, BORDER);
        Bitmap sheet = assets.ui("hudstats2.png");
        final int cols = 3, rows = 3;
        float cellH = (STATS.height() - 16) / rows;
        float top = STATS.top + 8;
        // Column widths follow the widest icon+value in each column; leftover space becomes equal gaps.
        final float ICON = 56, INSET = 18;
        text.setTextSize(40);
        float[] colW = new float[cols];
        float used = 0;
        for (int col = 0; col < cols; col++) {
            for (int row = 0; row < rows; row++) {
                int i = row * cols + col;
                if (i == 8 && s.stats[i] < 0) continue;
                colW[col] = Math.max(colW[col], ICON + text.measureText(statText(i, s.stats[i])));
            }
            used += colW[col];
        }
        float gap = Math.max(12, (STATS.width() - 2 * INSET - used) / (cols - 1));
        float[] colX = new float[cols];
        colX[0] = STATS.left + INSET;
        for (int col = 1; col < cols; col++) colX[col] = colX[col - 1] + colW[col - 1] + gap;
        long now = SystemClock.uptimeMillis();
        boolean animating = false;
        for (int i = 0; i < GameState.STATS; i++) {
            float v = s.stats[i];
            if (i == 8 && v < 0) continue; // planetarium chance unknown (no REPENTOGON)
            float x = colX[i % cols];
            float cy = top + (i / cols) * cellH + cellH / 2;
            float base = cy + 4;                       // value baseline (40 px text spans ~base-28..base)
            sprite(c, sheet, STAT_ICONS[i][0], STAT_ICONS[i][1], 16, 16, x, base - 14 - 24, 3);
            float tx = x + 56;
            text(c, statText(i, v), tx, base, 40, TEXT_HI, Paint.Align.LEFT);

            long age = now - s.statDeltaAt[i];
            if (s.statDeltaAt[i] > 0 && age < DELTA_SHOW) {
                float d = s.statDelta[i];
                int alpha = age < DELTA_SHOW - DELTA_FADE ? 255 : (int) (255 * (DELTA_SHOW - age) / (float) DELTA_FADE);
                int dc = ((d > 0 ? UP : DOWN) & 0x00FFFFFF) | (alpha << 24);
                text(c, deltaText(i, d), tx, base + 32, 30, dc, Paint.Align.LEFT);
                animating = true;
            }
        }
        if (animating) postInvalidateDelayed(MARQUEE_FRAME);
    }

    private void drawDesc(Canvas c) {
        panel(c, DESC, BORDER);
        c.save();
        c.clipRect(DESC.left + 6, DESC.top + 6, DESC.right - 6, DESC.bottom - 6);
        if (s.descKind != null) drawDescription(c); else drawPassives(c);
        c.restore();
    }

    private void drawDescription(Canvas c) {
        float x = DESC.left + 20, y = DESC.top + 20;
        // icon
        Bitmap icon = null;
        if ("c".equals(s.descKind)) {
            GameState.ItemDef d = s.collectible(s.descId);
            if (d != null && !"???".equals(s.descName)) icon = assets.collectible(d.gfx);
            if (icon != null) whole(c, icon, x + 48, y + 48, 3);
        } else if ("t".equals(s.descKind)) {
            GameState.ItemDef d = s.trinket(s.descId);
            if (d != null) { icon = assets.trinket(d.gfx); whole(c, icon, x + 48, y + 48, 3); }
        } else {
            int[] crop = "p".equals(s.descKind) ? pillCrop(s.descId) : cardCrop(s.descId);
            icon = assets.ui("ui_cardspills.png");
            sprite(c, icon, crop[0], crop[1], 32, 32, x, y, 3);
        }
        float tx = icon != null ? x + 112 : x;
        float tw = DESC.right - 20 - tx;
        boolean hasQ = s.descQuality >= 0;
        marquee(c, s.descName, tx, tw, y + (hasQ ? 44 : 62), 40, TEXT_HI, false);
        if (hasQ) {
            // EID's quality icon (if EID is installed) followed by the label
            float qx = tx;
            Rect q = eidCrop("Quality" + s.descQuality);
            if (q != null) {
                sprite(c, eid.sheet, q.left, q.top, q.width(), q.height(), qx, y + 84 - q.height() * 3 + 3, 3);
                qx += q.width() * 3 + 10;
            }
            text(c, "Quality " + s.descQuality, qx, y + 84, 30, MUTED, Paint.Align.LEFT);
        }
        y += 112;
        fill.setColor(0xFF3D312C);
        c.drawRect(DESC.left + 16, y, DESC.right - 16, y + 2, fill);
        y += 14;
        if (descLayout != null) {
            c.save();
            c.translate(DESC.left + 20, y);
            descLayout.draw(c);
            c.restore();
        }
    }

    // ------------------------------------------------------------------ EID markup

    private EidIcons eid;
    private StaticLayout descLayout;
    private String descSourceKey = null;

    private Rect eidCrop(String iconName) {
        if (eid == null) eid = EidIcons.load();
        int[] ic = s.eidIcons.get(iconName);
        String anim = s.eidIconAnim.get(iconName);
        if (ic == null || anim == null || eid.sheet == null) return null;
        return eid.crop(anim, ic[0]);
    }

    /** An EID inline icon drawn from EID's sheet, scaled with the text (EID's font is ~10 px tall). */
    private final class EidIconSpan extends ReplacementSpan {
        private final Rect crop;
        private final float k;
        EidIconSpan(Rect crop, float k) { this.crop = crop; this.k = k; }
        @Override public int getSize(Paint p, CharSequence t, int a, int b, Paint.FontMetricsInt fm) {
            return Math.round(crop.width() * k + k);
        }
        @Override public void draw(Canvas c, CharSequence t, int a, int b, float x, int top, int y, int bottom, Paint p) {
            float h = crop.height() * k;
            float dy = y - h + k * 2; // sit on the baseline like EID does
            dst.set(x, dy, x + crop.width() * k, dy + h);
            c.drawBitmap(eid.sheet, crop, dst, bmp);
        }
    }

    /** Builds the description exactly like EID: '#' starts a new bullet, {{ColorX}} switches color,
     *  {{CR}} resets it, other {{Name}} tokens become EID's inline icons (dropped if unknown). */
    private void prepareDescription() {
        String key = s.descKind + "|" + s.descText + "|" + s.eidVersion;
        if (key.equals(descSourceKey)) return;
        descSourceKey = key;
        final int size = 30;
        final float k = size / 10f;
        Integer base = s.eidColors.get("ColorText");
        int defColor = base != null ? base : TEXT;
        String raw = s.descText == null ? "" : s.descText;
        SpannableStringBuilder out = new SpannableStringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\\{([^}]*)\\}\\}").matcher("");
        for (String line : raw.split("#")) {
            if (line.trim().isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            int color = defColor;
            int bulletStart = out.length();
            out.append("\u2022 ");
            out.setSpan(new ForegroundColorSpan(defColor), bulletStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            m.reset(line);
            int pos = 0;
            while (true) {
                boolean found = m.find();
                String run = line.substring(pos, found ? m.start() : line.length()).replaceAll("\\s+", " ");
                if (out.length() > 0 && out.charAt(out.length() - 1) == ' ' && run.startsWith(" ")) run = run.substring(1);
                if (!run.isEmpty()) {
                    int st = out.length();
                    out.append(run);
                    out.setSpan(new ForegroundColorSpan(color), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                if (!found) break;
                String tok = m.group(1);
                Integer c = s.eidColors.get(tok);
                if (c != null && !"ColorReset".equals(tok)) {
                    color = c;
                } else if ("CR".equals(tok) || "ColorReset".equals(tok)) {
                    color = defColor;
                } else {
                    Rect crop = eidCrop(tok);
                    if (crop != null && crop.width() > 0) {
                        int st = out.length();
                        out.append('\uFFFC');
                        out.setSpan(new EidIconSpan(crop, k), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                pos = m.end();
            }
        }
        text.setTextSize(size);
        text.setColor(defColor);
        text.setTextAlign(Paint.Align.LEFT);
        descLayout = StaticLayout.Builder
            .obtain(out, 0, out.length(), new TextPaint(text), (int) (DESC.width() - 40))
            .setLineSpacing(6, 1f)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build();
    }

    private void drawPassives(Canvas c) {
        int n = s.passives.size();
        if (n == 0) return;
        final int tile = 108, gap = 10;
        float innerW = DESC.width() - 32, innerH = DESC.height() - 32;
        int cols = (int) ((innerW + gap) / (tile + gap));
        int rows = (int) ((innerH + gap) / (tile + gap));
        float x0 = DESC.left + 16 + (innerW - (cols * (tile + gap) - gap)) / 2f;
        int shown = Math.min(n, cols * rows);
        for (int i = 0; i < shown; i++) {
            GameState.ItemDef d = s.collectible(s.passives.get(n - 1 - i)); // newest first
            float x = x0 + (i % cols) * (tile + gap), y = DESC.top + 16 + (i / cols) * (tile + gap);
            fill.setColor(0xFF171210);
            c.drawRect(x, y, x + tile, y + tile, fill);
            fill.setStyle(Paint.Style.STROKE); fill.setStrokeWidth(2); fill.setColor(0xFF3D312C);
            c.drawRect(x + 1, y + 1, x + tile - 1, y + tile - 1, fill); fill.setStyle(Paint.Style.FILL);
            if (d != null) whole(c, assets.collectible(d.gfx), x + tile / 2f, y + tile / 2f, 3);
        }
    }

    /** Called after state changes; prepares derived data off the draw path and schedules one redraw. */
    void stateChanged() {
        if (s.descKind != null) prepareDescription();
        invalidate();
    }

    // ------------------------------------------------------------------ touch

    private RectF hit(float vx, float vy) {
        if (SLOT_ACTIVE.contains(vx, vy)) {
            if (!activeSplit()) return SLOT_ACTIVE;
            return vy < (ACTIVE_TOP.bottom + ACTIVE_BOT.top) / 2 ? ACTIVE_TOP : ACTIVE_BOT;
        }
        if (SLOT_POCKET.contains(vx, vy)) return SLOT_POCKET;
        if (SLOT_TRINKET.contains(vx, vy)) {
            if (!trinketSplit()) return SLOT_TRINKET;
            return vy < (TRINKET_TOP.bottom + TRINKET_BOT.top) / 2 ? TRINKET_TOP : TRINKET_BOT;
        }
        if (MAP.contains(vx, vy)) return MAP;
        return null;
    }

    private boolean slotEmpty(RectF r) {
        if (r == SLOT_ACTIVE || r == ACTIVE_TOP) return s.activeId <= 0;
        if (r == ACTIVE_BOT) return s.active2Id <= 0;
        if (r == SLOT_POCKET) return "none".equals(s.pocketKind);
        if (r == SLOT_TRINKET || r == TRINKET_TOP) return s.trinket0 <= 0;
        if (r == TRINKET_BOT) return s.trinket1 <= 0;
        return false;
    }

    private String holdCommand(RectF r) {
        if (r == SLOT_POCKET && ("card".equals(s.pocketKind) || "pill".equals(s.pocketKind))) return "drop_pocket";
        if (r == SLOT_TRINKET || r == TRINKET_TOP) return "drop_trinket";
        if (r == TRINKET_BOT) return "drop_trinket1";
        return null;
    }

    private String tapCommand(RectF r) {
        if (r == SLOT_ACTIVE || r == ACTIVE_TOP) return "use_active";
        if (r == ACTIVE_BOT) return "swap_active";
        if (r == SLOT_POCKET) return "use_pocket";
        return null;
    }

    private void fireHold() {
        if (pressed == null || holdFired) return;
        String cmd = holdCommand(pressed);
        holdFired = true;
        if (cmd != null) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            sink.send(cmd);
        }
        invalidate();
    }

    private long attachedAt;

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attachedAt = SystemClock.uptimeMillis();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        // The window appears under the finger that tapped "Launch Bottom Screen"; ignore that touch.
        if (SystemClock.uptimeMillis() - attachedAt < 600) return true;
        float vx = (e.getX() - ox) / scale, vy = (e.getY() - oy) / scale;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                if (!s.inGame) return true;
                RectF r = hit(vx, vy);
                if (r == null || slotEmpty(r)) return true;
                pressed = r;
                pressStart = SystemClock.uptimeMillis();
                holdFired = false;
                if (holdCommand(r) != null) postDelayed(holdTimer, HOLD_MS);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (pressed != null && !holdFired) {
                    RectF r = pressed;
                    if (vx < r.left - 24 || vx > r.right + 24 || vy < r.top - 24 || vy > r.bottom + 24) cancelPress();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (pressed != null && !holdFired) {
                    RectF r = pressed;
                    if (r == MAP) { zoomMap = !zoomMap; }
                    else {
                        String cmd = tapCommand(r);
                        if (cmd != null) sink.send(cmd);
                    }
                }
                cancelPress();
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelPress();
                return true;
        }
        return true;
    }

    private void cancelPress() {
        removeCallbacks(holdTimer);
        pressed = null;
        holdFired = false;
        invalidate();
    }
}
