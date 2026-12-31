package com.weavestars.app;

import android.content.Context;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Locale;

/**
 * Voice notes and attached files both live in the app's own storage and are
 * referenced from the conversation by a small token in the message text.
 * The token is what makes them survive a restart: the very same history
 * painter that draws a sentence draws a voice bubble or a file card.
 *
 *   [VOICE]&lt;milliseconds&gt;|&lt;stored file name&gt;
 *   [FILE]&lt;bytes&gt;|&lt;stored file name&gt;|&lt;original display name&gt;
 *   [VIDEO]&lt;stored mp4 name&gt;|&lt;cover jpg name&gt;
 *
 * Absolute paths are never stored — only the file name under filesDir().
 */
public final class ChatMedia {

    public static final String VOICE = "[VOICE]";
    public static final String FILE = "[FILE]";
    public static final String VIDEO = "[VIDEO]";

    private ChatMedia() {}

    public static boolean isVoice(String text) {
        return text != null && text.startsWith(VOICE);
    }

    public static boolean isFile(String text) {
        return text != null && text.startsWith(FILE);
    }

    public static boolean isVideo(String text) {
        return text != null && text.startsWith(VIDEO);
    }

    /** {stored mp4 name, cover jpg name} — cover may be empty. */
    public static String[] videoParts(String token) {
        if (!isVideo(token)) return null;
        String[] p = token.substring(VIDEO.length()).split("\\|", 2);
        if (p.length == 0 || p[0].length() == 0) return null;
        return new String[] { p[0], p.length > 1 ? p[1] : "" };
    }

    public static String voiceToken(long durationMs, String stored) {
        return VOICE + durationMs + "|" + stored;
    }

    public static String fileToken(long size, String stored, String display) {
        return FILE + size + "|" + stored + "|"
                + (display == null ? "" : display.replace("|", "｜"));
    }

    /** {stored name, duration in ms} — or null when the token is malformed. */
    public static String[] voiceParts(String token) {
        if (!isVoice(token)) return null;
        String[] p = token.substring(VOICE.length()).split("\\|", 2);
        if (p.length != 2) return null;
        return new String[] { p[1], p[0] };
    }

    /** {stored name, original name, size in bytes} */
    public static String[] fileParts(String token) {
        if (!isFile(token)) return null;
        String[] p = token.substring(FILE.length()).split("\\|", 3);
        if (p.length != 3) return null;
        return new String[] { p[1], p[2], p[0] };
    }

    public static File voiceDir(Context c) {
        File d = new File(c.getFilesDir(), "voices");
        d.mkdirs();
        return d;
    }

    public static File fileDir(Context c) {
        File d = new File(c.getFilesDir(), "files_sent");
        d.mkdirs();
        return d;
    }

    /** Generated pictures and videos live in their own folder, and are backed up. */
    public static File generatedDir(Context c) {
        File d = new File(c.getFilesDir(), "generated");
        d.mkdirs();
        return d;
    }

    public static File generated(Context c, String stored) {
        if (stored == null || stored.length() == 0
                || stored.contains("/") || stored.contains("\\")) return null;
        return new File(generatedDir(c), stored);
    }

    /** Resolve a stored picture whichever app folder actually holds it.
     *  Generated art goes to generated/, gateway photos and sent photos go to
     *  the files root or files_sent/. Always prefer an existing file. */
    public static File image(Context c, String stored) {
        if (stored == null || stored.length() == 0
                || stored.contains("/") || stored.contains("\\")) return null;
        File[] candidates = {
            new File(generatedDir(c), stored),
            new File(c.getFilesDir(), stored),
            new File(fileDir(c), stored),
            new File(LocalMedia.dir(c), stored)
        };
        for (File f : candidates) if (f.exists()) return f;
        return null;
    }

