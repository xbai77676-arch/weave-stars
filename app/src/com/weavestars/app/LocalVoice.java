package com.weavestars.app;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

/**
 * Multimodal voice client for the phone-local brain.
 *
 * Automatically picks the right protocol via {@link VoiceProtocol}:
 *  - Xiaomi MiMo: ASR and TTS go through /chat/completions with
 *    mimo-v2.5-asr / mimo-v2.5-tts. 3gp/AMR-NB is decoded and resampled to
 *    16kHz mono WAV locally before upload.
 *  - BreezeBlue (China / international sites): /v1/text-to-speech/{voice_id}
 *    with xi-api-key, see {@link BreezeVoice}.
 *  - Volcano Doubao 2.0 / 3.0 TTS and one-sentence WebSocket ASR, see
 *    {@link VolcVoice}.
 *  - Any other OpenAI-compatible endpoint: standard /audio/transcriptions
 *    (multipart) and /audio/speech (binary mp3).
 */
public final class LocalVoice {
    private LocalVoice() {}

    /** Voice can use a different provider / key from the chat model. */
    public static String voiceBase(Context c) {
        String b = Store.p(c).getString("local_voice_base_url", "").trim().replaceAll("/+$", "");
        return b.length() > 0 ? b : LocalBrain.baseUrl(c);
    }

    public static String voiceKey(Context c) {
        String k = Store.p(c).getString("local_voice_api_key", "").trim();
        return k.length() > 0 ? k : LocalBrain.apiKey(c);
    }

    public static boolean isMimo(Context c) {
        return VoiceProtocol.MIMO.equals(VoiceProtocol.resolve(c));
    }

    public static String asrModel(Context c) {
        String m = Store.p(c).getString("local_asr_model", "").trim();
        if (m.length() > 0 && !"whisper-1".equals(m)) return m;
        return isMimo(c) ? "mimo-v2.5-asr" : "whisper-1";
    }

    /** "voiceclone" only applies to MiMo; other protocols always use preset ids. */
    public static String ttsMode(Context c) {
        if (!VoiceProtocol.MIMO.equals(VoiceProtocol.resolve(c))) return "preset";
        String m = Store.p(c).getString("local_tts_mode", "").trim();
        return m.length() > 0 ? m : "voiceclone";
    }

    public static String ttsModel(Context c) {
        String m = Store.p(c).getString("local_tts_model", "").trim();
        if (m.length() > 0) return m;
        String proto = VoiceProtocol.resolve(c);
        if (VoiceProtocol.MIMO.equals(proto))
            return "voiceclone".equals(ttsMode(c))
                    ? "mimo-v2.5-tts-voiceclone" : "mimo-v2.5-tts";
        if (VoiceProtocol.BREEZE.equals(proto)) return "breeze-tts-2.5";
        if (VoiceProtocol.VOLC3.equals(proto)) return "doubao-seed-tts-3.0";
        if (VoiceProtocol.VOLC2.equals(proto)) return "seed-tts-2.0";
        return LocalBrain.model(c);
    }

    private static final String VOICE_IDS = "local_voice_ids";

    /** Global voice ids keyed by protocol, e.g. {"breeze":"voc_xxx","volc2":"zh_..."}. */
    public static JSONObject globalVoiceIds(Context c) {
        try { return new JSONObject(Store.p(c).getString(VOICE_IDS, "")); }
        catch (Exception e) { return new JSONObject(); }
    }

    public static void saveGlobalVoiceId(Context c, String proto, String id) {
        try {
            JSONObject o = globalVoiceIds(c);
            if (id == null || id.trim().length() == 0) o.remove(proto);
            else o.put(proto, id.trim());
            Store.p(c).edit().putString(VOICE_IDS, o.toString()).apply();
            PersonaCard.clearTtsCache(c);
        } catch (Exception ignored) {}
    }

