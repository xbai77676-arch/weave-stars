package com.weavestars.app;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;

/**
 * The outline of a chat bubble, kept separate from its colours.
 *
 * {@link BubbleStyle} decides what a bubble is painted with; this class only
 * decides what it is shaped like, so a shape and a style can be picked
 * independently and still work together. Shape 0 is the silhouette the app has
 * always drawn — it uses the radius the caller (and therefore the active
 * theme) supplies, so leaving both pickers on 0 is pixel-identical to 3.4.0.
 *
 * The other outlines come from the bubble families people already recognise:
 * iMessage's pill, the square narration box, a comic bubble with a pointed
 * corner, the cloud / thought balloon, the clipped-corner "squircle" from
 * modern CSS bubble sets, a leaf with one swept corner and the grouped
 * top-rounded / bottom-square stack. All of them are plain corner radii on a
 * GradientDrawable: no 9-patch, no downloaded asset, no extra draw layer, so
 * text measuring, long-press and dark mode keep working exactly as before.
 */
public final class BubbleShape {

    public static final String[] NAMES = {
        "经典圆角", "胶囊", "方糖", "尖角"
    };

    public static final String[] DESCS = {
        "默认 · 原来的样子",
        "取自 iMessage，两端都是圆的",
        "近乎直角的方框，清爽利落",
        "取自漫画气泡，一角指向自己"
    };

    private static final String[] SOURCES = {
        "简洁原创", "iMessage", "方形气泡", "漫画对话泡"
    };

    /**
     * Corner radii in dp, ordered TL / TR / BR / BL. Index 0 is unused: the
     * classic outline is computed from the caller's own radius.
     * "near" means the corner next to the speaker's avatar — bottom-right for
     * an outgoing bubble, top-left for an incoming one.
     */
    private static final int[][] MINE = {
        { 0, 0, 0, 0 },
        { 20, 20, 20, 20 },
        { 3, 3, 3, 3 },
        { 16, 16, 0, 16 },
    };
    private static final int[][] OTHER = {
        { 0, 0, 0, 0 },
        { 20, 20, 20, 20 },
        { 3, 3, 3, 3 },
        { 0, 16, 16, 16 },
    };

    private static final String PREF = "bubble_shape";

    /** Cheap in-process cache: a long chat used to hit SharedPreferences
     *  several times for every single bubble while it was being rebuilt. */
    private static volatile int cached = -1;

    private BubbleShape() {}

    public static int count() { return NAMES.length; }

    public static int current(Context c) {
        int v = cached;
        if (v < 0) {
            v = Store.p(c).getInt(PREF, 1);
            if (v < 0 || v >= NAMES.length) v = 1;
            cached = v;
        }
        return v;
    }

    public static void set(Context c, int i) {
        if (i < 0 || i >= NAMES.length) i = 1;
        cached = i;
        Store.p(c).edit().putInt(PREF, i).apply();
    }

    public static String source(int i) {
        return i >= 0 && i < SOURCES.length ? SOURCES[i] : "";
    }

    /**
     * Eight corner radii in pixels, in the order Canvas needs:
     * TL-x, TL-y, TR-x, TR-y, BR-x, BR-y, BL-x, BL-y.
     */
    public static float[] radiiAt(int shape, Context c, boolean mine,
                                  float r, float small) {
        if (shape < 0 || shape >= NAMES.length) shape = 1;
        if (shape == 0) {
            return mine
                    ? new float[] { r, r, r, r, small, small, r, r }
                    : new float[] { small, small, r, r, r, r, r, r };
        }
        int[] dp = mine ? MINE[shape] : OTHER[shape];
        float a = Ui.dp(c, dp[0]), b = Ui.dp(c, dp[1]);
        float cc = Ui.dp(c, dp[2]), e = Ui.dp(c, dp[3]);
        return new float[] { a, a, b, b, cc, cc, e, e };
    }

    public static float[] radiiPx(Context c, boolean mine,
                                  float r, float small) {
        return radiiAt(current(c), c, mine, r, small);
    }

    /** Apply the picked outline to a bubble that already carries its colours. */
    public static void apply(GradientDrawable d, Context c, boolean mine,
                             float r, float small) {
        applyAt(d, current(c), c, mine, r, small);
    }

    /** Same for one explicit outline, used by the outfit page's thumbnails. */
    public static void applyAt(GradientDrawable d, int shape, Context c,
                               boolean mine, float r, float small) {
        if (d == null) return;
        if (shape < 0 || shape >= NAMES.length) shape = 1;
        if (shape == 0) {
            // Bit-for-bit the 3.4.0 silhouette: one corner flattened towards
            // the avatar so a long line still reads as belonging to one side.
            d.setCornerRadii(mine
                    ? new float[] { r, r, r, r, small, small, r, r }
                    : new float[] { small, small, r, r, r, r, r, r });
            return;
        }
        int[] dp = mine ? MINE[shape] : OTHER[shape];
        float a = Ui.dp(c, dp[0]);
        float b = Ui.dp(c, dp[1]);
        float cc = Ui.dp(c, dp[2]);
        float e = Ui.dp(c, dp[3]);
        d.setCornerRadii(new float[] {
                a, a, b, b, cc, cc, e, e });
    }
}
