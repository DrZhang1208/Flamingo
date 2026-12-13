package yos.music.player.ui.widgets.effects

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ShaderBrush
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * Apple Music iOS 18 MeshGradient 风格单 Pass 流体多色云团 AGSL Shader：
 * - 0 纹理采样（纯 GPU 数学场），彻底杜绝预模糊过轻产生的纵向条纹与过重糊成的纯色；
 * - 切歌时从清晰封面 K-Means 提取 5 个拉开明暗与色差的主/副/高光/深底色；
 * - 6 个大色云控制点沿互质频率李萨如轨道漂移，叠加双倍频柔和无剪切液态域扭曲，
 *   以归一化高斯权重融合成深邃流动的极光色场；
 * - 末端叠加柔和底部压暗（衬托白色歌词可读性）与屏幕锚定 IGN 抖动（消除 OLED 8-bit 色带），
 *   0 实时模糊、0 离屏 FBO、0 RenderEffect，极低功耗稳跑 60fps。
 */
internal const val FLOWING_ARTWORK_SHADER = """
uniform float2 resolution;
uniform float3 colorBase;
uniform float3 colorPrimary;
uniform float3 colorSecondary;
uniform float3 colorHighlight;
uniform float3 colorAccent;
uniform float2 warp;
uniform float2 pos0;
uniform float2 pos1;
uniform float2 pos2;
uniform float2 pos3;
uniform float2 pos4;
uniform float2 pos5;

float2 fluidWarp(float2 q) {
    // 一阶大尺度液态涌动：宽波长柔波，彻底避免双漩涡剪切拉出条纹
    float2 p = q + float2(
        0.15 * sin(q.y * 2.35 + warp.x) + 0.10 * cos(q.x * 2.15 - warp.y),
        0.15 * cos(q.x * 2.45 + warp.y) + 0.10 * sin(q.y * 2.05 + warp.x)
    );
    // 二阶轻柔丝绸折皱：增加有机流动层次
    p += float2(
        0.055 * sin(p.y * 3.85 - warp.y * 1.25),
        0.055 * cos(p.x * 3.65 + warp.x * 1.15)
    );
    return p;
}

float blobWeight(float2 p, float2 center, float2 invSpread, float sharpness) {
    float2 d = (p - center) * invSpread;
    return exp(-sharpness * dot(d, d));
}

half4 main(float2 fragCoord) {
    // 归一化到 [-0.5, 0.5] 的比例无关空间，竖屏稍拉宽横向让色云在窄屏上也有明显左右层次
    float2 uv = (fragCoord - resolution * 0.5) / resolution;
    float aspect = resolution.x / max(resolution.y, 1.0);
    float2 q = float2(uv.x * max(aspect, 0.68), uv.y);
    float2 p = fluidWarp(q);

    // 6 个漂移网格节点：2 个深底色谷底 + 4 个鲜明色云（主/副/高光/点缀），
    // 清晰的高斯权重确保各区域呈现鲜明色彩归属与明暗反差，彻底告别平淡纯色
    float w0 = blobWeight(p, pos0, float2(1.05, 0.92), 4.6);
    float w1 = blobWeight(p, pos1, float2(0.98, 1.08), 5.0);
    float w2 = blobWeight(p, pos2, float2(1.06, 0.96), 5.2);
    float w3 = blobWeight(p, pos3, float2(1.16, 1.10), 6.2);
    float w4 = blobWeight(p, pos4, float2(1.04, 1.02), 5.4);
    float w5 = blobWeight(p, pos5, float2(1.08, 0.94), 4.8);

    float wSum = w0 + w1 + w2 + w3 + w4 + w5 + 0.0001;
    float3 c = (
        colorBase * (w0 + w5) +
        colorPrimary * w1 +
        colorSecondary * w2 +
        colorHighlight * w3 +
        colorAccent * w4
    ) / wSum;

    // 轻微饱和度润色 + 轻柔底部压暗（保留顶部/中部的通透流光，同时保障底部歌词与控件对比度）
    float luma = dot(c, float3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(float3(luma), c, 1.12), 0.0, 1.0);
    float shade = 0.90 - 0.16 * smoothstep(0.20, 1.0, fragCoord.y / max(resolution.y, 1.0));
    c *= shade;

    // 屏幕锚定 IGN 抖动：彻底消除 OLED 暗部 8-bit 色带，暂停时静态不闪烁
    float noise = fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715)))) - 0.5;
    c = clamp(c + noise * (1.3 / 255.0), 0.0, 1.0);
    return half4(half3(c), 1.0);
}
"""

/** 保留旧后处理 Shader 常量以兼容既有编译校验测试。 */
internal const val ARTWORK_FINISH_SHADER = """
uniform shader field;
uniform float height;
half4 main(float2 p) {
    float3 c = float3(field.eval(p).rgb);
    float luma = dot(c, float3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(float3(luma), c, 1.35), 0.0, 1.0);
    float shade = (0.78 - 0.14 * smoothstep(0.25, 1.0, p.y / height)) * 0.85;
    c *= shade;
    float noise = fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715)))) - 0.5;
    c = clamp(c + noise * (1.2 / 255.0), 0.0, 1.0);
    return half4(half3(c), 1.0);
}
"""

/** 流动节奏倍率：1.5~2s 内肉眼可见柔和流光，完整轨道周期 ~16~28s，柔缓鲜活不抢歌词视线。 */
private const val FLOW_TIME_SCALE = 1.15f