    public static String globalVoiceId(Context c, String proto) {
        JSONObject o = globalVoiceIds(c);
        String v = o.optString(proto, "").trim();
        if (v.length() > 0) return v;
        // Legacy single voice slot is adopted only when it matches this protocol.
        String legacy = Store.p(c).getString("local_tts_voice", "").trim();
        if (legacy.length() > 0 && !"alloy".equals(legacy) && !"mimo_default".equals(legacy)
                && legacyBelongsTo(legacy, proto)) return legacy;
        return "";
    }

    private static boolean legacyBelongsTo(String v, String proto) {
        if (VoiceProtocol.BREEZE.equals(proto)) return v.startsWith("voc_");
        if (VoiceProtocol.VOLC3.equals(proto)) return v.contains("_v3_") || v.startsWith("multi_");
        if (VoiceProtocol.VOLC2.equals(proto)) return v.startsWith("zh_") && !v.contains("_v3_");
        if (VoiceProtocol.MIMO.equals(proto)) return v.startsWith("mimo_");
        return !v.startsWith("voc_") && !v.startsWith("zh_") && !v.startsWith("multi_");
    }

    public static String defaultVoiceFor(String proto) {
        if (VoiceProtocol.BREEZE.equals(proto)) return "";
        if (VoiceProtocol.VOLC3.equals(proto)) return "multi_female_tuanzi_v3_uranus_bigtts";
        if (VoiceProtocol.VOLC2.equals(proto)) return "zh_female_vv_uranus_bigtts";
        if (VoiceProtocol.MIMO.equals(proto)) return "mimo_default";
        return "alloy";
    }

    /** Global default voice id for the current protocol. */
    public static String ttsVoice(Context c) {
        return ttsVoice(c, "");
    }

    /** Effective voice id: role's id for this protocol -> global -> protocol default. */
    public static String ttsVoice(Context c, String who) {
        String proto = VoiceProtocol.resolve(c);
        String v = (who == null || who.length() == 0) ? "" : PersonaCard.voiceId(c, who, proto);
        if (v.length() == 0) v = globalVoiceId(c, proto);
        return v.length() > 0 ? v : defaultVoiceFor(proto);
    }

    /** Whether the current protocol actually consumes uploaded clone wav samples. */
    public static boolean isCloneAvailable(Context c) {
        return VoiceProtocol.MIMO.equals(VoiceProtocol.resolve(c))
                && ttsModel(c).toLowerCase(Locale.ROOT).contains("voiceclone");
    }

    /** Global uploaded clone sample (no bundled personal voice in commercial build). */
    public static File voiceSample(Context c) {
        return VoiceClone.sampleFile(c, "");
    }

    private static String endpoint(Context c, String path) {
        String b = voiceBase(c);
        return b.endsWith(path) ? b : b + path;
    }

