package com.weavestars.app;

import android.content.Context;
import android.view.Gravity;
import android.widget.TextView;

/**
 * A TextView that is its own glass bubble.
 *
 * TextView still owns measuring and wrapping: short text gives a tight bubble,
 * long text wraps and grows downward, and a caller-supplied maxWidth puts the
 * ceiling at roughly 80% of the chat area. The decoration PNGs live inside the
 * background Drawable's reserved padding, so they never join text measurement.
 */
public final class GlassBubbleView extends TextView {

    private GlassBubbleDrawable art;
    private BubbleTheme theme;
    private final boolean mine;

    public GlassBubbleView(Context c, boolean darkMode, boolean mine) {
        super(c);
        this.mine = mine;
        theme = BubbleTheme.of(darkMode, mine);
        art = new GlassBubbleDrawable(c, theme);
        setBackground(art);
        setTextColor(theme.textColor);
        setLineSpacing(Ui.dp(c, 4), 1f);
        setGravity(Gravity.CENTER_VERTICAL);
        // Symmetric inset: no bow or star decorations to reserve room for.
        setPadding(Ui.dp(c, 14), Ui.dp(c, 10), Ui.dp(c, 14), Ui.dp(c, 10));
    }

    public void setDarkMode(boolean darkMode) {
        theme = BubbleTheme.of(darkMode, mine);
        art.setTheme(theme);
        setTextColor(theme.textColor);
        invalidate();
        requestLayout();
    }

    /** Keeps the glass construction, swaps only the outfit colours. */
    public void setOutfit(int top, int bottom, int stroke, int text) {
        theme = theme.withColors(top, bottom, stroke, text);
        art.setTheme(theme);
        if (text != 0) setTextColor(text);
        else setTextColor(theme.textColor);
        invalidate();
    }

    public void setMaxWidthDp(int dp) {
        setMaxWidth(Ui.dp(getContext(), dp));
    }

    public void setCornerRadii(float[] r) { art.setCornerRadii(r); }

    public GlassBubbleDrawable glass() { return art; }
    public BubbleTheme bubbleTheme() { return theme; }
    public boolean isMine() { return mine; }
}
