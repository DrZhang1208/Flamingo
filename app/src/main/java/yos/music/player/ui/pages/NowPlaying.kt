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
import androidx.compose.foundation.layout.absolutePadding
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
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.navigation.NavController
import com.cormor.overscroll.core.overScrollVertical
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import yos.music.liquidglass.LocalLiquidGlassBackdrop
import yos.music.liquidglass.LocalLiquidGlassConfig
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.code.MediaController
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.SystemMediaControlResolver
import yos.music.player.code.utils.others.Vibrator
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
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.ALBUM_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.COMPACT_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.LANDSCAPE_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.LandscapePlayerLayout
import yos.music.player.ui.widgets.LocalPlaybackFrameSampler
import yos.music.player.ui.widgets.PlaybackFrameSampler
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
import yos.music.player.ui.widgets.effects.horizontalEdgeFade
import yos.music.player.ui.widgets.effects.overlayEffect
import yos.music.player.ui.widgets.lyricPaneWidthPx
import yos.music.player.ui.widgets.lyricCacheIdentity
import yos.music.player.ui.widgets.playerCompactControls
import yos.music.player.ui.widgets.playerHeaderModifier
import yos.music.player.ui.widgets.playerWindowLayout
import yos.music.player.ui.widgets.rememberArtworkPauseProgress
import yos.music.player.ui.widgets.rememberPlaybackAudioOutput
import yos.music.player.ui.widgets.rememberStableTopInsetDp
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
        // The two weighted panes and the lyric warmer must use the same pixel
        // bounds, including the minimum clearance on devices without a cutout.
        val sidePx = with(density) { 14.dp.roundToPx() }
        val leftPx = maxOf(navBarLeftPx, cutoutLeftPx, sidePx)
        val rightPx = maxOf(navBarRightPx, cutoutRightPx, sidePx)
        val topPx = maxOf(statusBarTopPx, cutoutTopPx)
        val bottomPx = maxOf(navBarBottomPx, cutoutBottomPx)
        val paneSpacePx = (constraints.maxWidth - leftPx - rightPx).coerceAtLeast(0)
        val landscapePadding = with(density) {
            PaddingValues.Absolute(leftPx.toDp(), topPx.toDp(), rightPx.toDp(), bottomPx.toDp())
        }
        val fullyCollapsed by remember(artworkBridge) {
            derivedStateOf { artworkBridge.progress() == 0f }
        }
        // 悬浮工具行定位用的相对坐标（相对 playerOverlayBox）：不随播放页展开或底栏收起改变
        val overlayCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
        val seekCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
        val seekAboveBottomPx = remember { mutableFloatStateOf(-1f) }
        fun updateSeekAboveBottom() {
            val overlay = overlayCoordsRef[0]?.takeIf { it.isAttached }
            val seek = seekCoordsRef[0]?.takeIf { it.isAttached }
            if (overlay != null && seek != null) {
                val localTop = overlay.localPositionOf(seek, Offset.Zero).y
                val dist = (overlay.size.height - localTop).coerceAtLeast(0f)
                if (kotlin.math.abs(seekAboveBottomPx.floatValue - dist) > 0.5f) {
                    seekAboveBottomPx.floatValue = dist
                }
            }
        }
        val seekPositionReady by remember {
            derivedStateOf { seekAboveBottomPx.floatValue >= 0f }
        }
        // 控件面板是否仍在组合中（含 200ms 退出动画）：触摸屏蔽层跟随它，
        // 而不是跟随 showControl——否则淡出期间点面板会穿透到歌词
        val controlsPresent = remember { mutableStateOf(false) }
        val availableWidthDp = with(density) { paneSpacePx.toDp().value }
        val availableHeightDp = with(density) { (constraints.maxHeight - topPx - bottomPx).toDp().value }
        val window = playerWindowLayout(
            maxWidth.value, windowHeight, availableWidthDp, availableHeightDp
        )
        val compactWindow = window.compact
        val compactControls = playerCompactControls(window, availableWidthDp, availableHeightDp)
        val splitWindow = window.split
        val effectiveTopInsetDp = rememberStableTopInsetDp(splitWindow, maxWidth, maxHeight)
        val tabletLandscape = window.tabletLandscape
        val compactLandscape = splitWindow && !tabletLandscape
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
        val queueIndex = MediaController.currentQueueIndex.intValue
        val playbackSamples = remember(progressTrackKey, queueIndex) { PlaybackFrameSampler() }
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
        val lyricStoreKey by remember(lyricState, progressTrackKey) {
            lyricCacheIdentity(lyricState, progressTrackKey)
        }
        val lyricRenderCache = remember(lyricStoreKey) { NativeLyricWarmStore.cacheFor(lyricStoreKey) }
        val lyricWarmupHandle = remember(lyricStoreKey) { mutableStateOf<NativeLyricWarmupHandle?>(null) }
        PrepareNativeLyrics(
            cache = lyricRenderCache,
            entries = lyricEntries.value,
            lyricState = { lyricState.value },
            widthPx = lyricPaneWidthPx(if (splitWindow) paneSpacePx else constraints.maxWidth, splitWindow),
            allowed = {
                val progress = artworkBridge.progress()
                (progress == 0f || progress == 1f) && !showLyricShare.value
            },
            warmupState = lyricWarmupHandle
        )
        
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
                        if (System.currentTimeMillis() - lastClickTime.longValue >= time && nowPageLambda() == Lyric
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
            val playerHazeActive by remember(artworkBridge, splitWindow) {
                derivedStateOf {
                    artworkBridge.progress() > 0.02f && (splitWindow || nowPageLambda() == Lyric)
                }
            }
            YosFloatingLight(
                backgroundState = { backgroundState.value },
                isPlaying = isPlayingStatusLambda,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (playerHazeActive) Modifier.haze(playerHazeState) else Modifier)
                    .then(
                        if (playerGlassEnabled) {
                            Modifier.liquidGlassSource(
                                state = playerGlassBackdropState,
                                enabled = true,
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
            LocalPlaybackFrameSampler provides playbackSamples,
            LocalLiquidGlassBackdrop provides playerGlassBackdropState
        ) {
        YosWrapper {
            val artworkPainter = artwork
            val artworkPauseProgress = rememberArtworkPauseProgress(isPlayingStatusLambda())
            SideEffect { artworkBridge.pauseProgress = { artworkPauseProgress.value } }

            fun requestNowPage(targetPage: String) {
                if (nowPageLambda() != targetPage) nowPageOnChanged(targetPage)
            }

            fun keepControlsVisible() {
                if (!splitWindow) {
                    showControl.value = true
                    lastClickTime.longValue = System.currentTimeMillis()
                }
            }

            // Layouts place the same transport, seek and output controls. Only the
            // compact pager puts lyrics on a separate page without a bottom row.
            @Composable
            fun TransportControls(
                active: Boolean,
                modifier: Modifier = Modifier,
                seekTrackModifier: Modifier = Modifier
            ) {
                PlayerControl(
                    progress = playerProgress,
                    audioOutput = audioOutput,
                    onOutputDeviceClick = {
                        keepControlsVisible()
                        Vibrator.click(context)
                        if (!outputResolver.intentSystemMediaDialog()) {
                            audioOutput.refresh()
                            showOutputDialog.value = true
                        }
                    },
                    compactWindow = compactControls,
                    showBottomActions = !compactLandscape,
                    interactionEnabled = active,
                    seekPreviewState = lyricSeekPreview,
                    cancelAreaContains = seekCancelRegion::contains,
                    onSeekGestureChange = { dragging, cancelled ->
                        seekDragging.value = dragging
                        seekInCancelArea.value = cancelled
                    },
                    renderActive = active,
                    isPlayingLambda = isPlayingStatusLambda,
                    isPlayingOnChanged = isPlayingOnChanged,
                    onPrevious = { MediaController.commandPlayer()?.seekToPreviousMediaItem(); keepControlsVisible() },
                    previousEnabled = !MediaController.wanderMode.value,
                    onNext = { MediaController.skipToNext(); keepControlsVisible() },
                    onSeek = { MediaController.commandPlayer()?.seekTo(it.toLong()) },
                    onLyrics = {
                        requestNowPage(if (!tabletLandscape && nowPageLambda() == Lyric) Album else Lyric)
                    },
                    onPlaylist = {
                        val fallback = if (tabletLandscape) Lyric else Album
                        requestNowPage(if (nowPageLambda() == PlayingList) fallback else PlayingList)
                    },
                    nowPage = {
                        if (tabletLandscape && nowPageLambda() == Album) Lyric else nowPageLambda()
                    },
                    onSlider = { keepControlsVisible() },
                    modifier = modifier,
                    seekTrackModifier = seekTrackModifier
                )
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

            @Composable
            fun PlayerLyrics(userScrollEnabled: Boolean) {
                // 分栏从展开首帧开始渲染，完全展开后才响应手势。收起后释放旧的滚动锚点，
                // 重新打开时直接定位到当前行，排版结果继续复用。
                val renderActive = if (splitWindow) {
                    !fullyCollapsed && !showLyricShare.value && (!tabletLandscape || nowPageLambda() != PlayingList)
                } else lyricRenderActive.value
                CompositionLocalProvider(
                    LocalNativeLyricRenderCache provides lyricRenderCache,
                    LocalNativeLyricWarmup provides lyricWarmupHandle
                ) {
                    Lyric(
                        lyricState = { lyricState.value },
                        weightLambda = { !splitWindow && showControl.value },
                        onViewportInsetChanged = { if (!splitWindow) lyricViewportInsetPx.intValue = it },
                        compactWindow = compactWindow,
                        splitWindow = splitWindow,
                        translationLambda = { translationVisible },
                        romajiLambda = { romajiVisible },
                        seekPreviewState = lyricSeekPreview,
                        shouldRenderContent = if (splitWindow) !fullyCollapsed
                            else lyricContentReady.value || nowPageLambda() == Lyric,
                        userScrollEnabled = userScrollEnabled && !showLyricShare.value,
                        renderActive = renderActive,
                        onLineLongPress = { index ->
                            lyricShareInitialIndex.intValue = index
                            showLyricShare.value = true
                        },
                        onBackClick = { keepControlsVisible() },
                        topInsetDp = effectiveTopInsetDp
                    )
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


            @Composable
            fun LyricFloatingTools(modifier: Modifier = Modifier) {
                Row(
                    modifier = modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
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

            if (tabletLandscape) {
                val interactive = !showMiniPlayer() && !showLyricShare.value
                TabletPlayerLayout(
                    interactionEnabled = interactive,
                    onBack = {
                        if (nowPageLambda() == PlayingList) requestNowPage(Lyric) else closeSheet()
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
                                        color = Color.White.copy(alpha = 0.56f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                ActionButtonsRow(navController = navController, closeSheet = closeSheet,
                                    musicPlayingLambda = { thisMusicPlaying.value })
                            }
                            TransportControls(active = interactive)
                        }
                    },
                    content = {
                        // 裸 if 交换会让队列整块内容一帧内以全透明度出现（跳变），
                        // 与竖屏一致改用 210ms 交叉淡入。
                        AnimatedContent(
                            targetState = nowPageLambda() == PlayingList,
                            transitionSpec = {
                                (fadeIn(tween(210)) togetherWith fadeOut(tween(210)))
                                    .using(SizeTransform(clip = false))
                            }
                        ) { showQueue ->
                            if (showQueue) {
                                PlayingList(navController, Modifier.fillMaxSize())
                            } else {
                                // 工具悬浮在歌词上方，人声滑杆展开时也不改变歌词的高度或滚动锚点。
                                Box(Modifier.fillMaxSize()) {
                                    PlayerLyrics(userScrollEnabled = interactive && nowPageLambda() != PlayingList)
                                    LyricFloatingTools(
                                        Modifier.align(Alignment.BottomEnd)
                                            .padding(end = 20.dp, bottom = 20.dp)
                                    )
                                }
                            }
                        }
                    }
                )
            } else if (splitWindow) {
                LandscapePlayerLayout(
                    interactionEnabled = !showMiniPlayer() && !showLyricShare.value,
                    onClose = closeSheet,
                    initialLyrics = nowPageLambda() == Lyric,
                    onLyricsSelected = { requestNowPage(if (it) Lyric else Album) },
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = landscapePadding,
                    artwork = {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                            Spacer(Modifier.size(minOf(maxWidth, maxHeight))
                                .onGloballyPositioned { artworkBridge.record(LANDSCAPE_ARTWORK_ENDPOINT, it) })
                        }
                    },
                    controls = { visible ->
                        val controlsScroll = rememberScrollState()
                        Column(
                            Modifier
                                .fillMaxSize()
                                .overScrollVertical()
                                .verticalScroll(controlsScroll, enabled = controlsScroll.maxValue > 0)
                                .padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.Center
                        ) {
                            val headerTopPadding = if (SettingsLibrary.NowPlayingShowVolumeBar) 4.dp else 8.dp
                            Row(
                                Modifier.fillMaxWidth().padding(start = 25.dp, end = 25.dp, top = headerTopPadding, bottom = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f).padding(end = 12.dp).horizontalEdgeFade()) {
                                    Text(thisMusicPlaying.value?.title ?: defaultTitle,
                                        fontSize = 19.5.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(thisMusicPlaying.value?.artistsName ?: defaultArtistsName,
                                        fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
                                        color = Color.White.copy(alpha = 0.56f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                ActionButtonsRow(
                                    navController = navController,
                                    closeSheet = closeSheet,
                                    musicPlayingLambda = { thisMusicPlaying.value }
                                )
                            }
                            TransportControls(active = visible)
                        }
                    },
                    lyrics = { visible ->
                        // 工具悬浮在歌词上方，不占用垂直高度，人声滑杆展开时也不挤压歌词。
                        Box(Modifier.fillMaxSize()) {
                            PlayerLyrics(userScrollEnabled = visible)
                            LyricFloatingTools(
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 20.dp, bottom = 20.dp)
                            )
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
                        .fillMaxSize()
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
                        .clipPlayerLyrics(
                            enabled = { alphaAnim.value > 0.001f && !splitWindow && (showControl.value || controlsPresent.value) },
                            controlsTop = { headerAnchors.bounds["controls"]?.top },
                            lyricsTop = { lyricViewportInsetPx.intValue.takeIf { it > 0 }?.toFloat() },
                            bottomMaskAlpha = { lyricBottomMaskAlpha.value }
                        )
                ) {

                    PlayerLyrics(userScrollEnabled = nowPageLambda() == Lyric && !showMiniPlayer())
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
                                .background(Color(0x4DFFFFFF), SmoothPillShape)
                                .clip(SmoothPillShape)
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
                                                                        color = Color.White.copy(alpha = 0.56f),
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
                                                    PlayingList(navController, Modifier.fillMaxSize())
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
                                .onPlaced {
                                    overlayCoordsRef[0] = it
                                    updateSeekAboveBottom()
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
                                        TransportControls(
                                            active = !showMiniPlayer() && !showLyricShare.value,
                                            modifier = Modifier
                                                .padding(top = controlsTopPadding)
                                                .onGloballyPositioned { headerAnchors.record("controls", it) },
                                            seekTrackModifier = Modifier.onPlaced {
                                                seekCoordsRef[0] = it
                                                updateSeekAboveBottom()
                                            }
                                        )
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
                                    seekPositionReady,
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
                                    val seekAboveBottom = seekAboveBottomPx.floatValue.coerceAtLeast(0f)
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
                                                lastClickTime.longValue = System.currentTimeMillis()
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
                                                lastClickTime.longValue = System.currentTimeMillis()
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
        YosWrapper {
            // 从窗口底边升起，横向仍与进度条所在分栏对齐。系统底部留白只抬高图标和文字。
            val landscape = maxWidth > maxHeight
            val cancelModifier = if (splitWindow) {
                Modifier.align(if (tabletLandscape) Alignment.BottomStart else Alignment.BottomEnd)
                    .absolutePadding(left = with(density) { leftPx.toDp() }, right = with(density) { rightPx.toDp() })
                    .fillMaxWidth(0.5f)
            } else Modifier.align(Alignment.BottomCenter)
            SeekCancelArc(
                visible = seekDragging.value && !showMiniPlayer() && !showLyricShare.value,
                cancelled = seekInCancelArea.value,
                compact = compactWindow,
                region = seekCancelRegion,
                modifier = cancelModifier,
                landscape = landscape,
                bottomInset = if (landscape) with(density) { bottomPx.toDp() } else 0.dp
            )
        }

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
