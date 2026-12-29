package com.weavestars.app;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Builds glass bubbles without touching the conversation's storage, avatar or
 * send pipeline. The chat page keeps its own message rows; this factory only
 * decides what a bubble looks like and how a standalone row would be arranged.
 */
public final class ChatMessageFactory {

    private ChatMessageFactory() {}

    /** One text bubble, measured by TextView itself. */
    public static GlassBubbleView bubble(Context c, Theme t, boolean mine,
                                         String text, float textSizePx,
                                         int maxWidthPx) {
        GlassBubbleView v = new GlassBubbleView(c, t.isDark, mine);
        v.setText(text == null ? "" : text);
        // textSizePx is actually an sp value from the chat page. Passing it as
        // PX made every bubble one third of its intended size after the glass
        // rewrite; keep the caller's number in sp so it follows font settings.
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, textSizePx);
        int[] outfit = BubbleStyle.glassColors(c, t, mine);
        v.setOutfit(outfit[0], outfit[1], outfit[2], outfit[3]);
        v.setCornerRadii(BubbleShape.radiiPx(c, mine,
                Ui.dockR(c), Ui.dp(c, 6)));
        if (maxWidthPx > 0) v.setMaxWidth(maxWidthPx);
        return v;
    }

    /** Same glass construction for cards that are not TextViews. */
    public static Drawable cardBackground(Context c, Theme t, boolean mine,
                                          float r, float small) {
        return BubbleStyle.bubble(c, t, mine, r, small);
    }

    /**
     * A complete left/right row, kept here so the arrangement rule lives in
     * one place. Existing chat rows may stay as they are — this is the helper
     * for screens that want to add one message from scratch.
     */
    public static View row(Context c, Theme t, boolean mine, View avatar,
                           String text, float textSizePx, int maxWidthPx) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GlassBubbleView bubble = bubble(c, t, mine, text, textSizePx,
                maxWidthPx > 0 ? maxWidthPx : Ui.dp(c, 250));
        int gap = Ui.dp(c, 8);
        if (mine) {
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            row.addView(bubble, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            if (avatar != null) {
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                ap.leftMargin = gap;
                row.addView(avatar, ap);
            }
        } else {
            if (avatar != null) {
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                ap.rightMargin = gap;
                row.addView(avatar, ap);
            }
            row.addView(bubble, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        return row;
    }
}
