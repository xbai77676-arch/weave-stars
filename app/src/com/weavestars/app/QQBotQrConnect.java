package com.weavestars.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONObject;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Pure-Java replica of Tencent's official @tencent-connect/qqbot-connector
 * scan-to-bind HTTP protocol:
 *   1. POST https://q.qq.com/lite/create_bind_task {"key": base64(32 random bytes)}
 *   2. Show https://q.qq.com/qqbot/openclaw/connect.html?task_id=...&_wv=2
 *   3. Poll https://q.qq.com/lite/poll_bind_result every 2s until status=2
 *   4. AES-256-GCM decrypt bot_encrypt_secret with the original key
 *
 * The poll result also carries the owner's user_openid, so local -> QQ push
 * has its target the moment the scan completes.
 */
public final class QQBotQrConnect {
    private QQBotQrConnect() {}

    private static final String HOST = "https://q.qq.com";
    private static final String CREATE = HOST + "/lite/create_bind_task";
    private static final String POLL = HOST + "/lite/poll_bind_result";
    private static final int COMPLETED = 2;
    private static final int EXPIRED = 3;
    private static final int MAX_REFRESH = 5;

    public static final class Result {
        public final String appId, appSecret, userOpenid;
        Result(String a, String s, String o) {
            appId = a; appSecret = s; userOpenid = o;
        }
    }

    public interface Listener {
        void onQr(String url, Bitmap bitmap);
        void onStatus(String status);
        void onSuccess(Result result);
        void onFailure(String message);
    }

    private static volatile boolean active;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean isActive() { return active; }

    public static void cancel() { active = false; }

    public static String connectUrl(String taskId) {
        return "https://q.qq.com/qqbot/openclaw/connect.html?task_id="
                + encode(taskId) + "&source=&_wv=2";
    }

    /**
     * Open the official bind page in the system browser. QQ's in-app browser
     * cannot reliably load connect.html; Tencent's Agent docs recommend
     * opening the link in a browser instead.
     */
    public static boolean openInBrowser(Context c, String url) {
        if (url == null || url.length() == 0) return false;
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse("https://"));
            for (android.content.pm.ResolveInfo ri :
                    c.getPackageManager().queryIntentActivities(probe, 0)) {
                String pkg = ri.activityInfo == null ? null : ri.activityInfo.packageName;
                if (pkg == null || pkg.contains("mobileqq") || pkg.contains("wechat")) continue;
                i.setPackage(pkg);
                try { c.startActivity(i); return true; } catch (Exception ignored) {}
            }
            return false;
        }
    }

    public static void start(final Context c, final Listener l) {
        cancel();
        active = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    for (int attempt = 0; attempt < MAX_REFRESH && active; attempt++) {
                        status(l, attempt == 0 ? "正在获取绑定二维码…" : "二维码已过期，正在刷新…");
                        byte[] key = random32();
                        String keyB64 = Base64.encodeToString(key, Base64.NO_WRAP);
                        JSONObject created = post(CREATE,
                                new JSONObject().put("key", keyB64));
                        if (created.optInt("retcode", -1) != 0)
                            throw new Exception(created.optString("msg", "获取绑定任务失败"));
                        String taskId = created.optJSONObject("data")
                                .optString("task_id", "");
                        if (taskId.length() == 0) throw new Exception("绑定任务缺少 task_id");
                        String url = connectUrl(taskId);
                        Bitmap bm = QrCode.encode(url, 420);
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                if (active) l.onQr(url, bm);
                            }
                        });
                        status(l, "请用手机 QQ 扫码或在 QQ 内打开绑定链接");
                        boolean expired = false;
                        while (active) {
                            JSONObject res = post(POLL,
                                    new JSONObject().put("task_id", taskId));
                            if (res.optInt("retcode", -1) != 0) {
                                Thread.sleep(2000L);
                                continue;
                            }
                            JSONObject d = res.optJSONObject("data");
                            int st = d == null ? 0 : d.optInt("status", 0);
                            if (st == COMPLETED) {
                                String appId = d.optString("bot_appid", "");
                                String secret = decryptSecret(
                                        d.optString("bot_encrypt_secret", ""), keyB64);
                                String owner = d.optString("user_openid", "");
                                final Result r = new Result(appId, secret, owner);
                                active = false;
                                MAIN.post(new Runnable() {
                                    @Override public void run() { l.onSuccess(r); }
                                });
                                return;
                            }
                            if (st == EXPIRED) { expired = true; break; }
                            Thread.sleep(2000L);
                        }
                        if (!active) break;
                        if (!expired) break;
                    }
                    if (active) {
                        active = false;
                        fail(l, "二维码多次过期，请重新点击扫码绑定");
                    }
                } catch (final Exception e) {
                    if (active) {
                        active = false;
                        fail(l, "扫码绑定失败：" + friendly(e));
                    }
                }
            }
        }, "weavestars-qq-scan").start();
    }

    private static void status(final Listener l, final String s) {
        MAIN.post(new Runnable() {
            @Override public void run() {
                if (active) l.onStatus(s);
            }
        });
    }

    private static void fail(final Listener l, final String s) {
        MAIN.post(new Runnable() {
            @Override public void run() { l.onFailure(s); }
        });
    }

    static String decryptSecret(String encrypted, String keyB64) throws Exception {
        byte[] key = Base64.decode(keyB64, Base64.NO_WRAP);
        byte[] raw = Base64.decode(encrypted, Base64.NO_WRAP);
        if (key.length != 32 || raw.length < 28)
            throw new Exception("凭证密文格式不正确");
        byte[] iv = Arrays.copyOfRange(raw, 0, 12);
        byte[] tag = Arrays.copyOfRange(raw, raw.length - 16, raw.length);
        byte[] ct = Arrays.copyOfRange(raw, 12, raw.length - 16);
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write(ct, 0, ct.length);
        payload.write(tag, 0, tag.length);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        return new String(ci.doFinal(payload.toByteArray()), StandardCharsets.UTF_8);
    }

    private static JSONObject post(String url, JSONObject body) throws Exception {
        byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setRequestMethod("POST");
        h.setConnectTimeout(10000);
        h.setReadTimeout(12000);
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json");
        h.setRequestProperty("Accept", "application/json");
        h.getOutputStream().write(data);
        String resp;
        InputStream in;
        try { in = h.getInputStream(); }
        catch (Exception e) {
            in = h.getErrorStream();
            if (in == null) throw e;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        try { return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8)); }
        catch (Exception e) { throw new Exception("服务返回异常：" + e.getMessage()); }
    }

    private static String encode(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); }
        catch (Exception e) { return s; }
    }

    private static byte[] random32() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return b;
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        return m == null || m.length() == 0 ? e.getClass().getSimpleName()
                : (m.length() > 80 ? m.substring(0, 80) : m);
    }
}
