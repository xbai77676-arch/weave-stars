package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Circular bot avatar with a local custom image and a text fallback.
 *
 * Every message bubble used to decode the very same avatar file again. A chat
 * with a hundred bubbles therefore did a hundred JPEG decodes, a hundred
 * BitmapShader allocations and held a hundred small bitmaps — the main reason
 * rebuilding a conversation stuttered and the CPU stayed warm. The circular
 * result is immutable, so all those ImageViews can share one decoded bitmap.
 */
public final class Avatar {

    /** A few hundred kilobytes is plenty for the handful of faces + sizes. */
    private static final LruCache<String, Bitmap> CIRCLES =
            new LruCache<String, Bitmap>(3 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    /**
     * Below this size the frame art turns to mush. Kept small so the drawer,
     * the home header and the chat bubbles all wear the same frame: the frame
     * is painted over the face and may overlap its rim, so the face never
     * shrinks just because a frame was switched on.
     */
    private static final int MIN_FRAMED_DP = 30;

    private Avatar() {}

    /** Call when any local photo is replaced, so the next draw decodes anew. */
    public static void invalidate() {
        CIRCLES.evictAll();
        Context c = WeaveStarsApp.appCtx;
        if (c != null) {
            android.content.SharedPreferences p = Store.p(c);
            long v = Math.max(System.currentTimeMillis(),
                    p.getLong("avatar_ver", 0L) + 1);
            p.edit().putLong("avatar_ver", v).apply();
        }
    }

    /** A view sized sizeDp x sizeDp that can be dropped into any LinearLayout. */
    public static View make(Context c, Theme t, int sizeDp,
                            String fallback, int bgColor) {
        return makeFor(c, t, sizeDp, fallback, bgColor, "");
    }

    /**
     * The 角色 of one conversation. Each of the two can carry her own
     * photo; the shared /avatar image is the fallback for any conversation
     * that has not been given one.
     */
    public static View makeFor(Context c, Theme t, int sizeDp,
                               String fallback, int bgColor, String convId) {
        int px = Ui.dp(c, sizeDp);
        String who = convId == null ? "" : convId;
        String path = who.length() == 0
                ? "" : Store.botAvatarPath(c, who);
        if (path.length() == 0) path = Store.avatarPath(c);
        int frame = Store.avatarFrame(c, who);
        if (sizeDp < MIN_FRAMED_DP) frame = 0;
        if (frame > 0) {
            // Full-size face first; the frame is drawn on top at the same px.
            Bitmap framed = path.length() > 0 ? circular(path, px) : null;
            return new FramedAvatar(c, t, px, framed, glyphOf(fallback, "星"),
                    bgColor, frame);
        }
        Bitmap bmp = path.length() > 0 ? circular(path, px) : null;
        if (bmp != null) {
            ImageView iv = new ImageView(c);
            iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bmp);
            return iv;
        }
        TextView tv = Ui.avatar(c, fallback,
                bgColor == 0 ? t.primary : bgColor,
                sizeDp, Math.max(10, sizeDp / 3));
        tv.setTextColor(Color.WHITE);
        return tv;
    }

