@file:Suppress("DEPRECATION")

package yos.music.player.ui.pages

import android.annotation.SuppressLint
import android.content.Context
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Timer
import yos.music.player.ui.widgets.basic.UnboundedRippleIndication
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.ui.widgets.LocalPlaybackFrameSampler
import yos.music.player.ui.widgets.PlaybackFrameSampler
import yos.music.player.ui.widgets.PlaybackFrameSample
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.PlaybackAudioOutput
import yos.music.player.code.VolumeChangeReceiver
import yos.music.player.code.YosPlaybackService
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.code.utils.player.playbackBufferKey
import yos.music.player.data.download.OfflineDownloadManager
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary.toMediaItem
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.NowPlayingPage.Lyric
import yos.music.player.ui.pages.NowPlayingPage.PlayingList
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.COMPACT_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.LyricSeekPreviewState
import yos.music.player.ui.widgets.PlaybackOutputButton
import yos.music.player.ui.widgets.PlaybackSeekTrack
import yos.music.player.ui.widgets.PlaybackTransportIcon
import yos.music.player.ui.widgets.PlaybackVolumeTrack
import yos.music.player.ui.widgets.PlayerArtworkBridge
import yos.music.player.ui.widgets.PlayerProgressState
import yos.music.player.ui.widgets.VolumeSliderState
import yos.music.player.ui.widgets.audio.MusicQualityIndicator
import yos.music.player.ui.widgets.basic.ImageQuality
import androidx.compose.ui.geometry.Rect
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.PopupTriggerScrollDelayMs
import yos.music.player.ui.widgets.basic.floatingPopupMenuTrigger
import yos.music.player.ui.widgets.basic.rememberFloatingPopupMenuController
import yos.music.liquidglass.LocalLiquidGlassBackdrop
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.effects.ShadowType
import yos.music.player.ui.widgets.effects.dropShadow
import yos.music.player.ui.widgets.effects.horizontalEdgeFade
import yos.music.player.ui.widgets.effects.overlayEffect

