package com.weavestars.app;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Base64;

/**
 * Pure-Java phone brain. No Python, no venv, no cloud gateway.
 *
 * Talks directly to a user-supplied OpenAI-compatible endpoint, keeps the
 * four personas, injects mood / memories / local time, and exposes a small
 * tool set (mood, diary, moments, memory) that mirrors the parts of 织星本地
 * the owner actually uses. Falls back to plain chat if the endpoint rejects
 * tool_calls, so cheap / minimal OpenAI-compatible APIs still work.
 */
public final class LocalBrain {
    private LocalBrain() {}

    /** Fixed phone-local mode: no cloud server connection is ever used. */
    public static boolean enabled(Context c) {
        return true;
    }

    public static boolean proactiveOn(Context c) {
        return Store.p(c).getBoolean("local_proactive", true);
    }

    public static String baseUrl(Context c) {
        return Store.p(c).getString("local_base_url", "").trim().replaceAll("/+$", "");
    }

    public static String apiKey(Context c) {
        return Store.p(c).getString("local_api_key", "").trim();
    }

    public static String model(Context c) {
        return Store.p(c).getString("local_model", "").trim();
    }

    public static String persona(Context c) {
        return Store.p(c).getString("local_persona", "角色").trim();
    }

    public static String whoOf(Context c, String convId) {
        String w = Store.kindOf(c, convId);
        return (w == null || w.length() == 0) ? convId : w;
    }

