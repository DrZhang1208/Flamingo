package yos.music.player.ui.widgets.effects

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Density
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Apple Music 风格等比多云团 + Kawarp 域扭曲单 Pass AGSL 动态背景：
 * - 切歌时后台一次性将清晰封面做 128×128 8 轮可分离 Kawase 模糊（等效 σ ≈ 13.1px），
 *   把封面中的文字、边框及相邻人物剪影彻底融成圆润柔和色云，同时保留原图多区域鲜明色块；
 * - Shader 全程采用 1:1 等比像素坐标（绝不将正方形封面在 9:20 竖屏上纵向拉长成垂直长条），
 *   以 3 层不同旋角、偏心慢转的镜像平铺色云配合各向同性 Simplex 噪声域扭曲与 Softmax 空间融合，
 *   实现无垂直长条、无边缘拖线、层次饱满的流动极光感；
 * - 单 Pass 直出（稳态每像素仅 3 次 L1 缓存 128×128 采样、0 实时模糊、0 离屏 FBO），稳跑 60fps。
 */
internal const val FLOWING_ARTWORK_SHADER = """
uniform shader previous;
uniform shader next;
uniform float2 resolution;
uniform float2 prevTextureSize;
uniform float2 nextTextureSize;
uniform float time;
uniform float blend;
uniform float brightness;

float3 mod289_3(float3 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float2 mod289_2(float2 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float3 permute(float3 x) { return mod289_3(((x * 34.0) + 1.0) * x); }

float snoise(float2 v) {
    float4 C = float4(
        0.211324865405187,
        0.366025403784439,
        -0.577350269189626,
        0.024390243902439
    );
    float2 i = floor(v + dot(v, C.yy));
    float2 x0 = v - i + dot(i, C.xx);
    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod289_2(i);
    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
    float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
    m = m * m;
    m = m * m;
    float3 x = 2.0 * fract(p * C.www) - 1.0;
    float3 h = abs(x) - 0.5;
    float3 ox = floor(x + 0.5);
    float3 a0 = x - ox;
    m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
    float3 g;
    g.x = a0.x * x0.x + h.x * x0.y;
    g.yz = a0.yz * x12.xz + h.yz * x12.yw;
    return 130.0 * dot(m, g);
}

float2 rot2d(float2 p, float a) {
    float s = sin(a);
    float c = cos(a);
    return float2(p.x * c - p.y * s, p.x * s + p.y * c);
}

half4 main(float2 fragCoord) {
    float2 res = max(resolution, float2(1.0));
    float2 uv0 = fragCoord / res;

    // 1:1 严格等比坐标系（以短边为基准）：正方形封面在任意竖屏/横屏下绝不被纵向拉长
    float minDim = min(res.x, res.y);
    float2 p = (fragCoord - 0.5 * res) / minDim;

    float t = time * 0.42;

    // 各向同性低频 + 中频 Simplex 噪声流场（驱动云团涌动与空间融合边界）
    float n1 = snoise(p * 0.62 + float2(t * 0.36, -t * 0.28));
    float n2 = snoise(p * 0.62 + float2(-t * 0.31, t * 0.34) + float2(31.7, 47.3));
    float n3 = snoise(p * 1.18 + float2(t * 0.44, t * 0.38) + float2(73.1, 19.4));
    float n4 = snoise(p * 1.18 + float2(-t * 0.40, -t * 0.33) + float2(13.9, 89.2));
    float2 flowA = float2(n1 * 0.72 + n3 * 0.28, n2 * 0.72 + n4 * 0.28);
    float2 flowB = float2(-n2 * 0.72 + n4 * 0.28, n1 * 0.72 - n3 * 0.28);

    // 3 层偏心慢转的等比色云（镜像平铺采样，永不产生贴图边缘拉伸线）
    float2 c1 = float2(-0.18 + 0.14 * sin(t * 0.31), -0.44 + 0.16 * cos(t * 0.27));
    float2 c2 = float2( 0.20 + 0.14 * cos(t * 0.29),  0.42 + 0.16 * sin(t * 0.23));
    float2 c3 = float2( 0.16 * sin(t * 0.21 + 1.4),   0.18 * cos(t * 0.19 + 0.7));

    float2 uv1 = rot2d((p - c1) * 0.68,  t * 0.24 + 0.6) + 0.5 + flowA * 0.16;
    float2 uv2 = rot2d((p - c2) * 0.62, -t * 0.20 + 2.5) + 0.5 + flowB * 0.16;
    float2 uv3 = rot2d((p - c3) * 0.52,  t * 0.15 + 4.4) + 0.5 + (flowA - flowB) * 0.11;

    // 空间噪声 Softmax 权重：每块区域由对应色云主导，既平滑过渡又不把多色平均洗成灰糊
    float s1 = -0.78 * length(p - c1) + 0.55 * n1;
    float s2 = -0.78 * length(p - c2) + 0.55 * n2;
    float s3 = -0.58 * length(p - c3) - 0.38 * (n1 + n2);
    float mMax = max(s1, max(s2, s3));
    float e1 = exp((s1 - mMax) * 2.6);
    float e2 = exp((s2 - mMax) * 2.6);
    float e3 = exp((s3 - mMax) * 2.6);
    float3 w = float3(e1, e2, e3) / (e1 + e2 + e3);

    float3 nextCol =
        float3(next.eval(uv1 * nextTextureSize).rgb) * w.x +
        float3(next.eval(uv2 * nextTextureSize).rgb) * w.y +
        float3(next.eval(uv3 * nextTextureSize).rgb) * w.z;

    float3 col;
    if (blend >= 0.999) {
        col = nextCol;
    } else {
        float3 prevCol =
            float3(previous.eval(uv1 * prevTextureSize).rgb) * w.x +
            float3(previous.eval(uv2 * prevTextureSize).rgb) * w.y +
            float3(previous.eval(uv3 * prevTextureSize).rgb) * w.z;
        col = mix(prevCol, nextCol, blend);
    }

    // 1) 先按封面整体亮度自适应调曝（护航白底封面歌词可读性，同时给后续增饱和留出高光余量不裁切）
    col *= brightness;
    // 2) 鲜明饱和度（1.80x）：在压暗之后放大色差，让极简白底封面也能浮现鲜活流动色云
    float gray = dot(col, float3(0.2126, 0.7152, 0.0722));
    col = clamp(mix(float3(gray), col, 1.80), 0.0, 1.0);
    // 3) 柔和对比度恢复（补回 8 轮 Kawase 收窄的明暗层次）
    col = clamp((col - 0.5) * 1.20 + 0.5, 0.0, 1.0);
    // 4) 柔和纵向底部压暗（衬托底部歌词与控件，保持水平方向均匀无暗角条带）
    float shade = 1.0 - 0.14 * smoothstep(0.25, 1.0, uv0.y);
    col *= shade;
    // 5) 屏幕锚定 IGN 抖动（彻底消除 OLED 8-bit 色带，暂停时完全静止不闪烁）
    float dither = fract(52.9829189 * fract(dot(fragCoord, float2(0.06711056, 0.00583715)))) - 0.5;
    col = clamp(col + dither * (1.3 / 255.0), 0.0, 1.0);
    return half4(half3(col), 1.0);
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

/** Freeze colour mixing, not the deformation phase, when another cover arrives. */
internal fun freezeArtworkBlend(previous: Bitmap, next: Bitmap, progress: Float): Bitmap {
    // Preserve texture precision when a rapid track change interrupts a fade.
    val result = Bitmap.createBitmap(previous.width, previous.height, previous.config ?: Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(result)
    canvas.drawBitmap(previous, 0f, 0f, null)
    canvas.drawBitmap(next, 0f, 0f, Paint().apply { alpha = (progress.coerceIn(0f, 1f) * 255).toInt() })
    return result
}

private fun sampleMeanLuma(bitmap: Bitmap): Float {
    val w = bitmap.width.coerceAtLeast(1)
    val h = bitmap.height.coerceAtLeast(1)
    val stepX = (w / 8).coerceAtLeast(1)
    val stepY = (h / 8).coerceAtLeast(1)
    var sum = 0f
    var count = 0
    var y = stepY / 2
    while (y < h) {
        var x = stepX / 2
        while (x < w) {
            val p = bitmap.getPixel(x, y)
            val r = ((p ushr 16) and 0xFF) / 255f
            val g = ((p ushr 8) and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            sum += 0.2126f * r + 0.7152f * g + 0.0722f * b
            count++
            x += stepX
        }
        y += stepY
    }
    return if (count > 0) sum / count else 0.4f
}

@RequiresApi(33)
@Composable
internal fun FlowingArtworkBackground(
    texture: Bitmap,
    isPlaying: () -> Boolean,
    showMiniPlayer: () -> Boolean,
    modifier: Modifier = Modifier,
    motionEnabled: Boolean = true,
    maxRenderDimension: Int = ARTWORK_RENDER_LONG_EDGE,
    // 0 = collapsed, 1 = fully expanded. Keep the same field throughout the transition.
    expansionProgress: (() -> Float)? = null,
    // 后台预处理阶段算好的自适应亮度系数；直接传入 texture 的测试场景自动按采样亮度兜底。
    brightnessGain: Float? = null
) {
    val transitionMode = rememberArtworkTransitionMode(isPlaying, showMiniPlayer, expansionProgress)
    val layers = rememberArtworkLayers(texture, transitionMode, 800)
    val prevBrightness = remember(layers.previous, brightnessGain) {
        if (layers.previous === texture && brightnessGain != null) brightnessGain
        else kawarpBrightnessForMeanLuma(sampleMeanLuma(layers.previous))
    }
    val nextBrightness = remember(layers.next, brightnessGain) {
        if (layers.next === texture && brightnessGain != null) brightnessGain
        else kawarpBrightnessForMeanLuma(sampleMeanLuma(layers.next))
    }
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
            // 单 Pass 每像素仅 1 次采样极轻开销，稳跑 60fps（120Hz 屏每 2 帧对齐 vsync，60Hz 屏逐帧对齐）
            delay(13)
        }
    }
    val current = layers
    val shader = remember { RuntimeShader(FLOWING_ARTWORK_SHADER) }
    val brush = remember(shader, current) {
        shader.apply {
            setFloatUniform("prevTextureSize", current.previous.width.toFloat(), current.previous.height.toFloat())
            setFloatUniform("nextTextureSize", current.next.width.toFloat(), current.next.height.toFloat())
            setInputShader("previous", BitmapShader(current.previous, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            })
            setInputShader("next", BitmapShader(current.next, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR).apply {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            })
        }
        ShaderBrush(shader)
    }

    // Only the low-frequency background is frozen during sheet motion. Record it
    // separately so artwork, controls and lyrics always retain their native resolution.
    val field = rememberGraphicsLayer()
    val holdField = transitionMode == ArtworkTransitionMode.HOLD && expansionProgress != null
    Spacer(modifier.fillMaxSize().drawWithCache {
        val snapshot = if (holdField && size.maxDimension > maxRenderDimension * 2f) {
            artworkRenderSize(size.width.roundToInt(), size.height.roundToInt(), maxRenderDimension)
        } else null

        fun setUniforms(width: Float, height: Float) {
            val blend = current.progress.value
            shader.setFloatUniform("resolution", width, height)
            shader.setFloatUniform("time", phase.floatValue)
            shader.setFloatUniform("blend", blend)
            shader.setFloatUniform("brightness", prevBrightness + (nextBrightness - prevBrightness) * blend)
        }

        if (snapshot == null) {
            // Read animated state in draw, without invalidating the cache every frame.
            onDrawBehind {
                setUniforms(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
                drawRect(brush)
            }
        } else {
            // Record only when the held image, phase or size changes.
            setUniforms(snapshot.width.toFloat(), snapshot.height.toFloat())
            field.compositingStrategy = CompositingStrategy.Offscreen
            field.record(Density(density, fontScale), layoutDirection, snapshot) { drawRect(brush) }
            onDrawBehind {
                drawIntoCanvas { canvas ->
                    canvas.save()
                    canvas.scale(size.width / snapshot.width, size.height / snapshot.height)
                    drawLayer(field)
                    canvas.restore()
                }
            }
        }
    })
}
