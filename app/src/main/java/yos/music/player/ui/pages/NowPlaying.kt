@file:Suppress("DEPRECATION")

package yos.music.player.ui.pages

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutQuart
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.blankj.utilcode.util.TimeUtils
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LocalLiquidGlassBackdrop
import yos.music.liquidglass.LocalLiquidGlassConfig
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.code.MediaController
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.shuffleEnabled
import yos.music.player.code.SystemMediaControlResolver
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.artistsList
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.data.objects.NowPlayingBackgroundState
import yos.music.player.data.objects.NowPlayingLyricState
import yos.music.player.logic.mss.VocalSeparationController
import yos.music.player.ui.UI
import yos.music.player.ui.pages.NowPlayingPage.Album
import yos.music.player.ui.pages.NowPlayingPage.Lyric
import yos.music.player.ui.pages.NowPlayingPage.PlayingList
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.ALBUM_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.COMPACT_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.LANDSCAPE_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.LandscapePlayerLayout
import yos.music.player.ui.widgets.LocalNativeLyricRenderCache
import yos.music.player.ui.widgets.LocalNativeLyricWarmup
import yos.music.player.ui.widgets.LyricSeekPreviewState
import yos.music.player.ui.widgets.LyricTranslationButton
import yos.music.player.ui.widgets.NativeLyricWarmStore
import yos.music.player.ui.widgets.NativeLyricWarmupHandle
import yos.music.player.ui.widgets.PlaybackOutputDialog
import yos.music.player.ui.widgets.PlayerArtworkBridge
import yos.music.player.ui.widgets.PlayerContentVisibility
import yos.music.player.ui.widgets.PlayerElementAnchors
import yos.music.player.ui.widgets.PlayerProgressState
import yos.music.player.ui.widgets.PrepareNativeLyrics
import yos.music.player.ui.widgets.SeekCancelArc
import yos.music.player.ui.widgets.SeekCancelArcHitRegion
import yos.music.player.ui.widgets.TabletPlayerLayout
import yos.music.player.ui.widgets.artworkSharedFrame
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.clipPlayerLyrics
import yos.music.player.ui.widgets.effects.YosFloatingLight
import yos.music.player.ui.widgets.effects.overlayEffect
import yos.music.player.ui.widgets.lyricPaneEdgeFade
import yos.music.player.ui.widgets.playerHeaderModifier
import yos.music.player.ui.widgets.playerWindowLayout
import yos.music.player.ui.widgets.playerWindowPane
import yos.music.player.ui.widgets.rememberArtworkPauseProgress
import yos.music.player.ui.widgets.rememberPlaybackAudioOutput
import yos.music.player.ui.widgets.rememberStableTopInsetDp
import yos.music.player.ui.widgets.verticalEdgeFade
import kotlin.math.roundToInt


@Stable
object NowPlayingPage {
    const val Album = "Album"
    const val PlayingList = "PlayingList"
    const val Lyric = "Lyric"
}

private const val AnimDurationMillis = 300