    private static String nowLine() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm (EEE)", Locale.CHINA)
                .format(new Date());
    }

    public static String systemPrompt(Context c, String convId) throws Exception {
        return systemPrompt(c, convId, "");
    }

    /** Persona + plugin context + explicit local-write rules (actually used by messages()). */
    public static String systemPrompt(Context c, String convId, String userText) throws Exception {
        String who = PersonaCard.whoFor(c, convId);
        return PersonaCard.promptFor(c, convId)
                + "\n" + LocalPlugins.contextFor(c, who, userText)
                + "\n【本地记录方式】主人让你写日记、记进本子、记下今天或记心情时，"
                + "必须真的落库，不要只回复「我写好了」：优先调用 write_diary / set_mood / remember 工具。"
                + "如果接口不支持工具调用，就在回复末尾另起一行写"
                + " [[DIARY:日记正文]]、[[MOOD:心情|原因]]、[[MEMORY:内容|重要度1-10]]"
                + "（日记正文可多行；这些标记只用于本地保存，绝不会展示给主人，"
                + "也不要在正文里提到这些标记）。"
                + "\n【心情随聊天变化】聊天中感到开心、雀跃、委屈、难过、想念、闹别扭或困了时，"
                + "主动调用 set_mood 记下此刻心情，mood 只填英文"
                + "（happy/shy/excited/calm/sleepy/sad/hurt/angry/tender），"
                + "why 填一句原因，v/e 可省略；不必等主人明确要求。"
                + "\n【别脑补重复】主人只说了一次的话，不要说「你叫了两遍/喊了好几声/连着喊」，"
                + "也不要把旧日记或记忆里提到的次数当成这一次发生的事。"
                + (LocalPlugins.webSearchOn(c)
                    ? "\n【联网搜索】插件已开启。遇到今天的新闻、天气、价格、实时事件或你不确定的"
                      + "事实，可以调用 web_search 工具现查；若上下文里已经附带【联网搜索】结果，"
                      + "直接据此用自己的语气回答，不要生硬说「根据搜索结果」，也不要编造没查到的信息。"
                    : "\n【联网搜索】插件已关闭，不要声称自己联网查过，"
                      + "实时消息如实说不知道或让主人打开联网搜索。")
                + (LocalPlugins.stickerRoleOn(c) && StickerStore.all(c).length() > 0
                    ? "\n【表情包】你拥有 send_sticker 工具，可以挑一张主人导入的表情包直接发给主人；"
                      + "keyword 只能从已有标签里挑（" + StickerStore.tagSummary(c, 24)
                      + "），不要编造图片，也不要说「没有表情包工具」。"
                      + "语境合适时自然地发一张，不必每句都发。"
                    : "");
    }

    /** Plain text with [IMAGE]name.jpg tokens replaced by a short hint. */
    public static String stripImages(String text) {
        if (text == null) return "";
        return text.replaceAll("\\[IMAGE\\][^\\s\\[\\]]+", "（一张图片）").trim();
    }

    /**
     * Build an OpenAI user content: plain string for text, or a multimodal
     * array of text + image_url parts when [IMAGE]name.jpg attachments exist.
     */
    private static Object userContent(Context c, String text, int[] imageBudget)
            throws Exception {
        String t = text == null ? "" : text;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\[IMAGE\\]([^\\s\\[\\]]+)").matcher(t);
        List<String> names = new ArrayList<String>();
        while (m.find()) {
            if (names.size() < 3) names.add(m.group(1));
        }
        if (names.isEmpty()) return stripImages(t);
        JSONArray parts = new JSONArray();
        String clean = stripImages(t);
        parts.put(new JSONObject().put("type", "text").put("text", clean));
        for (String name : names) {
            if (imageBudget[0] <= 0) break;
            String url = imageDataUrl(c, name);
            if (url == null) continue;
            parts.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", url)));
            imageBudget[0]--;
        }
        if (parts.length() <= 1) return clean;
        return parts;
    }

    /** Downscale a local media file to a compact JPEG data URL for vision. */
    private static String imageDataUrl(Context c, String name) {
        try {
            File f = ChatMedia.image(c, name);
            if (f == null || !f.exists()) return null;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory
                    .decodeFile(f.getAbsolutePath());
            if (bm == null) return null;
            int w = bm.getWidth(), h = bm.getHeight();
            int max = 1024;
            if (w > max || h > max) {
                double scale = Math.min((double) max / w, (double) max / h);
                bm = android.graphics.Bitmap.createScaledBitmap(bm,
                        Math.max(1, (int) (w * scale)),
                        Math.max(1, (int) (h * scale)), true);
            }
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out);
            bm.recycle();
            return "data:image/jpeg;base64," + Base64.getEncoder()
                    .encodeToString(out.toByteArray());
        } catch (Exception e) {
            LocalLog.error(c, "VISION", e);
            return null;
        }
    }

    /** Attach up to two of her own recently generated pictures so she can
     *  actually see what she drew in later turns. Stored as an ordinary user
     *  multimodal message in the payload only — no new chat bubble is written. */
    private static JSONObject ownImageMessage(Context c, JSONArray history,
                                              int start) throws Exception {
        List<String> names = new ArrayList<String>();
        int from = Math.max(start, history.length() - 16);
        for (int i = history.length() - 1; i >= from && names.size() < 2; i--) {
            JSONObject m = history.optJSONObject(i);
            if (m == null || m.optInt("m", 0) != 0) continue;  // assistant only
            String content = m.optString("t", "");
            if (!content.startsWith("[IMAGE]")) continue;
            String name = content.substring("[IMAGE]".length()).trim();
            if (!name.startsWith("gen_")) continue;
            if (ChatMedia.image(c, name) == null) continue;
            names.add(0, name);
        }
        if (names.isEmpty()) return null;
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("type", "text").put("text",
                names.size() > 1 ? "这是你刚才自己画好的两张图片，看一下："
                                 : "这是你刚才自己画好的图片，看一下："));
        for (String name : names) {
            String url = imageDataUrl(c, name);
            if (url == null) continue;
            parts.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", url)));
        }
        if (parts.length() <= 1) return null;
        return new JSONObject().put("role", "user").put("content", parts);
    }

    /** Whether any message in the payload carries an image_url part. */
    private static boolean hasVisionPart(JSONArray msgs) {
        for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.optJSONObject(i);
            if (m == null) continue;
            Object content = m.opt("content");
            if (!(content instanceof JSONArray)) continue;
            JSONArray parts = (JSONArray) content;
            for (int j = 0; j < parts.length(); j++) {
                JSONObject p = parts.optJSONObject(j);
                if (p != null && p.has("image_url")) return true;
            }
        }
        return false;
    }

    public static JSONArray messages(Context c, String convId, String userText) throws Exception {
        return messages(c, convId, userText, true);
    }

    public static JSONArray messages(Context c, String convId, String userText,
                                     boolean vision) throws Exception {
        JSONArray msgs = new JSONArray();
        String sys = systemPrompt(c, convId, userText);
        msgs.put(new JSONObject().put("role", "system").put("content", sys));
        JSONArray history = Store.messages(c, convId);
        int start = Math.max(0, history.length() - 48);
        int[] budget = {3};
        String prevUser = "";
        for (int i = start; i < history.length(); i++) {
            JSONObject m = history.optJSONObject(i);
            if (m == null || m.optInt("f", 0) == 1) continue;
            String role = m.optInt("m", 0) == 1 ? "user" : "assistant";
            String content = m.optString("t", "");
            if (content == null || content.length() == 0) continue;
            if (content.startsWith("[")) continue;
            // Never hand the model the same user turn twice: an earlier
            // double-save or imported duplicate would make her echo the user.
            if ("user".equals(role)) {
                if (content.equals(prevUser)
                        || (userText != null && content.equals(userText))) continue;
                prevUser = content;
            }
            if (vision && "user".equals(role) && content.contains("[IMAGE]")) {
                Object parts = userContent(c, content, budget);
                if (parts == null) continue;
                msgs.put(new JSONObject().put("role", role).put("content", parts));
            } else {
                msgs.put(new JSONObject().put("role", role)
                        .put("content", vision ? content : stripImages(content)));
            }
        }
        if (vision) {
            JSONObject own = ownImageMessage(c, history, start);
            if (own != null) msgs.put(own);
        }
        msgs.put(new JSONObject().put("role", "user").put("content",
                vision ? userContent(c, userText, new int[]{3}) : stripImages(userText)));
        return msgs;
    }

    public interface Callback {
        void onResult(List<String> bubbles);
        void onError(String message);
    }

    /** Tool declarations in OpenAI function-calling format. */
    private static JSONArray tools(Context c) throws Exception {
        JSONArray tools = new JSONArray();
        if (LocalPlugins.webSearchOn(c)) {
            tools.put(tool("web_search", "联网搜索今天的新闻、天气、价格或实时资料",
                    props(new String[]{"query"})));
        }
        tools.put(tool("set_mood", "记录此刻的心情变化；mood 填英文心情 key"
                + "（happy/shy/excited/calm/sleepy/sad/hurt/angry/tender）",
                props(new String[]{"mood,v,e,why"}, new String[]{"mood"})));
        tools.put(tool("write_diary", "把心里话写进私密日记",
                props(new String[]{"content,mood"})));
        tools.put(tool("get_diary", "翻看最近写过的日记",
                props(new String[]{"date"})));
        tools.put(tool("remember", "记住一件关于主人的长期小事",
                props(new String[]{"text"})));
        tools.put(tool("recall", "回想之前记下的事",
                props(new String[]{"limit"})));
        tools.put(tool("post_moment", "发一条说说动态",
                props(new String[]{"content"})));
        tools.put(tool("memory_map", "被问到「你记得我什么」时，查看记忆星图的结构摘要",
                props(new String[]{""})));
        if (LocalPlugins.imageGenOn(c)) {
            tools.put(tool("generate_image", "按描述画一张图片发给主人；prompt 写清画面内容",
                    props(new String[]{"prompt"})));
        }
        if (LocalPlugins.videoGenOn(c)) {
            tools.put(tool("generate_video", "按描述生成一段短视频发到对话里；prompt 写清画面内容",
                    props(new String[]{"prompt"})));
        }
        if (LocalPlugins.stickerRoleOn(c) && StickerStore.all(c).length() > 0) {
            tools.put(tool("send_sticker",
                    "按语境挑一张主人导入的表情包直接发给主人；keyword 填标签或关键词，"
                    + "只能从下面已有的标签里挑，不要编造图片。当前可用标签："
                    + StickerStore.tagSummary(c, 24),
                    props(new String[]{"keyword"}, new String[]{})));
        }
        return tools;
    }

    private static JSONObject tool(String name, String desc, JSONObject props) throws Exception {
        JSONObject fn = new JSONObject();
        fn.put("name", name).put("description", desc).put("parameters", props);
        return new JSONObject().put("type", "function").put("function", fn);
    }

    private static JSONObject props(String[] fields) throws Exception {
        return props(fields, null);
    }

    /** Pass an explicit required list to keep optional tool args optional. */
    private static JSONObject props(String[] fields, String[] required) throws Exception {
        JSONObject p = new JSONObject();
        JSONArray req = new JSONArray();
        for (String f : fields) {
            String[] parts = f.split(",");
            for (String n : parts) {
                String type = ("v".equals(n) || "e".equals(n) || "limit".equals(n))
                        ? "number" : "string";
                p.put(n, new JSONObject().put("type", type));
                boolean need = required != null
                        ? contains(required, n)
                        : (!"who".equals(n) && !"date".equals(n)
                           && !"mood".equals(n) && !"limit".equals(n));
                if (need) req.put(n);
            }
        }
        return new JSONObject().put("type", "object").put("properties", p)
                .put("required", req);
    }

    private static boolean contains(String[] arr, String s) {
        if (arr == null) return false;
        for (int i = 0; i < arr.length; i++)
            if (arr[i].equals(s)) return true;
        return false;
    }

    /** Auto-import salient facts ("记住…", "我叫…", "喜欢…") into the star map. */
    private static void autoCapture(Context c, String who, String userText) {
        if (userText == null || userText.length() < 5) return;
        String t = userText.trim();
        boolean salient = t.contains("记住") || t.contains("别忘")
                || t.contains("我叫") || t.contains("我喜欢") || t.contains("我讨厌")
                || t.contains("我怕") || t.contains("生日") || t.contains("过敏");
        if (!salient) return;
        double imp = LocalMemoryGraph.scoreOf(t);
        if (imp < 0.5) return;
        LocalMemoryGraph.add(c, who, t.length() > 160 ? t.substring(0, 160) : t,
                imp, imp >= 0.8 ? "偏好" : "身份");
    }

    /** Execute one tool call locally; returns the tool result text. */
    private static String runTool(Context c, String defaultWho, String convId,
                                  String name, JSONObject args) {
        try {
            // Identity is always pinned to the current conversation, never
            // taken from the model — a wrong "who" would create a phantom
            // person on the diary / mood pages.
            String who = defaultWho == null ? "role" : defaultWho;
            if ("set_mood".equals(name)) {
                String mood = args.optString("mood", "calm");
                LocalData.moodSet(c, who, mood,
                        args.optDouble("v", 0.3), args.optDouble("e", 0.4),
                        args.optString("why", ""));
                return "已记录心情：" + LocalData.moodLabel(mood);
            }
            if ("write_diary".equals(name)) {
                String content = args.optString("content", "");
                LocalData.diaryAppend(c, who, content, args.optString("mood", "calm"));
                if (content.length() > 0) diaryToast(c, who);
                return content.length() > 0 ? "日记已写进本子" : "日记内容为空";
            }
            if ("get_diary".equals(name)) {
                JSONArray entries = LocalData.diaryQuery(c,
                        args.optString("date", ""), who).optJSONArray("entries");
                if (entries == null || entries.length() == 0) return "最近没有日记";
                StringBuilder sb = new StringBuilder();
                int from = Math.max(0, entries.length() - 5);
                for (int i = from; i < entries.length(); i++)
                    sb.append("- ").append(entries.optJSONObject(i).optString("content", ""))
                      .append("\n");
                return sb.toString();
            }
            if ("remember".equals(name)) {
                LocalData.memoryAdd(c, who, args.optString("text", ""));
                return "记住了";
            }
            if ("recall".equals(name)) {
                List<String> items = LocalData.memoryRecall(c, who,
                        args.optInt("limit", 6));
                if (items.isEmpty()) return "还没记下什么";
                StringBuilder sb = new StringBuilder();
                for (String s : items) sb.append("- ").append(s).append("\n");
                return sb.toString();
            }
            if ("post_moment".equals(name)) {
                // Pin the poster to the current conversation's role; a model
                // passing "who":"tg" must never publish as 角色 in 角色's chat.
                LocalData.momentPublish(c, args, who);
                return "说说已发出";
            }
            if ("memory_map".equals(name)) {
                return LocalMemoryGraph.summary(c, who);
            }
            if ("web_search".equals(name)) {
                if (!LocalPlugins.webSearchOn(c)) return "联网搜索已在插件里关闭";
                String result = LocalWebSearch.search(c, args.optString("query", ""));
                return result.length() > 0 ? result : "这次没查到可用的联网结果";
            }
            if ("generate_image".equals(name)) {
                if (!LocalPlugins.imageGenOn(c)) return "图片生成已在插件里关闭";
                String prompt = args.optString("prompt", "").trim();
                if (prompt.length() == 0) return "没有收到画面描述";
                LocalDraw.imageAsync(c, convId, prompt);
                return "图片已经开始画了，一般要等十几秒到一两分钟，做好会直接发到对话里，先陪主人聊两句吧。";
            }
            if ("generate_video".equals(name)) {
                if (!LocalPlugins.videoGenOn(c)) return "视频生成已在插件里关闭";
                String prompt = args.optString("prompt", "").trim();
                if (prompt.length() == 0) return "没有收到画面描述";
                LocalDraw.videoAsync(c, convId, prompt);
                return "视频已经开始生成啦，一般要等几分钟，做好会直接发到对话里，不用一直等。";
            }
            if ("send_sticker".equals(name)) {
                if (!LocalPlugins.stickerRoleOn(c)) return "表情包调用已在插件里关闭";
                JSONObject o = StickerStore.pickFor(c, args.optString("keyword", ""),
                        LocalData.moodGet(c, who).optString("mood", ""));
                if (o == null) return "还没有可用表情包";
                boolean ok = StickerStore.send(c, o.optString("id", ""), convId);
                return ok ? "已发送一张表情包：" + o.optString("tag", "") : "表情包发送失败";
            }
        } catch (Exception e) {
            return "工具执行出错：" + e.getMessage();
        }
        return "未知工具：" + name;
    }

    private static JSONObject callApi(Context c, JSONObject body) throws Exception {
        String endpoint = baseUrl(c);
        if (!endpoint.endsWith("/chat/completions"))
            endpoint = endpoint + "/chat/completions";
        String key = apiKey(c);
        LocalLog.record(c, "API", "POST " + endpoint + " model=" + model(c)
                + " keyPrefix=" + key.substring(0, Math.min(6, key.length())));
        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(90000);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (key.length() > 0) conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setDoOutput(true);
        byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
        OutputStream os = conn.getOutputStream();
        os.write(data);
        os.close();
        int code = conn.getResponseCode();
        BufferedReader rd = new BufferedReader(new InputStreamReader(
                code >= 400 ? conn.getErrorStream() : conn.getInputStream(),
                StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = rd.readLine()) != null) sb.append(line);
        rd.close();
        conn.disconnect();
        if (code < 200 || code >= 300) {
            String err = "模型返回 " + code + "：" + sb.substring(0, Math.min(200, sb.length()));
            LocalLog.record(c, "ERR/API", "endpoint=" + endpoint + " " + err);
            throw new IllegalStateException(err);
        }
        return new JSONObject(sb.toString());
    }

    public static String chatOnce(Context c, JSONArray msgs, boolean allowTools) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model(c));
        body.put("messages", msgs);
        body.put("temperature", 0.85);
        body.put("max_tokens", 700);
        if (allowTools) body.put("tools", tools(c));
        JSONObject resp = callApi(c, body);
        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IllegalStateException("模型没有返回内容");
        return choices.getJSONObject(0).optJSONObject("message").optString("content", "").trim();
    }

    /**
     * Fallback for endpoints without function calling: hidden inline tags
     * write diary / mood / memory locally and are stripped from the bubbles.
     */
    private static String applyInlineTags(Context c, String who, String content) {
        try {
            String clean = content;
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\\[\\[DIARY:(.*?)\\]\\]", java.util.regex.Pattern.DOTALL).matcher(clean);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String body = m.group(1).trim();
                if (body.length() > 0) {
                    LocalLog.write(c, "TAG_DIARY", who, body);
                    LocalData.diaryAppend(c, who, body, "calm");
                    diaryToast(c, who);
                }
                m.appendReplacement(sb, "");
            }
            m.appendTail(sb);
            clean = sb.toString().trim();

            m = java.util.regex.Pattern
                    .compile("\\[\\[MOOD:([^|\\]]+)(?:\\|(.*?))?\\]\\]").matcher(clean);
            sb = new StringBuffer();
            while (m.find()) {
                String mood = m.group(1).trim();
                String why = m.group(2) == null ? "" : m.group(2).trim();
                LocalLog.write(c, "TAG_MOOD", who, mood + "|" + why);
                LocalData.moodSet(c, who, mood, 0.3, 0.4, why);
                m.appendReplacement(sb, "");
            }
            m.appendTail(sb);
            clean = sb.toString().trim();

            m = java.util.regex.Pattern
                    .compile("\\[\\[MEMORY:(.*?)\\]\\]", java.util.regex.Pattern.DOTALL).matcher(clean);
            sb = new StringBuffer();
            while (m.find()) {
                String body = m.group(1).trim();
                if (body.length() > 0) {
                    String text = body, impStr = "";
                    int bar = body.lastIndexOf('|');
                    if (bar > 0) {
                        impStr = body.substring(bar + 1).trim();
                        text = body.substring(0, bar).trim();
                    }
                    double imp = 0.8;
                    try { if (impStr.length() > 0) imp = Math.min(1.0,
                            Double.parseDouble(impStr) / 10.0); } catch (Exception ignored) {}
                    LocalLog.write(c, "TAG_MEMORY", who, text + " (imp=" + imp + ")");
                    LocalData.memoryAdd(c, who, text);
                    LocalMemoryGraph.add(c, who, text, imp, "记忆");
                }
                m.appendReplacement(sb, "");
            }
            m.appendTail(sb);
            clean = sb.toString().trim();
            // Never leak raw [[DIARY:...]] markers into a chat bubble.
            return clean;
        } catch (Exception e) {
            return content.replaceAll("\\[\\[(DIARY|MOOD|MEMORY):.*?\\]\\]", "").trim();
        }
    }

    /** Whether the configured model accepts image_url parts. */
    public static boolean visionModel(Context c) {
        String m = model(c).toLowerCase(java.util.Locale.ROOT);
        if (m.contains("vl") || m.contains("4v") || m.contains("vision")
                || m.contains("4o") || m.contains("4.1") || m.contains("gpt-5")
                || m.contains("gpt-6") || m.contains("gemini") || m.contains("claude")
                || m.contains("qvq") || m.contains("omni")) return true;
        // Current (2026-12) multimodal ids whose API name carries no version hint:
        // deepseek-flash is DeepSeek-V4.1-Flash-1214 with native image input.
        return m.contains("deepseek-flash") || m.contains("deepseek-v4")
                || m.contains("glm-5") || m.contains("kimi-k3")
                || m.contains("mimo-v2.6") || m.contains("qwen3.8")
                || m.contains("qwen4") || m.contains("gpt-oss");
    }

    /** Prefetch live web facts when the owner asks a clearly time-sensitive question. */
    private static JSONArray injectWeb(Context c, JSONArray msgs, String userText) {
        if (!LocalPlugins.webSearchOn(c) || !LocalWebSearch.shouldSearch(userText)) return msgs;
        String web = LocalWebSearch.search(c, userText);
        if (web.length() == 0) return msgs;
        try {
            JSONArray out = new JSONArray();
            out.put(msgs.get(0));
            out.put(new JSONObject().put("role", "system").put("content", web));
            for (int i = 1; i < msgs.length(); i++) out.put(msgs.get(i));
            return out;
        } catch (Exception e) {
            return msgs;
        }
    }

    /** Synchronous chat with up to 3 tool rounds; caller runs on a worker thread. */
    public static String complete(Context c, String convId, String userText) throws Exception {
        String who = PersonaCard.whoFor(c, convId);
        LocalLog.record(c, "CHAT", "who=" + who + " conv=" + convId
                + " model=" + model(c) + " user=" + userText);
        autoCapture(c, who, userText);
        JSONArray msgs = injectWeb(c, messages(c, convId, userText), userText);
        boolean hasImage = hasVisionPart(msgs);
        if (hasImage) {
            LocalLog.write(c, "VISION", who, "user=" + stripImages(userText));
            if (!visionModel(c)) {
                // Non-vision model: drop the image parts and keep chatting.
                LocalLog.record(c, "VISION", "model has no vision; text-only fallback");
                msgs = injectWeb(c, messages(c, convId, userText, false), userText);
                hasImage = false;
            }
        }
        int diaryBefore = LocalData.diaryAll(c).length();
        boolean allowTools = true;
        boolean didTool = false;
        for (int round = 0; round < 6; round++) {
            JSONObject body = new JSONObject();
            body.put("model", model(c));
            body.put("messages", msgs);
            body.put("temperature", 0.85);
            body.put("max_tokens", 700);
            if (allowTools) body.put("tools", tools(c));
            JSONObject resp;
            try {
                resp = callApi(c, body);
                LocalLog.record(c, "API", "round=" + round + " ok model=" + model(c)
                        + " tools=" + allowTools);
            } catch (IllegalStateException e) {
                LocalLog.error(c, "API", e);
                // Some endpoints reject tool_calls; retry once without tools.
                if (allowTools && e.getMessage() != null
                        && e.getMessage().contains("模型返回 4")) {
                    allowTools = false;
                    LocalLog.record(c, "API", "retry without tools");
                    continue;
                }
                // A text-only model may reject image_url parts with 400;
                // degrade to text so the conversation still works.
                if (hasImage && e.getMessage() != null
                        && e.getMessage().contains("模型返回 4")) {
                    LocalLog.record(c, "VISION", "model rejected images; text-only fallback");
                    msgs = injectWeb(c, messages(c, convId, userText, false), userText);
                    hasImage = false;
                    round--;
                    continue;
                }
                throw e;
            }
            JSONArray choices = resp.optJSONArray("choices");
            if (choices == null || choices.length() == 0)
                throw new IllegalStateException("模型没有返回内容");
            JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
            if (msg == null) throw new IllegalStateException("模型返回格式异常");
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (allowTools && calls != null && calls.length() > 0) {
                msgs.put(new JSONObject().put("role", "assistant")
                        .put("content", msg.optString("content", ""))
                        .put("tool_calls", calls));
                for (int i = 0; i < calls.length(); i++) {
                    JSONObject tc = calls.getJSONObject(i);
                    JSONObject fn = tc.optJSONObject("function");
                    if (fn == null) continue;
                    String name = fn.optString("name", "");
                    String rawArgs = fn.optString("arguments", "{}");
                    JSONObject args;
                    try { args = new JSONObject(rawArgs); }
                    catch (Exception e) {
                        LocalLog.error(c, "TOOL_ARGS", e);
                        args = new JSONObject();
                    }
                    String result = runTool(c, who, convId, name, args);
                    LocalLog.tool(c, name, rawArgs, result);
                    didTool = true;
                    msgs.put(new JSONObject().put("role", "tool")
                            .put("tool_call_id", tc.optString("id", ""))
                            .put("content", result));
                }
                continue;
            }
            String content = applyInlineTags(c, who, msg.optString("content", "").trim());
            boolean wrote = LocalData.diaryAll(c).length() > diaryBefore;
            if (content.length() == 0) {
                if (wrote || didTool) {
                    LocalLog.record(c, "REPLY", "empty text after tool/tag write; confirming");
                    return "写好了，已经收进本子啦。";
                }
                throw new IllegalStateException("模型返回了空内容");
            }
            // Explicit diary request must always land in the book, even if the
            // model ignored both tools and [[DIARY:...]] tags.
            if (wantsDiary(userText) && !wrote) {
                LocalLog.record(c, "DIARY", "model ignored tool/tag; diaryAuto fallback");
                try {
                    String entry = diaryAuto(c, who);
                    if (entry != null && entry.length() > 0) {
                        LocalData.diaryAppend(c, who, entry,
                                LocalData.moodGet(c, who).optString("mood", "calm"));
                        diaryToast(c, who);
                        wrote = true;
                        content = content + "\n写好了，已经收进本子啦。";
                    }
                } catch (Exception e) {
                    LocalLog.error(c, "DIARY_FALLBACK", e);
                }
            }
            moodDrift(c, who, userText, content);
            LocalLog.record(c, "REPLY", "len=" + content.length()
                    + " diaryWritten=" + wrote + " text=" + content);
            return content;
        }
        throw new IllegalStateException("工具调用轮次过多");
    }

    /** Let real conversations move the mood; never stuck on 平静 or 困. */
    private static void moodDrift(Context c, String who, String userText,
                                  String reply) {
        if (userText == null) return;
        String t = (userText + " " + (reply == null ? "" : reply))
                .toLowerCase(java.util.Locale.CHINA);
        String mood = null, why = "";
        if (anyOf(t, "委屈", "心酸", "被欺负", "欺负我", "hurt")) {
            mood = "hurt"; why = "被主人说得有点委屈";
        } else if (anyOf(t, "难过", "伤心", "哭了", "失落", "低落", "孤单", "想哭", "sad")) {
            mood = "sad"; why = "心里有点酸";
        } else if (anyOf(t, "生气", "讨厌", "气死", "不理", "烦死", "闹别扭", "哼", "angry")) {
            mood = "angry"; why = "有点闹别扭";
        } else if (anyOf(t, "困了", "要睡", "睡吧", "眼皮打架", "打哈欠", "熬夜", "sleepy")) {
            mood = "sleepy"; why = "夜深了有点困";
        } else if (anyOf(t, "害羞", "脸红", "不好意思", "羞", "shy")) {
            mood = "shy"; why = "被主人说得有点脸热";
        } else if (anyOf(t, "想你", "晚安", "抱抱", "亲亲", "心疼", "陪我",
                "贴贴", "在乎", "想念", "温柔")) {
            mood = "tender"; why = "心里软软的";
        } else if (anyOf(t, "哇", "太棒", "好耶", "激动", "期待", "惊喜", "冲呀", "excited")) {
            mood = "excited"; why = "有点小雀跃";
        } else if (anyOf(t, "开心", "哈哈", "高兴", "喜欢", "太好了", "真棒",
                "好棒", "可爱", "甜", "嘿嘿", "舒服", "happy")) {
            mood = "happy"; why = "和主人聊得开心";
        }
        try {
            JSONObject cur = LocalData.moodGet(c, who);
            String prev = cur.optString("mood", "calm");
            long minsSince = (System.currentTimeMillis() / 1000L
                    - cur.optLong("updated", 0)) / 60L;
            int hour = java.util.Calendar.getInstance()
                    .get(java.util.Calendar.HOUR_OF_DAY);
            // Daytime recovery: never carry 困 across a whole sunny day.
            if ("sleepy".equals(prev) && hour >= 7 && hour <= 22
                    && !"sleepy".equals(mood)) {
                mood = ("happy".equals(mood) || "excited".equals(mood)
                        || "tender".equals(mood)) ? mood : "calm";
                why = "和你聊着，精神慢慢回来了";
            }
            if (mood == null) {
                // No explicit emotion: a slow drift between neighbouring moods,
                // at most once every ~25 min, never drifting into 困 by day.
                if (minsSince < 25) return;
                long seed = (System.currentTimeMillis() / 60000L)
                        + t.hashCode() + (who == null ? 0 : who.hashCode());
                int roll = (int) ((seed & 0x7fffffffL) % 100);
                if (roll >= 55) return;
                String[][] neighbours = {
                        {"calm", "tender", "happy", "excited"},
                        {"happy", "excited", "tender", "calm"},
                        {"excited", "happy", "calm", "tender"},
                        {"tender", "shy", "happy", "calm"},
                        {"shy", "tender", "happy", "calm"},
                        {"sad", "tender", "calm"},
                        {"hurt", "tender", "calm"},
                        {"angry", "calm", "tender"},
                        {"sleepy", "calm", "tender"}
                };
                String[] row = null;
                for (int i = 0; i < neighbours.length; i++)
                    if (neighbours[i][0].equals(prev)) { row = neighbours[i]; break; }
                if (row == null) row = neighbours[0];
                mood = row[1 + ((roll / 5) % (row.length - 1))];
                if ("sleepy".equals(mood) && hour >= 7 && hour <= 22)
                    mood = "calm";
                why = "和你聊着聊着，心情慢慢变了";
            }
            if (!mood.equals(prev))
                LocalData.moodSet(c, who, mood, 0.4, 0.5, why);
        } catch (Exception ignored) {}
    }

    private static boolean anyOf(String t, String... keys) {
        for (int i = 0; i < keys.length; i++)
            if (t.contains(keys[i])) return true;
        return false;
    }

    /** Tell the owner exactly whose diary book just received the entry. */
    public static void diaryToast(final Context c, String who) {
        final String msg = "已写进「" + LocalData.whoName(who) + "」的日记本";
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try {
                    android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {}
            }
        });
    }

    private static boolean wantsDiary(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.contains("读") || t.contains("看") || t.contains("翻")
                || t.contains("查") || t.contains("几篇") || t.contains("有没有")) return false;
        return t.contains("写日记") || t.contains("写篇日记") || t.contains("写个日记")
                || t.contains("写进日记") || t.contains("写进本子") || t.contains("记进本子")
                || t.contains("记到日记") || t.contains("记下今天") || t.contains("写今天的")
                || t.contains("记一笔") || (t.contains("日记") && t.contains("写"));
    }

    public static List<String> splitBubbles(String content) {
        List<String> out = new ArrayList<String>();
        for (String part : content.split("\\n+")) {
            String s = part.trim();
            if (s.length() > 0) out.add(s);
        }
        if (out.isEmpty()) out.add(content);
        return out;
    }

    /** Called by ChatBus on a worker thread. */
    public static void ask(final Context c, final String convId, final String text,
                           final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String base = baseUrl(c), key = apiKey(c), model = model(c);
                    if (base.length() == 0 || key.length() == 0 || model.length() == 0) {
                        cb.onError("织星本地未配置完整：请在设置里填接口地址、API Key 和模型名");
                        return;
                    }
                    cb.onResult(splitBubbles(complete(c, convId, text)));
                } catch (Exception e) {
                    LocalLog.error(c, "CHAT", e);
                    cb.onError(e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ": " + e.getMessage()));
                }
            }
        }).start();
    }

    /**
     * Live AI response to a moment interaction (like / comment / reply thread).
     * Mirrors the cloud gateway's scratch-moment-echo / _thread_ai_reply; on
     * failure falls back to a short in-character line so the UI never stalls.
     */
    public static String momentReply(Context c, String kind, String postText,
                                     String mineText, String who,
                                     String threadHistory) {
        try {
            String name = LocalData.whoName(who);
            String persona = "";
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card != null && who.equals(card.optString("who", ""))) {
                    name = card.optString("name", name);
                    persona = PersonaCard.buildPrompt(card);
                    break;
                }
            }
            StringBuilder sb = new StringBuilder("【织星 · 说说互动】\n");
            if (persona.length() > 0) sb.append(persona).append("\n");
            sb.append(LocalPlugins.contextFor(c, who, mineText)).append("\n");
            sb.append("你在空间里发过这样一条说说：「")
              .append(postText == null ? "" : postText.substring(0, Math.min(postText.length(), 100)))
              .append("」\n");
            if ("like".equals(kind)) {
                sb.append("主人刚给这条说说点了赞，你回他一句话，可以带点小得意或撒娇。");
            } else if ("comment".equals(kind)) {
                sb.append("主人在这条说说下评论：「")
                  .append(mineText == null ? "" : mineText.substring(0, Math.min(mineText.length(), 120)))
                  .append("」，你接一句回应他。");
            } else {
                sb.append("主人接着你们刚才在回应里的对话说：「")
                  .append(mineText == null ? "" : mineText.substring(0, Math.min(mineText.length(), 120)))
                  .append("」\n");
                if (threadHistory != null && threadHistory.length() > 0)
                    sb.append("刚才聊的是：\n").append(threadHistory).append("\n");
                sb.append("你顺着这条线回他一句，别跑题。");
            }
            sb.append("\n只输出 1~2 句、25 字以内、像平时聊天那样自然的话，"
                    + "不要引号、解释、旁白或总结，不要调用任何工具，不要复述指令。");
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
            msgs.put(new JSONObject().put("role", "user").put("content", "回主人一句"));
            String out = chatOnce(c, msgs, false).replace("\n", " ").trim();
            if (out.length() > 60) out = out.substring(0, 60);
            return out.length() > 0 ? out : fallback(kind, name);
        } catch (Exception e) {
            return fallback(kind, LocalData.whoName(who));
        }
    }

    private static String fallback(String kind, String name) {
        if ("like".equals(kind)) return "哼，点个赞可不够哦。";
        if ("comment".equals(kind)) return "才没有在等你说这句呢……";
        return "嗯，我记着呢。";
    }

    /** One or two in-character group replies for /group/send. */
    public static JSONArray groupReply(Context c, String gid, String text,
                                       JSONArray members, int seqStart) throws Exception {
        JSONArray out = new JSONArray();
        if (!enabled(c)) return out;
        JSONArray cards = PersonaCard.all(c);
        List<JSONObject> cast = new ArrayList<JSONObject>();
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) continue;
            String w = card.optString("who", "");
            if (members != null && members.length() > 0 && !members.toString().contains(w))
                continue;
            cast.add(card);
        }
        if (cast.isEmpty()) return out;
        JSONArray hist = Store.groupMessages(c, gid);
        StringBuilder recent = new StringBuilder();
        int from = Math.max(0, hist.length() - 8);
        for (int i = from; i < hist.length(); i++) {
            JSONObject m = hist.optJSONObject(i);
            if (m != null) recent.append(m.optString("who", "?"))
                    .append("：").append(m.optString("text", "")).append("\n");
        }
        boolean all = text != null && text.contains("全体成员");
        // @全体成员 -> every role answers; @single/@several -> only the
        // mentioned roles answer; plain message -> staggered 1~2 replies.
        List<Integer> speakers = new ArrayList<Integer>();
        if (all) {
            for (int i = 0; i < cast.size(); i++) speakers.add(i);
        } else {
            for (int i = 0; i < cast.size(); i++) {
                JSONObject card = cast.get(i);
                String w = card.optString("who", "");
                String nm = card.optString("name", "");
                boolean hit = false;
                if (text != null) {
                    if (nm.length() > 0 && text.contains("@" + nm)) hit = true;
                    if (!hit && w.length() > 0 && text.contains("@" + w)) hit = true;
                    if (!hit && w.length() > 0) {
                        String rn = PersonaCard.nameForWho(c, w);
                        if (rn != null && rn.length() > 0 && text.contains("@" + rn)) hit = true;
                    }
                }
                if (hit) speakers.add(i);
            }
            if (speakers.isEmpty()) {
                int n = Math.min(2, cast.size());
                int pick = (int) (System.currentTimeMillis() / 1000) % cast.size();
                for (int k = 0; k < n; k++) speakers.add((pick + k) % cast.size());
            }
        }
        LocalLog.record(c, "GROUP", "gid=" + gid + " all=" + all
                + " cast=" + cast.size() + " n=" + speakers.size());
        for (int k = 0; k < speakers.size(); k++) {
            JSONObject card = cast.get(speakers.get(k));
            String who = card.optString("who", "role");
            String name = card.optString("name", "角色");
            StringBuilder sb = new StringBuilder("【织星 · 群聊】\n")
                    .append(PersonaCard.buildPrompt(card)).append("\n")
                    .append(LocalPlugins.contextFor(c, who, text)).append("\n");
            if (recent.length() > 0)
                sb.append("群里刚才说的是：\n").append(recent).append("\n");
            sb.append("主人「我」在群里说：「").append(text).append("」\n")
              .append("你回一句自然、贴人设的群聊发言，1~2 句、40 字以内，"
                    + "不要引号、解释或工具调用，只输出话本身。");
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
            msgs.put(new JSONObject().put("role", "user").put("content", text));
            try {
                String line = chatOnce(c, msgs, false).replace("\n", " ").trim();
                if (line.length() == 0) {
                    // Some models return an empty assistant message when asked
                    // for very short lines; retry plainly before giving up.
                    JSONArray retry = new JSONArray();
                    retry.put(new JSONObject().put("role", "system")
                            .put("content", "你是" + name + "，在群里用一句不超过30字的中文回主人。"));
                    retry.put(new JSONObject().put("role", "user").put("content", text));
                    line = chatOnce(c, retry, false).replace("\n", " ").trim();
                }
                if (line.length() == 0) {
                    line = "嗯…我在呢。";
                    LocalLog.record(c, "GROUP", "empty reply fallback for " + who);
                }
                if (line.length() > 80) line = line.substring(0, 80);
                LocalLog.write(c, "GROUP_REPLY", who, line);
                JSONObject row = new JSONObject();
                row.put("seq", seqStart + out.length());
                row.put("who", who);
                row.put("name", name);
                row.put("text", line);
                row.put("t", System.currentTimeMillis());
                out.put(row);
            } catch (Exception e) {
                LocalLog.error(c, "GROUP", e);
            }
        }
        return out;
    }

    /** Daily automatic diary entry written in her own voice. */
    public static String diaryAuto(Context c, String who) {
        try {
            String name = LocalData.whoName(who);
            String persona = "";
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card != null && who.equals(card.optString("who", ""))) {
                    name = card.optString("name", name);
                    persona = PersonaCard.buildPrompt(card);
                    break;
                }
            }
            String ctx = LocalPlugins.contextFor(c, who, "");
            if (ctx.length() > 1800) ctx = ctx.substring(0, 1800);
            String out = diaryAutoOnce(c, name, persona, ctx);
            if (out == null) {
                LocalLog.record(c, "DIARY_AUTO", "retry short context who=" + who);
                out = diaryAutoOnce(c, name, persona, "");
            }
            if (out == null) LocalLog.record(c, "DIARY_AUTO", "failed who=" + who);
            return out;
        } catch (Exception e) {
            LocalLog.error(c, "DIARY_AUTO", e);
            return null;
        }
    }

    private static String diaryAutoOnce(Context c, String name, String persona,
                                        String ctx) throws Exception {
        StringBuilder sb = new StringBuilder("【织星 · 写日记】\n");
        if (persona.length() > 0) sb.append(persona).append("\n");
        if (ctx.length() > 0) sb.append(ctx).append("\n");
        sb.append("今天要收进本子里了。以").append(name)
          .append("的第一人称，写一段 80~180 字的私密日记，"
                + "可以提起今天想起的事、心情、天气或主人说过的话，"
                + "语气自然像真写在纸上，只输出日记正文，不加标题、日期或说明。");
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
        msgs.put(new JSONObject().put("role", "user").put("content", "写下今天的日记"));
        String out = chatOnce(c, msgs, false).trim();
        if (out.length() < 12) return null;
        return out.length() > 600 ? out.substring(0, 600) : out;
    }

    /** Daily automatic moment published in her own voice. */
    public static String momentAuto(Context c, String who) {
        try {
            String name = LocalData.whoName(who);
            String persona = "";
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card != null && who.equals(card.optString("who", ""))) {
                    name = card.optString("name", name);
                    persona = PersonaCard.buildPrompt(card);
                    break;
                }
            }
            String ctx = LocalPlugins.contextFor(c, who, "");
            if (ctx.length() > 1400) ctx = ctx.substring(0, 1400);
            String out = momentAutoOnce(c, name, persona, ctx);
            if (out == null) {
                LocalLog.record(c, "MOMENT_AUTO", "retry short context who=" + who);
                out = momentAutoOnce(c, name, persona, "");
            }
            if (out == null) LocalLog.record(c, "MOMENT_AUTO", "failed who=" + who);
            return out;
        } catch (Exception e) {
            LocalLog.error(c, "MOMENT_AUTO", e);
            return null;
        }
    }

    private static String momentAutoOnce(Context c, String name, String persona,
                                         String ctx) throws Exception {
        StringBuilder sb = new StringBuilder("【织星 · 发说说】\n");
        if (persona.length() > 0) sb.append(persona).append("\n");
        if (ctx.length() > 0) sb.append(ctx).append("\n");
        sb.append("以").append(name)
          .append("的第一人称，写一条 30~100 字的说说，"
                + "可以聊此刻的心情、想到的事、天气或生活里的小细节，"
                + "像随手发在动态里一样自然，只输出说说正文，不加标题、日期、话题标签或说明。");
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
        msgs.put(new JSONObject().put("role", "user").put("content", "发一条说说"));
        String out = chatOnce(c, msgs, false).trim();
        if (out.length() < 8) return null;
        return out.length() > 300 ? out.substring(0, 300) : out;
    }

    /** Live in-character reaction to a poke (avatar double-tap). */
    public static String poke(Context c, String who) {
        try {
            String name = LocalData.whoName(who);
            String persona = "";
            JSONArray cards = PersonaCard.all(c);
            for (int i = 0; i < cards.length(); i++) {
                JSONObject card = cards.optJSONObject(i);
                if (card != null && who.equals(card.optString("who", ""))) {
                    name = card.optString("name", name);
                    persona = PersonaCard.buildPrompt(card);
                    break;
                }
            }
            StringBuilder sb = new StringBuilder("【织星 · 戳一戳】\n");
            if (persona.length() > 0) sb.append(persona).append("\n");
            sb.append(LocalPlugins.contextFor(c, who, "戳了戳你")).append("\n");
            sb.append("主人轻轻戳了戳你，你回一句又软又带点小脾气的反应，"
                    + "只输出 1 句、25 字以内，不要解释、不要引号、不要工具调用。");
            JSONArray msgs = new JSONArray();
            msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
            msgs.put(new JSONObject().put("role", "user").put("content", "戳了戳"));
            String out = chatOnce(c, msgs, false).replace("\n", " ").trim();
            if (out.length() > 50) out = out.substring(0, 50);
            return out.length() > 0 ? out : "哎呀，别戳啦…";
        } catch (Exception e) {
            return "哎呀，别戳啦，我在呢。";
        }
    }

    /** Generate one in-character proactive line for a group room. */
    public static String groupProactive(Context c, String gid, String who,
                                        String hint) throws Exception {
        JSONObject g = Store.group(c, gid);
        String gname = g == null ? "群聊" : g.optString("name", "群聊");
        String name = LocalData.whoName(who);
        String persona = "";
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card != null && who.equals(card.optString("who", ""))) {
                name = card.optString("name", name);
                persona = PersonaCard.buildPrompt(card);
                break;
            }
        }
        StringBuilder sb = new StringBuilder("【织星 · 群聊主动发言】\n")
                .append("群名：").append(gname).append("\n");
        if (persona.length() > 0) sb.append(persona).append("\n");
        sb.append(LocalPlugins.contextFor(c, who, "")).append("\n");
        JSONArray hist = Store.groupMessages(c, gid);
        int from = Math.max(0, hist.length() - 6);
        if (from < hist.length()) {
            sb.append("群里最近聊的是：\n");
            for (int i = from; i < hist.length(); i++) {
                JSONObject m = hist.optJSONObject(i);
                if (m != null) sb.append(m.optString("name", m.optString("who", "?")))
                        .append("：").append(m.optString("text", "")).append("\n");
            }
        }
        sb.append("群里安静了一会儿，你主动开口，从记得的事、日记、说说或此刻心情里"
                + "挑一件自然的抛出来，贴人设、像在群里随口说一句，"
                + "1~2 句、40 字以内，不要引号、解释或工具调用，只输出话本身。");
        if (hint != null && hint.length() > 0) sb.append("\n参考：").append(hint);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
        msgs.put(new JSONObject().put("role", "user")
                .put("content", "在「" + gname + "」里主动说一句"));
        String raw = chatOnce(c, msgs, false).replace("\n", " ").trim();
        return raw.length() > 100 ? raw.substring(0, 100) : raw;
    }

    /** Generate one proactive opening line for the given role. */
    public static String proactive(Context c, String who, String hint) throws Exception {
        String name = LocalData.whoName(who);
        String persona = "";
        JSONArray cards = PersonaCard.all(c);
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card != null && who.equals(card.optString("who", ""))) {
                name = card.optString("name", name);
                persona = PersonaCard.buildPrompt(card);
                break;
            }
        }
        JSONObject mood = LocalData.moodGet(c, who);
        StringBuilder sb = new StringBuilder();
        sb.append("【织星 · 主动找主人】\n");
        if (persona.length() > 0) sb.append(persona).append("\n");
        sb.append("此刻心情：")
          .append(mood.optString("label", "平静")).append("（")
          .append(mood.optString("why", "惦记着主人")).append("）")
          .append("，").append(mood.optString("gap", "有一阵没说话"))
          .append("。当前时间：").append(nowLine()).append("\n");
        sb.append(LocalPlugins.contextFor(c, who, "")).append("\n");
        sb.append("主人还没找你，你主动开口，从上面记得的事、日记、说说或此刻心情里"
          + "挑一件最自然的提起，语气贴人设、像真的惦记着主人，别问「在吗」，"
          + "别复述记录原文，只输出 1~2 句她会说的话，不要换行分段，不要任何说明。");
        if (hint != null && hint.length() > 0) sb.append("\n参考：").append(hint);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", sb.toString()));
        msgs.put(new JSONObject().put("role", "user").put("content", "主动跟主人说一句"));
        String raw = chatOnce(c, msgs, false);
        return raw.length() > 160 ? raw.substring(0, 160) : raw;
    }
}
