package com.example.cloudserver.service

import android.content.Context
import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.ServerConfig
import com.example.cloudserver.domain.model.ServerState
import com.example.cloudserver.domain.model.LogLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal fun runtimeText(zh: String, en: String): String =
    if (android.os.LocaleList.getAdjustedDefault()[0].language.startsWith("zh")) zh else en

internal interface ProtocolEngine {
    val protocol: ProtocolType
    suspend fun start(config: ServerConfig)
    suspend fun stop()

    /** Re-establishes whatever the kernel may have dropped underneath a running listener. */
    suspend fun restoreBindings()
}

internal abstract class TcpProtocolEngine(
    context: Context,
    final override val protocol: ProtocolType
) : ProtocolEngine {
    protected val appContext = context.applicationContext
    private var scope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val outboundBytes = AtomicLong()
    private val inboundBytes = AtomicLong()
    private var forwardedPorts: Pair<Int, Int>? = null

    override suspend fun start(config: ServerConfig) {
        if (acceptJob?.isActive == true) return
        outboundBytes.set(0L)
        inboundBytes.set(0L)
        ServerRuntimeRegistry.update(protocol) {
            it.copy(
                state = ServerState.STARTING,
                bytesUploaded = 0L,
                bytesDownloaded = 0L,
                error = null
            )
        }
        val listenPort = if (config.port < 1024) privilegedPortBinding(config.port) ?: return else config.port
        ServerRuntimeRegistry.log(
            protocol,
            if (listenPort == config.port) "正在监听 0.0.0.0:${config.port}"
            else "Root 转发 0.0.0.0:${config.port} → 127.0.0.1:$listenPort"
        )
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clientSlots = Semaphore(MAX_CONCURRENT_CLIENTS)
        scope = newScope
        acceptJob = newScope.launch {
            try {
                serverSocket = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(listenPort), SOCKET_BACKLOG)
                }
                ServerRuntimeRegistry.update(protocol) {
                    it.copy(state = ServerState.RUNNING, startedAt = System.currentTimeMillis())
                }
                ServerRuntimeRegistry.log(protocol, "${config.displayName} 已在端口 ${config.port} 启动", LogLevel.SUCCESS)
                while (isActive) {
                    clientSlots.acquire()
                    val client = try {
                        serverSocket?.accept()
                    } catch (error: Exception) {
                        clientSlots.release()
                        throw error
                    }
                    if (client == null) {
                        clientSlots.release()
                        break
                    }
                    launch {
                        try {
                            serveClient(client, config)
                        } finally {
                            clientSlots.release()
                        }
                    }
                }
            } catch (error: Exception) {
                if (isActive) ServerRuntimeRegistry.update(protocol) {
                    it.copy(state = ServerState.ERROR, error = error.message ?: "无法启动服务")
                }
                if (isActive) ServerRuntimeRegistry.log(protocol, error.message ?: "无法启动服务", LogLevel.ERROR)
                forwardedPorts?.let { (external, internal) ->
                    RootAccess.removePortForward(external, internal)
                    forwardedPorts = null
                }
            }
        }
    }

    private suspend fun privilegedPortBinding(externalPort: Int): Int? {
        val internalPort = 10_000 + externalPort + protocol.ordinal * 1_000
        if (!RootAccess.isAvailable()) {
            val message = runtimeText("端口 $externalPort 需要 Root 权限；请授权 su 或改用 1024 以上端口", "Port $externalPort requires Root; grant su access or use a port above 1023")
            ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.ERROR, error = message) }
            ServerRuntimeRegistry.log(protocol, message, LogLevel.ERROR)
            return null
        }
        if (!RootAccess.installPortForward(externalPort, internalPort)) {
            val message = runtimeText("无法创建 Root 端口转发 $externalPort → $internalPort", "Unable to create Root port forwarding $externalPort → $internalPort")
            ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.ERROR, error = message) }
            ServerRuntimeRegistry.log(protocol, message, LogLevel.ERROR)
            return null
        }
        forwardedPorts = externalPort to internalPort
        ServerRuntimeRegistry.log(protocol, "Root 端口转发已启用", LogLevel.SUCCESS)
        return internalPort
    }

    private suspend fun serveClient(socket: Socket, config: ServerConfig) {
        ServerRuntimeRegistry.update(protocol) { it.copy(connections = it.connections + 1) }
        ServerRuntimeRegistry.log(protocol, "客户端 ${socket.inetAddress.hostAddress ?: "unknown"} 已连接")
        try {
            socket.use { handle(it, config) }
        } catch (_: Exception) {
            // A malformed or interrupted client must not terminate the listening server.
        } finally {
            ServerRuntimeRegistry.update(protocol) {
                it.copy(
                    connections = (it.connections - 1).coerceAtLeast(0),
                    bytesUploaded = outboundBytes.get(),
                    bytesDownloaded = inboundBytes.get()
                )
            }
            ServerRuntimeRegistry.log(protocol, "客户端 ${socket.inetAddress.hostAddress ?: "unknown"} 已断开")
        }
    }

    protected fun recordOutboundFile(path: String, bytes: Long, startedAtNanos: Long) {
        val total = outboundBytes.addAndGet(bytes.coerceAtLeast(0L))
        TrafficLedger.record(appContext, bytes)
        ServerRuntimeRegistry.update(protocol) { it.copy(bytesUploaded = maxOf(it.bytesUploaded, total)) }
        ServerRuntimeRegistry.log(
            protocol,
            runtimeText(
                "上行完成（发送）：$path · ${formatTransferBytes(bytes)} · 耗时 ${formatTransferDuration(startedAtNanos)}",
                "Outbound complete (sent): $path · ${formatTransferBytes(bytes)} · ${formatTransferDuration(startedAtNanos)}"
            ),
            LogLevel.SUCCESS
        )
    }

    protected fun recordInboundFile(path: String, bytes: Long, startedAtNanos: Long) {
        val total = inboundBytes.addAndGet(bytes.coerceAtLeast(0L))
        TrafficLedger.record(appContext, bytes)
        ServerRuntimeRegistry.update(protocol) { it.copy(bytesDownloaded = maxOf(it.bytesDownloaded, total)) }
        ServerRuntimeRegistry.log(
            protocol,
            runtimeText(
                "下行完成（接收）：$path · ${formatTransferBytes(bytes)} · 耗时 ${formatTransferDuration(startedAtNanos)}",
                "Inbound complete (received): $path · ${formatTransferBytes(bytes)} · ${formatTransferDuration(startedAtNanos)}"
            ),
            LogLevel.SUCCESS
        )
    }

    protected fun recordFileFailure(path: String, outbound: Boolean, startedAtNanos: Long) {
        ServerRuntimeRegistry.log(
            protocol,
            runtimeText(
                "${if (outbound) "上行（发送）" else "下行（接收）"}失败：$path · 耗时 ${formatTransferDuration(startedAtNanos)}",
                "${if (outbound) "Outbound (send)" else "Inbound (receive)"} failed: $path · ${formatTransferDuration(startedAtNanos)}"
            ),
            LogLevel.ERROR
        )
    }

    protected fun recordDeletion(path: String, directory: Boolean) {
        ServerRuntimeRegistry.log(
            protocol,
            runtimeText(
                "已删除${if (directory) "目录" else "文件"}：$path",
                "Deleted ${if (directory) "directory" else "file"}: $path"
            ),
            LogLevel.SUCCESS
        )
    }
    protected abstract fun handle(socket: Socket, config: ServerConfig)

    private fun formatTransferDuration(startedAtNanos: Long): String {
        val elapsedMillis = ((System.nanoTime() - startedAtNanos).coerceAtLeast(0L) / 1_000_000L)
        return if (elapsedMillis < 1_000L) "${elapsedMillis} ms" else "%.2f s".format(java.util.Locale.US, elapsedMillis / 1_000.0)
    }

    private fun formatTransferBytes(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        return when {
            safeBytes < 1_024L -> "$safeBytes B"
            safeBytes < 1_048_576L -> "%.1f KiB".format(java.util.Locale.US, safeBytes / 1_024.0)
            safeBytes < 1_073_741_824L -> "%.1f MiB".format(java.util.Locale.US, safeBytes / 1_048_576.0)
            else -> "%.2f GiB".format(java.util.Locale.US, safeBytes / 1_073_741_824.0)
        }
    }

    private companion object {
        const val SOCKET_BACKLOG = 256
        const val MAX_CONCURRENT_CLIENTS = 64
    }

    override suspend fun restoreBindings() {
        val binding = forwardedPorts ?: return
        val (external, internal) = binding
        if (RootAccess.installPortForward(external, internal)) {
            ServerRuntimeRegistry.log(
                protocol,
                runtimeText("Root 端口转发已重建 $external → $internal", "Root port forwarding rebuilt $external → $internal"),
                LogLevel.SUCCESS
            )
        } else {
            ServerRuntimeRegistry.log(
                protocol,
                runtimeText("Root 端口转发重建失败 $external → $internal", "Root port forwarding rebuild failed $external → $internal"),
                LogLevel.ERROR
            )
        }
    }

    override suspend fun stop() {
        runCatching { serverSocket?.close() }
        acceptJob?.cancel()
        scope?.cancel()
        acceptJob = null
        scope = null
        serverSocket = null
        forwardedPorts?.let { (external, internal) ->
            RootAccess.removePortForward(external, internal)
            ServerRuntimeRegistry.log(protocol, "Root 端口转发已移除")
            forwardedPorts = null
        }
        ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.STOPPED, connections = 0, startedAt = null) }
        ServerRuntimeRegistry.log(protocol, "服务已停止", LogLevel.WARNING)
    }
}