@ExperimentalSharedTransitionApi
@OptIn(ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun NowPlaying(
    artwork: Painter,
    artworkBridge: PlayerArtworkBridge,
    navController: NavController,
    isPlayingStatusLambda: () -> Boolean,
    isPlayingOnChanged: (Boolean) -> Unit,
    nowPageLambda: () -> String,
    showMiniPlayer: () -> Boolean,
    closeSheet: () -> Unit = {},
    nowPageOnChanged: (String) -> Unit
) {
    val thisMusicPlaying = musicPlaying
    val headerAnchors = remember { PlayerElementAnchors() }
    val headerY = remember { Animatable(0f) }
    val headerInitialized = remember { mutableStateOf(false) }
    val albumHeaderY = headerAnchors.bounds["album"]?.center?.y
    val compactHeaderY = headerAnchors.bounds["compact"]?.center?.y
    val headerTarget = if (nowPageLambda() == Album) albumHeaderY ?: compactHeaderY else compactHeaderY ?: albumHeaderY
    Surface(
        modifier = Modifier.fillMaxSize().onGloballyPositioned { headerAnchors.owner(it) },
        contentColor = Color.White,
        color = Color.Black
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        val windowHeight = maxHeight.value
        val density = LocalDensity.current
        // foundation 实时 insets：accompanist 的 LocalWindowInsets 在旋转/状态栏显隐后
        // 不再更新，导致顶栏高度取决于打开时的方向（横屏过高、竖屏被状态栏裁剪）
        val systemBars = WindowInsets.systemBars
        val systemBarBottomInsets = systemBars.only(WindowInsetsSides.Bottom)
        val layoutDir = LocalLayoutDirection.current
        val statusBarTopPx = systemBars.getTop(density)
        val navBarLeftPx = systemBars.getLeft(density, layoutDir)
        val navBarRightPx = systemBars.getRight(density, layoutDir)
        val navBarBottomPx = systemBars.getBottom(density)
        val cutoutInsets = WindowInsets.displayCutout
        val cutoutLeftPx = cutoutInsets.getLeft(density, layoutDir)
        val cutoutTopPx = cutoutInsets.getTop(density)
        val cutoutRightPx = cutoutInsets.getRight(density, layoutDir)
        val cutoutBottomPx = cutoutInsets.getBottom(density)
        val landscapePadding = with(density) {
            // 横屏给左右留基础边距：摄像头挖孔在某些设备横屏下上报为 0，仍会压住内容
            val landscapeSideBase = if (maxWidth > maxHeight) 14.dp else 0.dp
            PaddingValues.Absolute(
                left = maxOf(navBarLeftPx, cutoutLeftPx, landscapeSideBase.roundToPx()).toDp(),
                top = maxOf(statusBarTopPx, cutoutTopPx).toDp(),
                right = maxOf(navBarRightPx, cutoutRightPx, landscapeSideBase.roundToPx()).toDp(),
                bottom = maxOf(navBarBottomPx, cutoutBottomPx).toDp()
            )
        }
        val fullyCollapsed by remember(artworkBridge) {
            derivedStateOf { artworkBridge.progress() == 0f }
        }
        // 悬浮工具行定位用的两个实测值（root 坐标，px；-1 = 尚未测得）：
        // 进度条触摸区顶边、控件 overlay 底边。工具行贴 overlay 底边对齐，
        // 上移两者之差即到达进度条顶边，不依赖控件内部结构与 padding。
        val seekTrackTopInRoot = remember { mutableFloatStateOf(-1f) }
        val overlayBottomInRoot = remember { mutableFloatStateOf(-1f) }
        // 控件面板是否仍在组合中（含 200ms 退出动画）：触摸屏蔽层跟随它，
        // 而不是跟随 showControl——否则淡出期间点面板会穿透到歌词
        val controlsPresent = remember { mutableStateOf(false) }
        val window = playerWindowLayout(maxWidth.value, windowHeight)
        val compactWindow = window.compact
        val splitWindow = window.split
        val effectiveTopInsetDp = rememberStableTopInsetDp(splitWindow, maxWidth, maxHeight)
        val tabletLandscape = window.tabletLandscape
        val tabletPage = remember(tabletLandscape) { mutableStateOf(Lyric) }
        LaunchedEffect(tabletLandscape, fullyCollapsed) {
            if (tabletLandscape && fullyCollapsed) tabletPage.value = Lyric
        }
        LaunchedEffect(splitWindow, headerTarget) {
            if (!splitWindow && headerTarget != null) {
                if (!headerInitialized.value) {
                    headerY.snapTo(headerTarget)
                    headerInitialized.value = true
                } else headerY.animateTo(headerTarget, spring(dampingRatio = 1f, stiffness = 360f))
            }
        }
        SideEffect {
            artworkBridge.expandedEndpoint = when {
                splitWindow -> LANDSCAPE_ARTWORK_ENDPOINT
                nowPageLambda() == Album -> ALBUM_ARTWORK_ENDPOINT
                else -> COMPACT_ARTWORK_ENDPOINT
            }
        }
        val mainTopPadding = if (compactWindow) 8.dp else 22.dp
        // 控件顶距（标题行→进度条触摸区）：PlaybackSeekTrack 内置 24dp 触摸区（可见条高 7dp），
        // 上半留白已有 8.5dp；再叠加 6dp 顶距可得约 14.5dp 视觉间距，同时保证
        // playerOverlayBox 的触摸屏蔽层完全落在歌手点击区下方。
        val controlsTopPadding = if (compactWindow) 0.dp else 6.dp
        val context = LocalContext.current
        val audioOutput = rememberPlaybackAudioOutput()
        val outputResolver = remember(context) { SystemMediaControlResolver(context) }
        val showOutputDialog = remember { mutableStateOf(false) }
        val seekCancelRegion = remember { SeekCancelArcHitRegion() }
        val seekDragging = remember(thisMusicPlaying.value?.uri) { mutableStateOf(false) }
        val seekInCancelArea = remember(thisMusicPlaying.value?.uri) { mutableStateOf(false) }
        val lyricSeekPreview = remember(thisMusicPlaying.value?.uri) { LyricSeekPreviewState() }
        val progressTrackKey = thisMusicPlaying.value?.uri?.toString()
        val playerProgress = rememberSaveable(progressTrackKey,
            key = "NowPlaying_progress_$progressTrackKey", saver = PlayerProgressState.Saver) {
            val initial = MediaController.playbackProgress()
            PlayerProgressState(initial.positionMs.toFloat(), initial.durationMs)
        }
        val translationVisible by SettingsLibrary.nowPlayingTranslationState
        val romajiVisible by SettingsLibrary.nowPlayingRomajiState

        val lyricState: MutableState<NowPlayingLyricState> =
            MediaViewModelObject.nowPlayingLyrics
        val lyricEntries = remember(lyricState) {
            derivedStateOf(structuralEqualityPolicy()) { lyricState.value.entries }
        }
        val backgroundState: MutableState<NowPlayingBackgroundState> =
            MediaViewModelObject.nowPlayingBackground

        // 歌词工具按钮（去除人声）的实时背景模糊源：挂在背景流光层上
        val playerHazeState = remember { HazeState() }
        val playerGlassBackdropState = rememberLiquidGlassBackdropState()
        val playerGlassEnabled = LocalLiquidGlassConfig.current.enabled

        val lastClickTime = rememberSaveable(key = "NowPlaying_lastClickTime") {
            mutableLongStateOf(0L)
        }

        val showArtistPickerFromAlbum = remember { mutableStateOf(false) }
        val showLyricShare = remember { mutableStateOf(false) }
        val lyricShareInitialIndex = remember { mutableIntStateOf(0) }
        val showControl = rememberSaveable(key = "NowPlaying_showControl") {
            mutableStateOf(true)
        }
        val lyricViewportInsetPx = remember { mutableIntStateOf(0) }
        val lyricContentReady = rememberSaveable(key = "NowPlaying_lyricContentReady") {
            mutableStateOf(!showMiniPlayer())
        }
        // 仓键含 generation：同曲目重开命中热缓存，歌词重新解析则换新仓
        val lyricStoreKey = "${lyricState.value.trackKey ?: progressTrackKey}:${lyricState.value.generation}"
        val lyricRenderCache = remember(lyricStoreKey) { NativeLyricWarmStore.cacheFor(lyricStoreKey) }
        val lyricWarmupHandle = remember(lyricStoreKey) { mutableStateOf<NativeLyricWarmupHandle?>(null) }
        PrepareNativeLyrics(
            cache = lyricRenderCache,
            entries = lyricEntries.value,
            lyricState = { lyricState.value },
            widthPx = if (splitWindow) {
                (with(density) { maxWidth.roundToPx() } -
                    maxOf(navBarLeftPx, cutoutLeftPx) -
                    maxOf(navBarRightPx, cutoutRightPx))
                    .coerceAtLeast(0) / 2
            } else with(density) { maxWidth.roundToPx() },
            allowed = {
                val progress = artworkBridge.progress()
                (progress == 0f || progress == 1f) && !showLyricShare.value
            },
            warmupState = lyricWarmupHandle
        )
        
        // 监听 shouldShowWarning 状态变化(定时关闭警告)
        YosWrapper {
            LaunchedEffect(yos.music.player.code.SleepTimerManager.shouldShowWarning.value) {
                if (yos.music.player.code.SleepTimerManager.shouldShowWarning.value && 
                    yos.music.player.code.SleepTimerManager.isActive.value) {
                    // 通过全局事件或状态传递到菜单区域
                    // 这里简化处理,直接通过全局状态控制
                }
            }
        }

        val shuffleModeEnabled = rememberSaveable(key = "NowPlaying_shuffleModeEnabled") {
            mutableStateOf(shuffleEnabled.value)
        }
        // 启动恢复是异步的：本地镜像若只在初始化时取值（onWhile 又来得晚），
        // 随机模式下首开队列页会先按"非随机"显示列表、恢复完成后才跳回空态。
        // 让镜像逐帧跟随全局状态，恢复落地的瞬间即同步。
        LaunchedEffect(Unit) {
            snapshotFlow { shuffleEnabled.value }.collect { shuffleModeEnabled.value = it }
        }
        val repeatMode = rememberSaveable(key = "NowPlaying_repeatMode") {
            mutableIntStateOf(mediaControl?.repeatMode ?: REPEAT_MODE_OFF)
        }
        // 循环模式没有全局 Compose 状态（随机有 shuffleEnabled）：启动恢复、
        // 通知栏与播放页都可改它。仅在播放页展开态轮询，收起浏览主页时零主线程唤醒。
        LaunchedEffect(fullyCollapsed) {
            val current = mediaControl?.repeatMode ?: REPEAT_MODE_OFF
            if (repeatMode.intValue != current) repeatMode.intValue = current
            if (fullyCollapsed) return@LaunchedEffect
            while (isActive) {
                delay(500)
                val updated = mediaControl?.repeatMode ?: REPEAT_MODE_OFF
                if (repeatMode.intValue != updated) repeatMode.intValue = updated
            }
        }

        // 触摸超时：仅在歌词页面、播放中且开启自动隐藏时隐藏控件
        YosWrapper {
            LaunchedEffect(splitWindow, showControl.value, nowPageLambda(), lastClickTime.longValue,
                isPlayingStatusLambda()) {
                if (splitWindow) return@LaunchedEffect
                if (nowPageLambda() != Lyric && !showControl.value) {
                    showControl.value = true
                    return@LaunchedEffect
                }
                // 暂停时控制区域保持展示：已隐藏则唤醒，且不参与自动隐藏
                if (!isPlayingStatusLambda()) {
                    if (nowPageLambda() == Lyric && !showControl.value) {
                        showControl.value = true
                    }
                    return@LaunchedEffect
                }
                if (showControl.value && nowPageLambda() == Lyric && SettingsLibrary.LyricsHideControls) {
                    val time = 2500L
                    delay(time)
                    withContext(Dispatchers.Main) {
                        if (TimeUtils.getNowMills() - lastClickTime.longValue >= time && nowPageLambda() == Lyric
                            && isPlayingStatusLambda()) {
                            showControl.value = false
                        }
                    }
                }
            }
        }

        YosWrapper {
            LaunchedEffect(splitWindow, showMiniPlayer(), nowPageLambda()) {
                if (splitWindow) return@LaunchedEffect
                if (nowPageLambda() == Lyric) {
                    lyricContentReady.value = true
                    return@LaunchedEffect
                }
                if (!showMiniPlayer() && !lyricContentReady.value) {
                    delay(AnimDurationMillis.toLong() + 120L)
                    if (!showMiniPlayer()) {
                        lyricContentReady.value = true
                    }
                }
            }
        }


        // 背景流光
        YosWrapper {
            val playerBackdropActive by remember(artworkBridge) {
                derivedStateOf { artworkBridge.progress() > 0.02f }
            }
            YosFloatingLight(
                  backgroundState = { backgroundState.value },
                isPlaying = isPlayingStatusLambda,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (playerBackdropActive) Modifier.haze(playerHazeState) else Modifier)
                    .then(
                        if (playerGlassEnabled) {
                            Modifier.liquidGlassSource(
                                state = playerGlassBackdropState,
                                enabled = playerBackdropActive,
                                refreshKey = backgroundState.value.requestKey
                            )
                        } else {
                            Modifier
                        }
                    ),
                nowPage = { nowPageLambda() },
                showMiniPlayer = showMiniPlayer,
                expansionProgress = { artworkBridge.progress() }
            )
        }


        // 实际显示区
        CompositionLocalProvider(
            LocalLiquidGlassBackdrop provides playerGlassBackdropState
        ) {
        YosWrapper {
            val artworkPainter = artwork
            val artworkPauseProgress = rememberArtworkPauseProgress(isPlayingStatusLambda())
            SideEffect { artworkBridge.pauseProgress = { artworkPauseProgress.value } }

            fun requestNowPage(targetPage: String) {
                if (nowPageLambda() != targetPage) nowPageOnChanged(targetPage)
            }

            val alphaAnim = remember { Animatable(0f) }

            YosWrapper {
                LaunchedEffect(splitWindow, nowPageLambda()) {
                    if (splitWindow) return@LaunchedEffect
                    val targetAlpha = if (nowPageLambda() == Lyric) 1f else 0f
                    alphaAnim.animateTo(targetAlpha, tween(210, easing = FastOutSlowInEasing))
                }
            }

            val lyricRenderActive = remember(artworkBridge, splitWindow) {
                derivedStateOf(structuralEqualityPolicy()) {
                    !splitWindow && artworkBridge.progress() > 0f && !showLyricShare.value &&
                        (nowPageLambda() == Lyric || alphaAnim.value > 0f)
                }
            }
            val hasTranslation = remember(lyricEntries) {
                derivedStateOf {
                    lyricEntries.value.any { line ->
                        line.translation.isNotBlank() || line.otherLrcEntries.any { it.translation.isNotBlank() }
                    }
                }
            }
            val vocalState by VocalSeparationController.state.collectAsState()
            val vocalEverAvailable = remember { mutableStateOf(vocalState.available) }
            LaunchedEffect(vocalState.available) {
                if (vocalState.available) vocalEverAvailable.value = true
            }
            val trackStarted = remember { mutableStateOf(false) }
            val isTrackReady =
                (isPlayingStatusLambda() && !MediaViewModelObject.isBuffering.value) ||
                    vocalEverAvailable.value
            LaunchedEffect(isTrackReady) {
                if (isTrackReady) trackStarted.value = true
            }


            if (tabletLandscape) {
                val interactive = !showMiniPlayer() && !showLyricShare.value
                TabletPlayerLayout(
                    interactionEnabled = interactive,
                    onBack = {
                        if (tabletPage.value == PlayingList) tabletPage.value = Lyric else closeSheet()
                    },
                    modifier = Modifier.fillMaxSize().padding(landscapePadding),
                    artwork = {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Spacer(Modifier.size(minOf(maxWidth, maxHeight))
                                .onGloballyPositioned { artworkBridge.record(LANDSCAPE_ARTWORK_ENDPOINT, it) })
                        }
                    },
                    controls = {
                        Column(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 25.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(thisMusicPlaying.value?.title ?: defaultTitle,
                                        fontSize = 19.5.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(thisMusicPlaying.value?.artistsName ?: defaultArtistsName,
                                        fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
                                        color = Color.White.copy(alpha = 0.35f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                ActionButtonsRow(navController = navController, closeSheet = closeSheet,
                                    musicPlayingLambda = { thisMusicPlaying.value })
                            }
                            PlayerControl(
                                progress = playerProgress, audioOutput = audioOutput,
                                onOutputDeviceClick = {
                                    Vibrator.click(context)
                                    if (!outputResolver.intentSystemMediaDialog()) {
                                        audioOutput.refresh()
                                        showOutputDialog.value = true
                                    }
                                },
                                interactionEnabled = interactive,
                                seekPreviewState = lyricSeekPreview, cancelAreaContains = seekCancelRegion::contains,
                                onSeekGestureChange = { dragging, cancelled ->
                                    seekDragging.value = dragging
                                    seekInCancelArea.value = cancelled
                                },
                                renderActive = interactive,
                                isPlayingLambda = isPlayingStatusLambda,
                                isPlayingOnChanged = isPlayingOnChanged,
                                onPrevious = { mediaControl?.seekToPreviousMediaItem() },
                                previousEnabled = !MediaController.wanderMode.value,
                                onStatus = { status ->
                                    if (status) mediaControl?.fadePlay() else mediaControl?.fadePause()
                                },
                                onNext = { MediaController.skipToNext() },
                                onSeek = { mediaControl?.seekTo(it.toLong()) },
                                onLyrics = { tabletPage.value = Lyric },
                                onPlaylist = {
                                    tabletPage.value = if (tabletPage.value == PlayingList) Lyric else PlayingList
                                },
                                nowPage = { tabletPage.value }, onSlider = {},
                                onWhile = {
                                    shuffleModeEnabled.value = shuffleEnabled.value
                                    repeatMode.intValue = mediaControl?.repeatMode ?: REPEAT_MODE_OFF
                                },
                                modifier = Modifier
                            )
                        }
                        SeekCancelArc(visible = interactive && seekDragging.value, cancelled = seekInCancelArea.value,
                            compact = false, region = seekCancelRegion,
                            modifier = Modifier.align(Alignment.BottomCenter))
                    },
                    content = {
                        // 裸 if 交换会让队列整块内容一帧内以全透明度出现（跳变），
                        // 与竖屏一致改用 210ms 交叉淡入。
                        AnimatedContent(
                            targetState = tabletPage.value == PlayingList,
                            transitionSpec = {
                                (fadeIn(tween(210)) togetherWith fadeOut(tween(210)))
                                    .using(SizeTransform(clip = false))
                            }
                        ) { showQueue ->
                            if (showQueue) {
                                PlayingList(
                                    navController = navController,
                                    shuffleModeEnabledLambda = { shuffleModeEnabled.value },
                                    shuffleModeOnChanged = { shuffleModeEnabled.value = it },
                                    repeatModeLambda = { repeatMode.intValue },
                                    repeatModeOnChanged = { repeatMode.intValue = it },
                                    thisMusicPlayingLambda = { thisMusicPlaying.value },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    // 顶/底渐隐：歌词滚出分栏边缘与翻译/人声工具行交界处均淡出
                                    Box(
                                        Modifier.weight(1f).fillMaxWidth().clipToBounds()
                                            .verticalEdgeFade(bottomFade = 20.dp)
                                    ) {
                                        CompositionLocalProvider(LocalNativeLyricRenderCache provides lyricRenderCache,
            LocalNativeLyricWarmup provides lyricWarmupHandle) {
                                            Lyric(
                                                lyricState = { lyricState.value }, weightLambda = { false },
                                                onViewportInsetChanged = {}, splitWindow = true, insetsHandled = true,
                                                translationLambda = { translationVisible }, romajiLambda = { romajiVisible }, seekPreviewState = lyricSeekPreview,
                                                shouldRenderContent = true, showMiniPlayer = showMiniPlayer,
                                                userScrollEnabled = interactive, renderActive = interactive,
                                                onLineLongPress = { index ->
                                                    lyricShareInitialIndex.intValue = index
                                                    showLyricShare.value = true
                                                },
                                                onBackClick = {}
                                            )
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth().padding(20.dp),
                                        verticalAlignment = Alignment.Bottom,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                                        AnimatedVisibility(
                                            visible = trackStarted.value && hasTranslation.value,
                                            enter = fadeIn(tween(200, easing = EaseOutQuart)),
                                            exit = fadeOut(tween(160, easing = EaseOutQuart))
                                        ) {
                                            LyricTranslationButton(
                                                translationVisible,
                                                {
                                                    SettingsLibrary.NowPlayingTranslation = it
                                                    Vibrator.click(context)
                                                },
                                                hazeState = playerHazeState
                                            )
                                        }
                                        AnimatedVisibility(
                                            visible = trackStarted.value && vocalEverAvailable.value,
                                            enter = fadeIn(tween(200, easing = EaseOutQuart)),
                                            exit = fadeOut(tween(160, easing = EaseOutQuart))
                                        ) {
                                            VocalSeparationControl(
                                                context = context,
                                                onSlider = {},
                                                hazeState = playerHazeState
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                )
            } else if (splitWindow) {
                LandscapePlayerLayout(
                    interactionEnabled = !showMiniPlayer() && !showLyricShare.value,
                    onClose = closeSheet,
                    modifier = Modifier.fillMaxSize().padding(landscapePadding),
                    artwork = {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                            Spacer(Modifier.size(minOf(maxWidth, maxHeight))
                                .onGloballyPositioned { artworkBridge.record(LANDSCAPE_ARTWORK_ENDPOINT, it) })
                        }
                    },
                    controls = { visible ->
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 25.dp, vertical = 12.dp)) {
                                Text(thisMusicPlaying.value?.title ?: defaultTitle,
                                    fontSize = 19.5.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(thisMusicPlaying.value?.artistsName ?: defaultArtistsName,
                                    fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
                                    color = Color.White.copy(alpha = 0.35f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            PlayerControl(
                                progress = playerProgress, audioOutput = audioOutput,
                                onOutputDeviceClick = {}, compactWindow = true, showBottomActions = false,
                                interactionEnabled = visible,
                                seekPreviewState = lyricSeekPreview, cancelAreaContains = seekCancelRegion::contains,
                                onSeekGestureChange = { dragging, cancelled ->
                                    seekDragging.value = dragging
                                    seekInCancelArea.value = cancelled
                                },
                                renderActive = visible,
                                isPlayingLambda = isPlayingStatusLambda,
                                isPlayingOnChanged = isPlayingOnChanged,
                                onPrevious = { mediaControl?.seekToPreviousMediaItem() },
                                previousEnabled = !MediaController.wanderMode.value,
                                onStatus = { status ->
                                    if (status) mediaControl?.fadePlay() else mediaControl?.fadePause()
                                },
                                onNext = { MediaController.skipToNext() },
                                onSeek = { mediaControl?.seekTo(it.toLong()) },
                                onLyrics = {}, onPlaylist = {}, nowPage = { Album },
                                onSlider = {}, onWhile = {}, modifier = Modifier
                            )
                        }
                        SeekCancelArc(visible = visible && seekDragging.value, cancelled = seekInCancelArea.value,
                            compact = true, region = seekCancelRegion,
                            modifier = Modifier.align(Alignment.BottomCenter))
                    },
                    lyrics = { visible ->
                        // 歌词滚出分栏边缘时渐隐，与竖屏 clipPlayerLyrics 的顶/底过渡一致
                        Box(Modifier.fillMaxSize().clipToBounds().lyricPaneEdgeFade()) {
                            CompositionLocalProvider(LocalNativeLyricRenderCache provides lyricRenderCache,
            LocalNativeLyricWarmup provides lyricWarmupHandle) {
                                Lyric(
                                    lyricState = { lyricState.value }, weightLambda = { false },
                                    onViewportInsetChanged = {}, compactWindow = true, splitWindow = true, insetsHandled = true,
                                    translationLambda = { translationVisible }, romajiLambda = { romajiVisible }, seekPreviewState = lyricSeekPreview,
                                    // 收起时销毁歌词控件（重开=全新状态，直接就位到当前行）
                                    // ——常驻旧状态会在重开时带着旧锚点走波纹快进，大跨度时
                                    // 逐行级联既难看又卡；段仓进程级借用，重建近零成本。
                                    // 时机=展开一开始（!fullyCollapsed）而非完全展开后：
                                    // 准备工作与上滑动画重叠，面板到位时内容已就绪，
                                    // 不会先空一拍（展开动画纯绘制相位，不与其争主线程）
                                    shouldRenderContent = !fullyCollapsed, showMiniPlayer = showMiniPlayer,
                                    userScrollEnabled = visible,
                                    // 渲染激活不等完全展开（visible 被 interactionEnabled=
                                    // progress>=1 绑死）：竖屏 renderActive 走 progress>0，
                                    // 展开一开始就跟随+入场淡入+行合成，全透明等待即空白；
                                    // 交互（滚动）仍等完全展开，与竖屏一致
                                    renderActive = !fullyCollapsed,
                                    onLineLongPress = { index ->
                                        lyricShareInitialIndex.intValue = index
                                        showLyricShare.value = true
                                },
                                onBackClick = {}
                                )
                            }
                        }
                    }
                )
            } else {
            // 歌词
            YosWrapper {
                val lyricBottomMaskAlpha = animateFloatAsState(
                    targetValue = if (!splitWindow && showControl.value) 1f else 0f,
                    animationSpec = if (showControl.value) {
                        tween(durationMillis = 160, easing = FastOutSlowInEasing)
                    } else {
                        // 控制区滑落与淡出期间先保持底部遮罩，待基本滑出后再平滑淡入下方歌词
                        tween(durationMillis = 180, delayMillis = 160, easing = FastOutSlowInEasing)
                    },
                    label = "LyricBottomMaskAlpha"
                )

                Column(
                    Modifier
                        .playerWindowPane(if (splitWindow) 0.5f else 0f, if (splitWindow) 0.5f else 1f)
                        .fillMaxSize()
                        .clipPlayerLyrics(
                            enabled = { !splitWindow && (showControl.value || controlsPresent.value) },
                            controlsTop = { headerAnchors.bounds["controls"]?.top },
                            lyricsTop = { lyricViewportInsetPx.intValue.takeIf { it > 0 }?.toFloat() },
                            bottomMaskAlpha = { lyricBottomMaskAlpha.value }
                        )
                        .graphicsLayer {
                            compositingStrategy =
                                CompositingStrategy.ModulateAlpha
                            this.alpha = alphaAnim.value
                            val contentScale = 0.97f + 0.03f * alphaAnim.value
                            scaleX = contentScale
                            scaleY = contentScale
                            transformOrigin = TransformOrigin(0.5f, 0.15f)
                            val compact = headerAnchors.bounds["compact"]?.center?.y
                            translationY = if (!splitWindow && compact != null && headerInitialized.value) headerY.value - compact else 0f
                        }
                ) {

                    CompositionLocalProvider(LocalNativeLyricRenderCache provides lyricRenderCache,
            LocalNativeLyricWarmup provides lyricWarmupHandle) {
                    Lyric(
                          lyricState = { lyricState.value },
                        weightLambda = { !splitWindow && showControl.value },
                        onViewportInsetChanged = { lyricViewportInsetPx.intValue = it },
                        compactWindow = compactWindow,
                        splitWindow = splitWindow,
                        translationLambda = { translationVisible },
                        romajiLambda = { romajiVisible },
                        seekPreviewState = lyricSeekPreview,
                          shouldRenderContent = lyricContentReady.value || nowPageLambda() == Lyric,
                        showMiniPlayer = showMiniPlayer,
                        userScrollEnabled = nowPageLambda() == NowPlayingPage.Lyric && !showMiniPlayer(),
                        renderActive = lyricRenderActive.value,
                        onLineLongPress = { index ->
                            lyricShareInitialIndex.intValue = index
                            showLyricShare.value = true
                        },
                        onBackClick = {
                            showControl.value = true
                            lastClickTime.longValue =
                                TimeUtils.getNowMills()
                        },
                        topInsetDp = effectiveTopInsetDp
                    )
                    }
                }
            }

            // 这是小把手
            YosWrapper {
                Column(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = effectiveTopInsetDp + if (compactWindow) 3.dp else 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier
                                .overlayEffect()
                                .size(
                                    width = 32.dp,
                                    height = 4.5.dp
                                )
                                .background(Color(0x4DFFFFFF), RoundedCornerShape(2.25.dp))
                                .clip(RoundedCornerShape(2.25.dp))
                        )
                    }
                }
            }

            // 主 View + 音乐控制：单次 Layout 先测底部控制区高度，再用剩余精确高度测量封面/列表主区域，
            // 消除小窗/全屏尺寸变化时因 controlsHeightPx 滞后 1 帧导致的封面跳变与闪烁。
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    // Slot 0: 主 View
                    YosWrapper {
                        SharedTransitionLayout {
                            AnimatedContent(
                                transitionSpec = {
                                    (fadeIn(tween(210)) togetherWith fadeOut(tween(210))).using(SizeTransform(clip = false))
                                },
                                // The artwork has exactly two endpoints: album and compact.
                                targetState = nowPageLambda() == Album,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = effectiveTopInsetDp + mainTopPadding)
                            ) {
                                val visibilityScope = this
                                val sharedHeader: @Composable (String) -> Modifier = { key ->
                                    playerHeaderModifier(key, visibilityScope)
                                }
                                when (it) {
                                    true ->
                                        Column(
                                            Modifier
                                                .fillMaxSize()
                                                .clickable(enabled = false, onClick = {})
                                        ) {
                                            YosWrapper {
                                                Column(Modifier.fillMaxSize()) {
                                                    Album(
                                                        modifier = Modifier,
                                                        artwork = artworkPainter,
                                                        artworkBridge = artworkBridge,
                                                        compactWindow = compactWindow
                                                    )
                                                    AnimatedContent(
                                                        targetState = thisMusicPlaying.value,
                                                        contentKey = { Unit },
                                                        transitionSpec = {
                                                            fadeIn() togetherWith fadeOut()
                                                        }, modifier = Modifier.padding(horizontal = rememberAdaptive(32))
                                                    ) {
                                                        Row(
                                                            Modifier
                                                                .fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Column(
                                                                Modifier
                                                                    .fillMaxWidth()
                                                                    .weight(1f)
                                                                    .padding(end = rememberAdaptive(15))
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .clickable(
                                                                            indication = null,
                                                                            interactionSource = remember { MutableInteractionSource() }
                                                                        ) {
                                                                            it?.album?.let { album ->
                                                                                yos.music.player.data.objects.LibraryObject.setTargetAlbumName(album)
                                                                                closeSheet()
                                                                                navController.toUI(UI.AlbumInfo)
                                                                            }
                                                                        }
                                                                ) {
                                                                    Text(
                                                                        modifier = sharedHeader("title"),
                                                                        text = it?.title
                                                                            ?: defaultTitle,
                                                                        fontSize = 19.5.sp,
                                                                        lineHeight = 26.sp,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis,
                                                                        fontWeight = FontWeight.Bold
                                                                    )
                                                                }
                                                                Box(
                                                                    modifier = Modifier
                                                                        .clickable(
                                                                            indication = null,
                                                                            interactionSource = remember { MutableInteractionSource() }
                                                                        ) {
                                                                            val artists = it?.artistsList ?: emptyList()
                                                                            if (artists.size > 1) {
                                                                                showArtistPickerFromAlbum.value = true
                                                                            } else {
                                                                                artists.firstOrNull()?.let { artist ->
                                                                                    yos.music.player.data.objects.LibraryObject.setTargetArtistName(artist)
                                                                                    closeSheet()
                                                                                    navController.toUI(UI.ArtistInfo)
                                                                                }
                                                                            }
                                                                        }
                                                                ) {
                                                                    Text(
                                                                        modifier = sharedHeader("artist"),
                                                                        text = it?.artistsName
                                                                            ?: defaultArtistsName,
                                                                        fontSize = 18.5.sp,
                                                                        lineHeight = 24.sp,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis,
                                                                        color = Color.White.copy(alpha = 0.35f),
                                                                        fontWeight = FontWeight.SemiBold
                                                                    )
                                                                }
                                                            }

                                                            YosWrapper {
                                                                ActionButtonsRow(
                                                                    navController = navController, closeSheet = closeSheet,
                                                                    modifier = Modifier.onGloballyPositioned { headerAnchors.record("album", it) },
                                                                    favoriteModifier = sharedHeader("favorite"),
                                                                    menuModifier = sharedHeader("menu")
                                                                ) {
                                                                    it
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                    false ->
                                        Box(Modifier.fillMaxSize()) {
                                            Column(Modifier.fillMaxSize()) {
                                                PlayingBar(
                                                    modifier = Modifier,
                                                    artwork = artworkPainter,
                                                    artworkBridge = artworkBridge,
                                                    compactWindow = compactWindow,
                                                    titleModifier = sharedHeader("title"),
                                                    artistModifier = sharedHeader("artist"),
                                                    favoriteModifier = sharedHeader("favorite"),
                                                    menuModifier = sharedHeader("menu"),
                                                    actionsModifier = Modifier.onGloballyPositioned { headerAnchors.record("compact", it) },
                                                    musicPlayingLambda = { thisMusicPlaying.value }
                                                ) { requestNowPage(Album) }
                                                PlayerContentVisibility(
                                                    nowPageLambda() == PlayingList,
                                                    modifier = Modifier.weight(1f).fillMaxWidth()
                                                ) {
                                                    PlayingList(
                                                        navController = navController,
                                                        shuffleModeEnabledLambda = { shuffleModeEnabled.value },
                                                        shuffleModeOnChanged = { shuffleModeSet ->
                                                            shuffleModeEnabled.value = shuffleModeSet
                                                        },
                                                        repeatModeLambda = { repeatMode.intValue },
                                                        repeatModeOnChanged = { repeatModeSet ->
                                                            repeatMode.intValue = repeatModeSet
                                                        },
                                                        thisMusicPlayingLambda = { thisMusicPlaying.value },
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            }
                                        }
                                }
                            }
                        }
                    }

                    // Slot 1: 音乐控制
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(systemBarBottomInsets)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned {
                                    overlayBottomInRoot.floatValue = it.positionInRoot().y + it.size.height
                                }
                        ) playerOverlayBox@ {

                            YosWrapper {
                                // 控件面板的触摸屏蔽层：铺满整个面板高度，吞掉面板内
                                // 所有空白处的点击（按钮间隙、时间行两侧、进度条上下留白）。
                                // 不能设内边距——任何一条边留空都会形成可直接点到
                                // 下层歌词的死区，表现为“点空白处随机跳转”。
                                // 控件声明在它之后（轴测上层），仍优先收到触摸。
                                // compact 窗口同样需要，否则面板与歌词重叠区更易误触。
                                // 退出动画期间面板仍可见，屏蔽层保留到面板真正移除。
                                if (showControl.value || controlsPresent.value) {
                                    Box(
                                        modifier = Modifier
                                            .matchParentSize()
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { })
                                    )
                                }
                            }

                            YosWrapper {
                                Column(
                                    Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.Bottom
                                ) {
                                    AnimatedVisibility(
                                        visible = showControl.value,
                                        enter = fadeIn(tween(durationMillis = 240, easing = FastOutSlowInEasing)) +
                                            slideInVertically(
                                                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                                                initialOffsetY = { it + navBarBottomPx }
                                            ),
                                        exit = fadeOut(tween(durationMillis = 240, easing = FastOutSlowInEasing)) +
                                            slideOutVertically(
                                                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                                                targetOffsetY = { it + navBarBottomPx }
                                            )
                                    ) {
                                        DisposableEffect(Unit) {
                                            controlsPresent.value = true
                                            onDispose { controlsPresent.value = false }
                                        }
                                        PlayerControl(
                                            progress = playerProgress,
                                            audioOutput = audioOutput,
                                            onOutputDeviceClick = {
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                                Vibrator.click(context)
                                                if (!outputResolver.intentSystemMediaDialog()) {
                                                    audioOutput.refresh()
                                                    showOutputDialog.value = true
                                                }
                                            },
                                            compactWindow = compactWindow,
                                            seekPreviewState = lyricSeekPreview,
                                            cancelAreaContains = seekCancelRegion::contains,
                                            onSeekGestureChange = { dragging, cancelled ->
                                                seekDragging.value = dragging
                                                seekInCancelArea.value = cancelled
                                            },
                                            renderActive = !showMiniPlayer(),
                                            isPlayingLambda = isPlayingStatusLambda,
                                            isPlayingOnChanged = isPlayingOnChanged,
                                            onPrevious = {
                                                mediaControl?.seekToPreviousMediaItem()
                                                showControl.value = true
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                            },
                                            previousEnabled = !MediaController.wanderMode.value,
                                            onStatus = { status ->
                                                if (status) {
                                                    mediaControl?.fadePlay()
                                                } else {
                                                    mediaControl?.fadePause()
                                                }
                                                showControl.value = true
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                            },
                                            onNext = {
                                                MediaController.skipToNext()
                                                showControl.value = true
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                            },
                                            onSeek = { position ->
                                                mediaControl?.seekTo(position.toLong())
                                            },
                                            onLyrics = {
                                                  requestNowPage(if (nowPageLambda() == Lyric) Album else Lyric)
                                            },
                                            onPlaylist = {
                                                  requestNowPage(if (nowPageLambda() == PlayingList) Album else PlayingList)
                                            },
                                            nowPage = {
                                                nowPageLambda()
                                            },
                                            onSlider = {
                                                showControl.value = true
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                            },
                                            modifier = Modifier
                                                .padding(top = controlsTopPadding)
                                                .onGloballyPositioned { headerAnchors.record("controls", it) },
                                            onWhile = {
                                                shuffleModeEnabled.value =
                                                    shuffleEnabled.value
                                                repeatMode.intValue =
                                                    mediaControl?.repeatMode ?: REPEAT_MODE_OFF
                                            },
                                            seekTrackModifier = Modifier.onGloballyPositioned {
                                                seekTrackTopInRoot.floatValue = it.positionInRoot().y
                                            })
                                    }
                                }
                            }

                            // The APK places MSS as a sibling overlay of the whole
                            // control panel. Its expansion therefore grows upward
                            // without participating in PlayerControl measurement.
                            // 歌曲加载出来（开始播放）后两按钮一起出现：以播放启动为锚点——
                            // 该时刻音频链路已 configure（人声可用性已定）、歌词通常也已就绪，
                            // 两按钮同帧淡入；粘性保持，换歌不退出重进，只在行内更新内容
                            val toolRowEnd = rememberAdaptive(25)
                            androidx.compose.animation.AnimatedVisibility(
                                // 位置未测得前不显示，免去兜底值（兜底值会与真实布局脱节）
                                visible = showControl.value && nowPageLambda() == Lyric && trackStarted.value &&
                                    seekTrackTopInRoot.floatValue >= 0f && overlayBottomInRoot.floatValue >= 0f,
                                // 只做淡入淡出：人声控件自带 48dp 外扩的 Add 混合层，
                                // 叠加位移会逐帧重混合并在镂空处采样到层外黑边
                                enter = fadeIn(tween(220, easing = EaseOutQuart)),
                                exit = fadeOut(tween(180, easing = EaseOutQuart)),
                                modifier = with(this@playerOverlayBox) {
                                    Modifier.align(Alignment.BottomEnd)
                                }.offset {
                                    // 工具行底边 = 进度条触摸区（24dp）顶边上方 4dp；
                                    // 可见条身在触摸区内居中，另有约 8.5dp，视觉间距约 12dp。
                                    // 在放置阶段读取实测值：跟随下滑的进度条同步移动，只重新放置不重组。
                                    val seekAboveBottom = overlayBottomInRoot.floatValue -
                                        seekTrackTopInRoot.floatValue
                                    IntOffset(
                                        x = -toolRowEnd.roundToPx(),
                                        y = -(seekAboveBottom + 4.dp.toPx()).roundToInt()
                                    )
                                }
                            ) {
                                Row(
                                    modifier = Modifier.clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { }),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // 有无翻译随曲目切换平滑淡变，不再瞬间弹出/消失
                                    AnimatedVisibility(
                                        visible = hasTranslation.value,
                                        enter = fadeIn(tween(200, easing = EaseOutQuart)),
                                        exit = fadeOut(tween(160, easing = EaseOutQuart))
                                    ) {
                                        LyricTranslationButton(
                                            translationVisible,
                                            {
                                                SettingsLibrary.NowPlayingTranslation = it
                                                Vibrator.click(context)
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                            },
                                            hazeState = playerHazeState
                                        )
                                    }
                                    AnimatedVisibility(
                                        visible = !compactWindow && vocalEverAvailable.value,
                                        enter = fadeIn(tween(200, easing = EaseOutQuart)),
                                        exit = fadeOut(tween(160, easing = EaseOutQuart))
                                    ) {
                                        VocalSeparationControl(
                                            context = context,
                                            onSlider = {
                                                showControl.value = true
                                                lastClickTime.longValue = TimeUtils.getNowMills()
                                            },
                                            hazeState = playerHazeState
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            ) { measurables, constraints ->
                val controlsPlaceable = measurables[1].measure(constraints.copy(minHeight = 0))
                val mainHeight = (constraints.maxHeight - controlsPlaceable.height).coerceAtLeast(0)
                val mainPlaceable = measurables[0].measure(
                    constraints.copy(minHeight = mainHeight, maxHeight = mainHeight)
                )
                layout(constraints.maxWidth, constraints.maxHeight) {
                    mainPlaceable.placeRelative(0, 0)
                    controlsPlaceable.placeRelative(0, constraints.maxHeight - controlsPlaceable.height)
                }
            }

        }

        }
        }
        if (!splitWindow) SeekCancelArc(visible = seekDragging.value, cancelled = seekInCancelArea.value,
            compact = compactWindow, region = seekCancelRegion,
            modifier = Modifier.align(Alignment.BottomCenter))

        if (showOutputDialog.value) {
            PlaybackOutputDialog(audioOutput.devices, onDismiss = { showOutputDialog.value = false })
        }

        // 封面页多歌手选择
        if (showArtistPickerFromAlbum.value && thisMusicPlaying.value != null) {
            val m = thisMusicPlaying.value!!
            val artists = m.artistsList ?: emptyList()
            OptionDialog(
                icon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ShadowImageWithCache(
                            dataLambda = { m.thumb }, contentDescription = null,
                            modifier = Modifier.size(56.dp), cornerRadius = 8.dp,
                            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
                        )
                    }
                },
                title = m.title ?: defaultTitle,
                subTitle = m.artistsName ?: defaultArtistsName,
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
                                        closeSheet()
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
                onDismissRequest = { showArtistPickerFromAlbum.value = false }
            )
        }

        if (showLyricShare.value) {
            LyricShareSheet(
                entries = lyricEntries.value,
                initialIndex = lyricShareInitialIndex.intValue,
                music = thisMusicPlaying.value,
                backgroundArtworkUri = backgroundState.value.artworkUri,
                onDismiss = { showLyricShare.value = false }
            )
        }

        }
    }
}

@Composable
private fun ColumnScope.Album(
    modifier: Modifier,
    artwork: Painter,
    artworkBridge: PlayerArtworkBridge,
    compactWindow: Boolean = false
) = BoxWithConstraints(
    Modifier
        .weight(1f)
        .fillMaxWidth()
        .padding(top = if (compactWindow) 4.dp else 12.dp)
        .padding(horizontal = 15.dp)
        .padding(bottom = if (compactWindow) 8.dp else 10.dp),
    contentAlignment = Alignment.Center
) {
    val albumShape = YosRoundedCornerShape(8)

    YosWrapper {
        Box(
            Modifier
                .size(minOf(maxWidth, maxHeight))
                .artworkSharedFrame(modifier) { 0f }
                .shadow(
                    elevation = 0.dp, shape = albumShape, clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.36f),
                    spotColor = Color.Black.copy(alpha = 0.36f)
                )
        ) {
            Image(
                painter = artwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(albumShape)
                    .onGloballyPositioned { artworkBridge.record(ALBUM_ARTWORK_ENDPOINT, it) }
                    .graphicsLayer { alpha = 0f }
            )
        }
    }
}
