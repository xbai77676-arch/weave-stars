package com.weavestars.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * The bar that opens over a message on long press, in the shape WeChat uses:
 * a dark rounded strip of evenly spaced verbs, floating just above the bubble
 * and dismissed by tapping anywhere else.
 *
 * It is a PopupWindow rather than a dialog on purpose — a dialog would dim the
 * whole conversation and put the actions in the middle of the screen, which is
 * the opposite of acting on one message.
 *
 * Two rules make it feel attached to the message rather than thrown on screen:
 * the window is <em>not</em> focusable (a focusable one takes window focus, the
 * keyboard collapses, the list re-lays out and the bar ends up stranded where
 * the bubble used to be), and its position is recomputed whenever the list
 * scrolls or the layout moves, so it rides along with the bubble.
 */
public final class BubbleMenu {

    public interface Action { void run(); }

    /** The bar on screen, if any: the conversation's BACK closes it first. */
    private static PopupWindow live;

    private BubbleMenu() {}

    /** @return true when a bar was up and has been closed. */
    public static boolean dismissActive() {
        PopupWindow p = live;
        live = null;
        if (p != null && p.isShowing()) {
            p.dismiss();
            return true;
        }
        return false;
    }

    public static void show(final Activity a, final Theme t, final View anchor,
                            int[] kinds, final Action[] actions) {
        final LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(a, 5), dp(a, 7), dp(a, 5), dp(a, 7));
        // Same liquid glass as the sticker manager's preview sheet, at the
        // dock's r angle: every menu in the app now shares one material.
        bar.setBackground(Glass.menuGlass(a, t, Ui.dockR(a), true));

        // false = non-focusable. This is what keeps the keyboard up: the popup
        // never takes focus away from the composer.
        final PopupWindow pop = new PopupWindow(bar,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, false);
        // A transparent background is required for the outside tap to be seen,
        // and it is what dismisses the bar without a dim layer.
        pop.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pop.setOutsideTouchable(true);

        int fg = t.text;
        for (int i = 0; i < kinds.length; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(a);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(a, 9), dp(a, 5), dp(a, 9), dp(a, 5));

            ImageView ic = new ImageView(a);
            int s = dp(a, 27);
            ic.setScaleType(ImageView.ScaleType.FIT_CENTER);
            ic.setLayoutParams(new LinearLayout.LayoutParams(s, s));
            ic.setImageDrawable(Icons.of(a, kinds[i], fg));
            item.addView(ic);
            item.setMinimumWidth(dp(a, 44));

            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pop.dismiss();
                    if (actions[idx] != null) actions[idx].run();
                }
            });
            bar.addView(item);
        }

        // Measured before showing: the bar has to be centred over the bubble,
        // and flipped underneath when there is no room above it.
        bar.measure(View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED));
        final int bw = bar.getMeasuredWidth();
        final int bh = bar.getMeasuredHeight();

        final Runnable follow = new Runnable() {
            @Override public void run() {
                if (!pop.isShowing()) return;
                if (!anchor.isAttachedToWindow()) {
                    pop.dismiss();
                    return;
                }
                // Scrolled clean out of view: nothing left to point at.
                Rect vis = new Rect();
                if (!anchor.getGlobalVisibleRect(vis)) {
                    pop.dismiss();
                    return;
                }
                int[] at = place(a, anchor, bw, bh);
                pop.update(at[0], at[1], -1, -1);
            }
        };

        final ViewTreeObserver.OnScrollChangedListener onScroll =
                new ViewTreeObserver.OnScrollChangedListener() {
                    @Override public void onScrollChanged() { follow.run(); }
                };
        final ViewTreeObserver.OnGlobalLayoutListener onLayout =
                new ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override public void onGlobalLayout() { follow.run(); }
                };

        pop.setOnDismissListener(new PopupWindow.OnDismissListener() {
            @Override public void onDismiss() {
                if (live == pop) live = null;
                ViewTreeObserver vto = anchor.getViewTreeObserver();
                if (vto.isAlive()) {
                    vto.removeOnScrollChangedListener(onScroll);
                    vto.removeOnGlobalLayoutListener(onLayout);
                }
            }
        });

        ViewTreeObserver vto = anchor.getViewTreeObserver();
        vto.addOnScrollChangedListener(onScroll);
        vto.addOnGlobalLayoutListener(onLayout);

        live = pop;
        int[] at = place(a, anchor, bw, bh);
        pop.showAtLocation(anchor, Gravity.NO_GRAVITY, at[0], at[1]);
    }

    /** Where the bar goes for the bubble's current on-screen position. */
    private static int[] place(Activity a, View anchor, int w, int h) {
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int x = loc[0] + (anchor.getWidth() - w) / 2;
        x = Math.max(dp(a, 6), Math.min(screenW - w - dp(a, 6), x));
        int top = Ui.statusBarHeight(a);
        int y = loc[1] - h - dp(a, 8);
        if (y < top + dp(a, 6)) {
            y = loc[1] + anchor.getHeight() + dp(a, 8);
        }
        return new int[] { x, y };
    }

    private static int dp(Activity a, int v) { return Ui.dp(a, v); }
}
