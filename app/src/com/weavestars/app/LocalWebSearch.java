package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Plain-Java web search for the phone-local brain, no extra dependencies or API key.
 * Tries domestic search engines first (Bing is often unreachable on Chinese
 * mobile networks), then extracts titles and snippets with a generic HTML
 * result parser so a markup change on one engine does not break search.
 */
public final class LocalWebSearch {
    private LocalWebSearch() {}

    private static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0 Mobile Safari/537.36";
    private static final int MAX_RESULTS = 5;

    private static final String[] LIVE_KEYS = {
            "搜一下", "搜索", "查一下", "查查", "百度一下", "上网查", "联网",
            "最新", "今天", "今日", "今晚", "昨天", "明天", "现在", "当前", "实时",
            "新闻", "天气", "气温", "下雨", "油价", "股价", "汇率", "金价", "多少钱",
            "价格", "票价", "几点", "周几", "星期几", "几号", "日期", "2024", "2025",
            "2026", "2027", "比赛", "赛事", "比分", "冠军", "票房", "上映", "发布",
            "上市", "地震", "台风", "预警", "快递", "物流", "路线", "怎么走", "攻略",
            "排名", "获奖", "是谁", "什么时候", "在哪里", "哪个城市", "哪一年",
            "news", "today", "weather", "price", "latest", "search"
    };

    private static final String[] PRIVATE_KEYS = {
            "日记", "本子", "说说", "心情", "记得", "还记得", "想你", "喜欢你",
            "主人", "人格卡", "星图", "记忆", "戳一戳", "晚安", "早安", "睡了吗"
    };

    private static final String[] SELF_HOSTS = {
            "baidu.com", "sogou.com", "qq.com", "quark.sm.cn", "so.com",
            "bing.com", "microsoft.com", "w3.org", "mi.com", "xiaomi.com",
            "google.com", "duckduckgo.com"
    };

    /** Cheap intent gate so ordinary chat never hits the network. */
    public static boolean shouldSearch(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(java.util.Locale.CHINA);
        for (String k : PRIVATE_KEYS) if (t.contains(k)) return false;
        for (String k : LIVE_KEYS) if (t.contains(k)) return true;
        return false;
    }

