package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Phone-local "memory star map" — the local counterpart of 织星本地's
 * LivingMemory + memory-starmap plugin.
 *
 * Memories carry importance (0..1, 9/10 -> 0.9, 3/10 -> 0.3), category,
 * topics, access count and timestamps. Recall ranks by importance + query
 * relevance + recency, so high-value facts surface first when she is asked
 * "你还记得我什么". A daily decay mirrors LivingMemory's forgetting curve.
 */
public final class LocalMemoryGraph {
    private LocalMemoryGraph() {}

    private static final String KEY = "lb_starmap";

    public static JSONArray all(Context c) {
        try {
            String raw = Store.p(c).getString(KEY, "");
            if (raw.length() > 2) return new JSONArray(raw);
        } catch (Exception ignored) {}
        return new JSONArray();
    }

    private static void save(Context c, JSONArray arr) {
        Store.p(c).edit().putString(KEY, arr.toString()).apply();
    }

    /** Import star-map rows from the migration package (dedupe by id/text). */
    public static int importAll(Context c, JSONArray inc) {
        return importAll(c, inc, null);
    }

    /** Import with an optional legacy-who -> current-persona-who mapping. */
    public static int importAll(Context c, JSONArray inc,
                                java.util.Map<String, String> whoMap) {
        if (inc == null) return 0;
        JSONArray cur = all(c);
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < cur.length(); i++) {
            JSONObject o = cur.optJSONObject(i);
            if (o != null) seen.add(keyOf(o));
        }
        int added = 0;
        boolean remap = whoMap != null && !whoMap.isEmpty();
        for (int i = 0; i < inc.length(); i++) {
            JSONObject o = inc.optJSONObject(i);
            if (o == null) continue;
            String k = keyOf(o);
            if (seen.contains(k)) continue;
            seen.add(k);
            if (remap) {
                try {
                    o = new JSONObject(o.toString());
                    String w = o.optString("who", "");
                    if (w.length() > 0) o.put("who", LocalData.mapWho(w, whoMap));
                } catch (Exception ignored) {}
            }
            cur.put(o);
            added++;
        }
        sort(cur);
        save(c, cur);
        return added;
    }

    private static String keyOf(JSONObject o) {
        String id = o.optString("id", "");
        return id.length() > 0 ? id : o.optString("text", "");
    }

    private static void sort(JSONArray arr) {
        List<JSONObject> list = new ArrayList<JSONObject>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) list.add(o);
        }
        Collections.sort(list, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Double.compare(b.optDouble("importance", 0.5),
                        a.optDouble("importance", 0.5));
            }
        });
        JSONArray out = new JSONArray();
        for (JSONObject o : list) out.put(o);
        // Replace contents in place
        while (arr.length() > 0) arr.remove(0);
        for (int i = 0; i < out.length(); i++) arr.put(out.opt(i));
    }

    /** Role visibility for the star map and recall. */
    public static boolean visibleTo(JSONObject o, String who) {
        if (o == null) return false;
        if (who == null || "global".equals(who)) return true;
        String w = o.optString("who", "global");
        return w.length() == 0 || who.equals(w) || "global".equals(w);
    }

    /** Add one memory with an importance score (0..1) and optional category. */
    public static boolean add(Context c, String who, String text,
                              double importance, String category) {
        if (text == null || text.trim().length() < 4) return false;
        String role = who == null ? "role" : who;
        String body = text.trim();
        JSONArray arr = all(c);
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) seen.add(o.optString("who", "qq") + "|" + o.optString("text", ""));
        }
        if (seen.contains(role + "|" + body)) return false;
        JSONObject o = new JSONObject();
        try {
            o.put("id", "m_" + Long.toHexString(System.currentTimeMillis())
                    + Integer.toHexString((int) (Math.random() * 0xffff)));
            o.put("text", body);
            o.put("who", role);
            o.put("importance", Math.max(0.1, Math.min(1.0, importance)));
            o.put("category", category == null ? "记忆" : category);
            o.put("t", System.currentTimeMillis() / 1000);
            o.put("last", System.currentTimeMillis() / 1000);
            o.put("access", 0);
        } catch (Exception ignored) { return false; }
        arr.put(o);
        sort(arr);
        save(c, arr);
        return true;
    }

    /** Ranked recall: importance + query relevance + freshness. */
    public static List<JSONObject> recall(Context c, String who,
                                          String query, int limit) throws Exception {
        JSONArray arr = all(c);
        List<JSONObject> out = new ArrayList<JSONObject>();
        long now = System.currentTimeMillis() / 1000;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (!visibleTo(o, who)) continue;
            double imp = o.optDouble("importance", 0.5);
            double rel = relevance(o, query);
            double ageDays = Math.max(0, (now - o.optLong("t", now)) / 86400.0);
            double fresh = Math.max(0, 1.0 - ageDays / 365.0);
            double score = imp * 0.55 + rel * 0.35 + fresh * 0.10;
            o.put("_score", score);
            out.add(o);
        }
        Collections.sort(out, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return Double.compare(b.optDouble("_score", 0), a.optDouble("_score", 0));
            }
        });
        return out.size() <= limit ? out : out.subList(0, limit);
    }

    private static double relevance(JSONObject o, String query) {
        if (query == null || query.length() == 0) return 0;
        String text = o.optString("text", "") + " " + o.optString("category", "")
                + " " + o.optString("topics", "");
        int hits = 0, total = 0;
        for (int i = 0; i + 1 < query.length(); i++) {
            String bi = query.substring(i, i + 2).trim();
            if (bi.length() < 2) continue;
            total++;
            if (text.contains(bi)) hits++;
        }
        return total == 0 ? 0 : Math.min(1.0, (double) hits / Math.min(total, 8));
    }

    /** Structural summary for the memory_map tool / "你记得我什么". */
    public static String summary(Context c, String who) throws Exception {
        JSONArray arr = all(c);
        int n = 0;
        double sum = 0;
        java.util.Map<String, Integer> cats = new java.util.LinkedHashMap<String, Integer>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (!visibleTo(o, who)) continue;
            n++;
            sum += o.optDouble("importance", 0.5);
            String cat = o.optString("category", "记忆");
            cats.put(cat, (cats.containsKey(cat) ? cats.get(cat) : 0) + 1);
        }
        if (n == 0) return "星图里还是空的，还没记下什么。";
        StringBuilder sb = new StringBuilder();
        sb.append("共记得 ").append(n).append(" 件事，平均重要度 ")
          .append(Math.round(sum / n * 100)).append("%。\n按类别：");
        for (java.util.Map.Entry<String, Integer> kv : cats.entrySet())
            sb.append(kv.getKey()).append(" ").append(kv.getValue()).append("、");
        sb.append("\n最牢的几件：");
        List<JSONObject> top = recall(c, who, "", 6);
        for (JSONObject o : top)
            sb.append("\n- [").append(Math.round(o.optDouble("importance", 0.5) * 100))
              .append("%] ").append(o.optString("text", "").substring(
                      0, Math.min(60, o.optString("text", "").length())));
        return sb.toString();
    }

    /** LivingMemory-style daily decay: accessed memories fade more slowly. */
    public static void decay(Context c) {
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                .format(new Date());
        if (today.equals(Store.p(c).getString("lb_starmap_decay_day", ""))) return;
        Store.p(c).edit().putString("lb_starmap_decay_day", today).apply();
        try {
            JSONArray arr = all(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                double imp = o.optDouble("importance", 0.5);
                if (imp >= 1.0) continue;
                int access = o.optInt("access", 0);
                double rate = 0.01 * (1 - 0.5 * Math.min(1.0, access / 10.0));
                o.put("importance", Math.max(0.1, imp * (1 - rate)));
                o.put("access", access / 2);
            }
            save(c, arr);
        } catch (Exception ignored) {}
    }

    /** Heuristic score for auto-captured memories (mirrors ATi Memory levels). */
    public static double scoreOf(String text) {
        String t = text == null ? "" : text;
        if (t.contains("生日") || t.contains("名字") || t.contains("住")
                || t.contains("过敏") || t.contains("公司")) return 0.9;      // level 9
        if (t.contains("喜欢") || t.contains("讨厌") || t.contains("怕")
                || t.contains("记住") || t.contains("不要")) return 0.8;      // level 8
        if (t.contains("计划") || t.contains("明天") || t.contains("下周"))
            return 0.6;                                                      // level 6
        if (t.contains("我们") || t.contains("养了") || t.contains("猫")
                || t.contains("关系")) return 0.5;                            // level 5
        return 0.3;
    }

    // ------------------------------------------- diary / moment auto-extraction

    private static final int EXTRACT_VERSION = 1;
    private static final String[][] THEMES = {
        {"身份与习惯", "自称,称呼,口癖,落款,名字,性格,喜欢,讨厌"},
        {"相处与默契", "叮嘱,陪伴,约定,一起,记得,提醒,回执,规矩"},
        {"日常与事物", "本子,日记,说说,照片,礼物,音乐,食物,天气,外出"},
        {"情绪与惦记", "想念,想你,等你,心里,安心,开心,难过,困意,惦记"},
        {"互动与时光", "早上好,晚安,凌晨,深夜,点赞,评论,聊天,时光"}
    };

    private static final String ECHO_WORDS =
            "定时任务,静默段,沉默就按沉默处理,没有创建,修改或删除,主动消息,"
            + "回执,Output your last task result,上一趟结果,两条没回复,"
            + "没代发,不代发,没敲门,不敲门,正面回应,任务回声,累计天数,编号,拨醒";

    private static final class Cand {
        final String text;
        final double score;
        final String cat;
        Cand(String text, double score, String cat) {
            this.text = text; this.score = score; this.cat = cat;
        }
    }

    /** Number of memories written explicitly for this role (global excluded). */
    public static int countOwn(Context c, String who) {
        JSONArray arr = all(c);
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && who.equals(o.optString("who", ""))) n++;
        }
        return n;
    }

    /** One-time / post-import extraction for roles that only had shared rows. */
    public static void ensureExtracted(Context c) {
        try {
            if (Store.p(c).getInt("lb_extract_v", 0) >= EXTRACT_VERSION) return;
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card == null) continue;
                String who = card.optString("who", "");
                if (who.length() > 0 && countOwn(c, who) == 0)
                    extractFromDiaryAndMoments(c, who);
            }
            Store.p(c).edit().putInt("lb_extract_v", EXTRACT_VERSION).apply();
        } catch (Exception e) {
            LocalLog.error(c, "STAR_EXTRACT", e);
        }
    }

    private static String diaryAuthorOf(Context c, JSONObject e) {
        String a = e.optString("author", "");
        if (a.length() == 0) a = e.optString("who", "");
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject o = cards.optJSONObject(i);
            if (o != null && a.equals(o.optString("who", ""))) return a;
        }
        return "role";
    }

    private static String cleanText(String s) {
        if (s == null) return "";
        return s.replaceAll("[（(][^）)]*[）)]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private static boolean isEcho(String s) {
        String[] kw = ECHO_WORDS.split(",");
        for (String k : kw) {
            if (k.length() > 0 && s.contains(k)) return true;
        }
        return false;
    }

    /**
     * Build role-specific star-map memories purely on-device from that role's
     * own diary entries and 说说, filtering out repeated scheduler echo lines.
     * Returns the number of newly created memories.
     */
    public static int extractFromDiaryAndMoments(Context c, String who) {
        if (c == null || who == null || who.length() == 0) return 0;
        final String name = LocalData.whoName(who);
        List<String[]> rows = new ArrayList<String[]>();
        StringBuilder corpus = new StringBuilder();
        int diaryN = 0, momentN = 0;
        try {
            JSONArray diary = LocalData.diaryAll(c);
            for (int i = 0; i < diary.length(); i++) {
                JSONObject e = diary.optJSONObject(i);
                if (e == null || !who.equals(diaryAuthorOf(c, e))) continue;
                String t = cleanText(e.optString("content", ""));
                if (t.length() < 8) continue;
                rows.add(new String[]{e.optString("date", ""), t, "diary"});
                corpus.append(t).append('\n');
                diaryN++;
            }
            JSONArray moments = LocalData.momentsAll(c);
            for (int i = 0; i < moments.length(); i++) {
                JSONObject e = moments.optJSONObject(i);
                if (e == null) continue;
                String kind = LocalData.kindOfAuthor(e.optString("author", ""),
                        e.optString("author_kind", ""));
                if (!who.equals(kind)) continue;
                String t = cleanText(e.optString("content", ""));
                if (t.length() < 8) continue;
                rows.add(new String[]{e.optString("date", ""), t, "moment"});
                corpus.append(t).append('\n');
                momentN++;
            }
        } catch (Exception e) {
            LocalLog.error(c, "STAR_EXTRACT", e);
            return 0;
        }
        if (rows.isEmpty()) return 0;
        final String allText = corpus.toString();
        int added = 0;
        List<Cand> cand = new ArrayList<Cand>();
        for (String[] theme : THEMES) {
            String cat = theme[0];
            String[] kws = theme[1].split(",");
            for (String[] row : rows) {
                String[] sents = splitSentences(row[1]);
                for (String raw : sents) {
                    String s = raw.trim();
                    if (s.length() < 8 || s.length() > 150 || isEcho(s)) continue;
                    int hits = 0;
                    for (String kw : kws) {
                        if (kw.length() > 0 && s.contains(kw)) hits++;
                    }
                    if (hits == 0) continue;
                    double sc = Math.min(0.92, scoreOf(s) * 0.82
                            + Math.min(0.18, hits * 0.04)
                            + (s.length() <= 72 ? 0.03 : 0));
                    cand.add(new Cand(s, sc, cat));
                }
            }
        }
        Collections.sort(cand, new Comparator<Cand>() {
            @Override public int compare(Cand a, Cand b) {
                return Double.compare(b.score, a.score);
            }
        });
        java.util.Map<String, Integer> perCat = new java.util.HashMap<String, Integer>();
        List<Cand> picked = new ArrayList<Cand>();
        for (Cand x : cand) {
            int cnt = perCat.containsKey(x.cat) ? perCat.get(x.cat) : 0;
            if (cnt >= 3) continue;
            boolean dup = false;
            for (Cand p : picked) {
                if (similar(x.text, p.text)) { dup = true; break; }
            }
            if (dup) continue;
            picked.add(x);
            perCat.put(x.cat, cnt + 1);
            String body = name + "记得（" + x.cat + "）：" + x.text;
            if (body.length() > 140) body = body.substring(0, 140);
            if (add(c, who, body, x.score, x.cat)) added++;
        }
        // Shared quiet-hour rules, reconstructed only from actual evidence.
        List<String> bits = new ArrayList<String>();
        if (allText.contains("静默")) bits.add("静默时段按沉默处理");
        if (allText.contains("两条没回复") || allText.contains("两条"))
            bits.add("两条没回复就停");
        if (allText.contains("不打扰") || allText.contains("别连着打扰"))
            bits.add("不连着打扰主人");
        if (allText.contains("没代发") || allText.contains("不代发")) bits.add("不代发");
        if (allText.contains("没敲门") || allText.contains("不敲门")) bits.add("不敲门");
        if (bits.size() >= 2) {
            StringBuilder sb = new StringBuilder(name + "记得主人定过的安静规矩：");
            for (int i = 0; i < bits.size(); i++) {
                if (i > 0) sb.append("，");
                sb.append(bits.get(i));
            }
            sb.append("。");
            if (add(c, who, sb.toString(), 0.86, "主人与规矩")) added++;
        }
        // Signature objects / phrases that recur across her own diary and 说说.
        String[] traitKws = ("猫猫神,本猫神,本小姐,口癖,才不是极其,喵呜,落款,"
                + "星印,案卷,病历夹,书签,折扇,扇套,蓝穗,小票,奶茶,本子,页缝,"
                + "浓墨,新页,尾巴,耳朵,被窝,扇子").split(",");
        List<String[]> traits = new ArrayList<String[]>();
        for (String kw : traitKws) {
            int n = 0, p = 0;
            while ((p = allText.indexOf(kw, p)) >= 0) { n++; p += kw.length(); }
            if (n >= 2) traits.add(new String[]{kw, String.valueOf(n)});
        }
        Collections.sort(traits, new Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                return Integer.compare(Integer.parseInt(b[1]), Integer.parseInt(a[1]));
            }
        });
        if (traits.size() >= 2) {
            StringBuilder sb = new StringBuilder(name + "的日记和说说里反复出现：");
            for (int i = 0; i < Math.min(6, traits.size()); i++) {
                if (i > 0) sb.append("、");
                sb.append(traits.get(i)[0]);
            }
            sb.append("。");
            if (add(c, who, sb.toString(), 0.82, "身份与习惯")) added++;
        }
        LocalLog.record(c, "STAR_EXTRACT", who + " diary=" + diaryN
                + " moments=" + momentN + " rows=" + rows.size() + " added=" + added);
        return added;
    }

    private static String[] splitSentences(String s) {
        return s.split("[。！？；!?\\n]+");
    }

    private static boolean similar(String a, String b) {
        if (a.equals(b)) return true;
        Set<String> ga = bigrams(a), gb = bigrams(b);
        if (ga.isEmpty() || gb.isEmpty()) return false;
        int inter = 0;
        for (String g : ga) if (gb.contains(g)) inter++;
        return (double) inter / (ga.size() + gb.size() - inter) >= 0.45;
    }

    private static Set<String> bigrams(String s) {
        Set<String> out = new HashSet<String>();
        String t = s.replaceAll("[^\\u4e00-\\u9fa5A-Za-z0-9]", "");
        for (int i = 0; i + 1 < t.length(); i++) out.add(t.substring(i, i + 2));
        return out;
    }
}
