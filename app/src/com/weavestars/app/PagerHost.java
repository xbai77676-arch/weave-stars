package com.weavestars.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;

/**
 * WeChat-style page strip.
 *
 * One gesture moves at most one page: the finger follows the strip, but the
 * travel is hard-clamped to a single page width, so a fast fling can never
 * skip to the last tab. On release the strip snaps to the neighbour when the
 * drag passed 22% of the screen, otherwise it springs back.
 *
 * On the first page a rightward swipe — anywhere on the page, not just the
 * left edge — opens the profile drawer. The edge-only trigger used to fight
 * with the system back gesture, so it is gone.
 */
public class PagerHost extends ViewGroup {

    public interface Callback {
        /** Fires as soon as the highlighted tab changes (while dragging). */
        void onPageSelected(int index);
        /** The strip moved sideways by finger or snap; blur layers must resample. */
        void onPageMoved();
        /** Fires once a page has settled, either by finger or by dock tap. */
        void onPageSettled(int index);
        /**
         * A rightward drag on page 0 begins. Return true when the drawer took
         * over, false if it was already open and the gesture is a no-op.
         */
        boolean onDrawerDragStart();
        /** Finger travel to the right, in px, for a finger-driven open. */
        void onDrawerDrag(float dx);
        /** Released: open = settle fully open, otherwise slide back out. */
        void onDrawerDragEnd(boolean open);
    }

    private static final float SNAP_RATIO = 0.22f;

    private final List<View> pages = new ArrayList<View>();
    private final int slop;
    private Callback cb;

    private int pageWidth;
    private int offset;
    private int settledIndex = 0;
    private int highlight = 0;

    private float downX;
    private float downY;
    private int startOffset;
    private boolean decided;
    private boolean pullDrawer;
    private boolean drawerDragging;
    private int lastWidth;
    private ValueAnimator anim;

    public PagerHost(Context c) {
        super(c);
        slop = Ui.dp(c, 8);
        setClipChildren(true);
    }

    public void setPages(View[] views, Callback callback) {
        cb = callback;
        for (int i = 0; i < views.length; i++) {
            pages.add(views[i]);
            addView(views[i]);
        }
        requestLayout();
    }

    public int current() { return settledIndex; }

