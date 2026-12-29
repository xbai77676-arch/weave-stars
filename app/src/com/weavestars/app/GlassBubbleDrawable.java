package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;

/**
 * Blue-violet liquid-glass bubble, drawn entirely on Canvas.
 *
 * The body, rim, gloss and shade are recomputed only when the bounds or the
 * theme change; draw() itself only walks cached paints, paths and gradients.
 * No corner stickers (bow / stars) are drawn: the commercial build keeps the
 * clean glass body and reserves no extra space for decorations.
 */
public final class GlassBubbleDrawable extends Drawable {

    private final Context c;
    private BubbleTheme theme;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gloss = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spot = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF box = new RectF();
    private final RectF inner = new RectF();
    private final Path shape = new Path();
    private final Path innerShape = new Path();
    private final Path glossPath = new Path();
    private final Rect padding = new Rect();

    private LinearGradient bodyGradient, shadeGradient;
    private RadialGradient spotGradient;
    private float[] radii;
    private boolean dirty = true;
    private int alpha = 255;

    public GlassBubbleDrawable(Context c, BubbleTheme theme) {
        this.c = c;
        setTheme(theme);
        rim.setStyle(Paint.Style.STROKE);
        innerRim.setStyle(Paint.Style.STROKE);
        glow.setStyle(Paint.Style.STROKE);
        shade.setStyle(Paint.Style.FILL);
        gloss.setStyle(Paint.Style.FILL);
        spot.setStyle(Paint.Style.FILL);
    }

    public void setTheme(BubbleTheme t) {
        if (t == null) return;
        theme = t;
        dirty = true;
        invalidateSelf();
    }

    public BubbleTheme theme() { return theme; }

    /** Keeps the side (mine / hers) and swaps only the day-night palette. */
    public void setDarkMode(boolean dark) {
        setTheme(BubbleTheme.of(dark, theme == null ? false : theme.mine));
    }

    /** Optional outline override, used by the outfit preview. */
    public void setCornerRadii(float[] r) {
        radii = r == null || r.length != 8 ? null : r.clone();
        dirty = true;
        invalidateSelf();
    }

    private float px(float dp) {
        return dp * c.getResources().getDisplayMetrics().density;
    }

    private void rebuild() {
        if (!dirty) return;
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        float outer = px(theme.strokeDp);
        float halo = px(theme.glowDp + theme.shadowDp);
        float pad = outer + halo;
        box.set(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad);
        inner.set(box.left + outer, box.top + outer,
                box.right - outer, box.bottom - outer);

        if (radii == null) {
            float r = px(theme.radiusDp);
            radii = new float[] { r, r, r, r, r, r, r, r };
        }
        shape.reset();
        shape.addRoundRect(box, radii, Path.Direction.CW);
        innerShape.reset();
        innerShape.addRoundRect(inner, radii, Path.Direction.CW);

        bodyGradient = new LinearGradient(box.left, box.top,
                box.right, box.bottom, theme.bodyTop, theme.bodyBottom,
                Shader.TileMode.CLAMP);
        shadeGradient = new LinearGradient(0, box.bottom - box.height() * 0.42f,
                0, box.bottom, Color.TRANSPARENT,
                Ui.withAlpha(theme.shadowColor,
                        (int) (255 * theme.shadowAlpha)),
                Shader.TileMode.CLAMP);
        float sr = Math.max(box.width(), box.height()) * 0.46f;
        spotGradient = new RadialGradient(box.left + sr * 0.42f,
                box.top + sr * 0.16f, sr,
                Ui.withAlpha(theme.innerHighlight,
                        (int) (255 * theme.spotAlpha)),
                Color.TRANSPARENT, Shader.TileMode.CLAMP);

        // Only the outer stroke + glow halo is reserved; no corner art.
        int p = (int) pad;
        padding.set(p, p, p, p);
        dirty = false;
    }

