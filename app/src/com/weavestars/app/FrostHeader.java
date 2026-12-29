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
 * Live-blurred top bar backdrop: whatever scrolls underneath is captured,
 * blurred and laid back under the bar, then the bar's colour thins out to
 * nothing over a short tail so the content melts into it instead of being
 * sliced by an edge.
 *
 * <p>Same machinery as {@link LiquidDockGlass} (a quarter-size software
 * capture + two box passes), with two differences: the strip is re-sampled on
 * every frame the content moves — no throttle, because the whole point is
 * that the blur follows the scroll — and the result is faded out downwards
 * instead of being clipped to a pill.
 *
 * <p>It must be a sibling of the content it samples, never a descendant:
 * {@code source.draw()} is called from inside {@link #onDraw}.
 */
final class FrostHeader extends View implements SkipDraw {

    /** How far below the bar the blur thins out to nothing. */
    private static final int TAIL_DP = 20;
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
    /** Crisp lower edge of the bar, so the body never reads as one sheet. */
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

    FrostHeader(Context c, Theme t, View source) {
        super(c);
        this.t = t;
        this.source = source;
        tailPx = Ui.dp(c, TAIL_DP);
        float density = c.getResources().getDisplayMetrics().density;
        // In the small bitmap's pixels. The strip is ~20px tall at 1/4, so a
        // large radius would average it into one flat colour and read as "a
        // dim panel"; two soft passes keep the shapes and kill the text.
        // Strong enough that page text turns into colour, not readable glyphs.
        blurRadius = Math.max(3, Math.round(4f * density));
        rulePx = Math.max(1f, 1.2f * density);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setClickable(false);
        setFocusable(false);
        setWillNotDraw(false);
    }

    /** The content that scrolls under the bar (never this view's parent). */
    void setSource(View v) {
        source = v;
        refresh();
    }

    /** Views that must not paint themselves into a sample (this + the bar). */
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

    /** Park / unpark the views that must stay out of a sample. */
    private void setSkipping(boolean skip) {
        if (skipViews == null) return;
        for (int i = 0; i < skipViews.length; i++) {
            View v = skipViews[i];
            if (v instanceof SkipDraw) ((SkipDraw) v).setSkipDraw(skip);
        }
    }

    /** Height of the bar itself; the tail below it fades out. */
    void setBarHeight(int px) {
        if (px <= 0 || px == barPx) return;
        barPx = px;
        dirty = true;
        invalidate();
    }

    /** Force a fresh sample (tab change, new content, cold start). */
    void refresh() {
        dirty = true;
        lastCapture = 0;
        burstUntil = android.os.SystemClock.uptimeMillis() + BURST_MS;
        invalidate();
    }

    /** The content behind the bar just moved: re-sample on this frame. */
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
        // Sitting out a capture: the content root being sampled contains this
        // very view, and drawing it would feed the blur its own output.
        if (skipping) return;
        super.draw(canvas);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int solid = barPx > 0 ? Math.min(barPx, h) : h;
        if (solid <= 0) return;

        // Live blur strictly inside the top bar (status bar + title area):
        // quarter-size CPU capture + two box passes, refreshed on scroll and
        // content changes. Nothing is drawn below the bar, so the body starts
        // crisp right at the bar's bottom edge — no fog tail, no bottom line.
        long now = android.os.SystemClock.uptimeMillis();
        if ((dirty || now - lastCapture >= MIN_GAP_MS)
                && (dirty || now < burstUntil)) {
            capture(w, solid);
            dirty = false;
            if (captured) lastCapture = now;
        }
        if (now < burstUntil) postInvalidateDelayed(MIN_GAP_MS);

        if (captured && bmpShader != null && backdrop != null) {
            bmpMatrix.setScale(w / (float) backdrop.getWidth(),
                    solid / (float) backdrop.getHeight());
            bmpShader.setLocalMatrix(bmpMatrix);
            tintPaint.setShader(bmpShader);
            canvas.drawRect(0f, 0f, w, solid, tintPaint);
            tintPaint.setShader(null);
        }

        // Milky theme wash: a little denser at the status bar so its icons
        // and the title stay legible, still translucent enough to show the
        // live blur through the bar. Stops cleanly at the bar's bottom edge.
        int aTop = t.isDark ? 0xD8 : 0xDC;
        int aBar = t.isDark ? 0xB4 : 0xB8;
        int top = withAlpha(blend(t.solidPage, t.primary,
                t.isDark ? 0.24f : 0.12f), aTop);
        int bottom = withAlpha(blend(t.solidPage, t.accent,
                t.isDark ? 0.12f : 0.06f), aBar);
        tintPaint.setShader(new LinearGradient(0f, 0f, 0f, solid,
                new int[] { top, bottom }, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, w, solid, tintPaint);
        tintPaint.setShader(null);
    }

    /** Mix two opaque colours; ratio is how much of {@code over} to keep. */
    static int blend(int base, int over, float ratio) {
        int br = (base >> 16) & 0xFF, bg = (base >> 8) & 0xFF, bb = base & 0xFF;
        int or = (over >> 16) & 0xFF, og = (over >> 8) & 0xFF, ob = over & 0xFF;
        int r = Math.round(br + (or - br) * ratio);
        int g = Math.round(bg + (og - bg) * ratio);
        int b = Math.round(bb + (ob - bb) * ratio);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static int withAlpha(int c, int a) {
        return (a << 24) | (c & 0x00FFFFFF);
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
                bmpShader = null;   // still points at the replaced bitmap
                rawShader = null;
            }

            // Software capture: a hardware recording would store references
            // instead of pixels and leave the blur empty.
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
            // Keep a crisp copy before blurring: the lower edge of the bar
            // is painted from this, so it meets the body without a seam.
            rawBackdrop.setPixels(pixels, 0, bw, 0, 0, bw, bh);
            if (rawShader == null) {
                rawShader = new BitmapShader(rawBackdrop,
                        Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            blurPass(pixels, scratch, bw, bh, blurRadius);
            blurPass(scratch, pixels, bw, bh, blurRadius);
            backdrop.setPixels(pixels, 0, bw, 0, 0, bw, bh);
            // A page that painted nothing (still blank at cold start) must not
            // be kept as "the blur": treat it as a miss and try again shortly.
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
            // Never let a bad frame take the bar (or the app) down.
            captured = false;
        }
    }

    /** True once anything opaque has been sampled (not a blank capture). */
    private static boolean hasInk(int[] px) {
        int step = Math.max(1, px.length / 256);
        for (int i = 0; i < px.length; i += step) {
            if ((px[i] >>> 24) > 8) return true;
        }
        return false;
    }

    /** Re-try the capture on a following frame while the page settles. */
    private void retryLater() {
        // Bounded: a page that genuinely never paints must not keep waking the
        // screen's traversal for ever.
        if (retries++ > 40) return;
        postInvalidateDelayed(80L);
    }

    /**
     * One separable box-blur pass, {@code src} into {@code dst}.
     *
     * <p>Sliding window per row then per column: every pixel costs a constant
     * number of adds, so a /4 strip of a few thousand pixels stays far below a
     * frame even at two passes per capture.
     */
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

    /** Same helper Glass uses internally: keep the colour, swap the alpha. */
    private static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
