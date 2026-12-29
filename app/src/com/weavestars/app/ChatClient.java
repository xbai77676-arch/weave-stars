package com.weavestars.app;

import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.UUID;

/** HTTP client for the narrow gateway. All business calls need the API key. */
public final class ChatClient {

    public interface Callback {
        void onSession(String sessionId);
        void onText(String text, boolean thinking);
        /** Every message of the turn, in order, one bubble each. */
        void onFinal(java.util.List<String> parts);
        void onDone();
        void onError(String message);
    }

    public interface PingCallback {
        void onResult(boolean ok, String detail);
    }

    public interface UploadCallback {
        void onDone(String name);
        void onError(String message);
    }

    public interface JsonCallback {
        void onDone(JSONObject data);
        void onError(String message);
    }

    public interface BytesCallback {
        void onDone(byte[] data);
        void onError(String message);
    }

    private ChatClient() {}

    /**
     * Every method here blocks until the request finishes, so a call made
     * straight from a click handler dies with NetworkOnMainThreadException —
     * exactly what the 说说 buttons did: 赞 / 留言 / 发布 all ran the round
     * trip on the UI thread while the rest of the app wrapped it in a Thread.
     * Rather than trust every caller, the public entry points hop to a worker
     * thread themselves; callers already on one are left alone.
     */
    private static boolean onMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private static void inBackground(Runnable job) {
        new Thread(job, "xlx-http").start();
    }

    private static String endpoint(String baseUrl, String path) {
        return baseUrl.replaceAll("/+$", "") + path;
    }

    /**
     * Prepare a connection but do NOT connect it: every POST caller still has
     * to call setDoOutput / setRequestProperty, and HttpURLConnection throws
     * IllegalStateException once the connection is opened.
     */
    private static HttpURLConnection open(String url, String apiKey,
                                          String method, int connect,
                                          int read) throws Exception {
        return build(url, apiKey, method, connect, read);
    }

    /**
     * A failed delivery waits a moment and retries the same host. The old code
     * hopped to a second tunnel here, but that tunnel has expired, so the hop
     * could only ever fail — and it burned fifteen seconds doing it.
     */
    private static final long RETRY_DELAY_MS = 1200L;

