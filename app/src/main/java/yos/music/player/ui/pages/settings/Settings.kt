package yos.music.player.ui.pages.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.material3.Text
import androidx.navigation.NavController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.backup.BackupWebDavStore
import yos.music.player.data.backup.FlamingoBackupManager
import yos.music.player.data.backup.normalizeBackupRemotePath
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.UI
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.YosDialogTextField
import yos.music.player.ui.pages.settings.audio.exoPlayer.ExoPlayerSettings
import yos.music.player.ui.pages.settings.extend.statusBarLyric.LyricGetter
import yos.music.player.ui.pages.settings.library.LibraryOverview
import yos.music.player.ui.pages.settings.others.About
import yos.music.player.ui.pages.settings.performance.LyricSetting
import yos.music.player.ui.pages.settings.performance.NotificationSetting
import yos.music.player.ui.pages.settings.performance.userinterface.UserInterfaceSetting
import yos.music.player.ui.pages.settings.remote.RemoteServerManagement
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.LandscapeContentPaneWeight
import yos.music.player.ui.widgets.basic.LandscapeMenuPaneWeight
import yos.music.player.ui.widgets.basic.PaneDivider
import yos.music.player.ui.widgets.basic.RoundColumn
import yos.music.player.ui.widgets.basic.Title

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun Settings(
    navController: NavController,
    // 横屏从整页子页路由进入时的预选页
    initialPage: String? = null
) =
    SettingBackground {
        val landscape = isLandscape()
        // 横屏右栏页面栈（一级子页在底，二级页面压栈、左栏不隐藏）；竖屏不使用
        val paneStack = remember { mutableStateListOf(initialPage ?: UI.Settings.Main) }
        // 左栏高亮跟随栈中最后打开的一级子页（二级页面在栈顶时不丢高亮）
        val settingsMenuRoutes = setOf(
            UI.Settings.LibraryOverview, UI.Settings.RemoteServerManagement, UI.Settings.DownloadAndCache,
            UI.Settings.LyricSetting, UI.Settings.UserInterfaceSetting, UI.Settings.NotificationSetting,
            UI.Settings.ExoplayerSetting, UI.Settings.LyricGetter, UI.Settings.About
        )
        val selectedPage: String? = paneStack.lastOrNull { it in settingsMenuRoutes }
        // 右栏渲染跟随真实栈顶（含二级页面，如文件夹歌曲/编解码器/文件夹选择器）
        val activePane: String? = paneStack.lastOrNull().takeIf { it != UI.Settings.Main }
        // 右栏切换方向：push 从右入、pop 从左入（indexOf 在 pop 后查不到旧页会误判）
        var panePushing by remember { mutableStateOf(true) }
        val popPane: () -> Unit = {
            panePushing = false
            if (paneStack.size > 1) paneStack.removeAt(paneStack.lastIndex)
        }
        val pushPane: (String) -> Unit = { route ->
            panePushing = true
            paneStack.add(route)
        }
        val openPane: (String) -> Unit = { route ->
            panePushing = true
            paneStack.clear()
            paneStack.add(route)
        }
        BackHandler(enabled = landscape && paneStack.size > 1, onBack = popPane)

        val scan = rememberLibraryScan()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val backupWebDavConfig = BackupWebDavStore.loadConfig()
        var showBackupWebDavConfig by remember { mutableStateOf(false) }
        var webDavBackupMode by remember { mutableStateOf<Boolean?>(null) } // true=export, false=restore
        var pendingWebDavAction by remember { mutableStateOf<Boolean?>(null) }
        var webDavPath by remember { mutableStateOf(backupWebDavConfig.remotePath) }

        val exportBackupLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = FlamingoBackupManager.createBackupJson()
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                            it.write(json)
                        } ?: error("无法打开目标文件")
                    }.isSuccess
                }
                Toast.makeText(context, if (ok) "备份已导出" else "备份导出失败", Toast.LENGTH_SHORT).show()
            }
        }

        val importBackupLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val summary = withContext(Dispatchers.IO) {
                    runCatching {
                        val json = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                            it.readText()
                        } ?: error("无法读取备份文件")
                        FlamingoBackupManager.restoreFromJson(json)
                    }
                }
                summary.onSuccess { res ->
                    Toast.makeText(
                        context,
                        "已恢复：歌单 ${res.playlistsMerged}、喜爱 ${res.favoritesAdded}、服务器 ${res.serversAdded}",
                        Toast.LENGTH_LONG
                    ).show()
                }.onFailure { err ->
                    Toast.makeText(context, "恢复失败：${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        if (showBackupWebDavConfig) {
            BackupWebDavConfigDialog(
                initial = backupWebDavConfig,
                onDismiss = {
                    showBackupWebDavConfig = false
                    pendingWebDavAction = null
                },
                onSaved = { saved ->
                    showBackupWebDavConfig = false
                    webDavPath = saved.remotePath
                    val next = pendingWebDavAction
                    pendingWebDavAction = null
                    if (next != null) {
                        webDavBackupMode = next
                    } else {
                        Toast.makeText(context, "备份 WebDAV 设置已保存", Toast.LENGTH_SHORT).show()
                    }
                },
                onCleared = {
                    showBackupWebDavConfig = false
                    pendingWebDavAction = null
                    webDavBackupMode = null
                }
            )
        }

        val webDavMode = webDavBackupMode
        if (webDavMode != null) {
            OptionDialog(
                icon = { Spacer(Modifier.size(0.dp)) },
                title = if (webDavMode) "备份到 WebDAV" else "从 WebDAV 恢复",
                content = {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = "服务器：${backupWebDavConfig.displayHost}",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        YosDialogTextField(
                            value = webDavPath,
                            onValueChange = { webDavPath = it },
                            label = "备份路径",
                            hint = "/flamingo_backup.json"
                        )
                        Text(
                            text = "修改备份 WebDAV 设置",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .padding(top = 10.dp)
                                .clickable {
                                    pendingWebDavAction = webDavMode
                                    webDavBackupMode = null
                                    showBackupWebDavConfig = true
                                }
                        )
                    }
                },
                positiveContent = if (webDavMode) "上传" else "恢复",
                negativeContent = "取消",
                onPositive = {
                    val path = try {
                        normalizeBackupRemotePath(webDavPath)
                    } catch (e: IllegalArgumentException) {
                        Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
                        return@OptionDialog
                    }
                    val effectiveConfig = backupWebDavConfig.copy(remotePath = path)
                    webDavBackupMode = null
                    Toast.makeText(context, if (webDavMode) "正在上传备份…" else "正在读取备份…", Toast.LENGTH_SHORT).show()
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                if (path != backupWebDavConfig.remotePath) {
                                    BackupWebDavStore.saveConfig(context, effectiveConfig, password = null)
                                }
                                val password = BackupWebDavStore.getPassword(context)
                                if (webDavMode) {
                                    FlamingoBackupManager.exportToBackupWebDav(effectiveConfig, password)
                                    "已备份到 WebDAV：$path"
                                } else {
                                    val res = FlamingoBackupManager.restoreFromBackupWebDav(effectiveConfig, password)
                                    "已恢复：歌单 ${res.playlistsMerged}、喜爱 ${res.favoritesAdded}、服务器 ${res.serversAdded}"
                                }
                            }
                        }
                        result.onSuccess { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }.onFailure { err ->
                            Toast.makeText(context, "操作失败：${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onNegative = { webDavBackupMode = null },
                onDismissRequest = { webDavBackupMode = null }
            )
        }

        val onExportLocal: () -> Unit = {
            runCatching {
                exportBackupLauncher.launch("flamingo_backup.json")
            }.onFailure {
                Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            }
        }
        val onImportLocal: () -> Unit = {
            runCatching {
                importBackupLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
            }.onFailure {
                Toast.makeText(context, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
            }
        }
        val backupWebDavDesc = if (backupWebDavConfig.isConfigured) {
            "${backupWebDavConfig.displayHost} · ${backupWebDavConfig.remotePath}"
        } else {
            "未配置 · 独立于音乐来源 WebDAV"
        }
        val onOpenBackupWebDavConfig: () -> Unit = {
            pendingWebDavAction = null
            showBackupWebDavConfig = true
        }
        val onOpenWebDavBackup: (Boolean) -> Unit = { export ->
            if (!backupWebDavConfig.isConfigured) {
                pendingWebDavAction = export
                showBackupWebDavConfig = true
            } else {
                webDavPath = backupWebDavConfig.remotePath
                webDavBackupMode = export
            }
        }

        if (landscape) {
            // 分栏：左栏与右栏都用原版 Title 顶栏样式（大标题随滚动收起、
            // 上滑出现顶栏并在顶栏显示标题），各栏独立滚动；竖线全高
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .weight(LandscapeMenuPaneWeight)
                        .fillMaxHeight()
                ) {
                    Title(
                        title = stringResource(id = R.string.page_settings_title),
                        // 横屏从侧栏进入，顶栏不再放返回键；竖屏保留
                        onBack = null
                    ) {
                        settingsMenuItems(
                            open = { openPane(it) },
                            selectedPage = selectedPage,
                            scan = scan,
                            onExportLocal = onExportLocal,
                            onImportLocal = onImportLocal,
                            backupWebDavDesc = backupWebDavDesc,
                            onOpenBackupWebDavConfig = onOpenBackupWebDavConfig,
                            onOpenWebDavBackup = onOpenWebDavBackup
                        )
                    }
                }
                PaneDivider()
                Box(
                    Modifier
                        .weight(LandscapeContentPaneWeight)
                        .fillMaxHeight()
                    // 右栏不整体 padding（顶栏需全宽，与资料库一致）：
                    // 让位由栏内 DefaultItem 等行组件消费（继承真实让位值）
                ) {
                    val page = activePane
                    if (page == null) {
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                text = stringResource(id = R.string.settings_pane_empty_hint),
                                fontSize = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    } else {
                        // 右栏详情页：列表整体右边距（顶栏背景仍全宽）；同时把组件级
                        // 让位值覆盖为 0——栏内页面的搜索框/播放按钮/菜单按钮等不再
                        // 单独缩进，避免与列表整体让位叠加成双层
                        val detailEndInset = yos.music.player.ui.theme.LocalLandscapeEndInset.current
                        androidx.compose.runtime.CompositionLocalProvider(
                            yos.music.player.ui.theme.LocalSettingsDetailPane provides true,
                            yos.music.player.ui.theme.LocalSettingsDetailEndInset provides detailEndInset,
                            yos.music.player.ui.theme.LocalLandscapeEndInset provides 0.dp,
                            // 右栏返回语义：有上层页面时返回上层（popPane），
                            // 无上层时隐藏返回按钮（null）
                            yos.music.player.ui.theme.LocalSettingsPaneBack provides
                                    (if (paneStack.size > 1) popPane else null)
                        ) {
                        // 与资料库右栏同款方向位移动画：压栈从右滑入、退栈从左滑回
                        AnimatedContent(
                            targetState = page,
                            transitionSpec = {
                                if (panePushing) {
                                    (slideInHorizontally(tween(220)) { it / 3 } + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(tween(220)) { -it / 3 } + fadeOut(tween(160)))
                                } else {
                                    (slideInHorizontally(tween(220)) { -it / 3 } + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(160)))
                                }
                            },
                            label = "settings_pane"
                        ) { page ->
                            when (page) {
                                UI.Settings.LibraryOverview -> LibraryOverview(
                                    navController,
                                    onOpenFolderSongs = {
                                        pushPane(UI.NormalMusic)
                                    }
                                )
                                UI.Settings.RemoteServerManagement -> RemoteServerManagement(
                                    navController,
                                    onOpenFolderPicker = { sid ->
                                        pushPane("${UI.Settings.RemoteFolderPicker}/$sid")
                                    }
                                )
                                UI.Settings.DownloadAndCache -> DownloadAndCache(
                                    navController,
                                    onOpenDownloadsList = {
                                        pushPane(UI.Downloads)
                                    },
                                    onOpenDownloadQueue = {
                                        pushPane(UI.DownloadQueue)
                                    }
                                )
                                UI.Downloads -> yos.music.player.ui.pages.library.DownloadsPage(
                                    navController = navController,
                                    onBack = popPane
                                )
                                UI.DownloadQueue -> yos.music.player.ui.pages.library.DownloadQueuePage(
                                    onBack = popPane
                                )
                                UI.Settings.LyricSetting -> LyricSetting(navController)
                                UI.Settings.UserInterfaceSetting -> UserInterfaceSetting(navController)
                                UI.Settings.NotificationSetting -> NotificationSetting(navController)
                                UI.Settings.ExoplayerSetting -> ExoPlayerSettings(
                                    navController,
                                    onOpenMediaCodec = {
                                        pushPane(UI.Settings.MediaCodec)
                                    }
                                )
                                UI.Settings.LyricGetter -> LyricGetter(navController)
                                UI.Settings.About -> About(navController)
                                // 概览里的文件夹歌曲列表：右栏内打开
                                UI.NormalMusic -> yos.music.player.ui.pages.library.NormalMusic(
                                    navController,
                                    onBack = popPane
                                )
                                // 编解码器选择：右栏内打开
                                UI.Settings.MediaCodec -> yos.music.player.ui.pages.settings.audio.exoPlayer.MediaCodec(
                                    navController,
                                    onBack = popPane
                                )
                                // 远程文件夹选择器：右栏内打开
                                else -> if (page.startsWith("${UI.Settings.RemoteFolderPicker}/")) {
                                    yos.music.player.ui.pages.settings.remote.RemoteFolderPicker(
                                        navController,
                                        page.substringAfterLast('/'),
                                        onBack = popPane
                                    )
                                }
                            }
                        }
                        } // LocalSettingsDetailPane
                    }
                }
            }
        } else {
            Title(title = stringResource(id = R.string.page_settings_title),
                onBack = {
                    navController.safePopBackStack()
                },
                content = {
                    settingsMenuItems(
                        open = { navController.toUI(it) },
                        selectedPage = null,
                        scan = scan,
                        onExportLocal = onExportLocal,
                        onImportLocal = onImportLocal,
                        backupWebDavDesc = backupWebDavDesc,
                        onOpenBackupWebDavConfig = onOpenBackupWebDavConfig,
                        onOpenWebDavBackup = onOpenWebDavBackup
                    )
                })
        }
    }

