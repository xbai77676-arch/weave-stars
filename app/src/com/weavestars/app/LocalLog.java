package com.weavestars.app;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Append-only diagnostic log for the phone-local brain.
 *
 * Records every tool call (name + arguments + result), every local write
 * (diary / mood / memory / moment / starmap), every model request outcome and
 * every error, so a bad reply or missing diary can be traced without guessing.
 * Stored at filesDir/xlx_local.log and mirrored to Download on export.
 */
public final class LocalLog {
    private static final String TAG = "XLX-LOCAL";
    private static final String NAME = "xlx_local.log";
    private static final int MAX_BYTES = 1024 * 1024;
    private static final Object LOCK = new Object();

    private LocalLog() {}

    public static void record(Context c, String tag, String msg) {
        if (c == null) return;
        String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.CHINA)
                .format(new Date()) + " [" + tag + "] " + oneLine(msg);
        Log.d(TAG, line);
        File f = new File(c.getFilesDir(), NAME);
        synchronized (LOCK) {
            try {
                if (f.length() > MAX_BYTES) trim(f);
                FileOutputStream fo = new FileOutputStream(f, true);
                fo.write((line + "\n").getBytes("UTF-8"));
                fo.close();
            } catch (Exception ignored) {}
        }
    }

    public static void error(Context c, String tag, Throwable t) {
        String s = t == null ? "unknown error" : t.getClass().getSimpleName()
                + ": " + t.getMessage();
        if (t != null && t.getStackTrace().length > 0) {
            StackTraceElement top = t.getStackTrace()[0];
            s += " @" + top.getFileName() + ":" + top.getLineNumber();
        }
        record(c, "ERR/" + tag, s);
    }

    public static void tool(Context c, String name, String args, String result) {
        record(c, "TOOL", name + " args=" + clip(args, 500)
                + " -> " + clip(result, 400));
    }

    public static void write(Context c, String what, String who, String content) {
        record(c, "WRITE/" + what, who + " :: " + clip(content, 600));
    }

    /** Export the log to /sdcard/Download/xlx_local.log; returns status text. */
    public static String export(Context c) {
        try {
            File src = new File(c.getFilesDir(), NAME);
            if (!src.exists()) return "还没有运行日志";
            byte[] buf = readAll(src);
            String path = LocalFiles.writeDownload(c, NAME,
                    new String(buf, "UTF-8"));
            return "已导出 " + path + "（" + buf.length + " 字节）";
        } catch (Exception e) {
            return "导出失败：" + e.getMessage();
        }
    }

    /** Last N lines, for an in-app preview. */
    public static String tail(Context c, int lines) {
        try {
            File f = new File(c.getFilesDir(), NAME);
            if (!f.exists()) return "还没有运行日志";
            String[] all = new String(readAll(f), "UTF-8").split("\n");
            int from = Math.max(0, all.length - lines);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < all.length; i++) sb.append(all[i]).append("\n");
            return sb.toString();
        } catch (Exception e) {
            return "读取失败：" + e.getMessage();
        }
    }

    private static void trim(File f) throws Exception {
        byte[] buf = readAll(f);
        int start = Math.max(0, buf.length - MAX_BYTES / 2);
        while (start < buf.length && buf[start] != '\n') start++;
        if (start < buf.length) start++;
        if (start >= buf.length) { f.delete(); return; }
        FileOutputStream fo = new FileOutputStream(f, false);
        fo.write(buf, start, buf.length - start);
        fo.close();
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream fi = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = fi.read(buf)) > 0) out.write(buf, 0, n);
        fi.close();
        return out.toByteArray();
    }

    private static String clip(String s, int max) {
        String t = s == null ? "" : s.replace("\r", " ").replace("\n", "\\n");
        return t.length() > max ? t.substring(0, max) + "…" : t;
    }

    private static String oneLine(String s) {
        return clip(s, 1500);
    }
}
