package com.example.cloudserver.service

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

internal data class SharedResource(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val mimeType: String?,
    val uri: Uri? = null,
    val file: File? = null
)

internal enum class DeleteResult {
    DELETED,
    NOT_FOUND,
    ROOT_FORBIDDEN,
    TYPE_MISMATCH,
    NOT_EMPTY,
    FAILED
}

internal class SharedFileTree(context: Context, root: String, rootAccess: Boolean = false) {
    // Root shell writes are only valid for real filesystem paths explicitly
    // opened in Root mode; SAF/content URIs and normal mode always use the app API.
    private val rootAccess = rootAccess && root.startsWith('/')
    private val resolver = context.applicationContext.contentResolver
    private val treeUri = root.takeIf { it.startsWith("content://") }?.let(Uri::parse)
    private val rootFile = root.takeIf { it.startsWith('/') }?.let(::File)
    private val documentIndex = ConcurrentHashMap<String, DocumentDirectoryIndex>()
    private val documentIndexLock = Any()
    @Volatile private var documentRoot: SharedResource? = null

    fun resolve(path: String, decodeUrl: Boolean = false): SharedResource? {
        val segments = normalizedSegments(path, decodeUrl) ?: return null
        return runCatching {
            if (treeUri != null) resolveDocument(segments) else resolveFile(segments)
        }.getOrNull()
    }

