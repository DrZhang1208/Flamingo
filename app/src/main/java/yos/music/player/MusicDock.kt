package yos.music.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.first
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassBox
import yos.music.liquidglass.LiquidGlassShadow
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.player.ui.UI
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.widgets.basic.LiquidGlassBottomDock
import yos.music.player.ui.widgets.basic.NavItem
import yos.music.player.ui.widgets.basic.NavigatorItem

// Reserve both ends before lowering the player, including when a search interrupts a fold.
internal fun dockEase(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal class DockTravel(private val density: Float, private val onFold: (Boolean) -> Unit) : NestedScrollConnection {
    private var distance = 0f

    override suspend fun onPreFling(available: Velocity): Velocity {
        distance = 0f
        return Velocity.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // Observe actual list movement. Ignore horizontal carousels, IME resizes and overscroll.
        val dy = -consumed.y / density
        if (dy == 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        if (distance * dy < 0) distance = 0f
        val previous = distance
        distance += dy
        if (previous < 32 && distance >= 32) onFold(true)
        if (previous > -18 && distance <= -18) onFold(false)
        return Offset.Zero
    }
}

// Owned by one search back-stack entry. The field and its results share
// that entry, including when another search is opened above a result.
internal class LibraryQuery(private val saved: SavedStateHandle) : ViewModel() {
    private val value = mutableStateOf(saved.get<String>("query").orEmpty())
    val text: State<String> get() = value

    fun edit(input: String) {
        value.value = input
        saved["query"] = input
    }
}

@Stable
internal class MusicDock(
    val searching: Boolean,
    val inline: State<Float>,
    val search: State<Float>,
    val travel: NestedScrollConnection,
    val keyboardLift: State<Int>,
    val expand: () -> Unit
) {
    val insetFraction get() = dockEase(inline.value / 0.65f)
    val dropFraction get() = dockEase((inline.value - 0.42f) / 0.58f)
    val tabFraction get() = (inline.value / 0.54f + search.value).coerceIn(0f, 1f)
    val searchFraction get() = search.value.coerceIn(0f, 1f) * (1f - dockEase(inline.value / 0.42f))
}

@Composable
internal fun rememberMusicDock(route: String, page: Int, landscape: Boolean): MusicDock {
    val density = LocalDensity.current
    val canFold = !landscape && LocalConfiguration.current.screenWidthDp >= 320
    val searching = route == UI.Search
    var folded by rememberSaveable { mutableStateOf(false) }
    var lastPage by rememberSaveable { mutableStateOf(route) }
    var lastTab by rememberSaveable { mutableIntStateOf(page) }
    LaunchedEffect(route, page) {
        if (!searching) {
            if (route != lastPage || lastTab != page) folded = false
            lastPage = route
            lastTab = page
        }
    }
    val travel = remember(density, searching, canFold, route, page) {
        DockTravel(density.density) { if (!searching && canFold) folded = it }
    }
    val spec = spring<Float>(dampingRatio = 0.9f, stiffness = 365f, visibilityThreshold = 0.001f)
    val inline = animateFloatAsState(if (canFold && folded && !searching) 1f else 0f, spec, label = "InlinePlayer")
    val search = animateFloatAsState(if (searching) 1f else 0f, spec, label = "SearchTab")
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    // Follow the IME's actual inset animation, including dismissal. Keep it
    // out of the measured dock height so it never re-composes the player.
    val lift = remember(searching, ime, nav, density) {
        derivedStateOf {
            if (!searching && search.value <= 0f) 0
            else (ime.getBottom(density) - nav.getBottom(density) + with(density) { 9.dp.roundToPx() })
                .coerceIn(0, ime.getBottom(density))
        }
    }
    return remember(searching, travel, lift) {
        MusicDock(searching, inline, search, travel, lift) { folded = false }
    }
}

@Composable
internal fun MusicTabBar(
    dock: MusicDock,
    query: LibraryQuery?,
    items: List<NavItem>,
    current: String,
    select: (String) -> Unit,
    backdrop: LiquidGlassBackdropState?,
    bottom: Dp,
    onHeight: (Int) -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit
) {
    val dark = isFlamingoInDarkMode()
    val container = MaterialTheme.colorScheme.surfaceContainer
    val style = remember(dark, container) { LiquidGlassStyle.pill(dark, container) }
    val shadows = remember(dark) { LiquidGlassShadow.dockShadows(dark) }
    val selected = items.firstOrNull { it.label == current } ?: items.first()
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val primary = MaterialTheme.colorScheme.primary
    val ink = if (dark) Color.White else Color.Black
    val close = {
        focusManager.clearFocus(force = true)
        onBack()
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .onSizeChanged { onHeight(it.height) }
            .offset { IntOffset(0, -dock.keyboardLift.value) }
            .padding(start = 16.dp, end = 16.dp, bottom = maxOf(10.dp, bottom))
            .height(62.dp)
    ) {
        val side = minOf(62.dp, maxWidth * .22f)
        val gap = 10.dp
        val travel = (maxWidth - side * 2 - gap).coerceAtLeast(0.dp)
        val fold = dock.tabFraction
        val field = dock.searchFraction
        val leading = side + travel * (1f - fold)
        val iconSize = minOf(32.dp, side * 0.55f)
        val group = Modifier.align(Alignment.CenterStart).width(leading).height(side)
        // The lens remains interactive until the tabs have actually folded.
        val blend = dockEase(fold / 0.21f)
        if (blend < 1f) {
            val tabs = group.graphicsLayer { alpha = 1f - blend }
            if (backdrop != null) {
                LiquidGlassBottomDock({ current }, select, items, backdrop, tabs)
            } else {
                Row(tabs) { items.forEach { item -> NavigatorItem(item, { current }, select) } }
            }
        }
        if (blend > 0f) {
            LiquidGlassBox(backdrop, style, group.graphicsLayer { alpha = blend },
                shadows = shadows, pressGlow = blend >= 1f) {
                Row(Modifier.fillMaxSize().clip(CircleShape)
                    .then(if (blend >= 1f) Modifier.clickable(role = Role.Button,
                        onClick = if (dock.searching) close else dock.expand) else Modifier),
                    verticalAlignment = Alignment.CenterVertically) {
                    items.forEach { item ->
                        val active = item == selected
                        val weight = if (active) 1f + 3f * fold else 1f - fold
                        if (weight > 0.001f) {
                            Column(
                                Modifier.weight(weight).graphicsLayer { alpha = if (active) 1f else (1f - fold * 2f).coerceAtLeast(0f) },
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(painterResource(item.iconResId),
                                    if (active) stringResource(if (dock.searching) R.string.search_return else R.string.tabs_expand) else null,
                                    Modifier.size(24.dp + (iconSize - 24.dp) * fold),
                                    tint = if (active) primary else ink)
                                if (fold < 0.6f) Text(item.label, color = if (active) primary else ink, fontSize = 11.sp,
                                    maxLines = 1, modifier = Modifier.height(13.dp * (1 - fold / .6f)).graphicsLayer { alpha = 1 - fold / .6f })
                            }
                        }
                    }
                }
            }
        }

        LiquidGlassBox(backdrop, style, Modifier.align(Alignment.CenterEnd)
            .width(side + travel * field).height(side), shadows = shadows) {
            Row(
                Modifier.fillMaxSize().clip(CircleShape)
                    .then(if (!dock.searching) Modifier.clickable(role = Role.Tab, onClick = onSearch) else Modifier),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(side - 12.dp * field), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_uitabbar_search), stringResource(R.string.search_tab),
                        Modifier.size(iconSize - 6.dp * field), tint = if (dock.searching) primary else ink)
                }
                if (dock.searching || field > 0.01f) {
                    // The back-stack entry disappears before the field has finished
                    // shrinking. Keep its text visible until the lens closes.
                    var outgoingText by remember { mutableStateOf("") }
                    val text = query?.text?.value ?: outgoingText
                    if (query != null) SideEffect { outgoingText = text }
                    BasicTextField(
                        value = text, onValueChange = { query?.edit(it) },
                        modifier = Modifier.weight(1f).focusRequester(focus).graphicsLayer { alpha = field },
                        singleLine = true, enabled = dock.searching,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
                        cursorBrush = SolidColor(primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        decorationBox = { editor ->
                            Box(Modifier.fillMaxWidth().height(46.dp), contentAlignment = Alignment.CenterStart) {
                                if (text.isEmpty()) Text(stringResource(R.string.search_hint),
                                    fontSize = 15.sp, color = ink.copy(alpha = .54f), maxLines = 1)
                                editor()
                            }
                        }
                    )
                    if (field > 0.4f && text.isNotEmpty()) {
                        IconButton(onClick = { query?.edit(""); focus.requestFocus() }, enabled = dock.searching) {
                            Icon(Icons.Rounded.Cancel, stringResource(R.string.search_clear), tint = ink.copy(alpha = .55f))
                        }
                    } else Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
    LaunchedEffect(dock.searching) {
        if (dock.searching) {
            snapshotFlow { dock.searchFraction > 0.45f }.first { it }
            focus.requestFocus()
        }
    }
}
