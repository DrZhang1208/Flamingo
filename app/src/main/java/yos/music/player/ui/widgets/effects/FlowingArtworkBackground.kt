package yos.music.player.ui.widgets.effects

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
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
 * 极速单 Pass 预模糊 AGSL 动态背景：
 * 切歌时后台一次性预模糊为 64x64 柔和色云纹理（16KB 常驻 GPU L1 纹理缓存），
 * 播放期间每帧仅执行 1 次 Canvas 单 Pass Shader（无剪切柔波扭曲 + 四层宽半径高斯云团
 * 旋转公转融合 + S 曲线高光保真 + 色彩增益 + 暗角 + 全分辨率 IGN 抖动去色带），
 * 0 实时模糊、0 RenderEffect、0 全屏离屏 FBO，稳跑 60fps 且无漩涡拉扯导致的纵向条纹。
 */
internal const val FLOWING_ARTWORK_SHADER = """
uniform shader previous;
uniform shader next;
uniform float2 resolution;
uniform float2 prevTextureSize;
uniform float2 nextTextureSize;
uniform float blend;
uniform float2 warpPhase;
uniform float2 rot0;
uniform float2 rot1;
uniform float2 rot2;
uniform float2 rot3;
uniform float2 orbit1;
uniform float2 orbit2;
uniform float2 orbit3;

float2 rotateByCS(float2 p, float2 cs) {
    return float2(cs.x * p.x - cs.y * p.y, cs.y * p.x + cs.x * p.y);
}

// 低频无剪切液态柔波：避免强双漩涡在竖屏中轴产生剧烈剪切把色块拉成纵向条纹
float2 liquidDrift(float2 p) {
    float wx = 0.055 * sin(p.y * 3.1 + warpPhase.x) + 0.032 * cos(p.x * 2.6 - warpPhase.y);
    float wy = 0.055 * cos(p.x * 2.9 + warpPhase.y) + 0.032 * sin(p.y * 2.4 + warpPhase.x);
    float2 q = p + float2(wx, wy);
    // 叠加轻微单中心软旋（最大 ~0.48 rad），既有呼吸流动感又不挤压出条带
    float falloff = max(0.0, 1.0 - length(q) / 1.15);
    float a = (0.34 + 0.14 * sin(warpPhase.x * 0.7)) * falloff * falloff;
    float s = sin(a);
    float c = cos(a);
    return float2(c * q.x - s * q.y, s * q.x + c * q.y);
}

float3 sampleCover(float2 uv) {
    float2 nextTex = clamp(uv * nextTextureSize, float2(0.5), nextTextureSize - 0.5);
    if (blend >= 0.999) {
        return float3(next.eval(nextTex).rgb);
    }
    float2 prevTex = clamp(uv * prevTextureSize, float2(0.5), prevTextureSize - 0.5);
    return mix(float3(previous.eval(prevTex).rgb), float3(next.eval(nextTex).rgb), blend);
}

float4 softBlobLayer(float2 p, float2 center, float extent, float2 cs) {
    float2 uv = rotateByCS(p - center, cs) / extent + 0.5;
    float2 d = uv - 0.5;
    float r2 = dot(d, d) * 4.0;
    // 更宽更平滑的径向高斯羽化，让多团云雾像 Mesh Gradient 一样完全融化无边界
    float coverage = exp(-2.0 * r2) * (1.0 - smoothstep(0.32, 1.0, r2));
    return float4(sampleCover(uv), coverage);
}

half4 main(float2 p) {
    // 等比归一化坐标，竖屏/横屏/分屏下封面色块均不拉伸变形
    float2 q = (p - resolution * 0.5) / max(resolution.x, resolution.y);
    q = liquidDrift(q);

    // 底层宽幅缓慢旋转铺满画布；上三层大半径高斯云团公转交织，绝不把预模糊纹理缩紧成锐边
    float2 baseUv = rotateByCS(q, rot0) / 1.75 + 0.5;
    float3 c = sampleCover(baseUv);

    float4 layer = softBlobLayer(q, orbit1, 1.45, rot1);
    c = mix(c, layer.rgb, layer.a * 0.68);

    layer = softBlobLayer(q, orbit2, 1.25, rot2);
    c = mix(c, layer.rgb, layer.a * 0.66);

    layer = softBlobLayer(q, orbit3, 1.05, rot3);
    c = mix(c, layer.rgb, layer.a * 0.56);

    // 轻柔 S 曲线恢复重度预模糊压缩的高光/明暗层次（零暗部死黑、零亮部裁切）
    float3 sCurve = c * c * (3.0 - 2.0 * c);
    c = clamp(mix(c, sCurve, 0.22) * 1.06, 0.0, 1.0);
    // 饱和度微提 + 底部压暗（衬托歌词可读性）+ 屏幕锚定 IGN 抖动（彻底消除暗部 8-bit 色带且暂停不闪烁）
    float luma = dot(c, float3(0.2126, 0.7152, 0.0722));
    c = clamp(mix(float3(luma), c, 1.42), 0.0, 1.0);
    float shade = (0.80 - 0.14 * smoothstep(0.25, 1.0, p.y / resolution.y)) * 0.86;
    c *= shade;
    float noise = fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715)))) - 0.5;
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

/** 整体运动节奏倍率：主视觉旋转/公转周期落在 19~45s，既明显可感又柔缓不抢歌词注意力。 */
private const val FLOW_TIME_SCALE = 2.50f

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
    // 保留参数签名兼容既有测试；单 Pass 管线已消除离屏模糊表面，直接原生分辨率单次绘制。
    @Suppress("UNUSED_PARAMETER") maxRenderDimension: Int = ARTWORK_RENDER_LONG_EDGE,
    // 0 = collapsed, 1 = fully expanded. Keep the same field throughout the transition.
    expansionProgress: (() -> Float)? = null
) {
    val transitionMode = rememberArtworkTransitionMode(isPlaying, showMiniPlayer, expansionProgress)
    val layers = rememberArtworkLayers(texture, transitionMode, 800)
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
            // 单 Pass 无模糊极轻开销，锁 60fps 丝滑节奏（120Hz 屏稳定每 2 帧对齐一次 vsync，
            // 60Hz 屏逐帧对齐），消除 30fps 的微顿挫感
            delay(13)
        }
    }
    val current = layers
    val shader = remember { RuntimeShader(FLOWING_ARTWORK_SHADER) }
    val brush = remember(shader, current) {
        shader.apply {
            setFloatUniform("prevTextureSize", current.previous.width.toFloat(), current.previous.height.toFloat())
            setFloatUniform("nextTextureSize", current.next.width.toFloat(), current.next.height.toFloat())
            setInputShader("previous", BitmapShader(current.previous, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            })
            setInputShader("next", BitmapShader(current.next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            })
        }
        ShaderBrush(shader)
    }

    // 纯绘制相位更新：每帧仅更新标量 uniform 并单次 drawRect 直出主帧缓冲，零重组、零重排、零离屏 FBO
    Canvas(modifier = modifier.fillMaxSize()) {
        val t = phase.floatValue * FLOW_TIME_SCALE
        val a0 = t * 0.055f + 0.4f
        val a1 = -t * 0.075f + 2.1f
        val a2 = t * 0.10f + 4.2f
        val a3 = -t * 0.13f + 1.3f
        val o1Angle = -t * 0.05f + 1.6f
        val o2Angle = t * 0.065f + 0.8f
        val o3Angle = -t * 0.085f + 3.0f

        shader.setFloatUniform("resolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        shader.setFloatUniform("blend", current.progress.value)
        shader.setFloatUniform("warpPhase", t * 0.11f, t * 0.085f + 1.2f)
        shader.setFloatUniform("rot0", cos(a0), sin(a0))
        shader.setFloatUniform("rot1", cos(a1), sin(a1))
        shader.setFloatUniform("rot2", cos(a2), sin(a2))
        shader.setFloatUniform("rot3", cos(a3), sin(a3))
        shader.setFloatUniform("orbit1", 0.14f * cos(o1Angle), 0.18f * sin(o1Angle))
        shader.setFloatUniform("orbit2", 0.26f * cos(o2Angle), 0.32f * sin(o2Angle))
        shader.setFloatUniform("orbit3", 0.30f * cos(o3Angle), 0.36f * sin(o3Angle))
        drawRect(brush)
    }
}
