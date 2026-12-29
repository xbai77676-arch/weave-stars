package com.weavestars.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

/**
 * Built-in chat-bubble outfits for 个性装扮 → 气泡装扮.
 *
 * Style 0 is exactly the bubble the app has always drawn: it follows the live
 * theme, so switching palette restyles it without an extra pick. The rest are
 * drawn from palettes taken from the messaging UIs people already know —
 * iMessage blue, Telegram mint, WhatsApp sage, the Instagram DM violet→pink
 * gradient, Google Messages blue, a dark steel-blue night pair and a bare
 * outline. Every outfit is a GradientDrawable built at runtime: no image
 * assets, no 9-patches, and no download that could 404 later.
 *
 * Each outfit carries both sides of the conversation and its own text colour,
 * because a pale outgoing bubble needs dark text rather than white.
 */
public final class BubbleStyle {

    public static final String[] NAMES = {
        "海盐蓝", "薄荷绿", "鼠尾草",
        "暮色渐变", "纯净蓝", "暗夜霓虹", "描边留白", "星河鲸语"
    };

    public static final String[] DESCS = {
        "取自 iMessage，蓝得干净利落",
        "取自 Telegram，浅薄荷配大圆角",
        "取自 WhatsApp，清淡的鼠尾草绿",
        "取自 Instagram DM 的紫粉渐变",
        "取自 Google Messages 的冷蓝",
        "深色钢蓝，夜里不刺眼",
        "只留一圈细边，背景透出来",
        "月白与深海靛蓝，鎏金和星光蓝描边"
    };

    private static final String[] SOURCES = {
        "iMessage", "Telegram", "WhatsApp",
        "Instagram DM", "Google Messages", "深色模式", "极简线框", "星河鲸语"
    };

    /** Kept for array alignment; none of the remaining outfits follow the theme. */
    private static final boolean[] FROM_THEME = {
        false, false, false, false, false, false, false, false
    };

    /** Gradient stops for the owner's bubbles (right side). */
    private static final int[][] MINE = {
        { 0xFF0B93F6, 0xFF0A7CD8 },
        { 0xFFEEFFDE, 0xFFDFF6C9 },
        { 0xFFD9FDD3, 0xFFC9F5C1 },
        { 0xFFA033FF, 0xFFE24AA2 },
        { 0xFF1A73E8, 0xFF1558B8 },
        { 0xFF2B5278, 0xFF223F5E },
        { 0x00000000, 0x00000000 },
        { 0xFF1A3476, 0xFF0E1C46 },
    };

    /** Gradient stops for her bubbles (left side). */
    private static final int[][] OTHER = {
        { 0xFFE5E5EA, 0xFFDCDCE2 },
        { 0xFFFFFFFF, 0xFFF7FBFF },
        { 0xFFFFFFFF, 0xFFF7FCF6 },
        { 0xFFF0F0F0, 0xFFE9E7F3 },
        { 0xFFF1F3F4, 0xFFE9EDF2 },
        { 0xFF212A36, 0xFF1B2430 },
        { 0x00000000, 0x00000000 },
        { 0xFFF4F9FF, 0xFFD8E7FC },
    };

    /** 0 = no stroke, -1 = use the theme primary, otherwise an ARGB colour. */
    private static final int[] MINE_STROKE = {
        0, 0, 0, 0, 0, 0, -1, 0xFF7CC4FF
    };
    private static final int[] OTHER_STROKE = {
        0, 0xFFD8E5CE, 0xFFDCEBDC, 0, 0, 0xFF4A6480, -1, 0xFF7799FF
    };

    /** Stroke width in dp; only read when a stroke colour is set. */
    private static final int[] STROKE_DP = { 0, 1, 1, 0, 0, 1, 2, 2 };

