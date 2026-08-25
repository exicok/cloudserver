package com.example.cloudserver.domain.model

enum class ProtocolType(val title: String, val defaultPort: Int, val defaultRootUri: String = "") {
    WEBDAV("WebDAV", 8080),
    FTP("FTP", 5656),
    SMB("SMB", 445, "/data/local")
}

enum class ServerState { STOPPED, STARTING, RUNNING, ERROR }

data class ServerConfig(
    val protocol: ProtocolType,
    val enabled: Boolean = false,
    val port: Int = protocol.defaultPort,
    val displayName: String = protocol.title,
    val rootUri: String = protocol.defaultRootUri,
    val useRootAccess: Boolean = false,
    val username: String = "admin",
    val password: String = "",
    val readOnly: Boolean = false,
    val allowAnonymous: Boolean = false,
    val startOnBoot: Boolean = false,
    val tlsEnabled: Boolean = false
)

data class ServerRuntime(
    val state: ServerState = ServerState.STOPPED,
    val connections: Int = 0,
    val bytesUploaded: Long = 0,
    val bytesDownloaded: Long = 0,
    val startedAt: Long? = null,
    val error: String? = null
)

data class ServerSnapshot(
    val config: ServerConfig,
    val runtime: ServerRuntime = ServerRuntime()
)

enum class LogLevel { INFO, SUCCESS, WARNING, ERROR }

data class ServerLog(
    val id: Long = System.nanoTime(),
    val timestamp: Long = System.currentTimeMillis(),
    val protocol: ProtocolType? = null,
    val level: LogLevel = LogLevel.INFO,
    val message: String
)
