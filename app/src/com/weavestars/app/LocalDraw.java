package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Image and video generation for the phone-local brain.
 *
 * Protocol-agnostic by design: commercial users bring their own endpoints,
 * including small relays, subscription gateways, and local model servers.
 * The endpoint the user enters is always tried verbatim first; only if it
 * cannot produce media do we probe a small set of common request shapes.
 * Responses are scanned recursively for inline base64 or image/video links,
 * so provider-specific JSON layouts need no per-vendor code.
 *
 * Each plugin carries its own endpoint, API key and model name, falling back
 * to the main chat API when left blank. Subscription keys are sent verbatim
 * as Bearer tokens (Google endpoints also get x-goog-api-key), with no sk-
 * prefix requirement. Videos are produced asynchronously and delivered back
 * into the conversation as a playable [VIDEO] bubble.
 */
public final class LocalDraw {

    private static final int CONNECT_MS = 10000;
    private static final int READ_MS = 120000;
    private static final int DOWNLOAD_READ_MS = 300000;
    private static final int MAX_IMAGE_ATTEMPTS = 14;
    private static final int MAX_VIDEO_SUBMITS = 10;
    private static final int MAX_POLLS = 240;
    private static final long POLL_MS = 4000L;

    private static final Pattern URL_IN_TEXT =
            Pattern.compile("https?://[^\\s\"'\\)\\]<>]+");
    private static final Pattern DATA_URI_IN_TEXT =
            Pattern.compile("data:image/[A-Za-z0-9.+-]+;base64,([A-Za-z0-9+/=\\s]+)");

    private LocalDraw() {}

    /** {baseUrl, apiKey, model} for "image_gen" or "video_gen". */
    public static String[] config(Context c, String section) {
        JSONObject sec = "video_gen".equals(section)
                ? LocalPlugins.videoGen(c) : LocalPlugins.imageGen(c);
        String base = sec.optString("baseUrl", "").trim();
        String key = sec.optString("apiKey", "").trim();
        String model = sec.optString("model", "").trim();
        if (base.length() == 0) base = LocalBrain.baseUrl(c);
        if (key.length() == 0) key = LocalBrain.apiKey(c);
        if (model.length() == 0) model = LocalBrain.model(c);
        return new String[] { base, key, model };
    }

    // ------------------------------------------------------------ HTTP core

    private static final class Resp {
        final int code;
        final String text;
        final byte[] raw;
        final String type;

        Resp(int code, String text, byte[] raw, String type) {
            this.code = code;
            this.text = text;
            this.raw = raw;
            this.type = type == null ? "" : type.toLowerCase(Locale.US);
        }

        boolean ok() { return code >= 200 && code < 300; }
    }

