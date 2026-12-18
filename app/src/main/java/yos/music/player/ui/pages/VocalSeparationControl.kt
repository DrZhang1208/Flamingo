package yos.music.player.ui.pages

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.logic.mss.VocalSeparationController
import yos.music.player.logic.mss.VocalSeparationStatus
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.widgets.toolButtonGlassModifier

@Composable
internal fun VocalSeparationControl(
    context: Context,
    onSlider: () -> Unit,
    modifier: Modifier = Modifier,
    // 播放页背景的 haze 源与液态玻璃源：控件实时折射/模糊其背后的背景
    hazeState: HazeState? = null,
    glassBackdropState: LiquidGlassBackdropState? = null
) {
    val state by VocalSeparationController.state.collectAsState()
    val failureText = stringResource(R.string.now_playing_mss_failed)
    val unavailableText = stringResource(R.string.now_playing_mss_unavailable)

    LaunchedEffect(state.status) {
        if (state.status == VocalSeparationStatus.FAILED) {
            Toast.makeText(context, failureText, Toast.LENGTH_SHORT).show()
        }
    }

    val density = LocalDensity.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val expansion = remember { Animatable(if (state.enabled) 1f else 0f) }
    val liquidFraction = remember {
        Animatable(if (state.enabled) state.selectedGain else 1f)
    }
    val liquidAlpha = remember { Animatable(if (state.enabled) 1f else 0f) }
    val selectedGainState = rememberUpdatedState(state.selectedGain)

    // H1 in the APK deliberately sequences these three values. Opening first
    // grows the control while the fill fades in, then lowers the liquid;
    // closing fills it, fades it out, and only then collapses the control.
    LaunchedEffect(state.enabled) {
        if (state.enabled) {
            liquidFraction.snapTo(1f)
            launch {
                liquidAlpha.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 240)
                )
            }
            expansion.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 250f)
            )
            liquidFraction.animateTo(
                targetValue = selectedGainState.value,
                animationSpec = tween(durationMillis = 520)
            )
        } else {
            liquidFraction.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 520)
            )
            liquidAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 240)
            )
            expansion.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 250f)
            )
        }
    }
    LaunchedEffect(state.enabled, state.selectedGain) {
        if (state.enabled && expansion.value >= 0.999f) {
            liquidFraction.snapTo(state.selectedGain)
        }
    }
    val controlScale by animateFloatAsState(
        targetValue = if (pressed && !state.enabled) 1.35f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 200f),
        label = "MssControlScale"
    )
    // 切歌过渡期播放器重建会让 available 短暂回落——可用过一次就粘性保持显示，
    // 控件不再熄灭重现；从未可用的设备仍然隐藏
    val everAvailable = remember { mutableStateOf(state.available) }
    LaunchedEffect(state.available) {
        if (state.available) everAvailable.value = true
    }
    val controlAlpha by animateFloatAsState(
        targetValue = if (everAvailable.value) 1f else 0f,
        animationSpec = spring(dampingRatio = 1f, stiffness = 405f),
        label = "MssControlVisibility"
    )
    // 140dp 手指行程走完 0..1 全量：降低拖动灵敏度
    val adjustmentRangePx = with(density) { 140.dp.toPx() }
    // 拖动音量时高宽一起增大、松手弹回；仅开启不改变尺寸
    val draggingGain = remember { mutableStateOf(false) }
    val dragActive = remember { Animatable(0f) }
    LaunchedEffect(draggingGain.value) {
        dragActive.animateTo(
            targetValue = if (draggingGain.value) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f)
        )
    }
    // 按压缩放走布局尺寸而非 graphicsLayer：玻璃层（haze 玻璃+圆角 mask）在
    // 缩放层之外，graphicsLayer 放大只会让内容溢出不动的玻璃边界，边缘横切一刀；
    // 布局驱动则玻璃/镂空/图标三层同帧同步缩放
    val controlHeight = ((34f + 60f * expansion.value.coerceIn(0f, 1f) + 24f * dragActive.value) * controlScale).dp
    val controlWidth = ((34f + 12f * dragActive.value) * controlScale).dp
    // The continuous corner reaches beyond its nominal radius. 10dp keeps
    // adjacent curves apart even in the 34dp square before expansion.
    val smoothShape = remember { YosRoundedCornerShape(roundSize = 10.dp) }

    val toggleDescription = stringResource(R.string.now_playing_mss_toggle)

    Box(
        modifier = modifier
            .width(controlWidth)
            .height(controlHeight)
            // 离屏合成 + alpha 作用于整体控件（含内部 haze 玻璃底），不可用时完全隐身不留空框
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = controlAlpha
            }
            .semantics { contentDescription = toggleDescription }
            .drawWithCache {
                val outline = smoothShape.createOutline(size, layoutDirection, this)
                // Cut the inverse path from the isolated additive layer. This
                // antialiased mask never switches to a hardware round-rect
                // outline while pressed, fading, expanding or collapsing.
                val outside = Path().apply {
                    fillType = PathFillType.EvenOdd
                    // The mask's outer edge must lie beyond the filled rectangle.
                    // Coincident antialiased edges leave a rectangular hairline
                    // at fractional screen positions / animated press scales.
                    val maskOutset = 4.dp.toPx()
                    addRect(
                        Rect(
                            -maskOutset,
                            -maskOutset,
                            size.width + maskOutset,
                            size.height + maskOutset
                        )
                    )
                    if (outline is Outline.Generic) addPath(outline.path)
                    else reset() // A zero-sized entrance frame has no visible corner to mask.
                }
                onDrawWithContent {
                    drawContent()
                    drawPath(outside, Color.Transparent, blendMode = BlendMode.Clear)
                }
            }
            .pointerInput(state.available, state.enabled) {
                if (!state.available || !state.enabled) return@pointerInput
                var dragGain = selectedGainState.value
                detectVerticalDragGestures(
                    onDragStart = {
                        dragGain = selectedGainState.value
                        draggingGain.value = true
                    },
                    onDragEnd = { draggingGain.value = false },
                    onDragCancel = { draggingGain.value = false },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragGain = (dragGain - dragAmount / adjustmentRangePx).coerceIn(0f, 1f)
                        VocalSeparationController.setSelectedGain(dragGain)
                        onSlider()
                    }
                )
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                if (state.available) {
                    VocalSeparationController.toggle()
                    onSlider()
                    Vibrator.click(context)
                } else {
                    Toast.makeText(context, unavailableText, Toast.LENGTH_SHORT).show()
                }
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        val fillFrac = liquidFraction.value.coerceIn(0f, 1f)
        val liqAlpha = liquidAlpha.value.coerceIn(0f, 1f)
        val iconSizePx = with(density) { (28f * controlScale).dp.toPx() }
        val bottomPadPx = with(density) { 3.dp.toPx() }
        val vocalPainter = painterResource(R.drawable.ic_nowplaying_vocal)

        // 实时磨砂底放在子节点，随父图层 alpha 淡入，并在高光液体覆盖区域按 liqAlpha 淡出，
        // 使激活状态高光处的麦克风镂空直接透出流动背景而非灰暗磨砂底
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (liqAlpha > 0f && fillFrac > 0f) {
                        val fillTop = size.height * (1f - fillFrac)
                        drawRect(
                            color = Color.Black.copy(alpha = liqAlpha),
                            topLeft = Offset(0f, fillTop),
                            size = Size(size.width, size.height - fillTop),
                            blendMode = BlendMode.DstOut
                        )
                    }
                }
                .then(toolButtonGlassModifier(hazeState, glassBackdropState, smoothShape))
        )

        // 前景层（离屏）：白色液体填充 + 麦克风 DstOut 镂空 + 液体上方白色麦克风（及过渡期交叉淡入）
        Canvas(Modifier.fillMaxSize()) {
            val fillTop = size.height * (1f - fillFrac)
            val iconLeft = (size.width - iconSizePx) / 2f
            val iconTop = size.height - bottomPadPx - iconSizePx
            val bounds = Rect(0f, 0f, size.width, size.height)

            if (liqAlpha > 0f && fillFrac > 0f) {
                drawContext.canvas.saveLayer(bounds, Paint())
                drawRect(
                    color = Color.White.copy(alpha = 0.92f * liqAlpha),
                    topLeft = Offset(0f, fillTop),
                    size = Size(size.width, size.height - fillTop)
                )
                drawContext.canvas.saveLayer(bounds, Paint().apply { blendMode = BlendMode.DstOut })
                translate(left = iconLeft, top = iconTop) {
                    with(vocalPainter) {
                        draw(
                            size = Size(iconSizePx, iconSizePx),
                            alpha = liqAlpha,
                            colorFilter = ColorFilter.tint(Color.White)
                        )
                    }
                }
                drawContext.canvas.restore()
                drawContext.canvas.restore()
            }

            // 液体线以上的图标保持纯白；液体线以下在 liqAlpha 过渡期间平滑淡出白图标、淡入镂空
            clipRect(bottom = fillTop) {
                translate(left = iconLeft, top = iconTop) {
                    with(vocalPainter) {
                        draw(
                            size = Size(iconSizePx, iconSizePx),
                            colorFilter = ColorFilter.tint(Color.White)
                        )
                    }
                }
            }
            if (liqAlpha < 1f && fillFrac > 0f) {
                clipRect(top = fillTop) {
                    translate(left = iconLeft, top = iconTop) {
                        with(vocalPainter) {
                            draw(
                                size = Size(iconSizePx, iconSizePx),
                                alpha = 1f - liqAlpha,
                                colorFilter = ColorFilter.tint(Color.White)
                            )
                        }
                    }
                }
            }
        }
    }
}
