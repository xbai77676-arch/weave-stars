package com.weavestars.app;

import android.content.Context;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Volcengine Doubao Speech (火山豆包语音) — native protocols, no OpenAI wrapper.
 *
 * TTS 2.0: POST https://openspeech.bytedance.com/api/v3/tts/unidirectional
 *          X-Api-Key + X-Api-Resource-Id: seed-tts-2.0, JSON lines with base64.
 * TTS 3.0: POST https://voice.cn-beijing.volces.com/api/v3/text-to-speech/{voice_id}/streaming
 *          X-Api-Key, JSONL events (ready/audio/final).
 * ASR:     WSS openspeech.bytedance.com/api/v3/sauc/bigmodel_nostream
 *          X-Api-Key + X-Api-Resource-Id: volc.seedasr.sauc.duration,
 *          Volcengine 4-byte binary frame protocol over a minimal WebSocket client.
 */
public final class VolcVoice {
    private VolcVoice() {}

    private static final String TTS2_URL = "https://openspeech.bytedance.com/api/v3/tts/unidirectional";
    private static final String TTS3_HOST = "https://voice.cn-beijing.volces.com/api/v3/text-to-speech/";
    private static final String ASR_HOST = "openspeech.bytedance.com";
    private static final String ASR_PATH = "/api/v3/sauc/bigmodel_nostream";
    private static final String ASR_RESOURCE = "volc.seedasr.sauc.duration";

    /** Built-in friendly Chinese speaker for 2.0 when the user hasn't picked one. */
    public static String speaker(Context c) {
        return speaker(c, "");
    }

    /** Role-specific speaker overrides the global one for the active protocol. */
    public static String speaker(Context c, String override) {
        String v = override == null ? "" : override.trim();
        if (v.length() == 0 || "alloy".equals(v) || "mimo_default".equals(v)) {
            String proto = VoiceProtocol.resolve(c);
            v = LocalVoice.globalVoiceId(c, proto);
            if (v.length() == 0) v = LocalVoice.defaultVoiceFor(proto);
        }
        return v.length() > 0 ? v : "zh_female_vv_uranus_bigtts";
    }

    public static String[] SPEAKERS_2 = {
            "zh_female_vv_uranus_bigtts", "zh_female_shuangkuisi_mini_bigtts",
            "zh_male_moonshine_mars_bigtts", "zh_female_cancan_mars_bigtts",
            "zh_male_jingqiangkanye_mars_bigtts"
    };
    public static String[] VOICES_3 = {
            "multi_female_tuanzi_v3_uranus_bigtts",
            "multi_male_zhongxing_v3_uranus_bigtts",
            "multi_female_xiaoyi_v3_uranus_bigtts"
    };

    public static byte[] tts(Context c, String text, String direction) throws Exception {
        return tts(c, text, direction, "");
    }

    public static byte[] tts(Context c, String text, String direction,
                             String overrideVoice) throws Exception {
        String p = VoiceProtocol.resolve(c);
        if (VoiceProtocol.VOLC3.equals(p)) return tts3(c, text, direction, overrideVoice);
        return tts2(c, text, direction, overrideVoice);
    }

