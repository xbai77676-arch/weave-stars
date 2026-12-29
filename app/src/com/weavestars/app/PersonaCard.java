package com.weavestars.app;

import android.content.Context;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * User-created persona cards for the phone-local brain.
 *
 * Every role is identified by a dynamic {@code who} key generated when the
 * card is created. Diary, moments, mood, memory and group membership are all
 * isolated by that key — no built-in roles, no fixed identity list.
 */
public final class PersonaCard {
    private PersonaCard() {}

    private static final String KEY = "lb_personas";
    private static final String CONVS = "conversations_v3";

    public static JSONArray all(Context c) {
        try {
            String raw = Store.p(c).getString(KEY, "");
            if (raw.length() > 2) return new JSONArray(raw);
        } catch (Exception ignored) {}
        JSONArray empty = new JSONArray();
        Store.p(c).edit().putString(KEY, empty.toString()).apply();
        return empty;
    }

    public static JSONObject get(Context c, String id) {
        JSONArray arr = all(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && id.equals(o.optString("id", ""))) return o;
        }
        return null;
    }

    /** Find the persona card backing a Messages-page conversation. */
    public static JSONObject byConv(Context c, String convId) {
        if (convId == null || convId.length() == 0) return null;
        JSONArray arr = all(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String cid = o.optString("convId", "");
            if (convId.equals(cid)) return o;
        }
        return null;
    }

    /** Save a new or edited card and mirror it into MessagesPage. */
    public static void save(Context c, JSONObject o) throws Exception {
        JSONArray arr = all(c);
        String id = o.optString("id", "");
        if (id.length() == 0) {
            id = "p_" + Long.toHexString(System.currentTimeMillis());
            o.put("id", id);
        }
        String name = o.optString("name", "").trim();
        if (name.length() == 0) name = "新角色";
        o.put("name", name);
        String who = o.optString("who", "");
        if (who.length() == 0) who = id;
        o.put("who", who);

        String convId = o.optString("convId", "");
        if (convId.length() == 0) {
            convId = Store.createConversation(c, name);
            o.put("convId", convId);
        }
        boolean found = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e != null && id.equals(e.optString("id", ""))) {
                arr.put(i, o);
                found = true;
                break;
            }
        }
        if (!found) arr.put(o);
        Store.p(c).edit().putString(KEY, arr.toString()).apply();
        syncOne(c, o);
        clearTtsCache(c);
    }

    /** Voice id configured for one protocol on this role; "" means inherit global. */
    public static String voiceId(Context c, String who, String proto) {
        if (who == null || who.length() == 0 || proto == null || proto.length() == 0) return "";
        JSONArray arr = all(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && who.equals(o.optString("who", ""))) {
                JSONObject ids = o.optJSONObject("voice_ids");
                return ids == null ? "" : ids.optString(proto, "").trim();
            }
        }
        return "";
    }

    /** Save one protocol's voice id on a role and clear cached mp3s. */
    public static void setVoiceId(Context c, String cardId, String proto, String voice)
            throws Exception {
        JSONObject o = get(c, cardId);
        if (o == null) return;
        JSONObject ids = o.optJSONObject("voice_ids");
        if (ids == null) ids = new JSONObject();
        if (voice == null || voice.trim().length() == 0) ids.remove(proto);
        else ids.put(proto, voice.trim());
        o.put("voice_ids", ids);
        save(c, o);
    }

    /** Drop cached mp3s so voice_prompt / voice ids / clone sample edits take effect at once. */
    public static void clearTtsCache(Context c) {
        try {
            File dir = new File(c.getFilesDir(), "tts");
            if (!dir.isDirectory()) return;
            File[] files = dir.listFiles();
            if (files == null) return;
            for (int i = 0; i < files.length; i++)
                if (files[i].isFile() && files[i].getName().endsWith(".mp3"))
                    files[i].delete();
        } catch (Exception ignored) {}
    }

    public static void remove(Context c, String id) {
        JSONArray arr = all(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null || id.equals(e.optString("id", ""))) continue;
            out.put(e);
        }
        Store.p(c).edit().putString(KEY, out.toString()).apply();
    }

    /** Keep Messages-page conversation names, avatars and ids in sync. */
    public static void syncAll(Context c) {
        try {
            JSONArray arr = all(c);
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    syncOne(c, o);
                    if (o.optString("convId", "").length() > 0) changed = true;
                }
            }
            if (changed && !"[]".equals(Store.p(c).getString(KEY, "")))
                Store.p(c).edit().putString(KEY, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private static void syncOne(Context c, JSONObject o) {
        try {
            String convId = o.optString("convId", "");
            if (convId.length() == 0) return;
            String name = o.optString("name", "").trim();
            if (name.length() == 0) name = "新角色";
            setConvTitle(c, convId, name);
            Store.setBotName(c, convId, name);
            String avatar = o.optString("avatar", "");
            if (avatar.length() > 0) Store.setBotAvatarPath(c, convId, avatar);
            String gender = o.optString("gender", "");
            if (gender.length() > 0) Store.setBotField(c, convId, "gender", gender);
        } catch (Exception ignored) {}
    }

    private static void setConvTitle(Context c, String convId, String title) {
        try {
            JSONArray arr = new JSONArray(Store.p(c).getString(CONVS, "[]"));
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && convId.equals(o.optString("id", ""))) {
                    o.put("title", title);
                    changed = true;
                    break;
                }
            }
            if (changed) Store.p(c).edit().putString(CONVS, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Build the persona portion of the system prompt from the form fields. */
    public static String buildPrompt(JSONObject o) {
        String name = o.optString("name", "新角色");
        String sign = o.optString("sign", "").trim();
        String gender = o.optString("gender", "").trim();
        String trait = o.optString("trait", "").trim();
        String call = o.optString("call", "").trim();
        StringBuilder sb = new StringBuilder();
        sb.append("你是「").append(name).append("」");
        if (sign.length() > 0) sb.append("，").append(sign);
        if (gender.length() > 0 && !"暂不展示".equals(gender))
            sb.append("。性别：").append(gender);
        if (trait.length() > 0) sb.append("。性格：").append(trait);
        sb.append("。称呼对方「").append(call.length() > 0 ? call : "你")
          .append("」，署名统一用「").append(name).append("」，")
          .append("不要自称其他角色，不要输出思考过程或角色说明。");
        String adv = o.optString("prompt", "").trim();
        if (adv.length() > 0) sb.append("\n【补充人格设定】").append(adv);
        return sb.toString();
    }

    /** Full system prompt for a conversation: persona + time + mood + memory. */
    public static String promptFor(Context c, String convId) throws Exception {
        JSONObject card = byConv(c, convId);
        String persona;
        String who;
        String name;
        if (card != null) {
            persona = buildPrompt(card);
            who = card.optString("who", convId);
            name = card.optString("name", "新角色");
        } else {
            who = whoFor(c, convId);
            name = LocalData.whoName(who);
            persona = "你是「" + name + "」，按对话上下文自然回应，"
                    + "署名统一用「" + name + "」，不要输出思考过程或角色说明。";
        }
        StringBuilder sb = new StringBuilder("【角色设定】\n").append(persona)
                .append("\n当前本地时间：")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm (EEE)", Locale.CHINA)
                        .format(new Date()))
                .append("\n一次回复 2~4 个短气泡，每个气泡之间换行，句间带自然标点。");
        JSONObject mood = LocalData.moodGet(c, who);
        sb.append("\n【此刻心情】").append(mood.optString("label", "平静"))
         .append("（").append(mood.optString("why", "没什么特别的事")).append("）")
          .append("，").append(mood.optString("gap", "刚刚还在说话"));
        java.util.List<String> mem = LocalData.memoryRecall(c, who, 8);
        if (!mem.isEmpty()) {
            sb.append("\n【你记得的事】");
            for (int i = 0; i < mem.size(); i++) sb.append("\n- ").append(mem.get(i));
        }
        return sb.toString();
    }

    public static String nameFor(Context c, String convId) {
        JSONObject card = byConv(c, convId);
        return card != null ? card.optString("name", "新角色")
                : LocalData.whoName(whoFor(c, convId));
    }

    /** Resolve the dynamic identity key bound to a conversation. */
    public static String whoFor(Context c, String convId) {
        JSONObject card = byConv(c, convId);
        return card != null ? card.optString("who", convId) : convId;
    }

    /** Display name for a dynamic identity key. */
    public static String nameForWho(Context c, String who) {
        JSONArray arr = all(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && who.equals(o.optString("who", "")))
                return o.optString("name", "新角色");
        }
        return "";
    }

    /** Conversation id owned by a role; "" when that role has no card. */
    public static String convIdFor(Context c, String who) {
        JSONArray arr = all(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && who.equals(o.optString("who", ""))) {
                String cid = o.optString("convId", "");
                if (cid.length() > 0) return cid;
            }
        }
        return "";
    }
}
