package com.weavestars.app;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Minimal pull-to-refresh wrapper: no AndroidX, no SwipeRefreshLayout.
 *
 * It only steals the gesture when the inner ScrollView is already at the very
 * top and the finger is moving down, so normal scrolling (and the pager's
 * horizontal swipe) stays untouched. The hint sits above the content and is
 * revealed as the content is dragged down.
 */
public class PullRefreshLayout extends FrameLayout {

    public interface OnRefresh {
        void onRefresh();
    }

    /**
     * Optional veto: lets a page say "this part of the screen is not a pull
     * surface". y is in this view's coordinates.
     */
    public interface PullGate {
        boolean canPullAt(float y);
    }

    private final ScrollView content;
    private static final String HINT_IDLE = "下拉刷新";

    private final TextView hint;
    private final int threshold;
    private final int maxPull;
    private final int slop;

    private OnRefresh listener;
    private PullGate gate;
    private float downX;
    private float downY;
    private boolean dragging;
    private boolean refreshing;
    private int pulled;

    public PullRefreshLayout(Context c, ScrollView content, Theme t) {
        super(c);
        this.content = content;
        threshold = Ui.dp(c, 58);
        maxPull = Ui.dp(c, 96);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();

        // Content first, hint on top: the hint is what the drag uncovers.
        addView(content, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        hint = new TextView(c);
        hint.setText(HINT_IDLE);
        hint.setTextSize(11);
        hint.setTextColor(t.subText);
        hint.setGravity(Gravity.CENTER);
        hint.setAlpha(0f);
        addView(hint, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, Ui.dp(c, 44), Gravity.TOP));
    }

    public void setOnRefresh(OnRefresh l) { listener = l; }

    /** Restrict the pull gesture to part of the screen. */
    public void setPullGate(PullGate g) { gate = g; }

    public boolean isRefreshing() { return refreshing; }

    /** Called by the page once its network round-trip is over. */
    public void finishRefresh() {
        finishRefresh(null);
    }

    /**
     * Ends the refresh and leaves a line of feedback up for a beat. A pull that
     * silently snaps shut looks like nothing happened — the user cannot tell a
     * successful sync from a gesture that never registered.
     *
     * @param result the line to show ("刷新成功"), or null for no feedback.
     */
    public void finishRefresh(String result) {
        if (!refreshing) {
            settle(0);
            return;
        }
        refreshing = false;
        if (result == null || result.length() == 0) {
            hint.setText(HINT_IDLE);
            settle(0);
            return;
        }
        hint.setText(result);
        hint.setAlpha(1f);
        // Held long enough to read, then folded away together with the drag.
        hint.removeCallbacks(fold);
        hint.postDelayed(fold, 720);
    }

    private final Runnable fold = new Runnable() {
        @Override public void run() {
            hint.setText(HINT_IDLE);
            settle(0);
        }
    };

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (refreshing) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (dy > slop && dy > Math.abs(dx) * 1.2f && canPull()
                        && (gate == null || gate.canPullAt(ev.getY()))) {
                    dragging = true;
                    downY = ev.getY();
                    return true;
                }
                break;
            }
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = ev.getY();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dy = ev.getY() - downY;
                setPull(dy <= 0 ? 0 : damp(dy));
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pulled >= threshold) startRefresh();
                else settle(0);
                dragging = false;
                return true;
            default:
                return true;
        }
    }

    private boolean canPull() {
        return content != null && content.getScrollY() <= 0;
    }

    private float damp(float dy) {
        return Math.min(maxPull, dy * 0.55f);
    }

    private void setPull(float d) {
        pulled = (int) d;
        if (content != null) content.setTranslationY(d);
        float ratio = Math.min(1f, d / threshold);
        hint.setAlpha(ratio);
        if (!refreshing) {
            hint.setText(d >= threshold ? "松手刷新" : "下拉刷新");
        }
    }

    private void startRefresh() {
        refreshing = true;
        hint.setText("正在刷新…");
        hint.setAlpha(1f);
        if (content != null) {
            content.animate().translationY(threshold).setDuration(140).start();
        }
        pulled = threshold;
        final OnRefresh l = listener;
        if (l != null) postDelayed(new Runnable() {
            @Override public void run() { l.onRefresh(); }
        }, 80);
    }

    private void settle(int target) {
        if (content != null) {
            content.animate().translationY(target).setDuration(200).start();
        }
        pulled = target;
        hint.animate().alpha(target == 0 ? 0f
                : Math.min(1f, (float) target / threshold))
                .setDuration(200).start();
    }
}
