package com.weavestars.app;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Phone-local sticker library. Import PNG/JPG/WEBP/BMP/GIF images (single,
 * multiple or ZIP) into filesDir/stickers with a JSON index for tags and
 * categories. Stickers are never uploaded and are excluded from backups.
 *
 * Sending reuses the existing [IMAGE]name.ext local bubble pipeline: a copy
 * is placed in filesDir/media under the reserved stk_ prefix so the chat
 * renderer, notifications and unread logic stay untouched.
 */
public final class StickerStore {
    private StickerStore() {}

    public static final String DIR = "stickers";
    private static final String INDEX = "stickers.json";
    private static final String SENT_PREFIX = "stk_";
    private static final long MAX_SINGLE = 8L * 1024 * 1024;
    private static final int MAX_COUNT = 500;
    private static final String[] EXTS = {
            ".png", ".jpg", ".jpeg", ".webp", ".bmp", ".gif"
    };

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File indexFile(Context c) {
        return new File(dir(c), INDEX);
    }

    public static String ext(String name) {
        if (name == null) return "";
        String n = name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        return dot < 0 ? "" : n.substring(dot);
    }

    public static boolean supported(String name) {
        String e = ext(name);
        for (int i = 0; i < EXTS.length; i++) if (EXTS[i].equals(e)) return true;
        return false;
    }

    public static boolean isGif(String name) {
        return ".gif".equals(ext(name));
    }

