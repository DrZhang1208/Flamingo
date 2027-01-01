@file:OptIn(ExperimentalSharedTransitionApi::class)
@file:Suppress("DEPRECATION")

package yos.music.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import yos.music.player.ui.widgets.basic.UnboundedRippleIndication
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import kotlin.math.roundToInt
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.navigation.NavHostController
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassShadow
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.liquidglass.LocalLiquidGlassConfig
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.liquidglass.MorphGlassPlacement
import yos.music.liquidglass.morphingLiquidGlass
import yos.music.liquidglass.morphingOutsideShadows
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.pages.NowPlaying
import yos.music.player.ui.pages.NowPlayingPage.Album
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.widgets.MINI_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.PlayerArtworkBridge
import yos.music.player.ui.widgets.PlayerArtworkBridgeOverlay
import yos.music.player.ui.widgets.basic.SideNavigatorWidth
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.rememberNowPlayingArtwork

/**
 * Lightweight rectangle clip shape used strictly on `Surface`'s `graphicsLayer`
 * to bound Compose pointer hit-testing inside the collapsed/morphing MiniPlayer
 * without requiring a full-screen `CompositingStrategy.Offscreen` layer.
 * Visual `RSuperellipse` corner clipping is performed by `morphingLiquidGlass`
 * on the exact same GPU path for both glass and overlaid content.
 */
private class RectClipShape(private val rect: Rect) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline = Outline.Rectangle(rect)
}

internal data class MiniPlayerHorizontalBounds(
    val startInset: Float,
    val endInset: Float,
    val width: Float
)

/**
 * Single source of truth for the MiniPlayer's horizontal span at expansion
 * [progress] (`0f` collapsed -> `1f` fullscreen). Keeping outer shadow,
 * Surface clip, and inner Liquid Glass background locked to the same
 * `(startInset, endInset, width)` prevents landscape double-pill overhang.
 */
internal fun computeMiniPlayerHorizontalBounds(
    totalWidth: Float,
    isLandscape: Boolean,
    restingStartInset: Float,
    restingEndInset: Float,
    progress: Float,
    inlineInset: Float = 0f
): MiniPlayerHorizontalBounds {
    val factor = 1f - progress.coerceIn(0f, 1f)
    if (!isLandscape) {
        val width = totalWidth.coerceAtLeast(0f)
        val side = inlineInset.coerceIn(0f, width * 0.5f) * factor
        return MiniPlayerHorizontalBounds(side, side, width - side * 2f)
    }
    val start = restingStartInset.coerceAtLeast(0f) * factor
    val end = restingEndInset.coerceAtLeast(0f) * factor
    return MiniPlayerHorizontalBounds(
        startInset = start,
        endInset = end,
        width = (totalWidth - start - end).coerceAtLeast(0f)
    )
}

internal class PlayerSheetState(
    val sheetProgress: Animatable<Float, AnimationVector1D>,
    val parentHeight: MutableIntState,
    val screenCorner: Int
) {
    val progress: Float
        get() = sheetProgress.value.coerceIn(0f, 1f)
    val menuAlpha: Float
        get() = 1f - progress
    val mainContainerCardScale: Float
        get() = 0.9f + (0.1f * menuAlpha)
    val thisShowCorner: Boolean
        get() = progress > 0.003f
    val barShowCorner: Boolean
        get() = progress < 1f
    val showMenu: Boolean
        get() = progress < 1f
    val barShapeValue: Int
        get() = lerp(12, screenCorner, progress)
    val RTCorner: Boolean
        get() = screenCorner == 0
}

/** Recover only a stranded sheet. Let the normal release handler start its velocity-aware spring first. */
@Composable
internal fun SettleInterruptedPlayerSheet(
    progress: Animatable<Float, AnimationVector1D>,
    dragging: State<Boolean>,
    animationSpec: AnimationSpec<Float>
) {
    LaunchedEffect(progress, dragging, animationSpec) {
        // Keying the effect on isRunning would cancel the recovery spring as soon as it starts.
        snapshotFlow {
            !dragging.value && !progress.isRunning && progress.value > 0f && progress.value < 1f
        }.collect { stranded ->
            if (!stranded) return@collect
            withFrameNanos { }
            if (dragging.value || progress.isRunning) return@collect
            val position = progress.value
            if (position > 0f && position < 1f) {
                // A new gesture can cancel the animation without stopping the observer.
                launch(start = CoroutineStart.UNDISPATCHED) {
                    progress.animateTo(if (position < 0.5f) 0f else 1f, animationSpec)
                }
            }
        }
    }
}

