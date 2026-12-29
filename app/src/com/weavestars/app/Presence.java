package com.weavestars.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Whether the gateway is reachable right now, shared by every top bar.
 *
 * <p>One failed request is not "offline". Switching to another app and back
 * makes Android hand the radio over (or briefly park our socket), so the
 * first /health after onResume often times out while the gateway is perfectly
 * fine. That single miss used to flip the dot to 离线 and leave it wrong for
 * up to 45 seconds. A miss now only counts after a second failure separated
 * by a short grace period, and a failed probe retries itself on a backoff.
 */
public final class Presence {

    public interface Listener {
        void onPresence(boolean online);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long[] RETRY_DELAYS = { 1800L, 5000L, 12000L };
    /** Two misses within this window belong to the same network hand-off. */
    private static final long GRACE_MS = 700L;

    /** Nobody has tried yet: show the optimistic state. */
    private static volatile boolean known = false;
    private static volatile boolean online = true;
    private static volatile Listener listener;
    private static volatile boolean probing = false;

    private static volatile int failures = 0;
    private static volatile long firstFailureAt = 0L;
    private static volatile Context appContext;

    private Presence() {}

    public static boolean isKnown() { return known; }

    public static boolean isOnline() { return !known || online; }

    public static void listen(Listener l) { listener = l; }

    public static void unlisten(Listener l) {
        if (listener == l) listener = null;
    }

    /** Record the outcome of a real request. Call exactly once per request. */
    public static synchronized void mark(boolean ok) {
        if (ok) {
            failures = 0;
            publish(true);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (failures == 0) firstFailureAt = now;
        failures++;
        // Keep the previous state on the first miss: the UI must not flash
        // 离线 just because the radio was waking up after an app switch.
        if (failures >= 2 && now - firstFailureAt >= GRACE_MS) {
            publish(false);
        }
    }

    private static void publish(final boolean state) {
        boolean changed = !known || online != state;
        known = true;
        online = state;
        if (!changed) return;
        MAIN.post(new Runnable() {
            @Override public void run() {
                Listener cur = listener;
                if (cur != null) cur.onPresence(isOnline());
            }
        });
    }

    /** A one-shot /health call. At most one probe runs at a time. */
    public static void probe(final Context c) { probe(c, 1); }

    private static void probe(final Context c, final int stage) {
        if (probing) return;
        probing = true;
        final Context app = c.getApplicationContext() == null
                ? c : c.getApplicationContext();
        appContext = app;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    ChatClient.ping(Store.url(app), new ChatClient.PingCallback() {
                        @Override public void onResult(boolean ok, String detail) {
                            probing = false;
                            // ping() has already called Presence.mark(ok).
                            if (!ok) scheduleRetry(stage);
                        }
                    });
                } catch (Exception e) {
                    probing = false;
                    mark(false);
                    scheduleRetry(stage);
                }
            }
        }, "presence-probe").start();
    }

    /** A failed probe looks again quickly instead of waiting for the 45 s tick. */
    private static void scheduleRetry(final int next) {
        if (next > RETRY_DELAYS.length) return;
        final Context app = appContext;
        if (app == null || failures == 0) return;
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                if (failures == 0) return;  // another request already proved we're online
                probe(app, next + 1);
            }
        }, RETRY_DELAYS[next - 1]);
    }
}
