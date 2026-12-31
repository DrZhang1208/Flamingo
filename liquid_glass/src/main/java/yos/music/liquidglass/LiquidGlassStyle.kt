package yos.music.liquidglass

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.max
import kotlin.math.min

/**
 * Ported from prism_ui (GPL-3.0, https://github.com/chen08209/prism_ui)
 * optical Liquid Glass model for Android Jetpack Compose + AGSL.
 */
enum class LiquidGlassQuality {
    STANDARD,
    ULTRA
}

/**
 * High-level visual effect mode exposed to app settings.
 */
enum class LiquidGlassRenderMode(val key: String) {
    OFF("Off"),
    LEGACY_BLUR("Blur"),
    GLASS_STANDARD("LiquidGlassStandard"),
    GLASS_ULTRA("LiquidGlassUltra");

    val isLiquidGlass: Boolean
        get() = this == GLASS_STANDARD || this == GLASS_ULTRA

    val quality: LiquidGlassQuality
        get() = if (this == GLASS_ULTRA) LiquidGlassQuality.ULTRA else LiquidGlassQuality.STANDARD

    companion object {
        fun fromKey(key: String?): LiquidGlassRenderMode =
            entries.firstOrNull { it.key == key } ?: GLASS_ULTRA
    }
}

@Immutable
data class LiquidGlassConfig(
    val enabled: Boolean = true,
    val quality: LiquidGlassQuality = LiquidGlassQuality.ULTRA
)

val LocalLiquidGlassConfig = compositionLocalOf { LiquidGlassConfig() }

/** When true (e.g. during a NavHost slide transition), glass button release springs settle immediately to avoid dirtying offscreen transition caches. */
val LocalLiquidGlassMotionPaused = staticCompositionLocalOf<State<Boolean>> { mutableStateOf(false) }

/**
 * Lengths are in dp. The shader shrinks [bevel] and [refraction] to fit panes
 * too small for them, so buttons bend in proportion to larger surfaces.
 */
