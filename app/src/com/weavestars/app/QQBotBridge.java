package com.weavestars.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Pure-local QQ official bot bridge, supporting multiple bots bound to
 * different persona cards. The phone opens outbound WebSockets to the QQ
 * gateway itself: no public IP, no callback URL, no third-party server.
 *
 * Inbound:  QQ message -> bound persona's local conversation -> LocalBrain ->
 *           reply back to QQ (and filed locally so the app shows the chat).
 * Outbound: local reply / proactive task -> owner's QQ private chat, pushing
 *           only to the QQ account that created the bot.
 *
 * Defaults to the unified official API host; the legacy sandbox host is kept
 * only as a switch for older configurations.
 */
public final class QQBotBridge {
    private QQBotBridge() {}

    public static final String KEY_ON = "qqbot_on";
    public static final String KEY_ENV = "qqbot_env";
    public static final String KEY_BOTS = "qqbot_bots";
    private static final String KEY_GROUPS = "qqbot_groups";

    private static final String TOKEN_URL = "https://api.bot.qq.com/app/getAppAccessToken";
    private static final String PROD_API = "https://api.bot.qq.com";
    private static final String ALT_API = "https://api.sgroup.qq.com";
    private static final String SANDBOX_API = "https://sandbox.api.sgroup.qq.com";
    private static final int INTENTS = 1 << 25; // GROUP_AND_C2C_EVENT
    private static final long PASSIVE_WINDOW = 60 * 60 * 1000L;
    private static final long PUSH_PAUSE = 10 * 60 * 1000L;
    private static final long GROUP_PUSH_GAP = 60 * 1000L;

    public interface Listener { void onStatus(String s); }

    private static volatile String status = "未启动";
    private static volatile Listener listener;
    private static final Map<String, BotRunner> RUNNERS =
            new HashMap<String, BotRunner>();
    private static final Map<String, Long> INBOUND_AT =
            new HashMap<String, Long>();
    private static final Map<String, Long> GROUP_PUSH_AT =
            new HashMap<String, Long>();
    private static final Map<String, Long> GROUP_PAUSED =
            new HashMap<String, Long>();
    private static final Map<String, List<String>> GROUP_CTX =
            new HashMap<String, List<String>>();
    private static final Map<String, Long> GROUP_LAST_SPEAK =
            new HashMap<String, Long>();
    private static final Map<String, Integer> GROUP_MSG_SINCE =
            new HashMap<String, Integer>();
    private static final long GROUP_SPEAK_COOLDOWN = 3 * 60 * 1000L;
    private static final int GROUP_SPEAK_EVERY = 4;
    private static volatile Thread supervisor;
    private static volatile Context appCtx;
    private static final Object WRITE_LOCK = new Object();