private enum class NowPlayingMenuPage { More, PlaylistPicker, CreatePlaylist, Detail, SleepTimer }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionButtonsRow(
    navController: NavController? = null, closeSheet: () -> Unit = {},
    modifier: Modifier = Modifier, favoriteModifier: Modifier = Modifier, menuModifier: Modifier = Modifier,
    musicPlayingLambda: () -> YosMediaItem?
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val dp = 28.dp
        val context = LocalContext.current

        Box(
            modifier = favoriteModifier
                .overlayEffect()
                .clickable(
                    onClick = {
                        val musicPlaying = musicPlayingLambda()
                        if (musicPlaying != null) {
                            Vibrator.click(context)
                            if (musicPlaying.let { FavPlayListLibrary.isFavorite(it) }) {
                                FavPlayListLibrary.removeMusic(musicPlaying)
                            } else {
                                FavPlayListLibrary.addMusic(musicPlaying)
                            }
                        }
                    },
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                )
                .size(dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = musicPlayingLambda()?.let { FavPlayListLibrary.isFavorite(it) }
                    ?: false,
                transitionSpec = {
                    fadeIn() togetherWith fadeOut()
                }) {
                if (it) {
                    Icon(
                        painterResource(id = R.drawable.ic_nowplaying_favorited),
                        contentDescription = null,
                        modifier = Modifier
                            .size(dp)
                    )
                } else {
                    Icon(
                        painterResource(id = R.drawable.ic_nowplaying_favorite),
                        contentDescription = null,
                        modifier = Modifier.size(dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        // 三点菜单（FlClash 风格浮动液态玻璃菜单）
        var showMoreMenu = remember { mutableStateOf(false) }
        var activeDialogPage = remember { mutableStateOf<NowPlayingMenuPage?>(null) }
        // 跨页保留：新建歌单输入内容
        val newPlaylistName = remember { mutableStateOf("") }
        var showArtistPicker = remember { mutableStateOf(false) }
        var showSleepTimerWarning = remember { mutableStateOf(false) }
        val dialogOpenCount = remember { mutableIntStateOf(0) }
        val menuAnchor = remember { mutableStateOf(Rect.Zero) }
        val menuController = rememberFloatingPopupMenuController()

        val menuOpen = showMoreMenu.value

        Box(
            modifier = menuModifier
                .floatingPopupMenuTrigger(
                    controller = menuController,
                    isOpen = { showMoreMenu.value },
                    onAnchorBounds = { menuAnchor.value = it },
                    onOpen = { showMoreMenu.value = true },
                    holdDelayMs = PopupTriggerScrollDelayMs
                )
                .overlayEffect()
                .graphicsLayer {
                    rotationZ = 90f
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .size(dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = menuOpen,
                transitionSpec = {
                    fadeIn() togetherWith fadeOut()
                }) {
                if (it) {
                    Icon(
                        painterResource(id = R.drawable.ic_nowplaying_more_fill),
                        contentDescription = null,
                        modifier = Modifier.size(dp)
                    )
                } else {
                    Icon(
                        painterResource(id = R.drawable.ic_nowplaying_more),
                        contentDescription = null,
                        modifier = Modifier.size(dp)
                    )
                }
            }
        }

        // 浮动菜单弹出
        val music = musicPlayingLambda()
        if (music != null && showMoreMenu.value) {
            val downloadRecords by OfflineDownloadManager.records.collectAsState()
            val isFav = FavPlayListLibrary.isFavorite(music)
            val sleepLabel = if (yos.music.player.code.SleepTimerManager.isActive.value) {
                if (yos.music.player.code.SleepTimerManager.isExtendToSongEnd.value &&
                    yos.music.player.code.SleepTimerManager.remainingSeconds.intValue == 0
                ) {
                    "定时关闭 (播完退出)"
                } else {
                    "定时关闭 (${yos.music.player.code.SleepTimerManager.getFormattedRemainingTime()})"
                }
            } else {
                "定时关闭"
            }
            val menuItems = buildList {
                add(
                    FloatingMenuItem(
                        label = "添加到歌单",
                        icon = Icons.Filled.Add,
                        onClick = {
                            activeDialogPage.value = NowPlayingMenuPage.PlaylistPicker
                            dialogOpenCount.intValue++
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = "下一首播放",
                        icon = Icons.AutoMirrored.Filled.PlaylistPlay,
                        onClick = {
                            val currentMusic = MediaController.musicPlaying.value ?: return@FloatingMenuItem
                            val list = MediaController.playingMusicList.value?.toMutableList() ?: return@FloatingMenuItem
                            val currentIdx = list.indexOfFirst { it.uri == currentMusic.uri }
                            if (currentIdx >= 0) {
                                list.add(currentIdx + 1, music)
                                MediaController.playingMusicList.value = list
                                MediaController.mediaControl?.addMediaItem(currentIdx + 1, music.toMediaItem())
                                Toast.makeText(context, "已添加到下一首播放", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = if (isFav) "从喜爱移除" else "添加到喜爱",
                        icon = if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        onClick = {
                            if (FavPlayListLibrary.isFavorite(music)) FavPlayListLibrary.removeMusic(music)
                            else FavPlayListLibrary.addMusic(music)
                        }
                    )
                )
                yos.music.player.ui.widgets.basic.buildSongDownloadMenuItem(
                    music = music,
                    record = downloadRecords[music.uri?.toString()],
                    context = context
                )?.let { add(it) }
                add(
                    FloatingMenuItem(
                        label = sleepLabel,
                        icon = if (yos.music.player.code.SleepTimerManager.isActive.value) Icons.Filled.Timer else Icons.Outlined.Timer,
                        isSelected = yos.music.player.code.SleepTimerManager.isActive.value,
                        dividerBefore = true,
                        onClick = {
                            activeDialogPage.value = NowPlayingMenuPage.SleepTimer
                            dialogOpenCount.intValue++
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = "歌曲信息",
                        icon = Icons.Outlined.Info,
                        dividerBefore = true,
                        onClick = {
                            activeDialogPage.value = NowPlayingMenuPage.Detail
                            dialogOpenCount.intValue++
                        }
                    )
                )
                add(
                    FloatingMenuItem(
                        label = "编辑信息",
                        icon = Icons.Outlined.Edit,
                        onClick = {
                            closeSheet()
                            yos.music.player.ui.widgets.basic.SongMetadataEditorHost.open(music, navController)
                        }
                    )
                )
            }

            FloatingPopupMenu(
                anchorBounds = menuAnchor.value,
                items = menuItems,
                onDismissRequest = { showMoreMenu.value = false },
                backdrop = LocalLiquidGlassBackdrop.current,
                forceDark = true,
                controller = menuController,
                header = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ShadowImageWithCache(
                            dataLambda = { music.thumb },
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                            cornerRadius = 6.dp,
                            shadowAlpha = 0f,
                            imageQuality = ImageQuality.LOW
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = music.title ?: defaultTitle,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${music.artistsName ?: defaultArtistsName}${music.album?.let { " · $it" } ?: ""}",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alpha(0.60f)
                            )
                        }
                    }
                }
            )
        }

        // 二级浮动对话框（添加到歌单 / 新建歌单 / 定时关闭 / 歌曲信息）
        val targetDialogPage = activeDialogPage.value
        if (music != null && targetDialogPage != null) {
            key(dialogOpenCount.intValue) {
                val sleepMinutes = remember { mutableFloatStateOf(15f) }
                val sleepExtendToSongEnd = remember {
                    mutableStateOf(
                        if (yos.music.player.code.SleepTimerManager.isActive.value) yos.music.player.code.SleepTimerManager.isExtendToSongEnd.value
                        else SettingsLibrary.SleepTimerExtendToSongEnd
                    )
                }
                OptionDialog(
                    pages = listOf(
                        yos.music.player.ui.widgets.basic.playlistPickerDialogPage(
                            key = NowPlayingMenuPage.PlaylistPicker,
                            music = music,
                            context = context,
                            newPlaylistName = newPlaylistName,
                            onCreateClick = { activeDialogPage.value = NowPlayingMenuPage.CreatePlaylist }
                        ),
                        yos.music.player.ui.widgets.basic.createPlaylistDialogPage(
                            NowPlayingMenuPage.CreatePlaylist,
                            music,
                            context,
                            newPlaylistName
                        ) { activeDialogPage.value = NowPlayingMenuPage.PlaylistPicker },
                        yos.music.player.ui.widgets.basic.songDetailDialogPage(NowPlayingMenuPage.Detail, music),
                        yos.music.player.ui.pages.sleepTimerDialogPage(
                            key = NowPlayingMenuPage.SleepTimer,
                            context = context,
                            currentSongUri = music.uri?.toString(),
                            minutes = sleepMinutes,
                            extendToSongEnd = sleepExtendToSongEnd
                        )
                    ),
                    currentPage = targetDialogPage,
                    onDismissRequest = { activeDialogPage.value = null }
                )
            }
        }

        if (showSleepTimerWarning.value && yos.music.player.code.SleepTimerManager.isActive.value) {
            SleepTimerWarningDialog(
                onDismiss = { showSleepTimerWarning.value = false },
                onContinue = {
                    // 继续倒计时,重置警告状态
                    yos.music.player.code.SleepTimerManager.shouldShowWarning.value = false
                    showSleepTimerWarning.value = false
                },
                onCancel = {
                    // 取消定时
                    showSleepTimerWarning.value = false
                }
            )
        }

        if (showArtistPicker.value && music != null && navController != null) {
            val artists = music.artistsList ?: emptyList()
            OptionDialog(
                icon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ShadowImageWithCache(
                            dataLambda = { music.thumb }, contentDescription = null,
                            modifier = Modifier.size(52.dp), cornerRadius = 6.dp,
                            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
                        )
                    }
                },
                title = music.title ?: defaultTitle,
                subTitle = music.artistsName ?: defaultArtistsName,
                horizontalTitle = true,
                content = { dismiss ->
                    Column(
                        Modifier.clip(YosRoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.onSecondary)
                    ) {
                        artists.forEachIndexed { index, artist ->
                            if (index > 0) Spacer(Modifier.fillMaxWidth().alpha(0.08f).height(0.5.dp).background(Color.Black withNight Color.White))
                            Row(
                                Modifier.fillMaxWidth().height(48.dp).clickable {
                                    dismiss.after {
                                        yos.music.player.data.objects.LibraryObject.setTargetArtistName(artist)
                                        navController.toUI(UI.ArtistInfo)
                                    }
                                }.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(artist, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                },
                onDismissRequest = { showArtistPicker.value = false }
            )
        }
    }
}

@Composable
internal fun PlayingBar(
    modifier: Modifier,
    artwork: Painter,
    artworkBridge: PlayerArtworkBridge,
    compactWindow: Boolean = false,
    titleModifier: Modifier, artistModifier: Modifier,
    favoriteModifier: Modifier, menuModifier: Modifier, actionsModifier: Modifier,
    musicPlayingLambda: () -> YosMediaItem?,
    onAlbumClick: () -> Unit
) = YosWrapper {

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = if (compactWindow) 12.dp else rememberAdaptive(28))
            .padding(top = if (compactWindow) 8.dp else 22.dp)
            .height(if (compactWindow) 52.dp else 70.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        run {
            val smallShape = YosRoundedCornerShape(8)
            Box(
                modifier = modifier.size(if (compactWindow) 48.dp else 69.dp)
                      .dropShadow(
                          shape = smallShape,
                          shadowAlpha = 0f,
                          shadowType = ShadowType.Small
                      )
                    .clip(smallShape)
                    .clickable(MutableInteractionSource(), null) { onAlbumClick() }
            ) {
                Image(
                    painter = artwork,
                    contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                        .onGloballyPositioned { artworkBridge.record(COMPACT_ARTWORK_ENDPOINT, it) }
                        .graphicsLayer { alpha = 0f }
                )
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = if (compactWindow) 8.dp else 12.dp, end = if (compactWindow) 8.dp else 15.dp)
        ) {
            Text(
                text = musicPlayingLambda()?.title ?: defaultTitle,
                fontSize = 16.5.sp,
                maxLines = 1,
                modifier = titleModifier.basicMarquee(iterations = Int.MAX_VALUE),
                fontWeight = FontWeight.Bold,
                lineHeight = 16.5.sp
            )
            Text(
                text = musicPlayingLambda()?.artistsName
                    ?: defaultArtistsName,
                fontSize = 15.sp,
                modifier = artistModifier
                    .overlayEffect()
                    .basicMarquee(iterations = Int.MAX_VALUE),
                maxLines = 1,
                color = Color.White.copy(alpha = 0.35f),
                fontWeight = FontWeight.SemiBold
            )
        }

        YosWrapper {
            ActionButtonsRow(modifier = actionsModifier, favoriteModifier = favoriteModifier,
                menuModifier = menuModifier, musicPlayingLambda = musicPlayingLambda)
        }
    }

}

@SuppressLint("UnusedBoxWithConstraintsScope")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerControl(
    progress: PlayerProgressState,
    audioOutput: PlaybackAudioOutput,
    onOutputDeviceClick: () -> Unit,
    compactWindow: Boolean = false,
    showBottomActions: Boolean = true,
    interactionEnabled: Boolean = true,
    seekPreviewState: LyricSeekPreviewState,
    cancelAreaContains: (Offset) -> Boolean,
    onSeekGestureChange: (Boolean, Boolean) -> Unit,
    renderActive: Boolean,
    isPlayingLambda: () -> Boolean,
    isPlayingOnChanged: (Boolean) -> Unit,
    onPrevious: () -> Unit,
    previousEnabled: Boolean = true,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onLyrics: () -> Unit,
    onPlaylist: () -> Unit,
    nowPage: () -> String,
    onSlider: () -> Unit,
    modifier: Modifier,
    /** 附加到进度条上的修饰符（外部据此测量进度条位置，用于悬浮工具行定位） */
    seekTrackModifier: Modifier = Modifier
) {
    val trackKey = musicPlaying.value?.uri?.toString()
    val samples = LocalPlaybackFrameSampler.current ?: remember(trackKey) { PlaybackFrameSampler() }
    val completedUris = OfflineDownloadManager.completedUris.collectAsState()
    val bufferKey = remember(trackKey, completedUris) {
        derivedStateOf(structuralEqualityPolicy()) { playbackBufferKey(trackKey, completedUris.value) }
    }.value
    val context = LocalContext.current
    val playedTime = remember(progress) { mutableStateOf(formatTime(progress.positionMs.toLong() / 1000L)) }
    val remainingTime = remember(progress) {
        mutableStateOf("-${formatTime(((progress.durationMs - progress.positionMs.toLong()) / 1000L).coerceAtLeast(0L))}")
    }
    DisposableEffect(seekPreviewState) {
        onDispose { seekPreviewState.update(null) }
    }
    LaunchedEffect(renderActive) {
        if (!renderActive) seekPreviewState.update(null)
    }

    YosWrapper {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = rememberAdaptive(25))
                .padding(bottom = if (!showBottomActions) 0.dp else if (compactWindow) 4.dp else 10.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                YosWrapper {
                // 启动作用
                YosWrapper {
                    val lifecycleOwner = LocalLifecycleOwner.current
                    LaunchedEffect(lifecycleOwner, renderActive, samples, bufferKey, progress) {
                        if (!renderActive) return@LaunchedEffect
                        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                            progress.restartFrames()
                            // Cache locks can be held by a download or eviction. Never wait
                            // for them in a frame callback. This child belongs to this track
                            // and is cancelled when the controls or the activity go away.
                            var bufferedFraction: Double? = null
                            if (bufferKey != null) {
                                launch {
                                    while (isActive) {
                                        bufferedFraction = withContext(Dispatchers.IO) {
                                            val length = YosPlaybackService.cachedContentLength(bufferKey)
                                            if (length <= 0L) null else
                                                YosPlaybackService.cachedDisplayBytes(bufferKey, length).toDouble() / length
                                        }
                                        // A completed cache can still be evicted, but no longer
                                        // needs to be checked on every position sample.
                                        delay(if (bufferedFraction == 1.0) 1000L else 80L)
                                    }
                                }
                            }
                            var previousSample: PlaybackFrameSample? = null
                            var lastSeconds = -1L
                            var lastDuration = -1L
                            while (isActive) {
                                val frame = withFrameMillis { it }
                                var report: Float? = null
                                val sample = samples.at(frame)
                                if (sample !== previousSample) {
                                    previousSample = sample
                                    val snapshot = MediaController.playbackProgress(
                                        bufferKey, bufferedFraction, sample.positionMs
                                    )
                                    progress.durationMs = snapshot.durationMs
                                    if (bufferKey != null) progress.updateBufferedTarget(snapshot.bufferedPositionMs.toFloat())
                                    report = snapshot.positionMs.toFloat()
                                }
                                // Preserve the actual clock while automatic reports animate from
                                // the last visible progress, including after controls are recreated.
                                progress.frame(frame, sample.playing, sample.speed, report)
                                seekPreviewState.update(progress.positionMs.takeIf {
                                    progress.dragging || progress.isSeekTransitioning
                                })
                                val seconds = progress.positionMs.toLong() / 1000L
                                if (seconds != lastSeconds || progress.durationMs != lastDuration) {
                                    playedTime.value = formatTime(seconds)
                                    remainingTime.value = "-${formatTime((progress.durationMs / 1000L - seconds).coerceAtLeast(0L))}"
                                    lastSeconds = seconds
                                    lastDuration = progress.durationMs
                                }
                            }
                        }
                    }
                }

                // 进度条
                YosWrapper {
                    PlaybackSeekTrack(
                        gestureKey = trackKey,
                        position = { progress.positionMs },
                        duration = { progress.durationMs },
                        livePosition = { progress.livePositionMs },
                        bufferedPosition = { if (bufferKey == null) progress.positionMs else progress.bufferedPositionMs },
                        dragging = progress.dragging,
                        cancelAreaContains = cancelAreaContains,
                        onStart = {
                            progress.begin()
                            seekPreviewState.update(progress.positionMs)
                            onSeekGestureChange(true, false)
                            onSlider()
                        },
                        onPreview = { position, cancelled ->
                            progress.preview(position, cancelled, SystemClock.uptimeMillis())
                            seekPreviewState.update(progress.positionMs)
                            onSeekGestureChange(true, cancelled)
                            onSlider()
                        },
                        onFinish = { position ->
                            val now = SystemClock.uptimeMillis()
                            progress.finish(position, now)
                            if (position != null) {
                                seekPreviewState.commit(position)
                                Vibrator.longClick(context)
                                onSeek(position)
                            }
                            seekPreviewState.update(progress.positionMs.takeIf { progress.isSeekTransitioning })
                            onSeekGestureChange(false, false)
                            onSlider()
                        },
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .overlayEffect()
                            .alpha(0.45f)
                            .then(seekTrackModifier),
                        enabled = interactionEnabled
                    )
                }

                // 控制按钮&进度文本
                YosWrapper {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp, horizontal = 7.dp)
                            .height(22.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = playedTime.value,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.3.sp,
                                color = Color.White.copy(alpha = 0.3f),
                                modifier = Modifier.overlayEffect()
                            )
                            Text(
                                text = remainingTime.value,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.3.sp,
                                color = Color.White.copy(alpha = 0.3f),
                                modifier = Modifier.overlayEffect()
                            )
                        }

                        MusicQualityIndicator()
                    }


                    // 隐藏音量条时进度条与底部栏位置不动：音量条高度(26.5dp)并入按钮区，
                    // 上下留白取合并后的对称值，三键在合并空间内真正垂直居中。
                    // 按钮上下留白：紧凑布局，把空间留给封面
                    val buttonSpacing = when {
                        !showBottomActions && !SettingsLibrary.NowPlayingShowVolumeBar ->
                            (if (compactWindow) 4.dp else 10.dp) to 0.dp
                        !showBottomActions ->
                            (if (compactWindow) 4.dp else 10.dp) to (if (compactWindow) 4.dp else 10.dp)
                        SettingsLibrary.NowPlayingShowVolumeBar ->
                            (if (compactWindow) 4.dp else 10.dp) to (if (compactWindow) 4.dp else 14.dp)
                        else -> {
                            // 隐藏音量条时，音量条的 26.5dp 不再全部转为留白，
                            // 只保留一小部分让按钮居中
                            val merged = ((if (compactWindow) 4.dp else 10.dp) +
                                (if (compactWindow) 4.dp else 14.dp) + 10.dp) / 2
                            merged to merged
                        }
                    }
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = buttonSpacing.first, bottom = buttonSpacing.second)
                            .horizontalEdgeFade(),
                        contentAlignment = Alignment.Center
                    ) {
                        val sideButtonSize = if (compactWindow) 44.dp else rememberAdaptive(61)
                        val playButtonSize = if (compactWindow) 44.dp else rememberAdaptive(58)
                        val buttonGap = if (compactWindow) {
                            20.dp
                        } else {
                            val targetGap = rememberAdaptive(43)
                            val maxGap = ((maxWidth - sideButtonSize * 2 - playButtonSize) / 2).coerceAtLeast(16.dp)
                            minOf(targetGap, maxGap)
                        }
                        Row(
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(sideButtonSize)
                                    .clickable(
                                        enabled = previousEnabled && interactionEnabled,
                                        indication = UnboundedRippleIndication,
                                        interactionSource = remember { MutableInteractionSource() }
                                    ) {
                                        onPrevious()
                                        Vibrator.click(context)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painterResource(id = R.drawable.ic_nowplaying_rewind),
                                    contentDescription = "Previous",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(10.dp)
                                        .alpha(if (previousEnabled) 1f else 0.3f)
                                )
                            }

                            Spacer(modifier = Modifier.width(buttonGap))

                            Box(
                                modifier = Modifier
                                    .size(playButtonSize)
                                    .clickable(
                                        enabled = interactionEnabled,
                                        indication = UnboundedRippleIndication,
                                        interactionSource = remember { MutableInteractionSource() }
                                    ) {
                                        onSlider()
                                        val mc = mediaControl
                                        val nowPlaying = isPlayingLambda() || MediaViewModelObject.isBuffering.value
                                        if (nowPlaying) {
                                            if (mc != null) mc.fadePause() else isPlayingOnChanged(false)
                                        } else if (mc != null && mc.mediaItemCount > 0) {
                                            mc.fadePlay()
                                        } else {
                                            isPlayingOnChanged(false)
                                        }
                                        Vibrator.click(context)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                PlaybackTransportIcon(
                                    playing = isPlayingLambda(),
                                    buffering = MediaViewModelObject.isBuffering.value
                                )
                            }
                            Spacer(modifier = Modifier.width(buttonGap))
                            Box(
                                modifier = Modifier
                                    .size(sideButtonSize)
                                    .clickable(
                                        enabled = interactionEnabled,
                                        indication = UnboundedRippleIndication,
                                        interactionSource = remember { MutableInteractionSource() }
                                    ) {
                                        onNext()
                                        Vibrator.click(context)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painterResource(id = R.drawable.ic_nowplaying_fforward),
                                    contentDescription = "Next",
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(10.dp)
                                )
                            }
                        }
                    }
                }

                // 音量调节
                YosWrapper {
                    if (SettingsLibrary.NowPlayingShowVolumeBar) {
                        VolumeSlider(context = context, onSlider, interactionEnabled)
                    }
                }
                if (showBottomActions) {
                Spacer(modifier = Modifier.height(if (compactWindow) 6.dp else 8.dp))

                // 底部 歌词&播放列表
                YosWrapper {
                    Row(
                        // 不挂 overlayEffect：黑色激活态瓷砖需走普通混合才能可见
                        //（Add 混合下黑色加零=全透明，激活图标会消失）
                        // 比播放控制按钮（上一首/播放/下一首，1f）降 20%：同亮度实测过亮
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = 0.8f },
                        horizontalArrangement = Arrangement.Center
                    ) {
                        val dp = 32.dp
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .weight(1f)
                                .clickable(
                                    enabled = interactionEnabled,
                                    onClick = { onLyrics(); Vibrator.click(context) },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedContent(
                                targetState = nowPage() == Lyric,
                                transitionSpec = {
                                    fadeIn() togetherWith fadeOut()
                                }) {
                                if (it) {
                                    // 激活态：白色实心瓷砖+镂空图形（透出流光背景），与未激活描边款同亮度语言
                                    Icon(
                                        painterResource(id = R.drawable.ic_nowplaying_lyricson),
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(dp)
                                    )
                                } else {
                                    Icon(
                                        painterResource(id = R.drawable.ic_nowplaying_lyrics),
                                        contentDescription = null,
                                        tint = Color.Unspecified,
                                        modifier = Modifier
                                            .size(dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.weight(0.1f))

                        PlaybackOutputButton(audioOutput.selectedName, audioOutput.externalOutput,
                            onClick = onOutputDeviceClick, compactWindow = compactWindow, enabled = interactionEnabled,
                            modifier = Modifier.weight(1f))

                        Spacer(modifier = Modifier.weight(0.1f))

                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .weight(1f)
                                .clickable(
                                    enabled = interactionEnabled,
                                    onClick = { onPlaylist(); Vibrator.click(context) },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }),
                            contentAlignment = Alignment.Center
                        ) {
                            AnimatedContent(
                                targetState = nowPage() == PlayingList,
                                transitionSpec = {
                                    fadeIn() togetherWith fadeOut()
                                }) {
                                if (it) {
                                    Icon(
                                        painterResource(id = R.drawable.ic_nowplaying_queueon),
                                        contentDescription = null,
                                        modifier = Modifier
                                            .size(dp)
                                    )
                                } else {
                                    Icon(
                                        painterResource(id = R.drawable.ic_nowplaying_queue),
                                        contentDescription = null,
                                        tint = Color.Unspecified,
                                        modifier = Modifier
                                            .size(dp)
                                    )
                                }
                            }
                        }
                    }
                }

                }
                // 当前输出设备名称由底部设备按钮显示。
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VolumeSlider(context: Context, onSlider: () -> Unit, enabled: Boolean = true) {
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val volumeState = remember(audioManager, maxVolume) {
        VolumeSliderState(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC), maxVolume)
    }
    val volumeChangeReceiver = remember(volumeState) {
        VolumeChangeReceiver { step -> volumeState.report(step, SystemClock.uptimeMillis()) }
    }
    val intentFilter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")

    DisposableEffect(context, volumeChangeReceiver) {
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(
                    volumeChangeReceiver,
                    intentFilter,
                    Context.RECEIVER_NOT_EXPORTED
                )
            } else {
                context.registerReceiver(volumeChangeReceiver, intentFilter)
            }
            true
        }.getOrDefault(false)

        onDispose {
            if (registered) {
                runCatching { context.unregisterReceiver(volumeChangeReceiver) }
            }
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(end = 1.5.dp)
            .padding(horizontal = 12.dp)
            .padding(top = 4.dp, bottom = 2.5.dp)
            .overlayEffect()
            .alpha(0.45f)
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_nowplaying_volume),
            contentDescription = "Mute",
            modifier = Modifier.size(20.dp)
        )

        PlaybackVolumeTrack(
            state = volumeState,
            readSystemStep = { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) },
            onStepChange = { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) },
            onInteraction = onSlider,
            onRelease = { Vibrator.longClick(context) },
            modifier = Modifier.weight(1f).padding(start = 1.5.dp, end = 5.dp),
            enabled = enabled
        )
        Icon(
            painter = painterResource(id = R.drawable.ic_nowplaying_volume_full),
            contentDescription = "Max Volume",
            modifier = Modifier.size(20.dp)
        )
    }
}

fun formatTime(seconds: Long): String {
    val minutes = seconds / 60
    val secs = seconds % 60
    return "$minutes:${if (secs < 10) "0$secs" else "$secs"}"
}