    fun children(resource: SharedResource): List<SharedResource> {
        if (!resource.isDirectory) return emptyList()
        return runCatching {
            when {
                resource.uri != null -> documentChildren(resource)
                resource.file != null -> resource.file.listFiles().orEmpty()
                    .map { it.toResource(childPath(resource.path, it.name)) }
                    .sortedWith(resourceOrder)
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    fun open(resource: SharedResource): InputStream? = when {
        resource.uri != null -> resolver.openInputStream(resource.uri)
        resource.file != null && resource.file.isFile -> resource.file.inputStream()
        else -> null
    }

    fun write(path: String, input: InputStream, length: Long? = null, decodeUrl: Boolean = false): Long? = runCatching {
        val segments = normalizedSegments(path, decodeUrl) ?: return@runCatching null
        val name = segments.lastOrNull() ?: return@runCatching null
        val parentPath = pathOf(segments.dropLast(1))
        val parent = resolve(parentPath) ?: return@runCatching null
        if (!parent.isDirectory) return@runCatching null
        val existing = resolve(path, decodeUrl)
        if (existing?.isDirectory == true) return@runCatching null

        var writtenResource: SharedResource? = null
        if (parent.file != null && rootAccess) {
            val target = File(parent.file, name)
            writtenResource = target.toResource(pathOf(segments))
            val process = ProcessBuilder("su", "-c", "cat > ${shellQuote(target.absolutePath)}")
                .redirectErrorStream(true)
                .start()
            try {
                val copied = process.outputStream.use { destination: java.io.OutputStream ->
                    copy(input, destination, length)
                }
                if (process.waitFor() != 0) return@runCatching null
                return@runCatching copied
            } finally {
                process.destroy()
            }
        }
        val output = when {
            parent.uri != null -> {
                val targetUri = existing?.uri ?: DocumentsContract.createDocument(
                    resolver,
                    parent.uri,
                    "application/octet-stream",
                    name
                ) ?: return@runCatching null
                writtenResource = existing ?: queryDocument(targetUri, pathOf(segments))
                resolver.openOutputStream(targetUri, "wt")
                    ?: resolver.openOutputStream(targetUri, "w")
                    ?: return@runCatching null
            }
            parent.file != null -> {
                val target = File(parent.file, name)
                writtenResource = target.toResource(pathOf(segments))
                target.outputStream()
            }
            else -> return@runCatching null
        }
        val copied = output.use { destination -> copy(input, destination, length) }
        writtenResource?.let { resource ->
            val refreshed = when {
                resource.uri != null -> queryDocument(resource.uri, resource.path)
                resource.file != null -> resource.file.toResource(resource.path)
                else -> null
            }
            if (refreshed != null) updateDocumentIndex(parent.path, refreshed)
        }
        copied
    }.getOrNull()

    fun createDirectory(path: String, decodeUrl: Boolean = false): Boolean = runCatching {
        val segments = normalizedSegments(path, decodeUrl) ?: return@runCatching false
        val name = segments.lastOrNull() ?: return@runCatching false
        if (resolve(path, decodeUrl) != null) return@runCatching false
        val parent = resolve(pathOf(segments.dropLast(1))) ?: return@runCatching false
        if (!parent.isDirectory) return@runCatching false
        when {
            parent.uri != null -> {
                val createdUri = DocumentsContract.createDocument(
                    resolver,
                    parent.uri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    name
                ) ?: return@runCatching false
                queryDocument(createdUri, pathOf(segments))?.let {
                    updateDocumentIndex(parent.path, it)
                }
                true
            }
            parent.file != null -> File(parent.file, name).mkdir()
            else -> false
        }
    }.getOrDefault(false)

    fun delete(
        path: String,
        recursive: Boolean,
        expectedDirectory: Boolean? = null,
        decodeUrl: Boolean = false
    ): DeleteResult {
        val segments = normalizedSegments(path, decodeUrl) ?: return DeleteResult.NOT_FOUND
        if (segments.isEmpty()) return DeleteResult.ROOT_FORBIDDEN
        val normalizedPath = pathOf(segments)
        val resource = resolve(normalizedPath) ?: return DeleteResult.NOT_FOUND
        if (expectedDirectory != null && resource.isDirectory != expectedDirectory) {
            return DeleteResult.TYPE_MISMATCH
        }
        if (resource.isDirectory && !recursive && hasChildren(resource)) {
            return DeleteResult.NOT_EMPTY
        }

        val deleted = runCatching {
            when {
                resource.uri != null -> DocumentsContract.deleteDocument(resolver, resource.uri)
                resource.file != null && resource.isDirectory && recursive -> deleteRecursivelyWithoutFollowingLinks(resource.file)
                resource.file != null -> resource.file.delete()
                else -> false
            }
        }.getOrDefault(false)
        if (!deleted) return DeleteResult.FAILED

        removeFromDocumentIndex(resource)
        return DeleteResult.DELETED
    }

    private fun resolveDocument(segments: List<String>): SharedResource? {
        val tree = treeUri ?: return null
        var current = documentRoot
        if (current == null) {
            synchronized(documentIndexLock) {
                current = documentRoot
                if (current == null) {
                    val rootUri = DocumentsContract.buildDocumentUriUsingTree(
                        tree,
                        DocumentsContract.getTreeDocumentId(tree)
                    )
                    current = queryDocument(rootUri, "/")
                    documentRoot = current
                }
            }
        }
        current ?: return null
        for (segment in segments) {
            current = documentChild(current!!, segment) ?: return null
        }
        return current!!.copy(path = pathOf(segments))
    }

    private fun resolveFile(segments: List<String>): SharedResource? {
        val root = rootFile?.canonicalFile ?: return null
        val unresolved = segments.fold(root) { parent, segment -> File(parent, segment) }
        val candidate = unresolved.canonicalFile
        val rootPrefix = if (root.path.endsWith(File.separator)) root.path else root.path + File.separator
        if (candidate != root && !candidate.path.startsWith(rootPrefix)) return null
        if (!unresolved.exists() && !Files.isSymbolicLink(unresolved.toPath())) return null
        return unresolved.toResource(pathOf(segments))
    }

    private fun queryDocument(uri: Uri, path: String): SharedResource? = resolver.query(
        uri,
        DOCUMENT_PROJECTION,
        null,
        null,
        null
    )?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        cursor.toResource(uri, path)
    }

    private fun documentChildren(parent: SharedResource): List<SharedResource> {
        return documentDirectoryIndex(parent).children.values.sortedWith(resourceOrder)
    }

    private fun documentChild(parent: SharedResource, name: String): SharedResource? {
        return documentDirectoryIndex(parent).children[name]
    }

    private fun documentDirectoryIndex(parent: SharedResource): DocumentDirectoryIndex {
        val now = System.currentTimeMillis()
        documentIndex[parent.path]?.takeIf { now - it.loadedAt < DOCUMENT_INDEX_TTL_MS }?.let {
            return it
        }
        synchronized(documentIndexLock) {
            val refreshedAt = System.currentTimeMillis()
            documentIndex[parent.path]?.takeIf { refreshedAt - it.loadedAt < DOCUMENT_INDEX_TTL_MS }?.let {
                return it
            }
            val children = queryDocumentChildren(parent)
            return DocumentDirectoryIndex(
                loadedAt = refreshedAt,
                children = children.associateBy { it.name }
            ).also { documentIndex[parent.path] = it }
        }
    }

    private fun queryDocumentChildren(parent: SharedResource): List<SharedResource> {
        val parentUri = parent.uri ?: return emptyList()
        val documentId = DocumentsContract.getDocumentId(parentUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(parentUri, documentId)
        return resolver.query(childrenUri, DOCUMENT_PROJECTION, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val childUri = DocumentsContract.buildDocumentUriUsingTree(
                        parentUri,
                        cursor.getString(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID))
                    )
                    add(cursor.toResource(childUri, childPath(parent.path, cursor.displayName())))
                }
            }.sortedWith(resourceOrder)
        }.orEmpty()
    }

