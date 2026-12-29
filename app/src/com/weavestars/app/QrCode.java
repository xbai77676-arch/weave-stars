package com.weavestars.app;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.nio.charset.StandardCharsets;

/**
 * Pure-Java QR Code encoder (Byte mode, EC level L, versions 1-9).
 * Used to render the QQ official bot scan-to-bind link without any third-party
 * library. Up to 230 UTF-8 bytes, far more than the ~110-byte connect URL.
 */
public final class QrCode {
    // Total codewords, EC codewords per block, block count — EC level L.
    private static final int[] TOTAL = {0, 26, 44, 70, 100, 134, 172, 196, 242, 292};
    private static final int[] EC = {0, 7, 10, 15, 20, 26, 18, 20, 24, 30};
    private static final int[] BLOCKS = {0, 1, 1, 1, 1, 1, 2, 2, 2, 2};
    private static final int[][] ALIGN = {
            {}, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30},
            {6, 34}, {6, 22, 38}, {6, 24, 42}, {6, 26, 46}
    };

    private QrCode() {}

    public static Bitmap encode(String text, int sizePx) {
        if (text == null) text = "";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 230 || bytes.length == 0)
            throw new IllegalArgumentException("二维码内容长度不支持");
        int version = 1;
        while (version <= 9 && dataCapacity(version) < bytes.length + 2) version++;
        if (version > 9) throw new IllegalArgumentException("二维码内容过长");

        int dataCodewords = dataCapacity(version);
        int ecPerBlock = EC[version];
        int numBlocks = BLOCKS[version];
        int dataPerBlock = dataCodewords / numBlocks;

        BitBuf bb = new BitBuf(dataCodewords * 8);
        bb.append(4, 4);                  // Byte mode
        bb.append(bytes.length, 8);       // 8-bit length for versions 1-9
        for (byte b : bytes) bb.append(b & 0xff, 8);
        bb.append(0, Math.min(4, dataCodewords * 8 - bb.size()));
        while (bb.size() % 8 != 0) bb.append(0, 1);
        int pad = 0;
        while (bb.size() < dataCodewords * 8) {
            bb.append(pad % 2 == 0 ? 0xEC : 0x11, 8);
            pad++;
        }

        int[] dataBytes = bb.bytes();
        int[][] dataBlocks = new int[numBlocks][dataPerBlock];
        int[][] ecBlocks = new int[numBlocks][ecPerBlock];
        for (int b = 0; b < numBlocks; b++) {
            int[] chunk = new int[dataPerBlock];
            System.arraycopy(dataBytes, b * dataPerBlock, chunk, 0, dataPerBlock);
            dataBlocks[b] = chunk;
            ecBlocks[b] = rsEncode(chunk, ecPerBlock);
        }
        int[] codewords = new int[TOTAL[version]];
        int k = 0;
        for (int i = 0; i < dataPerBlock; i++)
            for (int b = 0; b < numBlocks; b++) codewords[k++] = dataBlocks[b][i];
        for (int i = 0; i < ecPerBlock; i++)
            for (int b = 0; b < numBlocks; b++) codewords[k++] = ecBlocks[b][i];

        boolean[] bits = new boolean[codewords.length * 8];
        for (int i = 0; i < codewords.length; i++)
            for (int j = 0; j < 8; j++)
                bits[i * 8 + j] = ((codewords[i] >> (7 - j)) & 1) != 0;

        int size = 4 * version + 17;
        boolean[][] base = new boolean[size][size];
        boolean[][] fn = new boolean[size][size];
        drawFinder(base, fn, 3, 3, size);
        drawFinder(base, fn, size - 4, 3, size);
        drawFinder(base, fn, 3, size - 4, size);
        for (int i = 8; i < size - 8; i++) {
            fn[6][i] = true; base[6][i] = (i % 2 == 0);
            fn[i][6] = true; base[i][6] = (i % 2 == 0);
        }
        int[] al = ALIGN[version];
        for (int i = 0; i < al.length; i++) {
            for (int j = 0; j < al.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == al.length - 1)
                        || (i == al.length - 1 && j == 0)) continue;
                drawAlign(base, fn, al[j], al[i]);
            }
        }
        fn[size - 8][8] = true;
        base[size - 8][8] = true;          // dark module
        for (int i = 0; i <= 8; i++) { fn[8][i] = true; fn[i][8] = true; }
        for (int i = 0; i < 8; i++) { fn[8][size - 1 - i] = true; fn[size - 1 - i][8] = true; }
        if (version >= 7) drawVersion(base, fn, version, size);

        int bestMask = 0;
        long bestScore = Long.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] m = new boolean[size][size];
            for (int r = 0; r < size; r++)
                System.arraycopy(base[r], 0, m[r], 0, size);
            placeBits(m, fn, bits, mask, size);
            drawFormat(m, size, mask);
            long score = penalty(m, size);
            if (score < bestScore) { bestScore = score; bestMask = mask; }
        }
        boolean[][] finalMod = new boolean[size][size];
        for (int r = 0; r < size; r++) System.arraycopy(base[r], 0, finalMod[r], 0, size);
        placeBits(finalMod, fn, bits, bestMask, size);
        drawFormat(finalMod, size, bestMask);

        int quiet = 4;
        int px = Math.max(1, sizePx / (size + quiet * 2));
        int dim = (size + quiet * 2) * px;
        Bitmap bm = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
        bm.eraseColor(Color.WHITE);
        for (int r = 0; r < size; r++) {
            for (int col = 0; col < size; col++) {
                if (!finalMod[r][col]) continue;
                for (int dy = 0; dy < px; dy++)
                    for (int dx = 0; dx < px; dx++)
                        bm.setPixel((col + quiet) * px + dx, (r + quiet) * px + dy, Color.BLACK);
            }
        }
        return bm;
    }

    private static int dataCapacity(int v) {
        return TOTAL[v] - EC[v] * BLOCKS[v];
    }

    private static void drawFinder(boolean[][] mod, boolean[][] fn,
                                   int cx, int cy, int size) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int r = cy + dy, col = cx + dx;
                if (r < 0 || r >= size || col < 0 || col >= size) continue;
                fn[r][col] = true;
                int d = Math.max(Math.abs(dx), Math.abs(dy));
                mod[r][col] = d != 2 && d != 4;
            }
        }
    }

    private static void drawAlign(boolean[][] mod, boolean[][] fn, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++)
            for (int dx = -2; dx <= 2; dx++) {
                fn[cy + dy][cx + dx] = true;
                mod[cy + dy][cx + dx] = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
            }
    }

    private static void placeBits(boolean[][] mod, boolean[][] fn, boolean[] bits,
                                  int mask, int size) {
        int bi = 0;
        boolean up = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                int r = up ? size - 1 - vert : vert;
                for (int j = 0; j < 2; j++) {
                    int col = right - j;
                    if (fn[r][col]) continue;
                    // Remainder bits stay 0 and are never masked (ISO 18004).
                    boolean dark = false;
                    if (bi < bits.length) {
                        dark = bits[bi++];
                        if (maskBit(mask, r, col)) dark = !dark;
                    }
                    mod[r][col] = dark;
                }
            }
            up = !up;
        }
    }

    private static boolean maskBit(int mask, int r, int c) {
        switch (mask) {
            case 0: return (r + c) % 2 == 0;
            case 1: return r % 2 == 0;
            case 2: return c % 3 == 0;
            case 3: return (r + c) % 3 == 0;
            case 4: return (r / 2 + c / 3) % 2 == 0;
            case 5: return (r * c) % 2 + (r * c) % 3 == 0;
            case 6: return ((r * c) % 2 + (r * c) % 3) % 2 == 0;
            default: return ((r + c) % 2 + (r * c) % 3) % 2 == 0;
        }
    }

    private static void drawFormat(boolean[][] mod, int size, int mask) {
        int d = (1 << 3) | mask;          // EC level L = 01
        int rem = d << 10;
        for (int i = 14; i >= 10; i--)
            if (((rem >> i) & 1) != 0) rem ^= 0x537 << (i - 10);
        int bits = ((d << 10) | rem) ^ 0x5412;
        // ISO 18004 format placement: (col, row) — first copy around the
        // top-left finder, second copy along the bottom-left / top-right edges.
        for (int i = 0; i <= 5; i++) mod[i][8] = ((bits >> i) & 1) != 0;
        mod[7][8] = ((bits >> 6) & 1) != 0;
        mod[8][8] = ((bits >> 7) & 1) != 0;
        mod[8][7] = ((bits >> 8) & 1) != 0;
        for (int i = 9; i < 15; i++) mod[8][14 - i] = ((bits >> i) & 1) != 0;
        for (int i = 0; i < 8; i++) mod[8][size - 1 - i] = ((bits >> i) & 1) != 0;
        for (int i = 8; i < 15; i++) mod[size - 15 + i][8] = ((bits >> i) & 1) != 0;
    }

    private static void drawVersion(boolean[][] mod, boolean[][] fn, int v, int size) {
        int d = v << 12;
        for (int i = 17; i >= 12; i--)
            if (((d >> i) & 1) != 0) d ^= 0x1F25 << (i - 12);
        int bits = (v << 12) | d;
        for (int i = 0; i < 18; i++) {
            boolean b = ((bits >> i) & 1) != 0;
            int a = size - 11 + i % 3, r = i / 3;
            fn[r][a] = true; mod[r][a] = b;
            fn[a][r] = true; mod[a][r] = b;
        }
    }

    private static long penalty(boolean[][] m, int size) {
        long score = 0;
        for (int i = 0; i < size; i++) {
            score += runPenalty(row(m, i, size)) + runPenalty(col(m, i, size));
        }
        for (int r = 0; r < size - 1; r++)
            for (int c = 0; c < size - 1; c++) {
                boolean b = m[r][c];
                if (b == m[r][c + 1] && b == m[r + 1][c] && b == m[r + 1][c + 1])
                    score += 3;
            }
        int[] pat = {1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0};
        for (int r = 0; r < size; r++)
            for (int c = 0; c <= size - 11; c++) {
                boolean h = true, v = true;
                for (int k = 0; k < 11; k++) {
                    if (m[r][c + k] != (pat[k] == 1)) h = false;
                    if (m[c + k][r] != (pat[k] == 1)) v = false;
                }
                if (h) score += 40;
                if (v) score += 40;
            }
        int dark = 0;
        for (int r = 0; r < size; r++)
            for (int c = 0; c < size; c++) if (m[r][c]) dark++;
        int pct = dark * 100 / (size * size);
        score += 10L * (Math.abs(pct - 50) / 5);
        return score;
    }

    private static boolean[] row(boolean[][] m, int r, int size) {
        boolean[] out = new boolean[size];
        System.arraycopy(m[r], 0, out, 0, size);
        return out;
    }

    private static boolean[] col(boolean[][] m, int c, int size) {
        boolean[] out = new boolean[size];
        for (int i = 0; i < size; i++) out[i] = m[i][c];
        return out;
    }

    private static int runPenalty(boolean[] line) {
        int score = 0, run = 1;
        boolean prev = line[0];
        for (int i = 1; i < line.length; i++) {
            if (line[i] == prev) run++;
            else {
                if (run >= 5) score += 3 + (run - 5);
                prev = line[i]; run = 1;
            }
        }
        if (run >= 5) score += 3 + (run - 5);
        return score;
    }

    private static int gfMul(int a, int b) {
        int r = 0;
        for (int i = 0; i < 8; i++) {
            if ((b & 1) != 0) r ^= a;
            boolean hi = (a & 0x80) != 0;
            a = (a << 1) & 0xff;
            if (hi) a ^= 0x1d;
            b >>= 1;
        }
        return r;
    }

    private static int gfPow(int a, int n) {
        int r = 1;
        while (n > 0) {
            if ((n & 1) != 0) r = gfMul(r, a);
            a = gfMul(a, a);
            n >>= 1;
        }
        return r;
    }

    private static int[] rsGen(int n) {
        int[] g = {1};
        for (int i = 0; i < n; i++) {
            int[] ng = new int[g.length + 1];
            int root = gfPow(2, i);
            for (int j = 0; j < g.length; j++) {
                ng[j] ^= g[j];
                ng[j + 1] ^= gfMul(g[j], root);
            }
            g = ng;
        }
        return g;
    }

    private static int[] rsEncode(int[] data, int ecLen) {
        int[] gen = rsGen(ecLen);
        int[] rem = new int[ecLen];
        for (int b : data) {
            int factor = b ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int i = 0; i < ecLen; i++) rem[i] ^= gfMul(gen[i + 1], factor);
        }
        return rem;
    }

    private static final class BitBuf {
        private final byte[] buf;
        private int bits;
        BitBuf(int capacityBits) { buf = new byte[(capacityBits + 7) / 8]; }
        void append(int value, int n) {
            for (int i = n - 1; i >= 0; i--) {
                if (((value >> i) & 1) != 0) buf[bits / 8] |= (1 << (7 - bits % 8));
                bits++;
            }
        }
        int size() { return bits; }
        int[] bytes() {
            int[] out = new int[buf.length];
            for (int i = 0; i < buf.length; i++) out[i] = buf[i] & 0xff;
            return out;
        }
    }
}
