package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Arrays;
import java.util.Map;

/**
 * Phone-to-phone backup of the local brain's data (no media files).
 *
 * Produces a single JSON package in Download containing conversations,
 * diary, moments, mood, memories, star map, group chats, persona cards and
 * plugin settings. API keys are deliberately excluded from the package.
 */
public final class LocalBackup {
    private LocalBackup() {}
    public static final String AUTO_FILE = "xlx_backup_auto.json";
    public static final String AUTO_ON = "local_auto_backup";
    public static final String LAST_AUTO = "last_auto_backup";
    private static final long DAY = 24L * 3600L * 1000L;

    private static final String[] SAFE_SETTINGS = {
            "local_base_url", "local_model", "local_asr_model", "local_tts_model",
            "local_tts_voice", "local_tts_mode", "local_voice_base_url",
            "local_voice_protocol", "local_voice_ids",
            "local_voice_sample",
            "local_balance_url", "local_proactive", "local_mode",
            // Identity, profile, appearance and media paths: without these a
            // fresh phone restores the JSON but loses every avatar and setting.
            "theme", "night_mode", "font_size", "wallpaper_on",
            "tint_accent", "tint_dark", "tint_primary",
            "profile", "nickname", "avatar_path",
            "drawer_cover_path", "drawer_show_path", "stage_bg_path",
            "me_avatar_frame", "bot_avatar_frame"
    };

    public static String fileName() {
        return "xlx_backup_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA)
                .format(new Date()) + ".json";
    }

    /** Full data snapshot of the local brain (no API keys). */
    public static JSONObject snapshot(Context c) throws Exception {
        return snapshot(c, true);
    }

    /** Snapshot with a media budget; full=false keeps only small avatar/cover images. */
    public static JSONObject snapshot(Context c, boolean fullMedia) throws Exception {
        JSONObject root = LocalMigration.exportPackage(c);
        root.put("backup_format", "xlx-phone-backup-v1");
        root.put("backup_at", System.currentTimeMillis());
        root.put("media_dir", c.getFilesDir().getAbsolutePath());
        root.put("media", collectMedia(c, fullMedia));
        root.put("personas", PersonaCard.all(c));
        JSONObject plugins = LocalPlugins.config(c);
        root.put("plugins", plugins);
        SharedPreferences pref = Store.p(c);
        JSONObject settings = new JSONObject();
        for (Map.Entry<String, ?> e : pref.getAll().entrySet()) {
            String k = e.getKey();
            if (!(e.getValue() instanceof String)) continue;
            if (!k.startsWith("me_") && !Arrays.asList(SAFE_SETTINGS).contains(k))
                continue;
            String v = (String) e.getValue();
            if (v.length() > 0) settings.put(k, v);
        }
        settings.put("local_proactive", pref.getBoolean("local_proactive", true));
        root.put("settings", settings);
        return root;
    }

    /** Write the snapshot to Download via MediaStore and return its path. */
    public static String write(Context c) throws Exception {
        JSONObject root = snapshot(c);
        String raw = root.toString();
        String path = LocalFiles.writeDownload(c, fileName(), raw);
        String summary = "已打包 " + path + "（" + (raw.length() / 1024) + " KB）";
        JSONObject lb = root.optJSONObject("local_brain");
        JSONArray diary = lb == null ? null : lb.optJSONArray("diary");
        JSONArray stars = root.optJSONArray("starmap");
        LocalLog.record(c, "BACKUP", summary + " diary="
                + (diary == null ? 0 : diary.length())
                + " starmap=" + (stars == null ? 0 : stars.length()));
        return summary;
    }

    /** Daily automatic backup that always overwrites the same file, no API keys. */
    public static String writeAuto(Context c) throws Exception {
        JSONObject root = snapshot(c, false);
        String raw = root.toString();
        LocalFiles.deleteDownload(c, AUTO_FILE);
        String path = LocalFiles.writeDownload(c, AUTO_FILE, raw);
        Store.p(c).edit().putLong(LAST_AUTO, System.currentTimeMillis()).apply();
        String summary = "已自动备份 " + path + "（" + (raw.length() / 1024) + " KB）";
        LocalLog.record(c, "BACKUP/AUTO", summary);
        return summary;
    }