    /** 0 = follow the theme (white on mine, t.text on hers). */
    private static final int[] MINE_TEXT = {
        0xFFFFFFFF, 0xFF1B342D, 0xFF1B342D,
        0xFFFFFFFF, 0xFFFFFFFF, 0xFFEAF3FF, 0, 0xFFF0F6FF
    };
    private static final int[] OTHER_TEXT = {
        0xFF1F2430, 0xFF1B342D, 0xFF1B342D,
        0xFF2C2440, 0xFF1F2430, 0xFFE8EEF6, 0, 0xFF13224A
    };

    /** Corner radius in dp. */
    private static final int[] RADIUS_DP = { 16, 18, 12, 22, 18, 18, 14, 18 };

    private static final String PREF = "bubble_style";

    /** Same reason as BubbleShape: rebuilding a long chat must not query
     *  SharedPreferences three times per bubble. */
    private static volatile int cached = -1;

    private BubbleStyle() {}

    public static int count() { return NAMES.length; }

    public static int current(Context c) {
        int i = cached;
        if (i < 0) {
            i = Store.p(c).getInt(PREF, 0);
            if (i < 0 || i >= NAMES.length) i = 0;
            cached = i;
        }
        return i;
    }

    public static void set(Context c, int i) {
        if (i < 0 || i >= NAMES.length) i = 0;
        cached = i;
        Store.p(c).edit().putInt(PREF, i).apply();
    }

    public static String source(int i) {
        return i >= 0 && i < SOURCES.length ? SOURCES[i] : "";
    }

    /**
     * Colours for the Canvas glass bubble. Style 0 uses the authored day/night
     * palette (returned as zeros); other outfits keep their own colours but
     * the same glass construction.
     */
    public static int[] glassColors(Context c, Theme t, boolean mine) {
        return glassColorsAt(current(c), c, t, mine);
    }

    private static int[] glassColorsAt(int i, Context c, Theme t, boolean mine) {
        if (i == 6) return new int[] { 0, 0, 0, 0 };
        int[] pair = mine ? MINE[i] : OTHER[i];
        int stroke = mine ? MINE_STROKE[i] : OTHER_STROKE[i];
        if (stroke == -1) stroke = t.primary;
        int text = mine ? MINE_TEXT[i] : OTHER_TEXT[i];
        return new int[] { pair[0], pair[1], stroke, text };
    }

    /** Text colour that stays readable on the chosen outfit. */
    public static int textColor(Context c, Theme t, boolean mine) {
        return textColorAt(current(c), c, t, mine);
    }

    /** Same lookup for a specific outfit, used by the preview cards. */
    public static int textColorAt(int i, Context c, Theme t, boolean mine) {
        if (i < 0 || i >= NAMES.length) i = 0;
        int col = mine ? MINE_TEXT[i] : OTHER_TEXT[i];
        if (col != 0) return col;
        // Style 0 is a pale glass bubble on both sides (deep blue ink by day,
        // moon white by night): white text on the pale fill was unreadable.
        // The outline outfit has no fill, so its words take the theme colour.
        if (FROM_THEME[i]) return BubbleTheme.of(t.isDark, mine).textColor;
        return mine ? t.primary : t.text;
    }

    /** The bubble currently picked by the user, drawn as liquid glass. */
    public static Drawable bubble(Context c, Theme t, boolean mine,
                                  float r, float small) {
        return glass(c, t, mine, current(c), r, small);
    }

    /** Canvas glass background used by text, voice and file bubbles alike. */
    private static Drawable glass(Context c, Theme t, boolean mine,
                                  int style, float r, float small) {
        int[] col = glassColorsAt(style, c, t, mine);
        BubbleTheme th = BubbleTheme.of(t.isDark, mine)
                .withColors(col[0], col[1], col[2], 0);
        GlassBubbleDrawable d = new GlassBubbleDrawable(c, th);
        float[] outline = BubbleShape.radiiAt(
                BubbleShape.current(c), c, mine, r, small);
        d.setCornerRadii(outline);
        return d;
    }

