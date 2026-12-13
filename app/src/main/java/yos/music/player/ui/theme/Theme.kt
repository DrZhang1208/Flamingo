package yos.music.player.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import yos.music.player.ui.widgets.basic.YosWrapper

private val DarkColorScheme = darkColorScheme(
    primary = primaryDark,
    background = backgroundDark,
    onBackground = background,
    surface = backgroundDark,
    onSurface = background,
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFFB8B8BE),
    // 禁用 Material3 tonalElevation 自动叠加 primary 染色，避免弹窗/卡片在深浅模式下泛粉
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFF0A0A0C),
    surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = Color(0xFF18181A),
    surfaceContainerHigh = Color(0xFF1E1E22),
    surfaceContainerHighest = Color(0xFF26262A),
    secondary = settingBackDark,
    onSecondary = settingContainerBackDark
)

private val LightColorScheme = lightColorScheme(
    primary = primary,
    background = background,
    onBackground = backgroundDark,
    surface = background,
    onSurface = backgroundDark,
    surfaceVariant = Color(0xFFF2F2F7),
    onSurfaceVariant = Color(0xFF5A5A60),
    // 禁用 Material3 tonalElevation 自动叠加 primary 染色，避免弹窗/卡片在浅色模式下泛粉
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7FA),
    surfaceContainer = Color(0xFFF2F2F7),
    surfaceContainerHigh = Color(0xFFECECF2),
    surfaceContainerHighest = Color(0xFFE5E5EC),
    secondary = settingBack,
    onSecondary = settingContainerBack
)

@Composable
fun YosMusicTheme(
    darkTheme: Boolean = isFlamingoInDarkMode(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        YosWrapper {
            SideEffect {
                val window = (view.context as Activity).window
                window.statusBarColor = Color.Transparent.toArgb()
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars =
                    !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}