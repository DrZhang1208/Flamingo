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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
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
import yos.music.liquidglass.liquidGlass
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
 * 解析几何胶囊轮廓：仅在完全收起的 50% 胶囊静止态（r = h/2，此时超椭圆曲率指数退化为 n = 0 标准半圆）
 * 直接返回 [Outline.Rounded]，启用 Android HWUI RenderNode 硬件解析抗锯齿圆角裁剪，
 * 彻底消除 G2 超椭圆在 r = h/2 极限半径下因切线延伸 > h/2 自交产生的两侧竖线；
 * 一旦进入展开/收起过渡动画，由 [buildAdaptiveMiniPlayerShape] 平滑切回 [YosRoundedCornerShape] G2 连续平滑圆角。
 */
private class AnalyticSheetCapsuleShape(
    private val cornerRadiusPx: Float,
    private val rectWidth: Float,
    private val rectHeight: Float,
    private val offsetX: Float = 0f
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = rectWidth.coerceAtLeast(0f)
        val h = rectHeight.coerceAtLeast(0f)
        val r = cornerRadiusPx.coerceIn(0f, minOf(w, h) * 0.5f)
        return Outline.Rounded(
            RoundRect(
                left = offsetX,
                top = 0f,
                right = offsetX + w,
                bottom = h,
                cornerRadius = CornerRadius(r, r)
            )
        )
    }
}

/**
 * 自适应平滑圆角形状：
 * - `YosRoundedCornerShape` 的 G2 连续曲率切线延伸长度为 `p7(n) * r`（`p7(0) = 1.0`，`p7(0.5) ≈ 2.0125`）。
 * - 收起静止态（`r = h/2`，`ratio = 1.0`）时 `smoothN = 0`，使用 [AnalyticSheetCapsuleShape] 保证两侧半圆零竖线；
 * - 展开动画一开始（高度增长使 `ratio > 1.01`），`smoothN` 在前 ~3.5% 行程内连续过渡至完整的 `n = 0.5f`，
 *   整个展开与收起动画全程呈现原汁原味的 Flamingo G2 平滑圆角（绝无生硬圆弧角）。
 */