    private fun updateDocumentIndex(parentPath: String, resource: SharedResource) {
        synchronized(documentIndexLock) {
            val current = documentIndex[parentPath] ?: return
            documentIndex[parentPath] = DocumentDirectoryIndex(
                loadedAt = System.currentTimeMillis(),
                children = current.children + (resource.name to resource)
            )
        }
    }

    private fun hasChildren(resource: SharedResource): Boolean = when {
        resource.uri != null -> queryDocumentChildren(resource).isNotEmpty()
        resource.file != null -> resource.file.list()?.isNotEmpty() == true
        else -> false
    }

    private fun deleteRecursivelyWithoutFollowingLinks(file: File): Boolean {
        if (Files.isSymbolicLink(file.toPath()) || !file.isDirectory) return file.delete()
        val children = file.listFiles() ?: return false
        if (!children.all(::deleteRecursivelyWithoutFollowingLinks)) return false
        return file.delete()
    }

    private fun removeFromDocumentIndex(resource: SharedResource) {
        if (resource.uri == null) return
        synchronized(documentIndexLock) {
            val parentPath = resource.path.substringBeforeLast('/', missingDelimiterValue = "")
                .ifEmpty { "/" }
            documentIndex[parentPath]?.let { parent ->
                documentIndex[parentPath] = DocumentDirectoryIndex(
                    loadedAt = System.currentTimeMillis(),
                    children = parent.children - resource.name
                )
            }
            documentIndex.keys
                .filter { it == resource.path || it.startsWith("${resource.path}/") }
                .forEach(documentIndex::remove)
        }
    }

    private fun android.database.Cursor.toResource(uri: Uri, path: String): SharedResource {
        val mime = getString(getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE))
        val isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
        val reportedSize = optionalLong(DocumentsContract.Document.COLUMN_SIZE, -1L)
        val size = if (!isDirectory && reportedSize < 0L) {
            runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }
                .getOrNull()?.takeIf { it >= 0L } ?: 0L
        } else reportedSize.coerceAtLeast(0L)
        return SharedResource(
            path = path,
            name = displayName(),
            isDirectory = isDirectory,
            size = size,
            lastModified = optionalLong(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
            mimeType = mime,
            uri = uri
        )
    }

    private fun android.database.Cursor.displayName(): String =
        getString(getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)) ?: ""

    private fun android.database.Cursor.optionalLong(column: String, fallback: Long = 0L): Long {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getLong(index) else fallback
    }

    private fun File.toResource(path: String) = SharedResource(
        path = path,
        name = name.ifBlank { "/" },
        isDirectory = isDirectory,
        size = if (isFile) length() else 0L,
        lastModified = lastModified(),
        mimeType = if (isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else null,
        file = this
    )

    private fun normalizedSegments(path: String, decodeUrl: Boolean): List<String>? {
        val decoded = runCatching {
            path.substringBefore('?').split('/').filter(String::isNotBlank).map {
                if (decodeUrl) URLDecoder.decode(it, StandardCharsets.UTF_8.name()) else it
            }
        }.getOrNull() ?: return null
        if (decoded.any { it == "." || it == ".." || it.contains('/') || it.contains('\\') }) return null
        return decoded
    }

    private fun pathOf(segments: List<String>) = if (segments.isEmpty()) "/" else "/${segments.joinToString("/")}"

    private fun childPath(parent: String, name: String) = if (parent == "/") "/$name" else "$parent/$name"

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\\"'\\\"'")}'"

    private fun copy(input: InputStream, output: java.io.OutputStream, length: Long?): Long {
        val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
        var copied = 0L
        while (length == null || copied < length) {
            val requested = if (length == null) buffer.size else minOf(buffer.size.toLong(), length - copied).toInt()
            if (requested <= 0) break
            val read = input.read(buffer, 0, requested)
            if (read < 0) break
            output.write(buffer, 0, read)
            copied += read
        }
        output.flush()
        return copied
    }

    companion object {
        private const val TRANSFER_BUFFER_SIZE = 64 * 1024
        private const val DOCUMENT_INDEX_TTL_MS = 60_000L

        private val DOCUMENT_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        private val resourceOrder = compareByDescending<SharedResource> { it.isDirectory }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
    }

    private data class DocumentDirectoryIndex(
        val loadedAt: Long,
        val children: Map<String, SharedResource>
    )
}
