package com.example.cloudserver.domain.model

enum class RemoteProtocolType(val title: String, val defaultPort: Int) {
    FTP("FTP", 21),
    WEBDAV("WebDAV", 80),
    SMB("SMB", 445)
}

/** An outgoing connection to a file server on another machine. */
data class RemoteConnection(
    val id: Long = 0L,
    val protocol: RemoteProtocolType = RemoteProtocolType.FTP,
    val displayName: String = "",
    val host: String = "",
    val port: Int = protocol.defaultPort,
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val path: String = "/",
    val tlsEnabled: Boolean = false
) {
    val title: String get() = displayName.ifBlank { host }
}

data class RemoteEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0L,
    val lastModified: Long = 0L
)