    /** The phone owner's circle: their own photo, else the first letter. */
    public static View makeUser(Context c, Theme t, int sizeDp) {
        int px = Ui.dp(c, sizeDp);
        String path = Store.userAvatarPath(c);
        String name = Store.userNickname(c);
        String glyph = glyphOf(name, "我");
        int frame = Store.avatarFrame(c, "me");
        if (sizeDp < MIN_FRAMED_DP) frame = 0;
        if (frame > 0) {
            Bitmap framed = path.length() > 0 ? circular(path, px) : null;
            return new FramedAvatar(c, t, px, framed, glyph, t.primary, frame);
        }
        Bitmap bmp = path.length() > 0 ? circular(path, px) : null;
        if (bmp != null) {
            ImageView iv = new ImageView(c);
            iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bmp);
            return iv;
        }
        TextView tv = Ui.avatar(c, glyph, t.primary, sizeDp,
                Math.max(10, sizeDp / 3));
        tv.setTextColor(Color.WHITE);
        return tv;
    }

    public static String glyphOf(String source, String fallback) {
        if (source != null && source.length() > 0) {
            return source.substring(0, source.offsetByCodePoints(0, 1));
        }
        return fallback;
    }

    /**
     * One identity's avatar with a frame drawn on it, ignoring what is stored.
     * Used by the frame picker: each swatch is the real face with that frame,
     * which reads far better than a generic ring sample.
     */
    public static View preview(Context c, Theme t, int sizeDp, String fallback,
                               int bgColor, String who, int style) {
        int px = Ui.dp(c, sizeDp);
        String path;
        String glyph;
        if ("me".equals(who)) {
            path = Store.userAvatarPath(c);
            glyph = glyphOf(Store.userNickname(c), glyphOf(fallback, "我"));
        } else if (who == null || who.length() == 0) {
            path = Store.avatarPath(c);
            glyph = glyphOf(fallback, "星");
        } else {
            path = Store.botAvatarPath(c, who);
            if (path.length() == 0) path = Store.avatarPath(c);
            glyph = glyphOf(fallback, "星");
        }
        Bitmap photo = path.length() > 0 ? circular(path, px) : null;
        if (style <= 0) {
            if (photo != null) {
                ImageView iv = new ImageView(c);
                iv.setLayoutParams(new LinearLayout.LayoutParams(px, px));
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setImageBitmap(photo);
                return iv;
            }
            TextView tv = Ui.avatar(c, glyph, bgColor == 0 ? t.primary : bgColor,
                    sizeDp, Math.max(9, sizeDp / 3));
            tv.setTextColor(Color.WHITE);
            return tv;
        }
        return new FramedAvatar(c, t, px, photo, glyph, bgColor, style);
    }

    /**
     * Decode a file into a square, center-cropped circular bitmap.
     * The key carries the file's timestamp and size, so a replaced photo
     * invalidates itself without any caller having to remember to do it.
     */
    public static Bitmap circular(String path, int px) {
        if (path == null || path.length() == 0 || px <= 0) return null;
        try {
            File f = new File(path);
            if (!f.isFile()) return null;
            String cacheKey = path + "#" + px + "#" + f.lastModified()
                    + "#" + f.length();
            Bitmap hit = CIRCLES.get(cacheKey);
            if (hit != null && !hit.isRecycled()) return hit;

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int w = Math.max(1, bounds.outWidth);
            int h = Math.max(1, bounds.outHeight);
            int sample = 1;
            while (w / sample > px * 2 || h / sample > px * 2) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap src = BitmapFactory.decodeFile(path, opts);
            if (src == null) return null;

            Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            BitmapShader shader = new BitmapShader(
                    src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float scale = Math.max((float) px / src.getWidth(),
                                   (float) px / src.getHeight());
            Matrix matrix = new Matrix();
            matrix.setScale(scale, scale);
            matrix.postTranslate((px - src.getWidth() * scale) / 2f,
                                 (px - src.getHeight() * scale) / 2f);
            shader.setLocalMatrix(matrix);
            paint.setShader(shader);
            canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint);
            if (src != out) src.recycle();
            CIRCLES.put(cacheKey, out);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Circle-crop an already decoded bitmap to px x px, keeping its centre. */
    public static Bitmap circular(Bitmap src, int px) {
        if (src == null || px <= 0) return null;
        try {
            Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            BitmapShader shader = new BitmapShader(
                    src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float scale = Math.max((float) px / src.getWidth(),
                                   (float) px / src.getHeight());
            Matrix matrix = new Matrix();
            matrix.setScale(scale, scale);
            matrix.postTranslate((px - src.getWidth() * scale) / 2f,
                                 (px - src.getHeight() * scale) / 2f);
            shader.setLocalMatrix(matrix);
            paint.setShader(shader);
            canvas.drawCircle(px / 2f, px / 2f, px / 2f, paint);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /** Persist a picked avatar in app-private storage. Returns absolute path. */
    public static String saveLocal(Context c, byte[] jpeg) throws Exception {
        return write(c, "avatar.jpg", jpeg);
    }

    /** A photo belonging to just one of the two 角色. */
    public static String saveLocalFor(Context c, String convId, byte[] jpeg)
            throws Exception {
        String safe = (convId == null ? "main" : convId)
                .replaceAll("[^A-Za-z0-9_-]", "_");
        return write(c, "avatar_" + safe + ".jpg", jpeg);
    }

    /** The phone owner's photo lives beside 角色's, never on top of it. */
    public static String saveLocalUser(Context c, byte[] jpeg) throws Exception {
        return write(c, "user_avatar.jpg", jpeg);
    }

    /** Backdrop for the profile drawer's top half. */
    public static String saveDrawerCover(Context c, byte[] jpeg)
            throws Exception {
        return write(c, "drawer_cover.jpg", jpeg);
    }

    /** Photo behind her on the drawer's stage. */
    public static String saveStageBg(Context c, byte[] jpeg) throws Exception {
        return write(c, "stage_bg.jpg", jpeg);
    }

    /** Plain rectangular bitmap from a file, sampled down to maxSide. */
    public static Bitmap photo(String path, int maxSide) {
        if (path == null || path.length() == 0) return null;
        try {
            File f = new File(path);
            if (!f.isFile()) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int side = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (side > 0 && side / sample > maxSide) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Exception e) {
            return null;
        }
    }

    private static String write(Context c, String name, byte[] jpeg)
            throws Exception {
        File f = new File(c.getFilesDir(), name);
        FileOutputStream fos = new FileOutputStream(f);
        try {
            fos.write(jpeg);
            fos.flush();
        } finally {
            fos.close();
        }
        // Any of these files may be an avatar; dropping the tiny cache is
        // cheaper than tracking which name belongs to which face.
        invalidate();
        return f.getAbsolutePath();
    }
}
