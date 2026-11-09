package com.example.cloudserver.presentation

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.cloudserver.data.RemoteConnectionRepository
import com.example.cloudserver.data.ServerRepository
import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.RemoteConnection
import com.example.cloudserver.domain.model.ServerConfig
import com.example.cloudserver.domain.model.ServerSnapshot
import com.example.cloudserver.service.ServerForegroundService
import com.example.cloudserver.service.ServerHealthWorker
import com.example.cloudserver.service.ServerRuntimeRegistry
import com.example.cloudserver.domain.model.LogLevel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ServerViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ServerRepository.get(application)
    private val remoteRepository = RemoteConnectionRepository.get(application)

    val servers = combine(repository.configs, ServerRuntimeRegistry.runtimes) { configs, runtimes ->
        configs.map { ServerSnapshot(it, runtimes.getValue(it.protocol)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProtocolType.entries.map { ServerSnapshot(ServerConfig(it)) })
    val logs = ServerRuntimeRegistry.logs
    val remoteConnections = remoteRepository.connections
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            repository.ensureDefaults()
            ServerHealthWorker.schedule(application)
            ServerRuntimeRegistry.log(null, "CloudDock 管理器已就绪", LogLevel.SUCCESS)
        }
    }

    fun setRunning(protocol: ProtocolType, running: Boolean) {
        viewModelScope.launch {
            val config = servers.value.first { it.config.protocol == protocol }.config.copy(enabled = running)
            repository.save(config)
            ServerRuntimeRegistry.log(protocol, if (running) "用户请求启动服务" else "用户请求停止服务")
            ServerForegroundService.setRunning(getApplication(), protocol, running)
        }
    }

    fun update(config: ServerConfig) {
        viewModelScope.launch {
            val wasRunning = servers.value.firstOrNull { it.config.protocol == config.protocol }?.config?.enabled == true
            repository.save(config)
            ServerRuntimeRegistry.log(config.protocol, "服务器配置已更新")
            if (wasRunning) {
                ServerForegroundService.setRunning(getApplication(), config.protocol, false)
                ServerForegroundService.setRunning(getApplication(), config.protocol, true)
            }
        }
    }

    fun clearLogs() = ServerRuntimeRegistry.clearLogs()

    suspend fun remoteConnection(id: Long): RemoteConnection? = remoteRepository.get(id)

    suspend fun saveRemote(connection: RemoteConnection) = remoteRepository.save(connection)

    suspend fun deleteRemote(id: Long) = remoteRepository.delete(id)
}
