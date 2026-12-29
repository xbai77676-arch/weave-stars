package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;

/**
 * Two-layer cache for pictures fetched from the gateway — 说说 photos, mood
 * stickers, anything served under /media or /sticker.
 *
 * <p>Memory first (decoded, so scrolling the feed never decodes twice), then
 * the file system (so reopening the app or the page does not re-download the
 * same picture). Keyed by the served path, which is already content-addressed
 * for stickers and timestamped for uploads.
 */
public final class ImageStore {

    /** Decoded frames kept in RAM; roughly a screenful or two of thumbnails. */
    private static final int MEM_KB = 12 * 1024;

    private static final LruCache<String, Bitmap> MEM =
            new LruCache<String, Bitmap>(MEM_KB) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    private ImageStore() {
    }

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "images");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static String key(String path) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] h = md.digest(String.valueOf(path).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "k" + String.valueOf(path).hashCode();
        }
    }

    /** Decoded copy held in RAM, or null. Never touches the disk. */
    public static Bitmap ram(String path) {
        return path == null ? null : MEM.get(path);
    }

    public static void keep(String path, Bitmap bmp) {
        if (path != null && bmp != null) MEM.put(path, bmp);
    }

    /** Decode from the disk cache (and remember it in RAM), or null. */
    public static Bitmap disk(Context c, String path) {
        if (path == null) return null;
        Bitmap hit = MEM.get(path);
        if (hit != null) return hit;
        File f = new File(dir(c), key(path));
        if (!f.isFile() || f.length() == 0) return null;
        try {
            Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (bmp != null) MEM.put(path, bmp);
            return bmp;
        } catch (Throwable t) {
            f.delete();
            return null;
        }
    }

    /** Called after a successful download. */
    public static void save(Context c, String path, byte[] data) {
        if (path == null || data == null || data.length == 0) return;
        try {
            File f = new File(dir(c), key(path));
            File tmp = new File(dir(c), key(path) + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(data);
            out.close();
            if (!tmp.renameTo(f)) {
                f.delete();
                tmp.renameTo(f);
            }
        } catch (Exception ignored) {
        }
    }

    /** Bytes used on disk, for the settings row. */
    public static long size(Context c) {
        long total = 0;
        File[] files = dir(c).listFiles();
        if (files == null) return 0;
        for (File f : files) total += f.length();
        return total;
    }

    /** Drop everything — RAM and disk. */
    public static void clear(Context c) {
        MEM.evictAll();
        File[] files = dir(c).listFiles();
        if (files != null) {
            for (File f : files) f.delete();
        }
    }

    public static String pretty(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format("%.1f MB", bytes / 1048576f);
    }
}
