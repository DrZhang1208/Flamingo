package yos.music.player.ui.pages.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.github.promeg.pinyinhelper.Pinyin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.download.DownloadRecord
import yos.music.player.data.download.DownloadStatus
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.defaultArtists
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.albums.NormalButton
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.LibrarySortDialog
import yos.music.player.ui.widgets.basic.SearchTextField
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.TitleBarIcon
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController

enum class DownloadsTab {
    DOWNLOADED,
    ACTIVE
}

internal fun resolveInitialDownloadsTab(
    requestedTab: DownloadsTab?,
    pendingTaskCount: Int,
    completedCount: Int
): DownloadsTab = when {
    requestedTab != null -> requestedTab
    pendingTaskCount > 0 && completedCount == 0 -> DownloadsTab.ACTIVE
    else -> DownloadsTab.DOWNLOADED
}

private val DownloadsSegmentContainerShape = YosRoundedCornerShape(12.dp)
private val DownloadsSegmentPillShape = YosRoundedCornerShape(9.5.dp)
private val QueueCoverShape = YosRoundedCornerShape(6.dp)
private val DownloadsActionAccent = Color(0xFF10B981)
private val DownloadsDangerColor = Color(0xFFE53935)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsPage(
    navController: NavController,
    initialTab: DownloadsTab? = null,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isFlamingoInDarkMode()
    val summary by OfflineDownloadManager.summary.collectAsState()
    val pendingCount = summary.activeCount + summary.pausedCount + summary.failedCount

    var selectedTab by rememberSaveable {
        mutableStateOf(
            resolveInitialDownloadsTab(
                requestedTab = initialTab,
                pendingTaskCount = pendingCount,
                completedCount = summary.completedCount
            )
        )
    }

    val offlineItems by OfflineDownloadManager.offlineMediaItems.collectAsState()
    val searchText = remember("DownloadsPage_searchText") { mutableStateOf("") }
    val useSearch = remember { derivedStateOf { searchText.value.isNotEmpty() } }
    val sortValue = SettingsLibrary.DownloadsSongSort
    val sortDescending = SettingsLibrary.DownloadsSongDescending

    val showSortDialog = remember { mutableStateOf(false) }
    val sortAnchor = remember { mutableStateOf(Rect.Zero) }
    val sortMenuController = rememberFloatingPopupMenuController()

    val sortedDownloadedList = remember { mutableStateOf(offlineItems) }
    LaunchedEffect(selectedTab, offlineItems, searchText.value, sortValue, sortDescending) {
        if (selectedTab != DownloadsTab.DOWNLOADED) return@LaunchedEffect
        val result = withContext(Dispatchers.Default) {
            val filtered = if (useSearch.value) {
                val query = searchText.value
                offlineItems.filter { song ->
                    (song.title ?: defaultTitle).contains(query, ignoreCase = true) ||
                        (song.artistsList ?: defaultArtists).any { it.contains(query, ignoreCase = true) }
                }
            } else {
                offlineItems
            }
            sortDownloadedItems(filtered, sortValue, sortDescending)
        }
        sortedDownloadedList.value = result
    }

    val pendingTasks = if (selectedTab == DownloadsTab.ACTIVE) {
        OfflineDownloadManager.pendingTasks.collectAsState().value
    } else {
        emptyList()
    }
    val onToggleTask = remember(context) {
        { task: DownloadRecord ->
            Vibrator.click(context)
            when (task.status) {
                DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED ->
                    OfflineDownloadManager.pause(task.uri)
                DownloadStatus.PAUSED ->
                    OfflineDownloadManager.resume(task.uri)
                DownloadStatus.FAILED ->
                    OfflineDownloadManager.retry(task.uri)
                DownloadStatus.COMPLETED -> Unit
            }
        }
    }
    val onCancelTask = remember(context) {
        { task: DownloadRecord ->
            Vibrator.click(context)
            OfflineDownloadManager.cancel(task.uri)
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (showSortDialog.value && selectedTab == DownloadsTab.DOWNLOADED) {
            val sortOptions = remember {
                listOf(
                    SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal to "下载时间",
                    SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal to "标题",
                    SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal to "专辑",
                    SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal to "艺术家",
                    SettingsLibrary.SongSortEnum.MODIFIED_DATE.ordinal to "修改日期",
                    SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal to "添加时间",
                    SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal to "播放次数"
                )
            }
            LibrarySortDialog(
                options = sortOptions.map { it.second },
                selected = sortOptions.indexOfFirst { it.first == sortValue },
                descending = sortDescending,
                anchorBounds = sortAnchor.value,
                controller = sortMenuController,
                onSelect = { index, descending ->
                    SettingsLibrary.DownloadsSongSort = sortOptions[index].first
                    SettingsLibrary.DownloadsSongDescending = descending
                },
                onDismiss = { showSortDialog.value = false }
            )
        }

        Title(
            title = stringResource(id = R.string.page_library_downloads),
            onBack = onBack,
            rightBarIcon = {
                if (selectedTab == DownloadsTab.DOWNLOADED && offlineItems.isNotEmpty()) {
                    TitleBarIcon(
                        modifier = Modifier.floatingPopupMenuTrigger(
                            controller = sortMenuController,
                            isOpen = { showSortDialog.value },
                            onAnchorBounds = { sortAnchor.value = it },
                            onOpen = { showSortDialog.value = true },
                            useInitialPass = true
                        ),
                        icon = Icons.AutoMirrored.Rounded.Sort,
                        onBack = { showSortDialog.value = true }
                    )
                    Spacer(Modifier.width(8.dp))
                }
                TitleBarIcon(
                    icon = Icons.Rounded.CloudDownload,
                    onBack = { navController.toUI(UI.Settings.DownloadAndCache) }
                )
            }
        ) {
            item("downloads_tab_bar") {
                DownloadsSegmentedBar(
                    selectedTab = selectedTab,
                    downloadedCount = summary.completedCount,
                    pendingCount = pendingCount,
                    isDark = isDark,
                    onSelect = { tab ->
                        if (selectedTab != tab) {
                            Vibrator.click(context)
                            selectedTab = tab
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(top = 6.dp, bottom = 10.dp)
                        .padding(end = LocalLandscapeEndInset.current)
                )
            }

            if (selectedTab == DownloadsTab.DOWNLOADED) {
                downloadedTabContent(
                    navController = navController,
                    items = sortedDownloadedList.value,
                    hasAnyOffline = offlineItems.isNotEmpty(),
                    pendingCount = pendingCount,
                    searchText = searchText.value,
                    onSearchChange = { searchText.value = it },
                    onSwitchToActive = { selectedTab = DownloadsTab.ACTIVE },
                    onPlay = { music, all ->
                        scope.launch(Dispatchers.IO) {
                            MediaController.prepare(music, all)
                        }
                    },
                    onShuffle = { all ->
                        scope.launch(Dispatchers.IO) {
                            MediaController.prepare(all.random(), all, shuffleModeEnabled = true)
                        }
                    }
                )
            } else {
                activeQueueTabContent(
                    tasks = pendingTasks,
                    hasActiveTasks = summary.activeCount > 0,
                    failedCount = summary.failedCount,
                    isDark = isDark,
                    onPauseAll = {
                        Vibrator.click(context)
                        OfflineDownloadManager.pauseAll()
                    },
                    onResumeAll = {
                        Vibrator.click(context)
                        OfflineDownloadManager.resumeAll()
                    },
                    onRetryAllFailed = {
                        Vibrator.click(context)
                        OfflineDownloadManager.retryAllFailed()
                    },
                    onCancelAll = {
                        Vibrator.click(context)
                        OfflineDownloadManager.cancelAllActive()
                    },
                    onToggleTask = onToggleTask,
                    onCancelTask = onCancelTask
                )
            }
        }
    }
}

private fun LazyListScope.downloadedTabContent(
    navController: NavController,
    items: List<YosMediaItem>,
    hasAnyOffline: Boolean,
    pendingCount: Int,
    searchText: String,
    onSearchChange: (String) -> Unit,
    onSwitchToActive: () -> Unit,
    onPlay: (YosMediaItem, List<YosMediaItem>) -> Unit,
    onShuffle: (List<YosMediaItem>) -> Unit
) {
    if (!hasAnyOffline) {
        item("downloads_empty") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_library_link_icon_downloads),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                    modifier = Modifier.size(56.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "暂无已下载的离线歌曲",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                if (pendingCount > 0) {
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(DownloadsActionAccent.copy(alpha = 0.14f))
                            .clickable(onClick = onSwitchToActive)
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "查看正在下载 ($pendingCount)",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DownloadsActionAccent
                        )
                    }
                }
            }
        }
        return
    }

    item("downloads_search") {
        val keyboardController = LocalSoftwareKeyboardController.current
        SearchTextField(
            text = searchText,
            placeholder = stringResource(id = R.string.page_library_search_songs),
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(top = 2.dp)
                .padding(end = LocalLandscapeEndInset.current),
            onSearch = {
                if (searchText.isNotEmpty()) keyboardController?.hide()
            }
        )
    }

    item("downloads_options") {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 14.dp)
                .padding(end = LocalLandscapeEndInset.current)
        ) {
            NormalButton(
                icon = painterResource(id = R.drawable.button_icon_play),
                label = stringResource(id = R.string.normal_button_play),
                modifier = Modifier.weight(1f)
            ) {
                if (items.isNotEmpty()) onPlay(items.first(), items)
            }
            Spacer(modifier = Modifier.width(15.dp))
            NormalButton(
                icon = painterResource(id = R.drawable.button_icon_shuffle),
                label = stringResource(id = R.string.normal_button_shuffle),
                modifier = Modifier.weight(1f)
            ) {
                if (items.isNotEmpty()) onShuffle(items)
            }
        }
    }

    itemsIndexed(
        items = items,
        key = { _, music -> music.uri?.toString() ?: music.mediaId ?: "dl" }
    ) { index, music ->
        MusicList(
            music = music,
            navController = navController,
            showRemoveFromPlaylist = false,
            isDownloaded = true
        ) {
            onPlay(music, items)
        }
        if (index < items.size - 1) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 88.dp)
                    .alpha(0.15f)
                    .height(0.5.dp)
                    .background(Color.Black withNight Color.White)
            )
        }
    }
}