    /** POST raw 3gp audio and return the recognised text. */
    public static String asr(Context c, byte[] raw) throws Exception {
        String proto = VoiceProtocol.resolve(c);
        if (VoiceProtocol.MIMO.equals(proto)) return mimoAsr(c, raw);
        if (VoiceProtocol.isVolc(proto)) return VolcVoice.asr(c, toWav16k(c, raw));
        String boundary = "----xlx" + UUID.randomUUID().toString().replace("-", "");
        String crlf = "\r\n";
        StringBuilder head = new StringBuilder();
        head.append("--").append(boundary).append(crlf);
        head.append("Content-Disposition: form-data; name=\"file\"; filename=\"voice.3gp\"").append(crlf);
        head.append("Content-Type: audio/3gpp").append(crlf).append(crlf);
        byte[] h1 = head.toString().getBytes(StandardCharsets.UTF_8);
        String tail = crlf + "--" + boundary + crlf
                + "Content-Disposition: form-data; name=\"model\"" + crlf + crlf
                + asrModel(c) + crlf
                + "--" + boundary + crlf
                + "Content-Disposition: form-data; name=\"language\"" + crlf + crlf
                + "zh" + crlf + "--" + boundary + "--" + crlf;
        byte[] h2 = tail.getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[h1.length + raw.length + h2.length];
        System.arraycopy(h1, 0, body, 0, h1.length);
        System.arraycopy(raw, 0, body, h1.length, raw.length);
        System.arraycopy(h2, 0, body, h1.length + raw.length, h2.length);

        HttpURLConnection conn = (HttpURLConnection) new URL(
                endpoint(c, "/audio/transcriptions")).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type",
                "multipart/form-data; boundary=" + boundary);
        conn.setFixedLengthStreamingMode(body.length);
        String key = voiceKey(c);
        if (key.length() > 0) conn.setRequestProperty("Authorization", "Bearer " + key);
        OutputStream os = conn.getOutputStream();
        os.write(body);
        os.close();
        int code = conn.getResponseCode();
        String resp = read(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
        conn.disconnect();
        if (code < 200 || code >= 300)
            throw new IllegalStateException("ASR 返回 " + code + "：" + resp.substring(0, Math.min(120, resp.length())));
        try {
            return new JSONObject(resp).optString("text", "").trim();
        } catch (Exception e) {
            return resp.trim();
        }
    }

    /** MiMo ASR: /chat/completions with a 16k mono wav data URL. */
    private static String mimoAsr(Context c, byte[] raw3gp) throws Exception {
        byte[] wav = toWav16k(c, raw3gp);
        String dataUrl = "data:audio/wav;base64," + Base64.getEncoder().encodeToString(wav);
        JSONObject payload = new JSONObject();
        payload.put("model", asrModel(c));
        payload.put("messages", new JSONArray().put(new JSONObject()
                .put("role", "user")
                .put("content", new JSONArray().put(new JSONObject()
                        .put("type", "input_audio")
                        .put("input_audio", new JSONObject().put("data", dataUrl))))));
        payload.put("max_completion_tokens", 1024);
        JSONObject resp = mimoChat(c, payload);
        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IllegalStateException("MiMo ASR 没有返回内容");
        return choices.getJSONObject(0).optJSONObject("message")
                .optString("content", "").trim();
    }

    /** POST text and return raw mp3/wav bytes. */
    public static byte[] tts(Context c, String text) throws Exception {
        return tts(c, text, "");
    }

    /** Synthesise with the current conversation role's mood baked into the delivery. */
    public static byte[] tts(Context c, String text, String convId) throws Exception {
        String who = (convId == null || convId.length() == 0)
                ? "role" : PersonaCard.whoFor(c, convId);
        String dir = moodDirection(c, who);
        LocalLog.write(c, "TTS", who, "mood=" + LocalData.moodGet(c, who).optString("mood", "calm")
                + " dir=" + dir + " :: " + text);
        String proto = VoiceProtocol.resolve(c);
        String voice = ttsVoice(c, who);
        if (VoiceProtocol.MIMO.equals(proto)) return mimoTts(c, text, dir, who);
        if (VoiceProtocol.BREEZE.equals(proto)) return BreezeVoice.tts(c, text, dir, voice);
        if (VoiceProtocol.isVolc(proto)) return VolcVoice.tts(c, text, dir, voice);
        JSONObject payload = new JSONObject();
        payload.put("model", ttsModel(c));
        payload.put("input", text);
        payload.put("voice", voice);
        payload.put("response_format", "mp3");
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = (HttpURLConnection) new URL(
                endpoint(c, "/audio/speech")).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setFixedLengthStreamingMode(body.length);
        String key = voiceKey(c);
        if (key.length() > 0) conn.setRequestProperty("Authorization", "Bearer " + key);
        OutputStream os = conn.getOutputStream();
        os.write(body);
        os.close();
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        if (code < 200 || code >= 300)
            throw new IllegalStateException("TTS 返回 " + code + "：" + read(is).substring(0, 120));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
        is.close();
        conn.disconnect();
        return out.toByteArray();
    }