/**
 * 设置首页的分组列表项，竖屏单列直排；横屏作为分栏左列。
 * 拆分为独立 lazy item，避免首帧一次性组合全部屏幕外分组。
 */
private fun LazyListScope.settingsMenuItems(
    open: (String) -> Unit,
    selectedPage: String?,
    scan: LibraryScanAction,
    onExportLocal: () -> Unit,
    onImportLocal: () -> Unit,
    backupWebDavDesc: String,
    onOpenBackupWebDavConfig: () -> Unit,
    onOpenWebDavBackup: (Boolean) -> Unit
) {
    item("settings_library") {
        ListHeader(stringResource(id = R.string.page_library_title))
        RoundColumn {
            SwitchItem(
                title = stringResource(id = R.string.settings_library_refresh_everytime),
                onClick = {
                    SettingsLibrary.RefreshEveryTime =
                        !SettingsLibrary.RefreshEveryTime
                },
                checkedLambda = { SettingsLibrary.RefreshEveryTime }
            )

            Divider()
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_library_overview),
                selected = selectedPage == UI.Settings.LibraryOverview
            ) {
                open(UI.Settings.LibraryOverview)
            }
        }
    }

    item("settings_library_refresh") {
        GroupSpacerMedium()
        RoundColumn {
            LabelItem(
                enabled = !scan.running,
                title = stringResource(if (scan.running) R.string.tip_scanning else R.string.settings_library_refresh_now),
                superLink = true,
                onClick = scan.run
            )
        }
    }

    item("settings_remote") {
        GroupSpacer()
        ListHeader(stringResource(id = R.string.settings_remote_title))
        RoundColumn {
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_remote_server_management),
                selected = selectedPage == UI.Settings.RemoteServerManagement
            ) {
                open(UI.Settings.RemoteServerManagement)
            }
            Divider()
            SettingsMenuRow(
                title = stringResource(id = R.string.mine_download_cache),
                selected = selectedPage == UI.Settings.DownloadAndCache
            ) {
                open(UI.Settings.DownloadAndCache)
            }
        }
    }

    item("settings_performance") {
        GroupSpacer()
        ListHeader(stringResource(id = R.string.settings_performance))
        RoundColumn {
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_performance_lyric_title),
                selected = selectedPage == UI.Settings.LyricSetting
            ) {
                open(UI.Settings.LyricSetting)
            }
            Divider()
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_performance_ui_title),
                selected = selectedPage == UI.Settings.UserInterfaceSetting
            ) {
                open(UI.Settings.UserInterfaceSetting)
            }
            Divider()
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_performance_notification_title),
                selected = selectedPage == UI.Settings.NotificationSetting
            ) {
                open(UI.Settings.NotificationSetting)
            }
        }
    }

    item("settings_audio") {
        GroupSpacer()
        ListHeader(stringResource(id = R.string.settings_audio))
        RoundColumn {
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_audio_exoplayer),
                selected = selectedPage == UI.Settings.ExoplayerSetting
            ) {
                open(UI.Settings.ExoplayerSetting)
            }
            Divider()
            SwitchItem(
                title = stringResource(id = R.string.settings_audio_fade_in_out),
                onClick = { SettingsLibrary.FadePlay = !SettingsLibrary.FadePlay },
                checkedLambda = { SettingsLibrary.FadePlay }
            )
        }
        ListHint(content = stringResource(id = R.string.settings_audio_fade_in_out_desc))
    }

    item("settings_play") {
        GroupSpacer()
        ListHeader(stringResource(id = R.string.settings_play))
        RoundColumn {
            SwitchItem(
                title = stringResource(id = R.string.settings_play_history),
                onClick = { SettingsLibrary.ListenHistory = !SettingsLibrary.ListenHistory },
                checkedLambda = { SettingsLibrary.ListenHistory }
            )
        }
        ListHint(content = stringResource(id = R.string.settings_play_history_desc))
    }

    item("settings_extend") {
        GroupSpacer()
        ListHeader(stringResource(id = R.string.settings_extend))
        RoundColumn {
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_extend_statusbarlyric),
                selected = selectedPage == UI.Settings.LyricGetter
            ) {
                open(UI.Settings.LyricGetter)
            }
        }
    }

    item("settings_backup") {
        GroupSpacer()
        ListHeader("备份与恢复")
        RoundColumn {
            LabelItem(title = "导出本地备份", desc = "歌单、喜爱、统计与服务器列表（不含密码）", onClick = onExportLocal)
            Divider()
            LabelItem(title = "从本地备份恢复", onClick = onImportLocal)
            Divider()
            LabelItem(title = "备份 WebDAV 设置", desc = backupWebDavDesc, onClick = onOpenBackupWebDavConfig)
            Divider()
            LabelItem(title = "备份到 WebDAV") { onOpenWebDavBackup(true) }
            Divider()
            LabelItem(title = "从 WebDAV 恢复") { onOpenWebDavBackup(false) }
        }
    }

    item("settings_others") {
        GroupSpacer()
        ListHeader(stringResource(id = R.string.settings_others))
        RoundColumn {
            SettingsMenuRow(
                title = stringResource(id = R.string.settings_others_about),
                selected = selectedPage == UI.Settings.About
            ) {
                open(UI.Settings.About)
            }
        }
    }
}


