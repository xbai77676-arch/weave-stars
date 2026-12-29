package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;

/**
 * Frosted-glass dock: whatever scrolls under the bar is captured into a small
 * bitmap, box-blurred on the CPU and stretched back to full size, then a
 * translucent tint plate with a 1dp light rim is laid over it.
 *
 * <p>This replaces the AGSL port on purpose. That version compiled fine, logged
 * no error, and still drew nothing: the offscreen {@code RenderNode} recording
 * came back empty, so the bar was effectively transparent and sharp text showed
 * straight through it. A CPU blur on a quarter-size bitmap costs well under a
 * millisecond, cannot fail silently, and runs on every API level the app still
 * supports — the old path needed 33 for the shader and 31 for the effect.
 */
final class LiquidDockGlass extends Drawable {

    /** How often the page under the bar is re-sampled while it moves. */
    private static final long CAPTURE_MS = 90L;
    /** Rim tones: a theme-tinted outline on light pages, a bright edge on dark. */
    private static final int RIM_LIGHT_ALPHA = 0xC0;
    private static final int RIM_DARK = 0xB8FFFFFF;
    /**
     * After any movement (cold start, tab change, scroll) keep re-sampling for
     * this long. One single sample is not enough: the page is often still
     * laying out or animating at that instant, and nothing else wakes the dock
     * afterwards, so the bar would keep that half-drawn frame for ever.
     */
    private static final long BURST_MS = 1200L;
    /** Capture at 1/4 size: the blur throws the detail away anyway. */
    private static final float DOWNSCALE = 4f;
    /** Alpha of the fallback plate when nothing has been sampled yet. */
    private static final int PLATE_ALPHA = 0xFF;

    private View source;
    private final View anchor;
    private final Drawable plate;
    private View[] skipViews;
    private final Theme theme;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint washPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bloomPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkVeilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int shaderW = -1;
    private int shaderH = -1;
    private final android.graphics.Matrix bmpMatrix = new android.graphics.Matrix();

    private Bitmap backdrop;
    private BitmapShader bmpShader;
    private int[] pixels;
    private int[] scratch;
    private boolean captured;
    private boolean dirty = true;
    /** Hold the last clean frame while an overlay (the drawer) animates over
     *  the page. Re-capturing then samples the fade-in scrim and the dock shows
     *  a dark patch that crawls along with the sliding panel. */
    private boolean frozen;
    private long lastCapture;
    private long burstUntil;
    /** Return-from-level-2 window during which no stale page may be sampled. */
    private long holdUntil;
    private int retries;
    private final int blurRadius;
    private final float cornerPx;
    private final float strokePx;
    private final int rimColor;

    LiquidDockGlass(Context c, Theme t, View content, View dock, View selectedPill) {
        source = content;
        anchor = dock;
        // Plain plate: theme wash, 1dp light rim and the two out-of-focus
        // blooms. It is the same glass the rest of the app uses, only lighter
        // so the live blur underneath is what the eye reads.
        theme = t;
        plate = Glass.liquid(c, t, Ui.dp(c, 22));
        // Strip the plate's own strokes: both the fallback and the live blur
        // must carry the same themed rim, or returning from a level-2 page
        // swaps a white hairline for the themed one in a single frame.
        clearStrokes(plate);
        float density = c.getResources().getDisplayMetrics().density;
        cornerPx = Ui.dp(c, 22);
        strokePx = 1.4f * density;
        rimColor = t.isDark ? RIM_DARK
                : (Glass.mix(t.primary, 0xFF3C5266, 0.45f) | (RIM_LIGHT_ALPHA << 24));
        darkVeilPaint.setColor(0xC8141C28);
        darkVeilPaint.setStyle(Paint.Style.FILL);
        rimPaint.setStyle(Paint.Style.STROKE);
        // Blur radius in the small bitmap's pixels. The capture is only ~40px
        // tall, so a big radius here averages the whole strip into one flat
        // colour — which reads as "just a dim panel", not frosted glass. Two
        // soft passes keep the shapes while killing the text.
        blurRadius = Math.max(2, Math.round(2f * density));
    }

