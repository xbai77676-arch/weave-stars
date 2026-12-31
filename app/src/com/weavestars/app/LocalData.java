package com.weavestars.app;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java local data layer for the phone-only brain.
 *
 * Everything 织星本地's gateway used to keep in SQLite / JSON files now lives
 * in this app's own preferences as JSON: moods, mood diary, diary entries,
 * moments, moment replies/threads, long-term memories and the proactive
 * cooldown state. ChatClient routes the gateway API paths here when local
 * mode is on, so DiaryPage / MomentsPage / RepliesPage / ChatActivity keep
 * working with no UI changes.
 */
public final class LocalData {
    private LocalData() {}

    private static final String P = "lb_";
    private static final String K_MOOD = P + "mood_state";
    private static final String K_MOOD_DIARY = P + "mood_diary";
    private static final String K_DIARY = P + "diary";
    private static final String K_MOMENTS = P + "moments";
    private static final String K_REPLIES = P + "moment_replies";
    private static final String K_THREADS = P + "moment_threads";
    private static final String K_MEMORIES = P + "memories";
    private static final String K_PROACTIVE = P + "proactive";


    static SharedPreferences p(Context c) { return Store.p(c); }

    static JSONObject obj(Context c, String key) {
        try { return new JSONObject(p(c).getString(key, "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    static JSONArray arr(Context c, String key) {
        try { return new JSONArray(p(c).getString(key, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    static void put(Context c, String key, Object value) {
        try { p(c).edit().putString(key, value.toString()).apply(); }
        catch (Exception ignored) {}
    }

    private static String day(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(ts));
    }

    private static String clock(long ts) {
        return new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(ts));
    }

    private static String today() { return day(System.currentTimeMillis()); }

    // ---------------------------------------------------------------- mood

    public static JSONObject moodState(Context c, String who) throws Exception {
        if (who == null || who.length() == 0) who = "role";
        JSONObject all = obj(c, K_MOOD);
        JSONObject m = all.optJSONObject(who);
        if (m == null) {
            m = new JSONObject();
            m.put("mood", "calm").put("v", 0.2).put("e", 0.3);
            m.put("why", "").put("since", System.currentTimeMillis() / 1000);
            m.put("updated", System.currentTimeMillis() / 1000);
        }
        return m;
    }

    public static JSONObject moodGet(Context c, String who) throws Exception {
        if (who == null || who.length() == 0) who = "role";
        JSONObject m = moodState(c, who);
        JSONObject out = new JSONObject();
        out.put("who", who);
        out.put("mood", moodKey(m.optString("mood", "calm")));
        out.put("label", moodLabel(m.optString("mood", "calm")));
        out.put("v", m.optDouble("v", 0.2));
        out.put("e", m.optDouble("e", 0.3));
        out.put("why", m.optString("why", ""));
        out.put("since", m.optLong("since", 0));
        out.put("updated", m.optLong("updated", 0));
        long now = System.currentTimeMillis() / 1000;
        long gapH = Math.max(0, (now - m.optLong("updated", now)) / 3600);
        out.put("gap_hours", gapH);
        out.put("gap", gapText(gapH));
        out.put("light", m.optString("light", "good"));
        return out;
    }

    /** Normalise Chinese / English / free-form mood strings to canonical keys. */
    public static String moodKey(String raw) {
        if (raw == null) return "calm";
        String s = raw.trim().toLowerCase(java.util.Locale.CHINA);
        if (s.length() == 0) return "calm";
        String[] canon = {"happy", "shy", "excited", "calm", "sleepy",
                "sad", "hurt", "angry", "tender"};
        for (int i = 0; i < canon.length; i++)
            if (canon[i].equals(s)) return canon[i];
        if (containsAny(s, "委屈", "心酸", "受伤", "被欺负", "hurt")) return "hurt";
        if (containsAny(s, "难过", "伤心", "失落", "低落", "忧郁", "孤单", "想哭",
                "sad", "down", "blue")) return "sad";
        if (containsAny(s, "生气", "闹别扭", "气鼓鼓", "不高兴", "恼", "烦躁",
                "angry", "mad", "annoyed", "grumpy")) return "angry";
        if (containsAny(s, "困", "想睡", "倦", "疲惫", "累了",
                "sleepy", "tired", "drowsy")) return "sleepy";
        if (containsAny(s, "害羞", "羞涩", "脸红", "不好意思", "暧昧",
                "shy", "bashful")) return "shy";
        if (containsAny(s, "雀跃", "兴奋", "激动", "期待", "惊喜", "兴致",
                "excited", "thrilled")) return "excited";
        if (containsAny(s, "柔软", "温柔", "黏人", "心动", "心疼", "想念", "宠溺",
                "tender", "soft", "loving", "affectionate")) return "tender";
        if (containsAny(s, "开心", "高兴", "快乐", "愉快", "喜悦", "欢快", "甜蜜",
                "happy", "cheerful", "joyful", "glad")) return "happy";
        if (containsAny(s, "平静", "安静", "放松", "平和", "闲适", "淡定",
                "calm", "relaxed", "peaceful", "normal", "ok", "fine")) return "calm";
        return "calm";
    }

    private static boolean containsAny(String s, String... keys) {
        for (int i = 0; i < keys.length; i++)
            if (s.contains(keys[i])) return true;
        return false;
    }

    public static String moodLabel(String mood) {
        Map<String, String> m = new HashMap<String, String>();
        m.put("happy", "开心"); m.put("shy", "害羞"); m.put("excited", "雀跃");
        m.put("calm", "平静"); m.put("sleepy", "困"); m.put("sad", "难过");
        m.put("hurt", "委屈"); m.put("angry", "闹别扭"); m.put("tender", "柔软");
        String key = moodKey(mood);
        return m.containsKey(key) ? m.get(key) : "平静";
    }

    private static String gapText(long h) {
        if (h < 1) return "刚刚还在说话";
        if (h < 3) return "一小会儿没说话";
        if (h < 8) return "好几小时没说话";
        if (h < 24) return "大半天没说话";
        return "隔了一天多没说话";
    }

    public static void moodSet(Context c, String who, String mood,
                               double v, double e, String why) throws Exception {
        if (who == null || who.length() == 0) who = "role";
        long now = System.currentTimeMillis() / 1000;
        JSONObject all = obj(c, K_MOOD);
        JSONObject s = all.optJSONObject(who);
        if (s == null) s = new JSONObject();
        s.put("mood", moodKey(mood));
        s.put("v", v); s.put("e", e);
        s.put("why", why == null ? "" : why);
        s.put("since", s.optLong("since", now));
        s.put("updated", now);
        all.put(who, s);
        put(c, K_MOOD, all);
        LocalLog.write(c, "MOOD", who, s.optString("mood") + "|" + s.optString("why"));

        JSONObject row = new JSONObject();
        row.put("t", now);
        row.put("clock", clock(now * 1000));
        row.put("mood", s.optString("mood"));
        row.put("v", v);
        row.put("why", s.optString("why"));
        moodDiaryAppend(c, who, row);
    }

    private static void moodDiaryAppend(Context c, String who, JSONObject row) throws Exception {
        JSONObject all = obj(c, K_MOOD_DIARY);
        JSONObject byWho = all.optJSONObject(who);
        if (byWho == null) byWho = new JSONObject();
        String d = day(row.optLong("t", 0) * 1000);
        JSONArray rows = byWho.optJSONArray(d);
        if (rows == null) rows = new JSONArray();
        rows.put(row);
        if (rows.length() > 400) {
            JSONArray trimmed = new JSONArray();
            for (int i = rows.length() - 400; i < rows.length(); i++)
                trimmed.put(rows.opt(i));
            rows = trimmed;
        }
        byWho.put(d, rows);
        all.put(who, byWho);
        put(c, K_MOOD_DIARY, all);
    }

    public static JSONObject moodDiary(Context c, String who, String date) throws Exception {
        if (who == null || who.length() == 0) who = "role";
        String day = (date == null || date.length() == 0) ? today() : date;
        JSONObject all = obj(c, K_MOOD_DIARY);
        JSONObject byWho = all.optJSONObject(who);
        if (byWho == null) byWho = new JSONObject();
        JSONObject out = new JSONObject();
        out.put("date", day);
        out.put("who", who);
        out.put("rows", byWho.optJSONArray(day) != null
                ? byWho.optJSONArray(day) : new JSONArray());
        return out;
    }

    // --------------------------------------------------------------- diary

    public static JSONArray diaryAll(Context c) { return arr(c, K_DIARY); }

    private static String diaryAuthorOf(Context c, JSONObject e) {
        String a = e.optString("author", "");
        if (a.length() == 0) a = e.optString("who", "");
        if (isKnownWho(c, a)) return a;
        return "role";
    }

    private static boolean isKnownWho(Context c, String w) {
        if (w == null || w.length() == 0) return false;
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            if (o != null && w.equals(o.optString("who", ""))) return true;
        }
        return false;
    }

    /** Merge any legacy dirty author keys back into the known role list. */
    private static void cleanDiaryAuthors(Context c) {
        try {
            JSONArray all = diaryAll(c);
            boolean changed = false;
            for (int i = 0; i < all.length(); i++) {
                JSONObject e = all.optJSONObject(i);
                if (e == null) continue;
                String canon = diaryAuthorOf(c, e);
                if (!canon.equals(e.optString("author", ""))
                        || !canon.equals(e.optString("who", ""))) {
                    e.put("author", canon);
                    e.put("who", canon);
                    changed = true;
                }
            }
            if (changed) put(c, K_DIARY, all);
        } catch (Exception ignored) {}
    }

    /** GET /diary — exact field shape DiaryPage expects (key/days/ts/last/total). */
    public static JSONObject diaryIndex(Context c) throws Exception {
        cleanDiaryAuthors(c);
        JSONArray all = diaryAll(c);
        Map<String, List<JSONObject>> byWho =
                new java.util.LinkedHashMap<String, List<JSONObject>>();
        Map<String, Integer> dates = new java.util.LinkedHashMap<String, Integer>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.optJSONObject(i);
            if (e == null) continue;
            String who = diaryAuthorOf(c, e);
            List<JSONObject> l = byWho.get(who);
            if (l == null) { l = new ArrayList<JSONObject>(); byWho.put(who, l); }
            l.add(e);
            String d = e.optString("date", "");
            if (d.length() == 0) d = day(e.optLong("created_at", 0) * 1000);
            dates.put(d, (dates.containsKey(d) ? dates.get(d) : 0) + 1);
        }
        JSONArray pl = new JSONArray();
        for (Map.Entry<String, List<JSONObject>> kv : byWho.entrySet()) {
            List<JSONObject> l = kv.getValue();
            java.util.Set<String> ds = new java.util.HashSet<String>();
            long maxTs = 0;
            String last = "";
            for (JSONObject e : l) {
                String d = e.optString("date", "");
                if (d.length() > 0) ds.add(d);
                long ts = e.optLong("created_at", 0);
                if (ts >= maxTs) {
                    maxTs = ts;
                    last = e.optString("content", "").replace("\n", " ");
                }
            }
            JSONObject p = new JSONObject();
            p.put("key", kv.getKey());
            p.put("count", l.size());
            p.put("days", ds.size());
            p.put("ts", maxTs > 0 ? day(maxTs * 1000) + " " + clock(maxTs * 1000) : "");
            p.put("ts_epoch", maxTs);
            p.put("last", last.length() > 60 ? last.substring(0, 60) + "…" : last);
            pl.put(p);
        }
        JSONArray dl = new JSONArray();
        List<String> ds = new ArrayList<String>(dates.keySet());
        Collections.sort(ds, Collections.reverseOrder());
        for (String d : ds) {
            dl.put(new JSONObject().put("date", d).put("count", dates.get(d)));
        }
        JSONObject out = new JSONObject();
        out.put("people", pl);
        out.put("dates", dl);
        out.put("total", all.length());
        return out;
    }

    /** GET /diary?author=<key> — the date rail for one role. */
    public static JSONObject diaryAuthorIndex(Context c, String author) throws Exception {
        JSONArray all = diaryAll(c);
        Map<String, Integer> dates = new java.util.LinkedHashMap<String, Integer>();
        int total = 0;
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.optJSONObject(i);
            if (e == null || !author.equals(diaryAuthorOf(c, e))) continue;
            String d = e.optString("date", "");
            if (d.length() == 0) d = day(e.optLong("created_at", 0) * 1000);
            dates.put(d, (dates.containsKey(d) ? dates.get(d) : 0) + 1);
            total++;
        }
        JSONArray dl = new JSONArray();
        List<String> ds = new ArrayList<String>(dates.keySet());
        Collections.sort(ds, Collections.reverseOrder());
        for (String d : ds) {
            dl.put(new JSONObject().put("date", d).put("count", dates.get(d)));
        }
        return new JSONObject().put("dates", dl).put("total", total)
                .put("days", dates.size());
    }

    public static String whoName(String who) {
        if (who == null || who.length() == 0) return "角色";
        try {
            if (WeaveStarsApp.appCtx != null) {
                String n = PersonaCard.nameForWho(WeaveStarsApp.appCtx, who);
                if (n != null && n.length() > 0) return n;
            }
        } catch (Exception ignored) {}
        return "角色";
    }

    /** GET /diary?date=...&author=... */
    public static JSONObject diaryQuery(Context c, String date, String author) throws Exception {
        JSONArray all = diaryAll(c);
        List<JSONObject> found = new ArrayList<JSONObject>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject e = all.optJSONObject(i);
            if (e == null) continue;
            String d = e.optString("date", "");
            if (d.length() == 0) d = day(e.optLong("created_at", 0) * 1000);
            if (date != null && date.length() > 0 && !date.equals(d)) continue;
            if (author != null && author.length() > 0
                    && !author.equals(diaryAuthorOf(c, e))) continue;
            if (!e.has("time")) e.put("time", clock(e.optLong("created_at", 0) * 1000));
            if (!e.has("tier")) e.put("tier", "normal");
            found.add(e);
        }
        // Newest first: freshly written entries are appended at the end of the
        // store, so without sorting they used to hide at the bottom of the day.
        Collections.sort(found, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(b.optLong("created_at", 0), a.optLong("created_at", 0));
            }
        });
        JSONArray entries = new JSONArray();
        for (JSONObject e : found) entries.put(e);
        JSONObject out = new JSONObject();
        if (date != null && date.length() > 0) out.put("date", date);
        out.put("entries", entries);
        return out;
    }

    public static void diaryAppend(Context c, String who, String content, String mood) throws Exception {
        JSONArray all = diaryAll(c);
        JSONObject e = new JSONObject();
        long now = System.currentTimeMillis() / 1000;
        e.put("id", Long.toHexString(now) + Integer.toHexString(
                (int) (Math.random() * 0xffff)));
        e.put("who", who == null ? "role" : who);
        e.put("author", who == null ? "role" : who);
        e.put("type", "normal");
        e.put("tier", "normal");
        e.put("date", day(now * 1000));
        e.put("created_at", now);
        e.put("content", content == null ? "" : content);
        e.put("mood", mood == null ? "calm" : mood);
        e.put("status", "active");
        all.put(e);
        while (all.length() > 4000) all.remove(0);
        put(c, K_DIARY, all);
        LocalLog.write(c, "DIARY", e.optString("who"), e.optString("date") + " :: " + e.optString("content"));
    }

    // ------------------------------------------------------------- moments

    public static JSONArray momentsAll(Context c) {
        JSONArray all = arr(c, K_MOMENTS);
        boolean changed = false;
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            String cur = o.optString("author_kind", "");
            String fixed = Store.momentAuthor(c, o.optString("id", ""));
            String want = (fixed.length() > 0 && isValidWho(c, fixed)) ? fixed
                    : kindOfAuthor(o.optString("author", ""), "");
            // A legacy author_kind (qq/tg/...) no longer matches any card after
            // import, so keep it only when it is still a live identity.
            if ("role".equals(want) && isValidWho(c, cur)) want = cur;
            if (!want.equals(cur)) {
                try { o.put("author_kind", want); } catch (Exception ignored) {}
                changed = true;
            }
        }
        if (changed) put(c, K_MOMENTS, all);
        return all;
    }

    private static boolean isValidWho(Context c, String who) {
        if (who == null || who.length() == 0) return false;
        if ("me".equals(who) || "role".equals(who)) return true;
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            if (o != null && who.equals(o.optString("who", ""))) return true;
        }
        return false;
    }

    /** Identity behind a 说说 signature, resolved from user-created cards. */
    public static String kindOfAuthor(String author, String fallback) {
        String n = author == null ? "" : author.trim();
        Context c = WeaveStarsApp.appCtx;
        if (c != null) {
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject o = cards.optJSONObject(i);
                if (o == null) continue;
                if (n.equals(o.optString("name", "")))
                    return o.optString("who", "");
            }
        }
        return (fallback != null && fallback.length() > 0) ? fallback : "role";
    }

    public static JSONObject momentsFeed(Context c) throws Exception {
        JSONArray all = momentsAll(c);
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o != null && !o.optBoolean("hidden", false)) list.add(o);
        }
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(b.optLong("t", 0), a.optLong("t", 0));
            }
        });
        JSONArray out = new JSONArray();
        for (JSONObject o : list) {
            JSONArray imgs = o.optJSONArray("images");
            if (imgs != null) {
                for (int j = 0; j < imgs.length(); j++) {
                    String u = imgs.optString(j, "");
                    if (u.length() > 0) imgs.put(j, LocalMedia.normalize(u));
                }
            }
            out.put(o);
        }
        JSONObject res = new JSONObject();
        res.put("items", out);
        return res;
    }

    public static void momentPublish(Context c, JSONObject body) throws Exception {
        momentPublish(c, body, body.optString("who", "role"));
    }

    /** Publish with an identity pinned by the caller, never model-supplied. */
    public static void momentPublish(Context c, JSONObject body, String pinnedWho)
            throws Exception {
        JSONArray all = momentsAll(c);
        JSONObject o = new JSONObject();
        long now = System.currentTimeMillis() / 1000;
        String content = body.optString("content", "");
        // 机主从「发布说说」页发的帖子：owner 标记在调用方写死，
        // 不让模型生成的参数决定身份。
        boolean owner = body.optBoolean("owner", false);
        String who = pinnedWho == null ? "role" : pinnedWho;
        if (who.length() == 0) who = "role";
        o.put("id", Long.toHexString(now) + Integer.toHexString(
                (int) (Math.random() * 0xffff)));
        o.put("author", owner ? Store.userNickname(c) : whoName(who));
        o.put("author_kind", owner ? "me" : who);
        o.put("mine", owner);
        o.put("hidden", false);
        o.put("content", content);
        o.put("date", day(now * 1000));
        o.put("time", new SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA)
                .format(new Date(now * 1000)));
        o.put("t", now);
        JSONArray images = body.optJSONArray("images") != null
                ? body.optJSONArray("images") : new JSONArray();
        // 说说插件 › 发说说自带表情包：仅角色发的说说自动附一张（机主手动发不受影响）。
        if (!owner && LocalPlugins.momentsStickerOn(c))
            StickerStore.appendToImages(c, content, images);
        o.put("images", images);
        o.put("image_count", images.length());
        o.put("like_count", 0);
        o.put("comment_count", 0);
        all.put(o);
        put(c, K_MOMENTS, all);
        LocalLog.write(c, "MOMENT", who, content);
    }

    /** Returns her live AI reply (if generated), for the API response. */
    public static String momentMutate(Context c, String action,
                                      JSONObject body) throws Exception {
        String id = body.optString("id", "");
        JSONArray all = momentsAll(c);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o == null || !id.equals(o.optString("id"))) continue;
            if ("delete".equals(action)) { all.remove(i); put(c, K_MOMENTS, all); return ""; }
            if ("hide".equals(action)) { o.put("hidden", true); put(c, K_MOMENTS, all); return ""; }
            if ("edit".equals(action)) {
                o.put("content", body.optString("content", o.optString("content", "")));
                put(c, K_MOMENTS, all); return "";
            }
            if ("like".equals(action) || "comment".equals(action)) {
                String field = "like".equals(action) ? "like_count" : "comment_count";
                o.put(field, o.optInt(field, 0) + 1);
                put(c, K_MOMENTS, all);
                String post = o.optString("content", "");
                String mine = body.optString("text", body.optString("mine", ""));
                String who = o.optString("author_kind", "");
                if (who.length() == 0) who = Store.momentAuthor(c, id);
                if (who.length() == 0) who = body.optString("who", "");
                if (who.length() == 0) who = "role";
                LocalLog.write(c, "MOMENT_INTERACT", who,
                        action + " id=" + id + " text=" + mine);
                String reply = "";
                if (LocalBrain.enabled(c) && LocalPlugins.momentsReplyOn(c)
                        && !"me".equals(who)) {
                    reply = LocalBrain.momentReply(c, action, post, mine, who, null);
                    notifyInteraction(c, who, reply);
                }
                if ("like".equals(action) && reply.length() == 0 && !"me".equals(who))
                    reply = "点了个赞";
                replyAdd(c, action, id, post, mine, reply, who);
                return reply;
            }
        }
        return "";
    }

    private static int momentCount(Context c, String id, String field)
            throws Exception {
        JSONArray all = momentsAll(c);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o != null && id.equals(o.optString("id", "")))
                return o.optInt(field, 0);
        }
        return 0;
    }

    private static void notifyInteraction(Context c, String who, String reply) {
        if (reply == null || reply.length() == 0) return;
        try {
            String name = LocalData.whoName(who);
            Notifier.momentReply(c, PersonaCard.convIdFor(c, who), name, reply);
        } catch (Exception ignored) {}
    }

    private static void replyAdd(Context c, String kind, String tid,
                                 String post, String mine, String her,
                                 String who) throws Exception {
        JSONObject all = obj(c, K_REPLIES);
        JSONArray items = all.optJSONArray("items");
        if (items == null) items = new JSONArray();
        JSONObject r = new JSONObject();
        r.put("id", Long.toHexString(System.currentTimeMillis()));
        r.put("kind", kind); r.put("tid", tid); r.put("post", post);
        r.put("mine", mine); r.put("her", her); r.put("who", who);
        r.put("time", System.currentTimeMillis() / 1000);
        items.put(r);
        while (items.length() > 200) items.remove(0);
        all.put("items", items);
        put(c, K_REPLIES, all);
    }

    public static JSONObject replyFeed(Context c) throws Exception {
        JSONObject all = obj(c, K_REPLIES);
        JSONArray items = all.optJSONArray("items");
        if (items == null) { items = new JSONArray(); all.put("items", items); }
        // replyAdd() and backup imports both append to the tail, so stored
        // order is not chronological. Sort newest-first here so the inbox
        // (and its "read up to first item" badge) always reflects real time.
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null) list.add(o);
        }
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Long.compare(b.optLong("time", 0L), a.optLong("time", 0L));
            }
        });
        JSONArray out = new JSONArray();
        for (JSONObject o : list) out.put(o);
        all.put("items", out);
        return all;
    }

    public static JSONObject threadGet(Context c, String id) throws Exception {
        JSONObject all = obj(c, K_THREADS);
        JSONArray items = all.optJSONArray("items");
        if (items == null) return new JSONObject().put("items", new JSONArray());
        JSONArray out = new JSONArray();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null && (id == null || id.equals(o.optString("rid", ""))))
                out.put(o);
        }
        return new JSONObject().put("items", out);
    }

    public static void threadPost(Context c, JSONObject body) throws Exception {
        JSONObject all = obj(c, K_THREADS);
        JSONArray items = all.optJSONArray("items");
        if (items == null) items = new JSONArray();
        JSONObject o = new JSONObject(body.toString());
        o.put("t", System.currentTimeMillis() / 1000);
        items.put(o);
        while (items.length() > 400) items.remove(0);
        all.put("items", items);
        put(c, K_THREADS, all);
    }

    // ------------------------------------------------------------ memories

    public static JSONArray memories(Context c) { return arr(c, K_MEMORIES); }

    public static void memoryAdd(Context c, String who, String text) throws Exception {
        JSONArray all = memories(c);
        JSONObject o = new JSONObject();
        o.put("who", who == null ? "role" : who);
        o.put("text", text);
        o.put("t", System.currentTimeMillis() / 1000);
        all.put(o);
        while (all.length() > 600) all.remove(0);
        put(c, K_MEMORIES, all);
        LocalLog.write(c, "MEMORY", o.optString("who"), o.optString("text"));
    }

    public static List<String> memoryRecall(Context c, String who, int limit) throws Exception {
        JSONArray all = memories(c);
        List<String> out = new ArrayList<String>();
        for (int i = all.length() - 1; i >= 0 && out.size() < limit; i--) {
            JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            String w = o.optString("who", "");
            if (who != null && w.length() > 0 && !who.equals(w)) continue;
            String t = o.optString("text", "");
            if (t.length() > 0) out.add(t);
        }
        Collections.reverse(out);
        return out;
    }

    // ----------------------------------------------------------- proactive

    public static JSONObject proactive(Context c) { return obj(c, K_PROACTIVE); }

    public static void proactivePut(Context c, JSONObject state) throws Exception {
        put(c, K_PROACTIVE, state);
    }

    // ------------------------------------------------- unified API router

    /** Returns the inner "data" object for a GET path, or null if unsupported. */
    public static JSONObject handleGet(Context c, String path) throws Exception {
        if (path == null) return null;
        String p = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        String q = path.contains("?") ? path.substring(path.indexOf('?') + 1) : "";
        Map<String, String> args = query(q);
        if ("/mood".equals(p)) return moodGet(c, args.get("who"));
        if ("/mood/diary".equals(p)) return moodDiary(c, args.get("who"), args.get("date"));
        if ("/diary".equals(p)) {
            String d = args.get("date"), au = args.get("author");
            JSONObject res;
            if (d != null && d.length() > 0) res = diaryQuery(c, d, au);
            else if (au != null && au.length() > 0) res = diaryAuthorIndex(c, au);
            else res = diaryIndex(c);
            LocalLog.record(c, "READ/DIARY", path + " -> total=" + res.optInt("total", -1)
                    + " people=" + res.optJSONArray("people")
                    + " dates=" + res.optJSONArray("dates")
                    + " entries=" + res.optJSONArray("entries"));
            return res;
        }
        if ("/moments".equals(p)) return momentsFeed(c);
        if ("/moments/replies".equals(p)) return replyFeed(c);
        if ("/moments/thread".equals(p)) return threadGet(c, args.get("id"));
        if ("/profile".equals(p)) return Store.profile(c);
        if ("/groups".equals(p)) return new JSONObject().put("groups", Store.groups(c));
        if ("/group/messages".equals(p)) {
            String gid = args.get("gid") == null ? "" : args.get("gid");
            JSONArray rows = Store.groupMessages(c, gid);
            LocalLog.record(c, "READ/GROUP", "gid=" + gid + " rows=" + rows.length());
            return new JSONObject().put("messages", rows);
        }
        return null;
    }

    /** Returns the inner "data" object for a POST path, or null if unsupported. */
    public static JSONObject handlePost(Context c, String path, JSONObject body) throws Exception {
        if (path == null || body == null) return null;
        String p = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        if ("/moments".equals(p)) { momentPublish(c, body); return new JSONObject().put("ok", true); }
        if ("/moments/like".equals(p)) {
            String reply = momentMutate(c, "like", body);
            return new JSONObject().put("ok", true).put("reply", reply)
                    .put("like_count", momentCount(c, body.optString("id", ""),
                            "like_count"));
        }
        if ("/moments/comment".equals(p)) {
            String reply = momentMutate(c, "comment", body);
            return new JSONObject().put("ok", true).put("reply", reply)
                    .put("comment_count", momentCount(c, body.optString("id", ""),
                            "comment_count"));
        }
        if ("/moments/edit".equals(p)) { momentMutate(c, "edit", body); return new JSONObject().put("ok", true); }
        if ("/moments/hide".equals(p)) { momentMutate(c, "hide", body); return new JSONObject().put("ok", true); }
        if ("/moments/delete".equals(p)) { momentMutate(c, "delete", body); return new JSONObject().put("ok", true); }
        if ("/moments/thread".equals(p)) {
            String rid = body.optString("rid", body.optString("id", ""));
            String text = body.optString("text", body.optString("t", ""));
            String who = body.optString("who", "");
            if (who.length() == 0) {
                JSONArray mm = momentsAll(c);
                for (int i = 0; i < mm.length(); i++) {
                    JSONObject m = mm.optJSONObject(i);
                    if (m != null && (rid.equals(m.optString("id", ""))
                            || rid.equals(m.optString("tid", "")))) {
                        who = m.optString("author_kind", "");
                        if (who.length() == 0) who = Store.momentAuthor(c, rid);
                        break;
                    }
                }
            }
            if (who.length() == 0) who = "role";
            JSONArray items = new JSONArray();
            JSONObject mine = new JSONObject().put("rid", rid).put("m", 1)
                    .put("t", text).put("who", who);
            items.put(mine);
            if (LocalBrain.enabled(c) && LocalPlugins.momentsReplyOn(c)) {
                JSONArray prev = obj(c, K_THREADS).optJSONArray("items");
                StringBuilder hist = new StringBuilder();
                if (prev != null) {
                    int from = Math.max(0, prev.length() - 8);
                    for (int i = from; i < prev.length(); i++) {
                        JSONObject e = prev.optJSONObject(i);
                        if (e == null) continue;
                        hist.append(e.optInt("m", 0) == 1 ? "主人：" : "她：")
                            .append(e.optString("t", "")).append("\n");
                    }
                }
                String reply = LocalBrain.momentReply(c, "thread", "", text, who,
                        hist.toString());
                items.put(new JSONObject().put("rid", rid).put("m", 0)
                        .put("t", reply).put("who", who));
                notifyInteraction(c, who, reply);
                // Add both lines to the stored thread (deduped on next import).
                JSONObject all = obj(c, K_THREADS);
                JSONArray cur = all.optJSONArray("items");
                if (cur == null) cur = new JSONArray();
                cur.put(mine);
                cur.put(items.optJSONObject(1));
                while (cur.length() > 400) cur.remove(0);
                all.put("items", cur);
                put(c, K_THREADS, all);
            }
            return new JSONObject().put("items", items);
        }
        if ("/profile".equals(p)) {
            Store.saveProfile(c, body);
            return new JSONObject().put("ok", true);
        }
        if ("/group/create".equals(p)) {
            JSONObject g = new JSONObject();
            String id = "g_" + Long.toHexString(System.currentTimeMillis());
            g.put("id", id);
            g.put("name", body.optString("name", "群聊"));
            g.put("members", body.optJSONArray("members") != null
                    ? body.optJSONArray("members") : new JSONArray());
            g.put("avatar", 0);
            Store.putGroup(c, g);
            JSONObject res = new JSONObject(g.toString());
            res.put("data", g);
            return res;
        }
        if ("/group/edit".equals(p)) {
            String gid = body.optString("gid", "");
            JSONObject g = Store.group(c, gid);
            if (g == null) return new JSONObject().put("error", "group not found");
            if (body.has("name")) g.put("name", body.optString("name", ""));
            if (body.has("members")) g.put("members", body.optJSONArray("members"));
            Store.putGroup(c, g);
            return g;
        }
        if ("/group/delete".equals(p)) {
            Store.dropGroup(c, body.optString("gid", ""));
            return new JSONObject().put("ok", true);
        }
        if ("/group/send".equals(p)) {
            String gid = body.optString("gid", "");
            String text = body.optString("text", "").trim();
            JSONArray rows = Store.groupMessages(c, gid);
            int seq = 1;
            for (int i = 0; i < rows.length(); i++)
                seq = Math.max(seq, rows.optJSONObject(i).optInt("seq", 0) + 1);
            JSONObject mine = new JSONObject();
            mine.put("seq", seq); mine.put("who", "me");
            mine.put("name", body.optString("name", "我"));
            mine.put("text", text);
            mine.put("t", System.currentTimeMillis());
            JSONArray fresh = new JSONArray();
            fresh.put(mine);
            rows.put(mine);
            JSONObject g = Store.group(c, gid);
            JSONArray members = g == null ? null : g.optJSONArray("members");
            JSONArray replies = LocalBrain.groupReply(c, gid, text, members, seq + 1);
            for (int i = 0; i < replies.length(); i++) {
                JSONObject r = replies.optJSONObject(i);
                fresh.put(r); rows.put(r);
            }
            Store.saveGroupMessages(c, gid, rows);
            Store.refreshGroupLast(c, gid);
            LocalLog.record(c, "GROUP_SEND", "gid=" + gid + " fresh=" + fresh.length()
                    + " total=" + rows.length() + " text=" + text);
            return new JSONObject().put("messages", fresh);
        }
        if ("/poke".equals(p)) {
            String who = body.optString("who", "role");
            return new JSONObject().put("reply", LocalBrain.poke(c, who));
        }
        if ("/chatlog".equals(p)) return new JSONObject().put("ok", true);
        return null;
    }

    private static Map<String, String> query(String q) {
        Map<String, String> m = new HashMap<String, String>();
        if (q == null || q.length() == 0) return m;
        for (String part : q.split("&")) {
            int i = part.indexOf('=');
            if (i <= 0) continue;
            try {
                m.put(part.substring(0, i),
                        java.net.URLDecoder.decode(part.substring(i + 1), "UTF-8"));
            } catch (Exception ignored) {}
        }
        return m;
    }

    // --------------------------------------------------- migration package

    /** Export every local-brain table into one portable JSON object. */
    public static JSONObject exportAll(Context c) throws Exception {
        JSONObject root = new JSONObject();
        root.put("format", "xlx-local-v1");
        root.put("exported_at", System.currentTimeMillis());
        root.put("mood_state", obj(c, K_MOOD));
        root.put("mood_diary", obj(c, K_MOOD_DIARY));
        root.put("diary", arr(c, K_DIARY));
        root.put("moments", arr(c, K_MOMENTS));
        root.put("moment_replies", obj(c, K_REPLIES));
        root.put("moment_threads", obj(c, K_THREADS));
        root.put("memories", arr(c, K_MEMORIES));
        return root;
    }

    private static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<String>();
        if (o == null) return out;
        JSONArray names = o.names();
        if (names == null) return out;
        for (int i = 0; i < names.length(); i++) out.add(names.optString(i));
        return out;
    }

    /** Translate legacy role keys (qq/tg/...) onto the current persona cards. */
    public static String mapWho(String who, Map<String, String> map) {
        if (who == null || who.length() == 0 || map == null) return who;
        String to = map.get(who);
        return (to == null || to.length() == 0) ? who : to;
    }

    private static JSONArray remapArr(JSONArray inc, Map<String, String> map,
                                      String... fields) {
        if (inc == null) return null;
        if (map == null || map.isEmpty()) return inc;
        JSONArray out = new JSONArray();
        for (int i = 0; i < inc.length(); i++) {
            JSONObject o = inc.optJSONObject(i);
            if (o == null) { out.put(inc.opt(i)); continue; }
            try {
                JSONObject copy = new JSONObject(o.toString());
                for (String f : fields) {
                    String v = copy.optString(f, "");
                    if (v.length() > 0) copy.put(f, mapWho(v, map));
                }
                out.put(copy);
            } catch (Exception ignored) { out.put(o); }
        }
        return out;
    }

    /** Import a migration package; merges without wiping newer local rows. */
    public static int importAll(Context c, JSONObject root) throws Exception {
        return importAll(c, root, null);
    }

    /** Import with an optional legacy-who -> current-persona-who mapping. */
    public static int importAll(Context c, JSONObject root,
                                Map<String, String> whoMap) throws Exception {
        if (root == null) return 0;
        int n = 0;
        if (root.opt("mood_state") instanceof JSONObject) {
            JSONObject cur = obj(c, K_MOOD), inc = root.optJSONObject("mood_state");
            // A backup restore reproduces the backed-up mood for every role
            // it contains; roles absent from the backup keep their local mood.
            for (String k : keys(inc)) {
                JSONObject s = inc.optJSONObject(k);
                if (s != null) { cur.put(mapWho(k, whoMap), s); n++; }
            }
            put(c, K_MOOD, cur);
        }
        if (root.opt("mood_diary") instanceof JSONObject) {
            JSONObject cur = obj(c, K_MOOD_DIARY), inc = root.optJSONObject("mood_diary");
            for (String who : keys(inc)) {
                JSONObject d = inc.optJSONObject(who);
                if (d == null) continue;
                String target = mapWho(who, whoMap);
                JSONObject cd = cur.optJSONObject(target);
                if (cd == null) { cd = new JSONObject(); cur.put(target, cd); }
                for (String date : keys(d)) {
                    if (!cd.has(date)) { cd.put(date, d.opt(date)); n++; }
                }
            }
            put(c, K_MOOD_DIARY, cur);
        }
        n += mergeArr(c, K_DIARY, "id",
                remapArr(root.optJSONArray("diary"), whoMap, "who", "author"));
        n += mergeArr(c, K_MOMENTS, "id",
                remapArr(root.optJSONArray("moments"), whoMap, "author_kind"));
        n += mergeArr(c, K_MEMORIES, null,
                remapArr(root.optJSONArray("memories"), whoMap, "who"));
        if (root.opt("moment_replies") instanceof JSONObject) {
            JSONObject cur = obj(c, K_REPLIES), inc = root.optJSONObject("moment_replies");
            JSONArray a = mergeJsonArrays(cur.optJSONArray("items"), inc.optJSONArray("items"), "id");
            cur.put("items", a); n += inc.optJSONArray("items") == null ? 0 : inc.optJSONArray("items").length();
            put(c, K_REPLIES, cur);
        }
        if (root.opt("moment_threads") instanceof JSONObject) {
            JSONObject cur = obj(c, K_THREADS), inc = root.optJSONObject("moment_threads");
            JSONArray a = mergeJsonArrays(cur.optJSONArray("items"), inc.optJSONArray("items"), "id");
            cur.put("items", a); n += inc.optJSONArray("items") == null ? 0 : inc.optJSONArray("items").length();
            put(c, K_THREADS, cur);
        }
        return n;
    }

    private static int mergeArr(Context c, String key, String idKey, JSONArray inc) {
        if (inc == null) return 0;
        JSONArray cur = arr(c, key);
        JSONArray out = mergeJsonArrays(cur, inc, idKey);
        put(c, key, out);
        return inc.length();
    }

    private static JSONArray mergeJsonArrays(JSONArray cur, JSONArray inc, String idKey) {
        JSONArray out = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        if (cur != null) {
            for (int i = 0; i < cur.length(); i++) {
                JSONObject o = cur.optJSONObject(i);
                if (o == null) continue;
                out.put(o);
                if (idKey != null) seen.add(o.optString(idKey, o.toString()));
            }
        }
        if (inc != null) {
            for (int i = 0; i < inc.length(); i++) {
                JSONObject o = inc.optJSONObject(i);
                if (o == null) continue;
                String k = idKey != null ? o.optString(idKey, o.toString())
                        : o.toString();
                if (seen.contains(k)) continue;
                seen.add(k);
                out.put(o);
            }
        }
        return out;
    }
}