internal class WebDavEngine(context: Context) : TcpProtocolEngine(context, ProtocolType.WEBDAV) {
    private val trees = ConcurrentHashMap<String, SharedFileTree>()

    override fun handle(socket: Socket, config: ServerConfig) {
        socket.soTimeout = TRANSFER_TIMEOUT_MS
        val input = socket.getInputStream()
        val request = readHttpLine(input) ?: return
        val parts = request.split(' ')
        val method = parts.firstOrNull().orEmpty().uppercase()
        val requestPath = runCatching {
            URI(parts.getOrNull(1) ?: "/").rawPath?.ifBlank { "/" } ?: "/"
        }.getOrDefault("/")
        val headers = buildMap {
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isBlank()) break
                val delimiter = line.indexOf(':')
                if (delimiter > 0) put(line.substring(0, delimiter).lowercase(), line.substring(delimiter + 1).trim())
            }
        }
        if (!authorized(headers["authorization"], config)) {
            respond(socket, "401 Unauthorized", "text/plain", "Authentication required", "WWW-Authenticate: Basic realm=\"CloudDock\"\r\n")
            return
        }
        val tree = trees.computeIfAbsent("${config.rootUri}|${config.useRootAccess}") {
            SharedFileTree(appContext, config.rootUri, config.useRootAccess)
        }
        val resource = tree.resolve(requestPath, decodeUrl = true)
        when (method) {
            "OPTIONS" -> respond(socket, "200 OK", "text/plain", ByteArray(0), "Allow: OPTIONS, GET, HEAD, PROPFIND, PUT, MKCOL, DELETE\r\nDAV: 1\r\n")
            "PROPFIND" -> {
                if (resource == null) {
                    respond(socket, "404 Not Found", "text/plain", "Not found".toByteArray())
                    return
                }
                val resources = if (resource.isDirectory && headers["depth"] != "0") {
                    listOf(resource) + tree.children(resource)
                } else listOf(resource)
                val body = buildString {
                    append("<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\">")
                    resources.forEach { append(webDavResponse(it)) }
                    append("</d:multistatus>")
                }.toByteArray(StandardCharsets.UTF_8)
                respond(socket, "207 Multi-Status", "application/xml; charset=utf-8", body)
            }
            "GET", "HEAD" -> {
                if (resource == null) {
                    respond(socket, "404 Not Found", "text/plain", "Not found".toByteArray())
                    return
                }
                if (resource.isDirectory) {
                    val directoryPage = directoryHtml(resource, tree.children(resource)).toByteArray(StandardCharsets.UTF_8)
                    respond(
                        socket,
                        "200 OK",
                        "text/html; charset=utf-8",
                        if (method == "HEAD") ByteArray(0) else directoryPage,
                        contentLength = directoryPage.size.toLong()
                    )
                    return
                }
                if (method == "HEAD") {
                    respond(socket, "200 OK", resource.mimeType ?: "application/octet-stream", ByteArray(0), contentLength = resource.size)
                } else {
                    val input = runCatching { tree.open(resource) }.getOrNull()
                    if (input == null) {
                        respond(socket, "403 Forbidden", "text/plain", "File is not readable".toByteArray())
                        return
                    }
                    input.use { stream ->
                        val startedAtNanos = System.nanoTime()
                        val output = socket.getOutputStream()
                        val header = responseHeaders("200 OK", resource.mimeType ?: "application/octet-stream", resource.size)
                        output.write(header)
                        val sent = stream.copyTo(output, TRANSFER_BUFFER_SIZE)
                        output.flush()
                        recordOutboundFile(resource.path, sent, startedAtNanos)
                    }
                }
            }
            "PUT" -> {
                if (config.readOnly) {
                    respond(socket, "403 Forbidden", "text/plain", "This share is read-only")
                    return
                }
                val contentLength = headers["content-length"]?.toLongOrNull()
                val chunked = headers["transfer-encoding"]
                    ?.split(',')
                    ?.any { it.trim().equals("chunked", ignoreCase = true) } == true
                if (!chunked && (contentLength == null || contentLength < 0L)) {
                    respond(socket, "411 Length Required", "text/plain", "Content-Length is required")
                    return
                }
                if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                        flush()
                    }
                }
                val requestBody = if (chunked) chunkedInput(input) else input
                val startedAtNanos = System.nanoTime()
                val uploaded = tree.write(requestPath, requestBody, if (chunked) null else contentLength, decodeUrl = true)
                val complete = uploaded != null && (chunked || uploaded == contentLength)
                if (complete) {
                    val transferredPath = tree.resolve(requestPath, decodeUrl = true)?.path ?: requestPath
                    recordInboundFile(transferredPath, uploaded ?: 0L, startedAtNanos)
                    respond(socket, if (resource == null) "201 Created" else "204 No Content", "text/plain", ByteArray(0))
                } else {
                    recordFileFailure(requestPath, outbound = false, startedAtNanos)
                    respond(socket, "409 Conflict", "text/plain", "Unable to write the target file")
                }
            }
            "MKCOL" -> {
                if (config.readOnly) {
                    respond(socket, "403 Forbidden", "text/plain", "This share is read-only")
                } else if (resource != null) {
                    respond(socket, "405 Method Not Allowed", "text/plain", "The target already exists")
                } else if (tree.createDirectory(requestPath, decodeUrl = true)) {
                    respond(socket, "201 Created", "text/plain", ByteArray(0))
                } else {
                    respond(socket, "409 Conflict", "text/plain", "Unable to create the directory")
                }
            }
            "DELETE" -> {
                if (config.readOnly) {
                    respond(socket, "403 Forbidden", "text/plain", "This share is read-only")
                    return
                }
                val target = resource
                when (tree.delete(requestPath, recursive = true, decodeUrl = true)) {
                    DeleteResult.DELETED -> {
                        recordDeletion(target?.path ?: requestPath, target?.isDirectory == true)
                        respond(socket, "204 No Content", "text/plain", ByteArray(0))
                    }
                    DeleteResult.NOT_FOUND -> respond(socket, "404 Not Found", "text/plain", "Not found")
                    DeleteResult.ROOT_FORBIDDEN -> respond(socket, "403 Forbidden", "text/plain", "The shared root cannot be deleted")
                    DeleteResult.NOT_EMPTY -> respond(socket, "409 Conflict", "text/plain", "The directory is not empty")
                    DeleteResult.TYPE_MISMATCH -> respond(socket, "409 Conflict", "text/plain", "Resource type mismatch")
                    DeleteResult.FAILED -> respond(socket, "409 Conflict", "text/plain", "Unable to delete the resource")
                }
            }
            else -> respond(socket, "405 Method Not Allowed", "text/plain", "Method not allowed")
        }
    }

    private fun authorized(header: String?, config: ServerConfig): Boolean {
        if (config.allowAnonymous) return true
        val encoded = header?.removePrefix("Basic ") ?: return false
        val decoded = runCatching { String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8) }.getOrNull()
        return decoded == "${config.username}:${config.password}"
    }

    private fun webDavResponse(resource: SharedResource): String {
        val resourceType = if (resource.isDirectory) "<d:collection/>" else ""
        val contentType = if (resource.isDirectory) "httpd/unix-directory" else resource.mimeType ?: "application/octet-stream"
        return "<d:response><d:href>${xmlEscape(webDavHref(resource))}</d:href><d:propstat><d:prop>" +
            "<d:displayname>${xmlEscape(resource.name)}</d:displayname>" +
            "<d:resourcetype>$resourceType</d:resourcetype>" +
            "<d:getcontentlength>${resource.size}</d:getcontentlength>" +
            "<d:getcontenttype>${xmlEscape(contentType)}</d:getcontenttype>" +
            "<d:getlastmodified>${httpDate(resource.lastModified)}</d:getlastmodified>" +
            "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    }

    private fun webDavHref(resource: SharedResource): String {
        val encoded = resource.path.split('/').filter(String::isNotBlank).joinToString("/") {
            URLEncoder.encode(it, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }
        return "/$encoded" + if (resource.isDirectory && encoded.isNotEmpty()) "/" else ""
    }

    private fun directoryHtml(directory: SharedResource, children: List<SharedResource>): String = buildString {
        append("<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        append("<title>CloudDock - ").append(xmlEscape(directory.name)).append("</title>")
        append("<style>body{font-family:sans-serif;max-width:960px;margin:0 auto;padding:24px;background:#fafafa;color:#202124}h1{font-size:1.4rem}a{display:flex;gap:12px;padding:12px;border-bottom:1px solid #ddd;color:inherit;text-decoration:none}a:hover{background:#eee}.meta{margin-left:auto;color:#666}</style></head><body>")
        append("<h1>").append(xmlEscape(directory.path)).append("</h1>")
        if (directory.path != "/") append("<a href=\"../\"><span>../</span></a>")
        children.forEach { child ->
            append("<a href=\"").append(xmlEscape(webDavHref(child))).append("\"><span>")
            append(if (child.isDirectory) "[DIR] " else "[FILE] ")
            append(xmlEscape(child.name)).append("</span><span class=\"meta\">")
            if (!child.isDirectory) append(child.size).append(" B")
            append("</span></a>")
        }
        append("</body></html>")
    }

    private fun xmlEscape(value: String) = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun httpDate(timestamp: Long): String = DateTimeFormatter.RFC_1123_DATE_TIME.format(
        Instant.ofEpochMilli(timestamp.coerceAtLeast(0L)).atZone(ZoneOffset.UTC)
    )

    private fun respond(socket: Socket, status: String, type: String, body: String, extra: String = "") =
        respond(socket, status, type, body.toByteArray(StandardCharsets.UTF_8), extra)

    private fun respond(
        socket: Socket,
        status: String,
        type: String,
        body: ByteArray,
        extra: String = "",
        contentLength: Long = body.size.toLong()
    ) {
        val headers = responseHeaders(status, type, contentLength, extra)
        socket.getOutputStream().apply { write(headers); write(body); flush() }
    }

    private fun responseHeaders(status: String, type: String, contentLength: Long, extra: String = "") =
        "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: $contentLength\r\nConnection: close\r\n$extra\r\n".toByteArray(StandardCharsets.UTF_8)

    private fun readHttpLine(input: InputStream): String? {
        val bytes = java.io.ByteArrayOutputStream()
        while (bytes.size() <= 16_384) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString(StandardCharsets.UTF_8.name())
            if (value == '\n'.code) break
            if (value != '\r'.code) bytes.write(value)
        }
        return bytes.toString(StandardCharsets.UTF_8.name())
    }

    private fun chunkedInput(source: InputStream): InputStream = object : InputStream() {
        private var remaining = 0L
        private var finished = false

        override fun read(): Int {
            val single = ByteArray(1)
            return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (finished) return -1
            if (remaining == 0L && !readNextChunk()) return -1
            val count = source.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
            if (count < 0) throw java.io.EOFException("Unexpected end of chunked request body")
            remaining -= count
            if (remaining == 0L) consumeCrLf()
            return count
        }

        private fun readNextChunk(): Boolean {
            val header = readHttpLine(source) ?: throw java.io.EOFException("Missing chunk header")
            remaining = header.substringBefore(';').trim().toLongOrNull(16)
                ?: throw java.io.IOException("Invalid chunk size")
            if (remaining != 0L) return true
            while (true) {
                val trailer = readHttpLine(source) ?: break
                if (trailer.isEmpty()) break
            }
            finished = true
            return false
        }

        private fun consumeCrLf() {
            if (source.read() != '\r'.code || source.read() != '\n'.code) {
                throw java.io.IOException("Invalid chunk delimiter")
            }
        }
    }

    private companion object {
        const val TRANSFER_TIMEOUT_MS = 5 * 60 * 1000
        const val TRANSFER_BUFFER_SIZE = 64 * 1024
    }
}

internal class FtpEngine(context: Context) : TcpProtocolEngine(context, ProtocolType.FTP) {
    private val trees = ConcurrentHashMap<String, SharedFileTree>()

    override fun handle(socket: Socket, config: ServerConfig) {
        socket.soTimeout = 60_000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
        val tree = trees.computeIfAbsent("${config.rootUri}|${config.useRootAccess}") {
            SharedFileTree(appContext, config.rootUri, config.useRootAccess)
        }
        var userAccepted = config.allowAnonymous
        var authenticated = config.allowAnonymous
        var currentDirectory = "/"
        var passiveServer: ServerSocket? = null
        fun send(message: String) { writer.write("$message\r\n"); writer.flush() }
        fun virtualPath(argument: String): String? {
            val source = when {
                argument.isBlank() -> currentDirectory
                argument.startsWith('/') -> argument
                currentDirectory == "/" -> "/$argument"
                else -> "$currentDirectory/$argument"
            }
            val segments = mutableListOf<String>()
            source.replace('\\', '/').split('/').forEach { segment ->
                when (segment) {
                    "", "." -> Unit
                    ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                    else -> segments += segment
                }
            }
            return if (segments.any { it.contains('\u0000') }) null else "/${segments.joinToString("/")}"
        }
        fun openPassive(): ServerSocket {
            passiveServer?.close()
            return ServerSocket(0).apply {
                soTimeout = PASSIVE_ACCEPT_TIMEOUT_MS
                passiveServer = this
            }
        }
        fun withDataConnection(block: (Socket) -> Boolean) {
            val server = passiveServer
            if (server == null || server.isClosed) {
                send("425 Use PASV or EPSV first")
                return
            }
            send("150 Opening data connection")
            try {
                val completed = server.accept().use(block)
                send(if (completed) "226 Transfer complete" else "550 Transfer failed")
            } catch (_: Exception) {
                send("425 Cannot open data connection")
            } finally {
                runCatching { server.close() }
                if (passiveServer === server) passiveServer = null
            }
        }
        fun listing(argument: String, lineFor: (SharedResource) -> String) {
            val requested = argument.trim().split(' ')
                .dropWhile { it.isBlank() || it.startsWith('-') }
                .joinToString(" ")
            val path = virtualPath(requested)
            val target = path?.let(tree::resolve)
            if (target == null) {
                send("550 Directory not found")
                return
            }
            val entries = if (target.isDirectory) tree.children(target) else listOf(target)
            withDataConnection { dataSocket ->
                val output = dataSocket.getOutputStream().bufferedWriter(StandardCharsets.UTF_8)
                entries.forEach { entry ->
                    val line = lineFor(entry)
                    output.write(line)
                    output.write("\r\n")
                }
                output.flush()
                true
            }
        }
        send("220 ${config.displayName} FTP ready")
        try {
            while (!socket.isClosed) {
                val line = reader.readLine() ?: break
                val command = line.substringBefore(' ').uppercase()
                val argument = line.substringAfter(' ', "")
                if (!authenticated && command !in setOf("USER", "PASS", "QUIT", "NOOP", "FEAT", "SYST")) {
                    send("530 Not logged in")
                    continue
                }
                when (command) {
                    "USER" -> {
                        userAccepted = config.allowAnonymous || argument == config.username
                        send(if (userAccepted) "331 Password required" else "530 Invalid user")
                    }
                    "PASS" -> {
                        authenticated = userAccepted && (config.allowAnonymous || argument == config.password)
                        send(if (authenticated) "230 Logged in" else "530 Login incorrect")
                    }
                    "SYST" -> send("215 UNIX Type: L8")
                    "FEAT" -> send("211-Features\r\n UTF8\r\n EPSV\r\n MLSD\r\n MLST type*;size*;modify*;\r\n211 End")
                    "OPTS" -> send(if (argument.equals("UTF8 ON", ignoreCase = true)) "200 UTF8 enabled" else "501 Unsupported option")
                    "PWD", "XPWD" -> send("257 \"$currentDirectory\"")
                    "CWD", "XCWD" -> {
                        val targetPath = virtualPath(argument)
                        val target = targetPath?.let(tree::resolve)
                        if (target?.isDirectory == true) {
                            currentDirectory = targetPath
                            send("250 Directory changed")
                        } else send("550 Directory not found")
                    }
                    "CDUP", "XCUP" -> {
                        currentDirectory = virtualPath("..") ?: "/"
                        send("250 Directory changed")
                    }
                    "TYPE", "MODE", "STRU", "ALLO" -> send("200 Command accepted")
                    "PASV" -> {
                        val server = openPassive()
                        val address = (socket.localAddress as? Inet4Address)?.address ?: byteArrayOf(127, 0, 0, 1)
                        val port = server.localPort
                        send("227 Entering Passive Mode (${address.joinToString(",") { (it.toInt() and 0xff).toString() }},${port / 256},${port % 256})")
                    }
                    "EPSV" -> {
                        val server = openPassive()
                        send("229 Entering Extended Passive Mode (|||${server.localPort}|)")
                    }
                    "LIST" -> listing(argument, ::ftpListLine)
                    "NLST" -> listing(argument) { it.name }
                    "MLSD" -> listing(argument, ::ftpMachineLine)
                    "MLST" -> {
                        val targetPath = virtualPath(argument)
                        val target = targetPath?.let(tree::resolve)
                        if (target == null) send("550 Path not found")
                        else send("250-Listing\r\n ${ftpMachineLine(target)}\r\n250 End")
                    }
                    "SIZE" -> {
                        val target = virtualPath(argument)?.let(tree::resolve)
                        if (target == null || target.isDirectory) send("550 File not found") else send("213 ${target.size}")
                    }
                    "MDTM" -> {
                        val target = virtualPath(argument)?.let(tree::resolve)
                        if (target == null) send("550 Path not found") else send("213 ${ftpTimestamp(target.lastModified)}")
                    }
                    "RETR" -> {
                        val target = virtualPath(argument)?.let(tree::resolve)
                        val transferredPath = target?.path ?: argument
                        val input = target?.takeUnless { it.isDirectory }?.let { runCatching { tree.open(it) }.getOrNull() }
                        if (input == null) send("550 File not found or unreadable")
                        else input.use { stream ->
                            withDataConnection { dataSocket ->
                                val startedAtNanos = System.nanoTime()
                                val copied = stream.copyTo(dataSocket.getOutputStream(), TRANSFER_BUFFER_SIZE)
                                dataSocket.getOutputStream().flush()
                                recordOutboundFile(transferredPath, copied, startedAtNanos)
                                true
                            }
                        }
                    }
                    "STOR" -> {
                        if (config.readOnly) {
                            send("550 This share is read-only")
                        } else {
                            val targetPath = virtualPath(argument)
                            if (targetPath == null || targetPath == "/") {
                                send("550 Invalid file name")
                            } else {
                                withDataConnection { dataSocket ->
                                    val startedAtNanos = System.nanoTime()
                                    val uploaded = tree.write(targetPath, dataSocket.getInputStream())
                                    if (uploaded != null) {
                                        recordInboundFile(targetPath, uploaded, startedAtNanos)
                                    } else {
                                        recordFileFailure(targetPath, outbound = false, startedAtNanos)
                                    }
                                    uploaded != null
                                }
                            }
                        }
                    }
                    "MKD", "XMKD" -> {
                        if (config.readOnly) {
                            send("550 This share is read-only")
                        } else {
                            val targetPath = virtualPath(argument)
                            if (targetPath != null && tree.createDirectory(targetPath)) {
                                send("257 \"$targetPath\" created")
                            } else send("550 Unable to create directory")
                        }
                    }
                    "DELE" -> {
                        if (config.readOnly) {
                            send("550 This share is read-only")
                        } else if (argument.isBlank()) {
                            send("501 File path is required")
                        } else {
                            val targetPath = virtualPath(argument)
                            val result = targetPath?.let {
                                tree.delete(it, recursive = false, expectedDirectory = false)
                            } ?: DeleteResult.NOT_FOUND
                            if (result == DeleteResult.DELETED) {
                                recordDeletion(targetPath ?: argument, directory = false)
                                send("250 File deleted")
                            } else {
                                send(ftpDeleteFailure(result))
                            }
                        }
                    }
                    "RMD", "XRMD" -> {
                        if (config.readOnly) {
                            send("550 This share is read-only")
                        } else if (argument.isBlank()) {
                            send("501 Directory path is required")
                        } else {
                            val targetPath = virtualPath(argument)
                            val result = targetPath?.let {
                                tree.delete(it, recursive = false, expectedDirectory = true)
                            } ?: DeleteResult.NOT_FOUND
                            if (result == DeleteResult.DELETED) {
                                recordDeletion(targetPath ?: argument, directory = true)
                                send("250 Directory removed")
                            } else {
                                send(ftpDeleteFailure(result))
                            }
                        }
                    }
                    "NOOP" -> send("200 OK")
                    "QUIT" -> { send("221 Goodbye"); return }
                    else -> send("502 Command not implemented")
                }
            }
        } finally {
            runCatching { passiveServer?.close() }
        }
    }

    private fun ftpListLine(resource: SharedResource): String {
        val permissions = if (resource.isDirectory) "dr-xr-xr-x" else "-r--r--r--"
        val timestamp = FTP_LIST_TIME.format(Instant.ofEpochMilli(resource.lastModified.coerceAtLeast(0L)).atZone(ZoneOffset.UTC))
        return "$permissions 1 owner group ${resource.size.toString().padStart(12)} $timestamp ${resource.name}"
    }

    private fun ftpMachineLine(resource: SharedResource): String =
        "type=${if (resource.isDirectory) "dir" else "file"};size=${resource.size};modify=${ftpTimestamp(resource.lastModified)}; ${resource.name}"

    private fun ftpTimestamp(timestamp: Long): String = FTP_MACHINE_TIME.format(
        Instant.ofEpochMilli(timestamp.coerceAtLeast(0L)).atZone(ZoneOffset.UTC)
    )

    private fun ftpDeleteFailure(result: DeleteResult): String = when (result) {
        DeleteResult.NOT_FOUND -> "550 Path not found"
        DeleteResult.ROOT_FORBIDDEN -> "550 The shared root cannot be deleted"
        DeleteResult.TYPE_MISMATCH -> "550 Resource type mismatch"
        DeleteResult.NOT_EMPTY -> "550 Directory is not empty"
        DeleteResult.FAILED -> "550 Unable to delete the resource"
        DeleteResult.DELETED -> "250 Deleted"
    }

    companion object {
        private const val PASSIVE_ACCEPT_TIMEOUT_MS = 60_000
        private const val TRANSFER_BUFFER_SIZE = 64 * 1024
        private val FTP_LIST_TIME = DateTimeFormatter.ofPattern("MMM dd HH:mm", java.util.Locale.US)
        private val FTP_MACHINE_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", java.util.Locale.US)
    }
}

/** Minimal SMB listener endpoint. The full SMB file protocol is intentionally kept
 * behind this isolated engine so the configured share and port are managed like the
 * other services; clients receive a protocol-level not-supported response until an
 * SMB implementation is supplied. */
internal class SmbEngine(context: Context) : TcpProtocolEngine(context, ProtocolType.SMB) {
    override fun handle(socket: Socket, config: ServerConfig) {
        socket.soTimeout = 10_000
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        val probe = ByteArray(4)
        val count = input.read(probe)
        if (count > 0) {
            // SMB2 clients begin with a 0xFE 'SMB' signature. Keep the endpoint
            // alive long enough to provide a deterministic failure instead of
            // silently dropping the connection.
            output.write(byteArrayOf(0x00, 0x00, 0x00, 0x00))
            output.flush()
        }
        ServerRuntimeRegistry.log(protocol, "SMB 共享 ${config.rootUri} 当前仅提供监听端点", LogLevel.WARNING)
    }
}