    /** 2.0 HTTP chunked JSON lines; each line carries a base64 audio chunk. */
    private static byte[] tts2(Context c, String text, String direction,
                               String overrideVoice) throws Exception {
        String key = LocalVoice.voiceKey(c);
        if (key.length() == 0) throw new IllegalStateException("请先填写火山引擎 API Key");
        JSONObject req = new JSONObject();
        req.put("text", text);
        req.put("speaker", speaker(c, overrideVoice));
        JSONObject audio = new JSONObject().put("format", "mp3").put("sample_rate", 24000);
        req.put("audio_params", audio);
        if (direction != null && direction.length() > 0)
            req.put("context_texts", new JSONArray().put(direction.length() > 120
                    ? direction.substring(0, 120) : direction));
        JSONObject payload = new JSONObject().put("req_params", req);
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = (HttpURLConnection) new URL(TTS2_URL).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("X-Api-Key", key);
        conn.setRequestProperty("X-Api-Resource-Id", "seed-tts-2.0");
        conn.setRequestProperty("X-Api-Request-Id", UUID.randomUUID().toString());
        conn.setFixedLengthStreamingMode(body.length);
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
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.length() == 0) continue;
            JSONObject o;
            try { o = new JSONObject(line); } catch (Exception ignored) { continue; }
            int sc = o.optInt("code", 0);
            String data = o.optString("data", "");
            if (data.length() > 0) out.write(Base64.decode(data, Base64.DEFAULT));
            if (sc != 0 && sc != 20000000 && data.length() == 0)
                throw new IllegalStateException("火山语音合成失败：" + friendly(sc, line));
        }
        br.close();
        conn.disconnect();
        if (out.size() == 0) throw new IllegalStateException("火山语音没有返回音频，请检查音色 ID 是否属于 2.0");
        return out.toByteArray();
    }

    /** 3.0 JSONL streaming: ready / audio / final events. */
    private static byte[] tts3(Context c, String text, String direction,
                               String overrideVoice) throws Exception {
        String key = LocalVoice.voiceKey(c);
        if (key.length() == 0) throw new IllegalStateException("请先填写火山引擎 API Key");
        String vid = speaker(c, overrideVoice);
        JSONObject payload = new JSONObject();
        payload.put("text", text);
        String model = Store.p(c).getString("local_tts_model", "").trim();
        payload.put("model_id", model.length() > 0 ? model : "doubao-seed-tts-3.0");
        payload.put("language_code", "zh");
        payload.put("output_format", new JSONObject().put("format", "mp3").put("sample_rate", 24000));
        if (direction != null && direction.length() > 0) {
            String brief = direction.length() > 80 ? direction.substring(0, 80) : direction;
            payload.put("voice_settings", new JSONObject()
                    .put("instructions", new JSONArray().put(brief)));
        }
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(TTS3_HOST + vid + "/streaming")
                .openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("X-Api-Key", key);
        conn.setRequestProperty("X-Request-Id", UUID.randomUUID().toString());
        conn.setFixedLengthStreamingMode(body.length);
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
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.length() == 0) continue;
            JSONObject o;
            try { o = new JSONObject(line); } catch (Exception ignored) { continue; }
            String event = o.optString("event", "");
            if ("audio".equals(event)) {
                String data = o.optString("audio", "");
                if (data.length() > 0) out.write(Base64.decode(data, Base64.DEFAULT));
            } else if ("error".equals(event)) {
                throw new IllegalStateException("火山语音合成失败：" + o.optString("message", line));
            }
        }
        br.close();
        conn.disconnect();
        if (out.size() == 0) throw new IllegalStateException("火山语音没有返回音频，请检查 3.0 音色 ID");
        return out.toByteArray();
    }

    /**
     * One-sentence ASR over a minimal RFC 6455 WebSocket client.
     * @param wav16k 16kHz mono 16-bit WAV produced by LocalVoice.toWav16k
     */
    public static String asr(Context c, byte[] wav16k) throws Exception {
        String key = LocalVoice.voiceKey(c);
        if (key.length() == 0) throw new IllegalStateException("请先填写火山引擎 API Key");
        byte[] pcm = wav16k != null && wav16k.length > 44
                ? Arrays.copyOfRange(wav16k, 44, wav16k.length) : new byte[0];
        if (pcm.length == 0) throw new IllegalStateException("录音内容为空");

        SSLSocket sock = null;
        try {
            sock = (SSLSocket) SSLSocketFactory.getDefault()
                    .createSocket(ASR_HOST, 443);
            // SSLSocket does not verify the hostname by default; enable HTTPS
            // endpoint identification before any I/O triggers the handshake.
            SSLParameters sslParams = sock.getSSLParameters();
            sslParams.setEndpointIdentificationAlgorithm("HTTPS");
            sock.setSSLParameters(sslParams);
            sock.setSoTimeout(60000);
            OutputStream netOut = sock.getOutputStream();
            InputStream netIn = sock.getInputStream();
            String reqId = UUID.randomUUID().toString();
            String wsKey = Base64.encodeToString(random16(), Base64.NO_WRAP);
            String handshake = "GET " + ASR_PATH + " HTTP/1.1\r\n"
                    + "Host: " + ASR_HOST + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "X-Api-Key: " + key + "\r\n"
                    + "X-Api-Resource-Id: " + ASR_RESOURCE + "\r\n"
                    + "X-Api-Request-Id: " + reqId + "\r\n"
                    + "X-Api-Sequence: -1\r\n\r\n";
            netOut.write(handshake.getBytes(StandardCharsets.ISO_8859_1));
            netOut.flush();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b;
            while ((b = netIn.read()) >= 0) {
                head.write(b);
                if (head.size() > 4 && head.toString("ISO-8859-1").endsWith("\r\n\r\n")) break;
            }
            String headStr = head.toString("ISO-8859-1");
            if (!headStr.contains(" 101")) {
                String reason = headStr.split("\r\n", 2)[0];
                throw new IllegalStateException("火山 ASR 连接失败：" + reason
                        + "（请确认已开通豆包流式语音识别 2.0，且 Key 正确）");
            }

            // First binary frame: full client request (header 0x11 0x11 0x11 0x00, seq=1).
            JSONObject cfg = new JSONObject();
            cfg.put("audio", new JSONObject().put("format", "pcm").put("codec", "raw")
                    .put("rate", 16000).put("bits", 16).put("channel", 1));
            cfg.put("request", new JSONObject().put("model_name", "bigmodel")
                    .put("enable_itn", true).put("enable_punc", true)
                    .put("show_utterances", false));
            int seq = 1;
            sendFrame(netOut, volcFrame(0x11, 0x11, 0x11, 0x00,
                    seq++, gzip(cfg.toString().getBytes(StandardCharsets.UTF_8))));

            // Audio frames: ~200ms (6400 bytes) PCM chunks, gzip compressed.
            int step = 6400;
            int pos = 0;
            while (pos < pcm.length) {
                int end = Math.min(pos + step, pcm.length);
                byte[] chunk = Arrays.copyOfRange(pcm, pos, end);
                boolean last = end >= pcm.length;
                int flags = last ? 0x23 : 0x21; // 0x2 + 0x1 => negative final sequence
                int frameSeq = last ? -seq : seq;
                sendFrame(netOut, volcFrame(0x11, flags, 0x11, 0x00,
                        frameSeq, gzip(chunk)));
                seq++;
                pos = end;
            }

            // Read server frames until the last package arrives.
            String best = "";
            ByteArrayOutputStream pending = new ByteArrayOutputStream();
            long deadline = System.currentTimeMillis() + 60000L;
            while (System.currentTimeMillis() < deadline) {
                byte[] msg = recvFrame(netIn, pending);
                if (msg == null) break;
                if (msg.length < 4) continue;
                int type = (msg[1] >> 4) & 0x0f;
                int flags = msg[1] & 0x0f;
                int comp = msg[2] & 0x0f;
                int off = 4;
                if ((flags & 0x01) != 0) off += 4; // sequence
                if ((flags & 0x04) != 0) off += 4; // event
                if (type == 15) off += 4;          // error code
                if (off + 4 > msg.length) continue;
                int size = ((msg[off] & 0xff) << 24) | ((msg[off + 1] & 0xff) << 16)
                        | ((msg[off + 2] & 0xff) << 8) | (msg[off + 3] & 0xff);
                off += 4;
                if (size < 0 || off + size > msg.length) continue;
                byte[] payload = Arrays.copyOfRange(msg, off, off + size);
                if (comp == 1) {
                    try { payload = gunzip(payload); }
                    catch (Exception ignored) { continue; }
                }
                try {
                    JSONObject o = new JSONObject(new String(payload, StandardCharsets.UTF_8));
                    JSONObject r = o.optJSONObject("result");
                    String txt = r == null ? "" : r.optString("text", "");
                    if (txt.length() > 0) best = txt;
                } catch (Exception ignored) {}
                if ((flags & 0x02) != 0 || type == 15) break;
            }
            if (best.length() == 0) throw new IllegalStateException("火山语音没听清，请再说一次");
            return best.trim();
        } finally {
            if (sock != null) {
                try { sock.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** Volcengine binary frame: 4-byte header + optional seq + uint32 size + payload. */
    private static byte[] volcFrame(int b0, int b1, int b2, int b3, int seq, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(12 + payload.length);
        out.write(b0); out.write(b1); out.write(b2); out.write(b3);
        out.write((seq >> 24) & 0xff); out.write((seq >> 16) & 0xff);
        out.write((seq >> 8) & 0xff); out.write(seq & 0xff);
        int n = payload.length;
        out.write((n >> 24) & 0xff); out.write((n >> 16) & 0xff);
        out.write((n >> 8) & 0xff); out.write(n & 0xff);
        out.write(payload, 0, n);
        return out.toByteArray();
    }

    private static byte[] gzip(byte[] raw) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(out);
        gz.write(raw);
        gz.close();
        return out.toByteArray();
    }

    private static byte[] gunzip(byte[] raw) throws Exception {
        GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(raw));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = gz.read(buf)) > 0) out.write(buf, 0, n);
        gz.close();
        return out.toByteArray();
    }

    private static byte[] random16() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return b;
    }

    /** RFC 6455 client frame: FIN + binary opcode, masked payload. */
    private static void sendFrame(OutputStream os, byte[] data) throws Exception {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x82);
        int n = data.length;
        if (n < 126) f.write(0x80 | n);
        else if (n < 65536) {
            f.write(0x80 | 126);
            f.write((n >> 8) & 0xff); f.write(n & 0xff);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) f.write((int) ((n >>> (8 * i)) & 0xff));
        }
        byte[] mask = random16();
        f.write(mask, 0, 4); // first 4 bytes are the mask key
        for (int i = 0; i < n; i++) f.write(data[i] ^ mask[i & 3]);
        os.write(f.toByteArray());
        os.flush();
    }

    /** Read one complete (possibly fragmented) server WebSocket message. */
    private static byte[] recvFrame(InputStream is, ByteArrayOutputStream pending) throws Exception {
        while (true) {
            int h = is.read();
            if (h < 0) return null;
            int h2 = is.read();
            if (h2 < 0) return null;
            boolean fin = (h & 0x80) != 0;
            int opcode = h & 0x0f;
            boolean masked = (h2 & 0x80) != 0;
            long len = h2 & 0x7f;
            if (len == 126) len = ((long) readByte(is) << 8) | readByte(is);
            else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | readByte(is);
            }
            byte[] mask = masked ? readFully(is, 4) : null;
            byte[] payload = readFully(is, (int) len);
            if (masked) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
            if (opcode == 8) return null;
            if (opcode == 9) continue; // ping ignored; server keeps streaming
            if (opcode != 1 && opcode != 2) continue;
            pending.write(payload, 0, payload.length);
            if (fin) {
                byte[] out = pending.toByteArray();
                pending.reset();
                return out;
            }
        }
    }

    private static int readByte(InputStream is) throws Exception {
        int b = is.read();
        if (b < 0) throw new IllegalStateException("连接中断");
        return b;
    }

    private static byte[] readFully(InputStream is, int n) throws Exception {
        if (n < 0 || n > 16 * 1024 * 1024) throw new IllegalStateException("音频帧大小异常");
        byte[] out = new byte[n];
        int off = 0;
        while (off < n) {
            int r = is.read(out, off, n - off);
            if (r < 0) throw new IllegalStateException("连接中断");
            off += r;
        }
        return out;
    }

    private static String friendly(int code, String err) {
        String e = err == null ? "" : err.trim();
        if (e.length() > 260) e = e.substring(0, 260);
        if (code == 401 || code == 403)
            return "火山鉴权失败：请检查 API Key 与已开通的豆包语音服务";
        if (code == 429)
            return "火山请求太频繁或余额不足，请稍后再试";
        return "火山返回 " + code + (e.length() > 0 ? "：" + e : "");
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
