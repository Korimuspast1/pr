package com.luckypather.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import com.luckypather.R;
import com.luckypather.core.LocalProxy;

public final class ProxyService extends Service {
    public static final String ACTION_START = "com.luckypather.action.START_PROXY";
    public static final String ACTION_STOP = "com.luckypather.action.STOP_PROXY";
    public static final String ACTION_STATE = "com.luckypather.action.PROXY_STATE";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_STATE = "state";
    private static final String CHANNEL = "lucky-pather-proxy";
    private static LocalProxy proxy;
    private static volatile boolean running;
    private static volatile int port = LocalProxy.DEFAULT_PORT;
    private static volatile String last = "Прокси остановлен";

    public static boolean running() { return running; }
    public static int port() { return port; }
    public static String last() { return last; }

    public IBinder onBind(Intent intent) { return null; }

    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) { stop(); return START_NOT_STICKY; }
        if (running) { state(); return START_NOT_STICKY; }
        int requested = intent == null ? LocalProxy.DEFAULT_PORT : intent.getIntExtra(EXTRA_PORT, LocalProxy.DEFAULT_PORT);
        try {
            Notification notification = notification(requested);
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); else startForeground(1, notification);
            proxy = new LocalProxy(requested, true, new LocalProxy.Listener() { public void event(String message) { last = message; state(); } });
            proxy.start(); port = proxy.port(); running = true; last = "127.0.0.1:" + port; state();
        } catch (Exception e) { last = "Ошибка прокси: " + e.getMessage(); running = false; state(); stopSelf(); }
        return START_NOT_STICKY;
    }

    public void onDestroy() { if (proxy != null) { proxy.close(); proxy = null; } running = false; last = "Прокси остановлен"; state(); super.onDestroy(); }

    private void stop() { if (proxy != null) { proxy.close(); proxy = null; } running = false; last = "Прокси остановлен"; state(); stopForeground(Service.STOP_FOREGROUND_REMOVE); stopSelf(); }

    private void state() { Intent intent = new Intent(ACTION_STATE); intent.setPackage(getPackageName()); intent.putExtra(EXTRA_STATE, last); sendBroadcast(intent); }

    private Notification notification(int requested) {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) { NotificationChannel channel = new NotificationChannel(CHANNEL, "Локальный прокси", NotificationManager.IMPORTANCE_LOW); channel.setDescription("Локальный HTTP-мок Lucky Pather"); manager.createNotificationChannel(channel); }
        Intent open = new Intent(this, MainActivity.class); open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL);
        return builder.setContentTitle(getString(R.string.notification_title)).setContentText("127.0.0.1:" + requested + " · " + getString(R.string.notification_text)).setSmallIcon(R.drawable.ic_launcher).setContentIntent(pending).setOngoing(true).build();
    }
}