    public static boolean isVideoName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        return n.endsWith(".mp4") || n.endsWith(".mkv") || n.endsWith(".webm")
                || n.endsWith(".mov") || n.endsWith(".avi") || n.endsWith(".m4v");
    }

    public static File voice(Context c, String stored) {
        if (stored == null || stored.length() == 0
                || stored.contains("/") || stored.contains("\\")) return null;
        return new File(voiceDir(c), stored);
    }

    public static File file(Context c, String stored) {
        if (stored == null || stored.length() == 0
                || stored.contains("/") || stored.contains("\\")) return null;
        return new File(fileDir(c), stored);
    }

    /** Keep the extension for the system viewer, but never trust the name. */
    public static String safeName(String display) {
        String ext = "";
        int dot = display == null ? -1 : display.lastIndexOf('.');
        if (dot >= 0 && dot < display.length() - 1) {
            ext = display.substring(dot).toLowerCase(Locale.US)
                    .replaceAll("[^a-z0-9.]", "");
            if (ext.length() > 10) ext = "";
        }
        return "f" + System.currentTimeMillis() + "_"
                + Math.abs(display == null ? 0 : display.hashCode()) + ext;
    }

    /**
     * Copy a content Uri (the in-app file picker hands one over, exactly like
     * the album does) into our own storage so the bubble still works after the
     * source is moved or deleted.
     */
    public static File save(Context c, Uri uri, String display) throws Exception {
        String stored = safeName(display);
        File out = file(c, stored);
        InputStream in = c.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("打不开这个文件");
        FileOutputStream os = new FileOutputStream(out);
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        try {
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                total += n;
                if (total > 40L * 1024 * 1024)
                    throw new Exception("文件超过 40 MB，换个小一点的");
            }
        } catch (Exception e) {
            out.delete();          // never leave a half-copied file behind
            throw e;
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { os.close(); } catch (Exception ignored) {}
        }
        return out;
    }

    public static String humanSize(long n) {
        if (n < 1024) return n + " B";
        if (n < 1024 * 1024)
            return String.format(Locale.getDefault(), "%.1f KB", n / 1024f);
        return String.format(Locale.getDefault(), "%.1f MB",
                n / (1024f * 1024f));
    }

    public static String humanDuration(long ms) {
        long s = Math.max(1, (ms + 500) / 1000);
        return s + "″";
    }

    public static boolean isTextual(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        return n.endsWith(".txt") || n.endsWith(".md")
                || n.endsWith(".json") || n.endsWith(".csv")
                || n.endsWith(".log") || n.endsWith(".xml")
                || n.endsWith(".html") || n.endsWith(".htm")
                || n.endsWith(".yaml") || n.endsWith(".yml")
                || n.endsWith(".ini") || n.endsWith(".conf")
                || n.endsWith(".properties") || n.endsWith(".sql")
                || n.endsWith(".java") || n.endsWith(".kt")
                || n.endsWith(".py") || n.endsWith(".js")
                || n.endsWith(".ts") || n.endsWith(".css")
                || n.endsWith(".sh") || n.endsWith(".bat")
                || n.endsWith(".gradle") || n.endsWith(".srt")
                || n.endsWith(".vtt") || n.endsWith(".tex")
                || n.endsWith(".docx");
    }

    public static boolean isImage(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        return n.endsWith(".png") || n.endsWith(".jpg")
                || n.endsWith(".jpeg") || n.endsWith(".gif")
                || n.endsWith(".webp") || n.endsWith(".bmp");
    }

    /**
     * Read a text-ish file so 角色 can actually see what was sent. The
     * gateway only carries text, so the phone extracts it here: UTF-8 first,
     * GBK as a fallback for the Chinese text files Windows keeps producing.
     */
    public static String readText(File f, int limit) {
        if (f == null) return "";
        if (f.getName().toLowerCase(Locale.US).endsWith(".docx"))
            return readDocx(f, limit);
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int cap = 1024 * 1024;
            while ((n = in.read(buf)) > 0 && bos.size() < cap)
                bos.write(buf, 0, Math.min(n, cap - bos.size()));
            in.close();
            byte[] raw = bos.toByteArray();
            String text = new String(raw, Charset.forName("UTF-8"));
            int bad = 0;
            for (int i = 0; i < text.length(); i++) {
                if (text.charAt(i) == '\uFFFD') bad++;
            }
            if (bad > 4) text = new String(raw, Charset.forName("GBK"));
            text = text.replace("\r\n", "\n");
            if (text.length() > limit)
                text = text.substring(0, limit) + "\n…（后面省略）";
            return text;
        } catch (Exception e) {
            return "";
        }
    }

    /** DOCX is just a zip: pull the plain words out of word/document.xml. */
    private static String readDocx(File f, int limit) {
        try {
            java.util.zip.ZipFile z = new java.util.zip.ZipFile(f);
            java.util.zip.ZipEntry e = z.getEntry("word/document.xml");
            if (e == null) { z.close(); return ""; }
            InputStream in = z.getInputStream(e);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            final int maxXml = 8 * 1024 * 1024;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxXml) { in.close(); z.close(); return ""; }
                bos.write(buf, 0, n);
            }
            in.close();
            z.close();
            String xml = new String(bos.toByteArray(),
                    Charset.forName("UTF-8"));
            String text = xml.replace("</w:p>", "\n")
                    .replace("</w:tr>", "\n")
                    .replaceAll("<[^>]+>", "")
                    .replace("&amp;", "&").replace("&lt;", "<")
                    .replace("&gt;", ">").replace("&quot;", "\"")
                    .replace("&#39;", "'").trim();
            if (text.length() > limit)
                text = text.substring(0, limit) + "\n…（后面省略）";
            return text;
        } catch (Exception e) {
            return "";
        }
    }

    public static String mime(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".txt") || n.endsWith(".md")
                || n.endsWith(".log") || n.endsWith(".csv"))
            return "text/plain";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".xml") || n.endsWith(".html"))
            return "text/xml";
        if (n.endsWith(".zip") || n.endsWith(".rar")
                || n.endsWith(".7z")) return "application/zip";
        if (n.endsWith(".mp3") || n.endsWith(".m4a")
                || n.endsWith(".aac")) return "audio/*";
        if (n.endsWith(".mp4") || n.endsWith(".mkv")) return "video/*";
        if (n.endsWith(".doc") || n.endsWith(".docx"))
            return "application/msword";
        if (n.endsWith(".xls") || n.endsWith(".xlsx"))
            return "application/vnd.ms-excel";
        return "application/octet-stream";
    }
}