    private static Resp call(String method, String url, String key,
                             JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(CONNECT_MS);
        conn.setReadTimeout(READ_MS);
        conn.setRequestProperty("Accept", "application/json, image/*, */*");
        if (key.length() > 0) {
            conn.setRequestProperty("Authorization", "Bearer " + key);
            if (url.toLowerCase(Locale.US).contains("generativelanguage.googleapis.com"))
                conn.setRequestProperty("x-goog-api-key", key);
        }
        if (body != null) {
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setDoOutput(true);
        }
        try {
            if (body != null) {
                OutputStream os = conn.getOutputStream();
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                os.close();
            }
            int code = conn.getResponseCode();
            byte[] raw = readBytes(code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream());
            return new Resp(code, new String(raw, StandardCharsets.UTF_8), raw,
                    conn.getContentType());
        } finally {
            try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    private static Resp post(String url, String key, JSONObject body) throws Exception {
        return call("POST", url, key, body);
    }

    private static Resp get(String url, String key) throws Exception {
        return call("GET", url, key, null);
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        if (in == null) return new byte[0];
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        try {
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
        return bos.toByteArray();
    }

    /** Download media; signed CDN links often reject Authorization, so try
     *  without it first and only resend with Bearer when refused. */
    private static byte[] download(String url, String key) throws Exception {
        if (url.startsWith("data:")) {
            int comma = url.indexOf(',');
            if (comma < 0) throw new IllegalStateException("内嵌数据格式不对");
            return Base64.decode(url.substring(comma + 1).trim(), Base64.DEFAULT);
        }
        try {
            return fetchUrl(url, "");
        } catch (IllegalStateException e) {
            if (key.length() == 0 || !isAuthError(e)) throw e;
            return fetchUrl(url, key);
        }
    }

    private static byte[] fetchUrl(String url, String key) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(CONNECT_MS);
        conn.setReadTimeout(DOWNLOAD_READ_MS);
        if (key.length() > 0) conn.setRequestProperty("Authorization", "Bearer " + key);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300)
                throw new IllegalStateException("下载素材返回 " + code);
            return readBytes(conn.getInputStream());
        } finally {
            try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    private static boolean isAuthError(Exception e) {
        String s = e.getMessage();
        return s != null && (s.contains("401") || s.contains("403"));
    }

    private static boolean isMissingModel(String text) {
        if (text == null) return false;
        String low = text.toLowerCase(Locale.US);
        return low.contains("model does not exist") || low.contains("model not found")
                || low.contains("invalid model") || low.contains("unknown model")
                || low.contains("模型不存在") || low.contains("模型名不存在");
    }

    private static String name(String prefix, byte[] data) {
        String ext = ".png";
        if (data.length > 3 && data[0] == (byte) 0xFF && data[1] == (byte) 0xD8)
            ext = ".jpg";
        else if (data.length > 11 && data[0] == 'R' && data[1] == 'I'
                && data[2] == 'F' && data[8] == 'W' && data[9] == 'E'
                && data[10] == 'B' && data[11] == 'P') ext = ".webp";
        else if (data.length > 3 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F')
            ext = ".gif";
        return prefix + Long.toHexString(System.currentTimeMillis()) + "_"
                + Integer.toHexString((int) (Math.random() * 0xffff)) + ext;
    }

    private static File writeGenerated(Context c, String fileName, byte[] data)
            throws Exception {
        File out = ChatMedia.generated(c, fileName);
        if (out == null) throw new IllegalStateException("文件名不合法");
        FileOutputStream fo = new FileOutputStream(out);
        try { fo.write(data); } finally { fo.close(); }
        return out;
    }

    private static boolean isImageBytes(byte[] b) {
        if (b == null || b.length < 12) return false;
        if (b[0] == (byte) 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return true;
        if (b[0] == (byte) 0xFF && b[1] == (byte) 0xD8 && b[2] == (byte) 0xFF) return true;
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F' && b[3] == '8') return true;
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return true;
        return b[0] == 'B' && b[1] == 'M';
    }

    // ------------------------------------------------- endpoint probe helpers

    /** Clean path prefixes derived from the user's endpoint, never rewriting
     *  the original URL itself. Query string is carried separately. */
    private static List<String> prefixes(String rawUrl) {
        String u = rawUrl.trim();
        int q = u.indexOf('?');
        String path = q >= 0 ? u.substring(0, q) : u;
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        List<String> out = new ArrayList<String>();
        out.add(path);
        int scheme = path.indexOf("://");
        if (scheme < 0) return out;
        int hostEnd = path.indexOf('/', scheme + 3);
        if (hostEnd < 0) return out;
        String p = path;
        for (int i = 0; i < 3; i++) {
            int cut = p.lastIndexOf('/');
            if (cut <= hostEnd) break;
            p = p.substring(0, cut);
            out.add(p);
        }
        return out;
    }

    private static String queryOf(String rawUrl) {
        int q = rawUrl.indexOf('?');
        return q >= 0 ? rawUrl.substring(q) : "";
    }

    private static boolean looksLikeBase(String rawUrl) {
        String p = rawUrl.trim();
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        String low = p.toLowerCase(Locale.US);
        String[] bases = { "/v1", "/v1beta", "/v1beta1", "/v2", "/v3",
                "/api/v1", "/api/v3", "/beta" };
        for (String b : bases) if (low.endsWith(b)) return true;
        int scheme = low.indexOf("://");
        return scheme >= 0 && low.indexOf('/', scheme + 3) < 0;
    }

    private static JSONObject imagesBody(String model, String prompt, int level)
            throws Exception {
        JSONObject b = new JSONObject().put("prompt", prompt);
        if (model.length() > 0) b.put("model", model);
        // level 0: model + prompt only (most compatible with strict relays)
        // level 1: + n / size (OpenAI style)
        // level 2: + n / image_size (SiliconFlow and similar relays)
        // level 3: + response_format (b64_json)
        if (level >= 1) b.put("n", 1);
        if (level == 1 || level >= 3) b.put("size", "1024x1024");
        if (level == 2) b.put("image_size", "1024x1024");
        if (level >= 3) b.put("response_format", "b64_json");
        return b;
    }

    private static JSONObject messagesBody(String model, String prompt, boolean taskType)
            throws Exception {
        JSONObject b = new JSONObject().put("messages", new JSONArray()
                .put(new JSONObject().put("role", "user").put("content", prompt)));
        if (model.length() > 0) b.put("model", model);
        if (taskType) {
            b.put("task_type", "text2image");
            b.put("generation_mode", "single_realistic");
        }
        return b;
    }

    private static JSONObject geminiBody(String prompt) throws Exception {
        return new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject()
                        .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                .put("generationConfig", new JSONObject().put("responseModalities",
                        new JSONArray().put("TEXT").put("IMAGE")));
    }

    private static final class Attempt {
        final String url;
        final JSONObject body;
        Attempt(String url, JSONObject body) {
            this.url = url;
            this.body = body;
        }
    }

    private static void addAttempt(List<Attempt> out, Set<String> seen,
                                   String url, JSONObject body) {
        String sig = url + "|" + (body == null ? "" : body.toString());
        if (seen.add(sig)) out.add(new Attempt(url, body));
    }

    private static List<Attempt> cap(List<Attempt> in, int max) {
        return in.size() <= max ? in : new ArrayList<Attempt>(in.subList(0, max));
    }

    private static List<Attempt> buildImageAttempts(String rawUrl, String model,
                                                    String prompt) throws Exception {
        List<String> pre = prefixes(rawUrl);
        String q = queryOf(rawUrl);
        List<Attempt> out = new ArrayList<Attempt>();
        Set<String> seen = new HashSet<String>();
        JSONObject ibMin = imagesBody(model, prompt, 0);
        JSONObject ibPlain = imagesBody(model, prompt, 1);
        JSONObject ibSize = imagesBody(model, prompt, 2);
        JSONObject ibFull = imagesBody(model, prompt, 3);
        JSONObject cb = messagesBody(model, prompt, false);
        JSONObject ct = messagesBody(model, prompt, true);
        JSONObject gb = geminiBody(prompt);

        if (looksLikeBase(rawUrl)) {
            // A base address such as /v1: derive the normal generation paths first.
            for (int i = 0; i < pre.size() && i < 3; i++) {
                String p = pre.get(i);
                addAttempt(out, seen, p + "/images/generations" + q, ibMin);
                addAttempt(out, seen, p + "/images/generations" + q, ibPlain);
                addAttempt(out, seen, p + "/images/generations" + q, ibSize);
                addAttempt(out, seen, p + "/images/generations" + q, ibFull);
                addAttempt(out, seen, p + "/chat/completions" + q, cb);
                addAttempt(out, seen, p + "/chat/completions" + q, ct);
                if (model.length() > 0)
                    addAttempt(out, seen, p + "/models/" + model + ":generateContent" + q, gb);
            }
            addAttempt(out, seen, rawUrl, cb);
            addAttempt(out, seen, rawUrl, ibMin);
        } else {
            // A complete relay endpoint: send to it verbatim with several body
            // shapes, starting from the strictest minimal form so relays that
            // reject extra fields (e.g. response_format / size) still succeed.
            addAttempt(out, seen, rawUrl, ibMin);
            addAttempt(out, seen, rawUrl, ibSize);
            addAttempt(out, seen, rawUrl, ibPlain);
            addAttempt(out, seen, rawUrl, ibFull);
            addAttempt(out, seen, rawUrl, cb);
            addAttempt(out, seen, rawUrl, ct);
            addAttempt(out, seen, rawUrl, gb);
            for (int i = 1; i < pre.size() && i < 3; i++) {
                String p = pre.get(i);
                addAttempt(out, seen, p + "/images/generations" + q, ibMin);
                addAttempt(out, seen, p + "/chat/completions" + q, cb);
            }
        }
        return cap(out, MAX_IMAGE_ATTEMPTS);
    }

    // --------------------------------------------------------- image output

    /** Synchronously generate one picture; returns the stored file name. */
    public static String image(Context c, String prompt) throws Exception {
        String[] cfg = config(c, "image_gen");
        String rawUrl = cfg[0], key = cfg[1], model = cfg[2];
        if (rawUrl.length() == 0 || model.length() == 0)
            throw new IllegalStateException("请先在「模型接口」配置主接口，或在「图片生成插件」里单独填写");
        LocalLog.record(c, "DRAW/IMAGE", "model=" + model + " prompt=" + prompt);
        byte[] bytes = probeImage(rawUrl, key, model, prompt);
        if (bytes == null || bytes.length == 0)
            throw new IllegalStateException("模型没有返回图片内容，换一个生图模型试试");
        String fileName = name("gen_", bytes);
        writeGenerated(c, fileName, bytes);
        LocalLog.record(c, "DRAW/IMAGE", "saved " + fileName + " bytes=" + bytes.length);
        return fileName;
    }

    /** Generate in the background and deliver the picture as its own bubble,
     *  so slow models never stall the chat turn or trigger a timeout toast. */
    public static void imageAsync(final Context c, final String convId,
                                  final String prompt) {
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String fileName = image(app, prompt);
                    String token = "[IMAGE]" + fileName;
                    Store.appendMessage(app, convId, false, token, "", null);
                    Store.touchConversation(app, convId, "[图片]");
                    boolean bg = !ChatBus.isForeground(convId);
                    if (bg) {
                        Store.markUnread(app, convId, 1);
                        Notifier.reply(app, convId, "角色", "[图片]", Store.unread(app, convId));
                    } else {
                        Notifier.reply(app, convId, "角色", "[图片]");
                    }
                    ChatBus.inboxLanded(convId);
                } catch (Exception e) {
                    LocalLog.error(app, "DRAW/IMAGE", e);
                    try {
                        Store.appendMessage(app, convId, false,
                                friendly(e), "", null);
                        ChatBus.inboxLanded(convId);
                    } catch (Exception ignored) {}
                }
            }
        }, "xlx-image-gen").start();
    }

