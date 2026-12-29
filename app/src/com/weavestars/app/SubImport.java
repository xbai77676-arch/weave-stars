package com.weavestars.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Parses a pasted subscription link or provider configuration into
 * {endpoint, key, model}. Subscription keys are passed through verbatim —
 * there is no "sk-" prefix check, so Gemini Pro / package-plan tokens and
 * other non-standard keys import exactly as the provider issued them.
 */
public final class SubImport {

    public static final class Result {
        public String baseUrl = "";
        public String apiKey = "";
        public String model = "";

        public boolean hasAny() {
            return baseUrl.length() > 0 || apiKey.length() > 0
                    || model.length() > 0;
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            if (baseUrl.length() > 0) sb.append("接口地址 ");
            if (apiKey.length() > 0) sb.append("API Key ");
            if (model.length() > 0) sb.append("模型名");
            String s = sb.toString().trim();
            return s.length() > 0 ? "已识别：" + s : "没识别出可填的内容";
        }
    }

    private SubImport() {}

    public static Result parse(String raw) {
        Result r = new Result();
        if (raw == null) return r;
        String s = raw.trim();
        if (s.length() == 0) return r;

        if (s.startsWith("{")) {
            try { fromJson(new JSONObject(s), r, 0); } catch (Exception ignored) {}
            if (r.hasAny()) return r;
        }
        if (s.startsWith("http://") || s.startsWith("https://")) {
            fromUrl(s, r);
            // A subscribe link often returns a JSON/config document rather
            // than carrying the key in its query string.
            if (r.apiKey.length() == 0 && looksLikeSubscription(s)) {
                String body = fetch(s);
                if (body != null && body.trim().length() > 0) {
                    Result inner = parse(body);
                    merge(r, inner);
                }
            }
            if (r.hasAny()) return r;
        }
        // key=value / key: value lines, or "endpoint|key|model"
        if (s.indexOf('|') > 0 && s.indexOf('\n') < 0) {
            String[] p = s.split("\\|", 3);
            if (p.length >= 2) {
                if (looksLikeUrl(p[0])) r.baseUrl = cleanBase(p[0]);
                else r.apiKey = cleanKey(p[0]);
                r.apiKey = cleanKey(p[1]);
                if (p.length > 2 && p[2].trim().length() > 0) r.model = p[2].trim();
                return r;
            }
        }
        boolean found = false;
        String[] lines = s.split("\n");
        for (String line : lines) {
            String ln = line.trim();
            if (ln.length() == 0) continue;
            int cut = -1;
            for (int i = 0; i < ln.length(); i++) {
                char ch = ln.charAt(i);
                if (ch == '=' || ch == ':') { cut = i; break; }
            }
            if (cut > 0 && cut < ln.length() - 1
                    && !(ln.substring(0, cut).toLowerCase(Locale.US).startsWith("http"))) {
                String k = ln.substring(0, cut).trim().toLowerCase(Locale.US);
                String v = ln.substring(cut + 1).trim();
                if (v.length() > 0 && assign(k, v, r)) found = true;
            }
        }
        if (found) return r;
        // A single bare token — including Gemini Pro subscription keys.
        if (s.indexOf(' ') < 0 && s.length() < 4096) r.apiKey = cleanKey(s);
        return r;
    }

    private static void merge(Result dst, Result src) {
        if (dst.baseUrl.length() == 0) dst.baseUrl = src.baseUrl;
        if (dst.apiKey.length() == 0) dst.apiKey = src.apiKey;
        if (dst.model.length() == 0) dst.model = src.model;
    }

    private static void fromUrl(String url, Result r) {
        try {
            int q = url.indexOf('?');
            String base = q > 0 ? url.substring(0, q) : url;
            String query = q > 0 ? url.substring(q + 1) : "";
            if (looksLikeUrl(base) && !looksLikeSubscription(url)) {
                r.baseUrl = cleanBase(base);
            }
            if (query.length() > 0) {
                String[] pairs = query.split("&");
                for (String pair : pairs) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    try {
                        String k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                                .toLowerCase(Locale.US);
                        String v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                        assign(k, v, r);
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
    }

    private static boolean looksLikeSubscription(String url) {
        String u = url.toLowerCase(Locale.US);
        return u.contains("subscribe") || u.contains("/sub/")
                || u.contains("subscription") || u.contains("plan");
    }

    private static boolean looksLikeUrl(String s) {
        String t = s.trim().toLowerCase(Locale.US);
        return t.startsWith("http://") || t.startsWith("https://");
    }

    /** Trim a provider endpoint to /v1 when it points at /chat/completions etc. */
    private static String cleanBase(String s) {
        String u = s.trim();
        String[] tails = { "/chat/completions", "/images/generations",
                "/videos/generations", "/video/generations" };
        for (String tail : tails) {
            if (u.endsWith(tail)) return u.substring(0, u.length() - tail.length());
        }
        return u;
    }

    private static String cleanKey(String s) {
        String v = s.trim();
        String low = v.toLowerCase(Locale.US);
        if (low.startsWith("bearer ")) return v.substring(7).trim();
        if (low.startsWith("api-key ")) return v.substring(8).trim();
        return v;
    }

    private static boolean assign(String key, String value, Result r) {
        String k = key.toLowerCase(Locale.US).replace("-", "_").trim();
        if (k.equals("base_url") || k.equals("api_base") || k.equals("openai_base_url")
                || k.equals("endpoint") || k.equals("url") || k.equals("host")
                || k.equals("address") || k.equals("base")) {
            if (looksLikeUrl(value)) r.baseUrl = cleanBase(value);
            return r.baseUrl.length() > 0;
        }
        if (k.equals("api_key") || k.equals("apikey") || k.equals("key")
                || k.equals("token") || k.equals("access_token")
                || k.equals("authorization") || k.equals("secret")
                || k.equals("subscription_key") || k.equals("license")
                || k.equals("sk")) {
            r.apiKey = cleanKey(value);
            return r.apiKey.length() > 0;
        }
        if (k.equals("model") || k.equals("model_name") || k.equals("default_model")
                || k.equals("chat_model") || k.equals("image_model")
                || k.equals("video_model")) {
            r.model = value.trim();
            return r.model.length() > 0;
        }
        return false;
    }

    private static void fromJson(JSONObject o, Result r, int depth) {
        if (o == null || depth > 3) return;
        JSONArray names = o.names();
        for (int i = 0; names != null && i < names.length(); i++) {
            String k = names.optString(i);
            Object v = o.opt(k);
            if (v instanceof JSONObject) {
                fromJson((JSONObject) v, r, depth + 1);
            } else if (v instanceof JSONArray) {
                JSONArray arr = (JSONArray) v;
                if (arr.length() > 0 && arr.opt(0) instanceof JSONObject)
                    fromJson(arr.optJSONObject(0), r, depth + 1);
            } else if (v != null) {
                assign(k, String.valueOf(v), r);
            }
        }
    }

    /** Fetch a subscription document's body; short timeout so the UI never hangs. */
    private static String fetch(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            BufferedReader rd = new BufferedReader(new InputStreamReader(
                    conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = rd.readLine()) != null && sb.length() < 20000)
                sb.append(line).append('\n');
            rd.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }
}
