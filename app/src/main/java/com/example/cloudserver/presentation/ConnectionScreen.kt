package com.example.cloudserver.presentation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.cloudserver.domain.model.RemoteConnection
import com.example.cloudserver.domain.model.RemoteEntry
import com.example.cloudserver.domain.model.RemoteProtocolType
import com.example.cloudserver.service.RemoteClients
import java.io.IOException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private fun remoteIcon(protocol: RemoteProtocolType) = when (protocol) {
    RemoteProtocolType.FTP -> Icons.Filled.FolderOpen
    RemoteProtocolType.WEBDAV -> Icons.Filled.Http
    RemoteProtocolType.SMB -> Icons.Filled.Storage
}

private fun remoteColor(protocol: RemoteProtocolType) = when (protocol) {
    RemoteProtocolType.FTP -> Color(0xFF9A4520)
    RemoteProtocolType.WEBDAV -> Color(0xFF006C4C)
    RemoteProtocolType.SMB -> Color(0xFF315B8A)
}

private fun joinPath(parent: String, name: String): String =
    (if (parent.endsWith("/")) parent else "$parent/") + name

private fun parentPath(path: String): String {
    val trimmed = path.trimEnd('/')
    val separator = trimmed.lastIndexOf('/')
    return if (separator <= 0) "/" else trimmed.substring(0, separator).ifEmpty { "/" }
}

@Composable
internal fun LoadingPlaceholder() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
internal fun ConnectionsScreen(
    connections: List<RemoteConnection>,
    onAdd: () -> Unit,
    onOpen: (RemoteConnection) -> Unit,
    onEdit: (RemoteConnection) -> Unit,
    onDelete: suspend (RemoteConnection) -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<RemoteConnection?>(null) }
    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                            Icon(Icons.Filled.Cloud, null, Modifier.padding(11.dp).size(24.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr("连接远程文件服务", "Remote file servers"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                tr("通过 FTP、WebDAV 或 SMB 浏览并传输文件", "Browse and transfer files over FTP, WebDAV or SMB"),
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = onAdd, shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text(tr("新建连接", "New connection"))
                    }
                }
            }
        }
        item { SectionTitle(tr("已保存的连接", "Saved connections"), tr("点击进入文件列表", "Tap a connection to browse its files")) }
        if (connections.isEmpty()) {
            item {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Cloud, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(10.dp))
                        Text(tr("还没有连接", "No connections yet"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            tr("创建一个 FTP、WebDAV 或 SMB 连接来上传和下载文件", "Create an FTP, WebDAV or SMB connection to upload and download files"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(connections, key = { it.id }) { connection ->
                ConnectionCard(connection, onOpen, onEdit, onDelete = { pendingDelete = connection })
            }
        }
    }
    pendingDelete?.let { connection ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(tr("删除连接", "Delete connection")) },
            text = { Text(tr("将移除「${connection.title}」及其保存的凭据，远端文件不受影响。", "This removes \"${connection.title}\" and its saved credentials. Remote files are untouched.")) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        runCatching { onDelete(connection) }
                            .onSuccess { onMessage(tr("连接已删除", "Connection deleted")) }
                            .onFailure { onMessage(it.message ?: tr("删除失败", "Delete failed")) }
                    }
                }) { Text(tr("删除", "Delete")) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(tr("取消", "Cancel")) } }
        )
    }
}

