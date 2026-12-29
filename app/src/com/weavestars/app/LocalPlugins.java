package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.Locale;

/**
 * Pluggable context providers + configurable proactive rules for the
 * phone-local brain.
 *
 * Instead of hoping the model calls a tool to look things up, each enabled
 * plugin prepares a compact, structured slice of the phone's local data
 * (memories, diary, moments, mood) and injects it into every turn — including
 * proactive openings. All parameters are user-editable.
 */
public final class LocalPlugins {
    private LocalPlugins() {}

    private static final String KEY = "lb_plugins";

    public static JSONObject config(Context c) {
        JSONObject cfg = null;
        try {
            String raw = Store.p(c).getString(KEY, "");
            if (raw.length() > 2) cfg = new JSONObject(raw);
        } catch (Exception ignored) {}
        if (cfg == null) {
            cfg = defaults();
            Store.p(c).edit().putString(KEY, cfg.toString()).apply();
        }
        upgrade1035(c, cfg);
        upgrade1053(c, cfg);
        return cfg;
    }

    /** 1.0.53: enable role sticker calling by default for existing installs too. */
    private static void upgrade1053(Context c, JSONObject cfg) {
        try {
            if (Store.p(c).getBoolean("lb_sticker_role_v1053", false)) return;
            JSONObject st = cfg.optJSONObject("stickers");
            if (st == null) { st = new JSONObject(); cfg.put("stickers", st); }
            st.put("on", true).put("role_on", true);
            Store.p(c).edit().putString(KEY, cfg.toString())
                    .putBoolean("lb_sticker_role_v1053", true).commit();
        } catch (Exception ignored) {}
    }

    /** One-time rhythm upgrade for existing installs (defaults never rewrite saved config). */
    private static void upgrade1035(Context c, JSONObject cfg) {
        try {
            if (Store.p(c).getBoolean("lb_proactive_v1035", false)) return;
            JSONObject pro = cfg.optJSONObject("proactive");
            if (pro == null) { pro = new JSONObject(); cfg.put("proactive", pro); }
            pro.put("intervalMin", 30).put("cooldownHours", 2).put("maxPerWave", 5);
            JSONObject d = cfg.optJSONObject("diary");
            if (d == null) { d = new JSONObject(); cfg.put("diary", d); }
            d.put("auto_max", 2);
            JSONObject m = cfg.optJSONObject("moments");
            if (m == null) { m = new JSONObject(); cfg.put("moments", m); }
            m.put("auto_max", 2);
            Store.p(c).edit().putString(KEY, cfg.toString())
                    .putBoolean("lb_proactive_v1035", true).apply();
            // Drop any leftover long cooldown from the old 6h rhythm.
            JSONObject st = LocalData.proactive(c);
            st.put("cooldown_until", 0);
            LocalData.proactivePut(c, st);
            LocalLog.record(c, "UPGRADE", "1.0.35 interval=30 cooldown=2 wave=5 auto_max=2");
        } catch (Exception ignored) {}
    }

