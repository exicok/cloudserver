package com.example.cloudserver.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.cloudserver.MainActivity
import com.example.cloudserver.R
import com.example.cloudserver.data.ServerRepository
import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.ServerConfig
import com.example.cloudserver.domain.model.ServerState
import com.example.cloudserver.domain.model.LogLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class ServerForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engines: Map<ProtocolType, ProtocolEngine> by lazy(LazyThreadSafetyMode.NONE) {
        mapOf(
            ProtocolType.WEBDAV to WebDavEngine(this),
            ProtocolType.FTP to FtpEngine(this),
            ProtocolType.SMB to SmbEngine(this)
        )
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification(emptyList()))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        scope.launch {
            val repository = ServerRepository.get(this@ServerForegroundService)
            val configs = repository.getAll()
            when (intent?.action) {
                ACTION_START -> intent.getStringExtra(EXTRA_PROTOCOL)?.let { name ->
                    val protocol = ProtocolType.valueOf(name)
                    configs.firstOrNull { it.protocol == protocol }?.let { startConfigured(it) }
                }
                ACTION_STOP -> intent.getStringExtra(EXTRA_PROTOCOL)?.let { name -> engines[ProtocolType.valueOf(name)]?.stop() }
                ACTION_STOP_ALL -> engines.values.forEach { it.stop() }
                else -> configs.filter { it.enabled }.forEach { startConfigured(it) }
            }
            refreshNotification(configs)
        }
        return START_STICKY
    }

    private suspend fun startConfigured(config: ServerConfig) {
        if (!config.useRootAccess && SharedFileTree(this, config.rootUri).resolve("/") == null) {
            val message = if (android.os.LocaleList.getAdjustedDefault()[0].language.startsWith("zh")) "请先选择一个可读取的共享目录" else "Choose a readable shared directory first"
            ServerRuntimeRegistry.update(config.protocol) {
                it.copy(state = ServerState.ERROR, error = message)
            }
            ServerRuntimeRegistry.log(config.protocol, message, LogLevel.ERROR)
            return
        }
        val rootPathValid = !config.useRootAccess || RootAccess.validateDirectory(config.rootUri)
        if (!rootPathValid) {
            val message = if (android.os.LocaleList.getAdjustedDefault()[0].language.startsWith("zh")) "Root 目录不可用：${config.rootUri}" else "Root directory is unavailable: ${config.rootUri}"
            ServerRuntimeRegistry.update(config.protocol) {
                it.copy(state = ServerState.ERROR, error = message)
            }
            ServerRuntimeRegistry.log(config.protocol, message, LogLevel.ERROR)
            return
        }
        if (config.useRootAccess) {
            ServerRuntimeRegistry.log(config.protocol, "已授权 Root 根目录 ${config.rootUri}", LogLevel.SUCCESS)
        }
        engines[config.protocol]?.start(config)
    }

    private fun refreshNotification(configs: List<ServerConfig>) {
        val running = configs.filter { ServerRuntimeRegistry.runtimes.value[it.protocol]?.state?.name == "RUNNING" }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(running))
        if (configs.none { it.enabled }) stopSelf()
    }

    private fun notification(running: List<ServerConfig>) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(if (running.isEmpty()) getString(R.string.notification_preparing) else resources.getQuantityString(R.plurals.notification_running_count, running.size, running.size))
        .setContentText(running.joinToString(" · ") { "${it.protocol.title}:${it.port}" }.ifBlank { getString(R.string.notification_syncing) })
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setOngoing(true)
        .setSilent(true)
        .build()

    private fun createNotificationChannel() {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel_servers), NotificationManager.IMPORTANCE_LOW).apply {
            description = getString(R.string.notification_channel_servers_description)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onDestroy() {
        runBlocking(Dispatchers.IO) { engines.values.forEach { it.stop() } }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "file_servers"
        private const val NOTIFICATION_ID = 4102
        private const val EXTRA_PROTOCOL = "protocol"
        const val ACTION_START = "com.example.cloudserver.START"
        const val ACTION_STOP = "com.example.cloudserver.STOP"
        const val ACTION_STOP_ALL = "com.example.cloudserver.STOP_ALL"

        fun setRunning(context: Context, protocol: ProtocolType, running: Boolean) {
            val intent = Intent(context, ServerForegroundService::class.java).apply {
                action = if (running) ACTION_START else ACTION_STOP
                putExtra(EXTRA_PROTOCOL, protocol.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun restore(context: Context) = ContextCompat.startForegroundService(context, Intent(context, ServerForegroundService::class.java))
    }
}
