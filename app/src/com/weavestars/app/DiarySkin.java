package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The background of the two big 日记 person cards on level 1.
 *
 * Since 3.4.3 the setting only paints those two cards. Slot 0 is no longer
 * "leave the old material alone": it is a theme-coloured gradient laid over
 * the same frosted plate the 动态 feed uses, so an untouched install follows
 * whichever theme is active. Slots 1..3 are built-in gradients and slot 4 is
 * a photo cropped to the card ratio.
 *
 * Level-2 dated entry cards deliberately do NOT read this preference any
 * more: they keep the ruled-paper look from 3.4.1 so the diary text stays a
 * quiet, readable page no matter how loud the cover cards get.
 */
public final class DiarySkin {

    public static final int DEFAULT = 0;
    public static final int CUSTOM = 4;

    public static final String[] NAMES = {
        "跟随主题", "晨雾蓝", "樱雪粉", "暮光紫", "我的照片"
    };

    /** { light top-left, light bottom-right, dark top-left, dark bottom-right }. */
    private static final int[][] COLORS = {
        { 0xFFDCEBFF, 0xFFF4FAFF, 0xFF234A72, 0xFF14273E },
        { 0xFFFFE1EC, 0xFFFFF7FA, 0xFF532B3E, 0xFF281726 },
        { 0xFFE9E0FF, 0xFFF8F3FF, 0xFF3C3068, 0xFF201A3B },
    };

    private static final String PREF = "diary_card_skin";
    private static final String PHOTO = "diary_card_bg.jpg";

    /** One decoded, rounded copy is shared by every card on screen. */
    private static Bitmap cachedPhoto;
    private static String cachedStamp = "";

    private DiarySkin() {}

    public static int current(Context c) {
        int i = Store.p(c).getInt(PREF, DEFAULT);
        if (i < 0 || i > CUSTOM) return DEFAULT;
        if (i == CUSTOM && !hasPhoto(c)) return DEFAULT;
        return i;
    }

    public static void set(Context c, int i) {
        if (i < 0 || i > CUSTOM) i = DEFAULT;
        if (i == CUSTOM && !hasPhoto(c)) i = DEFAULT;
        Store.p(c).edit().putInt(PREF, i).apply();
    }

    public static File photoFile(Context c) {
        return new File(c.getFilesDir(), PHOTO);
    }

    public static boolean hasPhoto(Context c) {
        File f = photoFile(c);
        return f.isFile() && f.length() > 0;
    }

    /** Save the cropped JPEG and make it the active skin. */
    public static boolean savePhoto(Context c, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return false;
        FileOutputStream out = null;
        try {
            out = c.openFileOutput(PHOTO, Context.MODE_PRIVATE);
            out.write(jpeg);
            out.flush();
            cachedPhoto = null;
            cachedStamp = "";
            set(c, CUSTOM);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (Exception ignored) {}
        }
    }

    /** Drop the custom photo; the theme-following slot becomes active. */
    public static void clear(Context c) {
        try { photoFile(c).delete(); } catch (Exception ignored) {}
        cachedPhoto = null;
        cachedStamp = "";
        set(c, DEFAULT);
    }

    /** Level-1 person card: theme glass, always following the active theme. */
    public static Drawable person(Context c, Theme t) {
        return themed(c, t, Ui.dockR(c));
    }

    /** Level-2 entry card: the ruled-paper page from 3.4.1, always. */
    public static Drawable entry(Context c, Theme t) {
        return Glass.paper(c, t, Ui.dp(c, 16));
    }

    /** Small swatch for the settings picker. */
    public static Drawable preview(Context c, Theme t, int idx) {
        float r = Ui.dockR(c);
        if (idx == DEFAULT) return themed(c, t, r);
        Drawable d = skin(c, t, idx == CUSTOM && !hasPhoto(c) ? DEFAULT : idx, r);
        return d != null ? d : themed(c, t, r);
    }