    /** Plain-language, actionable error text for non-technical users. */
    private static String friendly(Exception e) {
        String raw = e.getMessage() == null ? "" : e.getMessage();
        String low = raw.toLowerCase(Locale.US);
        if (low.contains("模型名不存在") || low.contains("model does not exist")
                || low.contains("model not found") || low.contains("invalid model")
                || low.contains("unknown model") || low.contains("模型不存在")) {
            return "图片没画出来：模型名不对。\n"
                    + "要去平台的「模型广场」复制完整模型 ID（带「组织/」前缀），"
                    + "例如 OpenMOSS-Team/MOSS-Image 或 Qwen/Qwen-Image，"
                    + "不能直接填 MOSS-Image。\n在「设置 → 插件 → 图片生成插件」里改好模型名再试。";
        }
        if (isAuthError(e) || low.contains("鉴权失败") || low.contains("authentication")
                || low.contains("invalid api key") || low.contains("unauthorized")) {
            return "图片没画出来：API Key 没通过验证。\n"
                    + "请检查「图片生成插件」里的 Key 是否复制完整、有没有开通生图模型，"
                    + "或者直接选预设重新填一遍。";
        }
        if (low.contains("429") || low.contains("quota") || low.contains("insufficient")
                || low.contains("余额")) {
            return "图片没画出来：额度不足或请求太频繁。\n"
                    + "去平台看看余额，或过几分钟再让角色画一次。";
        }
        if (low.contains("timeout") || low.contains("timed out") || low.contains("超时")) {
            return "图片没画出来：这次等太久了，可能是模型排队或网络慢。\n"
                    + "可以直接再试一次，或换一个出图更快的模型。";
        }
        if (low.contains("没有返回图片") || low.contains("没有找到图片")) {
            return "图片没画出来：这个模型没有返回图片。\n"
                    + "请确认填的是「生图模型」的完整 ID（例如 OpenMOSS-Team/MOSS-Image），"
                    + "别填成平时聊天的文字模型。";
        }
        return "图片没画出来：" + snippet(raw)
                + "\n可以在「设置 → 插件 → 图片生成插件」里检查地址、Key 和模型名。";
    }

