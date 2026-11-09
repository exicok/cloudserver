package com.example.cloudserver.service

import android.util.Xml
import com.example.cloudserver.domain.model.RemoteConnection
import com.example.cloudserver.domain.model.RemoteEntry
import com.example.cloudserver.domain.model.RemoteProtocolType
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Properties
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

/** A client for one outgoing connection; every call is blocking and runs on the IO dispatcher. */
internal interface RemoteFileClient : Closeable {
    suspend fun list(path: String): List<RemoteEntry>
    suspend fun download(path: String, sink: OutputStream): Long
    suspend fun upload(path: String, source: InputStream, size: Long?): Long
}

internal object RemoteClients {
    fun open(connection: RemoteConnection): RemoteFileClient = when (connection.protocol) {
        RemoteProtocolType.FTP -> FtpRemoteClient(connection)
        RemoteProtocolType.WEBDAV -> WebDavRemoteClient(connection)
        RemoteProtocolType.SMB -> SmbRemoteClient(connection)
    }
}

private const val CONNECT_TIMEOUT_MS = 15_000
private const val READ_TIMEOUT_MS = 30_000
private const val TRANSFER_TIMEOUT_MS = 5 * 60 * 1000
private const val TRANSFER_BUFFER_SIZE = 64 * 1024

private fun childPath(parent: String, name: String, directory: Boolean): String {
    val base = if (parent.endsWith('/')) parent else "$parent/"
    return base + name + if (directory) "/" else ""
}

/** FTP ---------------------------------------------------------------- */

private class FtpCommandNotSupported(message: String) : IOException(message)

private class FtpRemoteClient(private val connection: RemoteConnection) : RemoteFileClient {
    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        FtpSession(connection).use { session ->
            session.login()
            try {
                session.machineList(path)
            } catch (_: FtpCommandNotSupported) {
                session.nameList(path)
            }
        }
    }

    override suspend fun download(path: String, sink: OutputStream): Long = withContext(Dispatchers.IO) {
        FtpSession(connection).use { session ->
            session.login()
            session.download(path, sink)
        }
    }

    override suspend fun upload(path: String, source: InputStream, size: Long?): Long = withContext(Dispatchers.IO) {
        FtpSession(connection).use { session ->
            session.login()
            session.upload(path, source)
        }
    }

    override fun close() = Unit
}

private data class FtpReply(val code: Int, val message: String)

private class FtpSession(private val connection: RemoteConnection) : Closeable {
    private val socket = Socket()
    private val input: java.io.BufferedReader
    private val output: java.io.BufferedWriter

