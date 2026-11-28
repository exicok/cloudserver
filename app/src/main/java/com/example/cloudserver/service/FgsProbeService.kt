package com.example.cloudserver.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Minimal reproduction probe. Attempts startForeground with several service
 * types in one run so a single install tells us which types Android 17 accepts.
 * Declared in the manifest with a specialUse type but the runtime call passes
 * each candidate explicitly, which is what the system validates.
 */
class FgsProbeService : Service() {
    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "onCreate entered")
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "probe", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("FGS probe")
            .build()

        val candidates = listOf(
            "SPECIAL_USE" to ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            "DATA_SYNC" to ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            "CONNECTED_DEVICE" to ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
        for ((name, type) in candidates) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) break
            try {
                // Each acceptance puts us in the foreground; a rejection throws and
                // we simply try the next candidate. First success is our answer.
                startForeground(NOTIFICATION_ID, notification, type)
                Log.i(TAG, "TYPE $name ACCEPTED")
                return
            } catch (t: Throwable) {
                Log.e(TAG, "TYPE $name REJECTED: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
        Log.i(TAG, "no candidate type accepted")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand reached")
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val TAG = "FgsProbe"
        private const val CHANNEL_ID = "fgs_probe"
        private const val NOTIFICATION_ID = 9901
    }
}