    /** Strip vocatives and chat filler before sending a query to the search engine. */
    public static String queryOf(String text) {
        if (text == null) return "";
        String q = text.trim()
                .replaceAll("(织星bot|织星|帮我|麻烦|请问|你能不能|可不可以|知不知道)", " ")
                .replaceAll("[\\[\\]【】\"'“”‘’]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (q.length() > 70) q = q.substring(0, 70);
        return q;
    }

    public static String search(Context c, String rawQuery) {
        String q = queryOf(rawQuery);
        if (q.length() < 2) return "";
        try {
            String enc = URLEncoder.encode(q, "UTF-8");
            String[] urls = {
                    "https://cn.bing.com/search?q=" + enc + "&setlang=zh-hans&cc=cn",
                    "https://m.baidu.com/s?word=" + enc,
                    "https://www.baidu.com/s?wd=" + enc,
                    "https://www.sogou.com/web?query=" + enc,
                    "https://quark.sm.cn/s?q=" + enc,
                    "https://www.bing.com/search?q=" + enc + "&setlang=zh-hans"
            };
            JSONArray rows = null;
            String source = "";
            for (String u : urls) {
                try {
                    String html = fetch(u, 8000);
                    LocalLog.record(c, "WEB", "fetch " + u + " bytes=" + html.length());
                    rows = u.contains("bing.com") ? parseBing(html) : parseGeneric(html);
                    if (rows != null && rows.length() > 0) {
                        source = u.contains("quark") ? "夸克"
                                : u.contains("sogou") ? "搜狗"
                                : u.contains("baidu") ? "百度" : "Bing";
                        break;
                    }
                } catch (Exception e) {
                    LocalLog.record(c, "WEB", "fetch failed " + u + " -> " + e);
                }
            }
            if (rows == null || rows.length() == 0) {
                LocalLog.record(c, "WEB", "no results q=" + q);
                return "";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("【联网搜索】关键词：").append(q)
              .append("（来源：").append(source).append("）\n");
            int n = Math.min(MAX_RESULTS, rows.length());
            for (int i = 0; i < n; i++) {
                JSONObject o = rows.optJSONObject(i);
                if (o == null) continue;
                sb.append(i + 1).append(". ").append(o.optString("title", ""))
                  .append("：").append(o.optString("snippet", ""))
                  .append("\n");
            }
            String out = sb.toString();
            LocalLog.record(c, "WEB", "q=" + q + " results=" + n
                    + " chars=" + out.length());
            return out;
        } catch (Exception e) {
            LocalLog.error(c, "WEB", e);
            return "";
        }
    }

    /** Diagnostic: fetch one URL and return its body, or throw with the cause. */
    public static String probe(String urlStr, int timeout) throws Exception {
        return fetch(urlStr, timeout);
    }

    private static String fetch(String urlStr, int timeout) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(timeout);
        conn.setReadTimeout(timeout);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
        conn.setRequestProperty("Accept-Encoding", "gzip");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new IllegalStateException("HTTP " + code);
        }
        InputStream in = conn.getInputStream();
        if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) {
            in = new GZIPInputStream(in);
        }
        BufferedReader rd = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        int len;
        while ((len = rd.read(buf)) > 0 && sb.length() < 400000) sb.append(buf, 0, len);
        rd.close();
        conn.disconnect();
        return sb.toString();
    }

    private static final Pattern H2 = Pattern.compile(
            "<h2[^>]*>(.*?)</h2>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile(
            "href=\"(https?://[^\"]+)\"", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern P = Pattern.compile(
            "<p[^>]*>(.*?)</p>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern A = Pattern.compile(
            "<a\\b[^>]*href=\"(https?://[^\"]+)\"[^>]*>(.*?)</a>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static JSONArray parseBing(String html) throws Exception {
        JSONArray out = new JSONArray();
        if (html == null || html.length() == 0) return out;
        String[] blocks = html.split("<li class=\"b_algo\"", -1);
        for (int i = 1; i < blocks.length && out.length() < MAX_RESULTS; i++) {
            String b = blocks[i];
            Matcher h = H2.matcher(b);
            if (!h.find()) continue;
            String title = clean(h.group(1));
            Matcher a = HREF.matcher(b);
            String url = "";
            while (a.find()) {
                String u = htmlUnescape(a.group(1));
                if (!u.contains("bing.com") && !u.contains("microsoft.com")) {
                    url = u;
                    break;
                }
            }
            if (title.length() < 2 || url.length() == 0) continue;
            String snippet = "";
            int cap = b.indexOf("b_caption");
            Matcher p = P.matcher(cap >= 0 ? b.substring(cap) : b);
            if (p.find()) snippet = clean(p.group(1));
            if (snippet.length() < 8 || !plain(snippet)) continue;
            out.put(row(title, url, snippet));
        }
        return out;
    }

    /** Engine-agnostic extraction: any <a href="http...">title</a> plus nearby text. */
    private static JSONArray parseGeneric(String html) throws Exception {
        JSONArray out = new JSONArray();
        if (html == null || html.length() == 0) return out;
        Matcher m = A.matcher(html);
        java.util.Set<String> seen = new java.util.HashSet<String>();
        while (m.find() && out.length() < MAX_RESULTS) {
            String url = htmlUnescape(m.group(1));
            String title = clean(m.group(2));
            if (title.length() < 8 || title.length() > 90) continue;
            boolean self = false;
            for (String h : SELF_HOSTS) {
                if (url.toLowerCase(java.util.Locale.ROOT).contains(h)) { self = true; break; }
            }
            if (self) continue;
            if (!seen.add(title)) continue;
            int end = Math.min(html.length(), m.end() + 400);
            String snippet = clean(html.substring(m.end(), end));
            if (snippet.length() > 140) snippet = snippet.substring(0, 140);
            if (snippet.length() < 8 || !plain(snippet) || !plain(title)) continue;
            out.put(row(title, url, snippet));
        }
        return out;
    }

    private static JSONObject row(String title, String url, String snippet)
            throws Exception {
        JSONObject o = new JSONObject();
        o.put("title", title.length() > 70 ? title.substring(0, 70) : title);
        o.put("url", url.length() > 200 ? url.substring(0, 200) : url);
        o.put("snippet", snippet.length() > 140 ? snippet.substring(0, 140) : snippet);
        return o;
    }

    /** Reject snippets that still carry raw markup or script fragments. */
    private static boolean plain(String s) {
        if (s == null) return false;
        return !s.contains("<") && !s.contains(">") && !s.contains("{")
                && !s.contains("style=") && !s.contains("class=")
                && !s.contains("function(");
    }

    private static String htmlUnescape(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("<[^<>]*>", " ");
        s = htmlUnescape(s)
                .replace("&nbsp;", " ")
                .replace("阅读更多", " ").replace("…", " ").replace("...", " ");
        return s.replaceAll("\\s+", " ").trim();
    }
}