    init {
        try {
            socket.connect(InetSocketAddress(connection.host, connection.port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = READ_TIMEOUT_MS
        } catch (error: Exception) {
            runCatching { socket.close() }
            throw error
        }
        input = socket.getInputStream().bufferedReader(StandardCharsets.UTF_8)
        output = socket.getOutputStream().bufferedWriter(StandardCharsets.UTF_8)
    }

    fun login() {
        expect(220)
        val user = connection.username.ifBlank { "anonymous" }
        // Only a fully anonymous login uses the fixed anonymous password; a named account keeps its own.
        val password = if (connection.username.isBlank()) "anonymous" else connection.password
        val userReply = command("USER $user")
        if (userReply.code == 331) {
            val passReply = command("PASS $password")
            if (passReply.code != 230 && passReply.code != 202) {
                throw IOException("FTP 登录失败：${passReply.message}")
            }
        } else if (userReply.code != 230 && userReply.code != 202) {
            throw IOException("FTP 登录失败：${userReply.message}")
        }
        val typeReply = command("TYPE I")
        if (typeReply.code != 200) throw IOException("FTP 无法切换到二进制模式：${typeReply.message}")
    }

    fun machineList(path: String): List<RemoteEntry> = listing(
        commandLine = "MLSD $path",
        unsupportedCodes = setOf(500, 502, 504)
    ) { lines ->
        lines.mapNotNull { line -> parseMachineEntry(path, line) }
    }

    fun nameList(path: String): List<RemoteEntry> = listing(
        commandLine = "LIST $path",
        unsupportedCodes = setOf(500, 502)
    ) { lines ->
        lines.mapNotNull { line -> parseListEntry(path, line) }
    }

    fun download(path: String, sink: OutputStream): Long {
        val data = openPassive()
        try {
            val reply = command("RETR $path")
            if (reply.code != 150 && reply.code != 125) throw IOException("FTP 下载失败：${reply.message}")
            val copied = data.getInputStream().copyTo(sink, TRANSFER_BUFFER_SIZE)
            sink.flush()
            runCatching { data.close() }
            expect(226, 250)
            return copied
        } finally {
            runCatching { data.close() }
        }
    }

    fun upload(path: String, source: InputStream): Long {
        val data = openPassive()
        try {
            val reply = command("STOR $path")
            if (reply.code != 150 && reply.code != 125) throw IOException("FTP 上传失败：${reply.message}")
            val copied = source.copyTo(data.getOutputStream(), TRANSFER_BUFFER_SIZE)
            data.getOutputStream().flush()
            runCatching { data.close() }
            expect(226, 250)
            return copied
        } finally {
            runCatching { data.close() }
        }
    }

    private fun listing(
        commandLine: String,
        unsupportedCodes: Set<Int>,
        parse: (List<String>) -> List<RemoteEntry>
    ): List<RemoteEntry> {
        val data = openPassive()
        try {
            val reply = command(commandLine)
            if (reply.code in unsupportedCodes) throw FtpCommandNotSupported(reply.message)
            if (reply.code != 150 && reply.code != 125) throw IOException("FTP 列目录失败：${reply.message}")
            val lines = data.getInputStream().bufferedReader(StandardCharsets.UTF_8).readLines()
            runCatching { data.close() }
            expect(226, 250)
            return parse(lines)
        } finally {
            runCatching { data.close() }
        }
    }

    private fun parseMachineEntry(parent: String, line: String): RemoteEntry? {
        val space = line.indexOf(' ')
        if (space <= 0) return null
        val facts = line.substring(0, space).split(';').mapNotNull { fact ->
            val equals = fact.indexOf('=')
            if (equals <= 0) null else fact.substring(0, equals).lowercase() to fact.substring(equals + 1)
        }.toMap()
        val name = line.substring(space + 1).trim()
        if (name.isEmpty() || name == "." || name == "..") return null
        val directory = facts["type"]?.equals("dir", ignoreCase = true) == true
        val modified = facts["modify"]?.let(::parseMachineTimestamp) ?: 0L
        return RemoteEntry(
            name = name,
            path = childPath(parent, name, directory),
            isDirectory = directory,
            size = facts["size"]?.toLongOrNull() ?: 0L,
            lastModified = modified
        )
    }

    private fun parseListEntry(parent: String, line: String): RemoteEntry? {
        val match = UNIX_LIST_LINE.matchEntire(line) ?: return null
        val name = match.groupValues[3].trim()
        if (name.isEmpty() || name == "." || name == "..") return null
        val directory = match.groupValues[1] == "d"
        return RemoteEntry(
            name = name,
            path = childPath(parent, name, directory),
            isDirectory = directory,
            size = match.groupValues[2].toLongOrNull() ?: 0L
        )
    }

    private fun parseMachineTimestamp(value: String): Long = runCatching {
        LocalDateTime.parse(value, MACHINE_TIMESTAMP).toInstant(ZoneOffset.UTC).toEpochMilli()
    }.getOrDefault(0L)

    /** EPSV first because PASV cannot carry an IPv6 address; PASV is the compatibility fallback. */
    private fun openPassive(): Socket {
        val epsv = command("EPSV")
        val host: String
        val port: Int
        if (epsv.code == 229) {
            val body = epsv.message.substringAfter('(', "").substringBefore(')', "")
            val delimiter = body.firstOrNull() ?: '|'
            port = body.split(delimiter).getOrNull(3)?.toIntOrNull()
                ?: throw IOException("FTP 被动模式端口无效：${epsv.message}")
            host = socket.inetAddress.hostAddress
                ?: throw IOException("FTP 控制连接地址不可用")
        } else {
            val pasv = command("PASV")
            if (pasv.code != 227) throw IOException("FTP 被动模式失败：${pasv.message}")
            val numbers = PASV_ADDRESS.find(pasv.message)?.groupValues?.drop(1)?.mapNotNull { it.toIntOrNull() }
            if (numbers == null || numbers.size != 6) throw IOException("FTP 被动模式地址无效：${pasv.message}")
            host = numbers.subList(0, 4).joinToString(".")
            port = numbers[4] * 256 + numbers[5]
        }
        return Socket().apply {
            connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            soTimeout = TRANSFER_TIMEOUT_MS
        }
    }

    private fun command(line: String): FtpReply {
        require(!line.contains('\r') && !line.contains('\n')) { "FTP 命令包含非法字符" }
        output.write(line)
        output.write("\r\n")
        output.flush()
        return readReply()
    }

    private fun expect(vararg codes: Int) {
        val reply = readReply()
        if (reply.code !in codes) throw IOException("FTP ${reply.code}：${reply.message}")
    }

    private fun readReply(): FtpReply {
        val first = input.readLine() ?: throw IOException("FTP 服务器已断开连接")
        val lines = mutableListOf(first)
        val code = first.take(3).toIntOrNull() ?: throw IOException("FTP 响应无效：$first")
        if (first.length > 3 && first[3] == '-') {
            while (true) {
                val line = input.readLine() ?: break
                lines += line
                if (line.startsWith("$code ")) break
            }
        }
        return FtpReply(code, lines.joinToString(" ") { it.substring(minOf(4, it.length)) })
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private companion object {
        val MACHINE_TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
        val PASV_ADDRESS = Regex("""(\d+),(\d+),(\d+),(\d+),(\d+),(\d+)""")
        val UNIX_LIST_LINE = Regex("""^([-dl])[rwxsStT-]{9}\s+\d+\s+\S+\s+\S+\s+(\d+)\s+\S+\s+\d+\s+\S+\s+(.+)$""")
    }
}

/** WebDAV -------------------------------------------------------------- */

private data class WebDavHead(val status: Int, val headers: Map<String, String>)
private data class WebDavReply(val status: Int, val headers: Map<String, String>, val body: ByteArray)

private class WebDavRemoteClient(private val connection: RemoteConnection) : RemoteFileClient {
    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        val reply = execute("PROPFIND", path, mapOf("Depth" to "1", "Content-Type" to "application/xml; charset=utf-8"), PROPFIND_BODY)
        if (reply.status !in 200..299) throw IOException("WebDAV 列目录失败：HTTP ${reply.status} ${reply.body.toString(StandardCharsets.UTF_8).take(180)}")
        parseMultiStatus(reply.body, path)
    }

    override suspend fun download(path: String, sink: OutputStream): Long = withContext(Dispatchers.IO) {
        val socket = openSocket()
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            writeRequest(output, "GET", path)
            val head = readHead(input)
            if (head.status !in 200..299) {
                throw IOException("WebDAV 下载失败：HTTP ${head.status}")
            }
            copyBody(input, head.headers, sink)
        } finally {
            runCatching { socket.close() }
        }
    }

    override suspend fun upload(path: String, source: InputStream, size: Long?): Long = withContext(Dispatchers.IO) {
        val socket = openSocket()
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            if (size != null) {
                writeRequest(
                    output,
                    "PUT",
                    path,
                    mapOf("Content-Type" to "application/octet-stream", "Content-Length" to size.toString())
                )
                val copied = source.copyTo(output, TRANSFER_BUFFER_SIZE)
                output.flush()
                val reply = readReply(input, MAX_XML_BYTES)
                if (reply.status !in 200..299) throw IOException("WebDAV 上传失败：HTTP ${reply.status}")
                copied
            } else {
                writeRequest(
                    output,
                    "PUT",
                    path,
                    mapOf("Content-Type" to "application/octet-stream", "Transfer-Encoding" to "chunked")
                )
                val copied = writeChunked(source, output)
                output.flush()
                val reply = readReply(input, MAX_XML_BYTES)
                if (reply.status !in 200..299) throw IOException("WebDAV 上传失败：HTTP ${reply.status}")
                copied
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    override fun close() = Unit

    private fun execute(method: String, path: String, headers: Map<String, String>, body: ByteArray? = null): WebDavReply {
        val socket = openSocket()
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            writeRequest(output, method, path, headers)
            if (body != null) {
                output.write(body)
                output.flush()
            }
            return readReply(input, MAX_XML_BYTES)
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun openSocket(): Socket {
        if (!connection.tlsEnabled) {
            return Socket().apply {
                connect(InetSocketAddress(connection.host, connection.port), CONNECT_TIMEOUT_MS)
                soTimeout = TRANSFER_TIMEOUT_MS
            }
        }
        val socket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
        socket.connect(InetSocketAddress(connection.host, connection.port), CONNECT_TIMEOUT_MS)
        socket.soTimeout = TRANSFER_TIMEOUT_MS
        socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        socket.startHandshake()
        return socket
    }

    private fun writeRequest(
        output: OutputStream,
        method: String,
        path: String,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val head = buildString {
            append(method).append(' ').append(encodeUrlPath(path)).append(" HTTP/1.1\r\n")
            append("Host: ").append(hostHeader()).append("\r\n")
            append("User-Agent: CloudDock\r\n")
            append("Accept: */*\r\n")
            append("Accept-Encoding: identity\r\n")
            append("Connection: close\r\n")
            val credentials = "${connection.username}:${connection.password}"
            if (connection.username.isNotBlank() || connection.password.isNotBlank()) {
                val token = Base64.getEncoder().encodeToString(credentials.toByteArray(StandardCharsets.UTF_8))
                append("Authorization: Basic ").append(token).append("\r\n")
            }
            extraHeaders.forEach { (name, value) -> append(name).append(": ").append(value).append("\r\n") }
            append("\r\n")
        }
        output.write(head.toByteArray(StandardCharsets.UTF_8))
        output.flush()
    }

    private fun hostHeader(): String {
        val host = if (connection.host.contains(':') && !connection.host.startsWith("[")) "[${connection.host}]" else connection.host
        val defaultPort = if (connection.tlsEnabled) 443 else 80
        return if (connection.port == defaultPort) host else "$host:${connection.port}"
    }

    private fun encodeUrlPath(path: String): String {
        val normalized = if (path.startsWith('/')) path else "/$path"
        return normalized.split('/').joinToString("/") { segment ->
            URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")
        }.ifEmpty { "/" }
    }

    private fun readReply(input: InputStream, limit: Int): WebDavReply {
        val head = readHead(input)
        return WebDavReply(head.status, head.headers, readBody(input, head.headers, limit))
    }

    private fun readHead(input: InputStream): WebDavHead {
        val statusLine = readLine(input) ?: throw IOException("WebDAV 服务器未返回响应")
        val parts = statusLine.split(' ')
        val status = parts.getOrNull(1)?.toIntOrNull() ?: throw IOException("WebDAV 响应无效：$statusLine")
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isBlank()) break
            val separator = line.indexOf(':')
            if (separator > 0) {
                headers[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
            }
        }
        return WebDavHead(status, headers)
    }

    private fun readBody(input: InputStream, headers: Map<String, String>, limit: Int): ByteArray {
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            return readChunked(input, limit)
        }
        val length = headers["content-length"]?.toLongOrNull()
        return if (length != null) {
            val size = minOf(length, limit.toLong()).toInt()
            val buffer = ByteArray(size)
            var filled = 0
            while (filled < size) {
                val read = input.read(buffer, filled, size - filled)
                if (read < 0) break
                filled += read
            }
            buffer.copyOf(filled)
        } else {
            readLimited(input, limit)
        }
    }

    private fun readChunked(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        while (output.size() < limit) {
            val line = readLine(input) ?: break
            val size = line.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size <= 0) break
            var remaining = minOf(size, limit - output.size())
            val buffer = ByteArray(remaining)
            var filled = 0
            while (filled < remaining) {
                val read = input.read(buffer, filled, remaining - filled)
                if (read < 0) break
                filled += read
            }
            output.write(buffer, 0, filled)
            readLine(input)
        }
        return output.toByteArray()
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
        while (output.size() < limit) {
            val read = input.read(buffer, 0, minOf(buffer.size, limit - output.size()))
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun copyBody(input: InputStream, headers: Map<String, String>, sink: OutputStream): Long {
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            var total = 0L
            while (true) {
                val line = readLine(input) ?: break
                val size = line.substringBefore(';').trim().toIntOrNull(16) ?: break
                if (size <= 0) break
                var remaining = size
                val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
                while (remaining > 0) {
                    val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    remaining -= read
                    total += read
                }
                readLine(input)
            }
            sink.flush()
            return total
        }
        val length = headers["content-length"]?.toLongOrNull()
        if (length != null) {
            var total = 0L
            val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
            while (total < length) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), length - total).toInt())
                if (read < 0) break
                sink.write(buffer, 0, read)
                total += read
            }
            sink.flush()
            return total
        }
        val copied = input.copyTo(sink, TRANSFER_BUFFER_SIZE)
        sink.flush()
        return copied
    }

    private fun writeChunked(source: InputStream, output: OutputStream): Long {
        var total = 0L
        val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            output.write(java.lang.String.format("%x\r\n", read).toByteArray(StandardCharsets.US_ASCII))
            output.write(buffer, 0, read)
            output.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
            total += read
        }
        output.write("0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
        return total
    }

    private fun readLine(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        while (bytes.size() <= MAX_HEAD_LINE) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString(StandardCharsets.UTF_8.name())
            if (value == '\n'.code) break
            if (value != '\r'.code) bytes.write(value)
        }
        return bytes.toString(StandardCharsets.UTF_8.name())
    }

    private fun parseMultiStatus(body: ByteArray, requestedPath: String): List<RemoteEntry> {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(body), null)
        var event = parser.eventType
        var inResponse = false
        var href: String? = null
        var directory = false
        var size = 0L
        var modified = 0L
        val entries = mutableListOf<RemoteEntry>()
        val selfPath = requestedPath.trimEnd('/')
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "response" -> {
                        if (!inResponse) {
                            inResponse = true
                            href = null
                            directory = false
                            size = 0L
                            modified = 0L
                        }
                    }
                    "href" -> if (inResponse) href = parser.nextText()
                    "collection" -> if (inResponse) directory = true
                    "getcontentlength" -> if (inResponse) size = parser.nextText().trim().toLongOrNull() ?: 0L
                    "getlastmodified" -> if (inResponse) modified = parseHttpDate(parser.nextText())
                }
            } else if (event == XmlPullParser.END_TAG && parser.name == "response" && inResponse) {
                inResponse = false
                val hrefPath = href?.let(::hrefPath)
                val name = hrefPath?.let(::decodedLastSegment)
                if (!name.isNullOrEmpty()) {
                    val isSelf = hrefPath.trimEnd('/').equals(selfPath, ignoreCase = true)
                    if (!isSelf) {
                        entries += RemoteEntry(
                            name = name,
                            path = childPath(requestedPath, name, directory),
                            isDirectory = directory,
                            size = if (directory) 0L else size,
                            lastModified = modified
                        )
                    }
                }
            }
            event = parser.next()
        }
        return entries.sortedWith(compareByDescending<RemoteEntry> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** Servers may answer with absolute URLs or absolute paths; both reduce to a decoded path here. */
    private fun hrefPath(href: String): String {
        val trimmed = href.trim()
        val withoutAuthority = if (trimmed.contains("://")) {
            "/" + trimmed.substringAfter("://").substringAfter('/', "")
        } else {
            trimmed
        }
        val path = withoutAuthority.substringBefore('?')
        val absolute = if (path.startsWith('/')) path else "/$path"
        return absolute.split('/').joinToString("/") { segment ->
            runCatching { URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8.name()) }.getOrDefault(segment)
        }
    }

    private fun decodedLastSegment(path: String): String? =
        path.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() && it != "." && it != ".." }

    private fun parseHttpDate(value: String): Long = runCatching {
        ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    }.getOrDefault(0L)

    private companion object {
        const val MAX_HEAD_LINE = 16 * 1024
        const val MAX_XML_BYTES = 8 * 1024 * 1024
        val PROPFIND_BODY = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:displayname/>
                <d:resourcetype/>
                <d:getcontentlength/>
                <d:getlastmodified/>
              </d:prop>
            </d:propfind>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
    }
}

