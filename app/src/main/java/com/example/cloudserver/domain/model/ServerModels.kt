package com.example.cloudserver.domain.model

enum class ProtocolType(val title: String, val defaultPort: Int) {
    WEBDAV("WebDAV", 8080),
    FTP("FTP", 21),
    SMB("SMB", 4450)
}

enum class ServerState { STOPPED, STARTING, RUNNING, ERROR }

enum class FtpIsolationMode { BUILTIN, CHROOT, PROOT }

data class ServerConfig(
    val protocol: ProtocolType,
    val enabled: Boolean = false,
    val port: Int = protocol.defaultPort,
    val displayName: String = protocol.title,
    val rootUri: String = "",
    val useRootAccess: Boolean = false,
    val username: String = "admin",
    val password: String = "",
    val readOnly: Boolean = false,
    val allowAnonymous: Boolean = false,
    val startOnBoot: Boolean = false,
    val tlsEnabled: Boolean = false,
    val ftpIsolationMode: FtpIsolationMode = FtpIsolationMode.BUILTIN,
    val prootExecutable: String = "/data/local/tmp/proot",
    val ftpDaemonExecutable: String = "/bin/busybox"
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
