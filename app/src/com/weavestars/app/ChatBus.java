package com.weavestars.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Owns the in-flight chat request.
 *
 * The request used to live inside {@code ChatActivity}: leaving the screen
 * destroyed the activity and the answer was dropped on the floor. Now the
 * worker thread belongs here — the answer is written to the local store the
 * moment it arrives, no matter which screen is in front, and the UI is
 * notified afterwards if anybody is still listening.
 */
public final class ChatBus {

    public interface Listener {
        /** The replies are already saved; this only refreshes the screen. */
        void onReply(String convId, java.util.List<String> parts, double seconds);
        void onFail(String convId, String message);
        /** A proactive message was just filed; repaint from the store. */
        void onInbox(String convId);
        /**
         * Any turn just finished, for ANY conversation. Every live chat
         * screen gets this (not just the one whose reply landed) so a screen
         * sitting in the back stack can advance its own queued turns — the
         * transport is global and serial, but the queues live per screen.
         */
        void onTurnDone();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern INTERNAL_LINE = Pattern.compile(
            "^\\s*(?:"
            + "[\\[【(（]\\s*(?:自检|读取日志|查询日志|检索日志|加载日志|"
            + "读取记录|查询记录|调用工具|工具调用|上下文|记忆检索|"
            + "self-check|tool call|thinking|memory)[^\\]】)）]{0,40}"
            + "[\\]】)）]"
            + "|(?:正在)?(?:自检|读取|查询|检索|加载|调用)(?:一下)?"
            + "(?:聊天|历史|今日)?(?:日志|记录|工具|上下文|记忆)"
            + "(?:中|…|\\.\\.\\.)?[。！!]?"
            + ")\\s*$",
            Pattern.CASE_INSENSITIVE);

    private static String busyConv = "";
    private static long busyStart = 0L;
    /**
     * All live chat screens listen, not just one. With a single slot, opening
     * a second conversation replaced the first screen's listener: her reply
     * to conversation A was delivered to B's screen and dropped by the convId
     * check, so A never repainted and its queued turns never advanced.
     */
    private static final java.util.List<Listener> LISTENERS =
            new java.util.ArrayList<Listener>();
    /** Conversation whose chat screen is currently in front, if any. */
    private static volatile String foregroundConv = "";
    /** Main-screen refresh callback (unread badge, conversation list). */
    private static volatile Runnable replyHook;

    private ChatBus() {}

    public static void listen(Listener l) {
        synchronized (LISTENERS) {
            if (!LISTENERS.contains(l)) LISTENERS.add(l);
        }
    }

    public static void unlisten(Listener l) {
        synchronized (LISTENERS) { LISTENERS.remove(l); }
    }

    private static Listener[] listeners() {
        synchronized (LISTENERS) {
            return LISTENERS.toArray(new Listener[LISTENERS.size()]);
        }
    }

    /**
     * A request finished for some conversation. Tell EVERY live screen so a
     * screen waiting in the back stack can advance its own queued turns —
     * only the owning screen repaints (onReply checks the convId), but all
     * of them need the "the line is free now" signal to drain their queues.
     */
    private static void notifyTurnDone() {
        for (Listener l : listeners()) l.onTurnDone();
    }

    /** Called from ChatActivity.onResume / onPause. */
    public static void setForeground(String convId) {
        foregroundConv = convId == null ? "" : convId;
    }

    public static boolean isForeground(String convId) {
        return convId != null && convId.equals(foregroundConv);
    }