private fun LazyListScope.activeQueueTabContent(
    tasks: List<DownloadRecord>,
    hasActiveTasks: Boolean,
    failedCount: Int,
    isDark: Boolean,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRetryAllFailed: () -> Unit,
    onCancelAll: () -> Unit,
    onToggleTask: (DownloadRecord) -> Unit,
    onCancelTask: (DownloadRecord) -> Unit
) {
    if (tasks.isEmpty()) {
        item("downloads_queue_empty") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.Downloading,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "当前没有正在下载的任务",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        }
        return
    }

    item("downloads_queue_actions") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 22.dp,
                    end = 22.dp + LocalLandscapeEndInset.current,
                    top = 6.dp,
                    bottom = 6.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "共 ${tasks.size} 项任务",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f),
                modifier = Modifier.weight(1f)
            )
            QueueControlChip(
                label = if (hasActiveTasks) "全部暂停" else "全部继续",
                tint = MaterialTheme.colorScheme.primary,
                isDark = isDark,
                onClick = if (hasActiveTasks) onPauseAll else onResumeAll
            )
            if (failedCount > 0) {
                QueueControlChip(
                    label = "重试失败",
                    tint = DownloadsActionAccent,
                    isDark = isDark,
                    onClick = onRetryAllFailed
                )
            }
            QueueControlChip(
                label = "清空队列",
                tint = DownloadsDangerColor,
                isDark = isDark,
                onClick = onCancelAll
            )
        }
    }

    item("downloads_queue_top_spacer") {
        Spacer(Modifier.height(4.dp))
    }

    itemsIndexed(
        items = tasks,
        key = { _, task -> task.uri },
        contentType = { _, _ -> "download_queue_row" }
    ) { index, task ->
        DownloadQueueRow(
            record = task,
            showTopDivider = index > 0,
            isDark = isDark,
            onToggleTask = onToggleTask,
            onCancelTask = onCancelTask
        )
    }
}