    /**
     * What the blur samples. This must be the whole content root — wallpaper
     * layer included — not just the page container: the screen is the sum of
     * both, and sampling only the page made the bar show a page background
     * where the real screen shows the wallpaper.
     */
    void setSource(View v) {
        source = v;
        refresh();
    }

    /** Views that must not paint themselves into a sample (the dock itself). */
    void setSkipViews(View... views) {
        skipViews = views;
    }

    /**
     * Freeze the blur on the last clean frame. Call this BEFORE an overlay
     * starts fading over the page (drawer opening/closing): any capture during
     * that window would sample the dark scrim instead of the page underneath.
     */
    void freeze() {
        frozen = true;
    }

    /** Resume live capture once the overlay is gone. */
    void unfreeze() {
        frozen = false;
        refresh();
    }

    /**
     * Show the plain plate and suppress sampling for {@code ms}. Returning
     * from a level-2 page used to sample while that page was still fading out,
     * leaving its backdrop on the dock until a later refresh replaced it.
     */
    void hold(long ms) {
        captured = false;
        dirty = true;
        lastCapture = 0;
        burstUntil = 0;
        holdUntil = android.os.SystemClock.uptimeMillis() + Math.max(0, ms);
        invalidateSelf();
        if (anchor != null) anchor.invalidate();
    }

    /** Force a fresh capture of the page behind the dock. */
    void refresh() {
        if (frozen) return;   // an overlay owns the screen right now
        if (android.os.SystemClock.uptimeMillis() < holdUntil) {
            dirty = true;
            return;
        }
        dirty = true;
        // Drop the throttle window too: "dirty" alone can be consumed by a draw
        // that happens before the page has finished moving, and the bar would
        // then keep that half-way frame forever.
        lastCapture = 0;
        burstUntil = android.os.SystemClock.uptimeMillis() + BURST_MS;
        // Sample right here instead of waiting for the next draw: this is the
        // moment the caller knows the page has landed, and a draw may not come
        // along for a while on a still screen.
        captureNow();
        if (anchor != null) {
            // Posted, not immediate: this is called from an animator end, where
            // an inline invalidate can land inside the traversal already in
            // flight and get dropped.
            anchor.postInvalidate();
        } else {
            invalidateSelf();
        }
    }

    /** The page behind the bar just moved (scroll): start a sampling burst. */
    void onContentMoved() {
        dirty = true;
        burstUntil = android.os.SystemClock.uptimeMillis() + BURST_MS;
        captureNow();
        invalidateSelf();
    }

    /**
     * Throw the current sample away and show the plain plate until the next
     * successful one. Used when the dock is coming back from hidden: the bit
     * map it holds was taken while a level-2 page owned that area, and there
     * is nothing valid to re-sample until the fade-in has finished.
     */
    void resetCapture() {
        captured = false;
        dirty = true;
        lastCapture = 0;
        burstUntil = 0;
        holdUntil = 0;
        invalidateSelf();
        if (anchor != null) anchor.invalidate();
    }

