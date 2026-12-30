package yos.music.player.ui.pages.library.albums

import android.net.Uri
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import yos.music.liquidglass.*
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.LocalDarkStatusIcons
import yos.music.player.LocalDarkNavigationIcons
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

@Composable
internal fun AlbumScreen(
    albumName: String,
    songs: List<YosMediaItem>,
    cover: Uri?,
    year: Int?,
    navController: NavController,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    content: LazyListScope.(highlight: Color) -> Unit
) {
    val state = rememberTransitionListState()
    val wide = isLandscape()
    val safeEnd = LocalLandscapeEndInset.current
    val dark = isFlamingoInDarkMode()
    val sample = rememberAlbumSample(cover)
    val surface by key(dark) {
        animateColorAsState(
            if (dark) sample?.colors?.dark ?: Color(0xFF101014)
            else sample?.colors?.light ?: Color(0xFFF8F7F9),
            animationSpec = tween(200), label = "AlbumSurface"
        )
    }
    val density = LocalDensity.current
    val ink = surface.albumInk()
    val darkSurface = ink == Color.White
    val accent = MaterialTheme.colorScheme.primary
    val highlight = remember(surface, accent) { surface.albumHighlight(accent) }
    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val range = with(density) { 116.dp.toPx() }
    val statusIcons = LocalDarkStatusIcons.current
    val navigationIcons = LocalDarkNavigationIcons.current
    // On a rotated phone the system keys may be over the library rail instead.
    val navigationOnAlbum = !wide || WindowInsets.navigationBars.getRight(density, LayoutDirection.Ltr) > 0
    if (navigationOnAlbum && navigationIcons != null) {
        DisposableEffect(navigationIcons, darkSurface) {
            navigationIcons.value = !darkSurface
            onDispose { navigationIcons.value = null }
        }
    }
    if (!wide && statusInset > 0.dp && sample != null && statusIcons != null) {
        val middle = with(density) { statusInset.toPx() / 2f }
        val limit = with(density) { AlbumCoverLimit.toPx() }
        LaunchedEffect(state, statusIcons, sample, limit, middle, darkSurface) {
            try {
                snapshotFlow {
                    val height = minOf(state.layoutInfo.viewportSize.width.toFloat(), limit)
                    if (height <= 0 || state.firstVisibleItemIndex != 0) null
                    else sample.iconBand((state.firstVisibleItemScrollOffset + middle) / height)
                }.collect { band ->
                    statusIcons.value = band?.let { sample.darkIcons(it, statusIcons.value) } ?: !darkSurface
                }
            } finally {
                statusIcons.value = null
            }
        }
    }
    val mode = SettingsLibrary.liquidGlassRenderMode
    val glass = mode.isLiquidGlass
    val effects = mode != LiquidGlassRenderMode.OFF
    val blur = AlbumBlurSupported && effects
    val topHeight = statusInset + 68.dp
    val commands = rememberAlbumCommands(songs)
    val actions = remember(state) {
        derivedStateOf { state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "albumActions" } }
    }
    val fold = remember(actions, range) {
        derivedStateOf { actions.value?.let { dockEase(1f - it.offset / range) } ?: 0f }
    }
    val backdrop = rememberLiquidGlassBackdropState()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    CompositionLocalProvider(LocalContentColor provides ink) {
        Box(Modifier.fillMaxSize().background(surface).padding(end = safeEnd)) {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize().then(
                    if (glass || blur) Modifier.liquidGlassSource(backdrop, backgroundColor = surface)
                    else Modifier
                ),
                contentPadding = PaddingValues(bottom = bottom + if (wide) 88.dp else 152.dp)
            ) {
                item("albumHero") {
                    val coverModifier = if (effects && !AlbumBlurSupported) {
                        Modifier.legacyAlbumBlur(sample?.legacy, {
                            if (state.firstVisibleItemIndex == 0) state.firstVisibleItemScrollOffset else Int.MAX_VALUE
                        }, topHeight)
                    } else Modifier
                    AlbumHero(albumName, songs.first(), cover, year, surface, sample?.colors, blur, coverModifier)
                }
                item("albumActions") {
                    Column(Modifier.fillMaxWidth().clipToBounds()) {
                        Spacer(Modifier.height(maxOf(16.dp, statusInset)))
                        AlbumActions(commands, { fold.value }, ink, surface, Modifier.offset {
                            // Clear the top bar as the first track reaches it, even
                            // on a single where the list stops at that point.
                            val row = actions.value ?: return@offset IntOffset.Zero
                            val trackTop = row.offset + row.size
                            val exit = dockEase(1f - (trackTop - topHeight.toPx()) / 56.dp.toPx())
                            IntOffset(0, -((topHeight - 24.dp).toPx() * exit).toInt())
                        })
                        Spacer(Modifier.height(24.dp))
                    }
                }
                content(highlight)
                item("albumTail") { AlbumScrollTail(state, topHeight) }
            }
            val opacity = remember(wide, state, density) {
                val reveal = with(density) { 36.dp.toPx() }
                derivedStateOf {
                    // A landscape cover is an inset thumbnail, clear at rest.
                    if (wide && state.firstVisibleItemIndex == 0)
                        dockEase(state.firstVisibleItemScrollOffset / reveal) else 1f
                }
            }
            val showBlur by remember(opacity) { derivedStateOf { opacity.value > 0f } }
            if (blur && showBlur) {
                Spacer(
                    Modifier.fillMaxWidth().height(topHeight)
                        .clipToBounds()
                        .graphicsLayer { alpha = opacity.value }
                        .liquidGlassProgressiveBlur(
                            backdrop = backdrop,
                            maxBlurDp = 15f,
                            curveExponent = 1.24f,
                            enabledOverride = true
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

/** Allow short track lists to reach the toolbar. Relative offsets exclude
 * scroll position, so the spacer stays the same size throughout the drag. */
@Composable
private fun AlbumScrollTail(state: LazyListState, topHeight: Dp) {
    val density = LocalDensity.current
    val extra by remember(state, topHeight, density) {
        derivedStateOf {
            val info = state.layoutInfo
            val tail = info.visibleItemsInfo.lastOrNull()
            val row = info.visibleItemsInfo.firstOrNull { it.key == "albumActions" }
            if (tail?.key != "albumTail" || row == null) return@derivedStateOf 0.dp
            val tracksHeight = tail.offset - (row.offset + row.size)
            with(density) {
                val available = info.viewportSize.height - info.afterContentPadding - topHeight.roundToPx()
                (available - tracksHeight).coerceAtLeast(0).toDp()
            }
        }
    }
    Spacer(Modifier.height(extra))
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
