package com.weavestars.app;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Download-directory helper that works on modern Android (scoped storage).
 *
 * Direct File writes to /sdcard/Download are blocked on Android 11+ for apps
 * without legacy storage, so API 29+ uses MediaStore.Downloads instead.
 */
public final class LocalFiles {
    private LocalFiles() {}

    public static String writeDownload(Context c, String name, String text) throws Exception {
        return writeDownloadBytes(c, name, text.getBytes(StandardCharsets.UTF_8),
                "application/json");
    }

    /** Write arbitrary bytes (e.g. a sticker ZIP) to Download on all Android versions. */
    public static String writeDownloadBytes(Context c, String name, byte[] data, String mime)
            throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE,
                    mime == null ? "application/octet-stream" : mime);
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = c.getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IllegalStateException("MediaStore 不接受这个文件");
            try {
                OutputStream os = c.getContentResolver().openOutputStream(uri);
                if (os == null) throw new IllegalStateException("打不开输出流");
                os.write(data);
                os.close();
            } catch (Exception e) {
                c.getContentResolver().delete(uri, null, null);
                throw e;
            }
            v.clear();
            v.put(MediaStore.Downloads.IS_PENDING, 0);
            c.getContentResolver().update(uri, v, null, null);
            return "Download/" + name;
        }
        File dst = new File(Environment.getExternalStorageDirectory(), "Download/" + name);
        FileOutputStream fo = new FileOutputStream(dst);
        fo.write(data);
        fo.close();
        return dst.getAbsolutePath();
    }

    /** Delete a same-named Download entry so MediaStore overwrites instead of "name (1)". */
    public static void deleteDownload(Context c, String name) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                String[] proj = {MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME};
                android.database.Cursor cur = c.getContentResolver().query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj,
                        MediaStore.Downloads.DISPLAY_NAME + "=?", new String[]{name}, null);
                if (cur != null) {
                    try {
                        while (cur.moveToNext()) {
                            long id = cur.getLong(0);
                            android.net.Uri uri = android.content.ContentUris.appendId(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI.buildUpon(), id).build();
                            c.getContentResolver().delete(uri, null, null);
                        }
                    } finally { cur.close(); }
                }
            } else {
                File f = new File(Environment.getExternalStorageDirectory(), "Download/" + name);
                if (f.exists()) f.delete();
            }
        } catch (Exception e) {
            LocalLog.error(c, "DOWNLOAD", e);
        }
    }

    /** Find the newest Download file whose name starts with prefix, read as text. */
    public static String readDownload(Context c, String prefix) {
        return readDownload(c, prefix, null);
    }

    /** Same, skipping one exact file name (e.g. the rolling auto-backup). */
    public static String readDownload(Context c, String prefix, String exclude) {
        if (Build.VERSION.SDK_INT >= 29) {
            String[] proj = {MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME};
            android.database.Cursor cur = c.getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, null, null,
                    MediaStore.Downloads.DATE_ADDED + " DESC");
            if (cur != null) {
                try {
                    while (cur.moveToNext()) {
                        String name = cur.getString(1);
                        if (name == null || !name.startsWith(prefix)) continue;
                        if (exclude != null && exclude.equals(name)) continue;
                        long id = cur.getLong(0);
                        Uri uri = android.content.ContentUris.appendId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI.buildUpon(), id).build();
                        InputStream is = c.getContentResolver().openInputStream(uri);
                        if (is == null) continue;
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
                        is.close();
                        return new String(out.toByteArray(), StandardCharsets.UTF_8);
                    }
                } catch (Exception e) {
                    LocalLog.error(c, "DOWNLOAD", e);
                } finally {
                    cur.close();
                }
            }
        }
        File dir = new File(Environment.getExternalStorageDirectory(), "Download");
        File[] files = dir.listFiles();
        File best = null;
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                if (!name.startsWith(prefix)) continue;
                if (exclude != null && exclude.equals(name)) continue;
                if (best == null || f.lastModified() > best.lastModified()) best = f;
            }
        }
        if (best == null) return null;
        try {
            FileInputStreamCompat in = new FileInputStreamCompat(best);
            return in.readAll();
        } catch (Exception e) {
            LocalLog.error(c, "DOWNLOAD", e);
            return null;
        }
    }

    private static final class FileInputStreamCompat {
        private final java.io.FileInputStream fi;
        FileInputStreamCompat(File f) throws Exception { fi = new java.io.FileInputStream(f); }
        String readAll() throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fi.read(buf)) > 0) out.write(buf, 0, n);
            fi.close();
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
