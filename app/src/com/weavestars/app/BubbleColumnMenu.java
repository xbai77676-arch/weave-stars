package com.weavestars.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * QQ-style single glass sheet anchored under a top-right action button:
 * one rounded liquid-glass card holding a vertical list of icon + label rows,
 * rather than a stack of separate bubbles.
 *
 * Non-focusable like {@link BubbleMenu}: taking focus would collapse the
 * composer's keyboard and re-lay out the conversation underneath it.
 * Both the entrance and the exit scale from the top-right anchor so the sheet
 * feels like it opens out of and retracts back into the button.
 */
public final class BubbleColumnMenu {

    private static PopupWindow live;
    private static View liveCol;
    private static boolean closing;

    private BubbleColumnMenu() {}

    /** @return true when a menu was up and is closing (or already closed). */
    public static boolean dismissActive() {
        PopupWindow p = live;
        if (p == null) return false;
        if (closing) return true;
        closing = true;
        final View col = liveCol;
        if (col == null) {
            dismissNow();
            return true;
        }
        col.animate().cancel();
        col.setPivotX(col.getWidth());
        col.setPivotY(0f);
        col.animate().alpha(0f).translationY(-Ui.dp(col.getContext(), 8))
                .scaleX(0.94f).scaleY(0.94f)
                .setDuration(140)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (live == p) dismissNow();
                    }
                }).start();
        return true;
    }

    /** Immediate close for re-opening the menu or tearing down the Activity. */
    public static boolean dismissNow() {
        PopupWindow p = live;
        View col = liveCol;
        live = null;
        liveCol = null;
        closing = false;
        if (col != null) col.animate().cancel();
        if (p != null && p.isShowing()) {
            try { p.dismiss(); } catch (Exception ignored) {}
            return true;
        }
        return false;
    }

    public static void show(final Activity a, final Theme t, final View anchor,
                            final Dialogs.Item[] items, final Dialogs.Pick cb) {
        dismissNow();
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackground(Glass.menuGlass(a, t, Ui.dockR(a), true));
        col.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 8));
        col.setMinimumWidth(Ui.dp(a, 176));

        for (int i = 0; i < items.length; i++) {
            final Dialogs.Item it = items[i];
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(a, 16), Ui.dp(a, 11),
                    Ui.dp(a, 16), Ui.dp(a, 11));

            ImageView ic = new ImageView(a);
            ic.setImageDrawable(Icons.of(a, it.icon,
                    it.danger ? Dialogs.DANGER : t.text));
            row.addView(ic, new LinearLayout.LayoutParams(
                    Ui.dp(a, 20), Ui.dp(a, 20)));

            TextView label = Ui.text(a, it.label, 14,
                    it.danger ? Dialogs.DANGER : t.text, false);
            label.setSingleLine(true);
            label.setPadding(Ui.dp(a, 12), 0, 0, 0);
            row.addView(label, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Ui.press(row);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dismissActive();
                    if (cb != null) cb.onPick(it.label);
                }
            });
            col.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        final PopupWindow pop = new PopupWindow(col,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, false) {
            @Override public void dismiss() {
                // Outside taps call dismiss() directly on the PopupWindow,
                // bypassing any exit animation. Route that through our
                // animated close; the final dismissNow() falls through here.
                if (live == this && !closing && dismissActive()) return;
                super.dismiss();
            }
        };
        pop.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pop.setOutsideTouchable(true);
        pop.setOnDismissListener(new PopupWindow.OnDismissListener() {
            @Override public void onDismiss() {
                if (live == pop) {
                    live = null;
                    liveCol = null;
                    closing = false;
                }
            }
        });

        col.measure(View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED));
        int w = col.getMeasuredWidth();
        int h = col.getMeasuredHeight();
        col.setPivotX(w);
        col.setPivotY(0f);
        int[] at = new int[2];
        anchor.getLocationOnScreen(at);
        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int screenH = a.getResources().getDisplayMetrics().heightPixels;
        int x = Math.max(Ui.dp(a, 8),
                Math.min(screenW - w - Ui.dp(a, 8),
                        at[0] + anchor.getWidth() - w));
        int y = at[1] + anchor.getHeight() + Ui.dp(a, 6);
        if (y + h > screenH - Ui.dp(a, 12)) {
            y = Math.max(Ui.statusBarHeight(a), at[1] - h - Ui.dp(a, 6));
        }

        live = pop;
        liveCol = col;
        closing = false;
        col.setAlpha(0f);
        col.setTranslationY(-Ui.dp(a, 8));
        col.setScaleX(0.94f);
        col.setScaleY(0.94f);
        pop.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
        col.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(200)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }
}