@Immutable
data class LiquidGlassStyle(
    val tint: Color,
    val contrast: Float = 0f,
    val blur: Float = 2.5f,
    val haze: Float = 0f,
    val hazeBlur: Float = 0f,
    val refraction: Float = 60f,
    val bevel: Float = 20f,
    val saturation: Float = 1.5f,
    val brightness: Float = 1f,
    val rim: Float = 0.6f,
    val rimWidth: Float = 1.3f,
    val rimTail: Float = 0f,
    val rimFocus: Float = 0f,
    val rimAdded: Float = 0f,
    val endShade: Float = 0f,
    val dispersion: Float = 0f,
    val ground: Color = Color.Black,
    val rimBlur: Float = 0f,
    val hairline: Float = 0f,
    val hairlineSide: Float? = null,
    internal val isDockPill: Boolean = false
) {
    val effectiveHairlineSide: Float
        get() = hairlineSide ?: hairline

    /** Eases in from bare air: glass materializes by bending, not only fading. */
    fun scale(t: Float): LiquidGlassStyle {
        val amount = t.coerceIn(0f, 1f)
        return copy(
            tint = tint.copy(alpha = tint.alpha * amount),
            contrast = contrast * amount,
            blur = blur * amount,
            haze = haze * amount,
            refraction = refraction * amount,
            saturation = 1f + (saturation - 1f) * amount,
            brightness = 1f + (brightness - 1f) * amount,
            rim = rim * amount,
            endShade = endShade * amount,
            dispersion = dispersion * amount,
            rimBlur = rimBlur * amount,
            hairline = hairline * amount,
            hairlineSide = hairlineSide?.times(amount)
        )
    }

    /** Standard tier: disables dispersion and collapses dual-layer haze into single blur. */
    fun standardTier(): LiquidGlassStyle {
        if (haze == 0f && dispersion == 0f) return this
        return copy(
            blur = if (haze > 0f) hazeBlur else blur,
            haze = 0f,
            hazeBlur = 0f,
            dispersion = 0f
        )
    }

    companion object {
        private val DefaultDarkCard = Color(0xFF18181A)
        private val DefaultLightBright = Color(0xFFFFFFFF)

        fun lerp(a: LiquidGlassStyle, b: LiquidGlassStyle, t: Float): LiquidGlassStyle {
            val f = t.coerceIn(0f, 1f)
            return LiquidGlassStyle(
                tint = lerpColor(a.tint, b.tint, f),
                contrast = lerp(a.contrast, b.contrast, f),
                blur = lerp(a.blur, b.blur, f),
                haze = lerp(a.haze, b.haze, f),
                hazeBlur = lerp(a.hazeBlur, b.hazeBlur, f),
                refraction = lerp(a.refraction, b.refraction, f),
                bevel = lerp(a.bevel, b.bevel, f),
                saturation = lerp(a.saturation, b.saturation, f),
                brightness = lerp(a.brightness, b.brightness, f),
                rim = lerp(a.rim, b.rim, f),
                rimWidth = lerp(a.rimWidth, b.rimWidth, f),
                rimTail = lerp(a.rimTail, b.rimTail, f),
                rimFocus = lerp(a.rimFocus, b.rimFocus, f),
                rimAdded = lerp(a.rimAdded, b.rimAdded, f),
                endShade = lerp(a.endShade, b.endShade, f),
                dispersion = lerp(a.dispersion, b.dispersion, f),
                ground = lerpColor(a.ground, b.ground, f),
                rimBlur = lerp(a.rimBlur, b.rimBlur, f),
                hairline = lerp(a.hairline, b.hairline, f),
                hairlineSide = lerp(a.effectiveHairlineSide, b.effectiveHairlineSide, f)
            )
        }

        fun regular(
            isDark: Boolean,
            surfaceContainer: Color = DefaultDarkCard
        ): LiquidGlassStyle = if (isDark) {
            LiquidGlassStyle(
                tint = liftTone(surfaceContainer, 0.08f).copy(alpha = 0.62f),
                contrast = -0.40f,
                blur = 2.5f,
                haze = 0f,
                hazeBlur = 0f,
                refraction = 60f,
                bevel = 20f,
                saturation = 2.10f,
                brightness = 1.0f,
                rim = 0.28f,
                rimWidth = 1.2f,
                rimTail = 0.17f,
                rimFocus = 1f,
                rimAdded = 0.38f,
                dispersion = 0f,
                ground = Color.Black,
                hairline = 0f,
                hairlineSide = 0.75f
            )
        } else {
            LiquidGlassStyle(
                tint = Color(0x8AFDFDFD),
                contrast = 0.40f,
                blur = 2.5f,
                haze = 0f,
                hazeBlur = 0f,
                refraction = 60f,
                bevel = 20f,
                saturation = 1.85f,
                brightness = 1.0f,
                rim = 0.28f,
                rimWidth = 1.2f,
                rimTail = 0.17f,
                rimFocus = 1f,
                rimAdded = 0.38f,
                dispersion = 0f,
                ground = Color.White,
                hairline = 0.25f,
                hairlineSide = 0.55f
            )
        }

        /**
         * Matches FlClash `prism_ui` `LiquidGlassStyle.pill`: `blur = 0` keeps a
         * crisp, sharp refracted view of content behind the glass while mixing
         * soft downscaled ambient haze (`hazeBlur = 15.6dp`) and zero dispersion,
         * looking far glassier and running much faster than dual full-res blur.
         */
        fun pill(
            isDark: Boolean,
            surfaceContainer: Color = DefaultDarkCard
        ): LiquidGlassStyle = if (isDark) {
            LiquidGlassStyle(
                isDockPill = true,
                tint = liftTone(surfaceContainer, 0.10f).copy(alpha = 0.48f),
                contrast = -0.40f,
                blur = 0f,
                haze = 0.72f,
                hazeBlur = 15.6f,
                refraction = 60f,
                bevel = 20f,
                saturation = 1.925f,
                brightness = 1.0f,
                rim = 0.35f,
                rimWidth = 1.3f,
                dispersion = 0f,
                ground = Color.Black,
                hairline = 0.08f,
                hairlineSide = 0.28f
            )
        } else {
            LiquidGlassStyle(
                isDockPill = true,
                tint = Color(0x93FFFFFF),
                contrast = 0.35f,
                blur = 0f,
                haze = 0.68f,
                hazeBlur = 15.6f,
                refraction = 60f,
                bevel = 20f,
                saturation = 2.0f,
                brightness = 1.0f,
                rim = 0.60f,
                rimWidth = 1.3f,
                dispersion = 0f,
                ground = Color.White,
                hairline = 0.28f,
                hairlineSide = 0.28f
            )
        }

        fun banner(
            isDark: Boolean,
            surfaceContainer: Color = DefaultDarkCard,
            fill: Color? = null
        ): LiquidGlassStyle {
            val reg = regular(isDark, surfaceContainer)
            return LiquidGlassStyle(
                tint = fill?.copy(alpha = 0.8f) ?: if (isDark) {
                    liftTone(surfaceContainer, 0.18f).copy(alpha = 0.42f)
                } else {
                    Color(0x86F9F9F9)
                },
                blur = 0f,
                haze = 0.72f,
                hazeBlur = 15.6f,
                saturation = if (isDark) 1.925f else 2.1f,
                rim = reg.rim,
                rimWidth = reg.rimWidth,
                rimTail = reg.rimTail,
                rimFocus = reg.rimFocus,
                rimAdded = reg.rimAdded,
                hairline = reg.hairline,
                hairlineSide = reg.hairlineSide
            )
        }

        fun menu(
            isDark: Boolean,
            surfaceContainer: Color = DefaultDarkCard,
            surfaceBright: Color = DefaultLightBright
        ): LiquidGlassStyle = if (isDark) {
            LiquidGlassStyle(
                tint = liftTone(surfaceContainer, 0.07f).copy(alpha = 0.63f),
                contrast = -0.53f,
                blur = 12f,
                saturation = 1.75f,
                brightness = 1.8f,
                rim = 0f
            )
        } else {
            LiquidGlassStyle(
                tint = surfaceBright.copy(alpha = 0.55f),
                blur = 12f,
                saturation = 2f,
                brightness = 1.1f,
                rim = 0f
            )
        }

        fun editMenu(isDark: Boolean): LiquidGlassStyle = if (isDark) {
            LiquidGlassStyle(
                tint = Color(0x85454545),
                contrast = -0.33f,
                blur = 0f,
                haze = 0.71f,
                hazeBlur = 15.6f,
                saturation = 1.8f,
                brightness = 1.55f,
                rim = 0.28f,
                rimWidth = 1.2f,
                rimTail = 0.17f,
                rimFocus = 1f,
                rimAdded = 0.38f,
                hairlineSide = 0.75f
            )
        } else {
            LiquidGlassStyle(
                tint = Color(0x85FFFFFF),
                blur = 0f,
                haze = 0.71f,
                hazeBlur = 15.6f,
                saturation = 1.97f,
                brightness = 0.98f,
                rim = 0.28f,
                rimWidth = 1.2f,
                rimTail = 0.17f,
                rimFocus = 1f,
                rimAdded = 0.38f,
                hairline = 0.25f,
                hairlineSide = 0.75f
            )
        }

        fun alert(
            isDark: Boolean,
            surfaceContainer: Color = DefaultDarkCard,
            surfaceBright: Color = DefaultLightBright
        ): LiquidGlassStyle = menu(isDark, surfaceContainer, surfaceBright).copy(blur = 16f)

        fun tinted(isDark: Boolean, color: Color): LiquidGlassStyle = LiquidGlassStyle(
            tint = color.copy(alpha = 0.80f),
            blur = 2.5f,
            haze = 0f,
            hazeBlur = 0f,
            refraction = 38f,
            bevel = 15f,
            saturation = 1.25f,
            rim = if (isDark) 0.24f else 0.32f,
            rimWidth = 1.2f,
            rimTail = 0.17f,
            rimFocus = 1f,
            rimAdded = 0.38f,
            dispersion = 0f,
            ground = if (isDark) Color.Black else Color.White,
            hairline = if (isDark) 0f else 0.28f,
            hairlineSide = if (isDark) 0.45f else 0.32f
        )

        /**
         * Translucent floating button glass specifically tuned for vibrant
         * dark/aurora media backdrops (e.g. NowPlaying controls).
         */
        fun mediaControl(tintAlpha: Float = 0.14f): LiquidGlassStyle = LiquidGlassStyle(
            tint = Color.White.copy(alpha = tintAlpha),
            contrast = -0.25f,
            blur = 6f,
            refraction = 24f,
            bevel = 11f,
            saturation = 1.55f,
            brightness = 1.08f,
            rim = 0.34f,
            rimWidth = 1.15f,
            rimTail = 0.20f,
            rimFocus = 1f,
            rimAdded = 0.45f,
            dispersion = 1.8f,
            rimBlur = 1.2f,
            hairline = 0.12f,
            hairlineSide = 0.38f
        )

        fun lens(isDark: Boolean): LiquidGlassStyle = LiquidGlassStyle(
            tint = Color.Transparent,
            blur = 0f,
            refraction = -4.3f,
            bevel = 5.5f,
            saturation = 1f,
            brightness = if (isDark) 1.33f else 1f,
            rim = if (isDark) 0.30f else 0.60f,
            rimWidth = 1.1f,
            endShade = 0.045f,
            dispersion = 6.5f,
            ground = if (isDark) Color.Black else Color.White,
            rimBlur = 1.5f,
            hairline = 0.42f
        )

        fun lensContent(isDark: Boolean): LiquidGlassStyle = LiquidGlassStyle(
            tint = Color.Transparent,
            blur = 0f,
            refraction = 14f,
            bevel = 11.2f,
            saturation = 1f,
            brightness = if (isDark) 1.33f else 1f,
            rim = 0f,
            dispersion = 3.6f,
            ground = if (isDark) Color(0xFF1E1E22) else Color(0xFFF4F4F6),
            rimBlur = 2.5f
        )

        private fun liftTone(color: Color, delta: Float): Color = Color(
            red = (color.red + delta).coerceIn(0f, 1f),
            green = (color.green + delta).coerceIn(0f, 1f),
            blue = (color.blue + delta).coerceIn(0f, 1f),
            alpha = color.alpha
        )
    }
}

