package yos.music.player.ui.widgets

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeChild
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight

@Composable
internal fun LyricTranslationButton(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    // 播放页背景的 haze 源（传统模糊降级用）与液态玻璃源
    hazeState: HazeState? = null,
    glassBackdropState: LiquidGlassBackdropState? = null
) {
    val activeProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        label = "TranslationActive"
    )
    val shape = remember { YosRoundedCornerShape(10.dp) }
    val description = stringResource(
        if (checked) R.string.lyric_translation_hide else R.string.lyric_translation_show
    )
    val translatePainter = rememberVectorPainter(Icons.Rounded.Translate)

    Box(
        modifier
            .size(34.dp)
            .clip(shape)
            .semantics { contentDescription = description }
            .toggleable(
                value = checked,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange
            ),
        contentAlignment = Alignment.Center
    ) {
        // 未激活透玻璃层拆为子节点并在激活时淡出，确保 DstOut 镂空直接透出流动背景
        if (activeProgress < 1f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 1f - activeProgress }
                    .then(toolButtonGlassModifier(hazeState, glassBackdropState, shape))
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val iconPx = 22.dp.toPx()
            val left = (size.width - iconPx) / 2f
            val top = (size.height - iconPx) / 2f
            val p = activeProgress.coerceIn(0f, 1f)
            if (p > 0f) {
                val bounds = Rect(0f, 0f, size.width, size.height)
                drawContext.canvas.saveLayer(bounds, Paint())
                drawRect(Color.White.copy(alpha = 0.92f * p))
                drawContext.canvas.saveLayer(bounds, Paint().apply { blendMode = BlendMode.DstOut })
                translate(left = left, top = top) {
                    with(translatePainter) {
                        draw(
                            size = Size(iconPx, iconPx),
                            alpha = p,
                            colorFilter = ColorFilter.tint(Color.White)
                        )
                    }
                }
                drawContext.canvas.restore()
                drawContext.canvas.restore()
            }
            if (p < 1f) {
                translate(left = left, top = top) {
                    with(translatePainter) {
                        draw(
                            size = Size(iconPx, iconPx),
                            alpha = 1f - p,
                            colorFilter = ColorFilter.tint(Color.White)
                        )
                    }
                }
            }
        }
    }
}

/**
 * 歌词工具按钮共用的磨砂材质修饰符：
 * - 播放页按钮不使用液态玻璃特效，统一走 Haze 实时模糊；
 * - 无背景源（如独立组件测试）时回退为 10% 白底。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun toolButtonGlassModifier(
    hazeState: HazeState?,
    glassBackdropState: LiquidGlassBackdropState?,
    shape: Shape = YosRoundedCornerShape(roundSize = 10.dp)
): Modifier {
    if (hazeState != null) {
        return toolButtonHazeStyle(hazeState)
    }
    return Modifier.background(Color.White.copy(alpha = 0.10f), shape)
}

/** 歌词工具按钮共用的磨砂样式：透玻璃——实时模糊按钮背后的播放页背景，
 *  tint 只留一丝保图标可辨，不加噪点，玻璃本身不改变底色。
 *  mask 把玻璃层裁成平滑圆角：haze 玻璃层画在 hazeChild 内部、按钮自身的
 *  clip/Clear 镂空都够不到它（人声控件外层还不能加 clip——会裁掉按压缩放动画），
 *  只能走 hazeChild 的 RenderEffect mask（SRC_IN） */
@Composable
internal fun toolButtonHazeStyle(hazeState: HazeState): Modifier {
    val density = LocalDensity.current
    val mask = remember(density) {
        RoundedMaskBrush(YosRoundedCornerShape(roundSize = 10.dp), density)
    }
    return Modifier.hazeChild(
        hazeState,
        HazeStyle(
            // haze 的 RenderEffect 路径要求垫底色非 Unspecified，否则首绘崩溃；
            // 必须透明：不透明垫底会把 blur 采样超界的小按钮填成直角实色块
            backgroundColor = Color.Transparent,
            blurRadius = 20.dp,
            tint = (Color.White withNight Color.Black).copy(alpha = 0.10f),
            noiseFactor = 0f
        ),
        mask = mask
    )
}

/** 圆角白形 BitmapShader：haze RenderEffect 链的 SRC_IN 遮罩，白=保留 */
private class RoundedMaskBrush(private val shape: Shape, private val density: Density) : ShaderBrush() {

    // 放大动画每帧尺寸滚动：按像素尺寸缓存，往返复用小位图
    private val cache = HashMap<Int, Shader>()

    override fun createShader(size: Size): Shader {
        val w = kotlin.math.ceil(size.width).toInt().coerceAtLeast(1)
        val h = kotlin.math.ceil(size.height).toInt().coerceAtLeast(1)
        val key = w shl 16 or h
        cache[key]?.let { return it }
        // 圆角路径必须画满整个位图（用整数像素尺寸生成 outline）：
        // 若按传入的 float 尺寸画，右/下边会留 <1px 透明缝，SRC_IN 把它当
        // "裁掉"，放大动画中尺寸小数滚动，边缘就持续闪裁切细线
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            isAntiAlias = true
        }
        when (val outline = shape.createOutline(Size(w.toFloat(), h.toFloat()), LayoutDirection.Ltr, density)) {
            is Outline.Generic -> canvas.drawPath(outline.path.asAndroidPath(), paint)
            is Outline.Rounded -> {
                val r = outline.roundRect
                canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, r.topLeftCornerRadius.x, r.topLeftCornerRadius.y, paint)
            }
            else -> canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }
        return android.graphics.BitmapShader(bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            .also {
                if (cache.size > 8) cache.clear()
                cache[key] = it
            }
    }
}
