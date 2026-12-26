package com.trackvn.live;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;

public class OrderMonitorService extends Service {
    public static final String CHANNEL_BG_ID = "trackvn_background_monitor";
    private static final int FOREGROUND_ID = 1001;

    @Override
    public void onCreate() {
        super.onCreate();
        createBackgroundChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_BG_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("TrackVN Live đang theo dõi đơn hàng")
                .setContentText("Tự động báo về điện thoại khi đơn sắp giao, bị hủy hoặc giao lỗi.")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setContentIntent(pendingIntent)
                .build();

        startForeground(FOREGROUND_ID, notification);
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createBackgroundChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_BG_ID,
                    "Theo dõi đơn hàng chạy nền",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("Giữ ứng dụng TrackVN Live hoạt động nền để đẩy thông báo đơn hàng.");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }
}
