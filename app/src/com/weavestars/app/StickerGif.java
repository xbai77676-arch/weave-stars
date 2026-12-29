package com.weavestars.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.Movie;
import android.os.Build;
import android.os.SystemClock;
import android.widget.ImageView;

/**
 * Animated GIF playback for the sticker library and chat bubbles.
 * API 28+ uses ImageDecoder/AnimatedImageDrawable; older phones fall back to
 * Movie. Static PNG/JPG/WEBP/BMP keep using BitmapFactory as before.
 */
public final class StickerGif {
    private StickerGif() {}

    public static boolean isGif(String name) {
        return StickerStore.isGif(name);
    }

    /** Decode a GIF and attach it to an ImageView with animation started. */
    public static boolean show(ImageView iv, byte[] data) {
        Drawable d = make(data);
        if (d == null) return false;
        iv.setImageDrawable(d);
        if (Build.VERSION.SDK_INT >= 28 && d instanceof AnimatedImageDrawable)
            ((AnimatedImageDrawable) d).start();
        return true;
    }

    /** Returns an animating Drawable, or null when this is not a GIF / decode failed. */
    public static Drawable make(byte[] data) {
        if (data == null || data.length < 12) return null;
        if (!(data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8'))
            return null;
        if (Build.VERSION.SDK_INT >= 28) return Modern.make(data);
        Movie movie = Movie.decodeByteArray(data, 0, data.length);
        return movie == null ? null : new MovieDrawable(movie);
    }

    /** Isolated so API 24-27 never resolves AnimatedImageDrawable. */
    private static final class Modern {
        static Drawable make(byte[] data) {
            try {
                android.graphics.ImageDecoder.Source src =
                        android.graphics.ImageDecoder.createSource(data);
                Drawable d = android.graphics.ImageDecoder.decodeDrawable(src,
                        new android.graphics.ImageDecoder.OnHeaderDecodedListener() {
                            @Override public void onHeaderDecoded(
                                    android.graphics.ImageDecoder decoder,
                                    android.graphics.ImageDecoder.ImageInfo info,
                                    android.graphics.ImageDecoder.Source source) {
                                decoder.setAllocator(
                                        android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                            }
                        });
                if (d instanceof AnimatedImageDrawable) {
                    AnimatedImageDrawable a = (AnimatedImageDrawable) d;
                    a.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                    return a;
                }
            } catch (Exception ignored) {}
            return null;
        }
    }

    /** Pre-API-28 GIF player bound to the Drawable callback's animation clock. */
    private static final class MovieDrawable extends Drawable {
        private final Movie movie;
        private long start;
        private boolean started;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                invalidateSelf();
                scheduleSelf(this, SystemClock.uptimeMillis() + 40);
            }
        };

        MovieDrawable(Movie m) {
            movie = m;
            start = SystemClock.uptimeMillis();
        }

        @Override public void draw(Canvas canvas) {
            int dur = movie.duration() > 0 ? movie.duration() : 1000;
            long now = SystemClock.uptimeMillis();
            if (!started) { started = true; start = now; scheduleSelf(tick, now + 40); }
            movie.setTime((int) ((now - start) % dur));
            android.graphics.Rect b = getBounds();
            movie.draw(canvas, b.left, b.top);
        }

        @Override public int getIntrinsicWidth() { return movie.width(); }
        @Override public int getIntrinsicHeight() { return movie.height(); }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
