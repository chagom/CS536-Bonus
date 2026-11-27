package com.goeum.glass_sender;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import androidx.annotation.Nullable;

/** Keeps the X3 streaming process eligible to run while the display activity is paused. */
public class StreamingKeepAliveService extends Service {
    private static final String CHANNEL_ID = "streaming_keep_alive";
    private static final int NOTIFICATION_ID = 1001;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i("StreamingKeepAlive", "Starting foreground streaming service");
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification());

        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);

        if (powerManager != null) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    getPackageName() + ":streaming"
            );
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }

        // Wi-Fi power saving delays frames in bursts; the stream is live video.
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(
                Context.WIFI_SERVICE);

        if (wifi != null) {
            wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                    getPackageName() + ":streaming");
            wifiLock.setReferenceCounted(false);
            wifiLock.acquire();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.i("StreamingKeepAlive", "Stopping foreground streaming service");

        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }

        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }

        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Camera streaming",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("Keeps the glasses camera stream active");
        NotificationManager manager = getSystemService(NotificationManager.class);

        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("BonusGlass streaming")
                .setContentText("Keeping the camera stream active")
                .setOngoing(true)
                .build();
    }
}
