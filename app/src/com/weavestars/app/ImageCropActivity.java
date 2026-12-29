package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Manual crop screen: drag to move, pinch to zoom, confirm to cut.
 *
 * Feed it a content Uri plus a shape, and it returns JPEG bytes through
 * {@link #RESULT_BYTES}. The circle mode is only a visual guide — the bytes
 * always come back square, and callers round the corners themselves.
 */
public class ImageCropActivity extends Activity {

    public static final String EXTRA_URI = "uri";
    /** "circle" or "rect". */
    public static final String EXTRA_SHAPE = "shape";
    /** Width / height of the cut-out; 0 keeps the photo's own ratio. */
    public static final String EXTRA_ASPECT = "aspect";
    /** Longest side of the produced JPEG, in pixels. */
    public static final String EXTRA_OUT = "out";
    public static final String RESULT_BYTES = "bytes";

    /** Result handoff; an intent extra would hit the 1 MB binder limit. */
    static byte[] lastBytes;

    private CropView cropView;

    @Override protected void onCreate(Bundle b) {
        if (Theme.index(this) == Theme.ANIME) setTheme(R.style.AnimeTheme);
        super.onCreate(b);
        int statusInset = Ui.immersive(this);
        getWindow().setBackgroundDrawableResource(android.R.color.black);

        Bundle extra = getIntent().getExtras();
        String shape = extra == null ? "rect" : extra.getString(EXTRA_SHAPE, "rect");
        float aspect = extra == null ? 0f : extra.getFloat(EXTRA_ASPECT, 0f);
        final int out = extra == null ? 1080 : extra.getInt(EXTRA_OUT, 1080);
        Uri uri = extra == null ? null : (Uri) extra.getParcelable(EXTRA_URI);

        Bitmap src = decode(uri);
        if (src == null) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        boolean circle = "circle".equals(shape);
        if (circle) aspect = 1f;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B1118);

        root.addView(buildBar(statusInset, circle));

        FrameLayout stage = new FrameLayout(this);
        cropView = new CropView(this, src, circle, aspect);
        stage.addView(cropView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(stage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(buildFooter(out));
        setContentView(root);
    }

    // ------------------------------------------------------------------- bar
    private View buildBar(int statusInset, boolean circle) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(10) + statusInset, dp(14), dp(10));

        TextView back = Ui.text(this, "‹", 28, Color.WHITE, false);
        back.setGravity(Gravity.CENTER);
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(38)));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        bar.addView(back);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(4), 0, 0, 0);
        titles.addView(Ui.text(this, circle ? "调整头像" : "调整图片",
                16, Color.WHITE, true));
        TextView sub = Ui.text(this, "双指缩放 · 拖动取景",
                10, 0xFF9FB3C8, false);
        sub.setPadding(0, dp(2), 0, 0);
        titles.addView(sub);
        bar.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return bar;
    }

    private View buildFooter(final int out) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(14) + Ui.navInset(this));

        TextView cancel = Ui.text(this, "取消", 14, 0xFFB9C7D6, false);
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(Ui.round(0x1AFFFFFF, dp(14)));
        cancel.setPadding(dp(24), dp(11), dp(24), dp(11));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        row.addView(cancel);

        row.addView(new View(this), new LinearLayout.LayoutParams(
                0, 1, 1f));

        TextView ok = Ui.text(this, "完成", 14, Color.WHITE, true);
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(Ui.softGradient(new int[] { 0xFF4A9EE0, 0xFF2F6FD0 },
                dp(14)));
        ok.setPadding(dp(30), dp(11), dp(30), dp(11));
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Bitmap cut = cropView.output(out);
                if (cut == null) {
                    setResult(RESULT_CANCELED);
                    finish();
                    return;
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                cut.compress(Bitmap.CompressFormat.JPEG, 90, bos);
                cut.recycle();
                lastBytes = bos.toByteArray();
                Intent data = new Intent();
                data.putExtra(RESULT_BYTES, true);
                setResult(RESULT_OK, data);
                finish();
            }
        });
        row.addView(ok);
        return row;
    }

    // ---------------------------------------------------------------- decode
    private Bitmap decode(Uri uri) {
        if (uri == null) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
            in.close();

            int sample = 1;
            int side = Math.max(bounds.outWidth, bounds.outHeight);
            while (side > 0 && side / sample > 2048) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            InputStream in2 = getContentResolver().openInputStream(uri);
            if (in2 == null) return null;
            Bitmap bmp = BitmapFactory.decodeStream(in2, null, opts);
            in2.close();
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private int dp(int v) { return Ui.dp(this, v); }

    // ------------------------------------------------------------------ view
    /**
     * The photo under a dimmed mask with a lit cut-out frame, plus the usual
     * one-finger pan and two-finger pinch.
     */
    static class CropView extends View {

        private final Bitmap bmp;
        private final boolean circle;
        private final float aspect;
        private final Matrix matrix = new Matrix();
        private final Matrix startMatrix = new Matrix();
        private final Paint bitmapPaint = new Paint(
                Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF frame = new RectF();
        private float baseScale = 1f;
        private float maxScale = 4f;

        private float lastX, lastY;
        private float startDist;
        private boolean twoFinger;

        CropView(Context c, Bitmap bmp, boolean circle, float aspect) {
            super(c);
            this.bmp = bmp;
            this.circle = circle;
            this.aspect = aspect;
            maskPaint.setColor(0xC0000000);
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(Ui.dp(c, 2));
            edgePaint.setColor(0xFFFFFFFF);
            setBackgroundColor(0xFF0B1118);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            float ratio = aspect > 0 ? aspect : (float) bmp.getWidth() / bmp.getHeight();
            float maxW = w * 0.92f;
            float maxH = h * 0.90f;
            float fw = maxW;
            float fh = fw / ratio;
            if (fh > maxH) {
                fh = maxH;
                fw = fh * ratio;
            }
            float cx = w / 2f;
            float cy = h / 2f;
            frame.set(cx - fw / 2f, cy - fh / 2f, cx + fw / 2f, cy + fh / 2f);

            baseScale = Math.max(frame.width() / bmp.getWidth(),
                    frame.height() / bmp.getHeight());
            maxScale = baseScale * 5f;
            matrix.reset();
            matrix.postScale(baseScale, baseScale);
            float dx = frame.centerX() - bmp.getWidth() * baseScale / 2f;
            float dy = frame.centerY() - bmp.getHeight() * baseScale / 2f;
            matrix.postTranslate(dx, dy);
            clamp();
        }

        /** Keep the photo covering the frame: no empty corners may show. */
        private void clamp() {
            RectF r = new RectF(0, 0, bmp.getWidth(), bmp.getHeight());
            matrix.mapRect(r);
            float dx = 0f;
            float dy = 0f;
            if (r.width() <= frame.width()) {
                dx = frame.centerX() - r.centerX();
            } else if (r.left > frame.left) {
                dx = frame.left - r.left;
            } else if (r.right < frame.right) {
                dx = frame.right - r.right;
            }
            if (r.height() <= frame.height()) {
                dy = frame.centerY() - r.centerY();
            } else if (r.top > frame.top) {
                dy = frame.top - r.top;
            } else if (r.bottom < frame.bottom) {
                dy = frame.bottom - r.bottom;
            }
            if (dx != 0f || dy != 0f) matrix.postTranslate(dx, dy);
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.drawBitmap(bmp, matrix, bitmapPaint);
            c.restore();

            // Dim everything outside the cut-out (even-odd punches the hole).
            Path mask = new Path();
            mask.setFillType(Path.FillType.EVEN_ODD);
            mask.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
            if (circle) {
                mask.addOval(frame, Path.Direction.CW);
            } else {
                mask.addRect(frame, Path.Direction.CW);
            }
            c.drawPath(mask, maskPaint);

            if (circle) {
                c.drawOval(frame, edgePaint);
            } else {
                c.drawRect(frame, edgePaint);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent ev) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                lastX = ev.getX();
                lastY = ev.getY();
                twoFinger = false;
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                twoFinger = true;
                startDist = span(ev);
                startMatrix.set(matrix);
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (twoFinger && ev.getPointerCount() >= 2) {
                    float d = span(ev);
                    if (startDist > 1f && d > 1f) {
                        float k = d / startDist;
                        RectF r = new RectF(0, 0, bmp.getWidth(), bmp.getHeight());
                        startMatrix.mapRect(r);
                        float now = r.width() / bmp.getWidth();
                        float want = now * k;
                        if (want < baseScale) k = baseScale / now;
                        if (want > maxScale) k = maxScale / now;
                        matrix.set(startMatrix);
                        float fx = (ev.getX(0) + ev.getX(1)) / 2f;
                        float fy = (ev.getY(0) + ev.getY(1)) / 2f;
                        matrix.postScale(k, k, fx, fy);
                        clamp();
                        invalidate();
                    }
                } else {
                    float dx = ev.getX() - lastX;
                    float dy = ev.getY() - lastY;
                    matrix.postTranslate(dx, dy);
                    clamp();
                    invalidate();
                }
                lastX = ev.getX();
                lastY = ev.getY();
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_UP) {
                twoFinger = false;
                lastX = ev.getX(0);
                lastY = ev.getY(0);
                return true;
            }
            return true;
        }

        private float span(MotionEvent ev) {
            if (ev.getPointerCount() < 2) return 0f;
            float dx = ev.getX(0) - ev.getX(1);
            float dy = ev.getY(0) - ev.getY(1);
            return (float) Math.hypot(dx, dy);
        }

        /** Cut the frame out of the photo, then scale the long side to outPx. */
        Bitmap output(int outPx) {
            int w = Math.max(1, Math.round(frame.width()));
            int h = Math.max(1, Math.round(frame.height()));
            Bitmap cut = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(cut);
            c.translate(-frame.left, -frame.top);
            c.drawBitmap(bmp, matrix, bitmapPaint);

            int longSide = Math.max(w, h);
            int target = Math.min(outPx, 1600);
            if (longSide <= target) return cut;
            float k = (float) target / longSide;
            Bitmap small = Bitmap.createScaledBitmap(cut,
                    Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)),
                    true);
            if (small != cut) cut.recycle();
            return small;
        }
    }
}