/** Freeze colour mixing, not the deformation phase, when another cover arrives. */
internal fun freezeArtworkBlend(previous: Bitmap, next: Bitmap, progress: Float): Bitmap {
    // Preserve texture precision when a rapid track change interrupts a fade.
    val result = Bitmap.createBitmap(previous.width, previous.height, previous.config ?: Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(result)
    canvas.drawBitmap(previous, 0f, 0f, null)
    canvas.drawBitmap(next, 0f, 0f, Paint().apply { alpha = (progress.coerceIn(0f, 1f) * 255).toInt() })
    return result
}

@RequiresApi(33)
@Composable
internal fun FlowingArtworkBackground(
    texture: Bitmap,
    isPlaying: () -> Boolean,
    showMiniPlayer: () -> Boolean,
    modifier: Modifier = Modifier,
    motionEnabled: Boolean = true,
    // 保留参数签名兼容既有测试；单 Pass 流体网格 Shader 原生分辨率单次绘制。
    @Suppress("UNUSED_PARAMETER") maxRenderDimension: Int = ARTWORK_RENDER_LONG_EDGE,
    // 0 = collapsed, 1 = fully expanded. Keep the same field throughout the transition.
    expansionProgress: (() -> Float)? = null,
    // 由后台加载管线提前从清晰封面提取好的 5 色调色板；直接传入 texture 的测试场景自动兜底提取。
    palette: ArtworkFluidPalette? = null
) {
    val resolvedPalette = remember(texture, palette) {
        palette ?: extractArtworkFluidPalette(texture)
    }
    val transitionMode = rememberArtworkTransitionMode(isPlaying, showMiniPlayer, expansionProgress)
    val paletteLayers = rememberArtworkPaletteLayers(resolvedPalette, transitionMode, 800)
    val phase = remember { mutableFloatStateOf(0f) }
    // Keep this renderer and its phase alive across the preference toggle. Static
    // mode freezes the exact same field instead of switching to a blurred photo.
    val active = motionEnabled && transitionMode == ArtworkTransitionMode.ANIMATE
    // 播放恢复/页面展开完成时，流动速度从 0 平滑升到正常值；
    // 暂停或退到后台时立即退出逐帧循环，静止状态零逐帧开销
    val speed = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (!active) {
            speed.snapTo(0f)
            return@LaunchedEffect
        }
        launch { speed.animateTo(1f, tween(500)) }
        var previous = 0L
        var elapsed = phase.floatValue
        while (isActive) {
            withFrameNanos { now ->
                if (previous != 0L) elapsed += ((now - previous) / 1_000_000_000f).coerceAtMost(0.1f) * speed.value
                previous = now
                phase.floatValue = elapsed
            }
            // 单 Pass 纯数学极轻开销，稳跑 60fps（120Hz 屏每 2 帧对齐 vsync，60Hz 屏逐帧对齐）
            delay(13)
        }
    }
    val shader = remember { RuntimeShader(FLOWING_ARTWORK_SHADER) }
    val brush = remember(shader) { ShaderBrush(shader) }

    // 纯绘制相位更新：每帧仅更新标量 uniform 并单次 drawRect 直出主帧缓冲，0 纹理读取、0 重组、0 离屏 FBO
    Canvas(modifier = modifier.fillMaxSize()) {
        val blend = paletteLayers.progress.value
        val activePalette = if (blend >= 0.999f) paletteLayers.next
            else paletteLayers.previous.lerp(paletteLayers.next, blend)

        val t = phase.floatValue * FLOW_TIME_SCALE

        shader.setFloatUniform("resolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        shader.setFloatUniform("colorBase", activePalette.base.r, activePalette.base.g, activePalette.base.b)
        shader.setFloatUniform("colorPrimary", activePalette.primary.r, activePalette.primary.g, activePalette.primary.b)
        shader.setFloatUniform("colorSecondary", activePalette.secondary.r, activePalette.secondary.g, activePalette.secondary.b)
        shader.setFloatUniform("colorHighlight", activePalette.highlight.r, activePalette.highlight.g, activePalette.highlight.b)
        shader.setFloatUniform("colorAccent", activePalette.accent.r, activePalette.accent.g, activePalette.accent.b)

        // 互质角频率的有机液态域波与 6 节点漂移轨道：首帧即呈对角明暗四象限布局，运动中永不呆板循环
        shader.setFloatUniform("warp", t * 0.34f + 0.6f, t * 0.27f + 2.1f)
        shader.setFloatUniform("pos0", -0.32f * cos(t * 0.21f + 0.3f), -0.38f * cos(t * 0.17f + 0.4f))
        shader.setFloatUniform("pos1", 0.34f * cos(t * 0.29f + 0.5f), -0.34f * cos(t * 0.23f + 0.7f))
        shader.setFloatUniform("pos2", -0.34f * cos(t * 0.25f + 0.4f), 0.36f * cos(t * 0.31f + 0.6f))
        shader.setFloatUniform("pos3", 0.30f * sin(t * 0.37f - 0.35f), -0.32f * sin(t * 0.28f + 0.45f))
        shader.setFloatUniform("pos4", 0.30f * cos(t * 0.33f + 0.9f), 0.34f * sin(t * 0.19f + 0.65f))
        shader.setFloatUniform("pos5", 0.32f * cos(t * 0.18f + 0.35f), 0.38f * cos(t * 0.24f + 0.3f))

        drawRect(brush)
    }
}