    public static JSONArray all(Context c) {
        JSONArray arr = new JSONArray();
        try {
            File f = indexFile(c);
            if (f.isFile()) {
                String raw = readText(f);
                if (raw.trim().startsWith("[")) arr = new JSONArray(raw);
            }
        } catch (Exception ignored) {}
        // Re-sync against files on disk: a deleted file must not show up.
        JSONArray clean = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String fn = o.optString("file", "");
            if (fn.length() == 0 || fn.contains("..") || fn.contains("/")) continue;
            File f = new File(dir(c), fn);
            if (f.isFile() && f.length() > 0) clean.put(o);
        }
        if (clean.length() != arr.length()) save(c, clean);
        return clean;
    }

    private static void save(Context c, JSONArray arr) {
        try {
            FileOutputStream fo = new FileOutputStream(indexFile(c));
            fo.write(arr.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Exception ignored) {}
    }

    private static String readText(File f) throws Exception {
        FileInputStream fi = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = fi.read(buf)) > 0) out.write(buf, 0, n);
        fi.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    private static byte[] readBytes(InputStream in, long max) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) throw new IllegalStateException("单张表情包请控制在 8MB 以内");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    /** Magic-byte check so a renamed file never breaks the chat renderer. */
    private static boolean looksLikeImage(String name, byte[] b) {
        String e = ext(name);
        if (b.length < 12) return false;
        if (".png".equals(e))
            return b[0] == (byte) 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
        if (".gif".equals(e))
            return b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8';
        if (".jpg".equals(e) || ".jpeg".equals(e))
            return b[0] == (byte) 0xFF && b[1] == (byte) 0xD8 && b[2] == (byte) 0xFF;
        if (".webp".equals(e))
            return b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
        if (".bmp".equals(e)) return b[0] == 'B' && b[1] == 'M';
        return false;
    }

    private static String md5(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(b);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                int v = d[i] & 0xFF;
                sb.append((char) ("0123456789abcdef".charAt(v >> 4)));
                sb.append((char) ("0123456789abcdef".charAt(v & 0x0F)));
            }
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /** Default tag is the file's stem, which doubles as the role's search keyword. */
    public static String stem(String name) {
        if (name == null) return "";
        String n = LocalMedia.basename(name);
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    /** Add one validated image; returns "" on success, otherwise a human message. */
    public static String addBytes(Context c, String name, byte[] data,
                                  String tag, String cat) {
        return addBytes(c, name, data, tag, cat, null);
    }

    /** Same, with an optional original display name (used when restoring a pack). */
    public static String addBytes(Context c, String name, byte[] data,
                                  String tag, String cat, String origName) {
        if (data == null || data.length == 0) return "空文件";
        if (data.length > MAX_SINGLE) return "文件超过 8MB";
        String safe = LocalMedia.basename(name);
        if (!supported(safe)) return "格式不支持：" + safe;
        if (!looksLikeImage(safe, data)) return "文件内容与扩展名不符：" + safe;
        JSONArray arr = all(c);
        String sum = md5(data);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && sum.length() > 0 && sum.equals(o.optString("md5", "")))
                return "DUPLICATE:" + safe;
        }
        if (arr.length() >= MAX_COUNT) return "表情包最多 " + MAX_COUNT + " 张，请先清理";
        String id = "s" + System.currentTimeMillis() + "_"
                + Integer.toHexString((int) (Math.abs(sum.hashCode()) % 65536));
        String fn = id + ext(safe);
        try {
            FileOutputStream fo = new FileOutputStream(new File(dir(c), fn));
            fo.write(data);
            fo.close();
        } catch (Exception e) {
            return "保存失败：" + e.getMessage();
        }
        String display = origName == null || origName.trim().length() == 0
                ? safe : LocalMedia.basename(origName);
        String t = tag == null || tag.trim().length() == 0 ? stem(display) : tag.trim();
        String k = cat == null || cat.trim().length() == 0 ? "默认" : cat.trim();
        if (t.length() > 40) t = t.substring(0, 40);
        if (k.length() > 24) k = k.substring(0, 24);
        try {
            JSONObject o = new JSONObject();
            o.put("id", id).put("file", fn).put("name", display)
             .put("tag", t).put("cat", k).put("md5", sum)
             .put("ts", System.currentTimeMillis());
            arr.put(o);
            save(c, arr);
        } catch (Exception ignored) {}
        return "";
    }

    /** Import one or more picked image URIs and/or .zip packages. */
    public static String importUris(Context c, List<Uri> uris) {
        int added = 0, dup = 0, failed = 0, skipped = 0;
        String firstError = "";
        for (int i = 0; uris != null && i < uris.size(); i++) {
            Uri u = uris.get(i);
            if (u == null) continue;
            String nm = displayName(c, u);
            try {
                if (".zip".equals(ext(nm))) {
                    int[] r = importZip(c, u);
                    added += r[0]; dup += r[1]; failed += r[2]; skipped += r[3];
                } else {
                    InputStream in = c.getContentResolver().openInputStream(u);
                    if (in == null) { failed++; continue; }
                    byte[] b = readBytes(in, MAX_SINGLE);
                    in.close();
                    String res = addBytes(c, nm, b, "", "");
                    if (res.isEmpty()) added++;
                    else if (res.startsWith("DUPLICATE:")) dup++;
                    else { failed++; if (firstError.length() == 0) firstError = res; }
                }
            } catch (Exception e) {
                failed++;
                if (firstError.length() == 0) firstError = e.getMessage();
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("导入完成：新增 ").append(added).append(" 张");
        if (dup > 0) sb.append("，跳过重复 ").append(dup).append(" 张");
        if (skipped > 0) sb.append("，忽略不支持 ").append(skipped).append(" 个");
        if (failed > 0) sb.append("，失败 ").append(failed).append(" 个");
        if (firstError != null && firstError.length() > 0)
            sb.append("（").append(firstError).append("）");
        return sb.toString();
    }

    /** [added, duplicates, failed, skipped] */
    private static int[] importZip(Context c, Uri uri) throws Exception {
        int[] r = new int[4];
        InputStream raw = c.getContentResolver().openInputStream(uri);
        if (raw == null) { r[2]++; return r; }
        ZipInputStream zin = new ZipInputStream(raw);
        // Two passes over the stream: first read the pack's index so tags and
        // categories survive a backup/restore round trip, then import images.
        Map<String, JSONObject> meta = new HashMap<String, JSONObject>();
        byte[] buf = new byte[8192];
        ZipEntry e;
        while ((e = zin.getNextEntry()) != null) {
            if (!e.isDirectory() && "stickers.json".equals(LocalMedia.basename(e.getName()))) {
                try {
                    ByteArrayOutputStream jout = new ByteArrayOutputStream();
                    int n;
                    while ((n = zin.read(buf)) > 0) jout.write(buf, 0, n);
                    JSONArray idx = new JSONArray(new String(jout.toByteArray(), "UTF-8"));
                    for (int i = 0; i < idx.length(); i++) {
                        JSONObject o = idx.optJSONObject(i);
                        if (o == null) continue;
                        String fn = o.optString("file", "");
                        if (fn.length() > 0) meta.put(fn, o);
                    }
                } catch (Exception ignored) {}
            }
            zin.closeEntry();
        }
        zin.close();

        InputStream again = c.getContentResolver().openInputStream(uri);
        if (again == null) return r;
        zin = new ZipInputStream(again);
        while ((e = zin.getNextEntry()) != null) {
            if (e.isDirectory()) { zin.closeEntry(); continue; }
            String nm = LocalMedia.basename(e.getName());
            if (nm.length() == 0 || nm.startsWith(".") || "stickers.json".equals(nm)) {
                zin.closeEntry(); continue;
            }
            if (!supported(nm)) { r[3]++; zin.closeEntry(); continue; }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int n;
            long total = 0;
            boolean tooBig = false;
            while ((n = zin.read(buf)) > 0) {
                total += n;
                if (total > MAX_SINGLE) { tooBig = true; break; }
                out.write(buf, 0, n);
            }
            zin.closeEntry();
            if (tooBig) { r[2]++; continue; }
            JSONObject o = meta.get(nm);
            String tag = o == null ? "" : o.optString("tag", "");
            String cat = o == null ? "" : o.optString("cat", "");
            String orig = o == null ? "" : o.optString("name", "");
            String res = addBytes(c, nm, out.toByteArray(), tag, cat, orig);
            if (res.isEmpty()) r[0]++;
            else if (res.startsWith("DUPLICATE:")) r[1]++;
            else r[2]++;
        }
        zin.close();
        return r;
    }

    /**
     * Package the whole sticker library (images + tag/category index) into a
     * ZIP in Download. The pack can be restored through the normal ZIP import.
     */
    public static String exportPack(Context c) throws Exception {
        JSONArray all = all(c);
        if (all.length() == 0) throw new IllegalStateException("还没有表情包可备份");
        ByteArrayOutputStream mem = new ByteArrayOutputStream();
        ZipOutputStream zout = new ZipOutputStream(mem);
        byte[] idx = all.toString().getBytes("UTF-8");
        ZipEntry je = new ZipEntry("stickers.json");
        zout.putNextEntry(je);
        zout.write(idx);
        zout.closeEntry();
        byte[] buf = new byte[8192];
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            File f = file(c, o);
            if (f == null) continue;
            String fn = o.optString("file", "");
            if (fn.contains("/") || fn.contains("..")) continue;
            FileInputStream fi = new FileInputStream(f);
            zout.putNextEntry(new ZipEntry("images/" + fn));
            int n;
            while ((n = fi.read(buf)) > 0) zout.write(buf, 0, n);
            fi.close();
            zout.closeEntry();
        }
        zout.close();
        String name = "weavestars-stickers-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(new Date()) + ".zip";
        LocalFiles.deleteDownload(c, name);
        return LocalFiles.writeDownloadBytes(c, name, mem.toByteArray(), "application/zip");
    }

    private static String displayName(Context c, Uri u) {
        String name = "";
        try {
            Cursor cur = c.getContentResolver().query(u, null, null, null, null);
            if (cur != null) {
                int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && cur.moveToFirst()) name = cur.getString(idx);
                cur.close();
            }
        } catch (Exception ignored) {}
        if (name == null || name.length() == 0) {
            String p = u.getLastPathSegment();
            name = p == null ? "image.png" : p;
        }
        return name;
    }

    /** File-picker intent for images and sticker ZIP archives. */
    public static Intent pickIntent() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "image/png", "image/jpeg", "image/webp", "image/bmp", "image/gif",
                "application/zip", "application/x-zip-compressed"
        });
        try {
            i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    android.os.Environment.getExternalStoragePublicDirectory(
                            android.os.Environment.DIRECTORY_DOWNLOADS).toURI());
        } catch (Exception ignored) {}
        return i;
    }

    public static List<Uri> urisFrom(Intent data) {
        List<Uri> out = new ArrayList<Uri>();
        if (data == null) return out;
        if (data.getClipData() != null) {
            android.content.ClipData cd = data.getClipData();
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) out.add(u);
            }
        } else if (data.getData() != null) {
            out.add(data.getData());
        }
        return out;
    }

    public static File file(Context c, JSONObject o) {
        if (o == null) return null;
        String fn = o.optString("file", "");
        if (fn.length() == 0 || fn.contains("..") || fn.contains("/")) return null;
        File f = new File(dir(c), fn);
        return f.isFile() && f.length() > 0 ? f : null;
    }

    public static byte[] read(Context c, JSONObject o) {
        File f = file(c, o);
        if (f == null) return null;
        try {
            FileInputStream fi = new FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int off = 0;
            while (off < b.length) {
                int r = fi.read(b, off, b.length - off);
                if (r < 0) break;
                off += r;
            }
            fi.close();
            return java.util.Arrays.copyOf(b, off);
        } catch (Exception e) { return null; }
    }

    public static void update(Context c, String id, String tag, String cat) {
        JSONArray arr = all(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id", ""))) {
                String t = tag == null ? "" : tag.trim();
                String k = cat == null ? "" : cat.trim();
                if (t.length() > 40) t = t.substring(0, 40);
                if (k.length() > 24) k = k.substring(0, 24);
                try {
                    o.put("tag", t.length() > 0 ? t : stem(o.optString("name", "")));
                    o.put("cat", k.length() > 0 ? k : "默认");
                } catch (Exception ignored) {}
                save(c, arr);
                return;
            }
        }
    }

    public static void remove(Context c, String id) {
        JSONArray arr = all(c);
        JSONArray keep = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (id.equals(o.optString("id", ""))) {
                File f = file(c, o);
                if (f != null) f.delete();
                File sent = new File(LocalMedia.dir(c), SENT_PREFIX + id + ext(o.optString("file", "")));
                if (sent.isFile()) sent.delete();
            } else keep.put(o);
        }
        save(c, keep);
    }

    public static String[] categories(Context c) {
        JSONArray arr = all(c);
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String v = o.optString("cat", "默认");
            if (v.length() > 0 && !out.contains(v)) out.add(v);
        }
        return out.toArray(new String[out.size()]);
    }

    /** Deliver a sticker into a conversation as its own local [IMAGE] bubble. */
    public static boolean send(Context c, String id, String convId) {
        return send(c, id, convId, false);
    }

    /**
     * @param mine true when the phone's owner picked the sticker in chat;
     *             false when the role sent it via send_sticker or a moment.
     */
    public static boolean send(Context c, String id, String convId, boolean mine) {
        if (convId == null || convId.length() == 0) return false;
        JSONArray arr = all(c);
        JSONObject chosen = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id", ""))) { chosen = o; break; }
        }
        if (chosen == null) return false;
        byte[] data = read(c, chosen);
        if (data == null || data.length == 0) return false;
        String fn = SENT_PREFIX + chosen.optString("id", "") + ext(chosen.optString("file", ""));
        String path = LocalMedia.save(c, fn, data);
        if (path == null || path.length() == 0) return false;
        String token = "[IMAGE]" + fn;
        Store.appendMessage(c, convId, mine, token, "", null);
        Store.touchConversation(c, convId, "[表情]");
        if (!mine) {
            boolean bg = !ChatBus.isForeground(convId);
            if (bg) {
                Store.markUnread(c, convId, 1);
                Notifier.reply(c, convId, "角色", "[表情]", Store.unread(c, convId));
            } else {
                Notifier.reply(c, convId, "角色", "[表情]");
            }
            ChatBus.inboxLanded(convId);
        }
        return true;
    }

    /** Pick a sticker for the role's send_sticker tool by keyword / mood / category. */
    public static JSONObject pickFor(Context c, String keyword, String mood) {
        JSONArray arr = all(c);
        if (arr.length() == 0) return null;
        String q = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String m = mood == null ? "" : mood.trim().toLowerCase(Locale.ROOT);
        List<JSONObject> hits = new ArrayList<JSONObject>();
        List<JSONObject> others = new ArrayList<JSONObject>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String hay = (o.optString("tag", "") + " " + o.optString("cat", "")
                    + " " + o.optString("name", "")).toLowerCase(Locale.ROOT);
            boolean match = false;
            if (q.length() > 0) {
                String[] parts = q.split("[\\s,，、/]+");
                for (int j = 0; j < parts.length; j++) {
                    if (parts[j].length() >= 1 && hay.contains(parts[j])) { match = true; break; }
                }
            }
            if (!match && m.length() > 0 && hay.contains(m)) match = true;
            if (match) hits.add(o); else others.add(o);
        }
        List<JSONObject> pool = hits.isEmpty() ? others : hits;
        return pool.get((int) (Math.random() * pool.size()));
    }

    /** Attach one sticker to a role's moment images (keyword match, else random). */
    public static void appendToImages(Context c, String keyword, JSONArray images) {
        if (images == null || images.length() >= 9) return;
        JSONObject chosen = pickFor(c, keyword, "");
        if (chosen == null) return;
        byte[] data = read(c, chosen);
        if (data == null || data.length == 0) return;
        String fn = SENT_PREFIX + "m" + chosen.optString("id", "")
                + ext(chosen.optString("file", ""));
        String path = LocalMedia.save(c, fn, data);
        if (path != null && path.length() > 0) images.put(path);
    }

    /** Compact tag list injected into the role's send_sticker tool description. */
    public static String tagSummary(Context c, int max) {
        JSONArray arr = all(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length() && sb.length() < 320; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String tag = o.optString("tag", "");
            if (tag.length() == 0) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(tag);
            if (sb.length() > 280) break;
        }
        if (sb.length() > 300) sb = new StringBuilder(sb.substring(0, 300)).append("…");
        return sb.toString();
    }
}
