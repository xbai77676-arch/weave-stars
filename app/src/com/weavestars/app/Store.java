package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Local conversations, transcripts, bot profile card and sync state. */
public final class Store {

    public static final String VERSION = "1.0.96";

    private static final String CONVS = "conversations_v3";
    private static final String MSG_PREFIX = "msg_v3_";
    // The 角色 tab mirrors the Telegram bot's whole visible past on top of
    // its own chat, so a single conversation can legitimately hold ~200 rows.
    private static final int MAX_MESSAGES = 300;

    public static final String[] PROFILE_KEYS = {
        "nickname", "signature", "birthday", "region",
        "hobbies", "skills", "bio", "live2d"
    };

    private Store() {}

    public static SharedPreferences p(Context c) {
        return c.getSharedPreferences("weavestars", Context.MODE_PRIVATE);
    }

    /**
     * Whether one of her plain-text replies should be shown as a voice bar.
     * DETERMINISTIC: the first byte of the SHA-1 of the trimmed text decides,
     * against the user's voice ratio (0–1, default 0.30) in the voice plugin.
     * 0 never emits a voice bar; 1 turns every eligible line into one.
     * The same text always gives the same result, so re-reading a conversation
     * never changes a bubble from text to voice or back.
     */
    public static boolean shouldVoice(Context c, String text) {
        if (text == null || c == null) return false;
        if (!LocalPlugins.voiceOn(c)) return false;
        double ratio = LocalPlugins.voiceRatio(c);
        if (ratio <= 0) return false;
        String s = text.trim();
        // Python's strip() also drops the full-width space; mirror it.
        while (s.startsWith("\u3000")) s = s.substring(1);
        while (s.endsWith("\u3000")) s = s.substring(0, s.length() - 1);
        if (s.length() == 0 || s.length() > 500) return false;
        if (s.startsWith("[") || s.startsWith("（") || s.startsWith("("))
            return false;
        // Tool-call JSON frames are dropped in ChatClient; mirror that here
        // so the two ends agree and nothing is drawn as a voice bar.
        if (s.startsWith("{") || s.startsWith("<")) return false;
        if (s.contains("[IMAGE]") || s.contains("```")) return false;
        if (ratio >= 1) return true;
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-1")
                    .digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return (d[0] & 0xFF) < (int) Math.round(256.0 * ratio);
        } catch (Exception e) {
            return false;
        }
    }

    public static void ensureDefaults(Context c) {
        SharedPreferences p = p(c);
        // Standalone commercial build: no preset endpoint, key or nickname.
        // Everything is supplied by the end user in the API settings page.
        if (p.getString("user", "").length() == 0) {
            p.edit().putString("user", "local_user").apply();
        }
        if (p.getString("me_gender", "").length() == 0) {
            p.edit().putString("me_gender", "暂不展示").apply();
        }
        if (p.getString("device_id", "").length() == 0) {
            p.edit().putString("device_id",
                    "phone-" + UUID.randomUUID().toString().substring(0, 8))
                    .apply();
        }
    }

    public static String url(Context c) { return p(c).getString("url", ""); }
    public static String key(Context c) { return p(c).getString("key", ""); }
    public static String user(Context c) {
        String u = p(c).getString("user", "mobile_user");
        return u.length() == 0 ? "mobile_user" : u;
    }
    public static String nickname(Context c) {
        String s = p(c).getString("nickname", "角色");
        return (s.length() == 0 || "我".equals(s)) ? "角色" : s;
    }
    public static void setNickname(Context c, String s) {
        if (s == null || s.length() == 0 || "我".equals(s)) return;
        p(c).edit().putString("nickname", s).apply();
    }

    // ------------------------------------------------------------ my profile
    /** The person holding the phone: their own name and photo. */
    public static String userNickname(Context c) {
        String s = p(c).getString("me_nickname", "");
        return s.length() == 0 ? "我" : s;
    }

    /** What the field should show: empty when never named. */
    public static String userNicknameRaw(Context c) {
        return p(c).getString("me_nickname", "");
    }

    public static void setUserNickname(Context c, String s) {
        p(c).edit().putString("me_nickname", s == null ? "" : s).apply();
    }

    public static String userAvatarPath(Context c) {
        return p(c).getString("me_avatar_path", "");
    }

    public static void setUserAvatarPath(Context c, String path) {
        p(c).edit().putString("me_avatar_path", path).apply();
    }

    /**
     * One line of the phone owner's own card: birthday / region / zodiac /
     * gender / signature. Stored beside me_nickname under the me_ prefix,
     * so editing the card never touches 角色's profile JSON.
     */
    public static String meField(Context c, String key) {
        String v = p(c).getString("me_" + key, "");
        if (v == null) return "";
        // Upgrade the old shipped default without touching a custom signature.
        if ("signature".equals(key) && v.equals("把日子过成会发光的小事"))
            return "将故事写成我们";
        return v;
    }

    public static void setMeField(Context c, String key, String value) {
        p(c).edit().putString("me_" + key, value == null ? "" : value).apply();
    }

    public static String deviceId(Context c) {
        return p(c).getString("device_id", "phone");
    }

    public static boolean saveHistory(Context c) {
        return p(c).getBoolean("save_history", true);
    }

    public static void setSaveHistory(Context c, boolean v) {
        p(c).edit().putBoolean("save_history", v).apply();
    }

    // ----------------------------------------------------------- draft text
    /** Half-typed composer text, kept per conversation across exits. */
    public static String draft(Context c, String convId) {
        if (convId == null || convId.length() == 0) return "";
        return p(c).getString("draft_" + convId, "");
    }

    /** Empty text clears the draft so a sent message never comes back. */
    public static void setDraft(Context c, String convId, String text) {
        if (convId == null || convId.length() == 0) return;
        String v = text == null ? "" : text;
        if (v.length() == 0) p(c).edit().remove("draft_" + convId).apply();
        else p(c).edit().putString("draft_" + convId, v).apply();
    }

    public static int fontSize(Context c) {
        int v = p(c).getInt("font_size", 1);
        return v < 0 || v > 2 ? 1 : v;
    }

    public static void setFontSize(Context c, int v) {
        p(c).edit().putInt("font_size", v).apply();
    }

    // ------------------------------------------------------------ bot profile
    public static JSONObject profile(Context c) {
        JSONObject o = new JSONObject();
        try {
            o = new JSONObject(p(c).getString("profile", "{}"));
        } catch (Exception ignored) {
        }
        try {
            String n = o.optString("nickname", "");
            if (n.length() == 0 || "我".equals(n)) {
                o.put("nickname", nickname(c));
            }
            if ("把日子过成会发光的小事".equals(o.optString("signature", ""))) {
                o.put("signature", "将故事写成我们");
            }
            if (o.optString("signature", "").length() == 0) {
                o.put("signature", "将故事写成我们");
            }
            for (String k : PROFILE_KEYS) {
                if (o.optString(k, null) == null) o.put(k, "");
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    public static void saveProfile(Context c, JSONObject o) {
        // An old bad /profile sync could store 机主昵称「我」 as her name;
        // never let a profile write poison the role's own nickname.
        String n = o.optString("nickname", "");
        try {
            if (n.length() == 0 || "我".equals(n)) o.put("nickname", nickname(c));
        } catch (Exception ignored) {}
        p(c).edit().putString("profile", o.toString()).apply();
        setNickname(c, o.optString("nickname", ""));
    }

    public static String profileValue(Context c, String k) {
        String v = profile(c).optString(k, "");
        return v == null ? "" : v;
    }

    public static String avatarPath(Context c) {
        return p(c).getString("avatar_path", "");
    }

    public static void setAvatarPath(Context c, String path) {
        p(c).edit().putString("avatar_path", path).apply();
    }

    // ------------------------------------------- pictures the PC no longer has
    /**
     * 织星本地 clears its attachment folder, so old [IMAGE] bubbles can only
     * ever get a 404. Remembering that once stops every redraw (and every
     * return from another app) from firing a whole history's worth of doomed
     * downloads, which used to starve the /health probe and flash 离线.
     */
    public static boolean imageMissing(Context c, String name) {
        if (name == null || name.length() == 0) return false;
        return p(c).getString("missing_images_v1", "")
                .contains("|" + name + "|");
    }

    public static void markImageMissing(Context c, String name) {
        if (name == null || name.length() == 0) return;
        String s = p(c).getString("missing_images_v1", "");
        String token = "|" + name + "|";
        if (s.contains(token)) return;
        if (s.length() > 8000) s = "";   // keep the preference bounded
        p(c).edit().putString("missing_images_v1", s + token).apply();
    }

    // ------------------------------------------- two 角色, two identities
    /**
     * Her name in one conversation. Both used to answer to the single shared
     * nickname, so a 说说 from either looked identical; each conversation can
     * now carry its own. Changing the shared nickname still moves both, unless
     * one has been named explicitly.
     */
    public static String botName(Context c, String convId) {
        JSONObject o = conversation(c, convId);
        if (o != null) {
            String n = o.optString("bot_name", "");
            if (n.length() > 0 && !"我".equals(n)) return n;
        }
        return PersonaCard.nameFor(c, convId);
    }

    public static void setBotName(Context c, String convId, String name) {
        putConversation(c, convId, "bot_name", name);
    }

    public static String botAvatarPath(Context c, String convId) {
        JSONObject o = conversation(c, convId);
        return o == null ? "" : o.optString("bot_avatar", "");
    }

    public static void setBotAvatarPath(Context c, String convId, String path) {
        putConversation(c, convId, "bot_avatar", path == null ? "" : path);
    }

    // ------------------------------------------------------------ avatar frame
    /**
     * Avatar frame for one of the three identities: {@code ""} is the main
     * 角色, a conversation id is the second (Telegram) 角色, and
     * {@code "me"} is the phone owner. 0 = no frame.
     */
    public static int avatarFrame(Context c, String who) {
        if (who == null) who = "";
        int frame;
        if ("me".equals(who)) frame = p(c).getInt("me_avatar_frame", 0);
        else if (who.length() == 0) frame = p(c).getInt("bot_avatar_frame", 0);
        else {
            JSONObject o = conversation(c, who);
            frame = o == null ? 0 : o.optInt("avatar_frame", 0);
        }
        // The starburst frame was removed; retire an old pick of it so the
        // picker never shows a blank selection.
        return frame == 1 ? 0 : frame;
    }

    public static void setAvatarFrame(Context c, String who, int frame) {
        if (who == null) who = "";
        if ("me".equals(who)) {
            p(c).edit().putInt("me_avatar_frame", frame).apply();
        } else if (who.length() == 0) {
            p(c).edit().putInt("bot_avatar_frame", frame).apply();
        } else {
            putConversation(c, who, "avatar_frame", String.valueOf(frame));
        }
        Avatar.invalidate();
    }

    /** One line of her profile card (birthday, signature, ...), per identity. */
    public static String botField(Context c, String convId, String key) {
        JSONObject o = conversation(c, convId);
        return o == null ? "" : o.optString("bot_" + key, "");
    }

    public static void setBotField(Context c, String convId, String key,
                                   String value) {
        putConversation(c, convId, "bot_" + key, value == null ? "" : value);
    }

    // ------------------------------------------------- moments author override
    private static final String MOMENT_AUTHORS = "moment_authors_v1";

    /** Local correction for a 说说: "", "qq", "tg" or "me". */
    public static String momentAuthor(Context c, String tid) {
        if (tid == null || tid.length() == 0) return "";
        try {
            return new JSONObject(p(c).getString(MOMENT_AUTHORS, "{}"))
                    .optString(tid, "");
        } catch (Exception e) {
            return "";
        }
    }

    public static void setMomentAuthor(Context c, String tid, String kind) {
        if (tid == null || tid.length() == 0) return;
        try {
            JSONObject o = new JSONObject(p(c).getString(MOMENT_AUTHORS, "{}"));
            if (kind == null || kind.length() == 0) o.remove(tid);
            else o.put(tid, kind);
            p(c).edit().putString(MOMENT_AUTHORS, o.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static void putConversation(Context c, String convId,
                                       String key, String value) {
        try {
            JSONArray arr = conversations(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !convId.equals(o.optString("id"))) continue;
                o.put(key, value);
                saveConversations(c, arr);
                return;
            }
        } catch (Exception ignored) {
        }
    }

    /** The local conversation an 织星本地 session id belongs to. */
    public static String conversationForSession(Context c, String sid) {
        if (sid == null || sid.length() == 0) return "";
        JSONArray arr = conversations(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "");
            if (sid.equals(o.optString("sid", "")) || sid.equals(id))
                return id;
        }
        return "";
    }

    /** First conversation in the user's own list. */
    public static String primaryConversationId(Context c) {
        JSONArray arr = conversations(c);
        JSONObject first = arr.optJSONObject(0);
        return first == null ? "" : first.optString("id", "");
    }

    public static String telegramConversationId(Context c) {
        JSONArray arr = conversations(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && TG_KIND.equals(o.optString("kind", "")))
                return o.optString("id", "");
        }
        return primaryConversationId(c);
    }

    // ------------------------------------------------------- proactive inbox
    public static long inboxCursor(Context c) {
        return p(c).getLong("inbox_cursor", 0L);
    }

    public static void setInboxCursor(Context c, long v) {
        p(c).edit().putLong("inbox_cursor", Math.max(0L, v)).apply();
    }

    /**
     * High-water mark of the server's bot-message history that this phone has
     * already accounted for. Only ever moves forward: a failed downlink must
     * be retried, not skipped. Kept separate from inbox_cursor so an older
     * build's position cannot make the new /sync channel replay old rows.
     */
    public static long syncCursor(Context c) {
        return p(c).getLong("sync_cursor", 0L);
    }

    public static void advanceSyncCursor(Context c, long v) {
        long old = p(c).getLong("sync_cursor", 0L);
        if (v > old) p(c).edit().putLong("sync_cursor", v).apply();
    }

    /** Wall time of the last /sync round-trip, shown in 设置 → 后台收消息. */
    public static long lastInboxPull(Context c) {
        return p(c).getLong("last_inbox_pull", 0L);
    }

    public static void noteInboxPull(Context c) {
        p(c).edit().putLong("last_inbox_pull",
                System.currentTimeMillis()).apply();
    }

    /** Text comparison form: trimmed, single spaces, no trailing punctuation. */
    public static String normalKey(String s) {
        if (s == null) return "";
        String t = s.trim().replaceAll("\\s+", " ");
        while (t.length() > 0) {
            char ch = t.charAt(t.length() - 1);
            if ("\u3002\uff0e.\uff01!\uff1f?\uff5e~,\uff0c\u3001;\uff1b:\uff1a".indexOf(ch) >= 0) {
                t = t.substring(0, t.length() - 1).trim();
            } else {
                break;
            }
        }
        return t;
    }

    /**
     * File a bot bubble only when the same words are not already in the tail
     * of this transcript. The SSE stream and the /sync downlink can both see
     * the same answer (a socket that died after the words were written, then
     * a reconnect); this is what keeps that from showing up twice.
     */
    public static boolean appendMessageIfNew(Context c, String convId,
                                             String text, long ts) {
        String key = normalKey(text);
        if (key.length() == 0) return false;
        JSONArray arr = messages(c, convId);
        // The bootstrap look-back reaches 60 server rows, so compare against
        // a wider tail of the transcript than one screen's worth.
        int from = Math.max(0, arr.length() - 150);
        for (int i = arr.length() - 1; i >= from; i--) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || o.optInt("m", 0) != 0) continue;
            if (key.equals(normalKey(o.optString("t", "")))) return false;
        }
        appendMessage(c, convId, false, text, "", null, ts);
        return true;
    }

    /**
     * Was this reply already given an unread badge? SSE and /sync can both
     * deliver the same answer; only one of them may badge it. Keyed by the
     * normalised text so the two paths converge even though one may have
     * split the reply into bubbles first.
     */

    /** Custom backdrop for the top half of the profile drawer. */
    public static String drawerCoverPath(Context c) {
        return p(c).getString("drawer_cover_path", "");
    }

    public static void setDrawerCoverPath(Context c, String path) {
        p(c).edit().putString("drawer_cover_path", path == null ? "" : path)
                .apply();
    }

    /** 展示页: the band under the header — a picture or a muted clip. */
    public static String drawerShowPath(Context c) {
        return p(c).getString("drawer_show_path", "");
    }

    public static void setDrawerShowPath(Context c, String path) {
        p(c).edit().putString("drawer_show_path", path == null ? "" : path)
                .apply();
    }

    /** Cover clips start muted: opened mid-thought, they must not blurt. */
    public static boolean drawerMute(Context c) {
        return p(c).getBoolean("drawer_mute", true);
    }

    public static void setDrawerMute(Context c, boolean v) {
        p(c).edit().putBoolean("drawer_mute", v).apply();
    }

    /** Photo the user picked to sit behind her on the drawer's stage. */
    public static String stageBgPath(Context c) {
        return p(c).getString("stage_bg_path", "");
    }

    public static void setStageBgPath(Context c, String path) {
        p(c).edit().putString("stage_bg_path", path == null ? "" : path)
                .apply();
    }

    // ------------------------------------------------------------ appearance
    public static boolean wallpaperOn(Context c) {
        return p(c).getBoolean("wallpaper_on", false);
    }

    public static void setWallpaperOn(Context c, boolean on) {
        p(c).edit().putBoolean("wallpaper_on", on).apply();
    }

    /** Photo-derived accent colours, saved as ARGB ints (0 = not set). */
    public static int tint(Context c, String key) {
        return p(c).getInt("tint_" + key, 0);
    }

    /** Night mode is a flag now that only one theme remains. */
    public static boolean darkMode(Context c) {
        return p(c).getBoolean("night_mode", false);
    }

    public static void setDarkMode(Context c, boolean on) {
        p(c).edit().putBoolean("night_mode", on).apply();
    }

    public static void setTint(Context c, int primary, int dark, int accent) {
        p(c).edit().putInt("tint_primary", primary)
                .putInt("tint_dark", dark)
                .putInt("tint_accent", accent).apply();
    }

    public static void clearTint(Context c) {
        p(c).edit().remove("tint_primary").remove("tint_dark")
                .remove("tint_accent").apply();
    }

    // --------------------------------------------------------------- chat log
    public static boolean chatlogEnabled(Context c) {
        return p(c).getBoolean("chatlog_context", true);
    }

    public static void setChatlogEnabled(Context c, boolean v) {
        p(c).edit().putBoolean("chatlog_context", v).apply();
    }

    public static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(new Date());
    }

    public static String dayOf(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                .format(new Date(ts));
    }

    public static String lastSyncDay(Context c) {
        return p(c).getString("last_sync_day", "");
    }

    public static void setLastSyncDay(Context c, String day) {
        p(c).edit().putString("last_sync_day", day).apply();
    }

    public static String syncStatus(Context c) {
        return p(c).getString("sync_status", "还没有同步过");
    }

    public static void setSyncStatus(Context c, String s) {
        p(c).edit().putString("sync_status", s).apply();
    }

    // ---------------------------------------------------------- conversations
    public static JSONArray conversations(Context c) {
        try {
            return new JSONArray(p(c).getString(CONVS, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void saveConversations(Context c, JSONArray arr) {
        p(c).edit().putString(CONVS, arr.toString()).apply();
    }

    public static String createConversation(Context c, String title) {
        return insertConversation(c, title, "");
    }

    /**
     * The conversation a phone with none gets on first launch — 「角色」.
     *
     * It is the only one pinned to <em>this phone's</em> session id instead of
     * to its own random one, so wiping the app or installing a new build lands
     * back in the same 织星本地 session rather than opening a fresh one.
     */
    public static String createDefaultConversation(Context c) {
        return "";
    }

    private static String insertConversation(Context c, String title, String sid) {
        return insertConversation(c, title, sid, null);
    }

    /** "tg" marks the second, independent 角色 that lives on Telegram. */
    public static final String TG_KIND = "legacy_a";
    /** "gemini" is 角色 — a third character with her own persona and world. */
    public static final String GEMINI_KIND = "legacy_b";
    /** "xiaoqian" is 角色 — the fourth character. */
    public static final String XIAOQIAN_KIND = "legacy_c";

    private static String insertConversation(Context c, String title,
                                             String sid, String kind) {
        String id = UUID.randomUUID().toString();
        try {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("title", title == null || title.length() == 0 ? "新的对话" : title);
            o.put("last", "还没有消息");
            o.put("time", System.currentTimeMillis());
            o.put("pinned", 0);
            if (sid != null && sid.length() > 0) o.put("sid", sid);
            if (kind != null && kind.length() > 0) o.put("kind", kind);
            JSONArray arr = conversations(c);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < arr.length(); i++) out.put(arr.opt(i));
            saveConversations(c, out);
        } catch (Exception ignored) {
        }
        return id;
    }

    /**
     * The Telegram bot's session on this phone. Deliberately a *different*
     * webchat session from the default one: the two 角色 share the diary
     * and the persona, but must never share a chat history — that history is
     * exactly what makes them two different people.
     */
    public static String telegramSessionId(Context c) {
        return TG_CANONICAL_SESSION;
    }

    /**
     * The Telegram 角色 has ONE canonical session, pinned here just like the
     * QQ side. It used to be derived from ANDROID_ID, so every new phone opened
     * a fresh 织星本地 session — cron jobs kept writing to the old one and the
     * new phone's replies landed in a different one, which broke her context
     * and dragged her tone into the old session's self-talk. Pinning the id
     * makes cron, the app and /history/restore agree forever, on any device.
     */
    public static final String TG_CANONICAL_SESSION =
            "";

    /** Legacy stub: roles are created dynamically through persona cards. */
    public static String ensureTelegramConversation(Context c) {
        return primaryConversationId(c);
    }

    public static boolean isTelegramConversation(Context c, String convId) {
        JSONObject o = conversation(c, convId);
        return o != null && TG_KIND.equals(o.optString("kind", ""));
    }

    // ------------------------------------------------------ 角色 (a third one)
    /**
     * 角色 lives in her own 织星本地 session. The prefix is what the gateway
     * and the shim use to pick her persona, her mood and her diary — never
     * derived from the phone, so a reinstall cannot split her in two.
     */
    public static final String GEMINI_CANONICAL_SESSION =
            "";

    public static String geminiSessionId(Context c) {
        return GEMINI_CANONICAL_SESSION;
    }

    /** Legacy stub: roles are created dynamically through persona cards. */
    public static String ensureGeminiConversation(Context c) {
        return primaryConversationId(c);
    }

    /** A shipped face becomes the conversation's avatar, once. */
    private static void ensureBotAvatar(Context c, String convId,
                                        String asset, String fileName) {
        if (botAvatarPath(c, convId).length() > 0) return;
        try {
            File dir = new File(c.getFilesDir(), "bot_avatar");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, fileName);
            if (!out.exists() || out.length() == 0) {
                InputStream in = c.getAssets().open(asset);
                FileOutputStream fos = new FileOutputStream(out);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                fos.close();
                in.close();
            }
            setBotAvatarPath(c, convId, out.getAbsolutePath());
            Avatar.invalidate();
        } catch (Exception ignored) {
        }
    }

    public static boolean isGeminiConversation(Context c, String convId) {
        JSONObject o = conversation(c, convId);
        return o != null && GEMINI_KIND.equals(o.optString("kind", ""));
    }

    /** Dynamic identity key bound to a persona card, or the conv id itself. */
    public static String kindOf(Context c, String convId) {
        return PersonaCard.whoFor(c, convId);
    }

    /** The conversation owned by a dynamic identity, or "" when absent. */
    public static String convForKind(Context c, String kind) {
        return PersonaCard.convIdFor(c, kind);
    }

    public static String geminiConversationId(Context c) {
        JSONArray arr = conversations(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && GEMINI_KIND.equals(o.optString("kind", ""))) {
                return o.optString("id", "");
            }
        }
        return "";
    }

    // ------------------------------------------------------ 角色 (a fourth one)
    public static final String XIAOQIAN_CANONICAL_SESSION =
            "";

    public static String xiaoqianSessionId(Context c) {
        return XIAOQIAN_CANONICAL_SESSION;
    }

    /** Legacy stub: roles are created dynamically through persona cards. */
    public static String ensureXiaoqianConversation(Context c) {
        return primaryConversationId(c);
    }

    public static boolean isXiaoqianConversation(Context c, String convId) {
        JSONObject o = conversation(c, convId);
        return o != null && XIAOQIAN_KIND.equals(o.optString("kind", ""));
    }

    public static String xiaoqianConversationId(Context c) {
        JSONArray arr = conversations(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && XIAOQIAN_KIND.equals(o.optString("kind", ""))) {
                return o.optString("id", "");
            }
        }
        return "";
    }

    /**
     * The id 织星本地 files this conversation under.
     *
     * Older conversations have no {@code sid} and simply use their own id; the
     * default one carries {@link #deviceSessionId}. Keeping the two apart is
     * what stops a new local id from creating a new server session.
     */
    public static String sessionId(Context c, String convId) {
        if (convId == null || convId.length() == 0) return convId;
        JSONObject o = conversation(c, convId);
        if (o == null) return convId;
        String sid = o.optString("sid", "");
        return sid.length() == 0 ? convId : sid;
    }

    /**
     * Re-point a conversation at another server session. Used once, when a
     * phone that has nothing locally adopts the session already on the server.
     */
    public static void setSessionId(Context c, String convId, String sid) {
        if (convId == null || sid == null || sid.length() == 0) return;
        try {
            JSONArray arr = conversations(c);
            boolean touched = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !convId.equals(o.optString("id"))) continue;
                if (sid.equals(o.optString("sid", ""))) return;
                o.put("sid", sid);
                touched = true;
                break;
            }
            if (touched) saveConversations(c, arr);
        } catch (Exception ignored) {
        }
    }

    /**
     * One session id per phone, derived from ANDROID_ID with a name-based UUID.
     *
     * A random UUID per install made every reinstall look like a new person to
     * 织星本地 — a new session in its database, and no memory of the last one.
     * A value computed from the device instead stays the same across
     * reconnects, updates and a wiped data directory.
     */
    public static String deviceSessionId(Context c) {
        String seed = "";
        try {
            seed = android.provider.Settings.Secure.getString(
                    c.getContentResolver(),
                    android.provider.Settings.Secure.ANDROID_ID);
        } catch (Exception ignored) {
        }
        if (seed == null || seed.length() == 0) seed = deviceId(c);
        try {
            return UUID.nameUUIDFromBytes(
                    ("weavestars-session:" + seed).getBytes("UTF-8")).toString();
        } catch (Exception e) {
            return "weavestars-" + seed;
        }
    }

    public static JSONObject conversation(Context c, String id) {
        JSONArray arr = conversations(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    public static void touchConversation(Context c, String id, String last) {
        try {
            JSONArray arr = conversations(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) {
                    o.put("last", last == null ? "" : last);
                    o.put("time", System.currentTimeMillis());
                    break;
                }
            }
            saveConversations(c, arr);
        } catch (Exception ignored) {
        }
    }

    // SSE and /sync can both carry the same reply. Whichever path files it
    // first decides the unread badge; the other must not double-count or,
    // worse, skip it because appendMessageIfNew saw a duplicate. A short
    // ledger keyed by the reply text keeps both paths consistent.
    private static final String UNREAD_LEDGER = "unread_ledger_v1";
    private static final long UNREAD_LEDGER_MS = 10 * 60 * 1000L;

    /** True when this reply has NOT been accounted for yet; claims it. */
    public static boolean claimUnread(Context c, String convId, String text) {
        if (c == null || convId == null || text == null) return false;
        String key = convId + "|" + normalKey(text);
        if (key.length() <= convId.length() + 1) return false;
        try {
            JSONArray arr;
            try { arr = new JSONArray(p(c).getString(UNREAD_LEDGER, "[]")); }
            catch (Exception e) { arr = new JSONArray(); }
            long now = System.currentTimeMillis();
            JSONArray kept = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (now - o.optLong("t", 0) < UNREAD_LEDGER_MS) kept.put(o);
            }
            for (int i = 0; i < kept.length(); i++) {
                JSONObject o = kept.optJSONObject(i);
                if (key.equals(o.optString("k", ""))) return false;
            }
            JSONObject row = new JSONObject();
            row.put("k", key);
            row.put("t", now);
            kept.put(row);
            p(c).edit().putString(UNREAD_LEDGER, kept.toString()).apply();
            return true;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** A reply landed while the conversation was off screen. */
    public static void markUnread(Context c, String id) {
        markUnread(c, id, 1);
    }

    /**
     * A single turn can arrive as several bubbles: {@code ChatBus} saves one
     * row per part and {@code ChatActivity} draws one bubble per part. The
     * badge has to count those bubbles, not the turns — a five-message answer
     * used to show "1 条未读" while the chat held five new rows.
     */
    public static void markUnread(Context c, String id, int count) {
        final int add = Math.max(1, count);
        try {
            JSONArray arr = conversations(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) {
                    o.put("unread", o.optInt("unread", 0) + add);
                    break;
                }
            }
            saveConversations(c, arr);
        } catch (Exception ignored) {
        }
    }

    public static void clearUnread(Context c, String id) {
        try {
            JSONArray arr = conversations(c);
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))
                        && o.optInt("unread", 0) != 0) {
                    o.put("unread", 0);
                    changed = true;
                    break;
                }
            }
            if (changed) saveConversations(c, arr);
        } catch (Exception ignored) {
        }
    }

    public static int unread(Context c, String id) {
        JSONObject o = conversation(c, id);
        return o == null ? 0 : o.optInt("unread", 0);
    }

    public static int totalUnread(Context c) {
        JSONArray arr = conversations(c);
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) n += o.optInt("unread", 0);
        }
        return n;
    }

    /**
     * A name the user typed. It is recorded as "titled", which makes the
     * automatic first-message naming step below keep its hands off for good.
     */
    public static void renameConversation(Context c, String id, String title) {
        try {
            JSONArray arr = conversations(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) {
                    o.put("title", title);
                    o.put("titled", 1);
                    break;
                }
            }
            saveConversations(c, arr);
        } catch (Exception ignored) {
        }
    }

    public static boolean titleLocked(Context c, String id) {
        JSONObject o = conversation(c, id);
        return o != null && o.optInt("titled", 0) == 1;
    }

    /**
     * Name a conversation after its first message. Refuses as soon as the user
     * has named it themselves, and also once a real name already exists.
     *
     * @return true when the title was actually changed.
     */
    public static boolean autoTitle(Context c, String id, String title) {
        if (title == null || title.length() == 0) return false;
        try {
            JSONArray arr = conversations(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || !id.equals(o.optString("id"))) continue;
                if (o.optInt("titled", 0) == 1) return false;
                String cur = o.optString("title", "");
                if (!"新的对话".equals(cur) && !"角色".equals(cur)) {
                    return false;
                }
                o.put("title", title);
                saveConversations(c, arr);
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static void pinConversation(Context c, String id, boolean pinned) {
        try {
            JSONArray arr = conversations(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) {
                    o.put("pinned", pinned ? 1 : 0);
                    break;
                }
            }
            saveConversations(c, arr);
        } catch (Exception ignored) {
        }
    }

    public static void deleteConversation(Context c, String id) {
        try {
            JSONArray arr = conversations(c);
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id"))) out.put(o);
            }
            saveConversations(c, out);
            p(c).edit().remove(MSG_PREFIX + id).apply();
        } catch (Exception ignored) {
        }
    }

    // --------------------------------------------------------------- messages
    public static JSONArray messages(Context c, String convId) {
        try {
            return new JSONArray(p(c).getString(MSG_PREFIX + convId, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static void appendMessage(Context c, String convId, boolean mine,
                                     String text, String thinking, String image) {
        appendMessage(c, convId, mine, text, thinking, image,
                System.currentTimeMillis());
    }

    public static void appendMessage(Context c, String convId, boolean mine,
                                     String text, String thinking, String image,
                                     long ts) {
        appendMessage(c, convId, mine, text, thinking, image, ts, null);
    }

    /**
     * @param quote the line this message answers, for 回复. Stored with the
     *              message so the quoted block survives a restart instead of
     *              living only in the view that happened to be on screen.
     */
    public static void appendMessage(Context c, String convId, boolean mine,
                                     String text, String thinking, String image,
                                     long ts, String quote) {
        if (!saveHistory(c)) return;
        try {
            JSONArray arr = messages(c, convId);
            JSONObject o = new JSONObject();
            o.put("m", mine ? 1 : 0);
            o.put("t", text == null ? "" : text);
            o.put("h", thinking == null ? "" : thinking);
            o.put("i", image == null ? "" : image);
            o.put("s", ts);
            if (quote != null && quote.length() > 0) o.put("q", quote);
            arr.put(o);
            if (arr.length() > MAX_MESSAGES) {
                JSONArray trimmed = new JSONArray();
                for (int i = arr.length() - MAX_MESSAGES; i < arr.length(); i++) {
                    trimmed.put(arr.opt(i));
                }
                arr = trimmed;
            }
            p(c).edit().putString(MSG_PREFIX + convId, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * A centred system notice ("你戳了戳角色~") saved as a message so it
     * survives a restart. Flagged f=1: it is a UI flourish, never sent to the
     * model as part of the conversation context (see transcript()).
     */
    public static void appendPoke(Context c, String convId, String text,
                                  long ts) {
        if (!saveHistory(c)) return;
        try {
            JSONArray arr = messages(c, convId);
            JSONObject o = new JSONObject();
            o.put("m", 0);
            o.put("t", text == null ? "" : text);
            o.put("h", "");
            o.put("i", "");
            o.put("s", ts);
            o.put("f", 1);
            arr.put(o);
            if (arr.length() > MAX_MESSAGES) {
                JSONArray trimmed = new JSONArray();
                for (int i = arr.length() - MAX_MESSAGES; i < arr.length(); i++) {
                    trimmed.put(arr.opt(i));
                }
                arr = trimmed;
            }
            p(c).edit().putString(MSG_PREFIX + convId, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------- quick commands
    /** The 指令 menu is user-editable now; these are only the initial rows. */
    public static final String[] DEFAULT_COMMANDS = {
        "帮我总结一下我们刚才聊的",
        "今天适合做什么",
        "讲个冷笑话",
        "帮我列个待办清单",
        "你现在在想什么",
        "换个话题吧"
    };

    /** Never empty: deleting every row falls back to one editable row. */
    public static java.util.List<String> commands(Context c) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        String raw = p(c).getString("quick_commands_v1", "");
        if (raw.length() == 0) {
            for (String s : DEFAULT_COMMANDS) out.add(s);
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "");
                if (s.length() > 0) out.add(s);
            }
        } catch (Exception ignored) {
            for (String s : DEFAULT_COMMANDS) out.add(s);
        }
        return out;
    }

    public static void saveCommands(Context c, java.util.List<String> rows) {
        JSONArray arr = new JSONArray();
        for (String s : rows) {
            String v = s == null ? "" : s.trim();
            if (v.length() > 0) arr.put(v.length() > 120 ? v.substring(0, 120) : v);
        }
        p(c).edit().putString("quick_commands_v1", arr.toString()).apply();
    }

    public static void resetCommands(Context c) {
        p(c).edit().remove("quick_commands_v1").apply();
    }

    // ------------------------------------------------- Telegram past mirror

    /** One imported Telegram turn. "g" marks it as read-only history. */
    private static JSONObject mirrorRow(boolean mine, String text, long ts) {
        try {
            JSONObject o = new JSONObject();
            o.put("m", mine ? 1 : 0);
            o.put("t", text == null ? "" : text);
            o.put("h", "");
            o.put("i", "");
            o.put("s", ts);
            o.put("g", 1);
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    /** Turn a /tg/history "entries" slice into local message rows. */
    public static JSONArray mirrorRows(JSONArray entries, int start, long base) {
        JSONArray rows = new JSONArray();
        if (entries == null) return rows;
        for (int i = Math.max(0, start); i < entries.length(); i++) {
            JSONObject o = entries.optJSONObject(i);
            if (o == null) continue;
            // Old gateways still pass the Telegram adapter's &&mood&& tags.
            String text = o.optString("text", "")
                    .replaceAll("&&[A-Za-z_]{1,24}&&", " ")
                    .replaceAll("\\s+", " ").trim();
            if (text.length() == 0) continue;
            JSONObject row = mirrorRow("user".equals(o.optString("role", "")),
                    text, base + (i - start) * 1000L);
            if (row != null) rows.put(row);
        }
        return rows;
    }

    private static void writeRows(Context c, String convId, JSONArray arr) {
        try {
            if (arr.length() > MAX_MESSAGES) {
                JSONArray trimmed = new JSONArray();
                for (int i = arr.length() - MAX_MESSAGES; i < arr.length(); i++)
                    trimmed.put(arr.opt(i));
                arr = trimmed;
            }
            p(c).edit().putString(MSG_PREFIX + convId, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** First mirror: the Telegram past belongs *above* the local chat. */
    public static int prependMirrorRows(Context c, String convId, JSONArray rows) {
        if (!saveHistory(c) || rows == null || rows.length() == 0) return 0;
        JSONArray arr = messages(c, convId);
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.length(); i++) out.put(rows.opt(i));
        for (int i = 0; i < arr.length(); i++) out.put(arr.opt(i));
        writeRows(c, convId, out);
        return rows.length();
    }

    /** Later Telegram turns arrived after this chat started: append them. */
    public static int appendMirrorRows(Context c, String convId, JSONArray rows) {
        if (!saveHistory(c) || rows == null || rows.length() == 0) return 0;
        JSONArray arr = messages(c, convId);
        for (int i = 0; i < rows.length(); i++) arr.put(rows.opt(i));
        writeRows(c, convId, arr);
        return rows.length();
    }

    /** Fingerprint of the last imported turn, for incremental sync. */
    public static String tgMirrorMark(Context c, String convId) {
        return p(c).getString("tg_mirror_" + convId, "");
    }

    public static void setTgMirrorMark(Context c, String convId, String mark) {
        p(c).edit().putString("tg_mirror_" + convId, mark).apply();
    }

    /**
     * One-time cleanup for the 角色 tab. Before 3.2.23 this tab was a blank
     * webchat session, so it holds a handful of "主人在叫我？" / "我是蓝汐呀"
     * turns that are not part of the Telegram conversation at all. The
     * gateway rebuilds that same context from the real Telegram history, so
     * the local view has to let them go too. Mirrored rows (g=1) survive and
     * anything typed after this point is never touched again.
     */
    public static boolean purgeTgSeed(Context c, String convId) {
        String key = "tg_seed_purged_" + convId;
        if (p(c).getBoolean(key, false) || !isTelegramConversation(c, convId))
            return false;
        try {
            JSONArray arr = messages(c, convId);
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optInt("g", 0) == 1) out.put(o);
            }
            // No mirror yet: wait for the sync instead of emptying the chat.
            if (out.length() == 0) return false;
            if (arr.length() == out.length()) {
                p(c).edit().putBoolean(key, true).apply();
                return false;
            }
            writeRows(c, convId, out);
            p(c).edit().putBoolean(key, true).apply();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Drop the exact outgoing message that failed to send, by timestamp. */
    public static void removeOutgoing(Context c, String convId, long ts) {
        try {
            JSONArray arr = messages(c, convId);
            JSONArray out = new JSONArray();
            boolean removed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (!removed && o.optInt("m", 0) == 1
                        && o.optLong("s", -1) == ts) {
                    removed = true;
                    continue;
                }
                out.put(o);
            }
            if (removed) {
                p(c).edit().putString(MSG_PREFIX + convId, out.toString()).apply();
            }
        } catch (Exception ignored) {
        }
    }

    public static void clearMessages(Context c, String convId) {
        p(c).edit().remove(MSG_PREFIX + convId).apply();
    }

    /**
     * Repair history written by builds up to 3.2.16.
     *
     * 织星本地 announces each segment of a reply and then announces the joined
     * result, so one turn could be stored as A, B, A, B. Those repeats are
     * indistinguishable from a bug and nothing else in the log looks like
     * them: inside a single turn the same sentence twice is never intended.
     * A turn here is one run of bot messages after a message of the user's, so
     * a sentence she says again in a later turn is untouched.
     *
     * @return how many duplicate rows were removed.
     */
    public static int repairRepeats(Context c, String convId) {
        try {
            JSONArray arr = messages(c, convId);
            JSONArray out = new JSONArray();
            java.util.Set<String> said = new java.util.HashSet<String>();
            // Words said before the photo in this turn. 织星本地 re-runs the
            // model after a sticker tool call, so anything after the photo
            // that merely repeats these is a second, unwanted take.
            java.util.List<String> beforePhoto =
                    new java.util.ArrayList<String>();
            boolean afterPhoto = false;
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                // Mirrored Telegram turns are a historical transcript with
                // deliberately short, repeated asides. Never collapse them.
                if (o.optInt("g", 0) == 1) {
                    out.put(o);
                    continue;
                }
                boolean mine = o.optInt("m", 0) == 1;
                if (mine) {
                    // A local build filed the owner's line twice; drop the
                    // adjacent duplicate so history never feeds it twice.
                    String myText = o.optString("t", "");
                    int len = out.length();
                    if (len > 0 && myText.length() > 0) {
                        JSONObject prev = out.optJSONObject(len - 1);
                        if (prev != null && prev.optInt("m", 0) == 1
                                && myText.equals(prev.optString("t", ""))) {
                            changed = true;
                            continue;
                        }
                    }
                    said.clear();
                    beforePhoto.clear();
                    afterPhoto = false;
                    out.put(o);
                    continue;
                }
                String text = o.optString("t", "");
                String key = repeatKey(text);
                if (key.length() >= 6 && said.contains(key)) {
                    changed = true;
                    continue;
                }
                if (isPhotoText(text)) {
                    afterPhoto = true;
                    said.add(key);
                    out.put(o);
                    continue;
                }
                if (afterPhoto && looksLikeEcho(text, beforePhoto)) {
                    changed = true;
                    continue;
                }
                said.add(key);
                if (!afterPhoto) beforePhoto.add(text);
                out.put(o);
            }
            if (changed) {
                p(c).edit().putString(MSG_PREFIX + convId, out.toString())
                        .apply();
            }
            return arr.length() - out.length();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Comparison form for {@link #repairRepeats}: no trailing punctuation. */
    private static String repeatKey(String s) {
        if (s == null) return "";
        String t = s.trim().replaceAll("\\s+", " ");
        while (t.length() > 0) {
            char last = t.charAt(t.length() - 1);
            if ("。．.！!？?～~，,、;；:：".indexOf(last) >= 0) {
                t = t.substring(0, t.length() - 1).trim();
            } else {
                break;
            }
        }
        return t;
    }

    /** A picture she sent is stored as the literal text "[IMAGE]name.jpg". */
    public static boolean isPhotoText(String s) {
        return s != null && s.contains("[IMAGE]");
    }

    private static final String ECHO_PUNCT =
            "。．.！!？?～~，,、;；:：—－-…·'\"“”‘’()（）[]【】<>《》";

    /**
     * Loose comparison form: no whitespace, no punctuation, lower case. The
     * second take of a reply differs by punctuation more often than by words
     * ("呜——被主人抓到了" vs "呜，被主人抓到了").
     */
    public static String echoKey(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c) || ECHO_PUNCT.indexOf(c) >= 0)
                continue;
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /**
     * True when {@code cand} only says again what {@code earlier} already said.
     * Used for the words that arrive after a photo in the same turn; a genuinely
     * new sentence keeps its bubble. Character-pair overlap catches the lightly
     * rewritten, merged repeat without a language model or a fuzzy library.
     */
    public static boolean looksLikeEcho(String cand,
                                        java.util.Collection<String> earlier) {
        String n = echoKey(cand);
        if (n.length() == 0 || earlier == null || earlier.isEmpty())
            return false;
        StringBuilder all = new StringBuilder();
        for (String e : earlier) {
            String k = echoKey(e);
            if (k.length() == 0) continue;
            all.append(k);
            if (n.equals(k)) return true;
            if (n.length() >= 4 && k.length() >= 4
                    && (n.contains(k) || k.contains(n))) return true;
        }
        String joined = all.toString();
        if (n.length() >= 4 && joined.contains(n)) return true;
        if (n.length() >= 6) {
            int hit = 0, total = 0;
            for (int i = 0; i + 2 <= n.length(); i++) {
                total++;
                if (joined.contains(n.substring(i, i + 2))) hit++;
            }
            if (total >= 4 && hit * 5 >= total * 4) return true;
        }
        return false;
    }

    public static void clearAllMessages(Context c) {
        SharedPreferences.Editor ed = p(c).edit();
        JSONArray arr = conversations(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) ed.remove(MSG_PREFIX + o.optString("id"));
        }
        ed.apply();
    }

    public static String transcript(Context c, String convId) {
        JSONArray arr = messages(c, convId);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            // System notices (戳一戳 等) are UI only — never feed them to the
            // model as if she or the user had said them.
            if (o.optInt("f", 0) == 1) continue;
            String t = o.optString("t", "");
            if (t.length() == 0 && o.optString("i", "").length() > 0) t = "[图片]";
            // Media tokens must not leak into her memory context as raw paths.
            if (ChatMedia.isVoice(t)) t = "[语音]";
            else if (ChatMedia.isFile(t)) {
                String[] p = ChatMedia.fileParts(t);
                t = "[文件] " + (p == null ? "" : p[1]);
            }
            sb.append(o.optInt("m", 0) == 1 ? "我： " : "角色： ")
              .append(t).append('\n');
        }
        return sb.toString().trim();
    }

    // ----------------------------------------------------------------- search
    /**
     * Full-text scan over every local conversation. Results are newest first
     * and capped so the dialog stays light.
     */
    public static JSONArray search(Context c, String query) {
        JSONArray out = new JSONArray();
        String needle = query == null ? ""
                : query.trim().toLowerCase(Locale.getDefault());
        if (needle.length() == 0) return out;

        List<JSONObject> hits = new ArrayList<JSONObject>();
        JSONArray convs = conversations(c);
        for (int i = 0; i < convs.length(); i++) {
            JSONObject conv = convs.optJSONObject(i);
            if (conv == null) continue;
            String id = conv.optString("id", "");
            String title = conv.optString("title", "对话");
            JSONArray arr = messages(c, id);
            for (int j = 0; j < arr.length(); j++) {
                JSONObject m = arr.optJSONObject(j);
                if (m == null) continue;
                String text = m.optString("t", "");
                if (text.length() == 0) continue;
                if (text.toLowerCase(Locale.getDefault())
                        .indexOf(needle) < 0) continue;
                try {
                    JSONObject hit = new JSONObject();
                    hit.put("cid", id);
                    hit.put("title", title);
                    hit.put("mine", m.optInt("m", 0));
                    hit.put("text", text);
                    hit.put("ts", m.optLong("s", 0L));
                    hits.add(hit);
                } catch (Exception ignored) {
                }
            }
        }

        Collections.sort(hits, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                long x = a.optLong("ts", 0L);
                long y = b.optLong("ts", 0L);
                return x == y ? 0 : (x < y ? 1 : -1);
            }
        });

        int limit = Math.min(hits.size(), 60);
        for (int i = 0; i < limit; i++) out.put(hits.get(i));
        return out;
    }

    // ---------------------------------------------------------- group chats
    private static final String GROUPS = "groups_v1";
    private static final String GROUP_MSG_PREFIX = "groupmsg_v1_";

    public static JSONArray groups(Context c) {
        try {
            JSONArray arr = new JSONArray(p(c).getString(GROUPS, "[]"));
            return arr != null ? arr : new JSONArray();
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void saveGroups(Context c, JSONArray arr) {
        p(c).edit().putString(GROUPS, arr.toString()).apply();
    }

    public static JSONObject group(Context c, String id) {
        JSONArray arr = groups(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    public static void putGroup(Context c, JSONObject g) {
        String id = g.optString("id");
        JSONArray arr = groups(c);
        boolean found = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) {
                try {
                    arr.put(i, g);
                } catch (Exception e) {
                    return;
                }
                found = true;
                break;
            }
        }
        if (!found) arr.put(g);
        saveGroups(c, arr);
    }

    /** Remove one group and every local trace of it (messages + cached photo). */
    public static void dropGroup(Context c, String gid) {
        JSONArray arr = groups(c);
        JSONArray kept = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && gid.equals(o.optString("id"))) continue;
            kept.put(o);
        }
        SharedPreferences.Editor ed = p(c).edit();
        ed.putString(GROUPS, kept.toString());
        ed.remove(GROUP_MSG_PREFIX + gid);
        ed.apply();
        File avatar = new File(c.getFilesDir(), "group_avatar_" + gid + ".jpg");
        if (avatar.isFile()) avatar.delete();
        Avatar.invalidate();
    }

    /**
     * One-time migration: the early group-chat sample left a "tmp-test" room
     * on some phones after its server copy was cleaned. Drop it silently once
     * so the list only shows rooms the owner actually uses.
     */
    public static void cleanupStaleGroups(Context c) {
        final String flag = "group_stale_cleaned_v1";
        if (p(c).getBoolean(flag, false)) return;
        JSONArray arr = groups(c);
        for (int i = arr.length() - 1; i >= 0; i--) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String name = o.optString("name", "");
            if ("tmp-test".equals(name) || "test".equals(name)) {
                dropGroup(c, o.optString("id"));
            }
        }
        p(c).edit().putBoolean(flag, true).apply();
    }

    public static JSONArray groupMessages(Context c, String gid) {
        try {
            return new JSONArray(p(c).getString(GROUP_MSG_PREFIX + gid, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static void saveGroupMessages(Context c, String gid, JSONArray rows) {
        p(c).edit().putString(GROUP_MSG_PREFIX + gid, rows.toString()).apply();
    }

    /** Downlink cursor for group replies piggybacked on /sync. */
    public static long groupSyncCursor(Context c) {
        return p(c).getLong("group_sync_cursor", 0L);
    }

    public static void advanceGroupSyncCursor(Context c, long v) {
        long old = p(c).getLong("group_sync_cursor", 0L);
        if (v > old) p(c).edit().putLong("group_sync_cursor", v).apply();
    }

    /** File one downlink row into a room's cache by global mid; false = dup. */
    public static boolean appendGroupMessageIfNew(Context c, String gid,
            JSONObject row) {
        int mid = row.optInt("mid", 0);
        JSONArray rows = groupMessages(c, gid);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject prior = rows.optJSONObject(i);
            if (prior != null && mid > 0 && prior.optInt("mid") == mid) {
                return false;
            }
        }
        rows.put(row);
        saveGroupMessages(c, gid, rows);
        return true;
    }

    /** Rebuild a group card's preview from the locally stored last message. */
    public static void refreshGroupLast(Context c, String gid) {
        JSONArray rows = groupMessages(c, gid);
        if (rows.length() == 0) return;
        JSONObject last = rows.optJSONObject(rows.length() - 1);
        if (last == null) return;
        JSONArray arr = groups(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && gid.equals(o.optString("id"))) {
                JSONObject pv = new JSONObject();
                try {
                    pv.put("who", last.optString("who", "me"));
                    pv.put("text", last.optString("text", ""));
                    long ts = last.optLong("t", 0);
                    pv.put("ts", ts > 100000000000L ? ts / 1000L : ts);
                    o.put("last", pv);
                } catch (Exception ignored) {
                    return;
                }
                saveGroups(c, arr);
                return;
            }
        }
    }

    /** Refresh a group card's preview line from a downlink reply. */
    public static void touchGroup(Context c, String gid, String preview) {
        JSONArray arr = groups(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && gid.equals(o.optString("id"))) {
                JSONObject last = o.optJSONObject("last");
                if (last == null) last = new JSONObject();
                try {
                    last.put("who", "bot");
                    last.put("text", preview);
                    last.put("ts", System.currentTimeMillis() / 1000L);
                    o.put("last", last);
                } catch (Exception ignored) {
                    return;
                }
                break;
            }
        }
        saveGroups(c, arr);
    }

    /** Add unread bubbles to a group card (groups live outside conversations). */
    public static void markGroupUnread(Context c, String gid, int count) {
        JSONArray arr = groups(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && gid.equals(o.optString("id"))) {
                try {
                    o.put("unread", o.optInt("unread", 0) + Math.max(1, count));
                } catch (Exception ignored) {}
                break;
            }
        }
        saveGroups(c, arr);
    }

    public static void clearGroupUnread(Context c, String gid) {
        JSONArray arr = groups(c);
        boolean changed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && gid.equals(o.optString("id"))
                    && o.optInt("unread", 0) != 0) {
                try {
                    o.put("unread", 0);
                    changed = true;
                } catch (Exception ignored) {}
                break;
            }
        }
        if (changed) saveGroups(c, arr);
    }

    public static int groupUnread(Context c, String gid) {
        JSONObject g = group(c, gid);
        return g == null ? 0 : g.optInt("unread", 0);
    }

    /** Group unread counts toward the dock badge and launcher title. */
    public static int totalGroupUnread(Context c) {
        JSONArray arr = groups(c);
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) n += o.optInt("unread", 0);
        }
        return n;
    }

    public static void clearGroupData(Context c) {
        SharedPreferences.Editor ed = p(c).edit();
        ed.remove(GROUPS);
        JSONArray arr = groups(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) ed.remove(GROUP_MSG_PREFIX + o.optString("id"));
        }
        ed.apply();
    }

    public static String groupRoleName(String who) {
        return LocalData.whoName(who);
    }

    /** Group avatar: a local jpg cached from the server, or the chosen photo. */
    public static String groupAvatarPath(Context c, String gid) {
        return new File(c.getFilesDir(), "group_avatar_" + gid + ".jpg")
                .getAbsolutePath();
    }

    /** Cache the server copy so a group photo survives reinstalls/devices. */
    public static String saveGroupAvatar(Context c, String gid, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0 || gid == null) return "";
        File f = new File(c.getFilesDir(), "group_avatar_" + gid + ".jpg");
        try {
            FileOutputStream fos = new FileOutputStream(f);
            try { fos.write(jpeg); fos.flush(); } finally { fos.close(); }
            Avatar.invalidate();
            return f.getAbsolutePath();
        } catch (Exception e) {
            return "";
        }
    }

    public static String groupName(Context c, String gid) {
        JSONObject g = group(c, gid);
        return g == null ? "群聊" : g.optString("name", "群聊");
    }

}
