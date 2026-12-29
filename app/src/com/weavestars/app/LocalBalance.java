package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

/**
 * Best-effort balance check for OpenAI-compatible providers.
 *
 * There is no standard balance API in the OpenAI protocol, so each provider
 * is matched by its base URL and queried on its own endpoint. Providers with
 * no public balance endpoint are reported honestly as unsupported; a
 * user-supplied custom endpoint is also supported.
 */
public final class LocalBalance {
    private LocalBalance() {}

    /** Structured result: a large headline amount plus smaller detail text. */
    public static final class Result {
        public final String headline;
        public final String detail;
        public final boolean hasAmount;
        Result(String headline, String detail, boolean hasAmount) {
            this.headline = headline;
            this.detail = detail;
            this.hasAmount = hasAmount;
        }
        public String text() {
            if (detail == null || detail.length() == 0) return headline;
            return headline + " · " + detail;
        }
    }

    /** Check main chat endpoint and voice endpoint (deduped), plus custom URL. */
    public static String queryAll(Context c) {
        StringBuilder sb = new StringBuilder();
        String base = LocalBrain.baseUrl(c);
        String key = LocalBrain.apiKey(c);
        String vBase = LocalVoice.voiceBase(c);
        String vKey = LocalVoice.voiceKey(c);
        String custom = Store.p(c).getString("local_balance_url", "").trim();
        if (base.length() > 0) sb.append("主接口：").append(query(c, base, key)).append("\n");
        if (vBase.length() > 0 && !vBase.equals(base))
            sb.append("语音接口：").append(query(c, vBase, vKey)).append("\n");
        if (custom.length() > 0 && !custom.equals(resolvedUrl(base))
                && !custom.equals(resolvedUrl(vBase)))
            sb.append("自定义：").append(queryUrl(c, custom, key.length() > 0 ? key : vKey));
        return sb.toString().trim();
    }

    public static String query(Context c, String base, String key) {
        return queryResult(c, base, key).text();
    }

    public static Result queryResult(Context c, String base, String key) {
        String path = resolvedUrl(base);
        if (path == null) return new Result("未填接口地址", "", false);
        if (path.startsWith("UNSUPPORTED:"))
            return new Result("未开放余额查询", path.substring(12), false);
        return queryUrlResult(c, path, key);
    }

    /** Resolve a provider base URL to its balance endpoint, or an explanation. */
    private static String resolvedUrl(String base) {
        String b = (base == null ? "" : base).toLowerCase(Locale.CHINA).replaceAll("/+$", "");
        if (b.length() == 0) return null;
        String host = b.replaceFirst("^https?://", "");
        String path;
        if (host.contains("deepseek.com")) path = "https://api.deepseek.com/user/balance";
        else if (host.contains("siliconflow.cn")) path = "https://api.siliconflow.cn/v1/user/info";
        else if (host.contains("openrouter.ai")) path = "https://openrouter.ai/api/v1/key";
        else if (host.contains("moonshot.cn")) path = "https://api.moonshot.cn/v1/users/me/balance";
        else if (host.contains("bigmodel.cn") || host.contains("zhipuai.cn"))
            path = "https://open.bigmodel.cn/api/finance/balance";
        else if (host.contains("xiaomimimo.com"))
            return "UNSUPPORTED:小米 MiMo 未开放余额查询接口（实测 /user/balance 等均 404），请在控制台查看";
        else if (host.contains("dashscope.aliyuncs.com") || host.contains("api.openai.com"))
            return "UNSUPPORTED:该厂商无公开余额接口，请在控制台查看";
        else return "UNSUPPORTED:未识别的厂商（" + host + "），如需查询请在下方填自定义余额接口";
        return path;
    }

    public static String queryUrl(Context c, String url, String key) {
        return queryUrlResult(c, url, key).text();
    }

