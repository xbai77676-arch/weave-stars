package com.weavestars.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Original-aspect photo viewer shared by every image preview: double tap or
 * pinch to zoom, drag while zoomed, single tap to close. GestureDetector's
 * onSingleTapConfirmed waits out a double tap, so zooming never closes the
 * preview by accident.
 */
public final class PhotoZoomView extends View {

    public interface OnTap {
        void onSingleTap(float x, float y);
    }

    private Bitmap bmp;
    private final Paint paint = new Paint(
            Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final Matrix base = new Matrix();
    private final GestureDetector tap;
    private final ScaleGestureDetector pinch;
    private float scale = 1f;
    private float lastX, lastY;
    private int activeId = MotionEvent.INVALID_POINTER_ID;
    private ValueAnimator zoomAnim;

    public PhotoZoomView(Activity a, Bitmap bmp, final OnTap onSingleTap) {
        super(a);
        this.bmp = bmp;
        tap = new GestureDetector(a,
                new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (onSingleTap != null) onSingleTap.onSingleTap(e.getX(), e.getY());
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                animateZoomTo(scale > 1.05f ? 1f : 2.5f, e.getX(), e.getY());
                return true;
            }
        });
        pinch = new ScaleGestureDetector(a,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector sd) {
                zoomTo(scale * sd.getScaleFactor(),
                        sd.getFocusX(), sd.getFocusY());
                return true;
            }
        });
    }

    /** Swap the photo (e.g. next image in a feed) and reset to fit. */
    public void setBitmap(Bitmap next) {
        dropZoomAnim();
        bmp = next;
        matrix.set(base);
        scale = 1f;
        activeId = MotionEvent.INVALID_POINTER_ID;
        invalidate();
    }

    public boolean isZoomed() {
        return scale > 1.01f;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        dropZoomAnim();
        base.reset();
        if (w > 0 && h > 0 && bmp != null
                && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            float s = Math.min((float) w / bmp.getWidth(),
                    (float) h / bmp.getHeight());
            base.setScale(s, s);
            base.postTranslate((w - bmp.getWidth() * s) / 2f,
                    (h - bmp.getHeight() * s) / 2f);
        }
        matrix.set(base);
        scale = 1f;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bmp != null) canvas.drawBitmap(bmp, matrix, paint);
    }

    private void zoomTo(float target, float fx, float fy) {
        if (zoomAnim != null) cancelZoomAnim();
        target = Math.max(1f, Math.min(4f, target));
        float factor = target / scale;
        matrix.postScale(factor, factor, fx, fy);
        scale = target;
        if (scale <= 1.01f) matrix.set(base);
        else fixBounds();
        invalidate();
    }

    /** Keep the scaled photo covering the view: no dragging into empty space. */
    private void fixBounds() {
        clampMatrix(matrix);
    }

    private void clampMatrix(Matrix m) {
        if (bmp == null) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float[] v = new float[9];
        m.getValues(v);
        float sx = v[Matrix.MSCALE_X], sy = v[Matrix.MSCALE_Y];
        if (sx <= 0f || sy <= 0f) return;
        float dw = bmp.getWidth() * sx;
        float dh = bmp.getHeight() * sy;
        float minX = dw <= w ? (w - dw) / 2f : w - dw;
        float maxX = dw <= w ? (w - dw) / 2f : 0f;
        float minY = dh <= h ? (h - dh) / 2f : h - dh;
        float maxY = dh <= h ? (h - dh) / 2f : 0f;
        float tx = Math.max(minX, Math.min(maxX, v[Matrix.MTRANS_X]));
        float ty = Math.max(minY, Math.min(maxY, v[Matrix.MTRANS_Y]));
        if (tx != v[Matrix.MTRANS_X] || ty != v[Matrix.MTRANS_Y]) {
            v[Matrix.MTRANS_X] = tx;
            v[Matrix.MTRANS_Y] = ty;
            m.setValues(v);
        }
    }

    /** Double-tap zoom: glide between the current and target matrices. */
    private void animateZoomTo(float target, float fx, float fy) {
        if (zoomAnim != null) cancelZoomAnim();
        final float fromScale = scale;
        final float toScale = Math.max(1f, Math.min(4f, target));
        final Matrix start = new Matrix(matrix);
        final Matrix end = new Matrix(matrix);
        float factor = toScale / fromScale;
        end.postScale(factor, factor, fx, fy);
        clampMatrix(end);
        final float[] a = new float[9], b = new float[9], c = new float[9];
        start.getValues(a);
        end.getValues(b);
        zoomAnim = ValueAnimator.ofFloat(0f, 1f);
        zoomAnim.setDuration(220);
        zoomAnim.setInterpolator(new DecelerateInterpolator());
        zoomAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator anim) {
                float f = anim.getAnimatedFraction();
                for (int i = 0; i < 9; i++) c[i] = a[i] + (b[i] - a[i]) * f;
                matrix.setValues(c);
                scale = fromScale + (toScale - fromScale) * f;
                invalidate();
            }
        });
        zoomAnim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (zoomAnim == animation) {
                    zoomAnim = null;
                    scale = toScale;
                    matrix.set(end);
                    fixBounds();
                    invalidate();
                }
            }
        });
        zoomAnim.start();
    }

    private void cancelZoomAnim() {
        if (zoomAnim == null) return;
        ValueAnimator a = zoomAnim;
        zoomAnim = null;
        a.cancel();
        syncScale();
    }

    private void dropZoomAnim() {
        if (zoomAnim != null) {
            ValueAnimator a = zoomAnim;
            zoomAnim = null;
            a.cancel();
        }
    }

    /** Recover the zoom level from the live matrix after an interrupted glide. */
    private void syncScale() {
        if (bmp == null) { scale = 1f; return; }
        float[] v = new float[9];
        matrix.getValues(v);
        float[] bs = new float[9];
        base.getValues(bs);
        float bsx = bs[Matrix.MSCALE_X];
        scale = bsx > 0f ? Math.max(1f, v[Matrix.MSCALE_X] / bsx) : 1f;
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if ((action == MotionEvent.ACTION_DOWN
                || action == MotionEvent.ACTION_POINTER_DOWN) && zoomAnim != null) {
            cancelZoomAnim();
        }
        pinch.onTouchEvent(ev);
        if (action == MotionEvent.ACTION_POINTER_UP) {
            // A finger left the screen: anchor the drag to a survivor so
            // the photo never jumps to the touched corner.
            int upIdx = ev.getActionIndex();
            int newIdx = upIdx == 0 ? 1 : 0;
            if (newIdx < ev.getPointerCount()) {
                activeId = ev.getPointerId(newIdx);
                lastX = ev.getX(newIdx);
                lastY = ev.getY(newIdx);
            } else {
                activeId = MotionEvent.INVALID_POINTER_ID;
            }
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            activeId = MotionEvent.INVALID_POINTER_ID;
        }
        if (pinch.isInProgress()) return true;
        if (tap.onTouchEvent(ev)) return true;
        if (action == MotionEvent.ACTION_DOWN) {
            activeId = ev.getPointerId(0);
            lastX = ev.getX(0);
            lastY = ev.getY(0);
        } else if (action == MotionEvent.ACTION_MOVE && scale > 1.01f
                && activeId != MotionEvent.INVALID_POINTER_ID) {
            int idx = ev.findPointerIndex(activeId);
            if (idx >= 0) {
                float x = ev.getX(idx), y = ev.getY(idx);
                matrix.postTranslate(x - lastX, y - lastY);
                lastX = x;
                lastY = y;
                fixBounds();
                invalidate();
            }
        }
        return true;
    }
}