@Immutable
data class LiquidGlassRim(
    val side: Float,
    val corner: Float,
    val flat: Float,
    val shine: Float
) {
    fun scale(t: Float): LiquidGlassRim {
        val amount = t.coerceIn(0f, 1f)
        return LiquidGlassRim(
            side = side * amount,
            corner = corner * amount,
            flat = flat * amount,
            shine = shine * amount
        )
    }

    companion object {
        fun alert(isDark: Boolean): LiquidGlassRim = if (isDark) {
            LiquidGlassRim(side = 0.75f, corner = 0.10f, flat = 0.03f, shine = 0.22f)
        } else {
            LiquidGlassRim(side = 0.35f, corner = 0.22f, flat = 0.12f, shine = 0.16f)
        }

        fun menu(isDark: Boolean): LiquidGlassRim = if (isDark) {
            LiquidGlassRim(side = 0.27f, corner = 0.10f, flat = 0.02f, shine = 0.22f)
        } else {
            LiquidGlassRim(side = 0.25f, corner = 0.15f, flat = 0.09f, shine = 0.16f)
        }
    }
}

@Immutable
data class LiquidGlassGlow(
    val center: Offset,
    val reach: Float,
    val strength: Float,
    val wash: Float = 0f
) {
    companion object {
        val None = LiquidGlassGlow(center = Offset.Zero, reach = 1f, strength = 0f, wash = 0f)
    }
}