@Composable
private fun ConnectionCard(
    connection: RemoteConnection,
    onOpen: (RemoteConnection) -> Unit,
    onEdit: (RemoteConnection) -> Unit,
    onDelete: () -> Unit
) {
    Card(
        onClick = { onOpen(connection) },
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(14.dp), color = remoteColor(connection.protocol).copy(alpha = 0.16f)) {
                    Icon(remoteIcon(connection.protocol), null, Modifier.padding(10.dp).size(24.dp), tint = remoteColor(connection.protocol))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(connection.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${connection.protocol.title} · ${connection.host}:${connection.port}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { onEdit(connection) }) { Icon(Icons.Filled.Edit, tr("编辑", "Edit")) }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, tr("删除", "Delete")) }
            }
            Text(
                connection.path.ifBlank { "/" },
                Modifier.padding(top = 10.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun ConnectionEditScreen(
    initial: RemoteConnection,
    onSave: suspend (RemoteConnection) -> Unit,
    onSaved: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var draft by remember(initial) { mutableStateOf(initial) }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { SectionTitle(tr("协议", "Protocol"), tr("选择远端服务类型", "Choose the remote service type")) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RemoteProtocolType.entries.forEach { protocol ->
                    FilterChip(
                        selected = draft.protocol == protocol,
                        onClick = { draft = draft.copy(protocol = protocol, port = protocol.defaultPort) },
                        label = { Text(protocol.title) },
                        leadingIcon = { Icon(remoteIcon(protocol), null, Modifier.size(18.dp)) }
                    )
                }
            }
        }
        item { SectionTitle(tr("服务器", "Server"), tr("地址、端口与起始目录", "Address, port and starting folder")) }
        item {
            ConfigCard {
                OutlinedTextField(
                    draft.displayName,
                    { draft = draft.copy(displayName = it) },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("名称（可选）", "Name (optional)")) },
                    singleLine = true
                )
                OutlinedTextField(
                    draft.host,
                    { draft = draft.copy(host = it.trim()) },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("主机地址", "Host")) },
                    placeholder = { Text("192.168.1.10") },
                    singleLine = true
                )
                OutlinedTextField(
                    draft.port.toString(),
                    { input -> input.filter(Char::isDigit).toIntOrNull()?.takeIf { it in 1..65535 }?.let { draft = draft.copy(port = it) } },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("端口", "Port")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(
                    draft.path,
                    { draft = draft.copy(path = it) },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("起始目录", "Starting folder")) },
                    supportingText = {
                        Text(
                            when (draft.protocol) {
                                RemoteProtocolType.SMB -> tr("填写共享名，例如 /share 或 /share/docs", "Use a share path such as /share or /share/docs")
                                else -> tr("登录后进入的目录，例如 / 或 /files", "Folder to open after sign-in, for example / or /files")
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Filled.Folder, null) },
                    singleLine = true
                )
                if (draft.protocol == RemoteProtocolType.WEBDAV) {
                    SettingRow(
                        title = tr("使用 HTTPS", "Use HTTPS"),
                        subtitle = tr("通过 TLS 连接 WebDAV 服务", "Connect to the WebDAV server over TLS"),
                        checked = draft.tlsEnabled,
                        onCheckedChange = { draft = draft.copy(tlsEnabled = it) }
                    )
                }
            }
        }
        item { SectionTitle(tr("凭据", "Credentials"), tr("留空则尝试匿名登录", "Leave empty to try anonymous sign-in")) }
        item {
            ConfigCard {
                if (draft.protocol == RemoteProtocolType.SMB) {
                    OutlinedTextField(
                        draft.domain,
                        { draft = draft.copy(domain = it) },
                        Modifier.fillMaxWidth(),
                        label = { Text(tr("域（可选）", "Domain (optional)")) },
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    draft.username,
                    { draft = draft.copy(username = it) },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("用户名", "Username")) },
                    leadingIcon = { Icon(Icons.Filled.Key, null) },
                    singleLine = true
                )
                OutlinedTextField(
                    draft.password,
                    { draft = draft.copy(password = it) },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("密码", "Password")) },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton({ passwordVisible = !passwordVisible }) {
                            Icon(if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, tr("显示密码", "Show password"))
                        }
                    },
                    singleLine = true
                )
            }
        }
        error?.let { message ->
            item { Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
        item {
            Button(
                onClick = {
                    saving = true
                    error = null
                    scope.launch {
                        runCatching { onSave(draft.copy(host = draft.host.trim(), path = draft.path.trim().ifBlank { "/" })) }
                            .onSuccess { onSaved() }
                            .onFailure { error = it.message ?: tr("保存失败", "Save failed") }
                        saving = false
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = draft.host.isNotBlank() && !saving,
                shape = RoundedCornerShape(16.dp)
            ) {
                if (saving) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Save, null); Spacer(Modifier.width(8.dp)); Text(tr("保存连接", "Save connection"))
                }
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange)
    }
}

@Composable
internal fun ConnectionBrowserScreen(connection: RemoteConnection, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by rememberSaveable(connection.id) { mutableStateOf(connection.path.trim().ifBlank { "/" }) }
    var entries by remember(connection.id) { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var pendingDownload by remember { mutableStateOf<RemoteEntry?>(null) }

    var refreshKey by remember { mutableStateOf(0) }
    LaunchedEffect(connection.id, path, refreshKey) {
        loading = true
        error = null
        val result = runCatching { RemoteClients.open(connection).use { it.list(path) } }
        if (!isActive) return@LaunchedEffect
        result.onSuccess { entries = it }
            .onFailure {
                entries = emptyList()
                error = it.message ?: it.toString()
            }
        loading = false
    }

    val downloadTarget = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val entry = pendingDownload
        pendingDownload = null
        if (uri == null || entry == null) return@rememberLauncherForActivityResult
        scope.launch {
            busyLabel = entry.name
            val result = runCatching {
                val output = context.contentResolver.openOutputStream(uri) ?: throw IOException(tr("无法写入目标文件", "Cannot write the target file"))
                output.use { sink -> RemoteClients.open(connection).use { it.download(entry.path, sink) } }
            }
            busyLabel = null
            result.onSuccess { bytes ->
                onMessage(tr("已下载 ${entry.name} · ${formatBytes(bytes)}", "Downloaded ${entry.name} · ${formatBytes(bytes)}"))
            }.onFailure { onMessage(tr("下载失败：${it.message}", "Download failed: ${it.message}")) }
        }
    }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (name, size) = openableInfo(context, uri)
            busyLabel = name
            val result = runCatching {
                val input = context.contentResolver.openInputStream(uri) ?: throw IOException(tr("无法读取所选文件", "Cannot read the selected file"))
                input.use { source -> RemoteClients.open(connection).use { it.upload(joinPath(path, name), source, size) } }
            }
            busyLabel = null
            result.onSuccess { bytes ->
                onMessage(tr("已上传 $name · ${formatBytes(bytes)}", "Uploaded $name · ${formatBytes(bytes)}"))
                refreshKey++
            }.onFailure { onMessage(tr("上传失败：${it.message}", "Upload failed: ${it.message}")) }
        }
    }

    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column {
                Text(connection.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "${connection.protocol.title} · ${connection.host}:${connection.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { path = parentPath(path) }, enabled = path.trimEnd('/').isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("上一级", "Up one level"))
                    }
                    Text(
                        path,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = { refreshKey++ }, enabled = !loading) { Icon(Icons.Filled.Refresh, tr("刷新", "Refresh")) }
                    IconButton(onClick = { uploadPicker.launch(arrayOf("*/*")) }, enabled = busyLabel == null) { Icon(Icons.Filled.Upload, tr("上传文件", "Upload file")) }
                }
            }
        }
        if (loading || busyLabel != null) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        error?.let { message ->
            item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(tr("无法读取目录", "Cannot read this folder"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { refreshKey++ }) { Text(tr("重试", "Retry")) }
                    }
                }
            }
        }
        if (!loading && error == null && entries.isEmpty()) {
            item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Text(
                        tr("这个目录是空的", "This folder is empty"),
                        Modifier.fillMaxWidth().padding(24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        items(entries, key = { it.path }) { entry ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Icon(
                        if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.InsertDriveFile,
                        null,
                        Modifier.padding(9.dp).size(20.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(
                    Modifier.weight(1f).padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(entry.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!entry.isDirectory) {
                        Text(formatBytes(entry.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (entry.isDirectory) {
                    FilledIconButton(onClick = { path = entry.path }) { Icon(Icons.Filled.FolderOpen, tr("打开目录", "Open folder")) }
                } else {
                    IconButton(
                        onClick = {
                            pendingDownload = entry
                            downloadTarget.launch(entry.name)
                        },
                        enabled = busyLabel == null
                    ) { Icon(Icons.Filled.Download, tr("下载", "Download")) }
                }
            }
            HorizontalDivider()
        }
    }
}

private fun openableInfo(context: Context, uri: Uri): Pair<String, Long?> {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
                if (!name.isNullOrBlank()) return name to size
            }
        }
    }
    return (uri.lastPathSegment?.substringAfterLast('/') ?: "upload.bin") to null
}