    /**
     * The bubble itself. {@code r} and {@code small} are already in pixels;
     * the theme outfit uses them verbatim, every other outfit substitutes its
     * own radius so the shape reads as a genuinely different skin.
     * {@code i} is explicit so the outfit page can draw all eight at once.
     */
    public static GradientDrawable bubbleAt(int i, Context c, Theme t,
                                             boolean mine, float r,
                                             float small) {
        if (i < 0 || i >= NAMES.length) i = 0;
        float rad = r;
        float flat = small;
        if (!FROM_THEME[i]) {
            rad = Ui.dp(c, RADIUS_DP[i]);
            flat = Ui.dp(c, Math.max(3, RADIUS_DP[i] / 4));
        }

        GradientDrawable d;
        if (FROM_THEME[i]) {
            d = mine
                    ? new GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            new int[] { t.accent, t.primary })
                    : new GradientDrawable();
            if (!mine) {
                d.setColor(t.cardBg);
                d.setStroke(1, t.border);
            }
        } else {
            d = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    mine ? MINE[i] : OTHER[i]);
            int stroke = mine ? MINE_STROKE[i] : OTHER_STROKE[i];
            if (stroke != 0) {
                int col = stroke == -1 ? t.primary : stroke;
                d.setStroke(Math.max(1, Ui.dp(c, STROKE_DP[i])), col);
            }
        }
        // Colours come from this style; the outline comes from the separately
        // picked shape. Shape 0 reproduces the original silhouette exactly.
        BubbleShape.apply(d, c, mine, rad, flat);
        return d;
    }

    /**
     * Eight corner radii in pixels for the active outfit and bubble shape,
     * ordered TL-x, TL-y, TR-x, TR-y, BR-x, BR-y, BL-x, BL-y. Used by the
     * photo bubble's clip path so it matches {@link #bubbleAt} exactly.
     */
    public static float[] radii(Context c, boolean mine, float r, float small) {
        int i = current(c);
        float rad = r;
        float flat = small;
        if (!FROM_THEME[i]) {
            rad = Ui.dp(c, RADIUS_DP[i]);
            flat = Ui.dp(c, Math.max(3, RADIUS_DP[i] / 4));
        }
        return BubbleShape.radiiAt(BubbleShape.current(c), c, mine, rad, flat);
    }

    /**
     * Stroke width in pixels and colour of the active outfit ({@code width 0}
     * means no stroke). Used to draw the outline over a clipped photo bubble.
     */
    public static int[] stroke(Context c, Theme t, boolean mine) {
        int i = current(c);
        if (FROM_THEME[i]) {
            return mine ? new int[] { 0, 0 }
                    : new int[] { Math.max(1, Ui.dp(c, 1)), t.border };
        }
        int s = mine ? MINE_STROKE[i] : OTHER_STROKE[i];
        if (s == 0) return new int[] { 0, 0 };
        return new int[] { Math.max(1, Ui.dp(c, STROKE_DP[i])),
                s == -1 ? t.primary : s };
    }

    /**
     * Corner radius the current outfit actually draws, in pixels.
     * <p>A photo that rides inside the bubble must be rounded at least this
     * much: with a smaller radius its own corners reach past the bubble's
     * outline and poke out at all four of them.
     */
    public static float radiusPx(Context c, float r) {
        int i = current(c);
        return FROM_THEME[i] ? r : Ui.dp(c, RADIUS_DP[i]);
    }

    /** Style + shape together, for the outfit page's live preview. */
    public static Drawable bubbleAtShape(int i, int shape, Context c,
                                         Theme t, boolean mine,
                                         float r, float small) {
        int[] col = glassColorsAt(i, c, t, mine);
        BubbleTheme th = BubbleTheme.of(t.isDark, mine)
                .withColors(col[0], col[1], col[2], 0);
        GlassBubbleDrawable d = new GlassBubbleDrawable(c, th);
        d.setCornerRadii(BubbleShape.radiiAt(shape, c, mine, r, small));
        return d;
    }

    /**
     * True when the outgoing bubble is pale and the preview (or the chat page)
     * should use a dark sample background instead of the theme wallpaper.
     */
    public static boolean paleMine(Context c) {
        int i = current(c);
        return i == 1 || i == 2;
    }
}
