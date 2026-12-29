package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.view.View;

/**
 * Live-blurred bottom bar — the vertical mirror of {@link FrostHeader}.
 * Whatever scrolls above it is captured, blurred and laid back under the
 * composer; the strip fades out UPWARDS so the list melts into it instead of
 * being cut by a hard edge, and a two-tone hairline marks its upper edge.
 *
 * <p>It must be a sibling of the content it samples, never a descendant:
 * {@code source.draw()} is called from inside {@link #onDraw}.
 */
final class FrostFooter extends View implements SkipDraw {

    /** How far above the bar the blur thins out to nothing. */
    private static final int TAIL_DP = 6;
    /** Capture at 1/4 size: the blur throws the detail away anyway. */
    private static final float DOWNSCALE = 4f;
    /** After any non-scroll change, keep re-sampling this long. */
    private static final long BURST_MS = 1200L;
    /** Shortest gap between two samples (one frame). */
    private static final long MIN_GAP_MS = 16L;

    private final Theme t;
    private final int tailPx;
    private final int blurRadius;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint();
    private final Paint rulePaint = new Paint();
    private final float rulePx;
    private final Matrix bmpMatrix = new Matrix();

    private View source;
    private View[] skipViews;
    private boolean skipping;
    private Bitmap backdrop;
    private BitmapShader bmpShader;
    /** Unblurred copy of the same strip, used as the clear base layer. */
    private Bitmap rawBackdrop;
    private BitmapShader rawShader;
    private int[] pixels;
    private int[] scratch;
    private boolean captured;
    private boolean dirty = true;
    private long lastCapture;
    private long burstUntil;
    private int retries;
    private int barPx;

    FrostFooter(Context c, Theme t, View source) {
        super(c);
        this.t = t;
        this.source = source;
        tailPx = Ui.dp(c, TAIL_DP);
        float density = c.getResources().getDisplayMetrics().density;
        // Strong enough that body text turns into colour, not glyphs.
        blurRadius = Math.max(3, Math.round(4f * density));
        rulePx = Math.max(1f, 1.2f * density);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
    }

    void setSource(View v) {
        source = v;
        refresh();
    }

    void setSkipViews(View... views) {
        skipViews = views;
    }

    @Override
    public void setSkipDraw(boolean skip) {
        skipping = skip;
    }

    @Override
    public boolean isSkipping() {
        return skipping;
    }

    private void setSkipping(boolean skip) {
        if (skipViews == null) return;
        for (int i = 0; i < skipViews.length; i++) {
            View v = skipViews[i];
            if (v instanceof SkipDraw) ((SkipDraw) v).setSkipDraw(skip);
        }
    }

    /** Height of the solid bar itself; the tail above it fades out. */
    void setBarHeight(int px) {
        if (px <= 0 || px == barPx) return;
        barPx = px;
        dirty = true;
        invalidate();
    }

    void refresh() {
        dirty = true;
        lastCapture = 0;
        burstUntil = android.os.SystemClock.uptimeMillis() + BURST_MS;
        invalidate();
    }

    void onContentMoved() {
        dirty = true;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        dirty = true;
    }

    @Override
    public void draw(Canvas canvas) {
        if (skipping) return;
        super.draw(canvas);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = android.os.SystemClock.uptimeMillis();
        if ((dirty || now - lastCapture > 120L) && now - lastCapture >= MIN_GAP_MS) {
            capture(w, h);
            if (captured) {
                lastCapture = now;
                dirty = false;
            }
        }
        if (now < burstUntil) postInvalidateDelayed(60L);

        // Live blur strictly inside the bottom bar (same treatment as the
        // top bar): no mist above the bar and no bottom hairline.
        int solid = barPx > 0 ? Math.min(barPx, h) : h;
        if (solid <= 0) return;
        int top = h - solid;

        if (captured && bmpShader != null && backdrop != null) {
            bmpMatrix.setScale(w / (float) backdrop.getWidth(),
                    solid / (float) backdrop.getHeight());
            bmpShader.setLocalMatrix(bmpMatrix);
            bmpPaint.setShader(bmpShader);
            canvas.drawRect(0, top, w, h, bmpPaint);
            bmpPaint.setShader(null);
        }
        tintPaint.setShader(washGradient(top, h));
        canvas.drawRect(0, top, w, h, tintPaint);
        tintPaint.setShader(null);
    }

    /** Mirrored wash: 0xB8 at the top edge, 0xDC at the bottom edge. */
    private Shader washGradient(int top, int h) {
        int upperA = t.isDark ? 0xB4 : 0xB8;
        int lowerA = t.isDark ? 0xD8 : 0xDC;
        int upper = FrostHeader.withAlpha(FrostHeader.blend(
                t.solidPage, t.accent, t.isDark ? 0.18f : 0.10f), upperA);
        int lower = FrostHeader.withAlpha(FrostHeader.blend(
                t.solidPage, t.primary, t.isDark ? 0.30f : 0.18f), lowerA);
        return new LinearGradient(0f, (float) top, 0f, (float) h,
                new int[] { upper, lower }, null, Shader.TileMode.CLAMP);
    }