/** SMB ---------------------------------------------------------------- */

private class SmbRemoteClient(private val connection: RemoteConnection) : RemoteFileClient {
    private val context: CIFSContext by lazy { buildContext() }

    override suspend fun list(path: String): List<RemoteEntry> = withContext(Dispatchers.IO) {
        file(path).use { directory ->
            if (!directory.isDirectory) return@use emptyList()
            directory.listFiles().mapNotNull { child ->
                val name = child.name.trimEnd('/')
                if (name.isEmpty()) return@mapNotNull null
                val isDirectory = child.isDirectory
                RemoteEntry(
                    name = name,
                    path = childPath(path, name, isDirectory),
                    isDirectory = isDirectory,
                    size = if (isDirectory) 0L else child.length(),
                    lastModified = child.lastModified
                )
            }.sortedWith(compareByDescending<RemoteEntry> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }
    }

    override suspend fun download(path: String, sink: OutputStream): Long = withContext(Dispatchers.IO) {
        file(path).use { source ->
            source.openInputStream().use { input -> input.copyTo(sink, TRANSFER_BUFFER_SIZE) }
        }
    }

    override suspend fun upload(path: String, source: InputStream, size: Long?): Long = withContext(Dispatchers.IO) {
        file(path).use { target ->
            target.openOutputStream(false).use { output -> source.copyTo(output, TRANSFER_BUFFER_SIZE) }
        }
    }

    override fun close() = Unit

    private fun buildContext(): CIFSContext {
        val properties = Properties().apply {
            setProperty("jcifs.smb.client.connTimeout", CONNECT_TIMEOUT_MS.toString())
            setProperty("jcifs.smb.client.responseTimeout", READ_TIMEOUT_MS.toString())
            setProperty("jcifs.smb.client.soTimeout", TRANSFER_TIMEOUT_MS.toString())
            setProperty("jcifs.smb.client.enableSMB2", "true")
        }
        val base = BaseContext(PropertyConfiguration(properties))
        return if (connection.username.isBlank()) {
            base.withAnonymousCredentials()
        } else {
            base.withCredentials(
                NtlmPasswordAuthenticator(connection.domain.trim(), connection.username, connection.password)
            )
        }
    }

    /** jcifs resolves names relative to the parent, so the share and every segment are walked in turn. */
    private fun file(path: String): SmbFile {
        val normalized = path.replace('\\', '/').trim()
        val segments = normalized.trim('/').split('/').filter(String::isNotBlank)
        val directory = normalized.isEmpty() || normalized.endsWith('/')
        val suffix = segments.joinToString("/") + if (segments.isNotEmpty() && directory) "/" else ""
        return SmbFile("${rootUrl()}$suffix", context)
    }

    private fun rootUrl(): String {
        val host = if (connection.host.contains(':') && !connection.host.startsWith("[")) {
            "[${connection.host}]"
        } else {
            connection.host
        }
        return "smb://$host:${connection.port}/"
    }
}
