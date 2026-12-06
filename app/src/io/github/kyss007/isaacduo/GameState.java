package io.github.kyss007.isaacduo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Everything the bottom screen shows. Mutated only on the main thread via {@link #apply}. */
final class GameState {
    static final class ItemDef {
        String name = "", gfx = "";
        int quality, maxCharge;
        boolean active;
    }

    static final class Room {
        int idx, shape, type, flags;
        boolean visited;
    }

    /** null until the game reports it; whether REPENTOGON is running in the game. */
    Boolean repentogon;
    boolean inGame;
    boolean paused;
    String seed = "";
    String floor = "";
    int curses;
    int timeSec;

    int coins, bombs, keys;
    boolean goldenKey, goldenBomb;

    static final int STATS = 9;
    /** speed, tears, damage, range, shotspeed, luck, devil%, angel%, planetarium% (-1 = unknown) */
    float[] stats = new float[STATS];
    /** Last change of each stat (shown as a green/red +/- like the vanilla Found HUD) and when it happened. */
    final float[] statDelta = new float[STATS];
    final long[] statDeltaAt = new long[STATS];
    private boolean statsKnown;

    int activeId, activeCharge, activeBattery;
    int active2Id, active2Charge, active2Battery; // Schoolbag
    String pocketKind = "none";
    int pocketId;
    String pocketName = "";
    int trinket0, trinket1;

    boolean mapLost;
    int mapCurrent = -1;
    final List<Room> rooms = new ArrayList<>();

    /** Nearby pickup description; descKind == null when nothing is nearby. */
    String descKind;
    int descId, descQuality = -1;
    String descName = "", descText = "", descSource = "";

    final List<Integer> passives = new ArrayList<>();

    /** EID inline colors (name -> RGB) and icons (name -> {frame,w,h,left,top}, anim in eidIconAnim). */
    final Map<String, Integer> eidColors = new HashMap<>();
    final Map<String, int[]> eidIcons = new HashMap<>();
    final Map<String, String> eidIconAnim = new HashMap<>();
    int eidVersion; // bumped when the tables change

    final Map<Integer, ItemDef> collectibles = new HashMap<>();
    final Map<Integer, ItemDef> trinkets = new HashMap<>();

    ItemDef collectible(int id) { return collectibles.get(id); }
    ItemDef trinket(int id) { return trinkets.get(id & ~0x8000); }

    void reset() {
        GameState f = new GameState();
        inGame = false; paused = false; seed = ""; floor = ""; curses = 0; timeSec = 0;
        coins = bombs = keys = 0; goldenKey = goldenBomb = false;
        stats = f.stats;
        statsKnown = false;
        java.util.Arrays.fill(statDeltaAt, 0);
        activeId = activeCharge = activeBattery = 0;
        active2Id = active2Charge = active2Battery = 0;
        pocketKind = "none"; pocketId = 0; pocketName = "";
        trinket0 = trinket1 = 0;
        mapLost = false; mapCurrent = -1; rooms.clear();
        descKind = null; passives.clear();
        collectibles.clear(); trinkets.clear();
    }

    private static int i(String s) {
        try { return (int) Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    private static float f(String s) {
        try { return Float.parseFloat(s); } catch (Exception e) { return 0f; }
    }

    /** Applies one protocol line (see PROTOCOL.md). Returns true if anything visible may have changed. */
    boolean apply(String line) {
        String[] a = line.split("\t", -1);
        switch (a[0]) {
            case "HELLO": return false;
            case "RGON": repentogon = "1".equals(a[1]); BottomScreenService.repentogon = repentogon; return true;
            case "MODE":
                if ("game".equals(a[1])) { if (!inGame) { reset(); inGame = true; } }
                else { reset(); }
                return true;
            case "SEED": seed = a[1]; return true;
            case "PAUSE": paused = "1".equals(a[1]); return true;
            case "FLOOR": floor = a[1]; curses = i(a[2]); return true;
            case "TIME": timeSec = i(a[1]); return true;
            case "PICK":
                coins = i(a[1]); bombs = i(a[2]); keys = i(a[3]);
                goldenKey = "1".equals(a[4]); goldenBomb = "1".equals(a[5]);
                return true;
            case "STAT": {
                long now = android.os.SystemClock.uptimeMillis();
                for (int k = 0; k < STATS; k++) {
                    float v = k + 1 < a.length ? f(a[k + 1]) : -1f;
                    float d = v - stats[k];
                    if (statsKnown && Math.abs(d) >= 0.005f && v >= 0 && stats[k] >= 0) {
                        statDelta[k] = d;
                        statDeltaAt[k] = now;
                    }
                    stats[k] = v;
                }
                statsKnown = true;
                return true;
            }
            case "ACT":
                activeId = i(a[1]); activeCharge = i(a[2]); activeBattery = i(a[3]);
                return true;
            case "ACT2":
                active2Id = i(a[1]); active2Charge = i(a[2]); active2Battery = i(a[3]);
                return true;
            case "POCK":
                pocketKind = a[1]; pocketId = i(a[2]); pocketName = a.length > 3 ? a[3] : "";
                return true;
            case "TRNK": trinket0 = i(a[1]); trinket1 = i(a[2]); return true;
            case "DEFC": {
                ItemDef d = new ItemDef();
                d.name = a[2]; d.gfx = a[3]; d.quality = i(a[4]); d.maxCharge = i(a[5]);
                d.active = "1".equals(a[6]);
                collectibles.put(i(a[1]), d);
                return true;
            }
            case "DEFT": {
                ItemDef d = new ItemDef();
                d.name = a[2]; d.gfx = a[3];
                trinkets.put(i(a[1]), d);
                return true;
            }
            case "MAP": {
                mapLost = "1".equals(a[1]);
                mapCurrent = i(a[2]);
                rooms.clear();
                if (a.length > 3 && !a[3].isEmpty()) {
                    for (String r : a[3].split(",")) {
                        String[] p = r.split(":");
                        if (p.length < 5) continue;
                        Room room = new Room();
                        room.idx = i(p[0]); room.shape = i(p[1]); room.type = i(p[2]);
                        room.flags = i(p[3]); room.visited = "1".equals(p[4]);
                        rooms.add(room);
                    }
                }
                return true;
            }
            case "DESC":
                if ("none".equals(a[1]) || a.length < 7) { descKind = null; return true; }
                descKind = a[1]; descId = i(a[2]); descName = a[3]; descSource = a[4];
                descQuality = i(a[5]); descText = a[6];
                return true;
            case "EIDCOL":
                eidColors.clear();
                if (a.length > 1) for (String kv : a[1].split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq > 0) try { eidColors.put(kv.substring(0, eq), 0xFF000000 | Integer.parseInt(kv.substring(eq + 1), 16)); }
                    catch (NumberFormatException ignored) {}
                }
                eidVersion++;
                return true;
            case "EIDICO":
                eidIcons.clear(); eidIconAnim.clear();
                if (a.length > 1) for (String kv : a[1].split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    String[] f = kv.substring(eq + 1).split(":");
                    if (f.length < 6) continue;
                    String name = kv.substring(0, eq);
                    eidIconAnim.put(name, f[0]);
                    eidIcons.put(name, new int[] { i(f[1]), i(f[2]), i(f[3]), i(f[4]), i(f[5]) });
                }
                eidVersion++;
                return true;
            case "ITEMS":
                passives.clear();
                if (a.length > 1 && !a[1].isEmpty()) for (String s : a[1].split(",")) passives.add(i(s));
                return true;
            default:
                return false;
        }
    }
}
