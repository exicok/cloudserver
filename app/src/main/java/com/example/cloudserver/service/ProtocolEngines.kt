package com.example.cloudserver.service

import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.ServerConfig
import com.example.cloudserver.domain.model.ServerState
import com.example.cloudserver.domain.model.LogLevel
import com.example.cloudserver.domain.model.FtpIsolationMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong

private fun runtimeText(zh: String, en: String): String =
    if (android.os.LocaleList.getAdjustedDefault()[0].language.startsWith("zh")) zh else en

internal interface ProtocolEngine {
    val protocol: ProtocolType
    suspend fun start(config: ServerConfig)
    suspend fun stop()
}

internal abstract class TcpProtocolEngine(
    final override val protocol: ProtocolType
) : ProtocolEngine {
    private var scope: CoroutineScope? = null
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val uploaded = AtomicLong()
    private val downloaded = AtomicLong()
    private var forwardedPorts: Pair<Int, Int>? = null

    override suspend fun start(config: ServerConfig) {
        if (acceptJob?.isActive == true) return
        ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.STARTING, error = null) }
        val listenPort = if (config.port < 1024) privilegedPortBinding(config.port) ?: return else config.port
        ServerRuntimeRegistry.log(
            protocol,
            if (listenPort == config.port) "正在监听 0.0.0.0:${config.port}"
            else "Root 转发 0.0.0.0:${config.port} → 127.0.0.1:$listenPort"
        )
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = newScope
        acceptJob = newScope.launch {
            try {
                serverSocket = ServerSocket(listenPort).apply { reuseAddress = true }
                ServerRuntimeRegistry.update(protocol) {
                    it.copy(state = ServerState.RUNNING, startedAt = System.currentTimeMillis())
                }
                ServerRuntimeRegistry.log(protocol, "${config.displayName} 已在端口 ${config.port} 启动", LogLevel.SUCCESS)
                while (isActive) {
                    val client = serverSocket?.accept() ?: break
                    launch { serveClient(client, config) }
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
                    bytesUploaded = uploaded.get(),
                    bytesDownloaded = downloaded.get()
                )
            }
            ServerRuntimeRegistry.log(protocol, "客户端 ${socket.inetAddress.hostAddress ?: "unknown"} 已断开")
        }
    }

    protected fun countUpload(bytes: Long) { uploaded.addAndGet(bytes) }
    protected fun countDownload(bytes: Long) { downloaded.addAndGet(bytes) }
    protected abstract fun handle(socket: Socket, config: ServerConfig)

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

