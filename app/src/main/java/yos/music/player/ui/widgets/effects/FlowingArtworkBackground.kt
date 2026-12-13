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

/**
 * 业界成熟的 Kawarp（Kawase 预模糊 + 2-Octave Simplex Noise 域扭曲）单 Pass AGSL 动态背景：
 * - 切歌时后台一次性将清晰封面做 128×128 6 轮可分离 Kawase 模糊（等效 σ ≈ 8.5px）：
 *   既彻底化开封面文字与锐边（无纵向线条），又完整保留原图多区域色块与明暗对比（不猜色、不糊成纯色）；
 * - 播放期间每帧仅执行 1 次 Canvas 单 Pass Shader（等比各向同性 Simplex 噪声域扭曲 +
 *   边缘柔缓阻尼防拉伸 + 先自适应压亮再 1.70x 饱和度防高光裁切 + 1.18x 对比度 + 屏幕锚定 IGN 去色带），
 *   稳态每像素仅 1 次纹理采样、0 实时模糊、0 离屏 FBO、0 RenderEffect，稳跑 60fps。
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

half4 main(float2 fragCoord) {
    float2 uv0 = fragCoord / max(resolution, float2(1.0));
    // 居中适度放大（1.22x），裁掉极简封面外圈大面积纯白留白，让主体色块更充盈
    float2 uv = clamp((uv0 - 0.5) / 1.22 + 0.5, 0.0, 1.0);

    // 等比噪声坐标：竖屏下各向同性涌动，绝不产生纵向拉丝条纹
    float aspect = resolution.x / max(resolution.y, 1.0);
    float2 nc = (uv - 0.5) * float2(max(aspect, 0.58), 1.0) + 0.5;

    float t = time * 0.22;
    float2 c = uv - 0.5;
    // 边缘平滑阻尼至 0，防止 UV 撞边 clamp 形成任何边缘拖线
    float centerWeight = 1.0 - smoothstep(0.0, 0.72, length(c));
    float n1 = snoise(nc * 0.55 + float2(t, t * 0.72));
    float n2 = snoise(nc * 0.55 + float2(-t * 0.82, t * 0.54) + float2(37.0, 53.0));
    float n3 = snoise(nc * 1.35 + float2(t * 1.18, -t * 0.95) + float2(91.0, 13.0));
    float n4 = snoise(nc * 1.35 + float2(-t * 0.96, t * 1.12) + float2(17.0, 89.0));
    float2 warp = float2(n1 * 0.68 + n3 * 0.32, n2 * 0.68 + n4 * 0.32) * centerWeight;
    float2 wuv = clamp(uv + warp * 0.68, 0.0, 1.0);

    float2 nextTex = clamp(wuv * nextTextureSize, float2(0.5), nextTextureSize - 0.5);
    float3 col;
    if (blend >= 0.999) {
        col = float3(next.eval(nextTex).rgb);
    } else {
        float2 prevTex = clamp(wuv * prevTextureSize, float2(0.5), prevTextureSize - 0.5);
        col = mix(float3(previous.eval(prevTex).rgb), float3(next.eval(nextTex).rgb), blend);
    }

    // 1) 先按封面整体亮度自适应调曝（护航白底封面歌词可读性，同时给后续增饱和留出高光余量不裁切）
    col *= brightness;
    // 2) 鲜明饱和度（1.70x）：在压暗之后放大色差，白底红图可保留鲜活朱红云团与洁净银白的强烈对比
    float gray = dot(col, float3(0.2126, 0.7152, 0.0722));
    col = clamp(mix(float3(gray), col, 1.70), 0.0, 1.0);
    // 3) 柔和对比度恢复（补回多轮 Kawase 略微收窄的明暗层次）
    col = clamp((col - 0.5) * 1.18 + 0.5, 0.0, 1.0);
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
    // 保留参数签名兼容既有测试；单 Pass 管线直接原生分辨率单次绘制。
    @Suppress("UNUSED_PARAMETER") maxRenderDimension: Int = ARTWORK_RENDER_LONG_EDGE,
    // 0 = collapsed, 1 = fully expanded. Keep the same field throughout the transition.
    expansionProgress: (() -> Float)? = null,
    // 后台预处理阶段算好的自适应亮度系数；直接传入 texture 的测试场景自动按采样亮度兜底。
    brightnessGain: Float? = null
) {
    val transitionMode = rememberArtworkTransitionMode(isPlaying, showMiniPlayer, expansionProgress)
    val layers = rememberArtworkLayers(texture, transitionMode, 800)
    val prevBrightness = remember(layers.previous) {
        kawarpBrightnessForMeanLuma(sampleMeanLuma(layers.previous))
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
        val blend = current.progress.value
        val activeBrightness = prevBrightness + (nextBrightness - prevBrightness) * blend

        shader.setFloatUniform("resolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        shader.setFloatUniform("time", phase.floatValue)
        shader.setFloatUniform("blend", blend)
        shader.setFloatUniform("brightness", activeBrightness)
        drawRect(brush)
    }
}
