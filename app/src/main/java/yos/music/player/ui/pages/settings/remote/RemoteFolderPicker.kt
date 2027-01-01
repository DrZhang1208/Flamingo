package yos.music.player.ui.pages.settings.remote

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.cormor.overscroll.core.overScrollHorizontal
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.Folder
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.remote.RemoteFile
import yos.music.player.data.remote.RemoteMetadataScanner
import yos.music.player.data.remote.RemoteServerManager
import yos.music.player.data.remote.displayLabel
import yos.music.player.ui.pages.settings.backOr
import yos.music.player.ui.pages.settings.GroupSpacer
import yos.music.player.ui.pages.settings.SettingsChevron
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

@Composable
fun RemoteFolderPicker(navController: NavController, serverId: String?, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val config = serverId?.let { RemoteServerManager.getServer(it) }
    if (serverId == null || config == null) {
        LaunchedEffect(serverId, config) { navController.backOr(onBack) }
        return
    }
    var currentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RemoteFile>>(emptyList(), referentialEqualityPolicy()) }
    var audioFilesCount by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var pathStack by remember { mutableStateOf(listOf("")) }
    var loadJob by remember { mutableStateOf<Job?>(null) }
    var mounting by remember { mutableStateOf(false) }

    fun loadFolder(path: String) {
        loadJob?.cancel()
        loading = true
        loadJob = scope.launch(Dispatchers.IO) {
            val files = runCatching {
                val connected = RemoteServerManager.isConnected(serverId)
                if (!connected) { RemoteServerManager.connect(serverId) }
                RemoteServerManager.listFolder(serverId, path)
            }.getOrElse {
                emptyList()
            }

            val error = RemoteServerManager.lastParseError
            val ordered = files.sortedWith(compareByDescending<RemoteFile> { it.isDirectory }.thenBy { it.name })
            val count = audioCount(files)
            withContext(Dispatchers.Main) {
                entries = ordered
                audioFilesCount = count
                currentPath = path
                loading = false
                if (files.isEmpty() && error.isNotBlank()) {
                    Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    LaunchedEffect(Unit) { loadFolder("") }

    fun goToParent() {
        if (currentPath.isEmpty()) {
            navController.backOr(onBack)
        } else if (!currentPath.contains('/')) {
            // 单层目录 → 返回根
            pathStack = listOf("")
            loadFolder("")
        } else {
            val parent = currentPath.substringBeforeLast('/')
            pathStack = pathStack.dropLastWhile { it != parent } + parent
            loadFolder(parent)
        }
    }

    // 系统返回键与左上角返回按钮行为一致
    BackHandler(enabled = true) { goToParent() }

    val folderName = currentPath.substringAfterLast('/').ifEmpty { config.label }
    val sourceLabel = config.type.displayLabel()

    SettingBackground {
        Title(title = folderName, showLargeTitle = false, onBack = { goToParent() }) {
            item("mount_btn") {
                RoundColumn {
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !mounting && !loading) {
                            if (mounting || loading) return@clickable
                            mounting = true
                            val mountPath = currentPath
                            scope.launch(Dispatchers.IO) {
                                try {
                                      // 防重复：用 allFolders（包含 serverId）确保检测到已挂载的远程文件夹
                                      val already = MusicLibrary.allFolders.any {
                                          it.serverId == serverId && (it.path == mountPath || it.path == mountPath.trimStart('/'))
                                      }
                                      if (already) {
                                          withContext(Dispatchers.Main) { Toast.makeText(context, "已挂载", Toast.LENGTH_SHORT).show() }
                                          return@launch
                                      }
                                      val audioFiles = try {
                                      RemoteServerManager.listAudioFilesOrThrow(serverId, mountPath)
                                      } catch (e: Exception) {
                                          val msg = RemoteServerManager.lastParseError.ifBlank {
                                              e.message ?: "读取远程目录失败"
                                          }
                                          withContext(Dispatchers.Main) {
                                              Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                          }
                                          return@launch
                                      }
                                      if (audioFiles.isEmpty()) {
                                          withContext(Dispatchers.Main) { Toast.makeText(context, "该文件夹没有音频文件", Toast.LENGTH_SHORT).show() }
                                          return@launch
                                      }
                                      val songs = RemoteMetadataScanner.fromFiles(audioFiles, config)
                                      val folder = Folder(
                                          name = folderName, path = mountPath, songs = songs,
                                          source = sourceLabel, serverId = serverId
                                      )
                                      if (!MusicLibrary.mountRemoteFolder(folder)) {
                                          withContext(Dispatchers.Main) {
                                              Toast.makeText(context, "媒体库保存失败，未挂载文件夹", Toast.LENGTH_LONG).show()
                                          }
                                          return@launch
                                      }
                                      // 播放中的歌曲优先扫描
                                      val playingUri = MediaController.musicPlaying.value?.uri
                                      val scanQueue = if (playingUri != null) {
                                          val p = songs.indexOfFirst { it.uri == playingUri }
                                          if (p > 0) listOf(songs[p]) + songs.filterIndexed { i, _ -> i != p } else songs
                                      } else songs
                                      val pending = MusicLibrary.pendingRemoteSongs(serverId)
                                      RemoteMetadataScanner.startBackgroundScan(scanQueue + pending, serverId)
                                      withContext(Dispatchers.Main) {
                                          Toast.makeText(context, "已挂载「${folderName}」到资料库 (${songs.size} 首)", Toast.LENGTH_SHORT).show()
                                      }
                                } finally {
                                    withContext(Dispatchers.Main) {
                                        mounting = false
                                    }
                                }
                            }
                        }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val tint = if (mounting || loading) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.primary
                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, Modifier.size(22.dp), tint = tint)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(if (mounting) "正在挂载…" else "挂载此文件夹到资料库",
                                fontSize = 16.sp, fontWeight = FontWeight.Medium, color = tint)
                            Text(if (loading) sourceLabel else "$sourceLabel · $audioFilesCount 首音频",
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                GroupSpacer()
            }

            // 面包屑始终显示：固定高度胶囊包裹，确保中英文各级高度完全一致并支持横向滚动
            item("breadcrumb") {
                val parts = currentPath.split('/').filter { it.isNotEmpty() }
                val accent = MaterialTheme.colorScheme.primary
                val isDark = yos.music.player.ui.theme.isFlamingoInDarkMode()
                val breadcrumbScroll = rememberScrollState()
                val breadcrumbOverscroll = rememberOverscrollController()
                LaunchedEffect(currentPath) {
                    breadcrumbScroll.animateScrollTo(breadcrumbScroll.maxValue)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .overScrollHorizontal(controller = breadcrumbOverscroll, nestedScrollToParent = false)
                        .horizontalScroll(
                            state = breadcrumbScroll,
                            flingBehavior = rememberOverscrollFlingBehavior(controller = breadcrumbOverscroll) { breadcrumbScroll }
                        )
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BreadcrumbCapsule(
                        label = config.label,
                        isCurrent = false,
                        isDark = isDark,
                        accent = accent,
                        onClick = {
                            pathStack = listOf(""); loadFolder("")
                        }
                    )
                    if (currentPath.isEmpty()) {
                        BreadcrumbSeparator()
                        BreadcrumbCapsule(
                            label = "/",
                            isCurrent = true,
                            isDark = isDark,
                            accent = accent,
                            onClick = null
                        )
                    } else {
                        for ((i, part) in parts.withIndex()) {
                            BreadcrumbSeparator()
                            val isCurrent = i == parts.lastIndex
                            BreadcrumbCapsule(
                                label = part,
                                isCurrent = isCurrent,
                                isDark = isDark,
                                accent = accent,
                                onClick = if (isCurrent) null else {
                                    {
                                        val targetPath = parts.take(i + 1).joinToString("/")
                                        val idx = pathStack.indexOfLast { it == targetPath }
                                        pathStack = if (idx >= 0) pathStack.take(idx + 1) else pathStack + targetPath
                                        loadFolder(targetPath)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            if (loading) {
                item("loading") {
                    Text("加载中...", Modifier.fillMaxWidth().padding(24.dp), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (entries.isEmpty()) {
                item("empty") {
                    Text("空文件夹", Modifier.fillMaxWidth().padding(24.dp), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                items(entries, key = { "entry_${it.path}" }, contentType = { it.isDirectory }) { entry ->
                    val open = if (entry.isDirectory) Modifier.clickable {
                        val newPath = if (currentPath.isEmpty()) entry.name else "$currentPath/${entry.name}"
                        pathStack = pathStack + newPath
                        loadFolder(newPath)
                    } else Modifier
                    Row(
                        Modifier.fillMaxWidth().then(open).padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.MusicNote,
                            null, Modifier.size(26.dp),
                            tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!entry.isDirectory) {
                                Text(formatSize(entry.size), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (entry.isDirectory) SettingsChevron()
                    }
                }
            }
            item("bottom") { Spacer(Modifier.height(32.dp)) }
        }
    }
}

private fun audioCount(entries: List<RemoteFile>): Int = entries.count { !it.isDirectory && isAudioExt(it.name) }

@Composable
private fun BreadcrumbCapsule(
    label: String,
    isCurrent: Boolean,
    isDark: Boolean,
    accent: Color,
    onClick: (() -> Unit)?
) {
    val containerColor = when {
        isCurrent -> if (isDark) Color(0xFF2C2C30) else Color.White
        else -> accent.copy(alpha = if (isDark) 0.18f else 0.10f)
    }
    val textColor = when {
        isCurrent -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.90f)
        else -> accent
    }
    val borderColor = if (isCurrent) {
        (if (isDark) Color.White else Color.Black).copy(alpha = if (isDark) 0.08f else 0.06f)
    } else {
        Color.Transparent
    }
    Box(
        modifier = Modifier
            .height(36.dp)
            .widthIn(min = 30.dp, max = 180.dp)
            .clip(SmoothPillShape)
            .background(containerColor)
            .then(if (isCurrent) Modifier.border(0.5.dp, borderColor, SmoothPillShape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun BreadcrumbSeparator() {
    Text(
        text = "›",
        fontSize = 14.sp,
        lineHeight = 16.sp,
        modifier = Modifier.alpha(0.35f)
    )
}

private val audioExtensions = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "opus", "ape", "aiff")
private fun isAudioExt(name: String) = name.substringAfterLast('.', "").lowercase() in audioExtensions

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
    bytes >= 1024 -> "${"%.1f".format(bytes / 1024.0)} KB"
    else -> "$bytes B"
}
