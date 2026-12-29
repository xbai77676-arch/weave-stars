package com.weavestars.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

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
                zoomTo(scale > 1.05f ? 1f : 2.5f, e.getX(), e.getY());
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
        bmp = next;
        matrix.set(base);
        scale = 1f;
        invalidate();
    }

    public boolean isZoomed() {
        return scale > 1.01f;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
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
        target = Math.max(1f, Math.min(4f, target));
        float factor = target / scale;
        matrix.postScale(factor, factor, fx, fy);
        scale = target;
        if (scale <= 1.01f) matrix.set(base);
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        pinch.onTouchEvent(ev);
        if (pinch.isInProgress()) return true;
        if (tap.onTouchEvent(ev)) return true;
        if (scale > 1.01f) {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                lastX = ev.getX();
                lastY = ev.getY();
            } else if (ev.getAction() == MotionEvent.ACTION_MOVE) {
                matrix.postTranslate(ev.getX() - lastX, ev.getY() - lastY);
                lastX = ev.getX();
                lastY = ev.getY();
                invalidate();
            }
        }
        return true;
    }
}
