package com.weavestars.app;

import android.graphics.Color;

/**
 * One place for every colour and size a glass bubble needs.
 *
 * The two palettes are authored separately: the dark one is not the light one
 * multiplied down. That is what keeps the night bubble reading as blue crystal
 * instead of a greyed-out day bubble.
 */
public final class BubbleTheme {

    public final boolean darkMode, mine;
    public final int bodyTop, bodyBottom, outerStroke, innerHighlight;
    public final int decorBlue, textColor, shadowColor, glowColor;
    public final float strokeDp, innerStrokeDp, radiusDp;
    public final float shadowDp, glowDp, bowDp, starDp;
    public final float glossAlpha, spotAlpha, shadowAlpha, glowAlpha;

    public BubbleTheme(boolean darkMode, boolean mine,
                        int bodyTop, int bodyBottom, int outerStroke,
                        int innerHighlight, int decorBlue, int textColor,
                        int shadowColor, int glowColor,
                        float strokeDp, float innerStrokeDp, float radiusDp,
                        float shadowDp, float glowDp, float bowDp, float starDp,
                        float glossAlpha, float spotAlpha,
                        float shadowAlpha, float glowAlpha) {
        this.darkMode = darkMode;
        this.mine = mine;
        this.bodyTop = bodyTop;
        this.bodyBottom = bodyBottom;
        this.outerStroke = outerStroke;
        this.innerHighlight = innerHighlight;
        this.decorBlue = decorBlue;
        this.textColor = textColor;
        this.shadowColor = shadowColor;
        this.glowColor = glowColor;
        this.strokeDp = strokeDp;
        this.innerStrokeDp = innerStrokeDp;
        this.radiusDp = radiusDp;
        this.shadowDp = shadowDp;
        this.glowDp = glowDp;
        this.bowDp = bowDp;
        this.starDp = starDp;
        this.glossAlpha = glossAlpha;
        this.spotAlpha = spotAlpha;
        this.shadowAlpha = shadowAlpha;
        this.glowAlpha = glowAlpha;
    }

    /** Palette for one side of the conversation. */
    public static BubbleTheme of(boolean darkMode, boolean mine) {
        if (!darkMode) {
            return new BubbleTheme(false, mine,
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor(mine ? "#D8ECFC" : "#E8F3FC"),
                    Color.parseColor("#7CC0F0"),
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#2C7BE5"),
                    Color.parseColor("#172B3D"),
                    Color.parseColor("#5C8EB8"),
                    Color.parseColor("#9BD0F5"),
                    1.3f, 1.0f, 16f, 3f, 2f, 16f, 14f,
                    0.58f, 0.18f, 0.20f, 0.14f);
        }
        return new BubbleTheme(true, mine,
                Color.parseColor("#24415C"),
                Color.parseColor(mine ? "#132B42" : "#163048"),
                Color.parseColor("#6AB2EB"),
                Color.parseColor(mine ? "#9FD2F5" : "#C2E4FA"),
                Color.parseColor("#7CC4FA"),
                Color.parseColor("#EAF4FC"),
                Color.parseColor("#081725"),
                Color.parseColor("#4A93CE"),
                1.3f, 1.0f, 16f, 3f, 2f, 22f, 15f,
                0.36f, 0.14f, 0.34f, 0.18f);
    }

    public static BubbleTheme of(boolean darkMode) {
        return of(darkMode, false);
    }

    /**
     * A bubble outfit may keep the glass construction but swap its colours.
     * Sizes and alphas stay exactly the same so every style lines up.
     */
    public BubbleTheme withColors(int top, int bottom, int stroke, int text) {
        int t = top == 0 ? bodyTop : top;
        int b = bottom == 0 ? bodyBottom : bottom;
        int s = stroke == 0 ? outerStroke : stroke;
        int x = text == 0 ? textColor : text;
        return new BubbleTheme(darkMode, mine, t, b, s, innerHighlight, decorBlue,
                x, shadowColor, glowColor, strokeDp, innerStrokeDp, radiusDp,
                shadowDp, glowDp, bowDp, starDp, glossAlpha, spotAlpha,
                shadowAlpha, glowAlpha);
    }
}