@Composable
internal fun MiniPlayerOverlay(
    dock: MusicDock,
    sheetState: PlayerSheetState,
    showNowPlaying: State<Boolean>,
    nowPageNowPlaying: MutableState<String>,
    miniPlayerHeight: Dp,
    bottomInsetPx: Int,
    isLandscapeNow: Boolean,
    landscapeRailInset: Dp,
    landscapeContentEndInset: Dp,
    navController: NavHostController,
    playerOpenSpec: AnimationSpec<Float>,
    playerDragSpec: AnimationSpec<Float>,
    navSpec: AnimationSpec<Float>,
    glassBackdropState: LiquidGlassBackdropState? = null
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val sheetProgress = sheetState.sheetProgress
    val parentHeight = sheetState.parentHeight
    val focusManager = LocalFocusManager.current
    if (dock.searching) {
        LaunchedEffect(sheetState, dock) {
            snapshotFlow { sheetState.progress > 0f }.collect { if (it) focusManager.clearFocus(force = true) }
        }
    }

    // 播放条&播放界面
    YosWrapper {
        // 底栏布局完成后再放置迷你条。侧栏模式下，系统底部安全距离可以为零。
        if (!isLandscapeNow && bottomInsetPx == 0) return@YosWrapper

        // 横屏让位侧栏全走绘制相位：播放层布局恒满宽，收起态由
        // Surface 的裁剪形状左缘（railInset，随展开平滑收拢到 0）
        // 与迷你条内容的静态 start padding 共同呈现；动画期零重排，
        // 也没有中点切宽的单帧跳变
        val glassEnabledOuter = LocalLiquidGlassConfig.current.enabled
        val useGlassOuter = glassEnabledOuter && glassBackdropState != null
        // 控件和实时玻璃背景共用收起位置，随展开进度一起消除底部偏移。
        // Use the same physical bounds for backdrop sampling, touch clipping, shadow and artwork.
        val railPx = with(density) { (landscapeRailInset + SideNavigatorWidth).toPx() }
        val endPx = with(density) { landscapeContentEndInset.toPx() }
        val miniPlayerHeightPx = with(density) { miniPlayerHeight.toPx() }
        val edgePx = with(density) { 16.dp.toPx() }
        val dockHeightPx = with(density) { 62.dp.toPx() }
        val gapPx = with(density) { 8.dp.toPx() }
        fun scaleAtRest(width: Float) = playerRestScale(width, edgePx, useGlassOuter && !isLandscapeNow)
        fun inlineInset(width: Float): Float {
            if (isLandscapeNow || dock.insetFraction == 0f) return 0f
            val scale = scaleAtRest(width)
            val side = edgePx + miniPlayerHeightPx * scale + gapPx - width * (1 - scale) / 2
            return side.coerceAtLeast(0f) * dock.insetFraction / scale
        }
        fun bounds(width: Float, progress: Float) = computeMiniPlayerHorizontalBounds(
            width, isLandscapeNow, railPx, endPx, progress, inlineInset(width)
        )
        fun bottomAtRest(width: Float): Float {
            if (isLandscapeNow) return bottomInsetPx + 10f * density.density
            val center = (dockHeightPx + miniPlayerHeightPx * scaleAtRest(width)) / 2f
            return bottomInsetPx + dock.keyboardLift.value + gapPx - (center + gapPx) * dock.dropFraction
        }

        var outerBoxRootOrigin by remember { mutableStateOf(Offset.Zero) }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged {
                    if (it.height > 0 && parentHeight.intValue != it.height) {
                        parentHeight.intValue = it.height
                    }
                }
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        val origin = coords.localToRoot(Offset.Zero)
                        if (origin != outerBoxRootOrigin) {
                            outerBoxRootOrigin = origin
                        }
                    }
                }
                .graphicsLayer {
                    // 液态玻璃模式：收起态左右精确留出 16dp 悬浮边距，与下方 LiquidGlassBottomDock 完全左右对齐；
                    // 竖屏收起态底部紧贴底栏上方 8dp 间距，呈现 iOS 26 Apple Music 双层悬浮平滑圆角叠放布局
                    val collapsedScale = scaleAtRest(size.width)
                    val scaleNow = collapsedScale + (1f - collapsedScale) * sheetState.progress
                    this.scaleX = scaleNow
                    this.scaleY = scaleNow
                    this.translationY = -bottomAtRest(size.width) * sheetState.menuAlpha
                    this.transformOrigin = TransformOrigin(0.5f, 1f)
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            YosWrapper {
                val miniPlayerShadow = remember(density) {
                    with(density) {
                        7.5.dp.toPx()
                    }
                }

                val palette = rememberDockPalette()
                val navigationColors = LocalNavigationColors.current
                val baseCard = if (isFlamingoInDarkMode()) MaterialTheme.colorScheme.surfaceContainer else Color.White
                val isDark = palette.dark
                val color = if (isDark) palette.container else Color.White
                val glassEnabled = LocalLiquidGlassConfig.current.enabled
                val useGlassMiniPlayer = glassEnabled && glassBackdropState != null
                val surfaceContainer = palette.container
                val miniGlassStyle = remember(isDark, surfaceContainer) {
                    LiquidGlassStyle.pill(isDark, surfaceContainer)
                }
                val miniBaseShadows = remember(isDark) {
                    LiquidGlassShadow.dockShadows(isDark)
                }

                val isUserDragging = remember { mutableStateOf(false) }

                val dragState = rememberDraggableState { delta ->
                    val h = parentHeight.intValue
                    if (h > 0) {
                        isUserDragging.value = true
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            sheetProgress.snapTo((sheetProgress.value + delta / h).coerceIn(0f, 1f))
                        }
                    }
                }

                SettleInterruptedPlayerSheet(sheetProgress, isUserDragging, playerDragSpec)

                // 液态玻璃模式：绘制期 GPU 模糊外侧阴影，全程精确追踪展开/收起超椭圆轮廓，
                // 64px 量化缓存避免每帧重建纹理，p=0..0.55 满强度、0.55..0.90 柔顺淡出
                if (useGlassMiniPlayer) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationY = (size.height - miniPlayerHeightPx) * (1f - sheetState.progress)
                            }
                            .morphingOutsideShadows(
                                shadows = miniBaseShadows,
                                rectProvider = { boxSize ->
                                    val p = sheetState.progress
                                    val horiz = bounds(boxSize.width, p)
                                    val currentH = miniPlayerHeightPx + (boxSize.height - miniPlayerHeightPx) * p
                                    Rect(horiz.startInset, 0f, horiz.startInset + horiz.width, currentH)
                                },
                                cornerRadiusPxProvider = {
                                    val p = sheetState.progress
                                    val collapsedR = miniPlayerHeightPx * 0.5f
                                    val expandedR = sheetState.screenCorner.dp.toPx()
                                    collapsedR + (expandedR - collapsedR) * p
                                },
                                alphaProvider = {
                                    val p = sheetState.progress
                                    if (p >= 0.32f) 0f else (1f - (p / 0.32f)).coerceIn(0f, 1f)
                                }
                            )
                    )
                }

                // 液态玻璃模式：Surface 的 graphicsLayer 仅用 RectClipShape 限制触摸热区（保持 Auto 零全屏 Offscreen FBO）；
                // 真正的超椭圆平滑圆角裁剪与 1:1 无拉伸玻璃背景由内部 Box 的 morphingLiquidGlass 在绘制相位统一完成。
                Surface(
                    modifier = Modifier
                        .graphicsLayer {
                            val p = sheetState.progress
                            translationY = (size.height - miniPlayerHeightPx) * (1f - p)
                            if (useGlassMiniPlayer) {
                                compositingStrategy = if (sheetState.barShowCorner) {
                                    CompositingStrategy.Auto
                                } else {
                                    CompositingStrategy.ModulateAlpha
                                }
                                shadowElevation = 0f
                                if (sheetState.barShowCorner) {
                                    val horizBounds = bounds(size.width, p)
                                    val currentH = miniPlayerHeightPx + (size.height - miniPlayerHeightPx) * p
                                    clip = true
                                    shape = RectClipShape(
                                        Rect(
                                            left = horizBounds.startInset,
                                            top = 0f,
                                            right = horizBounds.startInset + horizBounds.width,
                                            bottom = currentH
                                        )
                                    )
                                } else {
                                    clip = false
                                }
                            } else {
                                if (sheetState.barShowCorner) {
                                    compositingStrategy = if (p > 0f && p < 1f) {
                                        CompositingStrategy.Offscreen
                                    } else {
                                        CompositingStrategy.Auto
                                    }
                                    val horizBounds = bounds(size.width, p)
                                    val currentW = horizBounds.width
                                    val currentH = miniPlayerHeightPx + (size.height - miniPlayerHeightPx) * p
                                    clip = true
                                    shape = YosRoundedCornerShape(
                                        roundSize = sheetState.barShapeValue.dp,
                                        mSize = Size(width = currentW, height = currentH),
                                        mOffset = Offset(horizBounds.startInset, 0f)
                                    )
                                    shadowElevation = miniPlayerShadow
                                    spotShadowColor = Color.Black.copy(alpha = 0.2f)
                                } else {
                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                    clip = false
                                }
                            }
                        }
                        .draggable(
                            reverseDirection = true,
                            orientation = Orientation.Vertical,
                            state = dragState,
                            onDragStarted = {
                                isUserDragging.value = true
                            },
                            onDragStopped = { velocity ->
                                isUserDragging.value = false
                                val h = parentHeight.intValue.coerceAtLeast(1)
                                val normalizedVelocity = velocity / h
                                val flingThresholdPx = with(density) { 260.dp.toPx() }
                                val target = when {
                                    velocity < -flingThresholdPx -> 0f
                                    velocity > flingThresholdPx -> 1f
                                    sheetProgress.value < 0.5f -> 0f
                                    else -> 1f
                                }
                                scope.launch {
                                    sheetProgress.animateTo(
                                        target,
                                        animationSpec = playerDragSpec,
                                        initialVelocity = normalizedVelocity
                                    )
                                }
                            }
                        )
                        .fillMaxSize(),
                    color = Color.Transparent
                ) {
                    val isPlaying = MediaViewModelObject.isPlaying
                    val playerArtwork = rememberNowPlayingArtwork(MediaController.musicPlaying.value?.thumb)
                    val artworkBridge = remember { PlayerArtworkBridge { sheetState.progress } }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (useGlassMiniPlayer) {
                                    Modifier.morphingLiquidGlass(
                                        backdrop = glassBackdropState,
                                        style = miniGlassStyle,
                                        fallbackColor = color,
                                        rectProvider = { boxSize ->
                                            val p = sheetState.progress
                                            val horiz = bounds(boxSize.width, p)
                                            val currentH = miniPlayerHeightPx + (boxSize.height - miniPlayerHeightPx) * p
                                            Rect(horiz.startInset, 0f, horiz.startInset + horiz.width, currentH)
                                        },
                                        cornerRadiusPxProvider = {
                                            val p = sheetState.progress
                                            val collapsedR = miniPlayerHeightPx * 0.5f
                                            val expandedR = sheetState.screenCorner.dp.toPx()
                                            collapsedR + (expandedR - collapsedR) * p
                                        },
                                        placementProvider = { boxSize ->
                                            val p = sheetState.progress
                                            val collapsedScale = scaleAtRest(boxSize.width)
                                            val scaleNow = collapsedScale + (1f - collapsedScale) * p
                                            val outerTy = -bottomAtRest(boxSize.width) * (1f - p)
                                            val surfaceTy = (boxSize.height - miniPlayerHeightPx) * (1f - p)
                                            val horiz = bounds(boxSize.width, p)
                                            val rootLeft = outerBoxRootOrigin.x + boxSize.width * 0.5f +
                                                (horiz.startInset - boxSize.width * 0.5f) * scaleNow
                                            val rootTop = outerBoxRootOrigin.y + boxSize.height +
                                                (surfaceTy - boxSize.height) * scaleNow + outerTy
                                            MorphGlassPlacement(
                                                rootLeft = rootLeft,
                                                rootTop = rootTop,
                                                scaleX = scaleNow,
                                                scaleY = scaleNow
                                            )
                                        },
                                        // Keep the glass layer fully opaque while NowPlaying fades in over it
                                        // (0..0.28) so unblurred backdrop content never bleeds through, then stop
                                        // drawing glass once NowPlaying is 100% opaque at progress >= 0.28.
                                        glassAlphaProvider = {
                                            if (sheetState.progress < 0.28f) 1f else 0f
                                        },
                                        clipContentProvider = { sheetState.barShowCorner }
                                    )
                                } else {
                                    Modifier
                                }
                            )
                    ) {

                    // 播放页只关心是否完全展开，避免订阅每帧变化的弹簧进度。
                    val showMenu by remember(sheetState) { derivedStateOf { sheetState.showMenu } }

                    // Register the fallback first. A visible landscape pane or dialog
                    // must handle Back before the outer sheet, including after rotation.
                    if (showNowPlaying.value) {
                        BackHandler {
                            if (nowPageNowPlaying.value != Album) {
                                nowPageNowPlaying.value = Album
                            } else {
                                scope.launch {
                                    sheetProgress.animateTo(0f, animationSpec = navSpec)
                                }
                            }
                        }
                    }

                    // NowPlaying：保持常驻布局以提供封面共享过渡锚点与歌词预热，
                    // 收起态下严格保持 alpha = 0f，随展开与玻璃底板平滑交叉淡入淡出
                    YosWrapper {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    if (useGlassMiniPlayer) {
                                        val npAlpha = (sheetState.progress / 0.28f).coerceIn(0f, 1f)
                                        compositingStrategy = if (npAlpha < 1f) {
                                            CompositingStrategy.ModulateAlpha
                                        } else {
                                            CompositingStrategy.Auto
                                        }
                                        alpha = npAlpha
                                    }
                                }
                        ) {
                            NowPlaying(
                                artwork = playerArtwork,
                                artworkBridge = artworkBridge,
                                navController = navController,
                                isPlayingStatusLambda = { isPlaying.value },
                                isPlayingOnChanged = {
                                    isPlaying.value = it
                                },
                                nowPageLambda = { nowPageNowPlaying.value },
                                showMiniPlayer = { showMenu },
                                closeSheet = { scope.launch { sheetProgress.animateTo(0f, animationSpec = navSpec) } }
                            ) {
                                nowPageNowPlaying.value = it
                            }
                        }
                    }

                    // 迷你播放状态
                    YosWrapper {
                        if (showMenu) {
                            YosWrapper {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                            this.alpha = (1f - sheetState.progress / 0.22f).coerceIn(0f, 1f)
                                        }
                                        // 传统模式画纯色卡片；液态玻璃模式由外层 Box 的 morphingLiquidGlass 统一绘制与裁剪
                                        .then(
                                            if (useGlassMiniPlayer) {
                                                Modifier
                                            } else {
                                                Modifier.drawBehind {
                                                    val horizBounds = bounds(size.width, sheetState.progress)
                                                    drawRect(
                                                        color = navigationColors?.background(baseCard, card = true) ?: baseCard,
                                                        topLeft = Offset(horizBounds.startInset, 0f),
                                                        size = Size(horizBounds.width, size.height)
                                                    )
                                                }
                                            }
                                        )
                                ) {
                                    // The mini artwork endpoint stays fixed during sheet expansion.
                                    // Only dock travel changes its resting position.
                                    val swipeOffsetX = remember { Animatable(0f) }
                                    val swipeMaxPx = with(density) { 72.dp.toPx() }
                                    val swipeWanderRightMaxPx = with(density) { 18.dp.toPx() }
                                    val swipeThresholdPx = with(density) { 52.dp.toPx() }
                                    val swipeVelocityThreshold = 650f * density.density
                                    val swipeDragState = rememberDraggableState { delta ->
                                        val isWander = MediaController.wanderMode.value
                                        val maxRight = if (isWander) swipeWanderRightMaxPx else swipeMaxPx
                                        val next = (swipeOffsetX.value + delta * 0.65f).coerceIn(-swipeMaxPx, maxRight)
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            swipeOffsetX.snapTo(next)
                                        }
                                    }
                                    val canSwipeTrack by remember(sheetState) {
                                        derivedStateOf { sheetState.progress < 0.05f }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .layout { measurable, constraints ->
                                                val side = inlineInset(constraints.maxWidth.toFloat()).roundToInt()
                                                val child = measurable.measure(constraints.offset(horizontal = -2 * side))
                                                layout(constraints.maxWidth, child.height) { child.place(side, 0) }
                                            }
                                            .padding(
                                                start = if (isLandscapeNow) landscapeRailInset + SideNavigatorWidth else 0.dp,
                                                end = if (isLandscapeNow) landscapeContentEndInset else 0.dp
                                            )
                                            .height(miniPlayerHeight)
                                            .draggable(
                                                orientation = Orientation.Horizontal,
                                                enabled = canSwipeTrack && MediaController.musicPlaying.value != null,
                                                state = swipeDragState,
                                                onDragStopped = { velocity ->
                                                    val offset = swipeOffsetX.value
                                                    when {
                                                        offset < -swipeThresholdPx || velocity < -swipeVelocityThreshold -> {
                                                            Vibrator.click(context)
                                                            MediaController.skipToNext()
                                                        }
                                                        !MediaController.wanderMode.value &&
                                                            (offset > swipeThresholdPx || velocity > swipeVelocityThreshold) -> {
                                                            Vibrator.click(context)
                                                            MediaController.skipToPrevious()
                                                        }
                                                    }
                                                    scope.launch {
                                                        swipeOffsetX.animateTo(
                                                            0f,
                                                            spring(dampingRatio = 0.78f, stiffness = 480f)
                                                        )
                                                    }
                                                }
                                            )
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = {
                                                    scope.launch {
                                                        sheetProgress.animateTo(
                                                            1f,
                                                            animationSpec = playerOpenSpec
                                                        )
                                                    }
                                                })
                                    ) {
                                        Row(
                                            Modifier
                                                .height(miniPlayerHeight)
                                                .fillMaxWidth()
                                                .padding(
                                                    start = if (useGlassMiniPlayer) rememberAdaptive(20) else 10.dp,
                                                    end = if (useGlassMiniPlayer) rememberAdaptive(14) else 10.dp
                                                )
                                        ) {
                                            Row(
                                                Modifier
                                                    .height(miniPlayerHeight)
                                                    .weight(1f)
                                                    .graphicsLayer {
                                                        translationX = swipeOffsetX.value * 0.55f
                                                    },
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val thumbSize = rememberAdaptive(if (useGlassMiniPlayer) 37 else 47)
                                                YosWrapper {
                                                    Spacer(
                                                        Modifier
                                                            .size(thumbSize)
                                                            .onGloballyPositioned {
                                                                artworkBridge.record(MINI_ARTWORK_ENDPOINT, it)
                                                            }
                                                    )
                                                }
                                                val currentTrack = MediaController.musicPlaying.value
                                                val artistSubtitle = currentTrack?.artistsName?.takeIf { it.isNotBlank() }
                                                Column(
                                                    Modifier.padding(
                                                        start = 10.dp,
                                                        end = 6.dp
                                                    )
                                                ) {
                                                    Text(
                                                        text = currentTrack?.title ?: defaultTitle,
                                                        fontWeight = if (useGlassMiniPlayer) FontWeight.SemiBold else FontWeight.Medium,
                                                        fontSize = if (useGlassMiniPlayer) 15.sp else 16.sp,
                                                        lineHeight = if (useGlassMiniPlayer) 17.sp else 16.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        color = palette.ink
                                                    )
                                                    if (useGlassMiniPlayer && artistSubtitle != null) {
                                                        Text(
                                                            text = artistSubtitle,
                                                            fontWeight = FontWeight.Normal,
                                                            fontSize = 12.5.sp,
                                                            lineHeight = 14.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            color = palette.ink,
                                                            modifier = Modifier.alpha(0.62f)
                                                        )
                                                    }
                                                }
                                            }
                                            Row(
                                                Modifier
                                                    .fillMaxHeight()
                                                    .padding(end = if (useGlassMiniPlayer) 4.dp else 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(rememberAdaptive(34))
                                                        .clickable(
                                                            interactionSource = remember { MutableInteractionSource() },
                                                            indication = UnboundedRippleIndication,
                                                            onClick = {
                                                                Vibrator.click(context)
                                                                val mc = MediaController.commandPlayer()
                                                                val shouldPause = isPlaying.value || MediaViewModelObject.isBuffering.value
                                                                if (shouldPause) {
                                                                    if (mc != null) mc.fadePause() else isPlaying.value = false
                                                                } else if (mc != null && mc.mediaItemCount > 0) {
                                                                    mc.fadePlay()
                                                                } else {
                                                                    isPlaying.value = false
                                                                }
                                                            }),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    if (MediaViewModelObject.isBuffering.value) {
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(22.dp),
                                                            color = palette.ink,
                                                            strokeWidth = 2.dp
                                                        )
                                                    } else AnimatedContent(
                                                        targetState = isPlaying.value,
                                                        transitionSpec = {
                                                            (scaleIn(initialScale = 0.3f) + fadeIn()).togetherWith(
                                                                scaleOut(targetScale = 0.3f) + fadeOut()
                                                            )
                                                        }) {
                                                        if (it) {
                                                            Icon(
                                                                painterResource(id = R.drawable.ic_nowplaying_mp_pause),
                                                                contentDescription = "Pause",
                                                                modifier = Modifier.fillMaxSize(),
                                                                tint = palette.ink
                                                            )
                                                        } else {
                                                            Icon(
                                                                painterResource(id = R.drawable.ic_nowplaying_mp_play),
                                                                contentDescription = "Play",
                                                                modifier = Modifier.fillMaxSize(),
                                                                tint = palette.ink
                                                            )
                                                        }
                                                    }
                                                }
                                                Row(
                                                    Modifier.layout { measurable, constraints ->
                                                        val next = measurable.measure(constraints)
                                                        val fraction = if (isLandscapeNow) 1f else 1f - dock.insetFraction
                                                        layout((next.width * fraction).roundToInt(), next.height) {
                                                            if (fraction > 0.001f) {
                                                                next.placeWithLayer(0, 0) {
                                                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                                                    scaleX = fraction
                                                                    scaleY = fraction
                                                                    alpha = fraction
                                                                }
                                                            }
                                                        }
                                                    }
                                                ) {
                                                    Spacer(modifier = Modifier.width(18.dp))
                                                    Box(
                                                        modifier = Modifier
                                                            .size(rememberAdaptive(36))
                                                            .clickable(
                                                                interactionSource = remember { MutableInteractionSource() },
                                                                indication = UnboundedRippleIndication,
                                                                onClick = {
                                                                    Vibrator.click(context)
                                                                    MediaController.skipToNext()
                                                                }),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            painterResource(id = R.drawable.ic_nowplaying_mp_fforward),
                                                            contentDescription = "Next",
                                                            modifier = Modifier.fillMaxSize(),
                                                            tint = palette.ink
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    PlayerArtworkBridgeOverlay(
                        artworkBridge, playerArtwork,
                        destination = { artworkBridge.expandedEndpoint },
                        modifier = Modifier.fillMaxSize()
                    )
                    }

                }
            }
        }
    }
}


