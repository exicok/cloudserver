package com.example.cloudserver.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.cloudserver.data.ServerRepository
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                if (ServerRepository.get(context).getAll().any { it.startOnBoot && it.enabled }) {
                    runCatching { ServerForegroundService.restore(context) }
                }
                ServerHealthWorker.schedule(context)
            } finally {
                pending.finish()
            }
        }
    }
}

class ServerHealthWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val enabled = ServerRepository.get(applicationContext).getAll().any { it.enabled }
        if (enabled) runCatching { ServerForegroundService.restore(applicationContext) }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_NAME = "server-health"
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ServerHealthWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
