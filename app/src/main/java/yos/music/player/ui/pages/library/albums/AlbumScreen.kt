package yos.music.player.ui.pages.library.albums

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import yos.music.liquidglass.*
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsList
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.dockEase
import yos.music.player.ui.UI
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.FloatingMenuItem
import yos.music.player.ui.widgets.basic.FloatingPopupMenu
import yos.music.player.ui.widgets.basic.captureAnchorBounds

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AlbumScreen(
    albumName: String,
    songs: List<YosMediaItem>,
    year: Int?,
    navController: NavController,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    content: LazyListScope.() -> Unit
) {
    val state = rememberTransitionListState()
    val wide = isLandscape()
    val safeEnd = LocalLandscapeEndInset.current
    val dark = isFlamingoInDarkMode()
    val ink = if (dark) Color.White else Color.Black
    val surface = rememberAlbumSurface(songs.first(), dark)
    val density = LocalDensity.current
    val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val range = with(density) { 116.dp.toPx() }
    // The list owns placement, including overscroll and flings. Only the shape
    // of the controls depends on the distance to the sticky position.
    val fold = remember(state, range) {
        derivedStateOf {
            val header = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "albumActions" }
            if (header == null) 0f else dockEase(1f - header.offset / range)
        }
    }
    val glass = LocalLiquidGlassConfig.current.enabled
    val backdrop = rememberLiquidGlassBackdropState()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    CompositionLocalProvider(LocalContentColor provides ink) {
        Box(Modifier.fillMaxSize().background(surface).padding(end = safeEnd)) {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize().then(
                    if (glass) Modifier.liquidGlassSource(backdrop, enabled = true, backgroundColor = surface)
                    else Modifier
                ),
                contentPadding = PaddingValues(bottom = bottom + if (wide) 88.dp else 152.dp)
            ) {
                item("albumHero") {
                    AlbumHero(albumName, songs.first(), year, surface)
                }
                stickyHeader(key = "albumActions") {
                    Column(Modifier.fillMaxWidth().drawWithCache {
                        val fade = Brush.verticalGradient(
                            0f to surface, 0.78f to surface, 1f to surface.copy(alpha = 0f)
                        )
                        onDrawBehind { drawRect(fade, alpha = fold.value) }
                    }) {
                        Spacer(Modifier.height(maxOf(16.dp, statusInset)))
                        AlbumActions(songs, { fold.value }, ink, surface)
                        Spacer(Modifier.height(24.dp))
                    }
                }
                content()
            }
            // The cover's own gradient scrolls away. Keep status icons legible
            // above the remaining artwork until the sticky header takes over.
            Spacer(Modifier.fillMaxWidth().height(statusInset + 24.dp).drawWithCache {
                val veil = Brush.verticalGradient(0f to surface, 0.52f to surface.copy(alpha = 0.88f),
                    1f to surface.copy(alpha = 0f))
                onDrawBehind {
                    val amount = if (state.firstVisibleItemIndex == 0)
                        (state.firstVisibleItemScrollOffset / size.height).coerceIn(0f, 1f) else 1f
                    drawRect(veil, alpha = amount)
                }
            })
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp + bottom)
                .drawWithCache {
                    val shade = Brush.verticalGradient(0f to surface.copy(alpha = 0f),
                        0.66f to surface.copy(alpha = 0.48f), 1f to surface)
                    onDrawBehind { drawRect(shade) }
                })
            AlbumTopBar(
                songs.first().artistsList?.firstOrNull(), dark, ink, backdrop.takeIf { glass },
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
