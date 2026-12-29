package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;

/**
 * A circular avatar with a decorative frame around it.
 *
 * <p>One frame is drawn in code (no image assets): a sweep gradient ring.
 * Any extra frames the owner drops into {@code assets/frames/}
 * are picked up automatically and drawn over the same circle, so new designs
 * need no code change — only a correctly sized transparent PNG.
 */
final class FramedAvatar extends View {

    /** Drawn in code. */
    static final int GRADIENT = 2;
    /** Asset frames are this plus their index in {@code assets/frames}. */
    static final int ASSET_BASE = 10;

    private final Bitmap photo;
    private final String glyph;
    private final int bg;
    private final int style;
    private final Theme theme;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final RectF dst = new RectF();
    /** Radius of the frame's clear centre, in view pixels. */
    private final float holePx;

    /** Measured once per frame style; the UI thread is the only caller. */
    private static final android.util.SparseArray<Float> HOLES =
            new android.util.SparseArray<Float>();

    private Bitmap png;

    FramedAvatar(Context c, Theme t, int px, Bitmap photo, String glyph,
                 int bgColor, int style) {
        super(c);
        this.photo = photo;
        this.glyph = glyph == null || glyph.length() == 0 ? "星" : glyph;
        this.bg = bgColor;
        this.style = style;
        this.theme = t;
        setLayoutParams(new LinearLayout.LayoutParams(px, px));
        glyphPaint.setTextAlign(Paint.Align.CENTER);
        glyphPaint.setColor(Color.WHITE);
        glyphPaint.setTypeface(Typeface.DEFAULT_BOLD);
        if (style >= ASSET_BASE) png = assetFrame(c, style - ASSET_BASE);
        // The photo is fitted to the hole, not to the whole decorated square:
        // that way the face a person picked is what shows inside the ring.
        float frac = style == GRADIENT ? 0.89f : holeFraction(style, png);
        holePx = px * 0.5f * frac;
        glyphPaint.setTextSize(holePx * 0.72f);
    }

    /**
     * Scan out from the centre in 32 directions and take the 60th percentile
     * of the first opaque pixel. A single flower or gem dipping into the hole
     * must not shrink the photo; a genuinely thick ring still does.
     */
    private static float holeFraction(int style, Bitmap png) {
        Float cached = HOLES.get(style);
        if (cached != null) return cached.floatValue();
        float frac = 0.70f;
        if (png != null && !png.isRecycled()) {
            int w = png.getWidth(), h = png.getHeight();
            int cx = w / 2, cy = h / 2;
            int max = Math.min(cx, cy);
            if (max > 0) {
                int[] hits = new int[32];
                for (int k = 0; k < 32; k++) {
                    double angle = Math.PI * 2.0 * k / 32.0;
                    int d = max;
                    for (int r = 0; r < max; r++) {
                        int x = cx + (int) Math.round(r * Math.cos(angle));
                        int y = cy + (int) Math.round(r * Math.sin(angle));
                        if (x < 0 || y < 0 || x >= w || y >= h) break;
                        if (Color.alpha(png.getPixel(x, y)) >= 200) {
                            d = r;
                            break;
                        }
                    }
                    hits[k] = d;
                }
                java.util.Arrays.sort(hits);
                frac = hits[19] / (float) max;
            }
        }
        frac = Math.max(0.48f, Math.min(0.82f, frac));
        HOLES.put(style, Float.valueOf(frac));
        return frac;
    }


    /** Frames available besides the two built-in ones. */
    static String[] assetFrames(Context c) {
        try {
            String[] list = c.getAssets().list("frames");
            if (list == null) return new String[0];
            // Only real images, sorted. A stray scratch file in this folder
            // used to show up as an empty swatch that could not be selected.
            java.util.List<String> keep = new java.util.ArrayList<String>();
            for (String n : list) {
                String low = n.toLowerCase(java.util.Locale.US);
                if (low.endsWith(".png") || low.endsWith(".webp")
                        || low.endsWith(".jpg")) {
                    keep.add(n);
                }
            }
            java.util.Collections.sort(keep);
            return keep.toArray(new String[0]);
        } catch (Exception e) {
            return new String[0];
        }
    }

    private static Bitmap assetFrame(Context c, int index) {
        String[] files = assetFrames(c);
        if (index < 0 || index >= files.length) return null;
        try {
            return BitmapFactory.decodeStream(c.getAssets().open("frames/" + files[index]));
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        float radius = Math.min(w, h) / 2f;

        if (photo != null && !photo.isRecycled()) {
            // 2 px of overlap hides the anti-aliased seam at the rim; the
            // frame is painted afterwards and covers that overlap anyway.
            float d = holePx * 2f + 2f;
            dst.set(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f);
            canvas.drawBitmap(photo, null, dst, paint);
        } else {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(bg == 0 ? theme.primary : bg);
            canvas.drawCircle(cx, cy, holePx, paint);
            Paint.FontMetrics fm = glyphPaint.getFontMetrics();
            float baseline = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(glyph, cx, baseline, glyphPaint);
        }

        if (style == GRADIENT) {
            float ring = Math.max(2f, radius * 0.11f);
            drawGradientRing(canvas, cx, cy, radius - ring / 2f, ring);
        } else if (png != null && !png.isRecycled()) {
            oval.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawBitmap(png, null, oval, paint);
        }
    }

    private void drawGradientRing(Canvas canvas, float cx, float cy,
                                  float radius, float ring) {
        SweepGradient sweep = new SweepGradient(cx, cy,
                new int[]{Ui.withAlpha(theme.primary, 0xFF),
                        Ui.withAlpha(theme.accent, 0xFF),
                        Ui.withAlpha(theme.primary, 0xFF)},
                new float[]{0f, 0.5f, 1f});
        paint.setShader(sweep);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ring);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setShader(null);
    }
}
