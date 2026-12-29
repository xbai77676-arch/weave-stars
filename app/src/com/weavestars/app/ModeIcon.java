package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * The night-mode glyph, drawn rather than typed.
 *
 * A crescent is a circle with another circle punched out of it, and a sun is a
 * disc with eight rays — both are cheap to draw and, unlike a Unicode symbol,
 * look identical on every ROM. Shown as a moon while the day palette is on
 * (tap to go dark) and as a sun while it is off (tap to come back).
 */
public class ModeIcon extends View {

    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean sun;

    public ModeIcon(Context c, boolean sun, int color) {
        super(c);
        this.sun = sun;
        ink.setColor(color);
        ink.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f;
        float cy = h / 2f;
        // Both glyphs share one outer radius so the sun in night mode is the
        // same visual size as the crescent in day mode and never clips.
        float outer = Math.min(w, h) * 0.36f;

        if (sun) {
            canvas.drawCircle(cx, cy, outer * 0.48f, ink);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(Math.max(1f, outer * 0.14f));
            ink.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * i / 4.0;
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                canvas.drawLine(cx + cos * outer * 0.70f, cy + sin * outer * 0.70f,
                        cx + cos * outer * 0.92f, cy + sin * outer * 0.92f, ink);
            }
            ink.setStyle(Paint.Style.FILL);
            return;
        }

        // Crescent: the disc minus an offset disc, a little to the upper right.
        Path moon = new Path();
        moon.addCircle(cx, cy, outer * 0.98f, Path.Direction.CW);
        Path bite = new Path();
        bite.addCircle(cx + outer * 0.62f, cy - outer * 0.34f, outer * 0.90f,
                Path.Direction.CW);
        moon.op(bite, Path.Op.DIFFERENCE);
        canvas.drawPath(moon, ink);
    }
}