    /** MiMo TTS: /chat/completions with text in an assistant message. */
    private static byte[] mimoTts(Context c, String text, String direction, String who) throws Exception {
        String model = ttsModel(c);
        JSONObject payload = new JSONObject();
        payload.put("model", model);
        payload.put("messages", new JSONArray()
                .put(new JSONObject().put("role", "user")
                        .put("content", direction))
                .put(new JSONObject().put("role", "assistant")
                        .put("content", text.substring(0, Math.min(text.length(), 2000)))));
        JSONObject audio = new JSONObject().put("format", "wav");
        if (model.contains("voiceclone")) {
            File sample = VoiceClone.sampleFile(c, who);
            if (sample != null && sample.length() > 0) {
                audio.put("voice", VoiceClone.dataUrl(sample));
            } else {
                // No uploaded sample yet: degrade to the preset voice so playback works.
                payload.put("model", "mimo-v2.5-tts");
                audio.put("voice", ttsVoice(c, who));
            }
        } else if (!model.contains("voicedesign")) {
            audio.put("voice", ttsVoice(c, who));
        }
        payload.put("audio", audio);
        JSONObject resp = mimoChat(c, payload);
        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IllegalStateException("MiMo TTS 没有返回内容");
        String b64 = choices.getJSONObject(0).optJSONObject("message")
                .optJSONObject("audio").optString("data", "");
        if (b64.length() == 0) throw new IllegalStateException("MiMo TTS 返回了空音频");
        return Base64.getDecoder().decode(b64);
    }