    private void capture(int w, int h) {
        captured = false;
        if (source == null) return;
        if (source.getWidth() <= 0 || source.getHeight() <= 0
                || !source.isLaidOut()) {
            retryLater();
            return;
        }
        try {
            int[] myLoc = new int[2];
            int[] srcLoc = new int[2];
            getLocationInWindow(myLoc);
            source.getLocationInWindow(srcLoc);
            float dx = myLoc[0] - srcLoc[0];
            float dy = myLoc[1] - srcLoc[1];

            int bw = Math.max(1, Math.round(w / DOWNSCALE));
            int bh = Math.max(1, Math.round(h / DOWNSCALE));
            if (backdrop == null || backdrop.getWidth() != bw
                    || backdrop.getHeight() != bh) {
                backdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                rawBackdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                pixels = new int[bw * bh];
                scratch = new int[bw * bh];
                bmpShader = null;
                rawShader = null;
            }

            Canvas sc = new Canvas(backdrop);
            sc.scale(1f / DOWNSCALE, 1f / DOWNSCALE);
            sc.translate(-dx, -dy);
            setSkipping(true);
            try {
                source.draw(sc);
            } finally {
                setSkipping(false);
            }
            sc.setBitmap(null);

            backdrop.getPixels(pixels, 0, bw, 0, 0, bw, bh);
            // Keep a crisp copy before blurring: the upper edge of the bar
            // is painted from this, so it meets the body without a seam.
            rawBackdrop.setPixels(pixels, 0, bw, 0, 0, bw, bh);
            if (rawShader == null) {
                rawShader = new BitmapShader(rawBackdrop,
                        Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            blurPass(pixels, scratch, bw, bh, blurRadius);
            blurPass(scratch, pixels, bw, bh, blurRadius);
            backdrop.setPixels(pixels, 0, bw, 0, 0, bw, bh);
            if (!hasInk(pixels)) {
                retryLater();
                return;
            }
            if (bmpShader == null) {
                bmpShader = new BitmapShader(backdrop,
                        Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            captured = true;
            retries = 0;
        } catch (Throwable e) {
            captured = false;
        }
    }

    private static boolean hasInk(int[] px) {
        int step = Math.max(1, px.length / 256);
        for (int i = 0; i < px.length; i += step) {
            if ((px[i] >>> 24) > 8) return true;
        }
        return false;
    }

    private void retryLater() {
        if (retries++ > 40) return;
        postInvalidateDelayed(80L);
    }

    private static void blurPass(int[] src, int[] dst, int w, int h, int r) {
        if (r < 1 || w < 2 || h < 2) {
            System.arraycopy(src, 0, dst, 0, Math.min(src.length, dst.length));
            return;
        }
        int n = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int a = 0, rr = 0, gg = 0, bb = 0;
            for (int i = -r; i <= r; i++) {
                int p = src[row + clamp(i, w)];
                a += p >>> 24;
                rr += (p >> 16) & 0xff;
                gg += (p >> 8) & 0xff;
                bb += p & 0xff;
            }
            for (int x = 0; x < w; x++) {
                dst[row + x] = ((a / n) << 24) | ((rr / n) << 16)
                        | ((gg / n) << 8) | (bb / n);
                int out = src[row + clamp(x - r, w)];
                int in = src[row + clamp(x + r + 1, w)];
                a += (in >>> 24) - (out >>> 24);
                rr += ((in >> 16) & 0xff) - ((out >> 16) & 0xff);
                gg += ((in >> 8) & 0xff) - ((out >> 8) & 0xff);
                bb += (in & 0xff) - (out & 0xff);
            }
        }
        int[] col = new int[h];
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) col[y] = dst[y * w + x];
            int a = 0, rr = 0, gg = 0, bb = 0;
            for (int i = -r; i <= r; i++) {
                int p = col[clamp(i, h)];
                a += p >>> 24;
                rr += (p >> 16) & 0xff;
                gg += (p >> 8) & 0xff;
                bb += p & 0xff;
            }
            for (int y = 0; y < h; y++) {
                dst[y * w + x] = ((a / n) << 24) | ((rr / n) << 16)
                        | ((gg / n) << 8) | (bb / n);
                int out = col[clamp(y - r, h)];
                int in = col[clamp(y + r + 1, h)];
                a += (in >>> 24) - (out >>> 24);
                rr += ((in >> 16) & 0xff) - ((out >> 16) & 0xff);
                gg += ((in >> 8) & 0xff) - ((out >> 8) & 0xff);
                bb += (in & 0xff) - (out & 0xff);
            }
        }
    }

    private static int clamp(int v, int n) {
        return v < 0 ? 0 : (v >= n ? n - 1 : v);
    }

    private static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