    /** Called by the 15-minute tick and on app start; at most once per 24h. */
    public static void autoTick(Context c) {
        try {
            if (!Store.p(c).getBoolean(AUTO_ON, true)) return;
            long last = Store.p(c).getLong(LAST_AUTO, 0L);
            if (last > 0 && System.currentTimeMillis() - last < DAY) return;
            writeAuto(c);
        } catch (Throwable e) {
            LocalLog.error(c, "BACKUP/AUTO", e);
        }
    }

    public static String autoSummary(Context c) {
        long last = Store.p(c).getLong(LAST_AUTO, 0L);
        if (last <= 0) return "尚未自动备份";
        return "上次自动备份：" + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date(last));
    }

    /** Read the newest manual backup package from Download; null if none. */
    public static String latestJson(Context c) {
        return LocalFiles.readDownload(c, "xlx_backup_", AUTO_FILE);
    }

    /** Restore a backup package (data + persona cards + plugins + settings). */
    public static String restoreJson(Context c, String json) {
        if (json == null || json.length() < 2) return "没找到备份包";
        JSONObject root;
        try { root = new JSONObject(json); }
        catch (Exception e) { return "备份包读不出来或格式不对"; }
        String res = "";
        try {
            // Write images back before path-bearing settings so both old and
            // new absolute paths get normalised to this phone's filesDir.
            restoreMedia(c, root);
            bindUserMediaPaths(c, root);
            JSONArray personas = root.optJSONArray("personas");
            if (personas != null) {
                for (int i = 0; i < personas.length(); i++) {
                    JSONObject o = personas.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "");
                    String name = o.optString("name", "").trim();
                    JSONObject old = null;
                    JSONArray cards = PersonaCard.all(c);
                    for (int j = 0; j < cards.length(); j++) {
                        JSONObject e = cards.optJSONObject(j);
                        if (e != null && name.length() > 0
                                && name.equals(e.optString("name", "").trim())) {
                            old = e; break;
                        }
                    }
                    if (old == null && id.length() > 0) old = PersonaCard.get(c, id);
                    if (old == null) {
                        o.remove("builtin");
                        PersonaCard.save(c, o);
                    } else {
                        String[] fields = {"sign", "trait", "quirk", "call", "avatar",
                                "avatar_frame", "prompt", "voice_prompt", "voice_ids",
                                "voice_sample", "convId", "who"};
                        for (String f : fields) {
                            if (o.has(f)) {
                                try { old.put(f, o.opt(f)); } catch (Exception ignored) {}
                            }
                        }
                        old.remove("builtin");
                        PersonaCard.save(c, old);
                    }
                }
            }
            PersonaCard.syncAll(c);
            // Persona cards (and their who keys) are now final; import the
            // role-scoped rows afterwards so no second remap can desync them.
            res = LocalMigration.importPackage(c, root);
            // Old packages carried avatar_<id>.jpg but no path fields, and their
            // persona convIds could point at an obsolete conversation id.
            bindMediaPaths(c, root);
            JSONObject plugins = root.optJSONObject("plugins");
            if (plugins != null) LocalPlugins.save(c, plugins);
            JSONObject settings = root.optJSONObject("settings");
            if (settings != null) {
                String oldDir = root.optString("media_dir", "");
                String newDir = c.getFilesDir().getAbsolutePath();
                SharedPreferences.Editor ed = Store.p(c).edit();
                JSONArray keys = settings.names();
                for (int i = 0; keys != null && i < keys.length(); i++) {
                    String k = keys.optString(i);
                    if ("local_proactive".equals(k)) {
                        ed.putBoolean(k, settings.optBoolean(k, true));
                    } else {
                        String v = settings.optString(k, "");
                        if (oldDir.length() > 0 && !oldDir.equals(newDir)
                                && v.contains(oldDir))
                            v = v.replace(oldDir, newDir);
                        ed.putString(k, v);
                    }
                }
                ed.apply();
            }
            // Normalise every absolute media path once, after personas and
            // settings are restored (handles phone-to-phone restores too).
            String oldDir = root.optString("media_dir", "");
            String newDir = c.getFilesDir().getAbsolutePath();
            if (oldDir.length() > 0 && !oldDir.equals(newDir)) {
                SharedPreferences pref = Store.p(c);
                SharedPreferences.Editor ed = pref.edit();
                for (Map.Entry<String, ?> e : pref.getAll().entrySet()) {
                    if (e.getValue() instanceof String) {
                        String v = (String) e.getValue();
                        if (v.contains(oldDir))
                            ed.putString(e.getKey(), v.replace(oldDir, newDir));
                    }
                }
                ed.apply();
            }
            Avatar.invalidate();
        } catch (Exception e) {
            LocalLog.error(c, "RESTORE", e);
            return res + "（配置恢复部分出错：" + e.getMessage() + "）";
        }
        LocalLog.record(c, "RESTORE", "backup -> " + res);
        return res;
    }

    private static final long MAX_IMAGE_BYTES = 20L * 1024 * 1024;

    private static boolean isImage(File f) {
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".jpg") || n.endsWith(".jpeg")
                || n.endsWith(".png") || n.endsWith(".webp");
    }

    private static boolean isSample(File f) {
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".wav");
    }

    private static boolean isMediaName(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        // Avatars, drawer cover/stage, diary card background, group avatars.
        return isImage(new File(n)) && (n.startsWith("avatar")
                || n.equals("user_avatar.jpg") || n.equals("drawer_cover.jpg")
                || n.equals("stage_bg.jpg") || n.equals("show.jpg")
                || n.equals("diary_card_bg.jpg") || n.startsWith("group_avatar_"));
    }

    /** Collect referenced avatar / cover / background images plus generated media.
     *  Sticker files (stickers/ and the stk_ copies sent into chat) are excluded:
     *  the user's sticker library is re-importable and stays out of backups. */
    private static final long MAX_AUTO_MEDIA_CHARS = 6L * 1024 * 1024;
    private static final long MAX_FULL_MEDIA_CHARS = 24L * 1024 * 1024;

    private static JSONObject collectMedia(Context c, boolean full) {
        JSONObject out = new JSONObject();
        File base = c.getFilesDir();
        final long budget = full ? MAX_FULL_MEDIA_CHARS : MAX_AUTO_MEDIA_CHARS;
        final long[] used = new long[1];
        try {
            File[] rootFiles = base.listFiles();
            if (rootFiles != null) {
                for (File f : rootFiles) {
                    if (f.getName().startsWith("stk_")) continue;
                    if (f.isFile() && isMediaName(f.getName())
                            && f.length() > 0 && f.length() <= MAX_IMAGE_BYTES)
                        putMedia(out, f.getName(), f, budget, used);
                }
            }
            // Daily automatic backup keeps only small avatar/cover images.
            // Large generated pictures stay on the phone and are still included
            // in a manual backup within a safe total cap.
            File[] subDirs = full
                    ? new File[] { new File(base, "bot_avatar"),
                        new File(base, "files_sent"), new File(base, VoiceClone.DIR),
                        new File(base, "generated") }
                    : new File[] { new File(base, "bot_avatar") };
            for (File dir : subDirs) {
                File[] fs = dir.listFiles();
                if (fs == null) continue;
                boolean samples = full && VoiceClone.DIR.equals(dir.getName());
                boolean gen = full && "generated".equals(dir.getName());
                for (File f : fs) {
                    if (f.getName().startsWith("stk_")) continue;
                    boolean ok = samples ? isSample(f)
                            : (gen ? (isImage(f)
                                    || ChatMedia.isVideoName(f.getName()))
                                   : isImage(f));
                    if (f.isFile() && ok
                            && f.length() > 0 && f.length() <= MAX_IMAGE_BYTES)
                        putMedia(out, dir.getName() + "/" + f.getName(), f, budget, used);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void putMedia(JSONObject out, String key, File f,
                                 long budget, long[] used) throws Exception {
        long est = ((f.length() + 2) / 3) * 4;
        if (used[0] + est > budget) return;
        String raw = encode(f);
        if (used[0] + raw.length() > budget) return;
        out.put(key, raw);
        used[0] += raw.length();
    }

    private static String encode(File f) throws Exception {
        FileInputStream fi = new FileInputStream(f);
        byte[] buf = new byte[(int) f.length()];
        int off = 0;
        while (off < buf.length) {
            int n = fi.read(buf, off, buf.length - off);
            if (n < 0) break;
            off += n;
        }
        fi.close();
        return Base64.encodeToString(buf, 0, off, Base64.NO_WRAP);
    }

    /** Write backed-up images back and rewrite old absolute paths if needed. */
    private static void restoreMedia(Context c, JSONObject root) {
        JSONObject media = root.optJSONObject("media");
        String newDir = c.getFilesDir().getAbsolutePath();
        if (media != null) {
            JSONArray names = media.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String rel = names.optString(i);
                try {
                    byte[] b = Base64.decode(media.optString(rel), Base64.NO_WRAP);
                    File out = new File(newDir, rel);
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    FileOutputStream fo = new FileOutputStream(out);
                    fo.write(b);
                    fo.close();
                } catch (Exception ignored) {}
            }
        }
        Avatar.invalidate();
    }

    /** Restore owner-level image paths when the package omitted them. */
    private static void bindUserMediaPaths(Context c, JSONObject root) {
        JSONObject media = root.optJSONObject("media");
        if (media == null) return;
        String dir = c.getFilesDir().getAbsolutePath();
        SharedPreferences p = Store.p(c);
        SharedPreferences.Editor ed = p.edit();
        String[][] pairs = {
            {"avatar.jpg", "avatar_path"},
            {"user_avatar.jpg", "me_avatar_path"},
            {"drawer_cover.jpg", "drawer_cover_path"},
            {"show.jpg", "drawer_show_path"},
            {"stage_bg.jpg", "stage_bg_path"}
        };
        for (String[] pair : pairs) {
            if (!media.has(pair[0])) continue;
            String cur = p.getString(pair[1], "");
            if (cur.length() == 0 || !new File(cur).isFile())
                ed.putString(pair[1], new File(dir, pair[0]).getAbsolutePath());
        }
        ed.apply();
    }

    /**
     * Rebuild avatar bindings from media file names. Legacy packages store
     * avatar_<conversationId>.jpg while leaving personas[].avatar and
     * conversations[].bot_avatar empty, and their persona convIds can belong to
     * an older set of conversations. Rebind both without touching newer data.
     */
    private static void bindMediaPaths(Context c, JSONObject root) {
        JSONObject media = root.optJSONObject("media");
        if (media == null) return;
        String dir = c.getFilesDir().getAbsolutePath();
        JSONArray names = media.names();
        java.util.List<String> avatarKeys = new java.util.ArrayList<String>();
        for (int i = 0; names != null && i < names.length(); i++) {
            String rel = names.optString(i);
            if (rel.startsWith("avatar_") && rel.endsWith(".jpg")) {
                String key = rel.substring("avatar_".length(), rel.length() - 4);
                if (key.length() > 0) avatarKeys.add(key);
            }
        }
        if (avatarKeys.isEmpty()) return;

        // 1. Align persona cards to a real conversation of the same name.
        JSONArray convs = Store.conversations(c);
        java.util.Map<String, String> titleToId =
                new java.util.HashMap<String, String>();
        for (int i = 0; i < convs.length(); i++) {
            JSONObject co = convs.optJSONObject(i);
            if (co == null) continue;
            String id = co.optString("id", "");
            String title = co.optString("title", "").trim();
            if (id.length() > 0 && title.length() > 0 && !titleToId.containsKey(title))
                titleToId.put(title, id);
        }
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) continue;
            String realId = titleToId.get(card.optString("name", "").trim());
            String cid = card.optString("convId", "");
            if (realId != null && realId.length() > 0
                    && !realId.equals(cid) && Store.conversation(c, cid) == null) {
                try {
                    card.put("convId", realId);
                    PersonaCard.save(c, card);
                } catch (Exception ignored) {}
            }
        }

        // 2. Bind each avatar_<id>.jpg to its conversation and persona card.
        cards = PersonaCard.all(c);
        for (String key : avatarKeys) {
            File f = new File(dir, "avatar_" + key + ".jpg");
            if (!f.isFile()) continue;
            String path = f.getAbsolutePath();
            JSONObject co = Store.conversation(c, key);
            if (co != null && Store.botAvatarPath(c, key).length() == 0)
                Store.setBotAvatarPath(c, key, path);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card == null) continue;
                boolean match = key.equals(card.optString("who", ""))
                        || key.equals(card.optString("id", ""))
                        || key.equals(card.optString("convId", ""));
                if (!match && co != null) {
                    String title = co.optString("title", "").trim();
                    if (title.length() > 0
                            && title.equals(card.optString("name", "").trim()))
                        match = true;
                }
                if (match && card.optString("avatar", "").length() == 0) {
                    try {
                        card.put("avatar", path);
                        PersonaCard.save(c, card);
                    } catch (Exception ignored) {}
                }
            }
        }
        PersonaCard.syncAll(c);
        Avatar.invalidate();
    }
}