    /**
     * Map the role's current mood to a delivery direction for TTS.
     * MiMo reads the first user message as speaking style, so this actually
     * changes pace / pitch / softness rather than just the words spoken.
     */
    public static String moodDirection(Context c, String who) {
        JSONObject m = new JSONObject();
        try { m = LocalData.moodGet(c, who == null ? "role" : who); }
        catch (Exception ignored) {}
        String mood = m.optString("label", "");
        if (mood.length() == 0) mood = m.optString("mood", "calm");
        String s = mood == null ? "" : mood.toLowerCase(Locale.CHINA);
        String tail = "用自然温柔的中文说，像平时贴着耳边聊天，不要播音腔，不要夸张表演。";
        String moodPart;
        if (s.contains("sleepy") || s.contains("困") || s.contains("睡") || s.contains("倦")) {
            moodPart = "她现在有点困、懒懒的：语速放慢，声音软一点带点鼻音，"
                    + "像撑着眼皮轻轻回话，尾音拖一点。";
        } else if (s.contains("happy") || s.contains("开心") || s.contains("高兴")
                || s.contains("雀跃") || s.contains("兴奋") || s.contains("甜")) {
            moodPart = "她现在心情轻快：语速稍快一点，尾音轻轻上扬，"
                    + "带一点藏不住的笑意，语气软而明亮。";
        } else if (s.contains("sad") || s.contains("委屈") || s.contains("难过")
                || s.contains("低落") || s.contains("失落") || s.contains("hurt")) {
            moodPart = "她现在有点委屈、心里软软地难受：语速放慢，声音轻轻压低，"
                    + "带一点点鼻音，别用哭腔，像忍着点情绪小声说。";
        } else if (s.contains("angry") || s.contains("生气") || s.contains("傲娇")
                || s.contains("嘴硬") || s.contains("闹") || s.contains("烦")) {
            moodPart = "她现在有点小别扭、嘴硬傲娇：语速略快，尾音硬一点，"
                    + "语气带点不服气，但不要太凶，藏着舍不得。";
        } else if (s.contains("shy") || s.contains("害羞") || s.contains("暧昧")
                || s.contains("亲密") || s.contains("暖") || s.contains("黏")) {
            moodPart = "她现在贴得近、有点不好意思：声音放轻放软，慢半拍，"
                    + "像凑到耳边小声说，气息柔一点。";
        } else if (s.contains("calm") || s.contains("平静") || s.contains("安静")) {
            moodPart = "她现在很平静：语气平稳柔和，轻轻地、慢慢地说，不急不躁。";
        } else {
            moodPart = "她此刻的心情是「" + mood + "」，按这份心情自然调整语速、轻重和温度，";
        }
        // Per-character base timbre configured in the persona card, blended
        // with the live mood so each role sounds distinct even in the same mood.
        String voice = "";
        try {
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card != null && (who == null ? "role" : who).equals(card.optString("who", ""))) {
                    voice = card.optString("voice_prompt", "").trim();
                    break;
                }
            }
        } catch (Exception ignored) {}
        StringBuilder out = new StringBuilder();
        if (voice.length() > 0) out.append("她的基础音色：").append(voice).append("。");
        out.append(moodPart).append(tail);
        return out.toString();
    }

    private static JSONObject mimoChat(Context c, JSONObject payload) throws Exception {
        String url = endpoint(c, "/chat/completions");
        String kk = voiceKey(c);
        JSONObject audio = payload.optJSONObject("audio");
        String voice = audio == null ? "" : audio.optString("voice", "");
        String voiceBrief = voice.startsWith("data:")
                ? "data-url(" + voice.length() + " chars)" : voice;
        LocalLog.record(c, "VOICE/API", "POST " + url
                + " model=" + payload.optString("model")
                + " keyPrefix=" + kk.substring(0, Math.min(6, kk.length()))
                + " format=" + (audio == null ? "" : audio.optString("format", ""))
                + " voice=" + voiceBrief);
        int[] backoff = { 2, 5 };
        for (int attempt = 0; attempt <= backoff.length; attempt++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(45000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            String key = voiceKey(c);
            if (key.length() > 0) conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setDoOutput(true);
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.close();
            int code = conn.getResponseCode();
            String resp = read(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            String retryAfter = conn.getHeaderField("Retry-After");
            conn.disconnect();
            LocalLog.record(c, "VOICE/API", "model=" + payload.optString("model")
                    + " http=" + code + " len=" + resp.length()
                    + (retryAfter == null ? "" : " retry-after=" + retryAfter)
                    + (code >= 300 ? " body=" + resp.substring(0, Math.min(1000, resp.length())) : ""));
            if (code == 429 && attempt < backoff.length) {
                long wait = backoff[attempt] * 1000L;
                try { wait = Math.max(1000L, Long.parseLong(retryAfter.trim()) * 1000L); }
                catch (Exception ignored) {}
                Thread.sleep(Math.min(wait, 15000L));
                continue;
            }
            if (code == 429)
                throw new IllegalStateException("MiMo 官方限流（429），请稍后再试");
            if (code < 200 || code >= 300)
                throw new IllegalStateException("MiMo 返回 " + code + "：" + resp.substring(0, Math.min(600, resp.length())));
            return new JSONObject(resp);
        }
        throw new IllegalStateException("MiMo 官方限流（429），请稍后再试");
    }

    /** Decode the app's 3gp/AMR-NB recording into a 16kHz mono 16-bit WAV. */
    private static byte[] toWav16k(Context c, byte[] raw3gp) throws Exception {
        File tmp = new File(c.getCacheDir(), "asr_" + System.currentTimeMillis() + ".3gp");
        FileOutputStream fo = new FileOutputStream(tmp);
        fo.write(raw3gp);
        fo.close();
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(tmp.getAbsolutePath());
            int track = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; break; }
            }
            if (track < 0) throw new IllegalStateException("录音里没有音轨");
            ex.selectTrack(track);
            MediaFormat fmt = ex.getTrackFormat(track);
            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 8000;
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
            ByteBuffer[] ins = codec.getInputBuffers();
            ByteBuffer[] outs = codec.getOutputBuffers();
            ByteArrayOutputStream pcm = new ByteArrayOutputStream();
            boolean eof = false;
            long wait = 10000L;
            while (!eof) {
                for (int i = 0; i < ins.length && !eof; i++) {
                    int idx = codec.dequeueInputBuffer(wait);
                    if (idx < 0) continue;
                    ByteBuffer buf = ins[idx];
                    buf.clear();
                    int sz = ex.readSampleData(buf, 0);
                    if (sz < 0) {
                        codec.queueInputBuffer(idx, 0, 0, 0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        eof = true;
                    } else {
                        codec.queueInputBuffer(idx, 0, sz, ex.getSampleTime(), 0);
                        ex.advance();
                    }
                }
                MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                int idx;
                while ((idx = codec.dequeueOutputBuffer(bi, wait)) >= 0) {
                    if (bi.size > 0) {
                        byte[] chunk = new byte[bi.size];
                        outs[idx].position(bi.offset);
                        outs[idx].get(chunk);
                        pcm.write(chunk);
                    }
                    codec.releaseOutputBuffer(idx, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) eof = true;
                }
            }
            byte[] samples = pcm.toByteArray();
            if (samples.length == 0) throw new IllegalStateException("解码音频为空");
            byte[] out = rate == 16000 ? samples : resampleTo16k(samples, rate);
            ByteArrayOutputStream wav = new ByteArrayOutputStream(44 + out.length);
            wav.write(wavHeader(out.length));
            wav.write(out);
            return wav.toByteArray();
        } finally {
            if (codec != null) {
                try { codec.stop(); codec.release(); } catch (Exception ignored) {}
            }
            ex.release();
            tmp.delete();
        }
    }

    private static byte[] resampleTo16k(byte[] pcm, int fromRate) {
        int inSamples = pcm.length / 2;
        int outSamples = (int) ((long) inSamples * 16000 / fromRate);
        byte[] out = new byte[outSamples * 2];
        for (int i = 0; i < outSamples; i++) {
            double pos = (double) i * fromRate / 16000.0;
            int a = (int) Math.floor(pos);
            int b = Math.min(a + 1, inSamples - 1);
            double frac = pos - a;
            int va = (short) (((pcm[a * 2 + 1] & 0xff) << 8) | (pcm[a * 2] & 0xff));
            int vb = (short) (((pcm[b * 2 + 1] & 0xff) << 8) | (pcm[b * 2] & 0xff));
            int v = (int) (va + (vb - va) * frac);
            out[i * 2] = (byte) (v & 0xff);
            out[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
        }
        return out;
    }

    private static byte[] wavHeader(int pcmLen) {
        byte[] h = new byte[44];
        put(h, 0, "RIFF");
        put32(h, 4, 36 + pcmLen);
        put(h, 8, "WAVE");
        put(h, 12, "fmt ");
        put32(h, 16, 16);
        put16(h, 20, 1);      // PCM
        put16(h, 22, 1);      // mono
        put32(h, 24, 16000);
        put32(h, 28, 32000);  // 16000 * 2
        put16(h, 32, 2);      // block align
        put16(h, 34, 16);     // bits
        put(h, 36, "data");
        put32(h, 40, pcmLen);
        return h;
    }

    private static void put(byte[] b, int o, String s) {
        for (int i = 0; i < 4; i++) b[o + i] = (byte) s.charAt(i);
    }

    private static void put16(byte[] b, int o, int v) {
        b[o] = (byte) (v & 0xff); b[o + 1] = (byte) ((v >> 8) & 0xff);
    }

    private static void put32(byte[] b, int o, int v) {
        for (int i = 0; i < 4; i++) b[o + i] = (byte) ((v >> (8 * i)) & 0xff);
    }

    private static byte[] readBytes(File f) throws Exception {
        FileInputStream fi = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = fi.read(buf)) > 0) out.write(buf, 0, n);
        fi.close();
        return out.toByteArray();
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