    /** GET a balance endpoint with Bearer auth and show a readable summary. */
    public static Result queryUrlResult(Context c, String url, String key) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(12000);
            if (key != null && key.length() > 0)
                conn.setRequestProperty("Authorization", "Bearer " + key);
            int code = conn.getResponseCode();
            String raw = read(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            conn.disconnect();
            if (code < 200 || code >= 300) {
                String msg = "HTTP " + code + " " + raw.substring(0, Math.min(120, raw.length()));
                LocalLog.record(c, "BALANCE", url + " -> " + msg);
                return new Result("查询失败", msg, false);
            }
            Result r = parseResultObject(raw);
            LocalLog.record(c, "BALANCE", url + " -> " + r.text());
            return r;
        } catch (Exception e) {
            LocalLog.error(c, "BALANCE", e);
            return new Result("查询失败",
                    e.getClass().getSimpleName() + " " + e.getMessage(), false);
        }
    }

    private static final String[] AMOUNT_KEYS = {
            "available_balance", "balance", "total_balance", "credit",
            "limit_remaining", "remaining", "remain", "quota", "amount",
            "total", "limit", "usage"
    };

    private static final class Amount {
        final String key;
        final String value;
        final String currency;
        final int rank;
        Amount(String key, String value, String currency, int rank) {
            this.key = key; this.value = value; this.currency = currency; this.rank = rank;
        }
    }

    private static Result parseResultObject(String raw) {
        try {
            JSONObject o = new JSONObject(raw);
            ArrayList<Amount> found = new ArrayList<Amount>();
            collectAmounts(o, found, 0, "");
            StringBuilder detail = new StringBuilder();
            if (o.has("is_available"))
                detail.append("可用 ").append(o.optBoolean("is_available") ? "是" : "否");
            if (found.isEmpty()) {
                if (detail.length() > 0) detail.append(" · ");
                detail.append(raw.substring(0, Math.min(220, raw.length())));
                return new Result("未读到金额", detail.toString(), false);
            }
            Amount best = null;
            for (int i = 0; i < found.size(); i++) {
                Amount cand = found.get(i);
                if (best == null || cand.rank < best.rank) best = cand;
            }
            for (int i = 0; i < found.size(); i++) {
                Amount amt = found.get(i);
                if (amt == best) continue;
                if (detail.length() > 0) detail.append(" · ");
                detail.append(amt.key).append(" ").append(format(amt.value, amt.currency));
            }
            return new Result(format(best.value, best.currency),
                    detail.toString().replaceAll(" · $", ""), true);
        } catch (Exception e) {
            return new Result("未读到金额", raw.substring(0, Math.min(220, raw.length())), false);
        }
    }

    /** Recursively surface balance / credit numbers from any provider's JSON shape. */
    private static void collectAmounts(Object v, ArrayList<Amount> out, int depth, String cur) {
        if (v == null || depth > 5 || out.size() >= 12) return;
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            String currency = o.optString("currency", "");
            if (currency.length() == 0) currency = cur;
            for (int r = 0; r < AMOUNT_KEYS.length; r++) {
                String k = AMOUNT_KEYS[r];
                if (!o.has(k)) continue;
                Object val = o.opt(k);
                if (val instanceof Number || val instanceof String) {
                    String s = String.valueOf(val).trim();
                    if (s.length() > 0 && s.length() <= 40)
                        out.add(new Amount(k, s, currency, r));
                }
            }
            JSONArray names = o.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String k = names.optString(i);
                    Object child = o.opt(k);
                    if (child instanceof JSONObject || child instanceof JSONArray)
                        collectAmounts(child, out, depth + 1, currency);
                }
            }
        } else if (v instanceof JSONArray) {
            JSONArray arr = (JSONArray) v;
            for (int i = 0; i < arr.length(); i++)
                collectAmounts(arr.opt(i), out, depth + 1, cur);
        }
    }

    /** Show a currency symbol plus the numeric part, e.g. "¥12.34". */
    private static String format(String value, String currency) {
        String num = value.replaceFirst("^[^0-9.+-]*", "").trim();
        if (num.length() == 0) num = value;
        String c = currency == null ? "" : currency.toUpperCase(Locale.CHINA);
        String sym = "";
        if ("CNY".equals(c) || "RMB".equals(c)) sym = "¥";
        else if ("USD".equals(c)) sym = "$";
        else if ("EUR".equals(c)) sym = "€";
        else if (c.length() > 0 && c.length() <= 4) sym = c + " ";
        return sym + num;
    }

    private static String read(java.io.InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader rd = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = rd.readLine()) != null) sb.append(line);
        rd.close();
        return sb.toString();
    }
}