    private static void sleepBeforeRetry() {
        try {
            Thread.sleep(RETRY_DELAY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpURLConnection build(String url, String apiKey,
                                           String method, int connect,
                                           int read) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        // The gateway hostname publishes A and AAAA records, but the AAAA
        // addresses are unreachable on many networks. Android's connection
        // code pins to that dead IPv6 address and waits out the whole connect
        // timeout before falling back to IPv4 — on a fresh device this made
        // every request hang until it looked permanently 离线. Cap the connect
        // timeout so the IPv4 fallback happens in a couple of seconds. The
        // read timeout is deliberately left alone: a reply can take a minute.
        conn.setConnectTimeout(Math.min(connect, 3500));
        conn.setReadTimeout(read);
        conn.setUseCaches(false);
        if (apiKey != null && apiKey.length() > 0) {
            conn.setRequestProperty("Authorization", "ApiKey " + apiKey);
        }
        // Which build is on the phone. Without it a report of "点赞没反应" is
        // indistinguishable between a UI bug and an old APK still installed —
        // the gateway stamps this into its access log.
        try {
            conn.setRequestProperty("X-App-Version", Store.VERSION);
        } catch (Exception ignored) {
        }
        return conn;
    }

    /** Lightweight connectivity check against the narrow gateway. */
    public static void ping(String baseUrl, PingCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl;
            final PingCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { ping(u, c); }
            });
            return;
        }
        // Pure-Java local brain: no gateway /health endpoint; we are online.
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)) {
            Presence.mark(true);
            cb.onResult(true, "织星本地运行中");
            return;
        }
        HttpURLConnection conn = null;
        try {
            conn = open(endpoint(baseUrl, "/health"), null, "GET", 8000, 8000);
            int code = conn.getResponseCode();
            Presence.mark(code == 200);
            cb.onResult(code == 200, "HTTP " + code);
        } catch (Exception e) {
            Presence.mark(false);
            String msg = e.getMessage();
            cb.onResult(false, e.getClass().getSimpleName()
                    + (msg == null ? "" : ": " + msg));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Only a transport failure means she is unreachable; a parse error or an
     * HTTP 4xx still proves the gateway answered.
     */
    private static void noteFailure(Exception e) {
        Presence.mark(!(e instanceof java.io.IOException));
    }

    /** GET a JSON endpoint returning {"status":"ok","data":{...}}. */
    public static void fetchJson(String baseUrl, String apiKey, String path,
                                 JsonCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl, k = apiKey, p = path;
            final JsonCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { fetchJson(u, k, p, c); }
            });
            return;
        }
        // Pure-Java local brain: serve gateway API paths from the phone itself.
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)) {
            JSONObject data = null;
            try { data = LocalData.handleGet(WeaveStarsApp.appCtx, path); }
            catch (Exception e) { cb.onError(e.getMessage()); return; }
            Presence.mark(true);
            cb.onDone(data == null ? new JSONObject() : data);
            return;
        }
        HttpURLConnection conn = null;
        try {
            conn = open(endpoint(baseUrl, path), apiKey, "GET", 12000, 20000);
            int code = conn.getResponseCode();
            Presence.mark(true);
            String raw = readAll(code == 200
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code != 200) {
                cb.onError("HTTP " + code + " " + raw.substring(0,
                        Math.min(120, raw.length())));
                return;
            }
            JSONObject o = new JSONObject(raw);
            if (!"ok".equals(o.optString("status"))) {
                cb.onError(o.optString("message", "服务端返回错误"));
                return;
            }
            JSONObject data = o.optJSONObject("data");
            cb.onDone(data == null ? new JSONObject() : data);
        } catch (Exception e) {
            noteFailure(e);
            cb.onError(e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** POST a JSON body and parse the standard response envelope. */
    public static void postJson(String baseUrl, String apiKey, String path,
                                JSONObject payload, JsonCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl, k = apiKey, p = path;
            final JSONObject body = payload;
            final JsonCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { postJson(u, k, p, body, c, true); }
            });
            return;
        }
        postJson(baseUrl, apiKey, path, payload, cb, true);
    }

    /**
     * The publish call carries up to three photos as base64, which is by far
     * the biggest body the app sends. Over a slow upstream the old 15s/30s
     * pair expired mid-upload and surfaced as "暂时没连上", so this waits.
     *
     * <p>No blind retry: a second delivery could post the same 说说 twice. The
     * one exception is a refused connection, where the server never saw it.
     */
    private static void postJson(String baseUrl, String apiKey, String path,
                                 JSONObject payload, JsonCallback cb,
                                 boolean mayRetry) {
        // Pure-Java local brain: mutations stay on the phone.
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)) {
            JSONObject data = null;
            try { data = LocalData.handlePost(WeaveStarsApp.appCtx, path, payload); }
            catch (Exception e) { cb.onError(e.getMessage()); return; }
            Presence.mark(true);
            cb.onDone(data == null ? new JSONObject() : data);
            return;
        }
        HttpURLConnection conn = null;
        try {
            byte[] body = payload.toString().getBytes("UTF-8");
            conn = open(endpoint(baseUrl, path), apiKey, "POST", 20000, 120000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "application/json; charset=utf-8");
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            Presence.mark(true);
            String raw = readAll(code == 200
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code != 200) {
                String detail = raw.length() > 160 ? raw.substring(0, 160) : raw;
                cb.onError("HTTP " + code + (detail.length() > 0
                        ? "  " + detail : ""));
                return;
            }
            JSONObject o = new JSONObject(raw);
            if (!"ok".equals(o.optString("status"))) {
                cb.onError(o.optString("message", "保存失败"));
                return;
            }
            JSONObject data = o.optJSONObject("data");
            cb.onDone(data == null ? new JSONObject() : data);
        } catch (java.net.ConnectException e) {
            // Refused before the body was ever written: safe to try once more.
            if (mayRetry) {
                sleepBeforeRetry();
                postJson(baseUrl, apiKey, path, payload, cb, false);
                return;
            }
            cb.onError(e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (Exception e) {
            noteFailure(e);
            cb.onError(e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Upload arbitrary bytes as multipart "file" (avatar / Live2D asset). */
    public static void uploadBytes(String baseUrl, String apiKey, String path,
                                   byte[] data, String filename, String mime,
                                   UploadCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl, k = apiKey, p = path;
            final byte[] d = data;
            final String fn = filename, mt = mime;
            final UploadCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { uploadBytes(u, k, p, d, fn, mt, c); }
            });
            return;
        }
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)) {
            String name = filename;
            if ("/group/avatar".equals(path) || "/profile/asset".equals(path)) {
                name = "avatar_" + System.currentTimeMillis() + ".jpg";
            } else if (name == null || name.length() == 0 || "photo.jpg".equals(name)) {
                name = "photo_" + System.currentTimeMillis() + ".jpg";
            }
            String stored = LocalMedia.save(WeaveStarsApp.appCtx, name, data);
            if (stored.length() == 0) cb.onError("本地保存失败");
            else cb.onDone(LocalMedia.basename(stored));
            return;
        }
        HttpURLConnection conn = null;
        try {
            String boundary = "----Xlx" + UUID.randomUUID().toString()
                    .replace("-", "");
            byte[] head = ("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; "
                    + "filename=\"" + filename.replace("\"", "") + "\"\r\n"
                    + "Content-Type: " + mime + "\r\n\r\n").getBytes("UTF-8");
            byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes("UTF-8");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bos.write(head);
            bos.write(data);
            bos.write(tail);
            byte[] payload = bos.toByteArray();

            conn = open(endpoint(baseUrl, path), apiKey, "POST", 20000, 90000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "multipart/form-data; boundary=" + boundary);
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            Presence.mark(true);
            String raw = readAll(code == 200
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code != 200) {
                cb.onError("HTTP " + code);
                return;
            }
            JSONObject o = new JSONObject(raw);
            JSONObject d = o.optJSONObject("data");
            // /avatar returns name, 织星本地 /api/v1/file returns attachment_id.
            String value = d == null ? "" : d.optString("name",
                    d.optString("attachment_id", ""));
            cb.onDone(value);
        } catch (Exception e) {
            noteFailure(e);
            cb.onError(e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** POST raw bytes (e.g. a voice note) and parse the JSON envelope. */
    public static void postRaw(String baseUrl, String apiKey, String path,
                               byte[] data, String mime, JsonCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl, k = apiKey, p = path, mt = mime;
            final byte[] d = data;
            final JsonCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { postRaw(u, k, p, d, mt, c); }
            });
            return;
        }
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)
                && "/api/v1/asr".equals(path)) {
            try {
                String said = LocalVoice.asr(WeaveStarsApp.appCtx, data);
                Presence.mark(true);
                cb.onDone(new JSONObject().put("text", said));
            } catch (Exception e) {
                cb.onError(e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            return;
        }
        HttpURLConnection conn = null;
        try {
            conn = open(endpoint(baseUrl, path), apiKey, "POST",
                    20000, 120000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", mime);
            conn.setFixedLengthStreamingMode(data.length);
            OutputStream os = conn.getOutputStream();
            os.write(data);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            Presence.mark(true);
            String raw = readAll(code == 200
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code != 200) {
                cb.onError("HTTP " + code + " "
                        + raw.substring(0, Math.min(120, raw.length())));
                return;
            }
            JSONObject o = new JSONObject(raw);
            if (!"ok".equals(o.optString("status"))) {
                cb.onError(o.optString("message", "服务端返回错误"));
                return;
            }
            JSONObject d = o.optJSONObject("data");
            cb.onDone(d == null ? new JSONObject() : d);
        } catch (Exception e) {
            noteFailure(e);
            cb.onError(e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** POST JSON and read a raw binary response (TTS audio). */
    public static void postForBytes(String baseUrl, String apiKey, String path,
                                    JSONObject payload, BytesCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl, k = apiKey, p = path;
            final JSONObject body = payload;
            final BytesCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { postForBytes(u, k, p, body, c); }
            });
            return;
        }
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)
                && "/api/v1/tts".equals(path)) {
            try {
                String text = payload == null ? "" : payload.optString("text", "");
                String conv = payload == null ? "" : payload.optString("conv_id", "");
                byte[] audio = LocalVoice.tts(WeaveStarsApp.appCtx, text, conv);
                Presence.mark(true);
                cb.onDone(audio);
            } catch (Exception e) {
                cb.onError(e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            return;
        }
        HttpURLConnection conn = null;
        try {
            byte[] body = payload.toString().getBytes("UTF-8");
            conn = open(endpoint(baseUrl, path), apiKey, "POST",
                    20000, 120000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "application/json; charset=utf-8");
            conn.setFixedLengthStreamingMode(body.length);
            OutputStream os = conn.getOutputStream();
            os.write(body);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            Presence.mark(true);
            if (code != 200) {
                String detail = readAll(conn.getErrorStream());
                cb.onError("HTTP " + code + " " + detail.substring(
                        0, Math.min(160, detail.length())));
                return;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            cb.onDone(bos.toByteArray());
        } catch (Exception e) {
            noteFailure(e);
            cb.onError(e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Download a protected binary (e.g. the bot avatar). */
    public static void fetchBytes(String baseUrl, String apiKey, String path,
                                  BytesCallback cb) {
        if (onMainThread()) {
            final String u = baseUrl, k = apiKey, p = path;
            final BytesCallback c = cb;
            inBackground(new Runnable() {
                @Override public void run() { fetchBytes(u, k, p, c); }
            });
            return;
        }
        if (WeaveStarsApp.appCtx != null && LocalBrain.enabled(WeaveStarsApp.appCtx)) {
            byte[] local = LocalMedia.read(WeaveStarsApp.appCtx, path);
            if (local != null) { Presence.mark(true); cb.onDone(local); }
            else cb.onError("本地没有这个媒体文件");
            return;
        }
        HttpURLConnection conn = null;
        try {
            conn = open(endpoint(baseUrl, path), apiKey, "GET", 12000, 30000);
            int code = conn.getResponseCode();
            Presence.mark(true);
            if (code != 200) {
                cb.onError("HTTP " + code);
                return;
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            cb.onDone(bos.toByteArray());
        } catch (Exception e) {
            noteFailure(e);
            cb.onError(e.getClass().getSimpleName() + ": "
                    + String.valueOf(e.getMessage()));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Convenience wrapper: upload a chat image to 织星本地. */
    public static void uploadImage(String baseUrl, String apiKey, byte[] jpeg,
                                   UploadCallback cb) {
        uploadBytes(baseUrl, apiKey, "/api/v1/file", jpeg, "photo.jpg",
                "image/jpeg", new UploadCallback() {
            @Override public void onDone(String name) { cb.onDone(name); }
            @Override public void onError(String m) { cb.onError(m); }
        });
    }

    /** Send a message. When chatlogEnabled, the gateway adds cross-session memory. */
    public static void send(String baseUrl, String apiKey, String username,
                            String sessionId, String text, String attachmentId,
                            boolean chatlogEnabled, Callback cb) {
        sendInner(baseUrl, apiKey, username, sessionId, text, attachmentId,
                chatlogEnabled, cb, true);
    }

    /**
     * One delivery attempt. A transport failure on the primary host is retried
     * once against the fallback host, because some carriers drop ts.net while
     * the Cloudflare tunnel still answers.
     */
    private static void sendInner(String baseUrl, String apiKey, String username,
                                  String sessionId, String text, String attachmentId,
                                  boolean chatlogEnabled, Callback cb,
                                  boolean mayRetry) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            if (attachmentId != null && attachmentId.length() > 0) {
                JSONArray parts = new JSONArray();
                if (text != null && text.length() > 0) {
                    parts.put(new JSONObject().put("type", "plain")
                            .put("text", text));
                }
                parts.put(new JSONObject().put("type", "image")
                        .put("attachment_id", attachmentId)
                        .put("filename", "photo.jpg"));
                body.put("message", parts);
            } else {
                body.put("message", text == null ? "" : text);
            }
            body.put("username", username);
            body.put("session_id", sessionId);
            body.put("enable_streaming", false);
            body.put("chatlog", chatlogEnabled);
            byte[] payload = body.toString().getBytes("UTF-8");

            conn = open(endpoint(baseUrl, "/api/v1/chat"), apiKey, "POST",
                    15000, 90000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type",
                    "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "text/event-stream");
            conn.setFixedLengthStreamingMode(payload.length);

            OutputStream os = conn.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            Presence.mark(true);
            if (code != 200) {
                String detail = readAll(conn.getErrorStream());
                if (detail.length() > 200) detail = detail.substring(0, 200);
                if (mayRetry && code >= 500) {
                    // 502/503 right after a gateway restart: one clean retry.
                    sleepBeforeRetry();
                    sendInner(baseUrl, apiKey, username, sessionId, text,
                            attachmentId, chatlogEnabled, cb, false);
                    return;
                }
                cb.onError("HTTP " + code + (detail.length() > 0
                        ? "  " + detail : ""));
                return;
            }

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), "UTF-8"));
            String line;
            // One run can produce several messages, and she sends them the way
            // a person types: one after another, each its own bubble. They are
            // collected here and handed over together.
            java.util.List<String> parts = new java.util.ArrayList<String>();
            // The message currently arriving. A streamed run sends fragments
            // ("睡", "觉") that must be concatenated; a non-streamed run sends
            // whole paragraphs that are messages of their own.
            StringBuilder frag = new StringBuilder();
            boolean timedOut = false;
            boolean broken = false;
            try {
                while ((line = reader.readLine()) != null) {
                    if (!line.startsWith("data:")) continue;
                    String json = line.substring(5).trim();
                    if (json.length() == 0) continue;

                    JSONObject ev;
                    try {
                        ev = new JSONObject(json);
                    } catch (Exception ignore) {
                        continue;
                    }

                    if ("error".equals(ev.optString("status", ""))) {
                        cb.onError(ev.optString("message", "服务端返回错误"));
                        continue;
                    }

                    // 织星本地 streams tool plumbing through the same channel
                    // as her words: the raw call JSON, then a "result" echo.
                    // Appending those turned a three-line reply into a wall
                    // of {"id": "call_00_…", "ts": …}. They are machinery.
                    String chain = ev.optString("chain_type", "");
                    if ("tool_call".equals(chain)
                            || "tool_call_result".equals(chain)) {
                        continue;
                    }

                    String type = ev.optString("type", "");
                    if ("session_id".equals(type)) {
                        cb.onSession(ev.optString("session_id", sessionId));
                    } else if ("think".equals(type)
                            || "reasoning".equals(type)) {
                        // Pure reasoning channel: never shown, never saved.
                    } else if ("plain".equals(type) || "text".equals(type)) {
                        String t = stripToolPrefix(ev.optString("data", ""));
                        if (t.length() == 0) continue;
                        // Some builds ship the same tool payload without a
                        // chain_type. A fragment that opens like a JSON call
                        // is never something she said.
                        if (looksLikeToolPayload(t)) continue;
                        boolean thinking = isReasoning(t);
                        if (!thinking) {
                            if (ev.optBoolean("streaming", false)) {
                                // A fragment of the message still arriving.
                                frag.append(t);
                            } else {
                                // A finished message of its own — this is the
                                // segmentation that makes her sound human.
                                flushPart(parts, frag);
                                parts.add(t);
                            }
                        }
                        cb.onText(t, thinking);
                    } else if ("bot".equals(type)) {
                        String t = extractBotText(ev);
                        if (t.length() > 0) {
                            flushPart(parts, frag);
                            parts.add(t);
                            cb.onText(t, false);
                        }
                    } else if ("complete".equals(type)) {
                        // End of one message; the payload carries its whole
                        // text. Take it when it is fuller than the fragments.
                        Object d = ev.opt("data");
                        String s = d instanceof String ? (String) d
                                : (d != null ? extractBotText(ev) : null);
                        if (s != null && isReasoning(s)) s = null;
                        if (s != null && s.length() > frag.length()) {
                            frag.setLength(0);
                            frag.append(s);
                        }
                        if (frag.length() > 0) {
                            flushPart(parts, frag);
                        } else if (s != null && s.length() > 0) {
                            parts.add(s);
                        }
                    } else if ("error".equals(type)) {
                        cb.onError(ev.optString("data", "运行出错"));
                    } else if ("end".equals(type)) {
                        break;
                    }
                }
            } catch (java.net.SocketTimeoutException te) {
                // The words already streamed in, but the closing "end" event
                // never arrived. Keep what we have — re-sending here would
                // make the bot answer the same question a second time while
                // the screen sat on "正在输入".
                timedOut = parts.isEmpty() && frag.length() == 0;
            } catch (java.io.IOException io) {
                // Leaving for another app often resets the radio or the
                // socket. Words that already arrived are still her answer:
                // finish the turn with them instead of throwing them away,
                // and never re-send — the bot has already run once.
                broken = true;
                timedOut = parts.isEmpty() && frag.length() == 0;
            } finally {
                try { reader.close(); } catch (Exception ignored) {}
            }

            flushPart(parts, frag);
            dropToolEcho(parts);
            dropPostImageEcho(parts);

            if (!parts.isEmpty()) {
                cb.onFinal(parts);
                cb.onDone();
                return;
            }
            cb.onError(broken
                    ? "连接断了一下，正在把她的回复取回来"
                    : timedOut ? "等太久了，她似乎没有回完"
                    : "没有收到她的回复");
        } catch (java.net.ConnectException e) {
            noteFailure(e);
            // Refused before anything reached the bot: safe to retry once.
            if (mayRetry) {
                sleepBeforeRetry();
                sendInner(baseUrl, apiKey, username, sessionId, text,
                        attachmentId, chatlogEnabled, cb, false);
                return;
            }
            cb.onError(e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (java.net.UnknownHostException e) {
            noteFailure(e);
            if (mayRetry) {
                sleepBeforeRetry();
                sendInner(baseUrl, apiKey, username, sessionId, text,
                        attachmentId, chatlogEnabled, cb, false);
                return;
            }
            cb.onError(e.getClass().getSimpleName() + ": " + e.getMessage());
        } catch (Exception e) {
            // A timeout or a mid-stream failure is NOT retried: the bot has
            // already run, and a second pass would duplicate the answer.
            noteFailure(e);
            String msg = e.getMessage();
            cb.onError(e.getClass().getSimpleName()
                    + (msg == null ? "" : ": " + msg));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Streaming sends fragments that must be concatenated verbatim ("睡" +
     * "觉"); a non-streaming run sends whole paragraphs that must stay
     * separated. {@code streaming} tells the two apart.
     */
    /** Hand the message being built over to the finished list. */
    private static void flushPart(java.util.List<String> parts, StringBuilder frag) {
        if (frag.length() == 0) return;
        parts.add(frag.toString());
        frag.setLength(0);
    }

    /**
     * One turn, one copy of each sentence.
     *
     * 织星本地 logs "Prepare to send" twice for the same reply: once per
     * segment as it is produced, and once for the whole result joined into a
     * single string. Both copies reach the phone, so a two-line answer used to
     * arrive as A, B, A, B — a broken record. Nothing said twice inside one
     * turn is intentional, so repeats are dropped anywhere in the turn, not
     * just next to each other.
     *
     * Trailing punctuation is ignored when comparing ("…调试。" and "…调试" are
     * the same sentence) and anything shorter than six characters is never
     * dropped, so a genuine "嗯嗯" after "嗯嗯" survives.
     */
    private static void dropToolEcho(java.util.List<String> parts) {
        java.util.List<String> kept = new java.util.ArrayList<String>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (String raw : parts) {
            String key = dedupeKey(raw);
            if (key.length() == 0) continue;
            if (key.length() >= 6 && seen.contains(key)) continue;
            if (isAggregatedEcho(key, kept)) continue;
            kept.add(raw.trim());
            seen.add(key);
        }
        parts.clear();
        parts.addAll(kept);
    }

    /**
     * The "joined" copy that follows a segmented one: a single part whose text
     * is exactly two or more of the parts already kept, in order.
     */
    private static boolean isAggregatedEcho(String key, java.util.List<String> kept) {
        if (kept.size() < 2) return false;
        String flat = key.replace(" ", "");
        StringBuilder sb = new StringBuilder();
        int used = 0;
        for (int i = kept.size() - 1; i >= 0; i--) {
            sb.insert(0, dedupeKey(kept.get(i)).replace(" ", ""));
            used++;
            if (sb.length() > flat.length()) return false;
            if (used >= 2 && flat.contentEquals(sb)) return true;
        }
        return false;
    }

    /**
     * A turn that ends with a sticker / image tool call is run twice by
     * 织星本地's agent loop. After "已发送一张 shy 表情" the model is called
     * again and says the very same thing once more, usually with slightly
     * different punctuation ("呜——被主人抓到了" -> "呜，被主人抓到了。那我少说
     * 点，就一句。"). Every one of those used to become another bubble, which
     * is exactly the 复读姬 the user keeps catching.
     *
     * Once a photo has appeared, later text in the same turn is only kept when
     * it is genuinely new. A photo that opens a turn (no words before it)
     * changes nothing: the words after it are the answer, not an echo.
     */
    private static void dropPostImageEcho(java.util.List<String> parts) {
        int photo = -1;
        for (int i = 0; i < parts.size(); i++) {
            String s = parts.get(i);
            if (s != null && s.contains("[IMAGE]")) { photo = i; break; }
        }
        if (photo < 0) return;
        java.util.List<String> before = new java.util.ArrayList<String>();
        for (int i = 0; i < photo; i++) {
            String s = parts.get(i);
            if (s != null && !s.contains("[IMAGE]") && s.trim().length() > 0)
                before.add(s);
        }
        if (before.isEmpty()) return;
        for (int i = parts.size() - 1; i > photo; i--) {
            String s = parts.get(i);
            if (s == null || s.contains("[IMAGE]")) continue;
            if (Store.looksLikeEcho(s, before)) parts.remove(i);
        }
    }

    /** Comparison form: trimmed, single spaces, no trailing punctuation. */
    private static String dedupeKey(String s) {
        if (s == null) return "";
        String t = s.trim().replaceAll("\\s+", " ");
        while (t.length() > 0) {
            int cut = t.length() - 1;
            char c = t.charAt(cut);
            if ("。．.！!？?～~，,、;；:：".indexOf(c) >= 0) {
                t = t.substring(0, cut).trim();
            } else {
                break;
            }
        }
        return t;
    }

    /**
     * Tool plumbing leaves JSON in the text channel: {"id": "call_00_…",
     * "name": "send_message_to_user", "args": …} and the result echo. A
     * fragment that opens like one of those keys is not something she said.
     */
    private static final java.util.regex.Pattern TOOL_FRAGMENT =
            java.util.regex.Pattern.compile(
                    "^(?:\\{\\s*)?\"(?:id|ts|result|name|args|call_id|tool_calls)\"\\s*:");
    private static final java.util.regex.Pattern TS_TAIL =
            java.util.regex.Pattern.compile("^\\d{9,13}(?:\\.\\d+)?\\}\\s*");

    private static boolean looksLikeToolPayload(String t) {
        String s = t.trim();
        if (s.length() == 0) return false;
        // A wrapped tool call the model emitted verbatim: <tool_call> {...} </tool_call>.
        if (s.startsWith("<tool_call") || s.startsWith("<tool-call")
                || s.contains("</tool_call>")) return true;
        if (TOOL_FRAGMENT.matcher(s).find()) return true;
        return s.contains("\"call_00_") || s.contains("\"send_message_to_user\"");
    }

    /**
     * A streamed tool call can leave its epoch timestamp glued to the front of
     * a real sentence ("1794592218.9983838}好耶，修好了就成。"). Drop the
     * debris, keep the words.
     */
    private static String stripToolPrefix(String t) {
        if (t == null || t.length() == 0) return "";
        return TS_TAIL.matcher(t).replaceFirst("");
    }

    /**
     * 织星本地 prefixes chain-of-thought with 🤔 / 思考; those never reach the UI.
     * The test is deliberately narrow: a real reply can easily start with
     * "思考" in prose, and dropping half a sentence is worse than showing a
     * stray line of reasoning.
     */
    private static boolean isReasoning(String t) {
        if (t == null) return false;
        return t.startsWith("\uD83E\uDD14")
                || t.startsWith("Thinking:")
                || t.startsWith("思考：")
                || t.startsWith("思考:");
    }

    private static String extractBotText(JSONObject ev) {
        try {
            Object data = ev.opt("data");
            JSONObject obj = data instanceof JSONObject ? (JSONObject) data : ev;
            Object message = obj.opt("message");
            if (!(message instanceof JSONArray)) return "";
            JSONArray arr = (JSONArray) message;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject part = arr.optJSONObject(i);
                if (part == null) continue;
                String t = part.optString("type", "");
                if ("text".equals(t) || "plain".equals(t)) {
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(part.optString("text", ""));
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            char[] buf = new char[2048];
            int n;
            while ((n = r.read(buf)) > 0 && sb.length() < 1024 * 1024) {
                sb.append(buf, 0, n);
            }
        } catch (Exception ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Exception ignored) {}
        }
        return sb.toString();
    }
}
