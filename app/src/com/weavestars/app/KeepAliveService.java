package com.weavestars.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Quiet foreground keep-alive for the phone-only brain.
 *
 * Without a foreground service the process is an ordinary cached process once
 * the screen goes off, so OEM memory cleaners kill it and the 15-minute
 * proactive alarm never gets a chance to run. This service holds no WakeLock:
 * foreground priority alone keeps the process alive while letting the CPU
 * sleep normally between ticks.
 */
public final class KeepAliveService extends Service {
    private static final String CHANNEL = "weavestars_keepalive";
    private static final int NOTIFY_ID = 0x5143;

    /** Start or stop to match the saved switch (on by default). */
    public static void sync(Context c) {
        try {
            boolean on = Store.p(c).getBoolean("keepalive_on", true);
            Intent i = new Intent(c, KeepAliveService.class);
            if (on) {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
                else c.startService(i);
            } else {
                c.stopService(i);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFY_ID, notification());
        // Re-arm the wake alarm in case an OEM froze it while the process was down.
        LocalScheduler.schedule(this);
        return START_STICKY;
    }

    private Notification notification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "后台保活", NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("保持织星在熄屏后能按时生成主动消息");
            ch.setShowBadge(false);
            NotificationManager nm = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
            b.setPriority(Notification.PRIORITY_MIN);
        }
        return b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("织星 · 后台运行中")
                .setContentText("熄屏后仍会按时开口")
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
