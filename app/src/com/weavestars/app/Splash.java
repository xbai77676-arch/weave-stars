package com.weavestars.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Random;

/**
 * 织星 cold-start intro.
 *
 * Clean white backdrop with the hand-drawn blue star and orange ribbon
 * emblem, a few quiet blue/amber sparkles, and the brand title. Plays once
 * per process; tapping skips.
 */
public final class Splash {

    private static boolean shown = false;
    private static View activeLayer;

    private static final int BACKDROP = 0xFFFFFFFF;

    private Splash() {}

    public static boolean pending() { return !shown; }

    public static View layer() { return activeLayer; }

    private static final class Intro {
        FrameLayout layer;
        View black;
        ParticleView particles;
        ImageView emblem;
        View name;
        View sub;
        boolean done;
    }

    public static boolean attach(final Activity a, FrameLayout root, Theme t,
                                 final Runnable onReveal) {
        if (shown) {
            if (onReveal != null) root.post(onReveal);
            return false;
        }
        shown = true;

        final Intro in = new Intro();
        final SkipFrame layer = new SkipFrame(a);
        layer.setClickable(true);
        layer.setElevation(Ui.dp(a, 40));
        in.layer = layer;
        activeLayer = layer;

        final View black = new View(a);
        black.setBackground(backdrop(a));
        layer.addView(black, full());
        in.black = black;

        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int stageH = Math.round(screenW * 0.60f);

        android.widget.LinearLayout block =
                new android.widget.LinearLayout(a);
        block.setOrientation(android.widget.LinearLayout.VERTICAL);
        block.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout stage = new FrameLayout(a);
        stage.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, stageH));

        final ParticleView particles = new ParticleView(a);
        stage.addView(particles, full());
        in.particles = particles;

        final ImageView emblem = new ImageView(a);
        emblem.setImageResource(R.drawable.splash_emblem);
        emblem.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int icon = Math.round(screenW * 0.52f);
        emblem.setLayoutParams(new FrameLayout.LayoutParams(icon, icon,
                Gravity.CENTER));
        emblem.setAlpha(0f);
        emblem.setScaleX(0.90f);
        emblem.setScaleY(0.90f);
        stage.addView(emblem);
        in.emblem = emblem;
        block.addView(stage);

        TextView name = Ui.text(a, "织星", 28, 0xFF1B4B9E, true);
        name.setLetterSpacing(0.30f);
        name.setGravity(Gravity.CENTER);
        name.setAlpha(0f);
        name.setTranslationY(Ui.dp(a, 8));
        android.widget.LinearLayout.LayoutParams nlp =
                new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = -Ui.dp(a, 4);
        block.addView(name, nlp);
        in.name = name;

        TextView sub = Ui.text(a, "Weave Stars · v" + Store.VERSION,
                11, 0xFF7C8FA8, false);
        sub.setGravity(Gravity.CENTER);
        sub.setLetterSpacing(0.10f);
        sub.setAlpha(0f);
        sub.setTranslationY(Ui.dp(a, 5));
        android.widget.LinearLayout.LayoutParams slp =
                new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(a, 8);
        block.addView(sub, slp);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        blp.topMargin = -Ui.dp(a, 24);
        layer.addView(block, blp);
        in.sub = sub;

        root.addView(layer, full());

        layer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(in, onReveal); }
        });

        particles.start();
        emblem.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setStartDelay(80).setDuration(620)
                .setInterpolator(new android.view.animation
                        .DecelerateInterpolator()).start();
        fadeIn(name, 560, 720);
        fadeIn(sub, 560, 900);

        layer.postDelayed(new Runnable() {
            @Override public void run() { finish(in, onReveal); }
        }, 3000);
        return true;
    }

    private static void fadeIn(View v, int duration, int delay) {
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(delay).setDuration(duration)
                .setInterpolator(new android.view.animation
                        .DecelerateInterpolator()).start();
    }

    private static FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static android.graphics.drawable.Drawable backdrop(Activity a) {
        android.graphics.drawable.GradientDrawable base =
                new android.graphics.drawable.GradientDrawable();
        base.setColor(0xFFFFFFFF);
        return base;
    }

    private static void finish(final Intro in, final Runnable onReveal) {
        if (in.done) return;
        in.done = true;
        final FrameLayout layer = in.layer;
        final Runnable remove = new Runnable() {
            @Override public void run() {
                ViewGroup parent = (ViewGroup) layer.getParent();
                if (parent != null) parent.removeView(layer);
                if (activeLayer == layer) activeLayer = null;
            }
        };

        in.particles.freeze();
        // Fade the whole intro layer as one surface — emblem, title and
        // sparkles together — then remove it on a timer rather than an
        // animation end action. An interrupted end action used to strand the
        // picture and text on top of the live app.
        layer.animate().alpha(0f).setDuration(280)
                .setInterpolator(new android.view.animation
                        .DecelerateInterpolator()).start();
        layer.postDelayed(new Runnable() {
            @Override public void run() {
                remove.run();
                if (onReveal != null) onReveal.run();
            }
        }, 300);
    }

    /** Soft drifting sparkles behind the emblem. */
    private static final class ParticleView extends View {
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[][] bits = new float[24][5];
        private ValueAnimator anim;
        private float progress;

        ParticleView(Activity a) {
            super(a);
            Random r = new Random(20261206L);
            for (int i = 0; i < bits.length; i++) {
                bits[i][0] = r.nextFloat();
                bits[i][1] = 0.88f + r.nextFloat() * 0.66f;
                bits[i][2] = r.nextFloat();
                bits[i][3] = 0.6f + r.nextFloat() * 1.9f;
                bits[i][4] = r.nextFloat() < 0.14f ? 1f : 0f;
            }
        }

        void start() {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(3000);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator v) {
                    progress = (Float) v.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        void freeze() {
            if (anim != null) anim.cancel();
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * 0.5f, cy = h * 0.5f;
            float base = Math.min(w, h) * 0.5f;
            float density = getResources().getDisplayMetrics().density;

            for (float[] b : bits) {
                float ang = b[0] * 6.28318f
                        + progress * (b[3] > 1.4f ? 0.12f : -0.08f);
                float drift = 1.02f + (float) Math.sin(
                        progress * 6.28318f + b[2] * 6.28318f) * 0.01f;
                float rr = base * drift;
                float x = cx + (float) Math.cos(ang) * rr;
                float y = cy + (float) Math.sin(ang) * rr * 0.62f;
                float twinkle = 0.42f + 0.58f * (float) Math.abs(
                        Math.sin(progress * 7f + b[2] * 9f));
                float size = b[3] * density * 0.7f;
                dot.setColor(b[3] > 1.2f ? 0xFFF0A33B : 0xFF2C7BE5);
                dot.setAlpha((int) (45 + 85 * twinkle));
                c.drawCircle(x, y, size, dot);
            }
        }
    }
}
