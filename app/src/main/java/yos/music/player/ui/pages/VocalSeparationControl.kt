package yos.music.player.ui.pages

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import yos.music.player.R
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.logic.mss.VocalSeparationController
import yos.music.player.logic.mss.VocalSeparationStatus
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.widgets.toolButtonHazeStyle

@Composable
internal fun VocalSeparationControl(
    context: Context,
    onSlider: () -> Unit,
    modifier: Modifier = Modifier,
    // 播放页背景的 haze 源：控件实时模糊其背后的背景
    hazeState: HazeState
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
    val everAvailable = remember { mutableStateOf(false) }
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

    Box(
        modifier = modifier
            .width(controlWidth)
            .height(controlHeight)
            // 实时磨砂底：haze 模糊播放页背景，绘制在最底层。
            // 离屏层让形状外圈的 Clear 抠剪只作用于本控件，不穿到页面背景
            .then(toolButtonHazeStyle(hazeState))
            // 两个属性合并到同一图层，少一次合成节点
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = controlAlpha
            }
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
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(liquidFraction.value.coerceIn(0f, 1f))
                .align(Alignment.BottomCenter)
                .graphicsLayer { alpha = liquidAlpha.value }
                .background(Color.White.copy(alpha = 0.92f))
        )
        Icon(
            painter = painterResource(R.drawable.ic_nowplaying_vocal),
            contentDescription = stringResource(R.string.now_playing_mss_toggle),
            tint = Color.White,
            modifier = Modifier
                .padding(bottom = 3.dp)
                .size((28f * controlScale).dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    // The same fill boundary clips a second tint of the icon:
                    // White above the liquid; black contributes no colour through
                    // the parent's additive layer, revealing the page within it.
                    val fillTop = controlHeight.toPx() * (1f - liquidFraction.value.coerceIn(0f, 1f))
                    val iconTop = controlHeight.toPx() - 3.dp.toPx() - size.height
                    val localFillTop = (fillTop - iconTop).coerceIn(0f, size.height)
                    clipRect(top = localFillTop) {
                        drawRect(
                            color = lerp(Color.White, Color.Black, liquidAlpha.value.coerceIn(0f, 1f)),
                            blendMode = BlendMode.SrcIn
                        )
                    }
                }
        )
    }
}
