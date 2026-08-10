package com.example.cloudserver.service

import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.ServerRuntime
import com.example.cloudserver.domain.model.ServerLog
import com.example.cloudserver.domain.model.LogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

object ServerRuntimeRegistry {
    private val mutable = MutableStateFlow(ProtocolType.entries.associateWith { ServerRuntime() })
    val runtimes: StateFlow<Map<ProtocolType, ServerRuntime>> = mutable
    private val mutableLogs = MutableStateFlow<List<ServerLog>>(emptyList())
    val logs: StateFlow<List<ServerLog>> = mutableLogs

    fun update(protocol: ProtocolType, transform: (ServerRuntime) -> ServerRuntime) {
        mutable.update { current -> current + (protocol to transform(current.getValue(protocol))) }
    }

    fun log(protocol: ProtocolType?, message: String, level: LogLevel = LogLevel.INFO) {
        mutableLogs.update { current -> (listOf(ServerLog(protocol = protocol, level = level, message = message)) + current).take(MAX_LOGS) }
    }

    fun clearLogs() {
        mutableLogs.value = emptyList()
    }

    private const val MAX_LOGS = 500
}
