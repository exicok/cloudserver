package com.example.cloudserver.presentation

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.cloudserver.domain.model.ProtocolType
import com.example.cloudserver.domain.model.LogLevel
import com.example.cloudserver.domain.model.RemoteConnection
import com.example.cloudserver.domain.model.ServerLog
import com.example.cloudserver.domain.model.ServerConfig
import com.example.cloudserver.domain.model.ServerSnapshot
import com.example.cloudserver.domain.model.ServerState
import com.example.cloudserver.service.LocalNetworkAccess
import com.example.cloudserver.service.RootAccess
import com.example.cloudserver.service.ServerForegroundService
import com.example.cloudserver.service.TrafficLedger
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Collections
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class DockDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val protocol: ProtocolType? = null,
    val subPage: Boolean = false
)

private data class DeviceAddress(
    val interfaceName: String,
    val interfaceLabel: String,
    val address: String,
    val isIpv6: Boolean
)

private val DockContentClearance = 92.dp

internal fun tr(zh: String, en: String): String =
    if (android.os.LocaleList.getAdjustedDefault()[0].language.startsWith("zh")) zh else en

private fun dockDestinations() = listOf(
    DockDestination("overview", tr("总览", "Home"), Icons.Filled.Dashboard),
    DockDestination("webdav", "WebDAV", Icons.Filled.Http, ProtocolType.WEBDAV),
    DockDestination("ftp", "FTP", Icons.Filled.FolderOpen, ProtocolType.FTP),
    DockDestination("smb", "SMB", Icons.Filled.Storage, ProtocolType.SMB),
    DockDestination("remotes", tr("连接", "Connections"), Icons.Filled.Cloud),
    DockDestination("logs", tr("日志", "Logs"), Icons.Filled.ReceiptLong),
    DockDestination("settings", tr("设置", "Settings"), Icons.Filled.Settings)
)