    @Override public void draw(Canvas canvas) {
        rebuild();
        if (box.width() <= 0) return;
        int save = canvas.save();

        // Bottom shade and soft local light stay inside the bounds, so the
        // message row is never measured larger because of an effect.
        canvas.save();
        canvas.clipPath(shape);
        shade.setShader(shadeGradient);
        canvas.drawRect(box, shade);
        spot.setShader(spotGradient);
        canvas.drawRect(box, spot);
        glossPath.reset();
        glossPath.moveTo(box.left, box.top + box.height() * 0.44f);
        glossPath.quadTo(box.left + box.width() * 0.12f, box.top,
                box.left + box.width() * 0.56f, box.top);
        glossPath.quadTo(box.left + box.width() * 0.24f,
                box.top + box.height() * 0.16f,
                box.left, box.top + box.height() * 0.44f);
        glossPath.close();
        gloss.setColor(Ui.withAlpha(theme.innerHighlight,
                (int) (255 * theme.glossAlpha)));
        canvas.drawPath(glossPath, gloss);
        canvas.restore();

        glow.setColor(Ui.withAlpha(theme.glowColor,
                (int) (255 * theme.glowAlpha)));
        glow.setStrokeWidth(px(theme.glowDp + theme.strokeDp));
        canvas.drawPath(shape, glow);

        fill.setShader(bodyGradient);
        canvas.drawPath(shape, fill);

        rim.setColor(theme.outerStroke);
        rim.setStrokeWidth(px(theme.strokeDp));
        canvas.drawPath(shape, rim);

        innerRim.setColor(Ui.withAlpha(theme.innerHighlight,
                theme.darkMode ? 120 : 205));
        innerRim.setStrokeWidth(px(theme.innerStrokeDp));
        canvas.drawPath(innerShape, innerRim);

        canvas.restoreToCount(save);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        dirty = true;
    }

    @Override public boolean getPadding(Rect p) {
        rebuild();
        p.set(padding);
        return true;
    }

    @Override public void setAlpha(int a) {
        alpha = a < 0 ? 0 : Math.min(255, a);
        fill.setAlpha(alpha);
        rim.setAlpha(alpha);
        innerRim.setAlpha(alpha);
        glow.setAlpha(alpha);
        shade.setAlpha(alpha);
        gloss.setAlpha(alpha);
        spot.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public int getAlpha() { return alpha; }

    @Override public void setColorFilter(android.graphics.ColorFilter cf) {
        fill.setColorFilter(cf);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }

    /** Lets a caller animate a palette change without swapping views. */
    public void animateTo(final BubbleTheme next) {
        final long start = android.os.SystemClock.uptimeMillis();
        final BubbleTheme from = theme;
        final Interpolator ease = AnimationUtils.loadInterpolator(c,
                android.R.interpolator.fast_out_slow_in);
        scheduleSelf(new Runnable() {
            @Override public void run() {
                float k = Math.min(1f,
                        (android.os.SystemClock.uptimeMillis() - start) / 180f);
                k = ease.getInterpolation(k);
                setTheme(new BubbleTheme(next.darkMode, next.mine,
                        mix(from.bodyTop, next.bodyTop, k),
                        mix(from.bodyBottom, next.bodyBottom, k),
                        mix(from.outerStroke, next.outerStroke, k),
                        mix(from.innerHighlight, next.innerHighlight, k),
                        mix(from.decorBlue, next.decorBlue, k),
                        mix(from.textColor, next.textColor, k),
                        mix(from.shadowColor, next.shadowColor, k),
                        mix(from.glowColor, next.glowColor, k),
                        from.strokeDp, from.innerStrokeDp, from.radiusDp,
                        from.shadowDp, from.glowDp, from.bowDp, from.starDp,
                        from.glossAlpha, from.spotAlpha,
                        from.shadowAlpha, from.glowAlpha));
                if (k < 1f) scheduleSelf(this, 16);
            }
        }, 0);
    }

    private static int mix(int a, int b, float k) {
        int ar = (a >> 24) & 0xFF, ag = (a >> 16) & 0xFF;
        int ab = (a >> 8) & 0xFF, aa = a & 0xFF;
        int br = (b >> 24) & 0xFF, bg = (b >> 16) & 0xFF;
        int bb = (b >> 8) & 0xFF, ba = b & 0xFF;
        return ((ar + (int) ((br - ar) * k)) << 24)
                | ((ag + (int) ((bg - ag) * k)) << 16)
                | ((ab + (int) ((bb - ab) * k)) << 8)
                | (aa + (int) ((ba - aa) * k));
    }
}
