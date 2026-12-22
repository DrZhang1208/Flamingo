@file:OptIn(ExperimentalSharedTransitionApi::class)
@file:Suppress("DEPRECATION")

package yos.music.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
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
    progress: Float
): MiniPlayerHorizontalBounds {
    if (!isLandscape) {
        return MiniPlayerHorizontalBounds(
            startInset = 0f,
            endInset = 0f,
            width = totalWidth.coerceAtLeast(0f)
        )
    }
    val factor = (1f - progress.coerceIn(0f, 1f))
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
    val miniInteractionSource = MutableInteractionSource()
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

@Composable
internal fun MiniPlayerOverlay(
    sheetState: PlayerSheetState,
    showNowPlaying: State<Boolean>,
    nowPageNowPlaying: MutableState<String>,
    miniPlayerHeight: Dp,
    bottomBarHeightPx: Int,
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

    // 播放条&播放界面
    YosWrapper {
        // 竖屏等底栏完成首次测量（translationY 需要它的真实高度）；
        // 横屏下 height 只有这一门槛用途——侧栏不上报、冷启动横屏
        // 时不能因此把整个播放层跳过（否则要先竖再横才能见迷你条）
        if (!isLandscapeNow && bottomBarHeightPx == 0) return@YosWrapper

        // 横屏让位侧栏全走绘制相位：播放层布局恒满宽，收起态由
        // Surface 的裁剪形状左缘（railInset，随展开平滑收拢到 0）
        // 与迷你条内容的静态 start padding 共同呈现；动画期零重排，
        // 也没有中点切宽的单帧跳变
        val glassEnabledOuter = LocalLiquidGlassConfig.current.enabled
        val useGlassOuter = glassEnabledOuter && glassBackdropState != null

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
                    val collapsedScale = if (useGlassOuter && !isLandscapeNow && size.width > 1f) {
                        ((size.width - 32.dp.toPx()) / size.width).coerceIn(0.84f, 0.96f)
                    } else {
                        0.93f
                    }
                    val scaleNow = collapsedScale + (1f - collapsedScale) * sheetState.progress
                    this.scaleX = scaleNow
                    this.scaleY = scaleNow
                    this.translationY =
                        if (isLandscapeNow)
                            -10.dp.toPx() * (sheetState.menuAlpha)
                        else if (useGlassOuter)
                            -(bottomBarHeightPx + 8.dp.toPx()) * (sheetState.menuAlpha)
                        else
                            -(bottomBarHeightPx + 10) * (sheetState.menuAlpha)
                    this.transformOrigin = TransformOrigin(0.5f, 1f)
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            YosWrapper {
                val miniPlayerHeightPx = remember(density, miniPlayerHeight) {
                    with(density) {
                        miniPlayerHeight.toPx()
                    }
                }

                val miniPlayerShadow = remember(density) {
                    with(density) {
                        7.5.dp.toPx()
                    }
                }

                val color = Color.White withNight Color(0xFF1C1C1E)
                val isDark = isFlamingoInDarkMode()
                val glassEnabled = LocalLiquidGlassConfig.current.enabled
                val useGlassMiniPlayer = glassEnabled && glassBackdropState != null
                val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
                val miniGlassStyle = remember(isDark, surfaceContainer) {
                    LiquidGlassStyle.pill(isDark, surfaceContainer)
                }
                val miniBaseShadows = remember(isDark) {
                    LiquidGlassShadow.dockShadows(isDark)
                }

                var isUserDragging by remember { mutableStateOf(false) }

                val dragState = rememberDraggableState { delta ->
                    val h = parentHeight.intValue
                    if (h > 0) {
                        isUserDragging = true
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            sheetProgress.snapTo((sheetProgress.value + delta / h).coerceIn(0f, 1f))
                        }
                    }
                }

                // 兜底保护：若三指截屏、边缘返回手势或弹窗打断导致 ACTION_CANCEL 中途取消拖拽，
                // 确保松手静止后 sheetProgress 绝不会停留在 0..1 之间的半展开中间态（避免露出底层背景）
                LaunchedEffect(isUserDragging, sheetProgress.isRunning) {
                    if (!isUserDragging && !sheetProgress.isRunning) {
                        val v = sheetProgress.value
                        if (v > 0f && v < 1f) {
                            sheetProgress.animateTo(
                                targetValue = if (v < 0.5f) 0f else 1f,
                                animationSpec = playerDragSpec
                            )
                        }
                    }
                }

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
                                    val horiz = computeMiniPlayerHorizontalBounds(
                                        totalWidth = boxSize.width,
                                        isLandscape = isLandscapeNow,
                                        restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                        restingEndInset = landscapeContentEndInset.toPx(),
                                        progress = p
                                    )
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
                                    if (p >= 0.92f) 0f else (1f - ((p - 0.55f) / 0.35f).coerceIn(0f, 1f))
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
                                    val horizBounds = computeMiniPlayerHorizontalBounds(
                                        totalWidth = size.width,
                                        isLandscape = isLandscapeNow,
                                        restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                        restingEndInset = landscapeContentEndInset.toPx(),
                                        progress = p
                                    )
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
                                    val horizBounds = computeMiniPlayerHorizontalBounds(
                                        totalWidth = size.width,
                                        isLandscape = isLandscapeNow,
                                        restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                        restingEndInset = landscapeContentEndInset.toPx(),
                                        progress = p
                                    )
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
                                isUserDragging = true
                            },
                            onDragStopped = { velocity ->
                                isUserDragging = false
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
                                            val horiz = computeMiniPlayerHorizontalBounds(
                                                totalWidth = boxSize.width,
                                                isLandscape = isLandscapeNow,
                                                restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                                restingEndInset = landscapeContentEndInset.toPx(),
                                                progress = p
                                            )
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
                                            val collapsedScale = if (!isLandscapeNow && boxSize.width > 1f) {
                                                ((boxSize.width - 32.dp.toPx()) / boxSize.width).coerceIn(0.84f, 0.96f)
                                            } else {
                                                0.93f
                                            }
                                            val scaleNow = collapsedScale + (1f - collapsedScale) * p
                                            val outerTy = if (isLandscapeNow) {
                                                -10.dp.toPx() * (1f - p)
                                            } else {
                                                -(bottomBarHeightPx + 8.dp.toPx()) * (1f - p)
                                            }
                                            val surfaceTy = (boxSize.height - miniPlayerHeightPx) * (1f - p)
                                            val horiz = computeMiniPlayerHorizontalBounds(
                                                totalWidth = boxSize.width,
                                                isLandscape = isLandscapeNow,
                                                restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                                restingEndInset = landscapeContentEndInset.toPx(),
                                                progress = p
                                            )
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
                                        glassAlphaProvider = {
                                            (1f - sheetState.progress / 0.28f).coerceIn(0f, 1f)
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
                                                    val horizBounds = computeMiniPlayerHorizontalBounds(
                                                        totalWidth = size.width,
                                                        isLandscape = isLandscapeNow,
                                                        restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                                        restingEndInset = landscapeContentEndInset.toPx(),
                                                        progress = sheetState.progress
                                                    )
                                                    drawRect(
                                                        color = color,
                                                        topLeft = Offset(horizBounds.startInset, 0f),
                                                        size = Size(horizBounds.width, size.height)
                                                    )
                                                }
                                            }
                                        )
                                ) {
                                    // 迷你条内容行保持静态左右留白，避免展开动画中 MINI_ARTWORK_ENDPOINT 漂移
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(
                                                start = if (isLandscapeNow) landscapeRailInset + SideNavigatorWidth else 0.dp,
                                                end = if (isLandscapeNow) landscapeContentEndInset else 0.dp
                                            )
                                            .height(miniPlayerHeight)
                                            .clickable(
                                                interactionSource = sheetState.miniInteractionSource,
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
                                                    start = if (useGlassMiniPlayer) 13.dp else 10.dp,
                                                    end = if (useGlassMiniPlayer) 14.dp else 10.dp
                                                )
                                        ) {
                                            Row(
                                                Modifier
                                                    .height(miniPlayerHeight)
                                                    .weight(1f),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val thumbSize = rememberAdaptive(if (useGlassMiniPlayer) 40 else 47)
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
                                                        start = if (useGlassMiniPlayer) 11.dp else 10.dp,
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
                                                        color = Color.Black withNight Color.White
                                                    )
                                                    if (useGlassMiniPlayer && artistSubtitle != null) {
                                                        Text(
                                                            text = artistSubtitle,
                                                            fontWeight = FontWeight.Normal,
                                                            fontSize = 12.5.sp,
                                                            lineHeight = 14.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            color = Color.Black withNight Color.White,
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
                                                                val mc = MediaController.mediaControl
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
                                                            color = Color.Black withNight Color.White,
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
                                                                tint = Color.Black withNight Color.White
                                                            )
                                                        } else {
                                                            Icon(
                                                                painterResource(id = R.drawable.ic_nowplaying_mp_play),
                                                                contentDescription = "Play",
                                                                modifier = Modifier.fillMaxSize(),
                                                                tint = Color.Black withNight Color.White
                                                            )
                                                        }
                                                    }
                                                }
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
                                                        tint = Color.Black withNight Color.White
                                                    )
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
                    // 必须条件挂载而非长期驻留 BackHandler(enabled = ...)：
                    // OnBackPressedDispatcher 按注册时间 LIFO 调度，长期驻留的 BackHandler
                    // 即使代码写在后面，也会排在后打开的 NavHost 页面（如编辑信息页）之下。
                    // 仅在 showNowPlaying 为 true 时挂载，保证每次展开播放页都注册到栈顶。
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
                }
            }
        }
    }
}


