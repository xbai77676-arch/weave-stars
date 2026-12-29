package com.weavestars.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.View;

import java.util.Random;

/** 手绘对话气泡：左侧带轻微抖动尖角，文字用 StaticLayout 自动换行。 */
public class HanddrawnBubbleView extends View {

    private String message = "主人，今天有什么计划吗？";
    private int bubbleFill = 0xFFFFFFFF;
    private int inkColor = 0xFF2C2430;
    private int textColor = 0xFF2C2430;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path bubblePath = new Path();
    private final Path tailPath = new Path();

    private float density;
    private float strokeWidth;
    private float tailWidth;
    private float cornerRadius;
    private float padH;
    private float padV;

    public HanddrawnBubbleView(Context c) {
        super(c);
        init(c);
    }

    public HanddrawnBubbleView(Context c, AttributeSet attrs) {
        super(c, attrs);
        init(c);
    }

    public HanddrawnBubbleView(Context c, AttributeSet attrs, int defStyle) {
        super(c, attrs, defStyle);
        init(c);
    }

    private void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        strokeWidth = 2.2f * density;
        tailWidth = 12f * density;
        cornerRadius = 16f * density;
        padH = 14f * density;
        padV = 11f * density;

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(bubbleFill);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(inkColor);
        borderPaint.setStrokeWidth(strokeWidth);
        borderPaint.setStrokeCap(Paint.Cap.ROUND);
        borderPaint.setStrokeJoin(Paint.Join.ROUND);
        borderPaint.setPathEffect(new CornerPathEffect(cornerRadius));
        textPaint.setColor(textColor);
        textPaint.setTextSize(14f * density);
    }

    public void setMessage(String text) {
        if (text == null) return;
        message = text;
        requestLayout();
        invalidate();
    }

    public String getMessage() { return message; }

    public void setColors(int fill, int ink, int text) {
        bubbleFill = fill;
        inkColor = ink;
        textColor = text;
        fillPaint.setColor(fill);
        borderPaint.setColor(ink);
        textPaint.setColor(text);
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int wanted = MeasureSpec.getSize(widthMeasureSpec);
        if (wanted <= 0) wanted = Math.round(240 * density);
        int textWidth = Math.max(40,
                (int) (wanted - tailWidth - padH * 2 - strokeWidth * 2));
        StaticLayout layout = textLayout(textWidth);
        int wantedH = (int) (layout.getHeight() + padV * 2 + strokeWidth * 2);
        setMeasuredDimension(
                resolveSize(wanted, widthMeasureSpec),
                resolveSize(wantedH, heightMeasureSpec));
    }

    @SuppressWarnings("deprecation")
    private StaticLayout textLayout(int maxWidth) {
        return new StaticLayout(message, textPaint, Math.max(10, maxWidth),
                Layout.Alignment.ALIGN_NORMAL, 1.22f, 0f, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float left = strokeWidth + tailWidth;
        float top = strokeWidth;
        float right = w - strokeWidth;
        float bottom = h - strokeWidth;
        RectF box = new RectF(left, top, right, bottom);

        bubblePath.reset();
        bubblePath.addRoundRect(box, cornerRadius, cornerRadius, Path.Direction.CW);

        Random r = new Random((long) w * 977L ^ (long) h * 313L
                ^ message.hashCode());
        float tailY = Math.min(bottom - 14f,
                Math.max(top + 18f, h * 0.46f));
        float wobble = (r.nextFloat() * 2f - 1f) * 1.3f;
        tailPath.reset();
        tailPath.moveTo(left + 2f, tailY - 9f);
        tailPath.lineTo(strokeWidth + 1.5f, tailY + wobble);
        tailPath.lineTo(left + 2f, tailY + 9f);
        tailPath.close();

        canvas.drawPath(bubblePath, fillPaint);
        canvas.drawPath(tailPath, fillPaint);
        canvas.drawPath(bubblePath, borderPaint);
        canvas.drawPath(tailPath, borderPaint);

        // 盖住尖角和气泡框重叠的接缝，让内部连通。
        Paint cover = new Paint(Paint.ANTI_ALIAS_FLAG);
        cover.setStyle(Paint.Style.FILL);
        cover.setColor(bubbleFill);
        canvas.drawLine(left, tailY - 7f, left, tailY + 7f, cover);

        StaticLayout text = textLayout(Math.max(20,
                (int) (box.width() - padH * 2)));
        canvas.save();
        canvas.translate(box.left + padH, box.top + padV);
        text.draw(canvas);
        canvas.restore();
    }
}
