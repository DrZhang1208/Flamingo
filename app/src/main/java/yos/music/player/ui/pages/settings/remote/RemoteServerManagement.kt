package yos.music.player.ui.pages.settings.remote

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextOverflow
import yos.music.player.ui.pages.settings.CACHE_LIMIT_OPTIONS
import yos.music.player.ui.pages.settings.SelectItem
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.pages.settings.SwitchItem
import yos.music.player.ui.pages.settings.Divider
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.YosDialogFieldPosition
import yos.music.player.ui.widgets.basic.YosDialogTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.code.YosPlaybackService
import yos.music.player.data.remote.RemoteMetadataScanner
import yos.music.player.data.remote.RemoteConnectionState
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.RemoteTagDatabase
import yos.music.player.data.remote.ServerConfig
import yos.music.player.data.remote.ServerType
import yos.music.player.data.remote.ServerRemovalIncomplete
import yos.music.player.ui.pages.invalidateCachedMineCacheBytes
import yos.music.player.ui.pages.settings.GroupSpacer
import yos.music.player.ui.pages.settings.ListHeader
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.pages.settings.SettingsExpandableSection
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title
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

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val saved = MusicLibrary.loadRemoteServers()
            if (!saved.isNullOrBlank()) {
                RemoteServerManager.loadConfigs(saved)
            }
            RemoteServerManager.refreshAllConnectionStates()
        }
        // 加载完必须触发一次刷新，否则 remember(refreshKey) 无法读取到刚加载好的服务器列表
        refreshKey++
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
            }

            for (server in servers) {
                val sid = server.id
                val connectionState = connectionStates[sid] ?: RemoteConnectionState.UNKNOWN
                val connected = connectionState == RemoteConnectionState.CONNECTED
                val menuOpen = openMenuId == sid
                item("server_$sid") {
                    RoundColumn {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = connectionState != RemoteConnectionState.CHECKING) {
                                    scope.launch(Dispatchers.IO) {
                                        val ok = if (connected) true else RemoteServerManager.connect(sid)
                                        withContext(Dispatchers.Main) {
                                            if (ok) {
                                                if (onOpenFolderPicker != null) onOpenFolderPicker(sid) else navController.navigate("RemoteFolderPicker/$sid")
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
                                    if (server.type == ServerType.SMB) Icons.Filled.Lan else Icons.Filled.Cloud,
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
                                Modifier.size(48.dp).clickable { openMenuId = if (menuOpen) null else sid },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Filled.MoreVert, "菜单", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        SettingsExpandableSection(visible = menuOpen) {
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = menuOpen) {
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
                                }.padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Cloud, null, Modifier.size(20.dp), tint = Color(0xFF34C759))
                                Spacer(Modifier.width(14.dp))
                                Text("检测连接", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                            }
                            if (connected) {
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = menuOpen) {
                                        openMenuId = null
                                        scope.launch(Dispatchers.IO) { RemoteServerManager.disconnect(sid) }
                                    }.padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Filled.Cloud, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(14.dp))
                                    Text("断开连接", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = menuOpen) {
                                    openMenuId = null; showEditDialog = server
                                }.padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Edit, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(14.dp))
                                Text("修改", fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
                            }
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = menuOpen) {
                                    openMenuId = null; deleteTarget = server
                                }.padding(start = 16.dp, top = 14.dp, bottom = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Delete, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(14.dp))
                                Text("删除", fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                item("space_$sid") { GroupSpacer() }
            }

            item("add_server") {
                RoundColumn {
                    for (type in listOf(ServerType.WEBDAV, ServerType.SMB)) {
                        if (type == ServerType.SMB) Divider()
                        Row(
                            Modifier.fillMaxWidth().clickable { showAddDialog = type }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(if (type == ServerType.SMB) Icons.Filled.Lan else Icons.Filled.Cloud, null,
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
                    Row(Modifier.fillMaxWidth().clickable { showClear = !showClear }.padding(horizontal = 15.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("已用缓存", Modifier.weight(1f), fontSize = 16.sp)
                        Text(formattedSize, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SettingsExpandableSection(visible = showClear) {
                        Row(Modifier.fillMaxWidth().clickable(enabled = showClear) {
                            confirmClearSongCache = true
                        }.padding(horizontal = 28.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("清除歌曲缓存", Modifier.weight(1f), fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                            Text(formattedSize, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(Modifier.fillMaxWidth().clickable(enabled = showClear) {
                            confirmClearTagCache = true
                        }.padding(horizontal = 28.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("清除标签缓存", Modifier.weight(1f), fontSize = 15.sp, color = MaterialTheme.colorScheme.error)
                            Text("${tagCacheCount} 条", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            title = "添加 ${addType.displayLabel()} 服务器",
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
            title = "编辑服务器",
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
        "${config.host}:${config.port}"
    } else config.host
    return "$hostText · $status"
}

internal fun ServerType.displayLabel(): String = if (this == ServerType.SMB) "SMB" else "WebDAV"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerDialog(
    title: String,
    type: ServerType,
    initial: ServerConfig? = null,
    onDismiss: () -> Unit,
    onSaved: (ServerConfig) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port?.takeIf { type == ServerType.SMB })?.toString() ?: "") }
    var domain by remember { mutableStateOf(initial?.domain ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember(initial?.id) { mutableStateOf("") }
    var passwordEdited by remember(initial?.id) { mutableStateOf(false) }
    var loadingPassword by remember(initial?.id) { mutableStateOf(initial != null) }
    LaunchedEffect(initial?.id) {
        if (initial == null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { runCatching { RemoteServerManager.getPassword(initial.id) } }
        if (loaded.isFailure) {
            Toast.makeText(context, "读取服务器凭据失败", Toast.LENGTH_LONG).show()
            onDismiss()
        } else {
            if (!passwordEdited) password = loaded.getOrNull().orEmpty()
            loadingPassword = false
        }
    }
    var skipSsl by remember { mutableStateOf(initial?.skipSslVerify ?: false) }
    var connecting by remember { mutableStateOf(false) }
    val isSmb = type == ServerType.SMB

    OptionDialog(
        icon = { Spacer(Modifier.size(0.dp)) },
        title = title,
        subTitle = if (isSmb) "填写服务器地址与账号（局域网 NAS 常用）" else "输入完整的 WebDAV 地址",
        content = {
            Column(Modifier.fillMaxWidth()) {
                YosDialogTextField(label, { label = it }, placeholder = "连接名",
                    position = YosDialogFieldPosition.First)
                if (isSmb) {
                    YosDialogTextField(host, { host = it }, placeholder = "地址（IP 或主机名）",
                        position = YosDialogFieldPosition.Middle,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    YosDialogTextField(port, { port = it }, placeholder = "端口（默认 445）",
                        position = YosDialogFieldPosition.Middle,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    YosDialogTextField(domain, { domain = it }, placeholder = "域（可选，NAS 一般留空）",
                        position = YosDialogFieldPosition.Middle)
                } else {
                    YosDialogTextField(host, { host = it }, placeholder = "地址",
                        position = YosDialogFieldPosition.Middle,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                }
                YosDialogTextField(username, { username = it }, placeholder = "用户名（可选）",
                    position = YosDialogFieldPosition.Middle)
                YosDialogTextField(password, { passwordEdited = true; password = it }, placeholder = "密码（可选）",
                    position = YosDialogFieldPosition.Last,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (!isSmb) {
                    // 独立的开关行卡片：与上方输入组留出间距，自带圆角
                    Box(Modifier.fillMaxWidth().padding(top = 10.dp)
                        .clip(YosRoundedCornerShape(12.dp)).background(Color.White withNight Color(0xFF2C2C30))) {
                        SwitchItem(title = "跳过 SSL 证书验证（自签名证书）",
                            onClick = { skipSsl = !skipSsl }, checkedLambda = { skipSsl })
                    }
                }
            }
        },
        positiveContent = if (loadingPassword) "读取中..." else if (connecting) "连接中..." else "连接",
        dismissOnPositive = false,
        onPositive = {
            if (connecting || loadingPassword) return@OptionDialog
            if (host.isBlank()) {
                Toast.makeText(context, if (isSmb) "请输入服务器地址" else "请输入 WebDAV 地址", Toast.LENGTH_SHORT).show()
                return@OptionDialog
            }
            if (isSmb && port.isNotBlank() && port.toIntOrNull() !in 1..65535) {
                Toast.makeText(context, "端口无效（1-65535）", Toast.LENGTH_SHORT).show()
                return@OptionDialog
            }
            val cfg = if (isSmb) {
                ServerConfig(
                    id = initial?.id ?: "", type = ServerType.SMB, label = label.ifBlank { host },
                    host = host, port = port.toIntOrNull() ?: 445,
                    domain = domain.ifBlank { null },
                    username = username.ifBlank { null },
                    authRequired = username.isNotBlank()
                )
            } else {
                ServerConfig(
                    id = initial?.id ?: "", type = ServerType.WEBDAV, label = label.ifBlank { host },
                    host = host, username = username.ifBlank { null },
                    authRequired = username.isNotBlank(), skipSslVerify = skipSsl
                )
            }
            val pwd = password.ifBlank { null }
            val credential = if (passwordEdited) password else pwd
            connecting = true
            scope.launch(Dispatchers.IO) {
                val result = RemoteServerManager.testConnection(cfg, pwd)
                ensureActive()
                val saved = if (result.startsWith("连接成功")) runCatching {
                    if (initial == null) RemoteServerManager.addServer(cfg, pwd)
                    else cfg.also { RemoteServerManager.updateServer(it, credential) }
                }.getOrNull() else null
                withContext(Dispatchers.Main) {
                    connecting = false
                    if (saved != null) {
                        onSaved(saved)
                    } else {
                        val message = if (result.startsWith("连接成功")) "服务器保存失败，请检查存储空间后重试" else result
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        },
        negativeContent = "取消",
        onNegative = { onDismiss() },
        onDismissRequest = onDismiss
    )
}