@Immutable
data class LiquidGlassShadow(
    val color: Color,
    val blurRadius: Dp,
    val offset: DpOffset = DpOffset.Zero,
    val spread: Dp = 0.dp
) {
    companion object {
        fun menuShadows(isDark: Boolean, depth: Float = 1f): List<LiquidGlassShadow> {
            val strength = if (isDark) 1.5f else 1.0f
            return listOf(
                LiquidGlassShadow(
                    color = Color.Black.copy(alpha = (0.118f * strength * depth).coerceIn(0f, 1f)),
                    blurRadius = 29.dp,
                    offset = DpOffset(0.dp, 8.dp)
                )
            )
        }

        fun dockShadows(isDark: Boolean): List<LiquidGlassShadow> = listOf(
            LiquidGlassShadow(
                color = Color.Black.copy(alpha = if (isDark) 0.28f else 0.10f),
                blurRadius = 20.dp,
                offset = DpOffset(0.dp, 6.dp)
            )
        )

        fun barButtonShadows(isDark: Boolean): List<LiquidGlassShadow> = listOf(
            LiquidGlassShadow(
                color = Color.Black.copy(alpha = if (isDark) 0.22f else 0.08f),
                blurRadius = 11.dp,
                offset = DpOffset(0.dp, 2.5.dp)
            )
        )

        fun lensShadow(isDark: Boolean, liftAmount: Float = 1f): LiquidGlassShadow {
            val strength = if (isDark) 3f else 1f
            return LiquidGlassShadow(
                color = Color.Black.copy(alpha = (0.055f * strength * liftAmount).coerceIn(0f, 1f)),
                blurRadius = 5.dp,
                offset = DpOffset(0.dp, 8.dp)
            )
        }
    }
}

/**
 * Resting tab selection platter (`_Lens` in `LiquidGlassDock`), modeled after FlClash's
 * soft accent-tinted capsule behind the active tab icon/label (soft pastel pink for
 * Flamingo's default accent in light mode, warm deep rose tint in dark mode).
 * Clears smoothly as the liquid glass lens lifts during press/drag.
 */
fun dockRestingPlatterColor(
    isDark: Boolean,
    accentColor: Color = Color(0xFFF54047)
): Color = if (isDark) {
    lerpColor(Color(0xFF1A1618), accentColor, 0.28f).copy(alpha = 0.72f)
} else {
    lerpColor(Color.White, accentColor, 0.16f).copy(alpha = 0.78f)
}

fun glassFillColor(isDark: Boolean): Color =
    if (isDark) Color.White.copy(alpha = 0.13f) else Color.Black.copy(alpha = 0.13f)