    private static final ExecutorService DISPATCH = Executors.newCachedThreadPool(
            new ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread th = new Thread(r, "weavestars-qqbot-msg");
                    th.setDaemon(true);
                    return th;
                }
            });

    public static void setListener(Listener l) { listener = l; }
    public static String status() { return status; }

    private static void setStatus(String s) {
        status = s;
        Listener l = listener;
        if (l != null) {
            try { l.onStatus(s); } catch (Throwable ignored) {}
        }
    }

    /** Single-line short excerpt for diagnostics (never logs secrets). */
    private static String brief(String s) {
        String t = s == null ? "" : s.replace("\r", " ").replace("\n", "\\n").trim();
        return t.length() > 80 ? t.substring(0, 80) + "…" : t;
    }

    private static String groupKey(String appId, String gid) {
        return appId + "|" + gid;
    }

    private static JSONObject groupMap(Context c) {
        try { return new JSONObject(Store.p(c).getString(KEY_GROUPS, "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    private static void rememberGroup(Context c, String appId, String gid) {
        if (gid.length() == 0) return;
        try {
            JSONObject o = groupMap(c);
            String k = groupKey(appId, gid);
            if (!o.has(k)) {
                o.put(k, true);
                Store.p(c).edit().putString(KEY_GROUPS, o.toString()).apply();
            }
        } catch (Exception ignored) {}
    }

    private static void setGroupActive(Context c, String appId, String gid,
                                       boolean on) {
        if (gid.length() == 0) return;
        try {
            JSONObject o = groupMap(c);
            o.put(groupKey(appId, gid), on);
            Store.p(c).edit().putString(KEY_GROUPS, o.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Last few group lines, used as context only — never stored as her memory. */
    private static List<String> groupContext(String key) {
        synchronized (GROUP_CTX) {
            List<String> lines = GROUP_CTX.get(key);
            if (lines == null) {
                lines = new ArrayList<String>();
                GROUP_CTX.put(key, lines);
            }
            while (lines.size() >= 6) lines.remove(0);
            return lines;
        }
    }

    /**
     * Full-mode speaking rule: direct @ / role name / app name always
     * answers; otherwise she joins in at most once every 4 ordinary
     * messages with a 3-minute cooldown per group, so she chats without
     * spamming. Returns null when she should reply, else a skip reason.
     */
    private static String groupSpeakVerdict(Context c, String content,
                                            String who, String ctxKey,
                                            JSONObject d) {
        boolean direct = content.contains("<@") || content.contains("织星");
        if (!direct && d != null) {
            JSONArray mentions = d.optJSONArray("mentions");
            if (mentions != null) {
                for (int i = 0; i < mentions.length(); i++) {
                    JSONObject m = mentions.optJSONObject(i);
                    if (m != null && m.optBoolean("is_you", false)) {
                        direct = true;
                        break;
                    }
                }
            }
        }
        if (!direct) {
            try {
                JSONArray cards = PersonaCard.all(c);
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.optJSONObject(i);
                    if (card == null || !who.equals(card.optString("who", ""))) continue;
                    String name = card.optString("name", "");
                    if (name.length() >= 2 && content.contains(name)) {
                        direct = true;
                        break;
                    }
                }
            } catch (Exception ignored) {}
        }
        long now = System.currentTimeMillis();
        synchronized (GROUP_CTX) {
            if (direct) {
                GROUP_LAST_SPEAK.put(ctxKey, now);
                GROUP_MSG_SINCE.put(ctxKey, 0);
                return null;
            }
            Long last = GROUP_LAST_SPEAK.get(ctxKey);
            Integer since = GROUP_MSG_SINCE.get(ctxKey);
            int count = (since == null ? 0 : since) + 1;
            if (count < GROUP_SPEAK_EVERY) {
                GROUP_MSG_SINCE.put(ctxKey, count);
                return "gap " + count + "/" + GROUP_SPEAK_EVERY;
            }
            if (last != null && now - last < GROUP_SPEAK_COOLDOWN) {
                GROUP_MSG_SINCE.put(ctxKey, count);
                return "cooldown " + ((GROUP_SPEAK_COOLDOWN - (now - last)) / 1000) + "s";
            }
            GROUP_MSG_SINCE.put(ctxKey, 0);
            GROUP_LAST_SPEAK.put(ctxKey, now);
            return null;
        }
    }

    /** Push a locally generated line to authorized QQ groups bound to who. */
    public static void pushToGroups(Context c, String who, String text) {
        if (c == null || who == null || text == null || text.trim().length() == 0) return;
        if (!isOn(c) || !isRunning()) return;
        final JSONObject map = groupMap(c);
        final String msg = text.trim();
        final long now = System.currentTimeMillis();
        JSONArray cfg = bots(c);
        for (int i = 0; i < cfg.length(); i++) {
            JSONObject b = cfg.optJSONObject(i);
            if (b == null || !who.equals(b.optString("who", ""))) continue;
            final String appId = b.optString("appid", "").trim();
            java.util.Iterator<String> keys = map.keys();
            while (keys.hasNext()) {
                final String k = keys.next();
                if (!k.startsWith(appId + "|")) continue;
                if (!map.optBoolean(k, true)) continue;
                Long paused = GROUP_PAUSED.get(k);
                if (paused != null && now < paused) continue;
                Long last = GROUP_PUSH_AT.get(k);
                if (last != null && now - last < GROUP_PUSH_GAP) continue;
                final String gid = k.substring(appId.length() + 1);
                GROUP_PUSH_AT.put(k, now);
                DISPATCH.execute(new Runnable() {
                    @Override public void run() {
                        BotRunner r = RUNNERS.get(appId);
                        if (r == null) return;
                        try {
                            r.sendToGroup(gid, msg);
                            GROUP_PAUSED.remove(k);
                        } catch (Exception e) {
                            GROUP_PAUSED.put(k, System.currentTimeMillis() + PUSH_PAUSE);
                            LocalLog.record(appCtx, "QQBOT_GROUP_PUSH",
                                    friendly(e));
                        }
                    }
                });
            }
        }
    }

    /**
     * Stored bot configs with secrets decrypted for in-memory use. Legacy
     * plaintext secrets are migrated to Keystore-encrypted form on read
     * (F-02); a secret that no longer decrypts reads back empty so the bot
     * simply does not connect instead of crashing.
     */
    public static JSONArray bots(Context c) {
        try {
            String raw = Store.p(c).getString(KEY_BOTS, "");
            if (raw.length() <= 2) return new JSONArray();
            JSONArray arr = new JSONArray(raw);
            boolean migrate = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject b = arr.optJSONObject(i);
                if (b == null) continue;
                String secret = b.optString("secret", "");
                if (secret.length() == 0) continue;
                if (Secrets.isEncrypted(secret)) {
                    String plain = Secrets.decrypt(secret);
                    b.put("secret", plain == null ? "" : plain);
                } else {
                    migrate = true;
                }
            }
            if (migrate) saveBots(c, arr);
            return arr;
        } catch (Exception ignored) {}
        return new JSONArray();
    }

    /** Persist bot configs with each secret Keystore-encrypted (F-02). */
    public static void saveBots(Context c, JSONArray arr) {
        try {
            // Copy first: the caller's array keeps plaintext secrets, only
            // the stored JSON is encrypted.
            JSONArray out = new JSONArray(arr.toString());
            for (int i = 0; i < out.length(); i++) {
                JSONObject b = out.optJSONObject(i);
                if (b == null) continue;
                String secret = b.optString("secret", "");
                if (secret.length() > 0)
                    b.put("secret", Secrets.encrypt(secret));
            }
            Store.p(c).edit().putString(KEY_BOTS, out.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static boolean isOn(Context c) {
        return Store.p(c).getBoolean(KEY_ON, false);
    }

    public static void setOn(Context c, boolean on) {
        Store.p(c).edit().putBoolean(KEY_ON, on).apply();
    }

    public static boolean isSandbox(Context c) {
        return "sandbox".equals(Store.p(c).getString(KEY_ENV, "prod"));
    }

    public static String apiBase(Context c) {
        return isSandbox(c) ? SANDBOX_API : PROD_API;
    }

    public static boolean isRunning() {
        Thread t = supervisor;
        return t != null && t.isAlive();
    }

    /** Number of bot connections currently established (READY / RESUMED). */
    public static int onlineCount() {
        int n = 0;
        synchronized (RUNNERS) {
            for (BotRunner r : RUNNERS.values()) if (r.ready) n++;
        }
        return n;
    }

    public static String stateOf(String appId) {
        synchronized (RUNNERS) {
            BotRunner r = RUNNERS.get(appId);
            if (r == null) return "未启动";
            if (r.eventCount == 0) return r.state;
            return r.state + " · 事件 " + r.eventCount
                    + (r.lastEvent.length() > 0 ? "（最近 " + r.lastEvent + "）" : "");
        }
    }

    /** Verify credentials + gateway without starting the foreground service. */
    public static String test(Context c, String appId, String clientSecret) {
        try {
            String tk = fetchToken(appId.trim(), clientSecret.trim());
            String gw = fetchGateway(apiBase(c), tk);
            return "凭证有效，网关可连接（" + (isSandbox(c) ? "沙箱环境" : "正式环境")
                    + "）：" + gw;
        } catch (Exception e) {
            return "连接失败：" + friendly(e);
        }
    }

    public static void start(final Context c) {
        if (isRunning()) return;
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        appCtx = app;
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                setStatus("QQbot 启动中…");
                while (!Thread.currentThread().isInterrupted()) {
                    try { sync(app); } catch (Throwable ignored) {}
                    try { Thread.sleep(3000L); } catch (InterruptedException ignored) { break; }
                }
                stopAll();
            }
        }, "weavestars-qqbot-sup");
        t.setDaemon(true);
        supervisor = t;
        t.start();
    }

    public static void stop() {
        Thread t = supervisor;
        supervisor = null;
        if (t != null) t.interrupt();
        stopAll();
        setStatus("已停止");
    }

    private static void stopAll() {
        synchronized (RUNNERS) {
            for (BotRunner r : RUNNERS.values()) r.stop();
            RUNNERS.clear();
        }
    }

    /** Reconcile running connections with the locally stored bot list. */
    private static void sync(Context c) {
        JSONArray bots = bots(c);
        boolean on = isOn(c);
        String env = isSandbox(c) ? "sandbox" : "prod";
        Map<String, String> want = new HashMap<String, String>();
        if (on) {
            for (int i = 0; i < bots.length(); i++) {
                JSONObject b = bots.optJSONObject(i);
                if (b == null) continue;
                String appId = b.optString("appid", "").trim();
                String secret = b.optString("secret", "").trim();
                if (appId.length() == 0 || secret.length() == 0) continue;
                // ownerOpenid is only the locally remembered creator, not a
                // connection parameter. Including it in the fingerprint made
                // rememberOwner() tear down a live runner mid-message.
                want.put(appId, secret + "|" + b.optString("who", "")
                        + "|" + env);
            }
        }
        synchronized (RUNNERS) {
            for (String id : RUNNERS.keySet().toArray(new String[0])) {
                if (!want.containsKey(id) || !want.get(id).equals(RUNNERS.get(id).fingerprint)) {
                    RUNNERS.remove(id).stop();
                }
            }
            if (want.isEmpty()) {
                setStatus(on ? "请先在 QQbot 页扫码绑定机器人" : "未启动");
                return;
            }
            for (Map.Entry<String, String> e : want.entrySet()) {
                if (!RUNNERS.containsKey(e.getKey())) {
                    JSONObject cfg = null;
                    for (int i = 0; i < bots.length(); i++) {
                        JSONObject b = bots.optJSONObject(i);
                        if (b != null && e.getKey().equals(b.optString("appid", "").trim())) {
                            cfg = b; break;
                        }
                    }
                    if (cfg == null) continue;
                    BotRunner r = new BotRunner(c, cfg, e.getValue());
                    RUNNERS.put(e.getKey(), r);
                    r.start();
                } else {
                    String savedOwner = "";
                    for (int i = 0; i < bots.length(); i++) {
                        JSONObject b = bots.optJSONObject(i);
                        if (b != null && e.getKey().equals(b.optString("appid", "").trim())) {
                            savedOwner = b.optString("ownerOpenid", "").trim();
                            break;
                        }
                    }
                    if (savedOwner.length() > 0)
                        RUNNERS.get(e.getKey()).ownerOpenid = savedOwner;
                }
            }
        }
        int live = RUNNERS.size();
        setStatus("已连接 " + onlineCount() + "/" + live + " 个机器人 · 织星本地在线");
    }

    // ------------------------------------------------------------ outbound

    /**
     * Push a local conversation reply to the owner's QQ private chat.
     * Calls from QQ inbound are suppressed so a QQ round never loops back.
     */
    public static void pushByConv(Context c, String convId, String text) {
        if (c == null || convId == null || convId.length() == 0) return;
        if (text == null || text.trim().length() == 0) return;
        if (justInbound(convId)) return;
        String who = PersonaCard.whoFor(c, convId);
        pushByWho(c, who, text);
    }

    /** Push a role's proactive / diary / moment / poke line to its bound bot. */
    public static void pushByWho(Context c, String who, String text) {
        if (c == null || who == null || who.length() == 0) return;
        if (text == null || text.trim().length() == 0) return;
        if (!isOn(c) || !isRunning()) return;
        List<BotRunner> targets = new ArrayList<BotRunner>();
        synchronized (RUNNERS) {
            for (BotRunner r : RUNNERS.values())
                if (who.equals(r.who) && r.ownerOpenid.length() > 0) targets.add(r);
        }
        if (targets.isEmpty()) return;
        final String msg = text.trim();
        for (BotRunner r : targets) {
            final BotRunner target = r;
            DISPATCH.execute(new Runnable() {
                @Override public void run() {
                    try { target.sendToOwner(msg); }
                    catch (Exception e) { LocalLog.record(appCtx, "QQBOT_PUSH", friendly(e)); }
                }
            });
        }
    }

    private static void markInbound(String convId) {
        synchronized (INBOUND_AT) { INBOUND_AT.put(convId, System.currentTimeMillis()); }
    }

    private static boolean justInbound(String convId) {
        synchronized (INBOUND_AT) {
            Long t = INBOUND_AT.get(convId);
            return t != null && System.currentTimeMillis() - t < 20000L;
        }
    }

    // --------------------------------------------------------------- runner

    private static final class BotRunner {
        final Context c;
        final String appId, secret, who, fingerprint;
        volatile String ownerOpenid;
        volatile boolean alive = true;
        volatile boolean ready = false;
        volatile String state = "连接中";
        volatile int eventCount = 0;
        volatile String lastEvent = "";
        volatile String lastErr = "";
        volatile String token = "";
        volatile long tokenExpire = 0L;
        volatile String lastOwnerMsgId = "";
        volatile long lastOwnerMsgTs = 0L;
        volatile long pausedUntil = 0L;
        volatile int msgSeq = 0;
        volatile QQConn conn;
        Thread worker;
        Thread hb;
        final ExecutorService inbox = Executors.newSingleThreadExecutor(
                new ThreadFactory() {
                    @Override public Thread newThread(Runnable r) {
                        Thread th = new Thread(r, "weavestars-qqbot-inbox");
                        th.setDaemon(true);
                        return th;
                    }
                });

        BotRunner(Context c, JSONObject cfg, String fingerprint) {
            this.c = c;
            this.appId = cfg.optString("appid", "").trim();
            this.secret = cfg.optString("secret", "").trim();
            this.who = cfg.optString("who", "");
            this.ownerOpenid = cfg.optString("ownerOpenid", "").trim();
            this.fingerprint = fingerprint;
        }

        void start() {
            worker = new Thread(new Runnable() {
                @Override public void run() { loop(); }
            }, "weavestars-qqbot-" + appId);
            worker.setDaemon(true);
            worker.start();
        }

        void stop() {
            alive = false;
            ready = false;
            QQConn cc = conn;
            if (cc != null) cc.close();
            if (hb != null) hb.interrupt();
            // Let an in-flight reply finish before cancelling queued work.
            // A reconnect must not cut off a group answer mid-send.
            inbox.shutdown();
            final ExecutorService pending = inbox;
            Thread drain = new Thread(new Runnable() {
                @Override public void run() {
                    try { pending.awaitTermination(4L, TimeUnit.SECONDS); }
                    catch (InterruptedException ignored) {}
                    if (!pending.isTerminated()) pending.shutdownNow();
                }
            }, "weavestars-qqbot-drain");
            drain.setDaemon(true);
            drain.start();
        }

        void ensureToken() throws Exception {
            if (token.length() > 0 && System.currentTimeMillis() < tokenExpire - 300000L)
                return;
            token = fetchToken(appId, secret);
            tokenExpire = System.currentTimeMillis() + 7000000L;
        }

        void loop() {
            String sessionId = null;
            int lastSeq = 0;
            int backoff = 2000;
            while (alive) {
                QQConn cur = null;
                Thread hbThread = null;
                final boolean[] hbOn = new boolean[] { false };
                try {
                    ensureToken();
                    state = "连接网关";
                    String gw = fetchGateway(apiBase(c), token);
                    cur = new QQConn(gw);
                    cur.open();
                    conn = cur;
                    JSONObject hello = new JSONObject(cur.recv());
                    if (hello.optInt("op", -1) != 10) throw new Exception("网关未返回 Hello");
                    final long interval = hello.optJSONObject("d").optInt("heartbeat_interval", 45000);
                    final QQConn hbConn = cur;
                    if (sessionId != null && lastSeq > 0) {
                        sendResume(cur, token, sessionId, lastSeq);
                    } else {
                        sendIdentify(cur, token);
                    }
                    hbOn[0] = true;
                    hbThread = new Thread(new Runnable() {
                        @Override public void run() {
                            while (hbOn[0] && alive) {
                                try { Thread.sleep(Math.max(10000L, interval - 2000L)); }
                                catch (InterruptedException ignored) { break; }
                                try {
                                    JSONObject p = new JSONObject();
                                    p.put("op", 1);
                                    hbConn.sendText(p.toString());
                                } catch (Throwable ignored) { break; }
                            }
                        }
                    }, "weavestars-qqbot-hb");
                    hbThread.setDaemon(true);
                    hbThread.start();
                    backoff = 2000;
                    while (alive) {
                        String raw = cur.recv();
                        if (raw == null) break;
                        JSONObject ev;
                        try { ev = new JSONObject(raw); } catch (Throwable ignored) { continue; }
                        int op = ev.optInt("op", -1);
                        if (op == 0) {
                            int s = ev.optInt("s", 0);
                            if (s > 0) lastSeq = s;
                            String evType = ev.optString("t", "");
                            JSONObject d = ev.optJSONObject("d");
                            eventCount++;
                            String hhmm = new java.text.SimpleDateFormat("HH:mm",
                                    java.util.Locale.CHINA).format(new java.util.Date());
                            lastEvent = evType + " " + hhmm;
                            if ("FRIEND_ADD".equals(evType)) {
                                // Adding the bot as a friend identifies the owner
                                // even before any C2C message arrives.
                                String openid = d == null ? "" : d.optString("openid", "");
                                if (openid.length() > 0 && ownerOpenid.length() == 0) {
                                    ownerOpenid = openid;
                                    rememberOwner(c, appId, openid);
                                }
                            } else if ("READY".equals(evType)) {
                                sessionId = d == null ? "" : d.optString("session_id", "");
                                ready = true;
                                lastErr = "";
                                state = "已连接";
                            } else if ("RESUMED".equals(evType)) {
                                ready = true;
                                lastErr = "";
                                state = "已恢复";
                            } else if ("GROUP_MSG_RECEIVE".equals(evType)
                                    || "GROUP_MSG_REJECT".equals(evType)) {
                                String gid = d == null ? ""
                                        : d.optString("group_openid", "");
                                setGroupActive(c, appId, gid,
                                        "GROUP_MSG_RECEIVE".equals(evType));
                            } else if (d != null
                                    && ("GROUP_AT_MESSAGE_CREATE".equals(evType)
                                        || "GROUP_MESSAGE_CREATE".equals(evType)
                                        || "C2C_MESSAGE_CREATE".equals(evType))) {
                                final String type = evType;
                                final String msgId = d.optString("id", ev.optString("id", ""));
                                final JSONObject payload = d;
                                inbox.execute(new Runnable() {
                                    @Override public void run() {
                                        try { handleEvent(c, type, payload, msgId); }
                                        catch (Throwable e) { LocalLog.error(c, "QQBOT_MSG", e); }
                                    }
                                });
                            }
                        } else if (op == 7 || op == 9) {
                            sessionId = null;
                            lastSeq = 0;
                            ready = false;
                            break;
                        }
                    }
                } catch (Exception e) {
                    ready = false;
                    lastErr = friendly(e);
                    state = "连接失败：" + lastErr;
                    LocalLog.record(c, "QQBOT", appId + " " + lastErr);
                } finally {
                    hbOn[0] = false;
                    try { if (cur != null) cur.close(); } catch (Throwable ignored) {}
                    conn = null;
                    if (hbThread != null) hbThread.interrupt();
                    ready = false;
                }
                if (!alive) break;
                state = "重连中（" + backoff / 1000 + "s）"
                        + (lastErr.length() > 0 ? " · " + lastErr : "");
                try { Thread.sleep(backoff); } catch (InterruptedException ignored) { break; }
                backoff = Math.min(backoff * 2, 60000);
            }
        }

        private void handleEvent(Context c, String type, JSONObject d,
                                 String msgId) throws Exception {
            boolean group = "GROUP_AT_MESSAGE_CREATE".equals(type)
                    || "GROUP_MESSAGE_CREATE".equals(type);
            boolean fullGroup = "GROUP_MESSAGE_CREATE".equals(type);
            JSONObject author = d.optJSONObject("author");
            if (author != null && author.optBoolean("bot", false)) return;
            String content = d.optString("content", "").trim();
            if (content.length() == 0) return;
            String target = group ? d.optString("group_openid", "")
                    : firstNonEmpty(d.optString("user_openid", ""),
                            author == null ? "" : author.optString("user_openid", ""),
                            author == null ? "" : author.optString("id", ""));
            if (target.length() == 0 || msgId.length() == 0) return;
            LocalLog.record(c, "QQBOT_IN", (group ? "group " : "c2c ")
                    + type + " " + brief(content));
            if (group) rememberGroup(c, appId, target);
            if (!group && ownerOpenid.length() == 0) {
                // First private message identifies the bot creator's QQ account.
                ownerOpenid = target;
                rememberOwner(c, appId, target);
            }
            if (!group && ownerOpenid.length() > 0 && ownerOpenid.equals(target)) {
                lastOwnerMsgId = msgId;
                lastOwnerMsgTs = System.currentTimeMillis();
                msgSeq = 0;
            }
            String ctxKey = group ? groupKey(appId, target) : "";
            if (fullGroup) {
                String plain = content.replaceAll("<@!?[^>]*>", "").trim();
                if (plain.length() > 0) groupContext(ctxKey).add(plain);
                String skip = groupSpeakVerdict(c, content, who, ctxKey, d);
                if (skip != null) {
                    LocalLog.record(c, "QQBOT_SKIP", "group " + skip + " "
                            + brief(content));
                    return;
                }
            }
            content = content.replaceAll("<@!?[^>]*>", "").trim();
            if (content.length() == 0) return;

            String convId = PersonaCard.convIdFor(c, who);
            if (convId.length() == 0) convId = Store.primaryConversationId(c);
            // Give the model the last few group lines as context without
            // filing every group message into her private conversation.
            String prompt = content;
            if (fullGroup) {
                List<String> lines = groupContext(ctxKey);
                if (lines.size() > 1) {
                    StringBuilder sb = new StringBuilder("群里最近在聊：\n");
                    for (int i = 0; i < lines.size() - 1; i++)
                        sb.append(lines.get(i)).append('\n');
                    sb.append("现在轮到你接一句：").append(content);
                    prompt = sb.toString();
                }
            }
            String answer;
            if (!LocalBrain.enabled(c)) {
                answer = "织星本地还没配置好，请先在「织星bot › 模型接口」填写 API 地址、Key 与模型。";
            } else {
                answer = LocalBrain.complete(c, convId, prompt);
            }
            if (answer == null || answer.trim().length() == 0) return;
            long ts = System.currentTimeMillis();
            Store.appendMessage(c, convId, true, content, "", null, ts);
            markInbound(convId);
            List<String> parts = splitLimit(answer.trim(), 1500);
            StringBuilder joined = new StringBuilder();
            int seq = 1;
            String base = apiBase(c);
            for (String part : parts) {
                seq = sendSegments(base, group, target, msgId, true,
                        false, part, seq);
                if (joined.length() > 0) joined.append('\n');
                joined.append(part);
            }
            String text = joined.length() > 0 ? joined.toString() : answer.trim();
            LocalLog.record(c, "QQBOT_OUT", (group ? "group " : "c2c ")
                    + target + " len=" + text.length() + " parts=" + parts.size());
            Store.appendMessage(c, convId, false, text, "", null, ts + 1);
            Store.touchConversation(c, convId, text.length() > 180
                    ? text.substring(0, 180) : text);
            ChatBus.inboxLanded(convId);
        }

        /** Active group message (no msg_id), honoring the platform's rate limits. */
        void sendToGroup(String gid, String text) throws Exception {
            if (pausedUntil > System.currentTimeMillis()) return;
            ensureToken();
            String base = apiBase(c);
            for (String part : splitLimit(text, 1500)) {
                sendSegments(base, true, gid, "", false, false, part, 1);
            }
        }

        /** Push a locally generated line to the owner's QQ private chat. */
        void sendToOwner(String text) throws Exception {
            if (ownerOpenid.length() == 0) return;
            if (System.currentTimeMillis() < pausedUntil) return;
            ensureToken();
            List<String> parts = splitLimit(text, 1500);
            boolean passive = lastOwnerMsgId.length() > 0
                    && System.currentTimeMillis() - lastOwnerMsgTs < PASSIVE_WINDOW;
            String base = apiBase(c);
            int seq = 1;
            for (String part : parts) {
                seq = sendSegments(base, false, ownerOpenid,
                        passive ? lastOwnerMsgId : "", passive, true, part, seq);
            }
        }

        /**
         * Send a reply containing plain text and/or [IMAGE]filename markers.
         * Local stickers are uploaded to QQ's rich-media endpoint and sent as
         * msg_type=7; plain text stays msg_type=0.
         * Returns the next msg_seq so multi-bubble replies keep increasing.
         */
        private int sendSegments(String base, boolean group, String target,
                                 String msgId, boolean passive,
                                 boolean pauseOnError, String text,
                                 int startSeq) throws Exception {
            List<String[]> segs = splitSegments(text);
            String path = (group ? "/v2/groups/" : "/v2/users/") + target + "/messages";
            String oldPath = (group ? "/groups/" : "/users/") + target + "/messages";
            int seq = startSeq;
            for (String[] seg : segs) {
                JSONObject body = new JSONObject();
                if ("image".equals(seg[0])) {
                    byte[] data = qqImageBytes(c, seg[1]);
                    if (data == null) continue;
                    String info;
                    try {
                        info = uploadImage(base, group, target, token, data, seg[1]);
                    } catch (Exception e) {
                        LocalLog.record(c, "QQBOT_IMG", friendly(e));
                        continue;
                    }
                    if (info.length() == 0) continue;
                    body.put("msg_type", 7);
                    body.put("media", new JSONObject().put("file_info", info));
                } else {
                    if (seg[1].trim().length() == 0) continue;
                    body.put("msg_type", 0);
                    body.put("content", seg[1]);
                }
                if (passive && msgId.length() > 0) {
                    body.put("msg_id", msgId);
                    body.put("msg_seq", seq);
                }
                JSONObject res = postJson(base + path, "QQBot " + token, body);
                int err = res.optInt("err_code", 0);
                if (err == 40011027) {
                    ensureToken();
                    res = postJson(base + path, "QQBot " + token, body);
                    err = res.optInt("err_code", 0);
                }
                if (err == 0) { seq++; continue; }
                if (res.optInt("http", 0) == 404) {
                    res = postJson(base + oldPath, "QQBot " + token, body);
                    err = res.optInt("err_code", 0);
                    if (err == 0) { seq++; continue; }
                }
                LocalLog.record(c, "QQBOT", "send err=" + err
                        + " seq=" + seq + " msg=" + res.optString("message", ""));
                if (pauseOnError) pausedUntil = System.currentTimeMillis() + PUSH_PAUSE;
                break;
            }
            return seq;
        }
    }

    private static final Pattern IMAGE_TAG = Pattern.compile("\\[IMAGE\\]([^\\]\\n]+)");

    /** Split a model reply into plain text and [IMAGE]filename segments. */
    private static List<String[]> splitSegments(String s) {
        List<String[]> out = new ArrayList<String[]>();
        String src = s == null ? "" : s;
        Matcher m = IMAGE_TAG.matcher(src);
        int at = 0;
        while (m.find()) {
            if (m.start() > at) out.add(new String[]{"text", src.substring(at, m.start())});
            out.add(new String[]{"image", m.group(1).trim()});
            at = m.end();
        }
        if (at < src.length()) out.add(new String[]{"text", src.substring(at)});
        return out;
    }

    /** Read a generated/sticker image from filesDir/media; GIF/WEBP -> first PNG frame. */
    private static byte[] qqImageBytes(Context c, String name) {
        try {
            String safe = new File(name).getName();
            File f = new File(new File(c.getFilesDir(), "media"), safe);
            if (!f.isFile() || f.length() > 4 * 1024 * 1024) return null;
            byte[] raw = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            try {
                int off = 0;
                while (off < raw.length) {
                    int n = in.read(raw, off, raw.length - off);
                    if (n < 0) return null;
                    off += n;
                }
            } finally { in.close(); }
            String lower = safe.toLowerCase(java.util.Locale.ROOT);
            if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg"))
                return raw;
            Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
            if (bmp == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 90, out);
            bmp.recycle();
            return out.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    private static String uploadImage(String base, boolean group, String target,
                                      String token, byte[] data, String name)
            throws Exception {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        String fileName = (lower.endsWith(".gif") || lower.endsWith(".webp")
                || lower.endsWith(".bmp"))
                ? name.replaceAll("\\.[^.]+$", ".png") : name;
        JSONObject body = new JSONObject();
        body.put("file_type", 1);
        body.put("srv_send_msg", false);
        body.put("file_name", fileName);
        body.put("file_data", Base64.encodeToString(data, Base64.NO_WRAP));
        String path = (group ? "/v2/groups/" : "/v2/users/") + target + "/files";
        JSONObject res = postJson(base + path, "QQBot " + token, body);
        int err = res.optInt("err_code", 0);
        if (res.optInt("http", 0) >= 400) err = err == 0 ? res.optInt("http", 0) : err;
        if (err != 0) throw new Exception("上传图片失败 " + err
                + (res.optString("message", "").length() > 0
                        ? " " + res.optString("message", "") : ""));
        return res.optString("file_info", "");
    }

    private static void rememberOwner(Context c, String appId, String openid) {
        try {
            JSONArray arr = bots(c);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject b = arr.optJSONObject(i);
                if (b != null && appId.equals(b.optString("appid", "").trim())) {
                    b.put("ownerOpenid", openid);
                    break;
                }
            }
            saveBots(c, arr);
        } catch (Exception ignored) {}
    }

    private static List<String> splitLimit(String s, int max) {
        List<String> out = new ArrayList<String>();
        List<String> bubbles = LocalBrain.splitBubbles(s);
        if (bubbles == null || bubbles.isEmpty()) bubbles = new ArrayList<String>();
        if (bubbles.isEmpty()) bubbles.add(s);
        for (String b : bubbles) {
            String t = b == null ? "" : b.trim();
            if (t.length() == 0) continue;
            while (t.length() > max) {
                out.add(t.substring(0, max));
                t = t.substring(max);
            }
            if (t.length() > 0) out.add(t);
        }
        return out;
    }

    static String fetchToken(String appId, String clientSecret) throws Exception {
        JSONObject req = new JSONObject();
        req.put("appId", appId);
        req.put("clientSecret", clientSecret);
        HttpURLConnection h = (HttpURLConnection) new URL(TOKEN_URL).openConnection();
        h.setRequestMethod("POST");
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        h.getOutputStream().write(req.toString().getBytes(StandardCharsets.UTF_8));
        String resp = readAll(safeStream(h));
        JSONObject j = new JSONObject(resp);
        String tk = j.optString("access_token", "");
        if (tk.length() == 0) {
            throw new Exception("AppID/AppSecret 无效（code=" + j.optInt("code")
                    + "，" + j.optString("message", "请核对凭证") + "）");
        }
        return tk;
    }

    /** GET /gateway requires Authorization: QQBot <access_token>. */
    static String fetchGateway(String base, String token) throws Exception {
        List<String> bases = new ArrayList<String>();
        bases.add(base);
        if (SANDBOX_API.equals(base)) {
            bases.add(PROD_API);
            bases.add(ALT_API);
        } else if (PROD_API.equals(base)) {
            bases.add(ALT_API);
        }
        StringBuilder err = new StringBuilder();
        for (String b : bases) {
            try {
                String u = fetchGatewayOnce(b, token);
                if (u.length() > 0) return u;
            } catch (Exception e) {
                if (err.length() > 0) err.append("；");
                err.append(friendly(e));
            }
        }
        throw new Exception("网关地址无效：" + err.toString());
    }

    private static String fetchGatewayOnce(String base, String token) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(base + "/gateway").openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        h.setRequestProperty("Authorization", "QQBot " + token);
        h.setRequestProperty("Accept", "application/json");
        int code = h.getResponseCode();
        String resp = readAll(safeStream(h));
        JSONObject j;
        try { j = new JSONObject(resp); } catch (Throwable e) { j = new JSONObject(); }
        String url = j.optString("url", "");
        if (!url.startsWith("wss://")) {
            String msg = j.optString("message", j.optString("msg", ""));
            throw new Exception("HTTP " + code + (msg.length() > 0
                    ? " " + msg : " 未返回 wss 地址"));
        }
        return url;
    }

    private static JSONObject postJson(String url, String auth, JSONObject body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setRequestMethod("POST");
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        h.setRequestProperty("Authorization", auth);
        h.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8));
        int code = h.getResponseCode();
        String resp = readAll(safeStream(h));
        JSONObject j;
        try { j = new JSONObject(resp); } catch (Throwable e) { j = new JSONObject(); }
        j.put("http", code);
        return j;
    }

    private static InputStream safeStream(HttpURLConnection h) throws IOException {
        try { return h.getInputStream(); } catch (IOException e) {
            InputStream err = h.getErrorStream();
            return err == null ? h.getInputStream() : err;
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        try { in.close(); } catch (Throwable ignored) {}
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void sendIdentify(QQConn c, String token) throws Exception {
        JSONObject d = new JSONObject();
        d.put("token", "QQBot " + token);
        d.put("intents", INTENTS);
        d.put("shard", new JSONArray("[0,1]"));
        JSONObject props = new JSONObject();
        props.put("$os", "android");
        props.put("$browser", "weavestars");
        props.put("$device", "phone");
        d.put("properties", props);
        JSONObject p = new JSONObject();
        p.put("op", 2);
        p.put("d", d);
        c.sendText(p.toString());
    }

    private static void sendResume(QQConn c, String token, String sessionId, int seq) throws Exception {
        JSONObject d = new JSONObject();
        d.put("token", "QQBot " + token);
        d.put("session_id", sessionId);
        d.put("seq", seq);
        JSONObject p = new JSONObject();
        p.put("op", 6);
        p.put("d", d);
        c.sendText(p.toString());
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && v.length() > 0) return v;
        return "";
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        if (m != null && m.length() > 0) return m.length() > 70 ? m.substring(0, 70) : m;
        return e.getClass().getSimpleName();
    }

    /** Minimal RFC 6455 client for QQ's text-only gateway frames. */
    private static final class QQConn {
        final SSLSocket socket;
        final InputStream in;
        final OutputStream out;

        QQConn(String wsUrl) throws Exception {
            // java.net.URL on Android has no "wss" protocol handler and throws
            // "unknown protocol: wss". Parse with URI and open a plain TLS socket.
            URI u = new URI(wsUrl);
            String host = u.getHost();
            if (host == null || host.length() == 0)
                throw new Exception("网关地址无效：" + wsUrl);
            int port = u.getPort() > 0 ? u.getPort() : 443;
            String path = u.getRawPath();
            if (path == null || path.length() == 0) path = "/";
            if (u.getRawQuery() != null) path += "?" + u.getRawQuery();
            SSLSocket s = (SSLSocket) SSLSocketFactory.getDefault().createSocket(host, port);
            javax.net.ssl.SSLParameters sslParams = s.getSSLParameters();
            sslParams.setEndpointIdentificationAlgorithm("HTTPS");
            s.setSSLParameters(sslParams);
            s.setSoTimeout(12000);
            this.socket = s;
            this.in = s.getInputStream();
            this.out = s.getOutputStream();
            String key = Base64.encodeToString(random16(), Base64.NO_WRAP);
            String handshake = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + (port == 443 ? "" : ":" + port) + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + key + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "Origin: https://api.bot.qq.com\r\n\r\n";
            out.write(handshake.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) >= 0) {
                head.write(b);
                if (head.size() > 8192) throw new Exception("WebSocket 握手头过大");
                byte[] arr = head.toByteArray();
                int n = arr.length;
                if (n >= 4 && arr[n - 4] == '\r' && arr[n - 3] == '\n'
                        && arr[n - 2] == '\r' && arr[n - 1] == '\n') break;
            }
            String resp = new String(head.toByteArray(), StandardCharsets.ISO_8859_1);
            if (!resp.startsWith("HTTP/1.1 101") && !resp.startsWith("HTTP/1.0 101"))
                throw new Exception("WebSocket 握手失败：" + resp.split("\r\n")[0]);
            s.setSoTimeout(0);
        }

        void open() {}

        void sendText(String text) throws Exception {
            sendRaw(0x81, text.getBytes(StandardCharsets.UTF_8));
        }

        private void sendRaw(int firstByte, byte[] data) throws Exception {
            synchronized (WRITE_LOCK) {
                byte[] mask = random16();
                ByteArrayOutputStream f = new ByteArrayOutputStream();
                f.write(firstByte);
                int n = data.length;
                if (n < 126) f.write(0x80 | n);
                else if (n < 65536) {
                    f.write(0x80 | 126);
                    f.write((n >> 8) & 0xff); f.write(n & 0xff);
                } else {
                    f.write(0x80 | 127);
                    for (int i = 7; i >= 0; i--) f.write((int) ((n >>> (8 * i)) & 0xff));
                }
                f.write(mask, 0, 4);
                for (int i = 0; i < n; i++) f.write(data[i] ^ mask[i & 3]);
                out.write(f.toByteArray());
                out.flush();
            }
        }

        String recv() throws Exception {
            ByteArrayOutputStream pending = new ByteArrayOutputStream();
            while (true) {
                int b1 = in.read();
                if (b1 < 0) return null;
                boolean fin = (b1 & 0x80) != 0;
                int op = b1 & 0x0f;
                int b2 = in.read();
                if (b2 < 0) return null;
                boolean masked = (b2 & 0x80) != 0;
                long len = b2 & 0x7f;
                if (len == 126) len = ((long) readByte() << 8) | readByte();
                else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
                }
                if (len > 2000000L) throw new Exception("WebSocket 帧过大");
                byte[] mask = masked ? readFully(4) : null;
                byte[] payload = readFully((int) len);
                if (masked) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
                if (op == 9) { sendRaw(0x8A, payload); continue; }
                if (op == 8) return null;
                if (op == 1 || op == 0 || op == 2) {
                    pending.write(payload, 0, payload.length);
                    if (fin) {
                        if (op == 2) return null;
                        return new String(pending.toByteArray(), StandardCharsets.UTF_8);
                    }
                }
            }
        }

        private int readByte() throws Exception {
            int b = in.read();
            if (b < 0) throw new Exception("WebSocket 连接中断");
            return b;
        }

        private byte[] readFully(int n) throws Exception {
            byte[] out = new byte[n];
            int off = 0;
            while (off < n) {
                int r = in.read(out, off, n - off);
                if (r < 0) throw new Exception("WebSocket 连接中断");
                off += r;
            }
            return out;
        }

        void close() {
            try { socket.close(); } catch (Throwable ignored) {}
        }
    }

    private static byte[] random16() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return b;
    }
}