@Composable
private fun DownloadsSegmentedBar(
    selectedTab: DownloadsTab,
    downloadedCount: Int,
    pendingCount: Int,
    isDark: Boolean,
    onSelect: (DownloadsTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val trackColor = (Color.Black withNight Color.White).copy(alpha = if (isDark) 0.14f else 0.06f)
    val selectedBg = if (isDark) Color(0xFF2C2C2E) else Color.White
    val activeText = MaterialTheme.colorScheme.onSurface
    val inactiveText = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f)

    Row(
        modifier = modifier
            .height(40.dp)
            .clip(DownloadsSegmentContainerShape)
            .background(trackColor)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        val tabs = listOf(
            DownloadsTab.DOWNLOADED to if (downloadedCount > 0) "已下载 ($downloadedCount)" else "已下载",
            DownloadsTab.ACTIVE to if (pendingCount > 0) "下载中 ($pendingCount)" else "下载中"
        )
        tabs.forEach { (tab, label) ->
            val selected = selectedTab == tab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(DownloadsSegmentPillShape)
                    .background(if (selected) selectedBg else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelect(tab) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) activeText else inactiveText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QueueControlChip(
    label: String,
    tint: Color,
    isDark: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(tint.copy(alpha = if (isDark) 0.18f else 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = tint
        )
    }
}

@Composable
private fun DownloadQueueRow(
    record: DownloadRecord,
    showTopDivider: Boolean,
    isDark: Boolean,
    onToggleTask: (DownloadRecord) -> Unit,
    onCancelTask: (DownloadRecord) -> Unit
) {
    val context = LocalContext.current
    val coverRequest = remember(context, record.coverThumbUri) {
        val coverUri = record.coverThumbUri?.takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it) }
        val cacheKey = "${coverUri}_${ImageQuality.LOW.name}"
        ImageRequest.Builder(context)
            .data(coverUri)
            .error(R.drawable.placeholder_music_default_artwork)
            .placeholder(R.drawable.placeholder_music_default_artwork)
            .fallback(R.drawable.placeholder_music_default_artwork)
            .placeholderMemoryCacheKey(cacheKey)
            .memoryCacheKey(cacheKey)
            .allowHardware(true)
            .crossfade(false)
            .size(128)
            .precision(Precision.INEXACT)
            .build()
    }
    val statusText = when (record.status) {
        DownloadStatus.QUEUED -> "等待下载…"
        DownloadStatus.DOWNLOADING -> {
            val pct = (record.progressFraction * 100f).toInt().coerceIn(0, 100)
            if (record.totalBytes > 0L) {
                "$pct% · ${formatStorageSize(record.downloadedBytes)} / ${formatStorageSize(record.totalBytes)}"
            } else {
                "正在下载…"
            }
        }
        DownloadStatus.PAUSED -> record.errorMessage ?: "已暂停"
        DownloadStatus.FAILED -> record.errorMessage ?: "下载失败"
        DownloadStatus.COMPLETED -> "已完成"
    }
    val statusColor = when (record.status) {
        DownloadStatus.FAILED -> DownloadsDangerColor
        DownloadStatus.DOWNLOADING -> DownloadsActionAccent
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.52f)
    }
    val toggleIcon = when (record.status) {
        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> Icons.Rounded.Pause
        DownloadStatus.PAUSED -> Icons.Rounded.PlayArrow
        DownloadStatus.FAILED -> Icons.Rounded.Refresh
        DownloadStatus.COMPLETED -> Icons.Rounded.DownloadDone
    }
    val trackBg = (Color.Black withNight Color.White).copy(alpha = if (isDark) 0.14f else 0.08f)
    val buttonBg = (Color.Black withNight Color.White).copy(alpha = if (isDark) 0.10f else 0.06f)

    Column(modifier = Modifier.fillMaxWidth()) {
        if (showTopDivider) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 82.dp, end = 22.dp + LocalLandscapeEndInset.current)
                    .alpha(0.14f)
                    .height(0.5.dp)
                    .background(Color.Black withNight Color.White)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 22.dp,
                    end = 22.dp + LocalLandscapeEndInset.current,
                    top = 11.dp,
                    bottom = 11.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = coverRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(QueueCoverShape)
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = record.title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val subtitle = buildString {
                    if (!record.artists.isNullOrBlank()) {
                        append(record.artists)
                        append(" · ")
                    }
                    append(statusText)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = statusColor
                )
                if (record.status == DownloadStatus.DOWNLOADING || record.status == DownloadStatus.QUEUED) {
                    val frac = record.progressFraction.coerceIn(0f, 1f)
                    Spacer(Modifier.height(6.dp))
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .drawBehind {
                                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                                drawRoundRect(color = trackBg, cornerRadius = radius)
                                if (frac > 0f) {
                                    drawRoundRect(
                                        color = DownloadsActionAccent,
                                        size = Size(size.width * frac, size.height),
                                        cornerRadius = radius
                                    )
                                }
                            }
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(buttonBg)
                    .clickable { onToggleTask(record) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = toggleIcon,
                    contentDescription = null,
                    tint = if (record.status == DownloadStatus.FAILED) DownloadsDangerColor else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(17.dp)
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(buttonBg)
                    .clickable { onCancelTask(record) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

private fun sortDownloadedItems(
    items: List<YosMediaItem>,
    sortValue: Int,
    descending: Boolean
): List<YosMediaItem> {
    if (sortValue == SettingsLibrary.SongSortEnum.ORIGINAL_ORDER.ordinal) {
        return if (descending) items.reversed() else items
    }
    val keyed = items.map { song ->
        val key = when (sortValue) {
            SettingsLibrary.SongSortEnum.MUSIC_TITLE.ordinal ->
                Pinyin.toPinyin((song.title ?: defaultTitle).firstOrNull() ?: ' ')
            SettingsLibrary.SongSortEnum.MUSIC_DURATION.ordinal -> song.duration.toString().padStart(12, '0')
            SettingsLibrary.SongSortEnum.ARTIST_NAME.ordinal ->
                Pinyin.toPinyin((song.artistsList ?: defaultArtists).firstOrNull()?.firstOrNull() ?: ' ')
            SettingsLibrary.SongSortEnum.MODIFIED_DATE.ordinal ->
                (song.modifiedDate ?: 0L).toString().padStart(16, '0')
            SettingsLibrary.SongSortEnum.MUSIC_ADD_DATE.ordinal ->
                (song.addDate ?: 0L).toString().padStart(16, '0')
            SettingsLibrary.SongSortEnum.MUSIC_ALBUM.ordinal ->
                Pinyin.toPinyin(song.album?.firstOrNull() ?: ' ')
            SettingsLibrary.SongSortEnum.PLAY_COUNT.ordinal ->
                MusicLibrary.getPlayCount(song.uri).toString().padStart(10, '0')
            else ->
                Pinyin.toPinyin((song.title ?: defaultTitle).firstOrNull() ?: ' ')
        }
        song to key
    }
    val sorted = keyed.sortedBy { it.second }.map { it.first }
    return if (descending) sorted.reversed() else sorted
}