    /**
     * Slot 0. The same frosted plate as a 动态 post, with a three-stop wash
     * of the active theme's dark / primary / accent so switching themes also
     * recolours the diary covers. The wash stays translucent: the plate's
     * highlight and the text colour both survive.
     */
    private static Drawable themed(Context c, Theme t, float radius) {
        Drawable plate = Glass.liquid(c, t, radius);
        GradientDrawable wash = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[] {
                        Ui.withAlpha(t.dark, t.isDark ? 0x66 : 0x1E),
                        Ui.withAlpha(t.primary, t.isDark ? 0x16 : 0x34),
                        Ui.withAlpha(t.accent, t.isDark ? 0x10 : 0x24)
                });
        wash.setCornerRadius(radius);
        GradientDrawable rim = new GradientDrawable();
        rim.setCornerRadius(radius);
        rim.setStroke(1, t.isDark ? 0x30FFFFFF : 0x55FFFFFF);
        return new LayerDrawable(new Drawable[] { plate, wash, rim });
    }

    /** @return null for slot 0: the caller falls back to {@link #themed}. */
    private static Drawable skin(Context c, Theme t, int idx, float radius) {
        if (idx == DEFAULT) return null;

        Drawable base;
        if (idx >= 1 && idx <= 3) {
            int[] q = COLORS[idx - 1];
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[] { t.isDark ? q[2] : q[0],
                                t.isDark ? q[3] : q[1] });
            g.setCornerRadius(radius);
            base = g;
        } else if (idx == CUSTOM) {
            Bitmap b = roundedPhoto(c, radius);
            if (b == null) return null;
            BitmapDrawable bd = new BitmapDrawable(c.getResources(), b);
            bd.setGravity(android.view.Gravity.FILL);
            base = bd;
        } else {
            return null;
        }

        // The veil is the contrast guarantee: light themes get a white wash,
        // the night palette a dark one. Both keep the skin visible.
        int veil = t.isDark ? 0x66101A26 : 0x3AFFFFFF;
        GradientDrawable v = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { veil, veil });
        v.setCornerRadius(radius);
        GradientDrawable rim = new GradientDrawable();
        rim.setCornerRadius(radius);
        rim.setStroke(1, t.isDark ? 0x40FFFFFF : 0x66FFFFFF);
        return new LayerDrawable(new Drawable[] { base, v, rim });
    }

    /**
     * Decode once per file change, then clip to a rounded rectangle at the
     * card's own radius. A diary with 40 entries must not decode 40 bitmaps.
     */
    private static Bitmap roundedPhoto(Context c, float radius) {
        File f = photoFile(c);
        if (!f.isFile()) return null;
        String stamp = f.getAbsolutePath() + "#" + f.lastModified()
                + "#" + f.length() + "#" + Math.round(radius);
        if (cachedPhoto != null && !cachedPhoto.isRecycled()
                && stamp.equals(cachedStamp)) return cachedPhoto;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            int w = bounds.outWidth, h = bounds.outHeight;
            if (w <= 0 || h <= 0) return null;
            // A 1200px-wide plate is plenty for a phone screen and keeps the
            // decoded bitmap under ~5 MB even on a tall photo.
            int sample = 1;
            while (w / sample > 1200) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            opt.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap src = BitmapFactory.decodeFile(f.getAbsolutePath(), opt);
            if (src == null) return null;

            Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(),
                    Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            RectF box = new RectF(0, 0, out.getWidth(), out.getHeight());
            cv.drawRoundRect(box, radius, radius, p);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
            cv.drawBitmap(src, 0, 0, p);
            if (src != out) src.recycle();
            cachedPhoto = out;
            cachedStamp = stamp;
            return out;
        } catch (Exception e) {
            return null;
        } catch (OutOfMemoryError e) {
            cachedPhoto = null;
            return null;
        }
    }

    /** The crop box ratio used by the settings picker (a wide diary card). */
    public static float aspect() { return 1.65f; }
}
