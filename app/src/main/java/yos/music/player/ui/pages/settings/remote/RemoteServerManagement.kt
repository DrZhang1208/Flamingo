package yos.music.player.ui.pages.settings.remote

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextOverflow
import yos.music.player.ui.pages.settings.CACHE_LIMIT_OPTIONS
import yos.music.player.ui.pages.settings.DefaultItem
import yos.music.player.ui.pages.settings.SelectItem
import yos.music.player.ui.pages.settings.SettingsChevron
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.pages.settings.Divider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.code.YosPlaybackService
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.toUI
import yos.music.player.data.remote.RemoteMetadataScanner
import yos.music.player.data.remote.RemoteConnectionState
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.ServerConfig
import yos.music.player.data.remote.SmbAddress
import yos.music.player.data.remote.ServerType
import yos.music.player.data.remote.ServerRemovalIncomplete
import yos.music.player.data.remote.displayLabel
import yos.music.player.ui.pages.invalidateCachedMineCacheBytes
import yos.music.player.ui.pages.settings.GroupSpacer
import yos.music.player.ui.pages.settings.ListHeader
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.pages.settings.SettingsExpandableSection
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.yosRoundColumn
import yos.music.player.ui.pages.settings.backOr

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteServerManagement(
    navController: NavController,
    onBack: (() -> Unit)? = null,
    // 横屏设置右栏内打开文件夹选择器：非空时传 serverId 不走路由
    onOpenFolderPicker: ((String) -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var refreshKey by remember { mutableStateOf(0) }
    var showAddDialog by remember { mutableStateOf<ServerType?>(null) }
    var deleteTarget by remember { mutableStateOf<ServerConfig?>(null) }
    var showEditDialog by remember { mutableStateOf<ServerConfig?>(null) }
    var openMenuId by remember { mutableStateOf<String?>(null) }
    var confirmClearSongCache by remember { mutableStateOf(false) }
    var confirmClearTagCache by remember { mutableStateOf(false) }
    val transitionWork = LocalTransitionWork.current

    LaunchedEffect(Unit) {
        if (RemoteServerManager.getAllServers().isEmpty()) {
            withContext(Dispatchers.IO) {
                val saved = MusicLibrary.loadRemoteServers()
                if (!saved.isNullOrBlank()) {
                    RemoteServerManager.loadConfigs(saved)
                }
            }
            // 加载完必须触发一次刷新，否则 remember(refreshKey) 无法读取到刚加载好的服务器列表
            refreshKey++
        }
        delay(460L)
        if (transitionWork != null && transitionWork.moving) {
            snapshotFlow { !transitionWork.moving }.first { it }
        }
        withContext(Dispatchers.IO) {
            RemoteServerManager.refreshAllConnectionStates()
        }
    }

    val servers = remember(refreshKey) { RemoteServerManager.getAllServers() }
    val connectionStates by RemoteServerManager.connectionStates.collectAsState()

    SettingBackground {
        Title(title = "远程服务器", onBack = { navController.backOr(onBack) }, content = {
            item("space_1") { GroupSpacer() }

            if (servers.isEmpty()) {
                item("empty") {
                    Text("暂无远程服务器", modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
                }
            } else {
                yosRoundColumn {
                    itemsIndexed(servers, key = { _, server -> "server_${server.id}" }) { index, server ->
                        val sid = server.id
                        val connectionState = connectionStates[sid] ?: RemoteConnectionState.UNKNOWN
                        val connected = connectionState == RemoteConnectionState.CONNECTED
                        val menuOpen = openMenuId == sid
                        if (index > 0) Divider(Modifier.padding(start = 36.dp))
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = connectionState != RemoteConnectionState.CHECKING) {
                                    scope.launch(Dispatchers.IO) {
                                        val ok = if (connected) true else RemoteServerManager.connect(sid)
                                        withContext(Dispatchers.Main) {
                                            if (ok) {
                                                if (onOpenFolderPicker != null) onOpenFolderPicker(sid) else navController.toUI("RemoteFolderPicker", sid)
                                            } else {
                                                val msg = RemoteServerManager.getConnectionError(sid) ?: "连接失败"
                                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                }
                                .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    server.type.icon(),
                                    null,
                                    Modifier.size(24.dp),
                                    tint = when (connectionState) {
                                        RemoteConnectionState.CONNECTED -> Color(0xFF34C759)
                                        RemoteConnectionState.CHECKING -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(server.label, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false))
                                        Spacer(Modifier.width(8.dp))
                                        Text(server.type.displayLabel(), fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text(buildSubTitle(server, connectionState), fontSize = 13.sp, lineHeight = 18.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable { openMenuId = if (menuOpen) null else sid },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.MoreVert, "菜单", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        SettingsExpandableSection(visible = menuOpen) {
                            ServerExpandActionRow(
                                icon = Icons.Filled.Cloud,
                                tint = Color(0xFF34C759),
                                label = "检测连接",
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                enabled = menuOpen
                            ) {
                                openMenuId = null
                                scope.launch(Dispatchers.IO) {
                                    val ok = RemoteServerManager.refreshConnectionState(sid)
                                    if (!ok) {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                context,
                                                RemoteServerManager.getConnectionError(sid) ?: "连接失败",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                            }
                            if (connected) {
                                ServerExpandActionRow(
                                    icon = Icons.Filled.Cloud,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    label = "断开连接",
                                    labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    enabled = menuOpen
                                ) {
                                    openMenuId = null
                                    scope.launch(Dispatchers.IO) { RemoteServerManager.disconnect(sid) }
                                }
                            }
                            ServerExpandActionRow(
                                icon = Icons.Filled.Edit,
                                tint = MaterialTheme.colorScheme.primary,
                                label = "修改",
                                labelColor = MaterialTheme.colorScheme.primary,
                                enabled = menuOpen
                            ) {
                                openMenuId = null
                                showEditDialog = server
                            }
                            ServerExpandActionRow(
                                icon = Icons.Filled.Delete,
                                tint = MaterialTheme.colorScheme.error,
                                label = "删除",
                                labelColor = MaterialTheme.colorScheme.error,
                                enabled = menuOpen
                            ) {
                                openMenuId = null
                                deleteTarget = server
                            }
                        }
                    }
                }
                item("space_servers") { GroupSpacer() }
            }

            item("add_server") {
                RoundColumn {
                    listOf(ServerType.WEBDAV, ServerType.SMB, ServerType.ALIST).forEachIndexed { index, type ->
                        if (index > 0) Divider()
                        Row(
                            Modifier.fillMaxWidth().clickable { showAddDialog = type }
                                .heightIn(min = 50.dp)
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(type.icon(), null,
                                Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Text("添加 ${type.displayLabel()} 服务器", fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            // 缓存大小设置
            item("cache_title") {
                GroupSpacer()
                ListHeader("缓存设置")
            }
            item("cache_settings") {
                val cacheSize = remember { mutableStateOf(0L) }
                var tagCacheCount by remember { mutableStateOf(0) }
                LaunchedEffect(refreshKey) {
                    val (bytes, count) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                        YosPlaybackService.getCachedResourceBytes() to RemoteTagDatabase.count()
                    }
                    cacheSize.value = bytes
                    tagCacheCount = count
                }
                val formattedSize = formatStorageSize(cacheSize.value)
                var showClear by remember { mutableStateOf(false) }
                val currentLabel = CACHE_LIMIT_OPTIONS.firstOrNull {
                    it.sizeMb == SettingsLibrary.RemoteCacheSizeMB
                }?.label ?: "${SettingsLibrary.RemoteCacheSizeMB} MB"
                RoundColumn {
                    val chevronRotation by animateFloatAsState(if (showClear) 90f else 0f, label = "cacheDisclosure")
                    DefaultItem(
                        title = "已用缓存",
                        onClick = { showClear = !showClear }
                    ) {
                        Text(
                            formattedSize,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            color = if (showClear) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.width(10.dp))
                        SettingsChevron(Modifier.graphicsLayer { rotationZ = chevronRotation })
                    }
                    SettingsExpandableSection(visible = showClear) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = showClear) { confirmClearSongCache = true }
                                .heightIn(min = 48.dp)
                                .padding(start = 28.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("清除歌曲缓存", Modifier.weight(1f), fontSize = 16.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.error)
                            Text(formattedSize, fontSize = 15.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = showClear) { confirmClearTagCache = true }
                                .heightIn(min = 48.dp)
                                .padding(start = 28.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("清除标签缓存", Modifier.weight(1f), fontSize = 16.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.error)
                            Text("${tagCacheCount} 条", fontSize = 15.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Divider()
                    SelectItem(
                        title = "缓存上限", value = currentLabel,
                        items = CACHE_LIMIT_OPTIONS.map { it.label },
                        onValueChange = { label ->
                            SettingsLibrary.RemoteCacheSizeMB = CACHE_LIMIT_OPTIONS.first { it.label == label }.sizeMb
                        }
                    )
                }
            }
            item("space_end") { GroupSpacer() }
        })
    }

    if (confirmClearSongCache) {
        val ctx = LocalContext.current
        OptionDialog(
            icon = { Spacer(Modifier.size(0.dp)) },
            title = "清除歌曲缓存",
            subTitle = "确定要清除已缓存的远程歌曲文件吗？",
            content = null,
            positiveContent = "清除",
            onPositive = {
                confirmClearSongCache = false
                scope.launch(Dispatchers.IO) {
                    val cacheDir = java.io.File(ctx.cacheDir, "audio_cache")
                    YosPlaybackService.clearCachedResources()
                    cacheDir.listFiles()?.forEach { file ->
                        if (!isMedia3CacheMetadataFile(file)) {
                            runCatching { file.deleteRecursively() }
                        }
                    }
                    invalidateCachedMineCacheBytes()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(ctx, "已清除歌曲缓存", Toast.LENGTH_SHORT).show()
                        refreshKey++
                    }
                }
            },
            negativeContent = "取消",
            onNegative = { confirmClearSongCache = false },
            onDismissRequest = { confirmClearSongCache = false }
        )
    }

    if (confirmClearTagCache) {
        val ctx = LocalContext.current
        OptionDialog(
            icon = { Spacer(Modifier.size(0.dp)) },
            title = "清除标签缓存",
            subTitle = "确定要清除所有远程音乐标签缓存吗？",
            content = null,
            positiveContent = "清除",
            onPositive = {
                scope.launch(Dispatchers.IO) {
                    RemoteTagDatabase.clearAll()
                    invalidateCachedMineCacheBytes()
                    withContext(Dispatchers.Main) {
                        Toast.makeText(ctx, "已清除标签缓存", Toast.LENGTH_SHORT).show()
                        refreshKey++
                        confirmClearTagCache = false
                    }
                }
            },
            negativeContent = "取消",
            onNegative = { confirmClearTagCache = false },
            onDismissRequest = { confirmClearTagCache = false }
        )
    }

    // 添加服务器对话框（按类型）
    showAddDialog?.let { addType ->
        ServerDialog(
            type = addType,
            onDismiss = { showAddDialog = null },
            onSaved = { saved ->
                scope.launch(Dispatchers.IO) { RemoteServerManager.connect(saved.id) }
                refreshKey++
                showAddDialog = null
            }
        )
    }

    // 编辑对话框
    if (showEditDialog != null) {
        val s = showEditDialog!!
        ServerDialog(
            type = s.type,
            initial = s,
            onDismiss = { showEditDialog = null },
            onSaved = { saved ->
                scope.launch(Dispatchers.IO) { RemoteServerManager.connect(saved.id) }
                refreshKey++
                showEditDialog = null
            }
        )
    }

    // 删除确认
    if (deleteTarget != null) {
        OptionDialog(
            icon = { Spacer(Modifier.size(0.dp)) },
            title = "删除服务器",
            subTitle = "确定要删除「${deleteTarget!!.label}」吗？此操作不可恢复。",
            content = null,
            positiveContent = "删除",
            onPositive = {
                val target = deleteTarget
                deleteTarget = null
                target?.let { s ->
                    scope.launch(Dispatchers.IO) {
                        try {
                            RemoteServerManager.removeServer(s.id)
                        } catch (failure: Exception) {
                            withContext(Dispatchers.Main) {
                                val message = if (failure is ServerRemovalIncomplete) failure.message
                                    else "删除服务器失败，请检查存储空间后重试"
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                            return@launch
                        }
                        RemoteMetadataScanner.cancelScanForServer(s.id)
                        withContext(Dispatchers.Main) {
                            refreshKey++
                        }
                    }
                }
            },
            negativeContent = "取消",
            onNegative = { deleteTarget = null },
            onDismissRequest = { deleteTarget = null }
        )
    }
}

private fun isMedia3CacheMetadataFile(file: java.io.File): Boolean {
    val name = file.name
    return name == "cache.uid" || name.endsWith(".uid") || name == "index" || name.endsWith(".index")
}

private fun buildSubTitle(config: ServerConfig, state: RemoteConnectionState): String {
    val status = when (state) {
        RemoteConnectionState.CONNECTED -> "已连接"
        RemoteConnectionState.CHECKING -> "检测中"
        RemoteConnectionState.DISCONNECTED -> "未连接"
        RemoteConnectionState.UNKNOWN -> "待检测"
    }
    val hostText = if (config.type == ServerType.SMB && config.port != 445) {
        runCatching { SmbAddress.parse(config.host, config.port) }
            .getOrNull()?.let { it.authority + it.folder } ?: config.host
    } else config.host.trimEnd('/')
    return "$hostText · $status"
}

private fun ServerType.icon() = when (this) {
    ServerType.WEBDAV -> Icons.Filled.Cloud
    ServerType.SMB -> Icons.Filled.Lan
    ServerType.ALIST -> Icons.Filled.Dns
}

@Composable
private fun ServerExpandActionRow(
    icon: ImageVector,
    tint: Color,
    label: String,
    labelColor: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(14.dp))
        Text(label, fontSize = 16.sp, lineHeight = 21.sp, color = labelColor)
    }
}
