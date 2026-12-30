package com.weavestars.app;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;

/**
 * Installs the crash recorder before the first screen exists.
 *
 * Kept deliberately small: the process may be recreated at any moment by the
 * system, and anything heavy here would slow every cold start.
 */
public class WeaveStarsApp extends Application {

    /** Process-wide context for local-brain services that have no Activity. */
    public static Context appCtx;

    @Override public void onCreate() {
        super.onCreate();
        appCtx = this;
        // The gateway hostname publishes both A and AAAA records, but the IPv6
        // addresses are not reachable from many networks. A browser hides this
        // with Happy Eyeballs (falls back to IPv4 in milliseconds); Android's
        // HttpURLConnection has no such fallback and instead hangs on the dead
        // IPv6 address until the socket times out — the app then looks 离线 and
        // every 正在… spinner runs forever, while the same phone's browser opens
        // the very same URL fine. Force the resolver to hand out IPv4 only.
        // This must run before any InetAddress is resolved, so onCreate is the
        // earliest safe point. Harmless on devices where IPv4 already worked.
        try {
            System.setProperty("java.net.preferIPv4Stack", "true");
        } catch (Throwable ignored) {
        }
        // One-time: clear the leftover "tmp-test" sample group from early
        // builds without touching the rooms the owner actually uses.
        try {
            Store.cleanupStaleGroups(this);
        } catch (Throwable ignored) {
        }
        // Fixed local mode: remove any leftover cloud server address / key and
        // restore role names / conversation bindings from persona cards.
        try {
            SharedPreferences.Editor ed = Store.p(this).edit();
            ed.putBoolean("local_mode", true);
            if (Store.p(this).contains("url")) ed.remove("url");
            if (Store.p(this).contains("key")) ed.remove("key");
            if (Store.p(this).contains("user")) ed.remove("user");
            ed.apply();
            PersonaCard.syncAll(this);
            JSONObject pc = LocalPlugins.config(this);
            JSONObject d = pc.optJSONObject("diary"), m = pc.optJSONObject("moments");
            LocalLog.record(this, "BOOT", "plugins=" + pc.toString().length()
                    + " diary.auto_on=" + (d != null && d.optBoolean("auto_on", false))
                    + " moments.auto_on=" + (m != null && m.optBoolean("auto_on", false)));
        } catch (Throwable ignored) {
        }
        final Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(
                new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                Crash.record(WeaveStarsApp.this, e);
                // Let the platform do its own reporting / process teardown.
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
        // Extract role-specific memories from diary / 说说 once, off the UI thread,
        // and catch up on the daily automatic backup if the alarm was delayed.
        new Thread(new Runnable() {
            @Override public void run() {
                LocalMemoryGraph.ensureExtracted(WeaveStarsApp.this);
                LocalBackup.autoTick(WeaveStarsApp.this);
                KeepAliveService.sync(WeaveStarsApp.this);
                try { QQBotService.sync(WeaveStarsApp.this); } catch (Throwable ignored) {}
            }
        }).start();
    }
}