private fun subDestinations() = listOf(
    DockDestination("libraries", tr("引用库", "Libraries"), Icons.Filled.Code, subPage = true)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudDockApp(
    dynamicColor: Boolean,
    darkMode: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    onDarkModeChange: (Boolean) -> Unit,
    serverViewModel: ServerViewModel = viewModel()
) {
    val servers by serverViewModel.servers.collectAsState()
    val logs by serverViewModel.logs.collectAsState()
    val remoteConnections by serverViewModel.remoteConnections.collectAsState()
    val destinations = dockDestinations()
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val isConnectionSubPage = currentRoute?.startsWith("remotes/") == true
    val current = when {
        currentRoute?.startsWith("remotes") == true -> destinations.first { it.route == "remotes" }
        else -> (destinations + subDestinations()).firstOrNull { destination -> backStack?.destination?.hierarchy?.any { it.route == destination.route } == true } ?: destinations.first()
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val uiScope = rememberCoroutineScope()
    var localNetworkGranted by remember { mutableStateOf(LocalNetworkAccess.isGranted(context)) }
    var pendingStart by remember { mutableStateOf<ProtocolType?>(null) }
    val openAppSettings: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
        }
    }
    val localNetworkPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        localNetworkGranted = granted || LocalNetworkAccess.isGranted(context)
        val waiting = pendingStart
        pendingStart = null
        if (localNetworkGranted) {
            if (waiting != null) {
                serverViewModel.setRunning(waiting, true)
            } else {
                servers.filter { it.config.enabled }
                    .forEach { ServerForegroundService.setRunning(context, it.config.protocol, true) }
            }
        } else {
            uiScope.launch {
                val result = snackbar.showSnackbar(
                    message = tr("未授予本地网络权限，局域网设备将无法连接", "Local network access was denied; devices on the LAN cannot connect"),
                    actionLabel = tr("设置", "Settings"),
                    withDismissAction = true
                )
                if (result == SnackbarResult.ActionPerformed) openAppSettings()
            }
        }
    }
    val toggleServer: (ProtocolType, Boolean) -> Unit = { protocol, running ->
        if (running && !LocalNetworkAccess.isGranted(context)) {
            pendingStart = protocol
            localNetworkPermission.launch(LocalNetworkAccess.PERMISSION)
        } else {
            serverViewModel.setRunning(protocol, running)
        }
    }
    LifecycleResumeEffect(Unit) {
        localNetworkGranted = LocalNetworkAccess.isGranted(context)
        onPauseOrDispose { }
    }
    val openLibraryLink: (String) -> Unit = { url ->
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure {
            clipboard.setText(AnnotatedString(url))
            uiScope.launch { snackbar.showSnackbar(tr("没有可用的浏览器，链接已复制", "No browser available. Link copied")) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surface,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(current.label, fontWeight = FontWeight.SemiBold)
                            Text("CloudDock", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    navigationIcon = {
                        if (current.subPage || isConnectionSubPage) {
                            IconButton(onClick = { navController.popBackStack() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("返回", "Back"))
                            }
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = Color.Transparent),
                    actions = {
                        val running = servers.count { it.runtime.state == ServerState.RUNNING }
                        Surface(shape = CircleShape, color = if (running > 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(if (running > 0) Color(0xFF1B8A5A) else MaterialTheme.colorScheme.outline))
                                Spacer(Modifier.width(7.dp))
                                Text(tr("$running 运行中", "$running running"), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                )
            },
            snackbarHost = {
                SnackbarHost(
                    snackbar,
                    Modifier.navigationBarsPadding().padding(bottom = DockContentClearance)
                )
            }
        ) { padding ->
            NavHost(
                navController,
                startDestination = "overview",
                modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
            ) {
                composable("overview") {
                    OverviewScreen(
                        servers = servers,
                        localNetworkGranted = localNetworkGranted,
                        onRequestLocalNetwork = { localNetworkPermission.launch(LocalNetworkAccess.PERMISSION) },
                        onOpen = { navController.navigate(it.name.lowercase()) },
                        onToggle = toggleServer
                    )
                }
                ProtocolType.entries.forEach { protocol ->
                    composable(protocol.name.lowercase()) {
                        val snapshot = servers.first { it.config.protocol == protocol }
                        ProtocolScreen(snapshot, toggleServer) {
                            serverViewModel.update(it)
                            snackbar.showSnackbar(tr("${it.protocol.title} 配置已保存", "${it.protocol.title} settings saved"))
                        }
                    }
                }
                composable("remotes") {
                    ConnectionsScreen(
                        connections = remoteConnections,
                        onAdd = { navController.navigate("remotes/edit/0") },
                        onOpen = { navController.navigate("remotes/browse/${it.id}") },
                        onEdit = { navController.navigate("remotes/edit/${it.id}") },
                        onDelete = { serverViewModel.deleteRemote(it.id) },
                        onMessage = { message -> uiScope.launch { snackbar.showSnackbar(message) } }
                    )
                }
                composable(
                    "remotes/edit/{id}",
                    arguments = listOf(navArgument("id") { type = NavType.LongType })
                ) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0L
                    val connection by produceState<RemoteConnection?>(
                        initialValue = if (id == 0L) RemoteConnection() else null,
                        id
                    ) {
                        if (id != 0L) value = serverViewModel.remoteConnection(id)
                    }
                    val initial = connection
                    if (initial == null) {
                        LoadingPlaceholder()
                    } else {
                        ConnectionEditScreen(
                            initial = initial,
                            onSave = { serverViewModel.saveRemote(it) },
                            onSaved = { navController.popBackStack() }
                        )
                    }
                }
                composable(
                    "remotes/browse/{id}",
                    arguments = listOf(navArgument("id") { type = NavType.LongType })
                ) { entry ->
                    val id = entry.arguments?.getLong("id") ?: 0L
                    val connection by produceState<RemoteConnection?>(initialValue = null, id) {
                        value = serverViewModel.remoteConnection(id)
                    }
                    val active = connection
                    if (active == null) {
                        LoadingPlaceholder()
                    } else {
                        ConnectionBrowserScreen(
                            connection = active,
                            onMessage = { message -> uiScope.launch { snackbar.showSnackbar(message) } }
                        )
                    }
                }
                composable("logs") { LogsScreen(logs, serverViewModel::clearLogs) }
                composable("settings") {
                    SettingsScreen(
                        servers = servers,
                        dynamicColor = dynamicColor,
                        darkMode = darkMode,
                        onDynamicColorChange = onDynamicColorChange,
                        onDarkModeChange = onDarkModeChange,
                        onToggle = toggleServer,
                        onOpenLibraries = { navController.navigate("libraries") }
                    )
                }
                composable("libraries") { LibrariesScreen(openLibraryLink) }
            }
        }
        CloudDock(
            destinations = destinations,
            selected = current,
            onSelect = { destination ->
                if (destination.route == "overview") {
                    if (!navController.popBackStack("overview", inclusive = false) && current.route != "overview") {
                        navController.navigate("overview") { launchSingleTop = true }
                    }
                } else if (destination.route == current.route && isConnectionSubPage) {
                    navController.popBackStack("remotes", inclusive = false)
                } else if (destination.route != current.route) {
                    navController.navigate(destination.route) {
                        popUpTo("overview") { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun CloudDock(destinations: List<DockDestination>, selected: DockDestination, onSelect: (DockDestination) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            tonalElevation = 8.dp,
            shadowElevation = 12.dp
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                destinations.forEach { item ->
                    val active = item == selected
                    val color by animateColorAsState(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, label = "dockColor")
                    Surface(onClick = { onSelect(item) }, shape = RoundedCornerShape(22.dp), color = color) {
                        Row(Modifier.height(46.dp).padding(horizontal = if (active) 14.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(item.icon, item.label, Modifier.size(21.dp), tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                            AnimatedVisibility(active, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                                Text(item.label, Modifier.padding(start = 7.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun dockContentPadding() = PaddingValues(
    start = 20.dp,
    top = 8.dp,
    end = 20.dp,
    bottom = DockContentClearance + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
)

@Composable
private fun OverviewScreen(
    servers: List<ServerSnapshot>,
    localNetworkGranted: Boolean,
    onRequestLocalNetwork: () -> Unit,
    onOpen: (ProtocolType) -> Unit,
    onToggle: (ProtocolType, Boolean) -> Unit
) {
    val running = servers.count { it.runtime.state == ServerState.RUNNING }
    val connections = servers.sumOf { it.runtime.connections }
    val context = LocalContext.current
    val totalTraffic by TrafficLedger.totalFlow(context).collectAsState()
    val addresses by rememberDeviceAddresses()
    val clipboard = LocalClipboardManager.current
    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.fillMaxWidth().padding(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                            Icon(if (running > 0) Icons.Filled.NetworkCheck else Icons.Outlined.CloudOff, null, Modifier.padding(12.dp).size(28.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (running > 0) tr("共享服务运行正常", "Sharing services are healthy") else tr("准备开始共享", "Ready to share"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(if (running > 0) tr("$running 个协议正在局域网中提供服务", "$running protocols are available on your network") else tr("选择协议并完成配置后即可启动", "Choose a protocol and configure it to begin"), color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f))
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Metric(tr("运行服务", "Services"), "$running / ${servers.size}", Modifier.weight(1f))
                        Metric(tr("活动连接", "Connections"), "$connections", Modifier.weight(1f))
                        Metric(tr("总流量", "Traffic"), formatBytes(totalTraffic), Modifier.weight(1f))
                    }
                }
            }
        }
        if (!localNetworkGranted) {
            item { LocalNetworkPermissionCard(onRequestLocalNetwork) }
        }
        item { SectionTitle(tr("设备地址", "Device addresses"), tr("当前设备所有可用网络接口", "All available network interfaces")) }
        item { DeviceAddressesCard(addresses) { clipboard.setText(AnnotatedString(it)) } }
        item { SectionTitle(tr("服务器", "Servers"), tr("独立启停，可同时运行", "Run each protocol independently or together")) }
        items(servers, key = { it.config.protocol }) { ServerCard(it, onOpen, onToggle) }
        item { SectionTitle(tr("活动", "Activity"), tr("实时连接与传输概况", "Live connections and transfer summary")) }
        item {
            Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                    servers.forEachIndexed { index, server ->
                        ListItem(
                            headlineContent = { Text(server.config.protocol.title) },
                            supportingContent = { Text(if (server.runtime.connections > 0) tr("${server.runtime.connections} 个客户端已连接", "${server.runtime.connections} clients connected") else tr("暂无活动连接", "No active connections")) },
                            leadingContent = { StatusDot(server.runtime.state) },
                            trailingContent = { Text("↑ ${formatBytes(server.runtime.bytesUploaded)}  ↓ ${formatBytes(server.runtime.bytesDownloaded)}", style = MaterialTheme.typography.labelSmall) }
                        )
                        if (index != servers.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalNetworkPermissionCard(onRequest: () -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Lan, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("需要本地网络权限", "Local network permission required"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                Text(
                    tr("Android 17 会拦截局域网流量，授权后其他设备才能连接共享服务", "Android 17 blocks LAN traffic until local network access is granted"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = onRequest) { Text(tr("授权", "Allow")) }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DeviceAddressesCard(addresses: List<DeviceAddress>, onCopy: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        if (addresses.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CloudOff, null, tint = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(tr("没有可用的网络地址", "No network addresses available"), fontWeight = FontWeight.Medium)
                    Text(tr("连接 Wi-Fi、移动网络或以太网后会自动更新", "Connect Wi-Fi, mobile data, or Ethernet to update"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Column {
                addresses.forEachIndexed { index, device ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(11.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                            Icon(Icons.Filled.Lan, null, Modifier.padding(8.dp).size(19.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(device.interfaceLabel, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.width(7.dp))
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                    Text(if (device.isIpv6) "IPv6" else "IPv4", Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Text(device.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { onCopy(device.address) }) { Icon(Icons.Filled.ContentCopy, tr("复制 IP 地址", "Copy IP address")) }
                    }
                    if (index != addresses.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun ServerCard(snapshot: ServerSnapshot, onOpen: (ProtocolType) -> Unit, onToggle: (ProtocolType, Boolean) -> Unit) {
    val running = snapshot.runtime.state == ServerState.RUNNING || snapshot.runtime.state == ServerState.STARTING
    Card(onClick = { onOpen(snapshot.config.protocol) }, shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(14.dp), color = protocolColor(snapshot.config.protocol).copy(alpha = 0.16f)) {
                    Icon(protocolIcon(snapshot.config.protocol), null, Modifier.padding(10.dp).size(24.dp), tint = protocolColor(snapshot.config.protocol))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(snapshot.config.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(tr("端口 ${snapshot.config.port}", "Port ${snapshot.config.port}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = running, onCheckedChange = { onToggle(snapshot.config.protocol, it) })
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(snapshot.runtime.state)
                Spacer(Modifier.width(8.dp))
                Text(statusLabel(snapshot.runtime.state), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(tr("${snapshot.runtime.connections} 连接", "${snapshot.runtime.connections} connections"), style = MaterialTheme.typography.labelMedium)
            }
            snapshot.runtime.error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, maxLines = 2) }
        }
    }
}

@Composable
private fun ProtocolScreen(snapshot: ServerSnapshot, onToggle: (ProtocolType, Boolean) -> Unit, onSave: suspend (ServerConfig) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var draft by remember(snapshot.config) { mutableStateOf(snapshot.config) }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var rootPathValid by remember { mutableStateOf<Boolean?>(null) }
    var saved by remember { mutableStateOf(false) }
    val usesDirectPath = draft.useRootAccess
    val requiresRoot = draft.useRootAccess
    val deviceAddresses by rememberDeviceAddresses()
    val accessAddresses = remember(deviceAddresses, draft.protocol, draft.port) {
        (deviceAddresses.ifEmpty { listOf(DeviceAddress("loopback", tr("本机", "Localhost"), "127.0.0.1", false)) })
            .map { device -> "${scheme(draft.protocol)}://${urlHost(device)}:${draft.port}/" }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let {
            runCatching { context.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            draft = draft.copy(rootUri = it.toString())
        }
    }
    LaunchedEffect(saved) { if (saved) { kotlinx.coroutines.delay(1_500); saved = false } }
    LaunchedEffect(requiresRoot) {
        rootAvailable = if (requiresRoot) RootAccess.isAvailable() else null
    }
    LaunchedEffect(usesDirectPath, requiresRoot, draft.rootUri, rootAvailable) {
        rootPathValid = if (usesDirectPath && (!requiresRoot || rootAvailable == true)) {
            kotlinx.coroutines.delay(300)
            RootAccess.validateDirectory(draft.rootUri, asRoot = requiresRoot)
        } else null
    }

    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Surface(shape = RoundedCornerShape(26.dp), color = if (snapshot.runtime.state == ServerState.RUNNING) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(snapshot.runtime.state, 12.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(statusLabel(snapshot.runtime.state), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(if (snapshot.runtime.state == ServerState.RUNNING) tr("服务可通过局域网访问", "Available on the local network") else tr("启动后设备将在后台持续共享", "The service will continue in the background"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        FilledIconButton(onClick = { onToggle(draft.protocol, !snapshot.config.enabled) }) {
                            Icon(if (snapshot.config.enabled) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (snapshot.config.enabled) tr("停止", "Stop") else tr("启动", "Start"))
                        }
                    }
                    AnimatedVisibility(snapshot.runtime.state == ServerState.RUNNING) {
                        Surface(Modifier.fillMaxWidth().padding(top = 18.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)) {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                accessAddresses.forEachIndexed { index, address ->
                                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(address, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        IconButton(onClick = { clipboard.setText(AnnotatedString(address)) }) { Icon(Icons.Filled.ContentCopy, tr("复制地址", "Copy address")) }
                                    }
                                    if (index != accessAddresses.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        item { SectionTitle(tr("基本配置", "Basic settings"), tr("修改运行中的服务会自动重启", "Running services restart after changes")) }
        item {
            ConfigCard {
                OutlinedTextField(draft.displayName, { draft = draft.copy(displayName = it) }, Modifier.fillMaxWidth(), label = { Text(tr("服务器名称", "Server name")) }, singleLine = true)
                OutlinedTextField(
                    draft.port.toString(),
                    { input -> input.filter(Char::isDigit).toIntOrNull()?.takeIf { it in 1..65535 }?.let { draft = draft.copy(port = it) } },
                    Modifier.fillMaxWidth(), label = { Text(tr("监听端口", "Listening port")) }, leadingIcon = { Icon(Icons.Filled.Lan, null) },
                    supportingText = {
                        if (draft.port < 1024) Text(tr("标准特权端口将自动使用 Root 转发到内部非特权端口", "Privileged ports use Root forwarding to an internal unprivileged port"))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true
                )
                SettingToggle(tr("Root 直接路径", "Direct Root path"), tr("使用 su 访问系统绝对路径", "Use su to access an absolute system path"), Icons.Filled.Security, draft.useRootAccess) { enabled ->
                    draft = draft.copy(
                        useRootAccess = enabled,
                        rootUri = when {
                            enabled && !draft.rootUri.startsWith('/') -> "/"
                            !enabled && draft.rootUri.startsWith('/') -> ""
                            else -> draft.rootUri
                        }
                    )
                }
                if (usesDirectPath) {
                    OutlinedTextField(
                        value = draft.rootUri,
                        onValueChange = { draft = draft.copy(rootUri = it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Root 根目录", "Root directory")) },
                        supportingText = {
                            Text(when {
                                requiresRoot && rootAvailable == false -> tr("未获得 su 授权", "su permission was not granted")
                                rootPathValid == true -> tr("Root 目录可读取", "Directory is readable")
                                rootPathValid == false -> tr("目录不存在或不可读取", "Directory is missing or unreadable")
                                else -> tr("正在检查 Root 目录", "Checking directory")
                            })
                        },
                        isError = (requiresRoot && rootAvailable == false) || rootPathValid == false,
                        leadingIcon = { Icon(Icons.Filled.Folder, null) },
                        singleLine = true
                    )
                } else {
                    OutlinedButton(onClick = { folderPicker.launch(null) }, Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Folder, null); Spacer(Modifier.width(8.dp)); Text(if (draft.rootUri.isBlank()) tr("选择共享目录", "Choose shared folder") else tr("更改共享目录", "Change shared folder"))
                    }
                    if (draft.rootUri.isNotBlank()) Text(draft.rootUri, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        item { SectionTitle(tr("访问凭据", "Credentials"), tr("为局域网客户端设置身份验证", "Configure authentication for network clients")) }
        item {
            ConfigCard {
                OutlinedTextField(
                    draft.username,
                    { draft = draft.copy(username = it) },
                    Modifier.fillMaxWidth(),
                    label = { Text(tr("用户名", "Username")) },
                    leadingIcon = { Icon(Icons.Filled.Key, null) },
                    singleLine = true,
                    enabled = !draft.allowAnonymous
                )
                OutlinedTextField(
                    draft.password, { draft = draft.copy(password = it) }, Modifier.fillMaxWidth(), label = { Text(tr("密码", "Password")) },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { IconButton({ passwordVisible = !passwordVisible }) { Icon(if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, tr("显示密码", "Show password")) } },
                    singleLine = true,
                    enabled = !draft.allowAnonymous
                )
                SettingToggle(tr("允许匿名访问", "Anonymous access"), tr("无需用户名和密码即可连接", "Connect without a username or password"), Icons.Filled.MoreHoriz, draft.allowAnonymous) { draft = draft.copy(allowAnonymous = it) }
            }
        }
        item { SectionTitle(tr("服务选项", "Service options"), tr("控制写入权限与恢复行为", "Control write access and recovery")) }
        item {
            ConfigCard {
                SettingToggle(tr("只读模式", "Read-only mode"), tr("阻止客户端修改和删除文件", "Prevent clients from changing or deleting files"), Icons.Filled.Security, draft.readOnly) { draft = draft.copy(readOnly = it) }
                SettingToggle(tr("开机自动启动", "Start on boot"), tr("设备重启后恢复此服务", "Restore this service after device restart"), Icons.Outlined.PowerSettingsNew, draft.startOnBoot) { draft = draft.copy(startOnBoot = it) }
            }
        }
        item {
            Button(
                onClick = { saved = true },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = !usesDirectPath || (rootPathValid == true && (!requiresRoot || rootAvailable == true)),
                shape = RoundedCornerShape(16.dp)
            ) {
                LaunchedEffect(saved) { if (saved) onSave(draft) }
                AnimatedContent(saved, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "save") { done ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (done) Icons.Filled.Check else Icons.Filled.Save, null); Spacer(Modifier.width(8.dp)); Text(if (done) tr("已保存", "Saved") else tr("保存配置", "Save settings"))
                    }
                }
            }
        }
    }
}

@Composable
private fun LogsScreen(logs: List<ServerLog>, onClear: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf("ALL") }
    val filtered = logs.filter { filter == "ALL" || it.protocol?.name == filter }
    val timeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        contentPadding = dockContentPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tr("运行日志", "Runtime logs"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(tr("最多保留最近 500 条事件", "The latest 500 events are retained"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onClear, enabled = logs.isNotEmpty()) { Icon(Icons.Filled.DeleteSweep, tr("清空日志", "Clear logs")) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to tr("全部", "All"))
                    .plus(ProtocolType.entries.map { it.name to it.title })
                    .forEach { (key, label) ->
                        FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(label) })
                    }
            }
        }
        if (filtered.isEmpty()) {
            item {
                Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.ReceiptLong, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(10.dp))
                        Text(tr("暂无日志", "No logs yet"), style = MaterialTheme.typography.titleMedium)
                        Text(tr("启动服务后，连接和错误事件会显示在这里", "Connection and error events appear here after startup"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { entry ->
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 5.dp).size(9.dp).clip(CircleShape).background(logColor(entry.level)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(entry.protocol?.title ?: tr("系统", "System"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.weight(1f))
                                Text(timeFormat.format(Date(entry.timestamp)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(entry.message, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun logColor(level: LogLevel) = when (level) {
    LogLevel.INFO -> MaterialTheme.colorScheme.primary
    LogLevel.SUCCESS -> Color(0xFF1B8A5A)
    LogLevel.WARNING -> Color(0xFFE59B24)
    LogLevel.ERROR -> MaterialTheme.colorScheme.error
}

@Composable
internal fun ConfigCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun SettingToggle(title: String, subtitle: String, icon: ImageVector, checked: Boolean, enabled: Boolean = true, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) { Icon(icon, null, Modifier.padding(9.dp).size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Medium); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked, onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun SettingsScreen(
    servers: List<ServerSnapshot>,
    dynamicColor: Boolean,
    darkMode: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    onDarkModeChange: (Boolean) -> Unit,
    onToggle: (ProtocolType, Boolean) -> Unit,
    onOpenLibraries: () -> Unit
) {
    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item { SectionTitle(tr("外观", "Appearance"), tr("Material You 个性化", "Material You personalization")) }
        item { ConfigCard {
            SettingToggle(
                title = tr("动态颜色", "Dynamic color"),
                subtitle = tr("跟随系统壁纸配色", "Use colors from the system wallpaper"),
                icon = Icons.Outlined.Palette,
                checked = dynamicColor,
                onCheckedChange = onDynamicColorChange
            )
            SettingToggle(
                title = tr("深色外观", "Dark appearance"),
                subtitle = tr("降低暗光环境下的亮度", "Reduce brightness in low-light environments"),
                icon = Icons.Outlined.DarkMode,
                checked = darkMode,
                onCheckedChange = onDarkModeChange
            )
        } }
        item { SectionTitle(tr("服务控制", "Service controls"), tr("集中管理全部共享协议", "Manage every sharing protocol")) }
        item { ConfigCard {
            servers.forEach { server ->
                SettingToggle(server.config.protocol.title, tr("端口 ${server.config.port} · ${statusLabel(server.runtime.state)}", "Port ${server.config.port} · ${statusLabel(server.runtime.state)}"), protocolIcon(server.config.protocol), server.config.enabled) {
                    onToggle(server.config.protocol, it)
                }
            }
        } }
        item { SectionTitle(tr("关于", "About"), tr("应用与运行环境", "Application and runtime")) }
        item { Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column {
                ListItem(headlineContent = { Text("CloudDock") }, supportingContent = { Text(tr("多协议文件服务器 · 版本 1.0.0", "Multi-protocol file server · Version 1.0.0")) }, leadingContent = { Icon(Icons.Filled.Storage, null) })
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                ListItem(headlineContent = { Text("Android 10+") }, supportingContent = { Text(tr("前台服务 · WorkManager · Room", "Foreground service · WorkManager · Room")) }, leadingContent = { Icon(Icons.Outlined.Info, null) })
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                ListItem(
                    modifier = Modifier.clickable(onClickLabel = tr("查看引用库", "View libraries")) { onOpenLibraries() },
                    headlineContent = { Text(tr("引用库", "Referenced libraries")) },
                    supportingContent = { Text(tr("查看 ${referencedLibraries.size} 个第三方组件及其许可证", "View ${referencedLibraries.size} third-party components and their licenses")) },
                    leadingContent = { Icon(Icons.Filled.Code, null) },
                    trailingContent = { Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.outline) }
                )
            }
        } }
    }
}

@Composable
private fun LibrariesScreen(onOpen: (String) -> Unit) {
    LazyColumn(contentPadding = dockContentPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Code, null, Modifier.size(26.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(tr("引用库", "Referenced libraries"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(tr("CloudDock 依赖 ${referencedLibraries.size} 个第三方组件，各自遵循上游许可证", "CloudDock relies on ${referencedLibraries.size} third-party components, each under its upstream license"), color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f))
                    }
                }
            }
        }
        referencedLibrarySections().forEach { (category, libraries) ->
            item { val (title, subtitle) = libraryCategoryLabel(category); SectionTitle(title, subtitle) }
            items(libraries, key = { it.artifact }) { LibraryRow(it, onOpen) }
        }
        item {
            Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.width(12.dp))
                    Text(tr("点击组件可在浏览器中打开主页 · CloudDock 自身以 GPL-3.0 分发", "Tap a component to open its homepage · CloudDock itself is distributed under GPL-3.0"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LibraryRow(library: ReferencedLibrary, onOpen: (String) -> Unit) {
    Surface(onClick = { onOpen(library.homepage) }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(library.name, fontWeight = FontWeight.Medium)
                Text(tr(library.descriptionZh, library.descriptionEn), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${library.artifact} · ${library.version}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Surface(shape = RoundedCornerShape(11.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(library.license, Modifier.padding(horizontal = 9.dp, vertical = 5.dp), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private fun libraryCategoryLabel(category: LibraryCategory): Pair<String, String> = when (category) {
    LibraryCategory.UI -> tr("界面框架", "Interface") to tr("Compose 与 Material You", "Compose and Material You")
    LibraryCategory.RUNTIME -> tr("运行时能力", "Runtime") to tr("生命周期、任务与系统兼容", "Lifecycle, jobs and platform compatibility")
    LibraryCategory.DATA -> tr("数据持久化", "Data") to tr("Room 与 SQLite", "Room and SQLite")
    LibraryCategory.TOOLING -> tr("构建工具链", "Build toolchain") to tr("仅构建期使用，不随 APK 分发", "Build-time only, not shipped in the APK")
    LibraryCategory.TESTING -> tr("测试框架", "Testing") to tr("仅用于自动化测试", "Used for automated tests only")
}

@Composable
internal fun SectionTitle(title: String, subtitle: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun StatusDot(state: ServerState, size: androidx.compose.ui.unit.Dp = 9.dp) {
    val color = when (state) {
        ServerState.RUNNING -> Color(0xFF1B8A5A)
        ServerState.STARTING -> Color(0xFFE59B24)
        ServerState.ERROR -> MaterialTheme.colorScheme.error
        ServerState.STOPPED -> MaterialTheme.colorScheme.outline
    }
    Box(Modifier.size(size).clip(CircleShape).background(color))
}

private fun statusLabel(state: ServerState) = when (state) {
    ServerState.RUNNING -> tr("运行中", "Running")
    ServerState.STARTING -> tr("正在启动", "Starting")
    ServerState.ERROR -> tr("运行错误", "Error")
    ServerState.STOPPED -> tr("已停止", "Stopped")
}

private fun protocolIcon(protocol: ProtocolType) = when (protocol) {
    ProtocolType.WEBDAV -> Icons.Filled.Http
    ProtocolType.FTP -> Icons.Filled.FolderOpen
    ProtocolType.SMB -> Icons.Filled.Storage
}

private fun protocolColor(protocol: ProtocolType) = when (protocol) {
    ProtocolType.WEBDAV -> Color(0xFF006C4C)
    ProtocolType.FTP -> Color(0xFF9A4520)
    ProtocolType.SMB -> Color(0xFF315B8A)
}

private fun scheme(protocol: ProtocolType) = when (protocol) {
    ProtocolType.WEBDAV -> "http"
    ProtocolType.FTP -> "ftp"
    ProtocolType.SMB -> "smb"
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 1_024 -> "$bytes B"
    bytes < 1_048_576 -> "%.1f KB".format(bytes / 1_024.0)
    bytes < 1_073_741_824 -> "%.1f MB".format(bytes / 1_048_576.0)
    else -> "%.1f GB".format(bytes / 1_073_741_824.0)
}

@Composable
private fun rememberDeviceAddresses(): androidx.compose.runtime.State<List<DeviceAddress>> =
    produceState(initialValue = emptyList()) {
        while (true) {
            value = withContext(Dispatchers.IO) { discoverDeviceAddresses() }
            kotlinx.coroutines.delay(5_000)
        }
    }

private fun discoverDeviceAddresses(): List<DeviceAddress> = runCatching {
    Collections.list(NetworkInterface.getNetworkInterfaces())
        .asSequence()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { network ->
            Collections.list(network.inetAddresses).asSequence()
                .filter { !it.isLoopbackAddress && !it.isAnyLocalAddress }
                .mapNotNull { address ->
                    address.hostAddress?.let {
                        DeviceAddress(
                            interfaceName = network.name,
                            interfaceLabel = interfaceLabel(network.name),
                            address = it,
                            isIpv6 = address is Inet6Address
                        )
                    }
                }
        }
        .distinctBy { it.interfaceName to it.address }
        .sortedWith(compareBy<DeviceAddress>({ it.isIpv6 }, { interfacePriority(it.interfaceName) }, { it.interfaceName }, { it.address }))
        .toList()
}.getOrDefault(emptyList())

private fun interfaceLabel(name: String): String = when {
    name.startsWith("wlan", true) -> "Wi-Fi · $name"
    name.startsWith("eth", true) -> tr("以太网 · $name", "Ethernet · $name")
    name.startsWith("rmnet", true) || name.startsWith("ccmni", true) -> tr("移动网络 · $name", "Mobile · $name")
    name.startsWith("tun", true) || name.startsWith("ppp", true) || name.startsWith("wg", true) -> "VPN · $name"
    name.contains("ap", true) || name.contains("p2p", true) -> tr("热点 · $name", "Hotspot · $name")
    else -> name
}

private fun interfacePriority(name: String): Int = when {
    name.startsWith("wlan", true) -> 0
    name.startsWith("eth", true) -> 1
    name.startsWith("rmnet", true) || name.startsWith("ccmni", true) -> 2
    name.startsWith("tun", true) || name.startsWith("wg", true) -> 3
    else -> 4
}

private fun urlHost(device: DeviceAddress): String {
    if (!device.isIpv6) return device.address
    return "[${device.address.replace("%", "%25")}]"
}