    /** Move to a page. Dock taps use smooth = true. */
    public void goTo(int index, boolean smooth) {
        if (pages.isEmpty() || pageWidth <= 0) {
            settledIndex = clamp(index, 0, Math.max(0, pages.size() - 1));
            return;
        }
        final int idx = clamp(index, 0, pages.size() - 1);
        settledIndex = idx;
        if (highlight != idx) {
            highlight = idx;
            if (cb != null) cb.onPageSelected(idx);
        }
        final int target = idx * pageWidth;
        stopAnim();
        if (!smooth) {
            offset = target;
            requestLayout();
            if (cb != null) cb.onPageSettled(idx);
            return;
        }
        anim = ValueAnimator.ofInt(offset, target);
        anim.setDuration(250);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                offset = (Integer) a.getAnimatedValue();
                requestLayout();
                if (cb != null) cb.onPageMoved();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                anim = null;
                offset = target;
                requestLayout();
                if (cb != null) cb.onPageSettled(settledIndex);
            }
        });
        anim.start();
    }

    /**    /** Jump without animation to the already-selected page (rotation etc.). */
    public void align() {
        offset = settledIndex * Math.max(pageWidth, 0);
        requestLayout();
    }

    // ------------------------------------------------------------ dock drag
    // The dock's lens drives the strip directly while it is being dragged, so
    // the pages follow the finger instead of only changing on release.

    private int dockStartOffset;

    public void startDockDrag() {
        stopAnim();
        dockStartOffset = offset;
    }

    /** Finger travel in px on the dock; rightward pulls the previous page in. */
    public void dockDragBy(float dx) {
        applyOffset(dockStartOffset - (int) dx);
    }

    public int dockDragIndex() {
        if (pages.isEmpty()) return 0;
        return clamp(Math.round((float) offset / Math.max(1, pageWidth)),
                0, pages.size() - 1);
    }

    public void endDockDrag() {
        goTo(dockDragIndex(), true);
    }

    private void stopAnim() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    // ------------------------------------------------------------- measuring
    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = MeasureSpec.getSize(hSpec);
        if (w <= 0) w = getResources().getDisplayMetrics().widthPixels;
        pageWidth = w;
        setMeasuredDimension(w, h);
        int cw = MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY);
        int ch = MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(cw, ch);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        int h = b - t;
        if (w > 0) pageWidth = w;
        if (w > 0 && w != lastWidth) {
            // First layout (or a width change): honour the restored tab.
            lastWidth = w;
            offset = clampOffset(settledIndex * w);
        }
        offset = clampOffset(offset);
        for (int i = 0; i < getChildCount(); i++) {
            int left = i * pageWidth - offset;
            getChildAt(i).layout(left, 0, left + pageWidth, h);
        }
    }

    private int maxOffset() {
        return Math.max(0, (pages.size() - 1) * pageWidth);
    }

    private int clampOffset(int v) {
        if (v < 0) return 0;
        int max = maxOffset();
        return v > max ? max : v;
    }

    private void applyOffset(int v) {
        offset = clampOffset(v);
        if (pageWidth > 0) {
            int idx = clamp(Math.round((float) offset / pageWidth),
                    0, Math.max(0, pages.size() - 1));
            if (idx != highlight) {
                highlight = idx;
                if (cb != null) cb.onPageSelected(idx);
            }
        }
        requestLayout();
        // The strip is laid out with child lefts, not scrollX, so the global
        // OnScrollChangedListener never fires for a page swipe. Tell the blur
        // layers directly or the dock keeps the previous tab's backdrop.
        if (cb != null) cb.onPageMoved();
    }

    // ----------------------------------------------------------------- touch
    /** A page that owns the screen (动态's feed) turns paging off entirely. */
    private boolean pagingEnabled = true;

    public void setPagingEnabled(boolean enabled) {
        pagingEnabled = enabled;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            startOffset = offset;
            decided = false;
            pullDrawer = false;
            drawerDragging = false;
            stopAnim();
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && !decided) {
            if (!pagingEnabled) return false;
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                decided = true;
                // Page 0 + rightward = the avatar menu, wherever the finger is.
                pullDrawer = dx > 0 && settledIndex == 0 && offset <= 0;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        // A level-2 page (今日心情 / 空间动态 / 日记详情) owns the screen:
        // its touches must never leak out and flip the tab underneath.
        if (!pagingEnabled) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            startOffset = offset;
            decided = true;
            pullDrawer = false;
            drawerDragging = false;
            stopAnim();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - downX;
            if (pullDrawer) {
                if (!drawerDragging) {
                    drawerDragging = cb != null && cb.onDrawerDragStart();
                    if (!drawerDragging) {
                        // Drawer already open: swallow the rest of the gesture.
                        pullDrawer = false;
                        return true;
                    }
                }
                if (cb != null) cb.onDrawerDrag(dx);
                return true;
            }
            // Clamp the whole gesture to one page: no fling to the last tab.
            int lo = Math.max(0, startOffset - pageWidth);
            int hi = Math.min(maxOffset(), startOffset + pageWidth);
            int target = (int) (startOffset - dx);
            if (target < lo) target = lo;
            if (target > hi) target = hi;
            applyOffset(target);
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (pullDrawer || drawerDragging) {
                pullDrawer = false;
                if (drawerDragging) {
                    drawerDragging = false;
                    float dx = Math.max(0f, ev.getX() - downX);
                    boolean open = action != MotionEvent.ACTION_CANCEL
                            && dx > pageWidth * 0.3f;
                    if (cb != null) cb.onDrawerDragEnd(open);
                }
                return true;
            }
            int moved = offset - startOffset;
            boolean advance = Math.abs(moved) > pageWidth * SNAP_RATIO;
            if (!advance && moved == 0) return true; // plain tap: stay put
            int dir = moved > 0 ? 1 : -1;
            int targetIndex = settledIndex + (advance ? dir : 0);
            goTo(targetIndex, true);
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
