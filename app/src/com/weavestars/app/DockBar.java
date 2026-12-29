package com.weavestars.app;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

/**
 * The floating dock. Taps belong to the tabs; a horizontal drag anywhere on the
 * bar drives the page strip — the pages follow the finger, and letting go
 * settles on the tab the bubble was dropped nearest to.
 *
 * <p>The gesture is decided in {@link #dispatchTouchEvent} rather than in
 * {@code onInterceptTouchEvent}. Intercepting only works when a child actually
 * consumed the DOWN: the tabs are clickable so they do, but the bubble and the
 * padding around it are not, and there the event goes straight to this view's
 * {@code onTouchEvent} — where the old implementation never flipped its
 * "horizontal" flag, so dragging the bubble did nothing at all. Taking the
 * decision at dispatch time makes both paths identical.
 */
public class DockBar extends FrameLayout implements SkipDraw {

    public interface OnDrag {
        void onDragStart();
        /** Finger travel in px since the press (negative = dragged left). */
        void onDrag(float dx);
        void onDragEnd(float dx);
    }

    /**
     * Raw press stream, independent of the drag decision. The lens that lives
     * inside the bar hangs off this: it is only shown once the finger has
     * rested for a moment, so a plain tap still reads as a tap.
     */
    public interface OnPress {
        void onPressStart(float x);
        void onPressMove(float x);
        /** {@code cancelled} is true for ACTION_CANCEL or a drag. */
        void onPressEnd(float x, boolean cancelled);
    }

    private OnPress press;
    private boolean skipping;

    private final int slop;
    private float downX;
    private float downY;
    private boolean dragging;
    private OnDrag cb;

    public DockBar(Context c) {
        super(c);
        // Shorter than the page swipe's slop: the bar is small, and a drag
        // here is deliberate long before it would be on a full page.
        slop = Ui.dp(c, 6);
    }

    public void setOnDrag(OnDrag listener) {
        cb = listener;
    }

    public void setOnPress(OnPress listener) {
        press = listener;
    }

    private View tapTarget;

    /**
     * Where taps go instead of the normal child dispatch.
     *
     * <p>The glass lens is a child that sits on top of the tabs and the library
     * always claims every touch it is offered. Handing taps straight to the tab
     * row means the lens can never eat a click — not even if it is left on
     * screen by a cancelled animation.
     */
    public void setTapTarget(View target) {
        tapTarget = target;
    }

    private boolean dispatchToTarget(MotionEvent ev) {
        MotionEvent copy = MotionEvent.obtain(ev);
        copy.offsetLocation(-tapTarget.getLeft(), -tapTarget.getTop());
        boolean handled = tapTarget.dispatchTouchEvent(copy);
        copy.recycle();
        return handled;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            dragging = false;
            if (press != null) press.onPressStart(downX);
            // Nothing is decided yet: the row takes the down so a plain tap
            // still clicks its tab.
            return tapTarget != null ? dispatchToTarget(ev)
                    : super.dispatchTouchEvent(ev);
        }

        if (!dragging) {
            if (action == MotionEvent.ACTION_MOVE) {
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.25f) {
                    dragging = true;
                    // Whatever the dock sits in must not take this over, and
                    // the tab that was pressed must not fire its click.
                    requestParentDisallow(true);
                    MotionEvent cancel = MotionEvent.obtain(ev);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    if (tapTarget != null) {
                        dispatchToTarget(cancel);
                    } else {
                        super.dispatchTouchEvent(cancel);
                    }
                    cancel.recycle();
                    // The press does NOT end here: dragging keeps the lens
                    // alive and following the finger until the finger lifts.
                    if (cb != null) {
                        cb.onDragStart();
                        cb.onDrag(dx);
                    }
                    // This very move already has to place the lens, or it
                    // stays stuck on the tab where the finger went down.
                    if (press != null) press.onPressMove(ev.getX());
                    return true;
                }
                if (press != null) press.onPressMove(ev.getX());
            }
            // A tap never becomes a drag, so its UP has to close the press
            // here — otherwise the lens stays up for ever after a plain click.
            if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                if (press != null) {
                    press.onPressEnd(ev.getX(),
                            action == MotionEvent.ACTION_CANCEL);
                }
            }
            return tapTarget != null ? dispatchToTarget(ev)
                    : super.dispatchTouchEvent(ev);
        }

        if (action == MotionEvent.ACTION_MOVE) {
            if (press != null) press.onPressMove(ev.getX());
            if (cb != null) cb.onDrag(ev.getX() - downX);
            return true;
        }
        if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            float dx = ev.getX() - downX;
            boolean cancelled = action == MotionEvent.ACTION_CANCEL;
            dragging = false;
            requestParentDisallow(false);
            if (press != null) press.onPressEnd(ev.getX(), cancelled);
            if (cb != null) cb.onDragEnd(cancelled ? 0f : dx);
            return true;
        }
        return true;
    }

    private void requestParentDisallow(boolean disallow) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(disallow);
        }
    }

    /**
     * Claim the down even when it lands on the padding or the bubble rather
     * than on a tab. Without this the bar would report "not mine" and the
     * parent would stop sending it the MOVE that starts the drag.
     */
    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        return true;
    }

    // ---- blur capture -----------------------------------------------------
    // The glass backdrop samples the content root, and this bar is one of its
    // children: sitting out that one draw keeps the blur from sampling itself.

    @Override
    public void setSkipDraw(boolean skip) {
        skipping = skip;
    }

    @Override
    public boolean isSkipping() {
        return skipping;
    }

    @Override
    public void draw(android.graphics.Canvas canvas) {
        if (skipping) return;
        super.draw(canvas);
    }
}
