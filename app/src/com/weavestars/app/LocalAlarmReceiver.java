package com.weavestars.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/** Pure-local wake alarm for the phone-side proactive scheduler. */
public final class LocalAlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_TICK = "com.weavestars.app.LOCAL_TICK";
    public static final String ACTION_SAFETY = "com.weavestars.app.LOCAL_SAFETY";

    @Override public void onReceive(final Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        String action = intent == null ? "" : intent.getAction();
        // Restore the quiet keep-alive service whenever the system wakes us,
        // in case an OEM killed it while the screen was off.
        KeepAliveService.sync(app);
        // Safety alarm: light recovery only, never runs the model.
        if (ACTION_SAFETY.equals(action)) {
            try { QQBotService.sync(app); } catch (Throwable ignored) {}
            LocalScheduler.schedule(app);
            return;
        }
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl = pm == null ? null
                : pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "WeaveStars:localtick");
        if (wl != null) wl.acquire(60000L);
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    try { QQBotService.sync(app); } catch (Throwable ignored) {}
                    LocalScheduler.tick(app, new Runnable() {
                        @Override public void run() {
                            if (wl != null && wl.isHeld()) wl.release();
                        }
                    });
                } catch (Exception e) {
                    LocalLog.error(app, "LOCAL_ALARM", e);
                    if (wl != null && wl.isHeld()) wl.release();
                }
            }
        }, "weavestars-alarm").start();
    }
}
