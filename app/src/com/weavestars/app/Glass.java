package com.weavestars.app;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Local photo wallpaper + software blur + frosted glass layers.
 * Everything is computed on small bitmaps so no RenderScript/NDK is needed.
 */
public final class Glass {

    private static final String FILE = "wallpaper.jpg";

    private static Bitmap sWallpaper;
    private static Bitmap sBlurred;
    private static Bitmap sHeader;
    private static String sKey;

    private Glass() {}

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static boolean has(Context c) {
        return Store.wallpaperOn(c) && file(c).isFile();
    }

    public static void invalidate() {
        sWallpaper = null;
        sBlurred = null;
        sHeader = null;
        sKey = null;
    }

    public static void save(Context c, byte[] jpeg) throws Exception {
        FileOutputStream fos = new FileOutputStream(file(c));
        try {
            fos.write(jpeg);
            fos.flush();
        } finally {
            fos.close();
        }
        invalidate();
    }

    public static void clear(Context c) {
        File f = file(c);
        if (f.isFile()) f.delete();
        invalidate();
    }

    private static String key(Context c) {
        File f = file(c);
        return f.getAbsolutePath() + "#" + f.lastModified() + "#" + f.length();
    }

    public static Bitmap wallpaper(Context c) {
        if (!has(c)) return null;
        String k = key(c);
        if (sWallpaper != null && k.equals(sKey)) return sWallpaper;
        try {
            String path = file(c).getAbsolutePath();
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, b);
            int w = Math.max(1, b.outWidth);
            int h = Math.max(1, b.outHeight);
            int sample = 1;
            // 1080-class is plenty: this bitmap is a background under a scrim
            // and a blur, and a 1440-wide copy cost ~40% more heap on a phone
            // that keeps the chat service alive in the background.
            int target = Math.min(1280, Math.max(1080,
                    c.getResources().getDisplayMetrics().widthPixels));
            while (w / sample > target || h / sample > target) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(path, o);
            if (bmp == null) return null;
            sWallpaper = bmp;
            sKey = k;
            sBlurred = null;
            sHeader = null;
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    /** Soft, heavily blurred version of the whole photo, behind every card. */
    public static Bitmap blurred(Context c) {
        if (sBlurred != null) return sBlurred;
        Bitmap src = wallpaper(c);
        if (src == null) return null;
        int hh = Math.max(12, Math.round(40f * src.getHeight()
                / Math.max(1, src.getWidth())));
        Bitmap small = Bitmap.createScaledBitmap(src, 40, hh, true);
        sBlurred = boxBlur(small, 4);
        return sBlurred;
    }

    /** Blurred crop of the photo top, used only behind the top bar. */
    public static Bitmap headerBitmap(Context c) {
        if (sHeader != null) return sHeader;
        Bitmap src = wallpaper(c);
        if (src == null) return null;
        int cropH = Math.min(src.getHeight(),
                Math.max(1, src.getWidth() / 2));
        Bitmap crop = Bitmap.createBitmap(src, 0, 0, src.getWidth(), cropH);
        Bitmap small = Bitmap.createScaledBitmap(crop, 36, 14, true);
        if (crop != src) crop.recycle();
        sHeader = boxBlur(small, 6);
        return sHeader;
    }

    /** Downscale + soft blur. Used to fill the letterbox around a clip. */
    public static Bitmap blurOf(Bitmap src, int radius) {
        if (src == null || src.isRecycled()) return null;
        try {
            int w = 32;
            int h = Math.max(8, Math.round(32f * src.getHeight()
                    / Math.max(1, src.getWidth())));
            Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
            return boxBlur(small, radius);
        } catch (Throwable e) {
            return null;
        }
    }

    public static Bitmap boxBlur(Bitmap src, int radius) {
        int w = src.getWidth();
        int h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int[] tmp = new int[w * h];
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int r = 0, g = 0, b = 0, n = 0;
                    for (int k = -radius; k <= radius; k++) {
                        int xx = x + k;
                        if (xx < 0 || xx >= w) continue;
                        int c = px[row + xx];
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                        n++;
                    }
                    tmp[row + x] = 0xFF000000
                            | ((r / n) << 16) | ((g / n) << 8) | (b / n);
                }
            }
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    int r = 0, g = 0, b = 0, n = 0;
                    for (int k = -radius; k <= radius; k++) {
                        int yy = y + k;
                        if (yy < 0 || yy >= h) continue;
                        int c = tmp[yy * w + x];
                        r += (c >> 16) & 0xFF;
                        g += (c >> 8) & 0xFF;
                        b += c & 0xFF;
                        n++;
                    }
                    px[y * w + x] = 0xFF000000
                            | ((r / n) << 16) | ((g / n) << 8) | (b / n);
                }
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    /** Put photo + frosted layers behind an existing view tree. */
    public static View wrap(Activity a, View content, Theme t) {
        if (!has(a)) return content;
        FrameLayout box = new FrameLayout(a);
        ImageView sharp = new ImageView(a);
        sharp.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap wp = wallpaper(a);
        if (wp != null) sharp.setImageBitmap(wp);
        box.addView(sharp, full());

        ImageView soft = new ImageView(a);
        soft.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bl = blurred(a);
        if (bl != null) soft.setImageBitmap(bl);
        soft.setAlpha(0.70f);
        box.addView(soft, full());

        View scrim = new View(a);
        if (t.index == Theme.ANIME) {
            // 粉紫蓝渐变罩在原壁纸之上：不替换用户的图片，但整页读起来是动漫纸面。
            try {
                Drawable sky = a.getResources().getDrawable(R.drawable.bg_anime_sky)
                        .mutate();
                sky.setAlpha(0xD9);
                scrim.setBackground(sky);
            } catch (Exception ignored) {
                scrim.setBackgroundColor(0x99F9D8E6);
            }
        } else {
            scrim.setBackgroundColor(t.isDark ? 0x5A0B1420 : 0x55FFFFFF);
        }
        box.addView(scrim, full());

        content.setBackgroundColor(Color.TRANSPARENT);
        box.addView(content, full());
        return box;
    }

    private static FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
    }

    /**
     * Top bar: a blurred crop of the photo under a vertical theme gradient.
     *
     * The gradient runs top-to-bottom rather than corner-to-corner so the bar
     * reads as one continuous sheet with the page: dense at the status bar,
     * thinning downwards, with a soft sheen along the top edge.
     */
    /**
     * 3.4.2's top bar: a pure theme-colour gradient, never a blurred photo.
     *
     * The wallpaper still shows through the pages and cards below; the bar
     * itself is one continuous sheet of the live palette so 消息 / 日记 / 动态
     * (and the settings shell) all read as the same app at a glance. Three
     * stops run corner-to-corner: deep → primary → a lifted accent, then a
     * thin dark tint to keep the white title and subtitle legible.
     */
    public static Drawable headerGradient(Theme t) {
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                        mix(t.dark, t.primary, 0.20f),
                        t.primary,
                        mix(t.primary, t.accent, 0.42f)
                });
        GradientDrawable shade = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { alpha(t.dark, 0x2C), alpha(t.dark, 0x12) });
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0x20FFFFFF, 0x00FFFFFF });
        return new LayerDrawable(new Drawable[] { base, shade, sheen });
    }

    /**
     * The settings shell uses the exact near-opaque wash as the main page
     * header (FrostHeader), so a bright or busy wallpaper can never swallow
     * its title or back arrow.
     */
    public static Drawable headerSolid(Theme t) {
        int a = t.isDark ? 0xF5 : 0xFC;
        int top = alpha(mix(t.solidPage, t.primary,
                t.isDark ? 0.30f : 0.18f), a);
        int bottom = alpha(mix(t.solidPage, t.accent,
                t.isDark ? 0.18f : 0.10f), a);
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { top, bottom });
    }

    public static Drawable header(Context c, Theme t) {
        Bitmap hb = has(c) ? headerBitmap(c) : null;
        Drawable base;
        if (hb != null) {
            base = new BitmapDrawable(c.getResources(), hb);
        } else {
            base = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[] { t.dark, t.primary });
        }
        GradientDrawable tint = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        alpha(t.dark, hb != null ? 0xD2 : 0xF2),
                        alpha(t.primary, hb != null ? 0x9E : 0xD4)
                });
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { hb != null ? 0x26FFFFFF : 0x1AFFFFFF, 0x00FFFFFF });
        return new LayerDrawable(new Drawable[] { base, tint, sheen });
    }

    /**
     * In-page frosted panel: the same translucent glass as the floating dock,
     * used behind the 日记 / 动态 headers so the photo shows through.
     */
    public static Drawable frost(Context c, Theme t, float radius) {
        radius = Ui.unifyRadius(c, radius);
        if (t.index == Theme.ANIME) return sketch(c, t, t.cardBg, radius, false);
        boolean photo = has(c);
        int fill = photo
                ? alpha(t.cardBg, t.isDark ? 0xBE : 0xD0)
                : (t.isDark ? 0xE01B2430 : 0xEAFFFFFF);
        GradientDrawable base = new GradientDrawable();
        base.setColor(fill);
        base.setCornerRadius(radius);
        base.setStroke(1, photo
                ? 0x8CFFFFFF
                : (t.isDark ? 0x33FFFFFF : 0x66FFFFFF));
        // A soft theme glow in one corner: the difference between "a white
        // box" and "a lit glass plate".
        GradientDrawable glow = radial(alpha(t.accent, photo ? 0x30 : 0x24),
                0.06f, -0.22f, radius * 9f, radius);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { photo ? 0x40FFFFFF : 0x26FFFFFF, 0x00FFFFFF });
        sheen.setCornerRadius(radius);
        return new LayerDrawable(new Drawable[] {
                base, glow, sheen, specular(radius, t.isDark) });
    }

    /**
     * The one card style used across the whole app: a frosted plate with a lit
     * top edge, a hairline border and a theme-coloured glow in the corner.
     * Over a photo wallpaper the plate turns see-through so the picture reads
     * through every list; without one it is almost opaque paper.
     */
    public static Drawable card(Context c, Theme t, float radius) {
        return card(c, t, t.cardBg, radius);
    }

    /** Same glass over an explicit base colour (the settings page's solid cards). */
    public static Drawable card(Context c, Theme t, int base, float radius) {
        radius = Ui.unifyRadius(c, radius);
        if (t.index == Theme.ANIME) return sketch(c, t, base, radius, false);
        boolean clear = ((base >>> 24) & 0xFF) < 0xFF;
        int a = clear
                ? (t.isDark ? 0xC6 : 0xDE)
                : (t.isDark ? 0xEE : 0xF9);
        // Every plate carries a little of the theme colour, then three stops:
        // a lit top, the real colour in the middle and a slightly cooler foot.
        // One flat fill is what made every list look like a photocopy.
        int tinted = mix(base, t.primary, t.isDark ? 0.10f : 0.05f);
        GradientDrawable plate = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        alpha(mix(tinted, 0xFFFFFFFF,
                                t.isDark ? 0.10f : 0.17f),
                                Math.min(0xFF, a + 5)),
                        alpha(tinted, a),
                        alpha(mix(tinted, t.isDark ? 0xFF070C12 : 0xFF7E93A8,
                                0.10f), a)
                });
        plate.setCornerRadius(radius);
        plate.setStroke(1, clear
                ? 0x8CFFFFFF
                : (t.isDark ? 0x2EFFFFFF : 0x70FFFFFF));

        GradientDrawable glow = radial(alpha(t.primary, clear ? 0x2C : 0x20),
                0.04f, -0.26f, radius * 10f, radius);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { clear ? 0x40FFFFFF : 0x26FFFFFF, 0x00FFFFFF });
        sheen.setCornerRadius(radius);
        return new LayerDrawable(new Drawable[] {
                plate, glow, sheen, specular(radius, t.isDark) });
    }

    /**
     * A 动态 feed plate: the header's TL→BR theme gradient, translucent so
     * the page's blurred wallpaper shows through — that is the blur, no
     * second bitmap per card — with a neutral veil on top for legible text.
     * Without a wallpaper the veil thickens and the theme gradient itself
     * becomes the colour of the card.
     */
    public static Drawable momentCard(Context c, Theme t, float radius) {
        radius = Ui.unifyRadius(c, radius);
        if (t.index == Theme.ANIME) return sketch(c, t, t.cardBg, radius, false);
        boolean photo = has(c);
        GradientDrawable theme = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                        alpha(mix(t.dark, t.primary, 0.30f),
                                photo ? 0x70 : 0x50),
                        alpha(t.primary, photo ? 0x60 : 0x44),
                        alpha(mix(t.primary, t.accent, 0.58f),
                                photo ? 0x68 : 0x4A)
                });
        theme.setCornerRadius(radius);
        theme.setStroke(1, photo ? 0x8CFFFFFF
                : (t.isDark ? 0x33FFFFFF : 0x70FFFFFF));

        int neutral = t.isDark ? 0xFF16202C : 0xFFFFFFFF;
        GradientDrawable veil = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        alpha(neutral, photo ? 0x9C : 0xD6),
                        alpha(neutral, photo ? 0xAC : 0xE2)
                });
        veil.setCornerRadius(radius);

        GradientDrawable glow = radial(alpha(t.accent, 0x22),
                0.94f, 0.06f, radius * 10f, radius);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { t.isDark ? 0x24FFFFFF : 0x66FFFFFF, 0x00FFFFFF });
        sheen.setCornerRadius(radius);
        return new LayerDrawable(new Drawable[] {
                theme, veil, glow, sheen, specular(radius, t.isDark) });
    }

    /**
     * "Liquid glass": the much clearer material of a notification shade.
     *
     * {@link #card} is paper with a frost on it — nearly opaque, with a strong
     * theme tint. This one is a plate of glass: a grey, see-through wash with
     * only a little of the theme colour in it, a lit upper rim and two soft
     * blooms that read as blurred shapes behind the sheet. Every colour is
     * derived from the live {@link Theme}, so day and night each get their own
     * glass without any extra assets.
     */
    public static Drawable liquid(Context c, Theme t, float radius) {
        return liquid(c, t, radius, false);
    }

    /**
     * Denser glass for floating menus and action sheets: same liquid layers
     * with an extra theme-matched veil on top so menu labels stay readable
     * over a bright wallpaper or a busy conversation behind them.
     */
    public static Drawable menuGlass(Context c, Theme t, float radius) {
        return menuGlass(c, t, radius, false);
    }

    public static Drawable menuGlass(Context c, Theme t, float radius,
                                     boolean selected) {
        radius = Ui.unifyRadius(c, radius);
        GradientDrawable veil = new GradientDrawable();
        veil.setShape(GradientDrawable.RECTANGLE);
        veil.setCornerRadius(radius);
        veil.setColor(alpha(t.isDark ? 0xFF101824 : 0xFFF8FBFF,
                t.isDark ? 0xDC : 0xD8));
        return new LayerDrawable(new Drawable[] {
                liquid(c, t, radius, selected), veil });
    }

    /** Same glass, with a stronger theme wash for the selected row. */
    public static Drawable liquid(Context c, Theme t, float radius,
                                  boolean selected) {
        radius = Ui.unifyRadius(c, radius);
        if (t.index == Theme.ANIME) {
            int base = selected ? mix(t.cardBg, t.accent, 0.16f) : t.cardBg;
            return sketch(c, t, base, radius, selected);
        }
        boolean photo = has(c);
        // Neutral grey first: tinting a white plate gives a coloured button,
        // not glass. The theme is only a wash over that grey.
        int neutral = t.isDark
                ? (photo ? 0xFF16202C : 0xFF6C7C8C)
                : 0xFFC4D0DC;
        int tint = mix(neutral,
                selected ? t.accent : t.primary,
                selected ? (photo && t.isDark ? 0.28f : (t.isDark ? 0.44f : 0.40f))
                         : (photo && t.isDark ? 0.16f : (t.isDark ? 0.32f : 0.24f)));
        int cool = mix(neutral,
                t.isDark ? 0xFF26323F : 0xFF9DAFC1,
                t.isDark ? 0.30f : 0.22f);
        // Denser frosted glass: enough body that text stays legible over any
        // wallpaper, while the blooms and sheen still read as blurred glass.
        int hi = photo ? (t.isDark ? 0xD8 : 0x92) : (t.isDark ? 0xA8 : 0xC2);
        int mid = photo ? (t.isDark ? 0xCC : 0x80) : (t.isDark ? 0x96 : 0xB0);
        int lo = photo ? (t.isDark ? 0xD0 : 0x8A) : (t.isDark ? 0xA0 : 0xBA);
        if (selected) { hi += 0x10; mid += 0x10; lo += 0x10; }

        GradientDrawable plate = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                        alpha(mix(tint, 0xFFFFFFFF,
                                t.isDark ? 0.12f : 0.30f), hi),
                        alpha(tint, mid),
                        alpha(cool, lo)
                });
        plate.setCornerRadius(radius);
        plate.setStroke(Math.max(1, Math.round(
                        c.getResources().getDisplayMetrics().density)),
                t.isDark ? 0x52FFFFFF : 0x9CFFFFFF);

        // Two out-of-focus shapes behind the sheet: without them a translucent
        // plate on a flat page looks like a plain grey box.
        GradientDrawable bloomA = radial(alpha(t.accent,
                t.isDark ? 0x44 : 0x36), 0.08f, 0.02f, radius * 12f, radius);
        GradientDrawable bloomB = radial(alpha(t.primary,
                t.isDark ? 0x3E : 0x2E), 0.96f, 0.98f, radius * 10f, radius);

        // Top edge catches the light, then the highlight fades out by a third
        // of the sheet — this is what separates a glass plate from a gradient.
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        t.isDark ? 0x30FFFFFF : 0x66FFFFFF,
                        t.isDark ? 0x0EFFFFFF : 0x1EFFFFFF,
                        0x00FFFFFF
                });
        sheen.setCornerRadius(radius);

        GradientDrawable rim = new GradientDrawable();
        rim.setColor(Color.TRANSPARENT);
        rim.setCornerRadius(radius);
        rim.setStroke(Math.max(1, Math.round(
                        c.getResources().getDisplayMetrics().density)),
                t.isDark ? 0x22FFFFFF : 0x3CFFFFFF);

        return new LayerDrawable(new Drawable[] {
                plate, bloomA, bloomB, sheen, specular(radius, t.isDark), rim });
    }

    /**
     * The surface a liquid card sits on when there is no photo wallpaper:
     * a quiet theme gradient with two very soft coloured blooms, standing in
     * for the blurred shapes a real wallpaper would put behind the glass.
     * With a wallpaper the page stays transparent — {@link #wrap} already put
     * the blurred photo there.
     */
    /**
     * Settings backdrop: follows the wallpaper theme through a blurred photo
     * and a dense veil, so the home page underneath never bleeds through.
     */
    public static Drawable settingsBackdrop(Context c, Theme t) {
        Bitmap b = has(c) ? blurred(c) : null;
        if (b == null) return glassBackdrop(c, t);
        BitmapDrawable photo = new BitmapDrawable(c.getResources(), b);
        photo.setGravity(Gravity.FILL);
        int veil = t.isDark ? 0xD8141C28 : 0xE4FFFFFF;
        GradientDrawable wash = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { veil, veil });
        return new LayerDrawable(new Drawable[] { photo, wash });
    }

    public static Drawable glassBackdrop(Context c, Theme t) {
        if (has(c)) return new ColorDrawable(Color.TRANSPARENT);
        if (t.index == Theme.ANIME) {
            try { return c.getResources().getDrawable(R.drawable.bg_anime_sky); }
            catch (Exception ignored) { }
        }
        float w = c.getResources().getDisplayMetrics().widthPixels;
        // Follow the active theme: a fixed ice-blue base left a pale blue
        // band at the bottom of lavender/warm themes where the blooms fade.
        int top = t.isDark ? mix(t.solidPage, 0xFF000000, 0.06f)
                           : mix(t.solidPage, 0xFFFFFFFF, 0.14f);
        int bottom = t.isDark ? mix(t.solidPage, 0xFF000000, 0.14f)
                              : mix(t.solidPage, t.accent, 0.035f);
        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { top, bottom });
        GradientDrawable a = radial(alpha(t.accent,
                t.isDark ? 0x2E : 0x24), 0.12f, 0.10f, w * 0.95f, 0);
        GradientDrawable b = radial(alpha(t.primary,
                t.isDark ? 0x32 : 0x20), 0.94f, 0.80f, w * 0.85f, 0);
        return new LayerDrawable(new Drawable[] { base, a, b });
    }

    /**
     * A soft edge under a bar: its colour thinning out to nothing over a few
     * millimetres of the page. Real blur of live content is not available below
     * API 31 and is expensive above it, so the same impression is made with a
     * tint that falls off quickly: content travelling up dissolves into the bar
     * instead of being sliced by a hard border.
     */
    public static Drawable edgeFade(Theme t, int from) {
        int a = Math.max(0, Math.min(255, from));
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        alpha(t.primary, a),
                        alpha(t.primary, Math.round(a * 0.66f)),
                        alpha(t.primary, Math.round(a * 0.30f)),
                        alpha(t.primary, 0)
                });
    }

    /** Darker version of {@link #edgeFade} for photo covers (a soft shadow). */
    public static Drawable shadowFade(int color, int from) {
        int a = Math.max(0, Math.min(255, from));
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        alpha(color, a),
                        alpha(color, Math.round(a * 0.55f)),
                        alpha(color, Math.round(a * 0.22f)),
                        alpha(color, 0)
                });
    }

    /**
     * The drawer's own surface: the blurred wallpaper when there is one, a
     * theme aurora when there is not — both under a light (or dark) veil so
     * every label on top keeps its contrast. This is what fills the space
     * between the cards instead of a flat plate of colour.
     */
    public static Drawable drawerBackdrop(Context c, Theme t) {
        Bitmap blur = has(c) ? blurred(c) : null;
        Drawable base;
        int veilTop;
        int veilBottom;
        if (blur != null) {
            BitmapDrawable bd = new BitmapDrawable(c.getResources(), blur);
            bd.setGravity(Gravity.FILL);
            base = bd;
            // Nearly solid: the stage keeps animating behind the drawer, and
            // anything lighter let that motion — and her bubbles' text — show
            // through while the panel was being refilled after a profile sync.
            // Light enough for the Gaussian-blurred photo to read through:
            // the old 0xF2 veil effectively painted it out. Cards carry
            // their own opaque glass, so only the space around them is clear.
            veilTop = t.isDark ? 0xB61A2330 : 0xB6EEF6FF;
            veilBottom = t.isDark ? 0xC00E151E : 0xBEE1EEFB;
        } else {
            base = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] {
                            mix(t.dark, t.primary, 0.28f),
                            t.primary,
                            mix(t.primary, t.accent, 0.58f)
                    });
            veilTop = t.isDark ? 0xBC121922 : 0xC2EFF7FF;
            veilBottom = t.isDark ? 0xC40C1219 : 0xCCE1EDFA;
        }
        GradientDrawable veil = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { veilTop, veilBottom });

        // The theme-colour rendering: a TL→BR wash over the blur, so the
        // drawer's empty space belongs to whichever skin is active rather
        // than being a plain grey sheet.
        GradientDrawable wash = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                        alpha(t.dark, t.isDark ? 0x2A : 0x1A),
                        alpha(t.primary, t.isDark ? 0x3A : 0x2E),
                        alpha(mix(t.primary, t.accent, 0.6f),
                                t.isDark ? 0x32 : 0x26)
                });

        float w = c.getResources().getDisplayMetrics().widthPixels;
        GradientDrawable glowA = radial(alpha(t.accent, t.isDark ? 0x30 : 0x2E),
                0.16f, 0.08f, w * 0.95f, 0);
        GradientDrawable glowB = radial(alpha(t.primary, t.isDark ? 0x38 : 0x26),
                0.98f, 0.62f, w * 0.75f, 0);
        // The panel is a View inside the live page, not its own window. An
        // opaque floor keeps the scrolling chat behind from bleeding through
        // while the drawer is refilled; the blur above it is a static,
        // pre-blurred bitmap, so the frosted look survives without flicker.
        ColorDrawable floor = new ColorDrawable(
                t.isDark ? 0xFF0E151E : 0xFFF2F8FF);
        return new LayerDrawable(new Drawable[] {
                floor, base, veil, wash, glowA, glowB });
    }

    /** Warm ruled paper for the diary: cream by day, slate at night. */
    public static Drawable paper(Context c, Theme t, float radius) {
        radius = Ui.unifyRadius(c, radius);
        if (t.index == Theme.ANIME) return sketch(c, t, t.cardBg, radius, false);
        int base = t.isDark ? 0xFF1D242E : 0xFFFFFCF3;
        base = mix(base, t.accent, t.isDark ? 0.05f : 0.045f);
        GradientDrawable plate = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] {
                        mix(base, 0xFFFFFFFF, t.isDark ? 0.06f : 0.12f),
                        base,
                        mix(base, t.isDark ? 0xFF0B1017 : 0xFFB9A583, 0.10f)
                });
        plate.setCornerRadius(radius);
        plate.setStroke(1, t.isDark ? 0x24FFFFFF : 0x2E8A6B45);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { t.isDark ? 0x18FFFFFF : 0x38FFFFFF, 0x00FFFFFF });
        sheen.setCornerRadius(radius);
        return new LayerDrawable(new Drawable[] { plate, sheen });
    }

    /** Frosted floating dock: see-through, with a lit top edge. */
    public static Drawable dock(Context c, Theme t, float radius) {
        radius = Ui.unifyRadius(c, radius);
        GradientDrawable base = new GradientDrawable();
        if (has(c)) {
            base.setColor(alpha(t.cardBg, t.isDark ? 0x9C : 0xC2));
            base.setStroke(1, t.isDark ? 0x55FFFFFF : 0x8CFFFFFF);
        } else {
            base.setColor(alpha(t.cardBg, t.isDark ? 0xD8 : 0xD6));
            base.setStroke(1, t.isDark ? 0x33FFFFFF : 0x59FFFFFF);
        }
        base.setCornerRadius(radius);

        GradientDrawable glow = radial(alpha(t.primary, t.isDark ? 0x30 : 0x1C),
                0.5f, 1.05f, radius * 7f, radius);
        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { t.isDark ? 0x24FFFFFF : 0x3DFFFFFF, 0x00FFFFFF });
        sheen.setCornerRadius(radius);
        return new LayerDrawable(new Drawable[] {
                base, glow, sheen, specular(radius, t.isDark) });
    }

    // ------------------------------------------------- 动漫手绘卡片材质
    /**
     * 「动漫手绘」: manga-paper card — clean cream fill, a thin wandering ink
     * outline and a soft pink/violet watercolour halo. Matches the second
     * reference image. No artwork or wallpaper is replaced: every stroke is
     * computed from the view bounds so it scales to any card.
     */
    public static Drawable sketch(Context c, Theme t, int base, float radius,
                                  boolean strong) {
        float density = c.getResources().getDisplayMetrics().density;
        int fill = base;
        if (((fill >>> 24) & 0xFF) < 0xF0) fill = mix(fill, HanddrawnCardLayout.FILL, 0.72f);
        return new SketchDrawable(density, fill, radius, strong ? 1f : 0.9f);
    }

    /** Same hand-drawn plate for the small Ui.card() backgrounds. */
    public static Drawable sketchForUi(Context c, int fill, float radius) {
        return sketch(c, Theme.get(c), fill, radius, false);
    }

    private static final java.util.concurrent.atomic.AtomicInteger SKETCH_SEQ =
            new java.util.concurrent.atomic.AtomicInteger();

    private static final class SketchDrawable extends Drawable {
        private final float density;
        private final int base;
        private final float radius;
        private final float inkAlpha;
        // Cards of identical size used to pick the same offset colour. A
        // per-instance sequence rotates pink / blue / lavender / mint along
        // a list, as the hand-drawn spec asks.
        private final int colorSeq = SKETCH_SEQ.getAndIncrement();
        private int alpha = 255;

        SketchDrawable(float density, int base, float radius, float inkAlpha) {
            this.density = density;
            this.base = base;
            this.radius = radius;
            this.inkAlpha = inkAlpha;
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() < 12 || b.height() < 12) return;
            long seed = (long) b.width() * 73856093L
                    ^ (long) b.height() * 19349663L;
            int shadow = HanddrawnCardLayout.SHADOWS[
                    (int) Math.abs((seed + colorSeq)
                            % HanddrawnCardLayout.SHADOWS.length)];
            // paintCard() already insets for the ink stroke and the coloured
            // offset foot. Insetting here as well used to shrink the visible
            // plate ~10dp inside the view, so avatars and the bottom line of
            // text sat outside the drawn outline. Hand the real bounds over.
            RectF area = new RectF(b);
            int fill = withAlphaColor(base, alpha);
            int ink = withAlphaColor(HanddrawnCardLayout.INK,
                    (int) (0xE6 * inkAlpha * alpha / 255f));
            int shade = withAlphaColor(shadow,
                    (int) (0xF0 * inkAlpha * alpha / 255f));
            HanddrawnCardLayout.paintCard(canvas, area, density, fill, ink,
                    shade, seed);
        }

        private static int withAlphaColor(int color, int a) {
            a = Math.max(0, Math.min(255, a));
            return (a << 24) | (color & 0x00FFFFFF);
        }

        @Override public void setAlpha(int a) {
            alpha = a;
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter cf) {
            invalidateSelf();
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * Liquid-glass specular sweep: the diagonal band of light from the top-left
     * corner that reads as a curved, reflective surface. Because it is a plain
     * translucent gradient there is no shader, no RenderEffect and no per-frame
     * cost, yet it works on every API level and inherits the live theme colours.
     */
    private static Drawable specular(float radius, boolean dark) {
        GradientDrawable sweep = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                        dark ? 0x34FFFFFF : 0x52FFFFFF,
                        0x14FFFFFF,
                        0x00FFFFFF,
                        0x00FFFFFF,
                        dark ? 0x0AFFFFFF : 0x14FFFFFF
                });
        sweep.setCornerRadius(radius);
        return sweep;
    }

    /** Radial colour wash: fades to the same colour at zero alpha. */
    private static GradientDrawable radial(int color, float cx, float cy,
                                           float radiusPx, float corner) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientCenter(cx, cy);
        g.setGradientRadius(Math.max(1f, radiusPx));
        g.setColors(new int[] { color, color & 0x00FFFFFF });
        g.setCornerRadius(corner);
        return g;
    }

    /** Blend {@code b} into {@code a} by f (0..1); alpha stays opaque. */
    public static int mix(int a, int b, float f) {
        float g = 1f - f;
        int r = (int) (((a >> 16) & 0xFF) * g + ((b >> 16) & 0xFF) * f);
        int gg = (int) (((a >> 8) & 0xFF) * g + ((b >> 8) & 0xFF) * f);
        int bb = (int) ((a & 0xFF) * g + (b & 0xFF) * f);
        return 0xFF000000 | (r << 16) | (gg << 8) | bb;
    }

    /** Derive primary / dark / accent from a photo's average colour. */
    public static int[] tintFrom(Bitmap src) {
        if (src == null) return new int[] { 0, 0, 0 };
        int w = src.getWidth();
        int h = src.getHeight();
        long r = 0, g = 0, b = 0;
        int n = 0;
        int step = Math.max(1, Math.min(w, h) / 40);
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int c = src.getPixel(x, y);
                if (Color.alpha(c) < 128) continue;
                r += Color.red(c);
                g += Color.green(c);
                b += Color.blue(c);
                n++;
            }
        }
        if (n == 0) return new int[] { 0, 0, 0 };
        float[] hsv = new float[3];
        Color.RGBToHSV((int) (r / n), (int) (g / n), (int) (b / n), hsv);
        hsv[1] = Math.max(0.30f, Math.min(0.78f, hsv[1]));
        hsv[2] = Math.max(0.40f, Math.min(0.68f, hsv[2]));
        int primary = Color.HSVToColor(0xFF, hsv);
        int dark = Color.HSVToColor(0xFF, new float[] {
                hsv[0], Math.min(1f, hsv[1] * 1.05f), hsv[2] * 0.55f });
        int accent = Color.HSVToColor(0xFF, new float[] {
                hsv[0], hsv[1] * 0.72f, Math.min(0.92f, hsv[2] * 1.28f) });
        return new int[] { primary, dark, accent };
    }

    /**
     * Real backdrop blur for popup windows on Android 12+. Below that the
     * translucent liquid plate and its blooms carry the frosted look.
     */
    public static void blurWindow(android.view.Window w, Context c) {
        if (w == null || c == null) return;
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                android.view.WindowManager.LayoutParams lp = w.getAttributes();
                java.lang.reflect.Field f = lp.getClass()
                        .getField("blurBehindRadius");
                f.setInt(lp, Ui.dp(c, 80));
                w.setAttributes(lp);
            } catch (Throwable ignored) {
            }
        }
    }

    private static int alpha(int color, int a) {
        return (a << 24) | (color & 0x00FFFFFF);
    }
}
