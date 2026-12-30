package yos.music.player.ui.pages.library.albums

import android.net.Uri
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBackIosNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.cormor.overscroll.core.overScrollVertical
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import yos.music.liquidglass.*
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.AlbumBarColors
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.dockEase
import yos.music.player.ui.UI
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.captureAnchorBounds

internal val AlbumBlurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

internal fun albumTopBlurAlpha(scrollPx: Int, heightPx: Float): Float =
    dockEase(scrollPx / heightPx.coerceAtLeast(1f))

@Composable
internal fun AlbumScreen(
    albumName: String,
    songs: List<YosMediaItem>,
    cover: Uri?,
    year: Int?,
    navController: NavController,
    sample: AlbumSample?,
    barColors: AlbumBarColors,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    content: LazyListScope.(highlight: Color) -> Unit
) {
    val state = rememberTransitionListState()
    val wide = isLandscape()
    val safeEnd = LocalLandscapeEndInset.current
    val dark = isFlamingoInDarkMode()
    val targetSurface = if (dark) sample?.colors?.dark ?: Color(0xFF101014)
        else sample?.colors?.light ?: Color(0xFFF8F7F9)
    val surface by key(dark) {
        animateColorAsState(
            targetSurface,
            animationSpec = tween(200), label = "AlbumSurface"
        )
    }
    val density = LocalDensity.current
    val ink = surface.albumInk()
    val darkSurface = ink == Color.White
    val accent = MaterialTheme.colorScheme.primary
    val highlight = remember(surface, accent) { surface.albumHighlight(accent) }
    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // On a rotated phone the system keys may be over the library rail instead.
    val navigationOnAlbum = !wide || WindowInsets.navigationBars.getRight(density, LayoutDirection.Ltr) > 0
    // An uncached cover can arrive after the slide has finished. In that case
    // let the dock follow the same fade as the page instead of snapping.
    val readiness = animateFloatAsState(
        if (sample == null) 0f else 1f, tween(200), label = "AlbumBarReadiness"
    )
    if (navigationOnAlbum && sample != null) {
        DisposableEffect(barColors, targetSurface, readiness) {
            barColors.surface = targetSurface
            barColors.readiness = readiness
            onDispose {
                barColors.surface = null
                barColors.readiness = null
            }
        }
    }
    val mode = SettingsLibrary.liquidGlassRenderMode
    val glass = mode.isLiquidGlass
    val effects = mode != LiquidGlassRenderMode.OFF
    val blur = AlbumBlurSupported && effects
    val extend = effects && (AlbumBlurSupported || sample?.legacy != null)
    if (!wide && statusInset > 0.dp && sample != null) {
        val middle = with(density) { statusInset.toPx() / 2f }
        val limit = with(density) { AlbumCoverLimit.toPx() }
        LaunchedEffect(state, barColors, sample, limit, middle, darkSurface, extend) {
            try {
                snapshotFlow {
                    val height = minOf(state.layoutInfo.viewportSize.width.toFloat(), limit)
                    if (height <= 0 || state.firstVisibleItemIndex != 0) null
                    else sample.iconBand((state.firstVisibleItemScrollOffset + middle) / height, extend)
                }.collect { band ->
                    barColors.darkStatusIcons = band?.let { sample.darkIcons(it, barColors.darkStatusIcons) } ?: !darkSurface
                }
            } finally {
                barColors.darkStatusIcons = null
            }
        }
    }
    val topHeight = statusInset + 68.dp
    val commands = rememberAlbumCommands(songs)
    val overscroll = rememberOverscrollController()
    val backdrop = rememberLiquidGlassBackdropState()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    CompositionLocalProvider(LocalContentColor provides ink) {
        Box(Modifier.fillMaxSize()
            .then(if (safeEnd > 0.dp) Modifier.background(surface) else Modifier)
            .padding(end = safeEnd)) {
            Box(
                Modifier.fillMaxSize().clipToBounds().then(
                    if (glass || blur) Modifier.liquidGlassSource(backdrop)
                    else Modifier
                ).background(surface)
            ) {
                if (!wide) {
                    val coverModifier = if (effects && !AlbumBlurSupported) {
                        Modifier.legacyAlbumBlur(sample?.legacy, {
                            if (state.firstVisibleItemIndex == 0) state.firstVisibleItemScrollOffset else Int.MAX_VALUE
                        }, topHeight)
                    } else Modifier
                    AlbumBackdrop(state, cover, surface, sample, extend, coverModifier)
                }
                LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxSize().overScrollVertical(controller = overscroll),
                    flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { state },
                    contentPadding = PaddingValues(bottom = bottom + if (wide) 88.dp else 152.dp)
                ) {
                    item("albumHero") { AlbumHero(albumName, songs.first(), cover, year) }
                    item("albumActions") {
                        AlbumActions(
                            commands, ink, surface,
                            Modifier.padding(top = maxOf(16.dp, statusInset), bottom = 24.dp)
                        )
                    }
                    content(highlight)
                }
            }
            val opacity = remember(state, density, topHeight) {
                val reveal = with(density) { topHeight.toPx() }
                derivedStateOf {
                    if (state.firstVisibleItemIndex == 0)
                        albumTopBlurAlpha(state.firstVisibleItemScrollOffset, reveal) else 1f
                }
            }
            val showBlur by remember(opacity) { derivedStateOf { opacity.value > 0f } }
            if (blur) {
                Spacer(
                    Modifier.fillMaxWidth().height(topHeight)
                        .graphicsLayer {
                            clip = true
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                            alpha = opacity.value
                        }
                        .liquidGlassProgressiveBlur(
                            backdrop = backdrop,
                            maxBlurDp = 15f,
                            curveExponent = 1.24f,
                            enabledOverride = true,
                            progressProvider = { if (showBlur) 1f else 0f }
                        )
                )
            }
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp + bottom)
                .drawWithCache {
                    val shade = Brush.verticalGradient(0f to surface.copy(alpha = 0f),
                        0.66f to surface.copy(alpha = 0.48f), 1f to surface)
                    onDrawBehind { drawRect(shade) }
                })
            AlbumTopBar(
                songs.first().artistsList?.firstOrNull(), darkSurface, ink, backdrop.takeIf { glass },
                onBack, navController, onOpenArtist
            )
        }
    }
}

@Composable
private fun AlbumTopBar(
    artist: String?, dark: Boolean, ink: Color, backdrop: LiquidGlassBackdropState?,
    onBack: () -> Unit, nav: NavController, onOpenArtist: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        val style = LiquidGlassStyle.regular(dark, if (dark) Color(0xFF28282B) else Color.White)
        LiquidGlassIconButton(onBack, backdrop, dark, size = 46.dp, styleOverride = style) {
            Icon(Icons.Rounded.ArrowBackIosNew, "返回", Modifier.size(23.dp), tint = ink)
        }
        LiquidGlassIconButton(
            onClick = { expanded = true }, backdrop = backdrop, isDark = dark,
            modifier = Modifier.captureAnchorBounds { anchor = it }, size = 46.dp, styleOverride = style
        ) {
            Icon(Icons.Rounded.MoreHoriz, "更多选项", Modifier.size(26.dp), tint = ink)
        }
    }
    if (expanded) {
        FloatingPopupMenu(anchor, buildList {
            if (!artist.isNullOrBlank()) add(FloatingMenuItem("前往艺人", Icons.Rounded.Person) {
                onOpenArtist(artist)
            })
            add(FloatingMenuItem("下载管理", Icons.Rounded.Download) { nav.toUI(UI.DownloadQueue) })
        }, onDismissRequest = { expanded = false })
    }
}