    /** Sample the page behind the bar if it is laid out and due a refresh. */
    private void captureNow() {
        if (frozen || anchor == null) return;
        if (android.os.SystemClock.uptimeMillis() < holdUntil) return;
        // A hidden (or half-faded) dock must never sample. While a level-2
        // page owns the screen the dock is GONE/alpha 0 and the area behind it
        // belongs to that page — sampling it stored the level-2 background
        // (the orange moments detail) and the bar came back wearing it.
        if (!anchorLive()) {
            dirty = true;
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (lastCapture != 0 && now - lastCapture < CAPTURE_MS) return;
        int w = anchor.getWidth();
        int h = anchor.getHeight();
        if (w <= 0 || h <= 0) return;   // capture() will retry once laid out
        capture(w, h);
        if (captured) lastCapture = now;
    }

    /** True only when the dock is fully on screen and worth sampling for. */
    private boolean anchorLive() {
        return anchor.getVisibility() == View.VISIBLE
                && anchor.getWindowVisibility() == View.VISIBLE
                && anchor.getAlpha() > 0.99f;
    }

    /** Park / unpark the views that must stay out of a sample. */
    private void setSkipping(boolean skip) {
        if (skipViews == null) return;
        for (int i = 0; i < skipViews.length; i++) {
            View v = skipViews[i];
            if (v instanceof SkipDraw) ((SkipDraw) v).setSkipDraw(skip);
        }
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;

        long now = android.os.SystemClock.uptimeMillis();
        // Same rule as captureNow(): a dock that is fading in or out is not
        // sitting on the page it will finally rest on, so its backdrop must not
        // be refreshed from whatever is there right now.
        if (!frozen && now >= holdUntil && anchorLive()
                && (dirty || now - lastCapture > CAPTURE_MS)) {
            capture(b.width(), b.height());
            // Only a successful sample closes the window. Marking the time on a
            // miss would let the 90ms throttle swallow the retry it just
            // scheduled, and the bar would sit unblurred until the next tab.
            if (captured) {
                lastCapture = now;
                dirty = false;
            }
        }
        // Keep the burst alive: sample again shortly, so a page that was still
        // drawing on the first attempt ends up blurring the real content.
        if (anchor != null && now >= holdUntil && anchorLive() && now < burstUntil) {
            anchor.postInvalidateDelayed(CAPTURE_MS);
        }

        canvas.save();
        canvas.translate(b.left, b.top);
        if (captured && bmpShader != null && backdrop != null) {
            // Blur through a shader on a rounded rect, not a plain bitmap:
            // a stretched bitmap is rectangular and its corners poked out of
            // the pill as a faint square haze.
            bmpMatrix.setScale(b.width() / (float) backdrop.getWidth(),
                    b.height() / (float) backdrop.getHeight());
            bmpShader.setLocalMatrix(bmpMatrix);
            bmpPaint.setShader(bmpShader);
            canvas.drawRoundRect(0f, 0f, b.width(), b.height(),
                    cornerPx, cornerPx, bmpPaint);
            bmpPaint.setShader(null);
        }
        int w = b.width();
        int h = b.height();
        if (captured) {
            // On a bright wallpaper the live blur would shine through the
            // dock and swallow its light icons and labels in night mode.
            if (theme.isDark) {
                canvas.drawRoundRect(0f, 0f, w, h, cornerPx, cornerPx,
                        darkVeilPaint);
            }
            // The blurred backdrop IS the surface. A light theme-tinted liquid
            // wash (primary -> accent gradient, two soft blooms, top sheen)
            // gives it the same liquid-glass language as every other card
            // while keeping the sampled blur visible underneath.
            ensureLiquidShaders(w, h);
            canvas.drawRoundRect(0f, 0f, w, h, cornerPx, cornerPx, washPaint);
            canvas.drawRoundRect(0f, 0f, w, h, cornerPx, cornerPx, bloomPaint);
            canvas.drawRoundRect(0f, 0f, w, h, cornerPx, cornerPx, sheenPaint);
        } else {
            // Nothing sampled yet (first frame, page still laying out): fall
            // back to the theme plate so the bar is never a washed-out hole.
            plate.setBounds(0, 0, w, h);
            plate.setAlpha(PLATE_ALPHA);
            plate.draw(canvas);
            plate.setAlpha(255);
        }
        // One themed rim in both states: no colour or width jump on return.
        rimPaint.setColor(rimColor);
        rimPaint.setStrokeWidth(strokePx);
        float in = strokePx * 0.5f;
        canvas.drawRoundRect(in, in, w - in, h - in, cornerPx, cornerPx, rimPaint);
        canvas.restore();
    }

    private void ensureLiquidShaders(int w, int h) {
        if (w == shaderW && h == shaderH && washPaint.getShader() != null) return;
        shaderW = w;
        shaderH = h;
        int top = Ui.withAlpha(Glass.mix(theme.primary, 0xFFFFFFFF,
                theme.isDark ? 0.65f : 0.72f), theme.isDark ? 0x34 : 0x2A);
        int bot = Ui.withAlpha(Glass.mix(theme.accent, 0xFFFFFFFF,
                theme.isDark ? 0.60f : 0.64f), theme.isDark ? 0x2A : 0x20);
        washPaint.setShader(new LinearGradient(0f, 0f, w, (float) h,
                top, bot, Shader.TileMode.CLAMP));
        bloomPaint.setShader(new RadialGradient(w * 0.10f, h * 0.08f,
                Math.max(w, h) * 0.72f,
                Ui.withAlpha(theme.accent, theme.isDark ? 0x26 : 0x1E),
                0x00FFFFFF, Shader.TileMode.CLAMP));
        sheenPaint.setShader(new LinearGradient(0f, 0f, 0f, h * 0.58f,
                theme.isDark ? 0x26FFFFFF : 0x4AFFFFFF,
                0x00FFFFFF, Shader.TileMode.CLAMP));
    }

    private static void clearStrokes(Drawable d) {
        if (d instanceof LayerDrawable) {
            LayerDrawable ld = (LayerDrawable) d;
            for (int i = 0; i < ld.getNumberOfLayers(); i++) {
                clearStrokes(ld.getDrawable(i));
            }
        } else if (d instanceof GradientDrawable) {
            ((GradientDrawable) d).setStroke(0, Color.TRANSPARENT);
        }
    }

    private void capture(int w, int h) {
        // Read before it is cleared: the log below used to sample it after the
        // reset and so printed on every single capture.
        final boolean wasCaptured = captured;
        captured = false;
        if (source == null || anchor == null) return;
        // On a cold start the dock can be laid out a frame before the page it
        // sits on: sampling then yields a blank bitmap, and with nothing else
        // invalidating the bar it stayed blur-free until the next tab switch.
        if (source.getWidth() <= 0 || source.getHeight() <= 0
                || !source.isLaidOut()) {
            retryLater();
            return;
        }
        try {
            int[] dockLoc = new int[2];
            int[] srcLoc = new int[2];
            anchor.getLocationInWindow(dockLoc);
            source.getLocationInWindow(srcLoc);
            float dx = dockLoc[0] - srcLoc[0];
            float dy = dockLoc[1] - srcLoc[1];

            int bw = Math.max(1, Math.round(w / DOWNSCALE));
            int bh = Math.max(1, Math.round(h / DOWNSCALE));
            if (backdrop == null || backdrop.getWidth() != bw
                    || backdrop.getHeight() != bh) {
                backdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                pixels = new int[bw * bh];
                scratch = new int[bw * bh];
                // The old shader still points at the replaced bitmap.
                bmpShader = null;
            }

            // Software capture: the page is redrawn into a bitmap small enough
            // that the extra rasterisation is cheap. A hardware recording would
            // store references instead of pixels and leave the blur empty.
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
            if (!wasCaptured) {
                android.util.Log.i("LiquidDockGlass",
                        "blur live " + bw + "x" + bh);
            }
        } catch (Throwable e) {
            // Never let a bad frame take the dock (or the app) down.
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
        // Bounded: a page that genuinely never paints must not keep the dock
        // waking the screen's traversal for ever.
        if (retries++ > 40) return;
        if (anchor != null) anchor.postInvalidateDelayed(80);
    }

    /**
     * One separable box-blur pass, {@code src} into {@code dst}.
     *
     * <p>Sliding window per row then per column: every pixel costs a constant
     * number of adds, so a /4 dock bitmap (a few thousand pixels) stays far
     * below a frame even at two passes per capture.
     */
    private static void blurPass(int[] src, int[] dst, int w, int h, int r) {
        if (r < 1 || w < 2 || h < 2) {
            System.arraycopy(src, 0, dst, 0, Math.min(src.length, dst.length));
            return;
        }
        int n = 2 * r + 1;
        // Horizontal.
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
        // Vertical, reading the horizontally blurred row buffer.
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

    @Override
    public void setAlpha(int alpha) {
        plate.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        plate.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