    /** Merge onto defaults section-by-section so old backups never wipe new fields. */
    public static void save(Context c, JSONObject cfg) {
        JSONObject merged = defaults();
        if (cfg != null) {
            JSONArray names = cfg.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String k = names.optString(i);
                JSONObject sec = cfg.optJSONObject(k);
                JSONObject def = merged.optJSONObject(k);
                if (sec != null && def != null) {
                    JSONArray sn = sec.names();
                    for (int j = 0; sn != null && j < sn.length(); j++) {
                        String sk = sn.optString(j);
                        try { def.put(sk, sec.opt(sk)); } catch (Exception ignored) {}
                    }
                } else if (sec != null) {
                    try { merged.put(k, sec); } catch (Exception ignored) {}
                }
            }
        }
        // commit() rather than apply(): a settings save must survive an
        // immediate process kill (e.g. installing a new build right after).
        Store.p(c).edit().putString(KEY, merged.toString()).commit();
    }

    private static JSONObject defaults() {
        try {
            JSONObject root = new JSONObject();
            root.put("memory", new JSONObject().put("on", true).put("limit", 24));
            root.put("diary", new JSONObject().put("on", true).put("limit", 8).put("days", 7)
                    .put("auto_on", true).put("auto_mode", "fixed").put("auto_hour", 22)
                    .put("auto_from", 9).put("auto_to", 22).put("auto_max", 2)
                    .put("sticker_on", false));
            root.put("moments", new JSONObject().put("on", true).put("limit", 6)
                    .put("auto_on", false).put("auto_mode", "random").put("auto_hour", 15)
                    .put("auto_from", 9).put("auto_to", 22).put("auto_max", 2));
            root.put("mood", new JSONObject().put("on", true));
            root.put("voice", new JSONObject().put("on", true).put("ratio", 0.30));
            root.put("web_search", new JSONObject().put("on", true));
            root.put("moments_reply", new JSONObject().put("on", true));
            root.put("proactive", new JSONObject()
                    .put("on", true).put("startHour", 8).put("endHour", 24)
                    .put("intervalMin", 30).put("cooldownHours", 2).put("maxPerWave", 5));
            root.put("group_proactive", new JSONObject().put("on", true));
            root.put("image_gen", new JSONObject().put("on", false)
                    .put("baseUrl", "").put("apiKey", "").put("model", ""));
            root.put("video_gen", new JSONObject().put("on", false)
                    .put("baseUrl", "").put("apiKey", "").put("model", ""));
            root.put("stickers", new JSONObject().put("on", true).put("role_on", true));
            return root;
        } catch (Exception e) { return new JSONObject(); }
    }

    private static JSONObject section(Context c, String name) {
        JSONObject o = config(c).optJSONObject(name);
        return o == null ? new JSONObject() : o;
    }

    static boolean on(Context c, String name) {
        return section(c, name).optBoolean("on", true);
    }

    /** Build the injected context block for one role, optionally biased by the user's text. */
    public static String contextFor(Context c, String who, String userText) throws Exception {
        StringBuilder sb = new StringBuilder();
        JSONObject cfg = config(c);
        String name = LocalData.whoName(who);
        for (int i = 0; i < PersonaCard.all(c).length(); i++) {
            JSONObject card = PersonaCard.all(c).optJSONObject(i);
            if (card != null && who.equals(card.optString("who", ""))) {
                name = card.optString("name", name);
                break;
            }
        }

        // 1) Time + how long she has known the user
        sb.append("\n【时间与陪伴】当前 ").append(
                new SimpleDateFormat("yyyy-MM-dd HH:mm EEE", Locale.CHINA).format(new Date()));
        try {
            JSONArray conv = Store.messages(c, Store.primaryConversationId(c));
            if (conv.length() > 0) {
                long first = conv.optJSONObject(0).optLong("s", 0);
                if (first > 0) {
                    long days = Math.max(1, (System.currentTimeMillis() - first) / 86400000L);
                    sb.append("，已经陪主人 ").append(days).append(" 天");
                }
            }
        } catch (Exception ignored) {}

        // 2) Mood plugin
        if (on(c, "mood")) {
            JSONObject m = LocalData.moodGet(c, who);
            sb.append("\n【此刻心情】").append(m.optString("label", "平静"))
              .append("（").append(m.optString("why", "没什么特别的事")).append("），")
              .append(m.optString("gap", "刚刚还在说话"));
            int hour = new Date().getHours();
            if (hour >= 0 && hour < 6 && "sleepy".equals(m.optString("mood")))
                sb.append("，夜深了");
        }

        // 3) Memory plugin, with lightweight relevance ranking
        if (on(c, "memory")) {
            int limit = section(c, "memory").optInt("limit", 24);
            JSONArray all = LocalData.memories(c);
            final String q = userText == null ? "" : userText;
            List<JSONObject> ranked = LocalMemoryGraph.recall(c, who, q, limit);
            if (ranked.size() < limit) {
                Set<String> seen = new java.util.HashSet<String>();
                for (JSONObject o : ranked) seen.add(o.optString("text", ""));
                for (int i = all.length() - 1; i >= 0 && ranked.size() < limit; i--) {
                    JSONObject o = all.optJSONObject(i);
                    if (o == null) continue;
                    String w = o.optString("who", "");
                    if (w.length() > 0 && !who.equals(w)) continue;
                    if (seen.contains(o.optString("text", ""))) continue;
                    seen.add(o.optString("text", ""));
                    ranked.add(o);
                }
            }
            if (!ranked.isEmpty()) {
                sb.append("\n【你记得的事（星图按重要度/相关度召回）】");
                for (JSONObject o : ranked) {
                    String t = o.optString("text", "");
                    if (t.length() > 0)
                        sb.append("\n- [").append(
                                Math.round(o.optDouble("importance", 0.5) * 100))
                          .append("%] ").append(t);
                }
            }
        }

        // 4) Diary plugin — gated by the memory master switch
        if (on(c, "memory") && on(c, "diary")) {
            int limit = section(c, "diary").optInt("limit", 8);
            int days = section(c, "diary").optInt("days", 7);
            JSONArray all = LocalData.diaryAll(c);
            List<JSONObject> mine = new ArrayList<JSONObject>();
            long cutoff = System.currentTimeMillis() - days * 86400000L;
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.optJSONObject(i);
                if (o == null) continue;
                String w = o.optString("who", o.optString("author", ""));
                if (w.length() > 0 && !who.equals(w)) continue;
                if (o.optLong("created_at", 0) * 1000 < cutoff) continue;
                mine.add(o);
            }
            if (!mine.isEmpty()) {
                Collections.sort(mine, new Comparator<JSONObject>() {
                    @Override public int compare(JSONObject a, JSONObject b) {
                        return Long.compare(a.optLong("created_at", 0), b.optLong("created_at", 0));
                    }
                });
                int from = Math.max(0, mine.size() - limit);
                sb.append("\n【你最近写进本子的日记】");
                for (int i = from; i < mine.size(); i++) {
                    JSONObject o = mine.get(i);
                    String text = o.optString("content", "").replace("\n", " ");
                    if (text.length() > 140) text = text.substring(0, 140) + "…";
                    sb.append("\n- ").append(o.optString("date", "")).append(" ")
                      .append("[").append(LocalData.moodLabel(o.optString("mood", "calm")))
                      .append("] ").append(text);
                }
            }
        }

        // 5) Moments plugin — gated by the memory master switch
        if (on(c, "memory") && on(c, "moments")) {
            int limit = section(c, "moments").optInt("limit", 6);
            JSONObject feed = LocalData.momentsFeed(c);
            JSONArray items = feed.optJSONArray("items");
            if (items != null && items.length() > 0) {
                sb.append("\n【最近发过的说说】");
                int from = Math.max(0, items.length() - limit);
                for (int i = from; i < items.length(); i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) continue;
                    String w = o.optString("author_kind", "");
                    if (w.length() > 0 && !who.equals(w)) continue;
                    String text = o.optString("content", "").replace("\n", " ");
                    if (text.length() > 100) text = text.substring(0, 100) + "…";
                    sb.append("\n- ").append(o.optString("date", "")).append(" ").append(text);
                }
            }
        }
        sb.append("\n自然地把上面这些经历当作自己真实记得的事，不要生硬复述，"
                + "更不要说「根据记录」「如上所述」。");
        return sb.toString();
    }

    private static int score(String text, String q) {
        if (q == null || q.length() == 0 || text == null) return 0;
        int s = 0;
        for (int i = 0; i + 1 < q.length(); i++) {
            String bi = q.substring(i, i + 2);
            if (bi.trim().length() == 2 && text.contains(bi)) s += 3;
        }
        return Math.min(s, 30);
    }

    /** Whether roles may open a conversation in a group room on their own. */
    /** Image / video generation configs; each carries its own endpoint, key and model. */
    public static JSONObject imageGen(Context c) { return section(c, "image_gen"); }
    public static JSONObject videoGen(Context c) { return section(c, "video_gen"); }
    public static boolean imageGenOn(Context c) {
        return section(c, "image_gen").optBoolean("on", false);
    }
    public static boolean videoGenOn(Context c) {
        return section(c, "video_gen").optBoolean("on", false);
    }

    /** Sticker library plugin: manual use and role tool calling are separate. */
    public static boolean stickersOn(Context c) {
        return on(c, "stickers");
    }

    public static boolean stickerRoleOn(Context c) {
        return stickersOn(c) && section(c, "stickers").optBoolean("role_on", false);
    }

    public static boolean groupProactiveOn(Context c) {
        return on(c, "group_proactive");
    }

    /** Whether the brain may look up live web information. */
    public static boolean webSearchOn(Context c) {
        return on(c, "web_search");
    }

    /** Whether moment likes/comments/threads get a live AI reply locally. */
    public static boolean momentsReplyOn(Context c) {
        return on(c, "moments_reply");
    }

    /** Master switch for memory / diary / moments conversation injection. */
    public static boolean memoryOn(Context c) {
        return on(c, "memory");
    }

    /** Master switch for turning her text replies into voice bars. */
    public static boolean voiceOn(Context c) {
        return on(c, "voice");
    }

    /** 0–1 voice-bar ratio for her replies: 0 never, 1 every eligible line. */
    public static double voiceRatio(Context c) {
        double r = section(c, "voice").optDouble("ratio", 0.30);
        if (Double.isNaN(r) || r < 0 || r > 1) r = 0.30;
        return r;
    }

    public static void setVoiceRatio(Context c, double ratio) {
        JSONObject cfg = config(c);
        try {
            double r = Math.max(0, Math.min(1, ratio));
            JSONObject voice = cfg.optJSONObject("voice");
            if (voice == null) { voice = new JSONObject(); cfg.put("voice", voice); }
            voice.put("ratio", r);
            save(c, cfg);
        } catch (Exception ignored) {}
    }

    /** Auto-publish rules for the diary plugin, with defaults filled in. */
    public static JSONObject diaryAutoRule(Context c) {
        return autoRule(section(c, "diary"), true, "fixed", 22, 9, 22, 2);
    }

    /** Auto-publish rules for the moments plugin, with defaults filled in. */
    public static JSONObject momentsAutoRule(Context c) {
        return autoRule(section(c, "moments"), false, "random", 15, 9, 22, 2);
    }

    private static JSONObject autoRule(JSONObject sec, boolean defOn,
            String defMode, int defHour, int defFrom, int defTo, int defMax) {
        JSONObject o = new JSONObject();
        try {
            o.put("auto_on", sec.optBoolean("auto_on", defOn));
            o.put("auto_mode", "random".equals(sec.optString("auto_mode", defMode))
                    ? "random" : "fixed");
            o.put("auto_hour", clampHour(sec.optInt("auto_hour", defHour)));
            o.put("auto_from", clampHour(sec.optInt("auto_from", defFrom)));
            o.put("auto_to", clampHour(sec.optInt("auto_to", defTo)));
            int from = o.getInt("auto_from"), to = o.getInt("auto_to");
            if (to < from) o.put("auto_to", from);
            o.put("auto_max", Math.max(1, Math.min(20, sec.optInt("auto_max", defMax))));
        } catch (Exception ignored) {}
        return o;
    }

    private static int clampHour(int h) {
        return Math.max(0, Math.min(23, h));
    }

    /** 发说说自带表情包：仅角色发的说说自动附一张（默认关）。 */
    public static boolean momentsStickerOn(Context c) {
        return section(c, "moments").optBoolean("sticker_on", false);
    }

    /** Proactive rules read by LocalScheduler; all user-editable. */
    public static JSONObject proactive(Context c) {
        JSONObject o = section(c, "proactive");
        if (o.optInt("startHour", -1) < 0) {
            try { o.put("startHour", 8).put("endHour", 24).put("intervalMin", 30)
                    .put("cooldownHours", 2).put("maxPerWave", 5); } catch (Exception ignored) {}
        }
        return o;
    }
}
