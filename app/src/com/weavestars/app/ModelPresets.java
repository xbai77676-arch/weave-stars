package com.weavestars.app;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Built-in OpenAI-compatible provider presets. Each entry carries the base
 * URL and popular model ids so a user only has to paste their API key.
 * The live /models endpoint can also be queried to list the exact models
 * available to that key.
 */
public final class ModelPresets {

    public static final class Vendor {
        public final String name;
        public final String baseUrl;
        public final String[] models;

        Vendor(String name, String baseUrl, String[] models) {
            this.name = name;
            this.baseUrl = baseUrl;
            this.models = models;
        }
    }

    // Model ids verified against each provider's official docs in 2026-12.
    // Retired ids (deepseek-chat/reasoner, moonshot-v1-*, glm-4-*, llama-3.x,
    // mimo-v2.5-pro, ...) are deliberately excluded.
    public static final Vendor[] ALL = {
        new Vendor("DeepSeek", "https://api.deepseek.com/v1",
                new String[] { "deepseek-flash", "deepseek-v4-pro" }),
        new Vendor("硅基流动", "https://api.siliconflow.cn/v1",
                new String[] { "deepseek-ai/DeepSeek-V4.1-Flash",
                        "moonshotai/Kimi-K3.1-Pro", "zai-org/GLM-5.3-Flash",
                        "Qwen/Qwen3.8-27B", "deepseek-ai/DeepSeek-V4-Pro" }),
        new Vendor("OpenRouter", "https://openrouter.ai/api/v1",
                new String[] { "deepseek/deepseek-v4.1-flash-1214",
                        "moonshotai/kimi-k3.1-pro", "openai/gpt-6.3-astra",
                        "qwen/qwen3.8-flash-next" }),
        new Vendor("月之暗面 Kimi", "https://api.moonshot.cn/v1",
                new String[] { "kimi-k3.1-pro", "kimi-k3.1-pro-highspeed", "kimi-k3" }),
        new Vendor("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4",
                new String[] { "glm-5.4", "glm-5.3", "glm-5.3-flash" }),
        new Vendor("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1",
                new String[] { "qwen4-max", "qwen3.8-flash", "qwen3.7-plus",
                        "deepseek-v4.1-flash-1214" }),
        new Vendor("豆包方舟", "https://ark.cn-beijing.volces.com/api/v3",
                new String[] { "doubao-seed-evolving",
                        "doubao-seed-2-1-pro-260915", "doubao-seed-2-1-lite-260915" }),
        new Vendor("OpenAI", "https://api.openai.com/v1",
                new String[] { "gpt-6.3-astra", "gpt-6.2-sol",
                        "gpt-6.1-terra", "gpt-6-luna" }),
        new Vendor("小米 MiMo", "https://api.xiaomimimo.com/v1",
                new String[] { "mimo-v2.6-pro", "mimo-v2.6-flash",
                        "mimo-v2.5-tts-voiceclone", "mimo-v2.5-tts",
                        "mimo-v2.5-tts-voicedesign" }),
        new Vendor("Groq", "https://api.groq.com/openai/v1",
                new String[] { "qwen/qwen3.8-27b", "openai/gpt-oss-120b",
                        "openai/gpt-oss-20b", "allam-2-7b" }),
    };

    private ModelPresets() {}

    /** Match a preset by its base URL prefix, for highlighting the active one. */
    public static Vendor match(String baseUrl) {
        if (baseUrl == null) return null;
        String b = baseUrl.trim().replaceAll("/+$", "").toLowerCase();
        for (int i = 0; i < ALL.length; i++) {
            String v = ALL[i].baseUrl.replaceAll("/+$", "").toLowerCase();
            if (b.equals(v) || b.startsWith(v + "/")) return ALL[i];
        }
        return null;
    }

    /**
     * GET {base}/models with Bearer auth and return the model id strings.
     * Throws a readable exception on HTTP error so the UI can explain it.
     */
    public static JSONArray fetchModels(String baseUrl, String key) throws Exception {
        String base = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        if (base.length() == 0) throw new IllegalStateException("请先填接口地址");
        String url = base.endsWith("/models") ? base : base + "/models";
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(15000);
        if (key != null && key.trim().length() > 0)
            conn.setRequestProperty("Authorization", "Bearer " + key.trim());
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            BufferedReader rd = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            String line;
            while ((line = rd.readLine()) != null) sb.append(line);
            rd.close();
        }
        conn.disconnect();
        if (code < 200 || code >= 300)
            throw new IllegalStateException("HTTP " + code + " "
                    + sb.substring(0, Math.min(120, sb.length())));
        JSONObject o = new JSONObject(sb.toString());
        JSONArray data = o.optJSONArray("data");
        if (data == null) data = o.optJSONArray("models");
        if (data == null || data.length() == 0)
            throw new IllegalStateException("这个接口没有返回模型列表，请手动输入模型名");
        JSONArray out = new JSONArray();
        for (int i = 0; i < data.length(); i++) {
            JSONObject row = data.optJSONObject(i);
            String id = row == null ? data.optString(i, "") : row.optString("id", "");
            if (id.length() > 0) out.put(id);
        }
        if (out.length() == 0)
            throw new IllegalStateException("没有解析到模型名，请手动输入");
        return out;
    }
}
