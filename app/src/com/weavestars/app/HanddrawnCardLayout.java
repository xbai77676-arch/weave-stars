package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import java.util.Random;

/**
 * 「动漫手绘」卡片容器：分段微抖动路径 + 彩色偏移底边 + 深色手绘墨线。
 * 纯原生 View 实现，不依赖 AndroidX / CardView，原有子 View 与 id 可原样保留。
 */
public class HanddrawnCardLayout extends FrameLayout {

    public static final int FILL = 0xF7FCF8FF;
    public static final int INK = 0xFF2C2430;
    public static final int[] SHADOWS = {
            0xFFF4A6C2, // 粉
            0xFF9EC5F8, // 蓝
            0xFFC9B6F2, // 薰衣草紫
            0xFFB8E6D5  // 薄荷绿
    };

    private static final float STROKE_DP = 2.2f;
    private static final float SEGMENT_DP = 16f;
    private static final float JITTER_DP = 1.25f;
    private static final float RADIUS_DP = 18f;
    private static final float SHADOW_DP = 5f;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cardPath = new Path();
    private final Path shadowPath = new Path();

    private float density;
    private int fillColor = FILL;
    private int inkColor = INK;
    private int shadowColor = SHADOWS[0];
    private int lastW = -1;
    private int lastH = -1;

    public HanddrawnCardLayout(Context c) {
        super(c);
        init(c);
    }

    public HanddrawnCardLayout(Context c, AttributeSet attrs) {
        super(c, attrs);
        init(c);
    }

    public HanddrawnCardLayout(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        init(c);
    }

    private void init(Context c) {
        setWillNotDraw(false);
        density = c.getResources().getDisplayMetrics().density;
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(fillColor);
        fillPaint.setPathEffect(new CornerPathEffect(RADIUS_DP * density));
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(shadowColor);
        shadowPaint.setPathEffect(new CornerPathEffect(RADIUS_DP * density));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(inkColor);
        borderPaint.setStrokeWidth(STROKE_DP * density);
        borderPaint.setStrokeCap(Paint.Cap.ROUND);
        borderPaint.setStrokeJoin(Paint.Join.ROUND);
        borderPaint.setPathEffect(new CornerPathEffect(RADIUS_DP * density));
    }

    /** 允许按模块切换粉 / 蓝 / 紫 / 薄荷绿底边。 */
    public void setCardColors(int fill, int border, int shadow) {
        fillColor = fill;
        inkColor = border;
        shadowColor = shadow;
        fillPaint.setColor(fill);
        borderPaint.setColor(border);
        shadowPaint.setColor(shadow);
        lastW = -1;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuild(w, h);
    }

    private void rebuild(int w, int h) {
        if (w <= 0 || h <= 0) return;
        lastW = w;
        lastH = h;
        float inset = STROKE_DP * density * 1.5f + density * 2f;
        float offset = SHADOW_DP * density;
        RectF card = new RectF(inset, inset, w - inset, h - inset - offset);
        if (card.bottom <= card.top + 4f) card.bottom = h - inset;
        long seed = (long) w * 73856093L ^ (long) h * 19349663L;
        buildPath(cardPath, card, seed, density);
        RectF back = new RectF(card.left + density,
                card.top + offset,
                card.right - density,
                card.bottom + offset);
        buildPath(shadowPath, back, seed + 7717L, density);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() != lastW || getHeight() != lastH) {
            rebuild(getWidth(), getHeight());
        }
        canvas.drawPath(shadowPath, shadowPaint);
        canvas.drawPath(cardPath, fillPaint);
        canvas.drawPath(cardPath, borderPaint);
        super.onDraw(canvas);
    }

    /** 给 Glass.SketchDrawable 复用的同一套绘制逻辑，保证 View/Drawable 外观一致。 */
    public static void paintCard(Canvas canvas, RectF bounds, float density,
                                 int fill, int ink, int shadow, long seed) {
        if (bounds.width() < 12f || bounds.height() < 12f) return;
        float inset = STROKE_DP * density * 1.5f + density * 2f;
        float offset = SHADOW_DP * density;
        RectF card = new RectF(bounds.left + inset, bounds.top + inset,
                bounds.right - inset, bounds.bottom - inset - offset);
        if (card.bottom <= card.top + 4f) card.bottom = bounds.bottom - inset;

        Path back = buildPath(new RectF(card.left + density,
                card.top + offset,
                card.right - density,
                card.bottom + offset), seed + 7717L, density);
        Path front = buildPath(card, seed, density);

        CornerPathEffect effect = new CornerPathEffect(RADIUS_DP * density);
        Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
        sp.setStyle(Paint.Style.FILL);
        sp.setColor(shadow);
        sp.setPathEffect(effect);
        canvas.drawPath(back, sp);

        Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
        fp.setStyle(Paint.Style.FILL);
        fp.setColor(fill);
        fp.setPathEffect(effect);
        canvas.drawPath(front, fp);

        Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG);
        bp.setStyle(Paint.Style.STROKE);
        bp.setColor(ink == 0 ? INK : ink);
        bp.setStrokeWidth(STROKE_DP * density);
        bp.setStrokeCap(Paint.Cap.ROUND);
        bp.setStrokeJoin(Paint.Join.ROUND);
        bp.setPathEffect(effect);
        canvas.drawPath(front, bp);
    }

    private static void buildPath(Path target, RectF b, long seed,
                                  float density) {
        target.reset();
        target.addPath(buildPath(b, seed, density));
    }

    private static Path buildPath(RectF b, long seed, float density) {
        Path p = new Path();
        if (b.right <= b.left || b.bottom <= b.top) return p;
        Random r = new Random(seed);
        float seg = SEGMENT_DP * density;
        float jitter = JITTER_DP * density;
        p.moveTo(b.left, b.top + jitter(r, jitter) * 0.4f);
        appendEdge(p, b.left, b.top, b.right, b.top, true, seg, jitter, r);
        appendEdge(p, b.right, b.top, b.right, b.bottom, false, seg, jitter, r);
        appendEdge(p, b.right, b.bottom, b.left, b.bottom, true, seg, jitter, r);
        appendEdge(p, b.left, b.bottom, b.left, b.top, false, seg, jitter, r);
        p.close();
        return p;
    }

    private static void appendEdge(Path path, float x1, float y1,
                                   float x2, float y2, boolean horizontal,
                                   float seg, float jitter, Random r) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        int steps = Math.max(1, Math.round((float) Math.hypot(dx, dy) / seg));
        for (int i = 1; i <= steps; i++) {
            float t = (float) i / steps;
            float px = x1 + dx * t;
            float py = y1 + dy * t;
            float o = jitter(r, jitter);
            if (horizontal) py += o; else px += o;
            if (i == steps) {
                if (horizontal) py = y2 + jitter(r, jitter) * 0.35f;
                else px = x2 + jitter(r, jitter) * 0.35f;
            }
            path.lineTo(px, py);
        }
    }

    private static float jitter(Random r, float amp) {
        return (r.nextFloat() * 2f - 1f) * amp;
    }
}