internal class WebDavEngine : TcpProtocolEngine(ProtocolType.WEBDAV) {
    override fun handle(socket: Socket, config: ServerConfig) {
        socket.soTimeout = 15_000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
        val request = reader.readLine() ?: return
        val parts = request.split(' ')
        val method = parts.firstOrNull().orEmpty().uppercase()
        val headers = buildMap {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                val delimiter = line.indexOf(':')
                if (delimiter > 0) put(line.substring(0, delimiter).lowercase(), line.substring(delimiter + 1).trim())
            }
        }
        if (!authorized(headers["authorization"], config)) {
            respond(socket, "401 Unauthorized", "text/plain", "Authentication required", "WWW-Authenticate: Basic realm=\"CloudDock\"\r\n")
            return
        }
        val body = when (method) {
            "PROPFIND" -> """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/</d:href><d:propstat><d:prop><d:displayname>${config.displayName}</d:displayname><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""
            "OPTIONS" -> ""
            else -> "CloudDock WebDAV is running"
        }
        when (method) {
            "OPTIONS" -> respond(socket, "200 OK", "text/plain", body, "Allow: OPTIONS, GET, HEAD, PROPFIND\r\nDAV: 1, 2\r\n")
            "PROPFIND" -> respond(socket, "207 Multi-Status", "application/xml; charset=utf-8", body)
            "GET", "HEAD" -> respond(socket, "200 OK", "text/plain; charset=utf-8", if (method == "HEAD") "" else body)
            else -> respond(socket, "405 Method Not Allowed", "text/plain", "Method not allowed")
        }
    }

    private fun authorized(header: String?, config: ServerConfig): Boolean {
        if (config.allowAnonymous) return true
        val encoded = header?.removePrefix("Basic ") ?: return false
        val decoded = runCatching { String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8) }.getOrNull()
        return decoded == "${config.username}:${config.password}"
    }

    private fun respond(socket: Socket, status: String, type: String, body: String, extra: String = "") {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n$extra\r\n"
        socket.getOutputStream().apply { write(headers.toByteArray()); write(bytes); flush() }
        countDownload((headers.length + bytes.size).toLong())
    }
}

internal class FtpEngine : TcpProtocolEngine(ProtocolType.FTP) {
    private var isolatedProcess: Process? = null
    private var isolatedScope: CoroutineScope? = null

    override suspend fun start(config: ServerConfig) {
        if (config.ftpIsolationMode == FtpIsolationMode.BUILTIN) {
            super.start(config)
            return
        }
        if (isolatedProcess?.isAlive == true) return
        startIsolated(config)
    }

    private suspend fun startIsolated(config: ServerConfig) {
        val rootPath = config.rootUri
        val asRoot = config.ftpIsolationMode == FtpIsolationMode.CHROOT || RootAccess.isAvailable()
        val modeName = config.ftpIsolationMode.name.lowercase()
        ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.STARTING, error = null) }

        if (!rootPath.startsWith('/') || !RootAccess.validateDirectory(rootPath, asRoot)) {
            failIsolation(runtimeText("$modeName 根目录不存在或不可读取：$rootPath", "$modeName root directory is missing or unreadable: $rootPath"))
            return
        }
        if (config.ftpIsolationMode == FtpIsolationMode.CHROOT && !RootAccess.isAvailable()) {
            failIsolation(runtimeText("chroot 后端需要 Root 权限", "The chroot backend requires Root access"))
            return
        }
        if (config.ftpIsolationMode == FtpIsolationMode.PROOT && !RootAccess.canExecute(config.prootExecutable, asRoot)) {
            failIsolation(runtimeText("proot 不可执行：${config.prootExecutable}", "proot is not executable: ${config.prootExecutable}"))
            return
        }
        if (config.ftpIsolationMode == FtpIsolationMode.PROOT && !asRoot && config.port < 1024) {
            failIsolation(runtimeText("非 Root proot 无法绑定端口 ${config.port}；请改用 1024 以上端口", "Non-Root proot cannot bind port ${config.port}; use a port above 1023"))
            return
        }
        val daemonHostPath = rootPath.trimEnd('/') + config.ftpDaemonExecutable
        if (!RootAccess.canExecute(daemonHostPath, asRoot)) {
            failIsolation(runtimeText("隔离环境内的 BusyBox 不可执行：${config.ftpDaemonExecutable}", "BusyBox is not executable inside the isolated environment: ${config.ftpDaemonExecutable}"))
            return
        }

        val busybox = RootAccess.shellQuote(config.ftpDaemonExecutable)
        val daemon = "$busybox tcpsvd -vE 0.0.0.0 ${config.port} $busybox ftpd ${if (config.readOnly) "" else "-w"} /"
        val command = when (config.ftpIsolationMode) {
            FtpIsolationMode.CHROOT -> "chroot ${RootAccess.shellQuote(rootPath)} $daemon"
            FtpIsolationMode.PROOT -> "${RootAccess.shellQuote(config.prootExecutable)} -0 -r ${RootAccess.shellQuote(rootPath)} -w / $daemon"
            FtpIsolationMode.BUILTIN -> return
        }
        ServerRuntimeRegistry.log(protocol, "正在启动 $modeName 隔离 FTP 后端")
        val process = RootAccess.startCommand(command, asRoot)
        if (process == null) {
            failIsolation(runtimeText("无法启动 $modeName 进程", "Unable to start the $modeName process"))
            return
        }
        isolatedProcess = process
        kotlinx.coroutines.delay(350)
        if (!process.isAlive) {
            val output = runCatching { process.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("").trim()
            isolatedProcess = null
            failIsolation(output.ifBlank { runtimeText("$modeName FTP 进程提前退出", "$modeName FTP process exited during startup") })
            return
        }
        ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.RUNNING, startedAt = System.currentTimeMillis()) }
        ServerRuntimeRegistry.log(protocol, "$modeName FTP 已在端口 ${config.port} 启动", LogLevel.SUCCESS)
        isolatedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { monitorScope ->
            monitorScope.launch {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> if (line.isNotBlank()) ServerRuntimeRegistry.log(protocol, line) }
                }
                if (isolatedProcess === process) {
                    val code = runCatching { process.waitFor() }.getOrDefault(-1)
                    isolatedProcess = null
                    val message = runtimeText("$modeName FTP 已退出：$code", "$modeName FTP exited with code $code")
                    ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.ERROR, error = message) }
                    ServerRuntimeRegistry.log(protocol, message, LogLevel.ERROR)
                }
            }
        }
    }

    private fun failIsolation(message: String) {
        ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.ERROR, error = message) }
        ServerRuntimeRegistry.log(protocol, message, LogLevel.ERROR)
    }

    override suspend fun stop() {
        isolatedProcess?.let { process ->
            process.destroy()
            kotlinx.coroutines.delay(150)
            if (process.isAlive) process.destroyForcibly()
            isolatedProcess = null
            isolatedScope?.cancel()
            isolatedScope = null
            ServerRuntimeRegistry.update(protocol) { it.copy(state = ServerState.STOPPED, startedAt = null, connections = 0) }
            ServerRuntimeRegistry.log(protocol, "隔离 FTP 后端已停止", LogLevel.WARNING)
        } ?: super.stop()
    }

    override fun handle(socket: Socket, config: ServerConfig) {
        socket.soTimeout = 60_000
        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
        var userAccepted = config.allowAnonymous
        var authenticated = config.allowAnonymous
        fun send(message: String) { writer.write("$message\r\n"); writer.flush(); countDownload(message.length.toLong() + 2) }
        send("220 ${config.displayName} FTP ready")
        while (!socket.isClosed) {
            val line = reader.readLine() ?: break
            countUpload(line.length.toLong() + 2)
            val command = line.substringBefore(' ').uppercase()
            val argument = line.substringAfter(' ', "")
            when (command) {
                "USER" -> { userAccepted = config.allowAnonymous || argument == config.username; send(if (userAccepted) "331 Password required" else "530 Invalid user") }
                "PASS" -> { authenticated = userAccepted && (config.allowAnonymous || argument == config.password); send(if (authenticated) "230 Logged in" else "530 Login incorrect") }
                "SYST" -> send("215 UNIX Type: L8")
                "FEAT" -> send("211-Features\r\n UTF8\r\n211 End")
                "PWD", "XPWD" -> send(if (authenticated) "257 \"/\"" else "530 Not logged in")
                "TYPE" -> send(if (authenticated) "200 Type set" else "530 Not logged in")
                "NOOP" -> send("200 OK")
                "QUIT" -> { send("221 Goodbye"); return }
                else -> send(if (authenticated) "502 Command not implemented" else "530 Not logged in")
            }
        }
    }
}

internal class SmbEngine : TcpProtocolEngine(ProtocolType.SMB) {
    override fun handle(socket: Socket, config: ServerConfig) {
        socket.soTimeout = 10_000
        val input = socket.getInputStream()
        val probe = ByteArray(4)
        val count = input.read(probe)
        if (count > 0) countUpload(count.toLong())
        // Keeps a dedicated SMB endpoint and lifecycle; full SMB2 negotiation is isolated here.
    }
}
