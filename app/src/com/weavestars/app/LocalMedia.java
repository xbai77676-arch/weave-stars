package com.weavestars.app;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Local media store replacing the cloud gateway's /media, /sticker,
 * /attachment and /api/v1/file endpoints after the cloud is shut down.
 * All files are flattened by basename into filesDir/media so old URLs
 * (https://.../media/foo.jpg, /sticker/foo.gif) resolve to one local file.
 */
public final class LocalMedia {
    private LocalMedia() {}

    public static final String IMPORT_ZIP = "/sdcard/Download/xlx_media.zip";

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "media");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static String basename(String pathOrUrl) {
        if (pathOrUrl == null) return "";
        String s = pathOrUrl.trim();
        int q = s.indexOf('?');
        if (q > 0) s = s.substring(0, q);
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) s = s.substring(slash + 1);
        return s;
    }

    /** Rewrite any cloud media URL into a local /media/<name> path. */
    public static String normalize(String url) {
        String name = basename(url);
        if (name.length() == 0) return url;
        return "/media/" + name;
    }

    public static File find(Context c, String pathOrUrl) {
        String name = basename(pathOrUrl);
        if (name.length() == 0) return null;
        File f = new File(dir(c), name);
        return f.exists() && f.length() > 0 ? f : null;
    }

    public static byte[] read(Context c, String pathOrUrl) {
        File f = find(c, pathOrUrl);
        if (f == null) return null;
        try {
            FileInputStream fi = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fi.read(buf)) > 0) out.write(buf, 0, n);
            fi.close();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    public static String save(Context c, String name, byte[] data) {
        String safe = basename(name);
        if (safe.length() == 0) safe = "file_" + System.currentTimeMillis();
        try {
            FileOutputStream fo = new FileOutputStream(new File(dir(c), safe));
            fo.write(data);
            fo.close();
            return "/media/" + safe;
        } catch (Exception e) {
            return "";
        }
    }

    public static String mime(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".3gp")) return "video/3gpp";
        return "image/jpeg";
    }

    /** Unpack xlx_media.zip (assets/ + attachments/) into filesDir/media. */
    public static String importZip(Context c) {
        File zip = new File(IMPORT_ZIP);
        if (!zip.exists()) return "没找到媒体包：把 xlx_media.zip 放到 Download 目录";
        int count = 0;
        long bytes = 0;
        try {
            ZipInputStream zin = new ZipInputStream(new FileInputStream(zip));
            ZipEntry e;
            byte[] buf = new byte[16384];
            while ((e = zin.getNextEntry()) != null) {
                if (count >= 3000 || bytes > 1073741824L)
                    throw new Exception("媒体包超出导入上限");
                if (e.isDirectory()) continue;
                String name = basename(e.getName());
                if (name.length() == 0 || name.startsWith(".")) continue;
                File out = new File(dir(c), name);
                FileOutputStream fo = new FileOutputStream(out);
                int n;
                while ((n = zin.read(buf)) > 0) {
                    fo.write(buf, 0, n);
                    bytes += n;
                    if (bytes > 1073741824L) {
                        fo.close();
                        throw new Exception("媒体包超出导入上限");
                    }
                }
                fo.close();
                zin.closeEntry();
                count++;
            }
            zin.close();
            return "已导入 " + count + " 个媒体文件（" + (bytes / 1048576) + " MB）";
        } catch (Exception ex) {
            return "导入失败：" + ex.getClass().getSimpleName() + " " + ex.getMessage();
        }
    }

    public static int count(Context c) {
        File[] fs = dir(c).listFiles();
        return fs == null ? 0 : fs.length;
    }
}