    private static String friendlyVideo(Exception e) {
        String raw = e.getMessage() == null ? "" : e.getMessage();
        String low = raw.toLowerCase(Locale.US);
        if (low.contains("超时") || low.contains("timeout") || low.contains("timed out")) {
            return "视频没做出来：这次等太久了（视频生成本来就要几分钟）。\n"
                    + "可以直接再让角色做一次，或在「设置 → 插件 → 视频生成插件」里"
                    + "换一个更快的模型；做好后会自动发到对话里，不用一直盯着。";
        }
        return friendly(e)
                .replace("图片没画出来", "视频没做出来")
                .replace("图片生成插件", "视频生成插件")
                .replace("生图模型", "生视频模型")
                .replace("出图更快", "出视频更快")
                .replace("让角色画一次", "让角色再做一次");
    }

    private static byte[] probeImage(String rawUrl, String key, String model,
                                     String prompt) throws Exception {
        List<Attempt> attempts = buildImageAttempts(rawUrl, model, prompt);
        List<String> errors = new ArrayList<String>();
        for (Attempt a : attempts) {
            try {
                Resp r = post(a.url, key, a.body);
                if (!r.ok()) {
                    errors.add(r.code + " " + snippet(r.text));
                    if (r.code == 401 || r.code == 403)
                        throw new IllegalStateException("鉴权失败（" + r.code + "）：请检查 API Key / 订阅 Key");
                    if (isMissingModel(r.text))
                        throw new IllegalStateException("模型名不存在：" + snippet(r.text));
                    continue;
                }
                byte[] img = extractImage(r, key);
                if (img != null) return img;
                errors.add("响应里没有图片：" + snippet(r.text));
            } catch (IllegalStateException e) {
                if (isAuthError(e) || (e.getMessage() != null
                        && e.getMessage().startsWith("模型名不存在"))) throw e;
                errors.add(e.getMessage());
            } catch (Exception e) {
                errors.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        }
        throw new IllegalStateException("生图没成功：" + firstError(errors));
    }

    private static final class Cand {
        final int prio;
        final String value;
        Cand(int prio, String value) {
            this.prio = prio;
            this.value = value;
        }
    }

    /** Recursive, layout-agnostic image finder. */
    private static byte[] extractImage(Resp r, String key) throws Exception {
        if (isImageBytes(r.raw)) return r.raw;
        String text = r.text == null ? "" : r.text;
        if (text.trim().length() == 0) return null;
        List<Cand> cands = new ArrayList<Cand>();
        try {
            collectImages(new JSONObject(text), "", cands, 0);
        } catch (Exception ignored) {
            // Non-JSON response: still look for inline image data or links.
        }
        scanTextForImages(text, "", cands);
        if (cands.isEmpty()) return null;
        Collections.sort(cands, new Comparator<Cand>() {
            @Override public int compare(Cand a, Cand b) { return a.prio - b.prio; }
        });
        Exception last = null;
        int tried = 0;
        for (Cand cd : cands) {
            if (tried >= 12) break;
            try {
                byte[] b = download(cd.value, key);
                if (isImageBytes(b)) return b;
            } catch (Exception e) {
                last = e;
            }
            tried++;
        }
        return null;
    }

    private static void collectImages(Object o, String field,
                                      List<Cand> out, int depth) {
        if (o == null || depth > 12 || out.size() > 40) return;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            JSONArray names = j.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String k = names.optString(i);
                collectImages(j.opt(k), k.toLowerCase(Locale.US), out, depth + 1);
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++)
                collectImages(a.opt(i), field, out, depth + 1);
        } else if (o instanceof String) {
            scanTextForImages((String) o, field, out);
        }
    }

    private static void scanTextForImages(String text, String field, List<Cand> out) {
        if (text == null || out.size() > 40) return;
        String f = field == null ? "" : field.toLowerCase(Locale.US);
        Matcher d = DATA_URI_IN_TEXT.matcher(text);
        while (d.find()) {
            out.add(new Cand(0, "data:image/png;base64," + d.group(1).trim()));
        }
        Matcher u = URL_IN_TEXT.matcher(text);
        while (u.find()) {
            String url = u.group();
            String low = url.toLowerCase(Locale.US);
            int prio = 2;
            if (low.matches(".*\\.(png|jpe?g|webp|gif|bmp)(\\?.*)?$")
                    || low.contains("image") || low.contains("/view?")
                    || f.contains("image") || f.contains("url")
                    || f.contains("output") || f.contains("result"))
                prio = 1;
            out.add(new Cand(prio, url));
        }
        String s = text.trim();
        if (s.length() > 64 && !s.startsWith("http")
                && (f.contains("b64") || f.contains("base64")
                    || f.contains("image") || f.contains("data"))) {
            out.add(new Cand(1, "data:image/png;base64," + s));
        }
    }

    // --------------------------------------------------------- video output

    /** Submit a video job and poll in the background. Result lands in the chat. */
    public static void videoAsync(final Context c, final String convId,
                                  final String prompt) {
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String[] cfg = config(app, "video_gen");
                    String rawUrl = cfg[0], key = cfg[1], model = cfg[2];
                    if (rawUrl.length() == 0 || model.length() == 0)
                        throw new IllegalStateException("请先在「视频生成插件」或「模型接口」填写接口与模型");
                    LocalLog.record(app, "DRAW/VIDEO", "model=" + model + " prompt=" + prompt);
                    String url = submitVideo(rawUrl, key, model, prompt);
                    if (url == null) throw new IllegalStateException("视频任务没有返回下载地址");
                    byte[] mp4 = download(url, key);
                    if (mp4 == null || mp4.length < 1024)
                        throw new IllegalStateException("视频下载不完整");
                    String stem = "vid_" + Long.toHexString(System.currentTimeMillis())
                            + "_" + Integer.toHexString((int) (Math.random() * 0xffff));
                    String mp4Name = stem + ".mp4";
                    writeGenerated(app, mp4Name, mp4);
                    String coverName = "";
                    try {
                        coverName = stem + ".jpg";
                        byte[] cover = coverFrame(new File(ChatMedia.generatedDir(app), mp4Name));
                        if (cover != null) writeGenerated(app, coverName, cover);
                        else coverName = "";
                    } catch (Exception ignored) {
                        coverName = "";
                    }
                    String token = ChatMedia.VIDEO + mp4Name + "|" + coverName;
                    Store.appendMessage(app, convId, false, token, "", null);
                    Store.touchConversation(app, convId, "[视频]");
                    boolean bg = !ChatBus.isForeground(convId);
                    if (bg) {
                        Store.markUnread(app, convId, 1);
                        Notifier.reply(app, convId, "角色", "[视频]", Store.unread(app, convId));
                    } else {
                        Notifier.reply(app, convId, "角色", "[视频]");
                    }
                    ChatBus.inboxLanded(convId);
                    LocalLog.record(app, "DRAW/VIDEO", "saved " + token
                            + " bytes=" + mp4.length);
                } catch (Exception e) {
                    LocalLog.error(app, "DRAW/VIDEO", e);
                    try {
                        Store.appendMessage(app, convId, false,
                                friendlyVideo(e), "", null);
                        ChatBus.inboxLanded(convId);
                    } catch (Exception ignored) {}
                }
            }
        }, "xlx-video-gen").start();
    }

    /** Try the verbatim endpoint first, then common video submit paths. */
    private static String submitVideo(String rawUrl, String key, String model,
                                      String prompt) throws Exception {
        JSONObject body = new JSONObject().put("prompt", prompt);
        if (model.length() > 0) body.put("model", model);
        List<String> pre = prefixes(rawUrl);
        String q = queryOf(rawUrl);
        List<String> urls = new ArrayList<String>();
        urls.add(rawUrl);
        String[] paths = { "/videos/generations", "/video_generation", "/videos",
                "/video/generations", "/generation" };
        for (int i = 0; i < pre.size() && i < 3; i++) {
            for (String path : paths) urls.add(pre.get(i) + path + q);
        }
        Set<String> seen = new HashSet<String>();
        List<String> errors = new ArrayList<String>();
        int tried = 0;
        for (String u : urls) {
            if (!seen.add(u)) continue;
            if (++tried > MAX_VIDEO_SUBMITS) break;
            try {
                Resp r = post(u, key, body);
                if (!r.ok()) {
                    errors.add(r.code + " " + snippet(r.text));
                    if (r.code == 401 || r.code == 403)
                        throw new IllegalStateException("鉴权失败（" + r.code + "）：请检查 API Key / 订阅 Key");
                    continue;
                }
                JSONObject root = new JSONObject(r.text);
                String direct = findVideoUrl(root, "", 0);
                if (direct != null) return direct;
                String taskId = findTaskId(root, 0);
                if (taskId != null && taskId.length() > 0)
                    return pollVideo(pre, q, key, taskId);
                errors.add("提交响应里没有任务号：" + snippet(r.text));
            } catch (IllegalStateException e) {
                if (isAuthError(e)) throw e;
                errors.add(e.getMessage());
            } catch (Exception e) {
                errors.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
        }
        throw new IllegalStateException("视频提交失败：" + firstError(errors));
    }

    private static String pollVideo(List<String> pre, String q, String key,
                                    String taskId) throws Exception {
        List<String> pollUrls = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < pre.size() && i < 3; i++) {
            String p = pre.get(i);
            addUrl(pollUrls, seen, p + "/query/video_generation?task_id=" + taskId + q);
            addUrl(pollUrls, seen, p + "/videos/generations/" + taskId + q);
            addUrl(pollUrls, seen, p + "/videos/" + taskId + q);
            addUrl(pollUrls, seen, p + "/video/generations/" + taskId + q);
            addUrl(pollUrls, seen, p + "/tasks/" + taskId + q);
            addUrl(pollUrls, seen, p + "?task_id=" + taskId
                    + (q.length() > 0 ? "&" + q.substring(1) : ""));
        }
        String lastErr = "";
        for (int i = 0; i < MAX_POLLS; i++) {
            Thread.sleep(POLL_MS);
            boolean succeeded = false;
            for (String u : pollUrls) {
                try {
                    Resp r = get(u, key);
                    if (!r.ok()) { lastErr = r.code + " " + snippet(r.text); continue; }
                    JSONObject p = new JSONObject(r.text);
                    String status = findStatus(p, 0).toLowerCase(Locale.US);
                    if (status.contains("fail") || status.contains("error")
                            || status.contains("cancel"))
                        throw new IllegalStateException("视频任务失败：" + snippet(r.text));
                    String found = findVideoUrl(p, "", 0);
                    if (found != null) return found;
                    if (status.contains("succeed") || status.contains("success")
                            || status.contains("completed")) {
                        String fileId = findFileId(p, 0);
                        if (fileId.length() > 0) {
                            for (int k = 0; k < pre.size() && k < 2; k++) {
                                String base = pre.get(k);
                                String[] tries = {
                                    base + "/files/retrieve?file_id=" + fileId,
                                    base + "/files/" + fileId
                                };
                                for (String fu : tries) {
                                    try {
                                        Resp fr = get(fu, key);
                                        if (fr.ok()) {
                                            String vu = findVideoUrl(
                                                    new JSONObject(fr.text), "", 0);
                                            if (vu != null) return vu;
                                        }
                                    } catch (Exception ignored) {}
                                }
                            }
                        }
                        succeeded = true;
                        break;
                    }
                } catch (IllegalStateException e) {
                    if (e.getMessage() != null && e.getMessage().startsWith("视频任务失败"))
                        throw e;
                    lastErr = e.getMessage() == null ? "" : e.getMessage();
                } catch (Exception e) {
                    lastErr = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
            }
            if (succeeded) break;
        }
        throw new IllegalStateException("视频生成超时或没找到下载地址"
                + (lastErr.length() > 0 ? "：" + snippet(lastErr) : ""));
    }

    private static void addUrl(List<String> out, Set<String> seen, String u) {
        if (seen.add(u)) out.add(u);
    }

    private static String findTaskId(Object o, int depth) {
        if (o == null || depth > 10) return null;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String[] keys = { "task_id", "taskId", "taskID", "job_id", "jobId",
                    "request_id", "id" };
            for (String k : keys) {
                String v = j.optString(k, "");
                if (v.length() > 0 && !v.equals("null")
                        && !v.startsWith("http://") && !v.startsWith("https://"))
                    return v;
            }
            JSONArray names = j.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String found = findTaskId(j.opt(names.optString(i)), depth + 1);
                if (found != null) return found;
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String found = findTaskId(a.opt(i), depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String findStatus(Object o, int depth) {
        if (o == null || depth > 10) return "";
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String[] keys = { "status", "task_status", "state", "video_status" };
            for (String k : keys) {
                String v = j.optString(k, "");
                if (v.length() > 0) return v;
            }
            JSONArray names = j.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String found = findStatus(j.opt(names.optString(i)), depth + 1);
                if (found.length() > 0) return found;
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String found = findStatus(a.opt(i), depth + 1);
                if (found.length() > 0) return found;
            }
        }
        return "";
    }

    private static String findFileId(Object o, int depth) {
        if (o == null || depth > 10) return "";
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            String[] keys = { "file_id", "fileId", "output_file_id" };
            for (String k : keys) {
                String v = j.optString(k, "");
                if (v.length() > 0 && !v.equals("null")) return v;
            }
            JSONArray names = j.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String found = findFileId(j.opt(names.optString(i)), depth + 1);
                if (found.length() > 0) return found;
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String found = findFileId(a.opt(i), depth + 1);
                if (found.length() > 0) return found;
            }
        }
        return "";
    }

    private static String findVideoUrl(Object o, String field, int depth) {
        if (o == null || depth > 12) return null;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            JSONArray names = j.names();
            for (int i = 0; names != null && i < names.length(); i++) {
                String k = names.optString(i);
                String found = findVideoUrl(j.opt(k), k.toLowerCase(Locale.US), depth + 1);
                if (found != null) return found;
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) {
                String found = findVideoUrl(a.opt(i), field, depth + 1);
                if (found != null) return found;
            }
        } else if (o instanceof String) {
            Matcher m = URL_IN_TEXT.matcher((String) o);
            while (m.find()) {
                String url = m.group();
                String low = url.toLowerCase(Locale.US);
                if (low.matches(".*\\.(mp4|webm|mov|m4v)(\\?.*)?$")
                        || low.contains(".mp4?") || low.contains("/video/")
                        || field.contains("video") || field.contains("download")
                        || field.contains("output") || field.contains("file"))
                    return url;
            }
            String s = ((String) o).trim();
            if (s.startsWith("data:video/")) return s;
        }
        return null;
    }

    private static String firstError(List<String> errors) {
        for (String e : errors) {
            if (e != null && e.length() > 0) return snippet(e);
        }
        return "请检查接口地址、Key 与模型名";
    }

    private static byte[] coverFrame(File mp4) throws Exception {
        MediaMetadataRetriever mr = new MediaMetadataRetriever();
        try {
            mr.setDataSource(mp4.getAbsolutePath());
            Bitmap b = mr.getFrameAtTime(1000000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = mr.getFrameAtTime(0);
            if (b == null) return null;
            int w = b.getWidth(), h = b.getHeight(), max = 720;
            if (w > max || h > max) {
                double s = Math.min((double) max / w, (double) max / h);
                Bitmap scaled = Bitmap.createScaledBitmap(b,
                        Math.max(1, (int) (w * s)), Math.max(1, (int) (h * s)), true);
                if (scaled != b) b.recycle();
                b = scaled;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 82, bos);
            b.recycle();
            return bos.toByteArray();
        } finally {
            try { mr.release(); } catch (Exception ignored) {}
        }
    }

    private static String snippet(String s) {
        return s == null ? "" : s.substring(0, Math.min(180, s.length()));
    }
}