@Composable
private fun SettingsMenuRow(title: String, selected: Boolean, onClick: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    val active = selected
    Row(
        Modifier.fillMaxWidth()
            .then(if (selected) Modifier.background(palette.primary.copy(alpha = 0.11f)) else Modifier)
            .semantics { this.selected = active }
            .clickable(onClick = onClick)
            .heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, fontSize = 16.sp, lineHeight = 22.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) palette.primary else palette.onSurface,
            modifier = Modifier.weight(1f).padding(end = 10.dp))
        if (!selected) SettingsChevron()
    }
}

internal class LibraryScanAction(val running: Boolean, val run: () -> Unit)

@Composable
internal fun rememberLibraryScan(): LibraryScanAction {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    return LibraryScanAction(running) {
        if (!running) {
            running = true
            val toast = Toast.makeText(context, R.string.tip_scanning, Toast.LENGTH_SHORT)
            toast.show()
            scope.launch {
                try {
                    val scanned = try {
                        MusicLibrary.scanMedia(context)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        android.util.Log.e("Flamingo", "Library refresh failed", failure)
                        null
                    }
                    val count = MediaController.mainMusicList.size
                    val message = when {
                        scanned == null -> context.getString(R.string.mine_scan_failed)
                        count == 0 -> context.getString(R.string.tip_no_song)
                        else -> context.getString(R.string.tip_scan_finished, count)
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                } finally {
                    toast.cancel()
                    running = false
                }
            }
        }
    }
}

fun safeStartActivity(context: Context, intent: Intent, options: Bundle?) {
    val launched = if (intent.resolveActivity(context.packageManager) != null) {
        runCatching { ContextCompat.startActivity(context, intent, options) }.isSuccess
    } else false
    if (!launched) {
        Toast.makeText(
            context,
            context.getString(R.string.tip_intent_resolve_failed),
            Toast.LENGTH_SHORT
        ).show()
    }
}

fun startWeb(url: String, context: Context) {
    try {
        val uri: Uri =
            Uri.parse(url)
        val intent = Intent(Intent.ACTION_VIEW, uri)
        safeStartActivity(context, intent, null)
    } catch (_: Exception) {
    }
}
