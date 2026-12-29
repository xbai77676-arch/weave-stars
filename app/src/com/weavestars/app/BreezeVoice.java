package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * BreezeBlue (微风蓝) TTS — both the China site (api.breezeblue.cn) and the
 * international site (api.breeze.blue) share the same /v1 protocol. Keys and
 * private voices are site-specific and must not be mixed.
 *
 * POST /v1/text-to-speech/{voice_id}  -> raw mp3
 * GET  /v1/voices?voice_type=personal -> saved voice list for the picker
 */
public final class BreezeVoice {
    private BreezeVoice() {}

    public static String defaultModel(Context c) {
        String m = Store.p(c).getString("local_tts_model", "").trim();
        return m.length() > 0 ? m : "breeze-tts-2.5";
    }

    public static String voiceId(Context c) {
        return voiceId(c, "");
    }

    /** Role-specific voice id overrides the global one for this protocol. */
    public static String voiceId(Context c, String override) {
        String v = override == null ? "" : override.trim();
        if (v.length() == 0 || "alloy".equals(v) || "mimo_default".equals(v))
            v = LocalVoice.globalVoiceId(c, VoiceProtocol.BREEZE);
        if (v.length() == 0 || "alloy".equals(v) || "mimo_default".equals(v)) return "";
        return v;
    }

    public static byte[] tts(Context c, String text, String direction) throws Exception {
        return tts(c, text, direction, "");
    }

    public static byte[] tts(Context c, String text, String direction,
                             String overrideVoice) throws Exception {
        String vid = voiceId(c, overrideVoice);
        if (vid.length() == 0)
            throw new IllegalStateException("请先点「选音色」选一个 Breeze 音色，或手填 voc_ 开头的音色 ID");
        String host = VoiceProtocol.breezeHost(c);
        String url = host + "/v1/text-to-speech/" + vid + "?output_format=mp3";
        JSONObject payload = new JSONObject();
        payload.put("text", text);
        payload.put("model_id", defaultModel(c));
        payload.put("language_code", "zh");
        if (direction != null && direction.length() > 0)
            payload.put("instructions", direction);
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("Accept", "audio/mpeg");
        conn.setFixedLengthStreamingMode(body.length);
        String key = LocalVoice.voiceKey(c);
        if (key.length() > 0) conn.setRequestProperty("xi-api-key", key);
        OutputStream os = conn.getOutputStream();
        os.write(body);
        os.close();
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (code < 200 || code >= 300) {
            String err = read(is);
            conn.disconnect();
            throw new IllegalStateException(friendly(code, err));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
        is.close();
        conn.disconnect();
        return out.toByteArray();
    }

    /** Fetch the account's saved voices from the site matching the configured base. */
    public static JSONArray voices(Context c) throws Exception {
        String host = VoiceProtocol.breezeHost(c);
        HttpURLConnection conn = (HttpURLConnection) new URL(
                host + "/v1/voices?voice_type=personal&page_size=100").openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(30000);
        String key = LocalVoice.voiceKey(c);
        if (key.length() > 0) conn.setRequestProperty("xi-api-key", key);
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String resp = read(is);
        conn.disconnect();
        if (code < 200 || code >= 300) throw new IllegalStateException(friendly(code, resp));
        JSONObject root = new JSONObject(resp);
        JSONArray arr = root.optJSONArray("voices");
        if (arr == null) arr = root.optJSONArray("data");
        if (arr == null && root.has("voice_id")) arr = new JSONArray().put(root);
        if (arr == null) arr = new JSONArray();
        return arr;
    }

    public static String voiceName(JSONObject v) {
        if (v == null) return "";
        String n = v.optString("name", "").trim();
        if (n.length() == 0) n = v.optString("voice_name", "").trim();
        String id = v.optString("voice_id", "").trim();
        if (n.length() == 0) return id;
        return id.length() > 0 ? n + " · " + id : n;
    }

    private static String friendly(int code, String err) {
        String e = err == null ? "" : err.trim();
        if (e.length() > 260) e = e.substring(0, 260);
        if (code == 401 || code == 403)
            return "Breeze 认证失败：请确认 Key 与站点匹配（国内站 Key 只能配 api.breezeblue.cn，国际站只能配 api.breeze.blue）";
        if (code == 404)
            return "Breeze 音色不存在，请重新拉取音色列表或检查 voice_id：" + e;
        if (code == 429)
            return "Breeze 请求太频繁，请稍后再试";
        return "Breeze 返回 " + code + (e.length() > 0 ? "：" + e : "");
    }

    private static String read(InputStream is) {
        if (is == null) return "";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
            is.close();
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }
}