    /** A cron / proactive message was just filed; wake whichever screen is up. */
    public static void inboxLanded(final String convId) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                for (Listener l : listeners()) l.onInbox(convId);
                Runnable hook = replyHook;
                if (hook != null) hook.run();
            }
        });
    }

    /** MainActivity registers this to repaint the list when a reply lands. */
    public static void setReplyHook(Runnable r) { replyHook = r; }

    public static boolean busy(String convId) {
        return busyConv.length() > 0 && busyConv.equals(convId);
    }

    /** Any conversation working right now — one request at a time. */
    public static boolean isBusy() {
        return busyConv.length() > 0;
    }

    public static long startedAt() { return busyStart; }

    /**
     * Send one turn. {@code image} may be null; it is uploaded first so the
     * same code path covers text + photo messages.
     */
    public static void send(final Context anyContext, final String convId,
                            final String text, final byte[] image) {
        final Context app = anyContext.getApplicationContext() == null
                ? anyContext : anyContext.getApplicationContext();
        busyConv = convId;
        busyStart = System.currentTimeMillis();

        new Thread(new Runnable() {
            @Override public void run() {
                final int before = Store.messages(app, convId).length();
                String error = null;
                // Every message of the turn; she sends several, the way a
                // person types one thought per bubble.
                java.util.List<String> saved = new java.util.ArrayList<String>();
                try {
                    if (LocalBrain.enabled(app)) {
                        // ChatActivity already filed the owner's line before
                        // calling send(); filing it again gave the model the
                        // same turn twice and made her parrot the user.
                        LocalScheduler.resetStreak(app);
                        final java.util.List<String> localOut =
                                new java.util.ArrayList<String>();
                        final CountDownLatch ll = new CountDownLatch(1);
                        final String[] le = new String[1];
                        String payload = text;
                        if (image != null) {
                            String name = "img_" + Long.toHexString(
                                    System.currentTimeMillis()) + "_"
                                    + Integer.toHexString(
                                            (int) (Math.random() * 0xffff)) + ".jpg";
                            LocalMedia.save(app, name, image);
                            payload = (text == null ? "" : text) + "\n[IMAGE]" + name;
                            LocalLog.record(app, "VISION", "saved " + name
                                    + " bytes=" + image.length);
                        }
                        final String askText = payload;
                        LocalBrain.ask(app, convId, askText,
                                new LocalBrain.Callback() {
                            @Override public void onResult(java.util.List<String> bubbles) {
                                localOut.addAll(bubbles);
                                ll.countDown();
                            }
                            @Override public void onError(String message) {
                                le[0] = message;
                                ll.countDown();
                            }
                        });
                        boolean lok = ll.await(300, TimeUnit.SECONDS);
                        if (!lok) error = "这次等太久了，可能是模型在排队或网络慢，稍后再试。";
                        else if (le[0] != null) error = le[0];
                        else {
                            for (String p : localOut) {
                                String c = clean(p);
                                if (c.length() == 0) continue;
                                saved.addAll(splitBubbles(c));
                            }
                            if (saved.isEmpty()) saved.add("（这次没有回内容）");
                        }
                    } else {
                    String url = Store.url(app);
                    String key = Store.key(app);
                    String user = Store.user(app);
                    // The 角色 角色 must never receive the phone's shared
                    // chat log. Older gateways inject it into EVERY session,
                    // which is what made her answer things said to the other
                    // 角色. New gateways bridge her real Telegram history
                    // instead and ignore this flag entirely.
                    boolean memory = Store.chatlogEnabled(app)
                            && !Store.isTelegramConversation(app, convId)
                            && !Store.isGeminiConversation(app, convId)
                            && !Store.isXiaoqianConversation(app, convId);

                    String attachment = null;
                    if (image != null) {
                        attachment = upload(url, key, image);
                    }

                    final CountDownLatch latch = new CountDownLatch(1);
                    final java.util.List<String> out =
                            new java.util.ArrayList<String>();
                    final String[] err = new String[1];
                    // The server files this turn under the conversation's own
                    // session id, which is not always the local one — see
                    // Store.sessionId.
                    ChatClient.send(url, key, user,
                            Store.sessionId(app, convId), text, attachment,
                            memory, new ChatClient.Callback() {
                        @Override public void onSession(String s) { }
                        @Override public void onText(String t, boolean thinking) {
                            // Reasoning is never shown; "complete" carries the reply.
                        }
                        @Override public void onFinal(java.util.List<String> t) {
                            out.addAll(t);
                        }
                        @Override public void onDone() {
                            latch.countDown();
                        }
                        @Override public void onError(String message) {
                            err[0] = message;
                            latch.countDown();
                        }
                    });
                    // The transport gives up after 90s of silence; this is the
                    // backstop so the screen can never sit on "正在输入" forever.
                    boolean finished = latch.await(150, TimeUnit.SECONDS);
                    if (!finished) {
                        error = "等太久了，先歇一会儿再试";
                    } else if (err[0] != null && err[0].length() > 0) {
                        error = err[0];
                    } else {
                        for (String p : out) {
                            String c = clean(p);
                            if (c.length() == 0) continue;
                            // She often writes one whole reply as several
                            // newline-separated short lines inside a single
                            // SSE part. Show them as the separate bubbles she
                            // meant, like a person sending a burst of messages.
                            saved.addAll(splitBubbles(c));
                        }
                        if (saved.isEmpty()
                                && Store.messages(app, convId).length() <= before) {
                            // Only invent the "no content" chip when nothing
                            // at all landed. Her bubbles are often delivered by
                            // the gateway's own send tool (and pulled by /sync)
                            // before this reply arrives empty — a chip here
                            // would read as a second, fake message.
                            saved.add("（这次没有回内容）");
                        }
                    }
                    }
                } catch (Exception e) {
                    String m = e.getMessage();
                    error = e.getClass().getSimpleName()
                            + (m == null ? "" : ": " + m);
                }

                double seconds = Math.max(0.1,
                        (System.currentTimeMillis() - busyStart) / 1000.0);

                if (error != null) {
                    // Release the single-turn lock: a failed API call used to
                    // leave busyConv set forever, so every later message sat
                    // in sendQueue and never reached the model.
                    busyConv = "";
                    final String friendly = error;
                    MAIN.post(new Runnable() {
                        @Override public void run() {
                            for (Listener l : listeners()) l.onFail(convId, friendly);
                            notifyTurnDone();
                        }
                    });
                    return;
                }

                // Persist first: this survives the screen being gone. Each
                // message keeps its own row, so the chat shows the same burst
                // of bubbles she sent instead of one merged block.
                long now = System.currentTimeMillis();
                int filed = 0;
                for (int i = 0; i < saved.size(); i++) {
                    // /sync may have filed the same answer a moment earlier,
                    // if the socket broke after the words were written.
                    if (Store.appendMessageIfNew(app, convId,
                            saved.get(i), now + i)) filed++;
                }
                StringBuilder joined = new StringBuilder();
                for (String p : saved) {
                    String line = plainSnippet(app, p);
                    if (line.length() == 0) continue;
                    if (joined.length() > 0) joined.append('\n');
                    joined.append(line);
                }
                // The reply may be empty when the gateway's own send tool
                // already delivered it: fall back to the newest stored line so
                // the conversation list and the notification still say
                // something real instead of "[图片]".
                String lastLine = saved.isEmpty() ? ""
                        : plainSnippet(app, saved.get(saved.size() - 1));
                if (lastLine.length() == 0) {
                    JSONArray tail = Store.messages(app, convId);
                    if (tail.length() > 0) {
                        JSONObject o = tail.optJSONObject(tail.length() - 1);
                        if (o != null) lastLine = plainSnippet(app, o.optString("t", ""));
                    }
                }
                final String summary = joined.length() > 0 ? joined.toString()
                        : (lastLine.length() > 0 ? lastLine : "[图片]");
                if (lastLine.length() > 0) {
                    Store.touchConversation(app, convId, lastLine);
                }

                // Off screen (or in another conversation): this is an unread
                // reply, so raise a system notification and badge the list.
                final boolean unseen = !convId.equals(foregroundConv);
                if (unseen) {
                    // Badge only bubbles not already badged by a /sync pull.
                    // The ledger is claimed HERE (not when the row is stored):
                    // a reply seen while the chat was in front earns no badge,
                    // so /sync can still award one after the user leaves.
                    int marked = 0;
                    for (String line : saved) {
                        if (Store.claimUnread(app, convId, line)) {
                            Store.markUnread(app, convId, 1);
                            marked++;
                        }
                    }
                    JSONObject conv = Store.conversation(app, convId);
                    String title = conv == null ? "角色"
                            : conv.optString("title", "角色");
                    if (marked > 0) {
                        Notifier.reply(app, convId, title, summary,
                                Store.unread(app, convId));
                    }
                }
                // Push the finished local reply to the owner's QQ private chat
                // when that conversation's role is bound to a QQbot. Inbound
                // QQ turns bypass ChatBus, so this can never echo back.
                try { QQBotBridge.pushByConv(app, convId, summary); }
                catch (Throwable ignored) {}
                busyConv = "";

                final java.util.List<String> parts = saved;
                final double sec = seconds;
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        for (Listener l : listeners()) l.onReply(convId, parts, sec);
                        Runnable hook = replyHook;
                        if (hook != null) hook.run();
                        notifyTurnDone();
                    }
                });
            }
        }).start();
    }

    private static String upload(String url, String key, byte[] jpeg)
            throws Exception {
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] id = new String[1];
        final String[] err = new String[1];
        ChatClient.uploadImage(url, key, jpeg, new ChatClient.UploadCallback() {
            @Override public void onDone(String name) {
                id[0] = name;
                latch.countDown();
            }
            @Override public void onError(String message) {
                err[0] = message;
                latch.countDown();
            }
        });
        latch.await(150, TimeUnit.SECONDS);
        if (id[0] == null || id[0].length() == 0) {
            throw new Exception(err[0] == null || err[0].length() == 0
                    ? "图片没传上去" : err[0]);
        }
        return id[0];
    }

    /**
     * Turn one reply that she wrote as several short lines into the separate
     * bubbles she intended. Keeps a single line as-is; never splits an image
     * token, a kaomoji-only line, or a reply shorter than two real lines.
     */
    static java.util.List<String> splitBubbles(String text) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (text == null || text.length() == 0) return out;
        String[] lines = text.split("\n");
        java.util.List<String> chunks = new java.util.ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (String ln : lines) {
            String t = ln.trim();
            if (t.length() == 0) continue;
            // An image/attachment line must stay attached to its own bubble.
            boolean special = t.startsWith("[IMAGE]") || t.startsWith("[FILE]")
                    || t.startsWith("[VOICE]") || t.startsWith("[VIDEO]");
            if (cur.length() > 0 && special) {
                chunks.add(cur.toString().trim());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append('\n');
            cur.append(t);
            if (special) {
                chunks.add(cur.toString().trim());
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) chunks.add(cur.toString().trim());
        if (chunks.size() <= 1) {
            out.add(text.trim());
            return out;
        }
        // Merge ultra-short lines (a lone interjection) into the neighbour so
        // we never get a bubble that is just "嗯" or "哦".
        java.util.List<String> merged = new java.util.ArrayList<String>();
        for (String ch : chunks) {
            int cjk = 0;
            for (int k = 0; k < ch.length(); k++) {
                char c = ch.charAt(k);
                if (c >= 0x4e00 && c <= 0x9fff) cjk++;
            }
            if (!merged.isEmpty() && cjk < 2) {
                merged.set(merged.size() - 1,
                        merged.get(merged.size() - 1) + "\n" + ch);
            } else {
                merged.add(ch);
            }
        }
        // Cap the burst: real people send a few, not ten. Fold the tail.
        while (merged.size() > 5) {
            int last = merged.size() - 1;
            merged.set(last - 1, merged.get(last - 1) + "\n" + merged.get(last));
            merged.remove(last);
        }
        out.addAll(merged);
        return out;
    }

    /**
     * Drop the bot's plumbing narration ("【自检】…", "正在读取日志…") so only
     * the real answer reaches the screen.
     */
    public static String clean(String raw) {
        if (raw == null || raw.length() == 0) return "";
        String[] lines = raw.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (INTERNAL_LINE.matcher(lines[i]).matches()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    /**
     * "[IMAGE]2026….png" is a file handle, not a sentence — it has no business
     * in the conversation list or a notification. Show 图片 instead.
     */
    private static String plainSnippet(Context c, String text) {
        if (text == null || text.length() == 0) return "";
        // A reply drawn as a voice bar must not leak its words into the
        // conversation list / notification. Same rule and ratio the chat page
        // uses, applied to the ORIGINAL text before any rewriting.
        if (Store.shouldVoice(c, text)) return "[语音]";
        return text
                .replaceAll("\\[VIDEO\\]\\s*[A-Za-z0-9_.-]+\\.(?:mp4|mkv|webm|mov|avi|m4v)"
                        + "(?:\\|[A-Za-z0-9_.-]+\\.(?:png|jpe?g|webp))?", "视频")
                .replaceAll("\\[IMAGE\\]\\s*[A-Za-z0-9_-]{1,64}"
                        + "\\.(?:png|jpe?g|gif|webp)", "图片")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
