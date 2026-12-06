/* Copyright (c) 2017 Rick (rick 'at' gibbed 'dot' us)
 *
 * This software is provided 'as-is', without any express or implied
 * warranty. In no event will the authors be held liable for any damages
 * arising from the use of this software.
 *
 * Permission is granted to anyone to use this software for any purpose,
 * including commercial applications, and to alter it and redistribute it
 * freely, subject to the following restrictions:
 *
 * 1. The origin of this software must not be misrepresented; you must not
 *    claim that you wrote the original software. If you use this software
 *    in a product, an acknowledgment in the product documentation would
 *    be appreciated but is not required.
 *
 * 2. Altered source versions must be plainly marked as such, and must not
 *    be misrepresented as being the original software.
 *
 * 3. This notice may not be removed or altered from any source
 *    distribution.
 *
 * ALTERED SOURCE: this file is a partial Java port (read-only, isaacDuo) of the archive code in
 * Gibbed.Rebirth, https://github.com/gibbed/Gibbed.Rebirth. It is not the original software.
 */
package io.github.kyss007.isaacduo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.Inflater;

/**
 * Reads single files out of the game's packed resource archives (resources/packed/*.a) so the app can
 * show the player's own game art without anything being extracted or bundled.
 *
 * Only the two compression modes used by the art archives are implemented: Bogocrypt1 (graphics.a)
 * and chunked deflate, "MiniZ" (afterbirth.a, afterbirthp.a, repentance.a).
 */
final class IsaacArchives {
    private static final int MODE_BOGOCRYPT1 = 0, MODE_MINIZ = 2;

    private static final class Entry {
        final RandomAccessFile file;
        final int mode;
        final int hashB, offset, length;
        Entry(RandomAccessFile file, int mode, int hashB, int offset, int length) {
            this.file = file; this.mode = mode; this.hashB = hashB; this.offset = offset; this.length = length;
        }
    }

    /** Archives in override order: later ones win (Repentance over Afterbirth+ over the base game). */
    private static final String[] ARCHIVES = { "graphics.a", "afterbirth.a", "afterbirthp.a", "repentance.a" };
    private static final String[] PREFIXES = { "resources-dlc3/", "resources/" };

    private final Map<Long, Entry> index = new HashMap<>();

    static IsaacArchives open(File isaacDir) {
        IsaacArchives a = new IsaacArchives();
        if (isaacDir == null) return a;
        for (String name : ARCHIVES) {
            File f = new File(isaacDir, "resources/packed/" + name);
            if (f.exists()) try { a.load(f); } catch (IOException ignored) {}
        }
        return a;
    }

    boolean isEmpty() { return index.isEmpty(); }

