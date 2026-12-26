package com.example.core.hybrid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.example.MainActivity
import com.example.TronTalkApplication
import com.example.R

/** Explicitly enabled from the visible Activity; never starts silently or after reboot. */
class RadioForegroundService : Service() {
    companion object {
        const val ACTION_START = "id.my.hediherdiawan.trontalk.action.BACKGROUND_START"
        const val ACTION_STOP = "id.my.hediherdiawan.trontalk.action.BACKGROUND_STOP"
        private const val CHANNEL = "tron_radio_active"
        private const val NOTIFICATION_ID = 218
    }
    private val vm get() = (application as TronTalkApplication).radioViewModel
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            vm.releasePtt()
            vm.stopAllConnections()
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "TRON TALK – Radio aktif", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 2, Intent(this, RadioForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val notification = builder.setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("TRON TALK · Radio aktif")
            .setContentText("Menerima suara; mikrofon hanya saat PTT.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Putus & hentikan", stop).build())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification,
                    (if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else startForeground(NOTIFICATION_ID, notification)
            vm.setBackgroundActive(true)
        } catch (e: Exception) {
            vm.setBackgroundActive(false)
            vm.reportHybridStatus("Layanan foreground ditolak oleh Android. Buka aplikasi dan periksa izin.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        vm.releasePtt()
        vm.stopAllConnections()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }
    override fun onDestroy() {
        vm.releasePtt()
        vm.setBackgroundActive(false)
        super.onDestroy()
    }
}