private fun buildAdaptiveMiniPlayerShape(
    radiusPx: Float,
    currentW: Float,
    currentH: Float,
    railInset: Float,
    density: Density
): Shape {
    val w = currentW.coerceAtLeast(0f)
    val h = currentH.coerceAtLeast(0f)
    val halfMin = minOf(w, h) * 0.5f
    val r = radiusPx.coerceIn(0f, halfMin)
    val ratio = halfMin / maxOf(r, 1e-3f)
    val smoothN = (0.5f * ((ratio - 1f) / 1.025f)).coerceIn(0f, 0.5f)
    return if (smoothN < 0.005f) {
        AnalyticSheetCapsuleShape(
            cornerRadiusPx = r,
            rectWidth = w,
            rectHeight = h,
            offsetX = railInset
        )
    } else {
        YosRoundedCornerShape(
            roundSize = with(density) { r.toDp() },
            n = smoothN,
            mSize = Size(width = w, height = h),
            mOffset = Offset(railInset, 0f)
        )
    }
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
    val progress: Float
        get() = sheetProgress.value.coerceIn(0f, 1f)
    val menuAlpha: Float
        get() = 1f - progress
    val mainContainerCardScale: Float
        get() = 0.9f + (0.1f * menuAlpha)
    val thisShowCorner: Boolean
        get() = progress > 0f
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

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged {
                    if (it.height > 0 && parentHeight.intValue != it.height) {
                        parentHeight.intValue = it.height
                    }
                }
                .graphicsLayer {
                    // 液态玻璃模式：收起态左右精确留出 18dp 悬浮边距，与下方 LiquidGlassBottomDock 完全左右对齐；
                    // 竖屏收起态底部紧贴底栏胶囊上方 8dp 间距，呈现 iOS 26 Apple Music 双层悬浮胶囊叠放布局
                    val collapsedScale = if (useGlassOuter && !isLandscapeNow && size.width > 1f) {
                        ((size.width - 36.dp.toPx()) / size.width).coerceIn(0.84f, 0.96f)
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
                val collapsedPillCornerDp = remember(miniPlayerHeight) {
                    (miniPlayerHeight.value * 0.5f + 1f).toInt().coerceAtLeast(28)
                }
                val miniGlassShape = remember { RoundedCornerShape(50) }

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

                // 液态玻璃收起态外侧悬浮阴影：纯绘制层（无指针拦截）并与 Surface 共享完全一致的
                // translationY 与解析胶囊 RoundRect（避免超椭圆自交产生两侧竖线），既不穿透内部也不阻挡下方底栏点击
                val showMiniShadow by remember(useGlassMiniPlayer, sheetState) {
                    derivedStateOf { useGlassMiniPlayer && sheetState.progress < 0.14f }
                }
                if (showMiniShadow) {
                    androidx.compose.runtime.key(
                        isLandscapeNow,
                        landscapeRailInset,
                        landscapeContentEndInset,
                        miniPlayerHeightPx,
                        isDark
                    ) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationY = (size.height - miniPlayerHeightPx) * (1f - sheetState.progress)
                            }
                            .drawWithCache {
                                val blurPx = 14.dp.toPx()
                                val offsetY = 4.dp.toPx()
                                val reach = blurPx * 2.5f + offsetY
                                val shadowPaint = Paint().asFrameworkPaint().apply {
                                    isAntiAlias = true
                                    style = android.graphics.Paint.Style.FILL
                                    maskFilter = android.graphics.BlurMaskFilter(
                                        blurPx,
                                        android.graphics.BlurMaskFilter.Blur.NORMAL
                                    )
                                }
                                val restingRailInset = if (isLandscapeNow) {
                                    (landscapeRailInset + SideNavigatorWidth).toPx()
                                } else {
                                    0f
                                }
                                val restingEndInset = if (isLandscapeNow) {
                                    landscapeContentEndInset.toPx()
                                } else {
                                    0f
                                }
                                val restingBounds = computeMiniPlayerHorizontalBounds(
                                    totalWidth = size.width,
                                    isLandscape = isLandscapeNow,
                                    restingStartInset = restingRailInset,
                                    restingEndInset = restingEndInset,
                                    progress = 0f
                                )
                                val restingW = restingBounds.width
                                val restingH = miniPlayerHeightPx.coerceAtLeast(0f)
                                val collapsedOutline = buildAdaptiveMiniPlayerShape(
                                    radiusPx = (miniPlayerHeightPx * 0.5f).coerceIn(0f, minOf(restingW, restingH) * 0.5f),
                                    currentW = restingW,
                                    currentH = restingH,
                                    railInset = restingBounds.startInset,
                                    density = this
                                ).createOutline(size, layoutDirection, this)
                                val collapsedShapePath = Path().apply { addOutline(collapsedOutline) }
                                val collapsedOutsideMask = Path().apply {
                                    fillType = PathFillType.EvenOdd
                                    addRect(Rect(-reach, -reach, size.width + reach, restingH + reach))
                                    addPath(collapsedShapePath)
                                }
                                val morphShapePath = Path()
                                val morphOutsideMask = Path().apply { fillType = PathFillType.EvenOdd }
                                val baseAlpha = if (isDark) 0.24f else 0.08f
                                onDrawBehind {
                                    val p = sheetState.progress
                                    val shadowFade = (1f - (p / 0.14f)).coerceIn(0f, 1f)
                                    val shadowAlpha = baseAlpha * shadowFade
                                    if (shadowAlpha <= 0.002f) return@onDrawBehind
                                    val activeShapePath: Path
                                    val activeOutsideMask: Path
                                    if (p <= 0.0001f) {
                                        activeShapePath = collapsedShapePath
                                        activeOutsideMask = collapsedOutsideMask
                                    } else {
                                        val morphBounds = computeMiniPlayerHorizontalBounds(
                                            totalWidth = size.width,
                                            isLandscape = isLandscapeNow,
                                            restingStartInset = restingRailInset,
                                            restingEndInset = restingEndInset,
                                            progress = p
                                        )
                                        val currentW = morphBounds.width
                                        val currentH = (miniPlayerHeightPx + (size.height - miniPlayerHeightPx) * p)
                                            .coerceAtLeast(0f)
                                        val collapsedRadiusPx = miniPlayerHeightPx * 0.5f
                                        val expandedRadiusPx = sheetState.screenCorner.dp.toPx()
                                        val radiusPx = (collapsedRadiusPx + (expandedRadiusPx - collapsedRadiusPx) * p)
                                            .coerceIn(0f, minOf(currentW, currentH) * 0.5f)
                                        val outline = buildAdaptiveMiniPlayerShape(
                                            radiusPx = radiusPx,
                                            currentW = currentW,
                                            currentH = currentH,
                                            railInset = morphBounds.startInset,
                                            density = this
                                        ).createOutline(size, layoutDirection, this)
                                        morphShapePath.reset()
                                        morphShapePath.addOutline(outline)
                                        morphOutsideMask.reset()
                                        morphOutsideMask.fillType = PathFillType.EvenOdd
                                        morphOutsideMask.addRect(Rect(-reach, -reach, size.width + reach, currentH + reach))
                                        morphOutsideMask.addPath(morphShapePath)
                                        activeShapePath = morphShapePath
                                        activeOutsideMask = morphOutsideMask
                                    }
                                    shadowPaint.color = Color.Black.copy(alpha = shadowAlpha).toArgb()
                                    clipPath(activeOutsideMask) {
                                        drawIntoCanvas { canvas ->
                                            canvas.nativeCanvas.save()
                                            canvas.nativeCanvas.translate(0f, offsetY)
                                            canvas.nativeCanvas.drawPath(activeShapePath.asAndroidPath(), shadowPaint)
                                            canvas.nativeCanvas.restore()
                                        }
                                    }
                                }
                            }
                    )
                    }
                }

                Surface(
                    modifier = Modifier.graphicsLayer {
                        translationY =
                            ((size.height - miniPlayerHeightPx) * (1 - sheetState.progress))

                        // 横屏让位侧栏与右缘安全区：左右边距均随展开平滑收拢到 0，
                        // 与竖屏共用同一套逐帧变形形状（纯绘制相位，零重排）
                        val horizBounds = computeMiniPlayerHorizontalBounds(
                            totalWidth = size.width,
                            isLandscape = isLandscapeNow,
                            restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                            restingEndInset = landscapeContentEndInset.toPx(),
                            progress = sheetState.progress
                        )

                        if (sheetState.barShowCorner) {
                            val currentW = horizBounds.width
                            val currentH = miniPlayerHeightPx + (size.height - miniPlayerHeightPx) * sheetState.progress
                            shape = if (useGlassMiniPlayer) {
                                val collapsedRadiusPx = miniPlayerHeightPx * 0.5f
                                val expandedRadiusPx = sheetState.screenCorner.dp.toPx()
                                val radiusPx = collapsedRadiusPx + (expandedRadiusPx - collapsedRadiusPx) * sheetState.progress
                                buildAdaptiveMiniPlayerShape(
                                    radiusPx = radiusPx,
                                    currentW = currentW,
                                    currentH = currentH,
                                    railInset = horizBounds.startInset,
                                    density = this
                                )
                            } else {
                                YosRoundedCornerShape(
                                    roundSize = sheetState.barShapeValue.dp,
                                    mSize = Size(width = currentW, height = currentH),
                                    mOffset = Offset(horizBounds.startInset, 0f)
                                )
                            }
                            val hwShadowFactor = if (useGlassMiniPlayer) {
                                ((sheetState.progress - 0.14f) / 0.18f).coerceIn(0f, 1f)
                            } else {
                                1f
                            }
                            shadowElevation = miniPlayerShadow * hwShadowFactor
                            spotShadowColor = Color.Black.copy(alpha = 0.2f * hwShadowFactor)
                        }
                    }
                        // 必须始终在 barShowCorner 时保持 clip = true 与高度 = miniPlayerHeightPx 的解析圆角轮廓：
                        // 1) Outline.Rounded 走 HWUI RenderNode 硬件解析抗锯齿裁剪，胶囊两侧半圆平滑无竖线；
                        // 2) Compose 指针命中测试（isInLayer）依赖 clip = true 将全屏高 Surface 的触摸热区
                        //    严格限制在迷你播放条高度内，确保下方 Tab 底栏 100% 正常响应点击与滑动。
                        .graphicsLayer {
                            if (sheetState.barShowCorner) {
                                val p = sheetState.progress
                                // 静止收起/展开态使用 Auto 避免全屏 Surface 常驻离屏纹理，
                                // 仅在形变过渡期开启 Offscreen。
                                compositingStrategy = if (p > 0f && p < 1f) {
                                    CompositingStrategy.Offscreen
                                } else {
                                    CompositingStrategy.Auto
                                }
                                clip = true
                                val horizBounds = computeMiniPlayerHorizontalBounds(
                                    totalWidth = size.width,
                                    isLandscape = isLandscapeNow,
                                    restingStartInset = (landscapeRailInset + SideNavigatorWidth).toPx(),
                                    restingEndInset = landscapeContentEndInset.toPx(),
                                    progress = p
                                )
                                val currentW = horizBounds.width
                                val currentH = miniPlayerHeightPx + (size.height - miniPlayerHeightPx) * p
                                shape = if (useGlassMiniPlayer) {
                                    val collapsedRadiusPx = miniPlayerHeightPx * 0.5f
                                    val expandedRadiusPx = sheetState.screenCorner.dp.toPx()
                                    val radiusPx = collapsedRadiusPx + (expandedRadiusPx - collapsedRadiusPx) * p
                                    buildAdaptiveMiniPlayerShape(
                                        radiusPx = radiusPx,
                                        currentW = currentW,
                                        currentH = currentH,
                                        railInset = horizBounds.startInset,
                                        density = this
                                    )
                                } else {
                                    YosRoundedCornerShape(
                                        roundSize = sheetState.barShapeValue.dp,
                                        mSize = Size(width = currentW, height = currentH),
                                        mOffset = Offset(horizBounds.startInset, 0f)
                                    )
                                }
                            } else {
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                clip = false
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

                    // NowPlaying：保持常驻布局以提供封面共享过渡锚点与歌词预热，
                    // 收起态及初段微距拖动（progress <= 0.06f）下严格保持 alpha = 0f，彻底杜绝任何底层深色背景外露
                    YosWrapper {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    if (useGlassMiniPlayer) {
                                        val npAlpha = ((sheetState.progress - 0.06f) / 0.24f).coerceIn(0f, 1f)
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
                                showMiniPlayer = { sheetState.showMenu },
                                closeSheet = { scope.launch { sheetProgress.animateTo(0f, animationSpec = navSpec) } }
                            ) {
                                nowPageNowPlaying.value = it
                            }
                        }
                    }

                    // 迷你播放状态
                    YosWrapper {
                        val showMenu by remember(sheetState) { derivedStateOf { sheetState.showMenu } }
                        if (showMenu) {
                            YosWrapper {
                                val showMiniGlass by remember(glassEnabled, glassBackdropState, sheetState) {
                                    derivedStateOf {
                                        glassEnabled && glassBackdropState != null &&
                                            (1f - 4f * sheetState.progress) > 0.01f
                                    }
                                }
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                            this.alpha = (1f - 4f * sheetState.progress).coerceIn(0f, 1f)
                                        }
                                        // 传统模式画纯色卡片；液态玻璃模式由下方独立玻璃层精确跟随 Surface 展开轮廓，
                                        // 展开过程中随 miniFade 平滑退化，无缝交棒给 NowPlaying
                                        .then(
                                            if (glassEnabled && glassBackdropState != null) {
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
                                    val p = sheetState.progress
                                    val parentHeightDp = with(density) { parentHeight.intValue.toDp() }
                                    val morphGlassHeight = if (useGlassMiniPlayer && parentHeight.intValue > 0 && p > 0.001f) {
                                        miniPlayerHeight + (parentHeightDp - miniPlayerHeight) * p
                                    } else {
                                        miniPlayerHeight
                                    }
                                    val morphGlassShape = if (useGlassMiniPlayer && p > 0.008f) {
                                        RoundedCornerShape(
                                            lerp(collapsedPillCornerDp, sheetState.screenCorner, p).dp
                                        )
                                    } else {
                                        miniGlassShape
                                    }
                                    val morphStartPad = if (isLandscapeNow) {
                                        (landscapeRailInset + SideNavigatorWidth) * (1f - p)
                                    } else {
                                        0.dp
                                    }
                                    val morphEndPad = if (isLandscapeNow) {
                                        landscapeContentEndInset * (1f - p)
                                    } else {
                                        0.dp
                                    }
                                    if (showMiniGlass && glassBackdropState != null) {
                                        // 玻璃底板与外层 Surface/阴影共享同一左右缩进与高度变形，
                                        // 彻底消除横屏静止及展开过渡时的双胶囊错位
                                        Spacer(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = morphStartPad, end = morphEndPad)
                                                .height(morphGlassHeight)
                                                .liquidGlass(
                                                    backdrop = glassBackdropState,
                                                    style = miniGlassStyle,
                                                    shape = morphGlassShape
                                                )
                                        )
                                    }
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


