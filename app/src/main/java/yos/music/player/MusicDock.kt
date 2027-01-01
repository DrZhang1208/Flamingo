package yos.music.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.lerp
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
import yos.music.liquidglass.LocalLiquidGlassConfig
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.UI
import yos.music.player.ui.pages.MainTabState
import yos.music.player.ui.pages.library.albums.albumHighlight
import yos.music.player.ui.pages.library.albums.albumInk
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.widgets.basic.LiquidGlassBottomDock
import yos.music.player.ui.widgets.basic.NavItem
import yos.music.player.ui.theme.rememberAdaptive
import kotlin.math.abs

// The parent scales the whole player around its bottom edge. Use its *visible*
// height for both side buttons and for reserving space inside the player.
internal fun playerRestScale(width: Float, edge: Float, insetGlass: Boolean): Float =
    if (insetGlass && width > 1f) ((width - 2 * edge) / width).coerceIn(0.84f, 0.96f) else 0.93f

internal fun dockEase(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal class DockTravel(
    private val density: Float,
    private val enabled: Boolean = true,
    private val onFold: (Boolean) -> Unit
) : NestedScrollConnection {
    private var distance = 0f
    private var flingY = 0f
    private var receivedFlingDelta = false

    fun reset() {
        distance = 0f
        flingY = 0f
        receivedFlingDelta = false
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!enabled || abs(available.y) <= abs(available.x)) {
            reset()
        } else {
            flingY = available.y
            receivedFlingDelta = false
        }
        return Velocity.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!enabled || consumed.y == 0f) return Offset.Zero
        if (source == NestedScrollSource.UserInput) {
            if (flingY != 0f) reset() // A new drag interrupted the previous fling.
        } else {
            // Only count inertia from this vertical gesture, never a programmatic scroll or rebound.
            if (consumed.y * flingY <= 0f) return Offset.Zero
            receivedFlingDelta = true
        }
        record(-consumed.y / density)
        return Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (flingY == 0f) return Velocity.Zero
        // Detached flings use dispatchRawDelta and report no nested scroll frames.
        // Project only the first 60 ms of velocity the list actually accepted.
        if (!receivedFlingDelta && consumed.y * flingY > 0f) {
            record(-consumed.y / density * 0.06f)
        }
        reset()
        return Velocity.Zero
    }

    private fun record(dy: Float) {
        if (distance * dy < 0) distance = 0f
        val previous = distance
        distance += dy
        if (previous < 32 && distance >= 32) onFold(true)
        if (previous > -18 && distance <= -18) onFold(false)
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
    // Once a phase has settled, the remaining spring travel must not invalidate its layout.
    val insetFraction by derivedStateOf(structuralEqualityPolicy()) { dockEase(inline.value / 0.72f) }
    val dropFraction by derivedStateOf(structuralEqualityPolicy()) { dockEase((inline.value - 0.42f) / 0.58f) }
    val tabFraction by derivedStateOf(structuralEqualityPolicy()) { dockEase(inline.value / 0.72f + search.value) }
    val searchFraction by derivedStateOf(structuralEqualityPolicy()) {
        if (search.value <= 0f) 0f else dockEase(search.value) * (1f - dockEase(inline.value / 0.42f))
    }
}

@Composable
internal fun rememberMusicDock(route: State<String>, tabs: MainTabState, landscape: Boolean): MusicDock {
    val density = LocalDensity.current
    val autoCollapse = SettingsLibrary.CollapseTabBarOnScroll
    val canFold = autoCollapse && !landscape && LocalConfiguration.current.screenWidthDp >= 320
    val searching by remember(route) { derivedStateOf { route.value == UI.Search } }
    var folded by rememberSaveable(autoCollapse) { mutableStateOf(false) }
    val travel = remember(density, searching, canFold) {
        DockTravel(density.density, enabled = canFold && !searching) { folded = it }
    }
    // The folded state belongs to the app. Only a partial gesture belongs to the page.
    LaunchedEffect(travel, route, tabs) {
        snapshotFlow { route.value to tabs.currentPage }.collect { travel.reset() }
    }
    // Leave enough travel time for the label, icon and cover to move together.
    val spec = spring<Float>(dampingRatio = 0.92f, stiffness = 260f, visibilityThreshold = 0.004f)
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
        MusicDock(searching, inline, search, travel, lift) {
            travel.reset()
            folded = false
        }
    }
}

@Immutable
internal data class DockPalette(val dark: Boolean, val container: Color, val accent: Color) {
    val ink = if (dark) Color.White else Color.Black
}

private fun Color.dockContainer(): Color {
    // The lens already boosts backdrop saturation. Keep its dark tint near
    // charcoal so a saturated sleeve doesn't colour the foreground twice.
    return if (albumInk() == Color.White) lerp(Color(0xFF101014), this, 0.22f) else this
}

internal fun albumDockStyle(surface: Color) =
    LiquidGlassStyle.pill(surface.albumInk() == Color.White, surface.dockContainer())

internal fun albumDockCard(surface: Color) =
    if (surface.albumInk() == Color.White) surface.dockContainer() else Color.White

internal fun albumDockPalette(surface: Color, primary: Color) =
    DockPalette(surface.albumInk() == Color.White, surface.dockContainer(), surface.albumHighlight(primary))

@Composable
internal fun rememberDockPalette(): DockPalette {
    val surface = LocalNavigationColors.current?.surface
    val theme = MaterialTheme.colorScheme
    val night = isFlamingoInDarkMode()
    return remember(surface, theme, night) {
        if (surface == null) DockPalette(night, theme.surfaceContainer, theme.primary)
        else albumDockPalette(surface, theme.primary)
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
    val palette = rememberDockPalette()
    val (dark, container, primary) = palette
    val style = remember(dark, container) { LiquidGlassStyle.pill(dark, container) }
    val shadows = remember(dark) { LiquidGlassShadow.dockShadows(dark) }
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    val ink = palette.ink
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
        val expanded = minOf(62.dp, maxWidth * 0.22f)
        val miniHeight = rememberAdaptive(62)
        val compact = with(LocalDensity.current) {
            val edge = 16.dp.toPx()
            val scale = playerRestScale(constraints.maxWidth + 2 * edge, edge,
                LocalLiquidGlassConfig.current.enabled && backdrop != null)
            (miniHeight.toPx() * scale).toDp()
        }
        val side = expanded + (compact - expanded) * dock.insetFraction
        val travel = (maxWidth - side * 2 - 10.dp).coerceAtLeast(0.dp)
        val fold = dock.tabFraction
        val field = dock.searchFraction
        val leading = side + travel * (1f - fold)
        val iconSize = minOf(32.dp, side * 0.55f)
        LiquidGlassBottomDock(
            nowLabel = { current }, onLabelChange = select, items = items, backdrop = backdrop,
            modifier = Modifier.align(Alignment.CenterStart).width(leading).height(side),
            height = side, collapse = fold, palette = palette, compactLabel = stringResource(
                if (dock.searching) R.string.search_return else R.string.tabs_expand
            ), onExpand = if (dock.searching) close else dock.expand
        )

        LiquidGlassBox(
            backdrop = backdrop,
            style = style,
            modifier = Modifier.align(Alignment.CenterEnd)
                .width(side + travel * field).height(side),
            shadows = shadows
        ) {
            Row(
                Modifier.fillMaxSize().clip(SmoothPillShape)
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
