package com.familychat.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Blue-Connection চালু থাকলে অ্যাপ ব্যাকগ্রাউন্ডে গেলেও ব্লুটুথ সংযোগ বাঁচিয়ে রাখে
 * (নইলে অ্যান্ড্রয়েড প্রসেস বন্ধ করে দিত, কাছের কেউ মেসেজ পাঠাতে পারত না)।
 * শুধু একটা স্থায়ী নোটিফিকেশন দেখায়; আসল কাজ BlueConnection-এ।
 */
public class BlueConnectionService extends Service {

    private static final String CHANNEL = "blue_connection";
    private static final int NOTI_ID = 4107;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Blue-Connection",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, BlueConnectionActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setContentTitle("Blue-Connection চালু")
                .setContentText("কাছের Family Chat ব্যবহারকারীরা ব্লুটুথে আপনাকে মেসেজ পাঠাতে পারবে")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setOngoing(true)
                .setContentIntent(pi);
        try {
            startForeground(NOTI_ID, b.build());
        } catch (Throwable e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        BlueConnection.ensure();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
