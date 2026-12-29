package com.weavestars.app;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Saves a chat photo or video into the phone's gallery folders:
 *   /sdcard/Pictures/wavestars   (photos)
 *   /sdcard/Movies/wavestars     (videos)
 *
 * Android 10+ forbids creating an arbitrary top-level directory through
 * MediaStore.Files (only Download / Documents are allowed), so pictures and
 * videos go through the standard Images / Video collections instead. The
 * folders are created automatically on first save, existing files are never
 * overwritten, and saved items appear directly in the system gallery.
 */
public final class MediaSave {

    public static final String PICTURES_DIR =
            Environment.DIRECTORY_PICTURES + "/wavestars";
    public static final String VIDEOS_DIR =
            Environment.DIRECTORY_MOVIES + "/wavestars";
    public static final int REQ_WRITE = 0x5A01;

    private MediaSave() {}

    /** Only Android 9 and below need a runtime write permission. */
    public static boolean needsPermission(Context c) {
        return Build.VERSION.SDK_INT <= 28
                && c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    public static String[] writePermission() {
        return new String[] { android.Manifest.permission.WRITE_EXTERNAL_STORAGE };
    }

    public static void saveImage(Context c, File src, String suggested) {
        save(c, src, suggested, false);
    }

    public static void saveVideo(Context c, File src, String suggested) {
        save(c, src, suggested, true);
    }

    private static String dir(boolean video) {
        return video ? VIDEOS_DIR : PICTURES_DIR;
    }

    private static Uri collection(boolean video) {
        return video ? MediaStore.Video.Media.getContentUri("external")
                : MediaStore.Images.Media.getContentUri("external");
    }

    private static String mime(String name, boolean video) {
        if (video) return "video/mp4";
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    private static void save(Context c, File src, String suggested, boolean video) {
        if (src == null || !src.exists() || src.length() == 0) {
            toast(c, "这个文件在本机已经找不到了");
            return;
        }
        String name = uniqueName(c, suggested, video);
        String relDir = dir(video);
        String type = mime(name, video);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, type);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, relDir + "/");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = c.getContentResolver().insert(collection(video), v);
                if (uri == null) throw new IllegalStateException("无法创建目标文件");
                try {
                    OutputStream os = c.getContentResolver().openOutputStream(uri);
                    if (os == null) throw new IllegalStateException("打不开输出流");
                    copy(src, os);
                } catch (Exception e) {
                    try { c.getContentResolver().delete(uri, null, null); }
                    catch (Exception ignored) {}
                    throw e;
                }
                v.clear();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                c.getContentResolver().update(uri, v, null, null);
                MediaScannerConnection.scanFile(c,
                        new String[] { new File(Environment.getExternalStorageDirectory(),
                                relDir + "/" + name).getAbsolutePath() },
                        new String[] { type }, null);
            } else {
                File dir = new File(Environment.getExternalStorageDirectory(), relDir);
                if (!dir.exists() && !dir.mkdirs())
                    throw new IllegalStateException("无法创建 " + relDir + " 目录");
                File dst = new File(dir, name);
                FileOutputStream os = new FileOutputStream(dst);
                copy(src, os);
                MediaScannerConnection.scanFile(c, new String[] { dst.getAbsolutePath() },
                        new String[] { type }, null);
            }
            toast(c, "已保存到相册 " + relDir + "/" + name);
            LocalLog.record(c, "SAVE", relDir + "/" + name
                    + " bytes=" + src.length());
        } catch (Exception e) {
            LocalLog.error(c, "SAVE", e);
            toast(c, "保存失败：" + e.getMessage());
        }
    }

    private static void copy(File src, OutputStream os) throws Exception {
        InputStream in = new java.io.FileInputStream(src);
        byte[] buf = new byte[16384];
        try {
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { os.close(); } catch (Exception ignored) {}
        }
    }

    /** Keep the original name; add _1, _2 … rather than overwriting anything. */
    private static String uniqueName(Context c, String suggested, boolean video) {
        String ext = video ? ".mp4" : ".jpg";
        String base = suggested == null ? "" : suggested.trim();
        base = base.replace("/", "_").replace("\\", "_")
                .replace("\r", "").replace("\n", "");
        int dot = base.lastIndexOf('.');
        if (dot > 0 && dot < base.length() - 1) {
            String e = base.substring(dot).toLowerCase(Locale.US);
            if (!video || ChatMedia.isVideoName(e)
                    || e.equals(".jpg") || e.equals(".png")) {
                ext = e;
                base = base.substring(0, dot);
            }
        }
        if (base.length() == 0) base = (video ? "video_" : "image_")
                + System.currentTimeMillis();
        String candidate = base + ext;
        for (int i = 1; i < 100; i++) {
            if (!exists(c, candidate, video)) return candidate;
            candidate = base + "_" + i + ext;
        }
        return base + "_" + System.currentTimeMillis() + ext;
    }

    private static boolean exists(Context c, String name, boolean video) {
        String relDir = dir(video) + "/";
        if (Build.VERSION.SDK_INT >= 29) {
            android.database.Cursor cur = null;
            try {
                cur = c.getContentResolver().query(
                        collection(video),
                        new String[] { MediaStore.MediaColumns._ID },
                        MediaStore.MediaColumns.RELATIVE_PATH + "=? AND "
                                + MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[] { relDir, name }, null);
                return cur != null && cur.moveToFirst();
            } catch (Exception ignored) {
                return false;
            } finally {
                if (cur != null) {
                    try { cur.close(); } catch (Exception ignored) {}
                }
            }
        }
        return new File(Environment.getExternalStorageDirectory(),
                relDir + name).exists();
    }

    private static void toast(Context c, String s) {
        try {
            Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }
}
