package yos.music.player.ui.pages.library.albums

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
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
    val top = WindowInsets.statusBars.getTop(density)
    val slot = 80.dp
    val slotPx = with(density) { slot.roundToPx() }
    val range = with(density) { 168.dp.toPx() }
    // A single moving row keeps its player state and touch targets even after
    // LazyColumn disposes the artwork. Measure against the real, wrapped title.
    val actionY = remember(state, top, slotPx) {
        derivedStateOf {
            val hero = state.layoutInfo.visibleItemsInfo.firstOrNull()
            if (hero == null) Int.MAX_VALUE
            else if (hero.index != 0) top
            else maxOf(top, hero.offset + hero.size - slotPx)
        }
    }
    val fold = remember(actionY, range) { { dockEase(1f - (actionY.value - top) / range) } }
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
                    Column {
                        AlbumHero(albumName, songs.first(), year, surface)
                        Spacer(Modifier.height(slot + 16.dp))
                    }
                }
                content()
            }
            Spacer(Modifier.fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 78.dp)
                .drawWithCache {
                    val fade = Brush.verticalGradient(0f to surface, 0.77f to surface, 1f to surface.copy(alpha = 0f))
                    onDrawBehind { drawRect(fade, alpha = fold()) }
                })
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(84.dp + bottom)
                .drawWithCache {
                    val shade = Brush.verticalGradient(0f to surface.copy(alpha = 0f),
                        0.66f to surface.copy(alpha = 0.48f), 1f to surface)
                    onDrawBehind { drawRect(shade) }
                })
            AlbumActions(songs, fold, ink, surface, Modifier.offset {
                IntOffset(0, if (actionY.value == Int.MAX_VALUE) -slotPx else actionY.value)
            })
            AlbumTopBar(
                albumName, songs.first().artistsList?.firstOrNull(), dark, ink, backdrop.takeIf { glass },
                fold, onBack, navController, onOpenArtist
            )
        }
    }
}

@Composable
private fun AlbumTopBar(
    title: String, artist: String?, dark: Boolean, ink: Color, backdrop: LiquidGlassBackdropState?,
    fold: () -> Float, onBack: () -> Unit, nav: NavController, onOpenArtist: (String) -> Unit
) {
    val context = LocalContext.current
    val share = {
        val message = listOfNotNull(title, artist).joinToString(" · ")
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message)
        context.startActivity(Intent.createChooser(intent, null))
    }
    var expanded by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).height(56.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        val style = LiquidGlassStyle.regular(dark, if (dark) Color(0xFF28282B) else Color.White)
        LiquidGlassIconButton(onBack, backdrop, dark, size = 46.dp, styleOverride = style) {
            Icon(Icons.Rounded.ArrowBackIosNew, "返回", Modifier.size(23.dp), tint = ink)
        }
        LiquidGlassBox(backdrop, style, shadows = LiquidGlassShadow.dockShadows(dark)) {
            Row(Modifier.clip(CircleShape), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.clipToBounds().layout { measurable, _ ->
                        val px = 46.dp.roundToPx()
                        val share = measurable.measure(Constraints.fixed(px, px))
                        val shown = 1 - fold()
                        layout((px * shown).roundToInt(), px) {
                            // The lookahead pass must place the child even when the pill has zero width.
                            share.placeRelativeWithLayer(0, 0) { alpha = shown }
                        }
                    }.clickable(role = Role.Button, onClick = share),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.IosShare, "分享专辑", Modifier.size(23.dp), tint = ink) }
                Box(Modifier.size(46.dp).captureAnchorBounds { anchor = it }
                    .clickable(role = Role.Button) { expanded = true }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MoreHoriz, "更多选项", Modifier.size(26.dp), tint = ink)
                }
            }
        }
    }
    if (expanded) {
        FloatingPopupMenu(anchor, buildList {
            if (!artist.isNullOrBlank()) add(FloatingMenuItem("前往艺人", Icons.Rounded.Person) {
                onOpenArtist(artist)
            })
            add(FloatingMenuItem("分享专辑", Icons.Rounded.IosShare, onClick = share))
            add(FloatingMenuItem("下载管理", Icons.Rounded.Download) { nav.toUI(UI.DownloadQueue) })
        }, onDismissRequest = { expanded = false })
    }
}