    private void load(File f) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        byte[] head = new byte[14];
        raf.readFully(head);
        if (!new String(head, 0, 7, StandardCharsets.US_ASCII).equals("ARCH000")) { raf.close(); return; }
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        int mode = head[7] & 0xFF;
        int tableOffset = h.getInt(8);
        int count = h.getShort(12) & 0xFFFF;
        if (mode != MODE_BOGOCRYPT1 && mode != MODE_MINIZ) { raf.close(); return; }
        byte[] table = new byte[count * 20];
        raf.seek(tableOffset & 0xFFFFFFFFL);
        raf.readFully(table);
        ByteBuffer t = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count; i++) {
            int a = t.getInt(), b = t.getInt(), off = t.getInt(), len = t.getInt();
            t.getInt(); // checksum
            index.put(key(a, b), new Entry(raf, mode, b, off, len));
        }
    }

    private static long key(int a, int b) { return (a & 0xFFFFFFFFL) | ((long) b << 32); }

    private static int hashA(String path) {
        int h = 5381;
        for (byte c : path.toLowerCase().getBytes(StandardCharsets.UTF_8)) h = h * 33 + (c & 0xFF);
        return h;
    }

    private static int hashB(String path) {
        int h = 0x5BB2220E;
        for (byte c : path.toLowerCase().getBytes(StandardCharsets.UTF_8)) h = (h ^ (c & 0xFF)) * 0x1000193;
        return h;
    }

    /** Returns the file at a game path such as "gfx/ui/minimap2.png", or null if no archive has it. */
    byte[] read(String gamePath) {
        for (String prefix : PREFIXES) {
            String p = prefix + gamePath;
            Entry e = index.get(key(hashA(p), hashB(p)));
            if (e == null) continue;
            try {
                synchronized (e.file) {
                    return e.mode == MODE_BOGOCRYPT1 ? readBogocrypt1(e) : readMiniZ(e);
                }
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ Bogocrypt1 (graphics.a)

    private static byte[] readBogocrypt1(Entry e) throws IOException {
        byte[] out = new byte[e.length];
        int key = (e.hashB ^ 0xF9524287) | 1;
        byte[] block = new byte[1024];
        e.file.seek(e.offset & 0xFFFFFFFFL);
        int done = 0, remaining = e.length;
        while (remaining > 0) {
            int blockLen = Math.min(block.length, (remaining + 3) & ~3);
            int actual = Math.min(block.length, remaining);
            int got = e.file.read(block, 0, blockLen);
            if (got < actual) throw new IOException("truncated");
            key = bogocrypt1(block, blockLen, key);
            System.arraycopy(block, 0, out, done, actual);
            done += actual;
            remaining -= blockLen;
        }
        return out;
    }

    private static int bogocrypt1(byte[] b, int count, int key) {
        for (int i = 0; i < count; i += 4) { // count is a multiple of 4
            b[i] ^= key; b[i + 1] ^= key >>> 8; b[i + 2] ^= key >>> 16; b[i + 3] ^= key >>> 24;
            switch (key & 15) {
                case 2: swap(b, i, i + 3); swap(b, i + 1, i + 2); break;
                case 9: swap(b, i, i + 1); swap(b, i + 2, i + 3); break;
                case 13: swap(b, i, i + 2); swap(b, i + 1, i + 3); break;
            }
            int t = (key ^ (key << 8)) >>> 9;
            key ^= t ^ (key << 8) ^ ((t ^ key ^ (key << 8)) << 23);
        }
        return key;
    }

    private static void swap(byte[] b, int x, int y) { byte t = b[x]; b[x] = b[y]; b[y] = t; }

    // ------------------------------------------------------------------ MiniZ (afterbirth*, repentance)

    private static byte[] readMiniZ(Entry e) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(e.length);
        e.file.seek(e.offset & 0xFFFFFFFFL);
        byte[] block = new byte[0x800], inflated = new byte[0x1000];
        Isaac isaac = null;
        boolean compressed = true, last;
        byte[] flagBytes = new byte[4];
        do {
            e.file.readFully(flagBytes);
            int flags = ByteBuffer.wrap(flagBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
            int len = flags & 0x7FFFFFFF;
            last = (flags & 0x80000000) != 0;
            if (len > block.length) throw new IOException("bad block");
            e.file.readFully(block, 0, len);
            if (!compressed || (!last && len == 1024)) {
                // stored (encrypted) blocks: XOR with an ISAAC stream seeded from the name hash
                compressed = false;
                if (isaac == null) isaac = Isaac.forEntry(e.hashB);
                int seed = 0;
                for (int o = 0; o < len; o++) {
                    if ((o & 3) != 0) seed >>>= 8; else seed = isaac.next();
                    block[o] ^= seed;
                }
                out.write(block, 0, len);
            } else {
                Inflater inf = new Inflater(true);
                inf.setInput(block, 0, len);
                int n;
                while ((n = inf.inflate(inflated)) > 0) out.write(inflated, 0, n);
                inf.end();
            }
        } while (!last);
        byte[] r = out.toByteArray();
        return r.length == e.length ? r : java.util.Arrays.copyOf(r, e.length);
    }

    /** ISAAC PRNG (Bob Jenkins, public domain) as used by the archive format. */
    private static final class Isaac {
        private final int[] mem = new int[256], rsl = new int[256];
        private int a, b, c, idx;

        static Isaac forEntry(int hashB) {
            long seed = hashB & 0xFFFFFFFFL;
            seed = (seed << 32) | ((seed ^ ((seed ^ (seed << 15)) << 8) ^ (seed >>> 9)) & 0xFFFFFFFFL);
            int[] data = new int[256];
            for (int i = 0; i < 256; i++) {
                int part = (int) ((seed >>> 27) ^ (seed >>> 45));
                int shift = (int) (seed >>> 59);
                data[i] = (part >>> shift) | (part << ((-shift) & 31));
                seed = seed * 6364136223846793005L + 127;
            }
            Isaac r = new Isaac();
            System.arraycopy(data, 0, r.rsl, 0, 256);
            r.init();
            return r;
        }

        int next() {
            int v = rsl[idx++];
            if (idx >= 256) { generate(); idx = 0; }
            return v;
        }

        private void generate() {
            b += ++c;
            for (int i = 0; i < 256; i++) {
                int x = mem[i];
                switch (i & 3) {
                    case 0: a ^= a << 13; break;
                    case 1: a ^= a >>> 6; break;
                    case 2: a ^= a << 2; break;
                    default: a ^= a >>> 16; break;
                }
                a += mem[(i + 128) & 255];
                int y = mem[(x >>> 2) & 255] + a + b;
                mem[i] = y;
                b = mem[(y >>> 10) & 255] + x;
                rsl[i] = b;
            }
        }

        private void init() {
            int[] v = new int[8];
            java.util.Arrays.fill(v, 0x9E3779B9);
            for (int i = 0; i < 4; i++) mix(v);
            for (int pass = 0; pass < 2; pass++) {
                int[] src = pass == 0 ? rsl : mem;
                for (int i = 0; i < 256; i += 8) {
                    for (int k = 0; k < 8; k++) v[k] += src[i + k];
                    mix(v);
                    System.arraycopy(v, 0, mem, i, 8);
                }
            }
            generate();
        }

        private static void mix(int[] s) {
            int a = s[0], b = s[1], c = s[2], d = s[3], e = s[4], f = s[5], g = s[6], h = s[7];
            a ^= b << 11; d += a; b += c;
            b ^= c >>> 2; e += b; c += d;
            c ^= d << 8; f += c; d += e;
            d ^= e >>> 16; g += d; e += f;
            e ^= f << 10; h += e; f += g;
            f ^= g >>> 4; a += f; g += h;
            g ^= h << 8; b += g; h += a;
            h ^= a >>> 9; c += h; a += b;
            s[0] = a; s[1] = b; s[2] = c; s[3] = d; s[4] = e; s[5] = f; s[6] = g; s[7] = h;
        }
    }
}
