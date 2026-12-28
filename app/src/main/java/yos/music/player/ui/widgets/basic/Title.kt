package yos.music.player.ui.widgets.basic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseInCirc
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import yos.music.player.ui.rememberTransitionGridState
import yos.music.player.ui.rememberTransitionListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cormor.overscroll.core.OverscrollController
import com.cormor.overscroll.core.overScrollVertical
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassIconButton
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.liquidglass.liquidGlassProgressiveBlur
import yos.music.liquidglass.liquidGlassSource
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.player.R
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.withNight

/**
 * Provides the exact container background color of the enclosing page (e.g.
 * `MaterialTheme.colorScheme.secondary` inside [yos.music.player.ui.pages.settings.SettingBackground]
 * vs `MaterialTheme.colorScheme.background` on standard pages) so [Title]'s
 * [liquidGlassSource] records opaque background pixels and progressive blur veils
 * match the page surface seamlessly.
 */
val LocalPageContainerColor = compositionLocalOf { Color.Unspecified }

private val LocalTitleGlassBackdrop = compositionLocalOf<LiquidGlassBackdropState?> { null }

@Composable
fun Title(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    bottomPadding: Dp = 134.dp,
    showLargeTitle: Boolean = true,
    state: LazyListState = rememberTransitionListState(),
    overscrollController: OverscrollController? = null,
    content: LazyListScope.() -> Unit
) =
    BaseTitle(
        title = title,
        subTitle = subTitle,
        onBack = onBack,
        rightIcon = rightIcon,
        onRightIcon = onRightIcon,
        rightBarIcon = rightBarIcon,
        listState = state,
        overscrollController = overscrollController,
        grid = false,
        bottomPadding = bottomPadding,
        showLargeTitle = showLargeTitle,
        content = content
    )

@Composable
fun TitleWithLazyVerticalGrid(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    columns: () -> Int = { 2 },
    state: LazyGridState = rememberTransitionGridState(),
    content: LazyGridScope.() -> Unit
) =
    BaseTitle(
        title = title,
        subTitle = subTitle,
        onBack = onBack,
        rightIcon = rightIcon,
        onRightIcon = onRightIcon,
        rightBarIcon = rightBarIcon,
        columns = columns,
        gridState = state,
        grid = true,
        content = content
    )

@Composable
private fun BaseTitle(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    columns: () -> Int = { 2 },
    grid: Boolean,
    listState: LazyListState? = null,
    overscrollController: OverscrollController? = null,
    gridState: LazyGridState? = null,
    bottomPadding: Dp = 134.dp,
    showLargeTitle: Boolean = true,
    content: Any
) {
    // 横屏一律不显示大标题：直接进入顶栏模式（顶栏常显、标题在顶栏里）
    val effectiveShowLargeTitle = showLargeTitle && !isLandscape()
    if (grid) {
        BaseTitleGrid(
            title = title,
            subTitle = subTitle,
            onBack = onBack,
            rightIcon = rightIcon,
            onRightIcon = onRightIcon,
            rightBarIcon = rightBarIcon,
            state = gridState ?: rememberTransitionGridState(),
            columns = columns,
            showLargeTitle = effectiveShowLargeTitle,
            content = content as LazyGridScope.() -> Unit
        )
    } else {
        BaseTitleList(
            title = title,
            subTitle = subTitle,
            onBack = onBack,
            rightIcon = rightIcon,
            onRightIcon = onRightIcon,
            rightBarIcon = rightBarIcon,
            state = listState ?: rememberTransitionListState(),
            overscrollController = overscrollController ?: rememberOverscrollController(),
            bottomPadding = bottomPadding,
            showLargeTitle = effectiveShowLargeTitle,
            content = content as LazyListScope.() -> Unit
        )
    }
}

@Composable
private fun BaseTitleGrid(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    columns: () -> Int = { 2 },
    state: LazyGridState,
    showLargeTitle: Boolean = true,
    content: LazyGridScope.() -> Unit
) {
    val alpha = rememberAlpha(state, showLargeTitle)
    val showSmallTitle = rememberShowSmallTitle(alpha, state)
    val blurProgress = remember(alpha, showLargeTitle, state) {
        derivedStateOf {
            if (!state.canScrollForward && !state.canScrollBackward) {
                0f
            } else if (!showLargeTitle) {
                if (state.firstVisibleItemIndex > 0) 1f
                else (state.firstVisibleItemScrollOffset / 84f).coerceIn(0f, 1f)
            } else {
                (1f - alpha.value).coerceIn(0f, 1f)
            }
        }
    }
    val rawContainerColor = LocalPageContainerColor.current
    val pageContainerColor = if (rawContainerColor != Color.Unspecified) {
        rawContainerColor
    } else {
        MaterialTheme.colorScheme.background
    }

    val glassMode = SettingsLibrary.liquidGlassRenderMode
    Box(
        Modifier
            .fillMaxSize()
            .titlePageBackground(glassMode.isLiquidGlass, pageContainerColor)
            .clipToBounds()
    ) {
        val hazeState = remember(title) { HazeState() }
        val contentBackdropState = rememberLiquidGlassBackdropState()
        val barBackdropState = rememberLiquidGlassBackdropState()
        val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR

        val overscrollController = rememberOverscrollController()
        TitleBackdropStage(
            isLiquidGlass = glassMode.isLiquidGlass,
            contentBackdropState = contentBackdropState,
            barBackdropState = barBackdropState,
            blurProgress = blurProgress,
            pageContainerColor = pageContainerColor
        ) {
            @OptIn(ExperimentalFoundationApi::class)
            CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                LazyVerticalGrid(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .titleContentSource(glassMode.isLiquidGlass, contentBackdropState, pageContainerColor)
                        // 设置右栏详情页：列表整体右边距（顶栏背景仍全宽；
                        // 非详情页不加，避免影响横向滚动区块的全宽）
                        .then(
                            if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                                Modifier.padding(end = yos.music.player.ui.theme.LocalSettingsDetailEndInset.current)
                            else Modifier
                        )
                        .then(if (useLegacyHaze) Modifier.haze(hazeState) else Modifier)
                        .overScrollVertical(controller = overscrollController),
                    flingBehavior = rememberOverscrollFlingBehavior(controller = overscrollController) { state },
                    columns = GridCells.Fixed(columns()),
                    horizontalArrangement = Arrangement.spacedBy(15.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(
                        start = 18.dp,
                        end = 18.dp,
                        top = if (showLargeTitle) 54.dp else 66.dp
                    )
                ) {
                    if (showLargeTitle) {
                        item(key = "title", span = { GridItemSpan(columns()) }) {
                            Column {
                                Spacer(modifier = Modifier.statusBarsPadding())
                                TitleItem(
                                    title = title,
                                    subTitle = subTitle,
                                    rightIcon = if (glassMode.isLiquidGlass) null else rightIcon,
                                    onRightIcon = onRightIcon,
                                    alpha = alpha,
                                    grid = true
                                )
                            }
                        }
                    }
                    content()
                    item("navbar", span = { GridItemSpan(columns()) }) {
                        Spacer(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(134.dp))
                    }
                }
            }
        }

        CompositionLocalProvider(LocalTitleGlassBackdrop provides barBackdropState) {
            TitleBar(
                title = title,
                onBack = if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                    yos.music.player.ui.theme.LocalSettingsPaneBack.current else onBack,
                showSmallTitle = showSmallTitle,
                hazeState = hazeState,
                glassBackdropState = barBackdropState,
                rightBarIcon = rightBarIcon,
                rightIcon = rightIcon,
                onRightIcon = onRightIcon
            )
        }
    }
}

@Composable
private fun BaseTitleList(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    bottomPadding: Dp = 134.dp,
    showLargeTitle: Boolean = true,
    state: LazyListState,
    overscrollController: OverscrollController,
    content: LazyListScope.() -> Unit
) {
    val alpha = rememberAlpha(state, showLargeTitle)
    val showSmallTitle = rememberShowSmallTitle(alpha, state)
    val blurProgress = remember(alpha, showLargeTitle, state) {
        derivedStateOf {
            if (!state.canScrollForward && !state.canScrollBackward) {
                0f
            } else if (!showLargeTitle) {
                if (state.firstVisibleItemIndex > 0) 1f
                else (state.firstVisibleItemScrollOffset / 84f).coerceIn(0f, 1f)
            } else {
                (1f - alpha.value).coerceIn(0f, 1f)
            }
        }
    }
    val rawContainerColor = LocalPageContainerColor.current
    val pageContainerColor = if (rawContainerColor != Color.Unspecified) {
        rawContainerColor
    } else {
        MaterialTheme.colorScheme.background
    }

    val glassMode = SettingsLibrary.liquidGlassRenderMode
    Box(
        Modifier
            .fillMaxSize()
            .titlePageBackground(glassMode.isLiquidGlass, pageContainerColor)
            .clipToBounds()
    ) {
        val hazeState = remember(title) { HazeState() }
        val contentBackdropState = rememberLiquidGlassBackdropState()
        val barBackdropState = rememberLiquidGlassBackdropState()
        val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR

        TitleBackdropStage(
            isLiquidGlass = glassMode.isLiquidGlass,
            contentBackdropState = contentBackdropState,
            barBackdropState = barBackdropState,
            blurProgress = blurProgress,
            pageContainerColor = pageContainerColor
        ) {
            @OptIn(ExperimentalFoundationApi::class)
            CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                LazyColumn(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .titleContentSource(glassMode.isLiquidGlass, contentBackdropState, pageContainerColor)
                        // 设置右栏详情页：列表整体右边距（顶栏背景仍全宽；
                        // 非详情页不加，避免影响横向滚动区块的全宽）
                        .then(
                            if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                                Modifier.padding(end = yos.music.player.ui.theme.LocalSettingsDetailEndInset.current)
                            else Modifier
                        )
                        .then(if (useLegacyHaze) Modifier.haze(hazeState) else Modifier)
                        .overScrollVertical(controller = overscrollController),
                    flingBehavior = rememberOverscrollFlingBehavior(controller = overscrollController) { state },
                    contentPadding = PaddingValues(top = if (showLargeTitle) 54.dp else 66.dp)
                ) {
                    if (showLargeTitle) {
                        item("title") {
                            Column {
                                Spacer(modifier = Modifier.statusBarsPadding())
                                TitleItem(
                                    title = title,
                                    subTitle = subTitle,
                                    rightIcon = if (glassMode.isLiquidGlass) null else rightIcon,
                                    onRightIcon = onRightIcon,
                                    alpha = alpha,
                                    grid = false
                                )
                            }
                        }
                    }
                    content()
                    item("navbar") {
                        Spacer(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(bottomPadding))
                    }
                }
            }
        }

        CompositionLocalProvider(LocalTitleGlassBackdrop provides barBackdropState) {
            TitleBar(
                title = title,
                onBack = if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                    yos.music.player.ui.theme.LocalSettingsPaneBack.current else onBack,
                showSmallTitle = showSmallTitle,
                hazeState = hazeState,
                glassBackdropState = barBackdropState,
                rightBarIcon = rightBarIcon,
                rightIcon = rightIcon,
                onRightIcon = onRightIcon
            )
        }
    }
}

@Composable
private fun rememberAlpha(state: LazyListState, showLargeTitle: Boolean = true): State<Float> {
    return remember(state, showLargeTitle) {
        derivedStateOf {
            if (!showLargeTitle) return@derivedStateOf 0f
            if (state.firstVisibleItemIndex > 0) return@derivedStateOf 0f
            if (state.firstVisibleItemScrollOffset <= 0) {
                return@derivedStateOf 1f
            }
            val visibleItems = state.layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) return@derivedStateOf 0f
            val titleItem = visibleItems.find { it.index == 0 } ?: return@derivedStateOf 0f
            val currentOffsetY = titleItem.offset
            val height = titleItem.size
            when {
                currentOffsetY >= 0 -> 1f
                height <= 0 -> 1f
                currentOffsetY + height <= 0 -> 0f
                else -> (1f + ((currentOffsetY.toFloat() / height) * 1.8f)).coerceIn(0f, 1f)
            }
        }
    }
}

@Composable
private fun rememberAlpha(state: LazyGridState, showLargeTitle: Boolean = true): State<Float> {
    return remember(state, showLargeTitle) {
        derivedStateOf {
            if (!showLargeTitle) return@derivedStateOf 0f
            if (state.firstVisibleItemIndex > 0) return@derivedStateOf 0f
            if (state.firstVisibleItemScrollOffset <= 0) {
                return@derivedStateOf 1f
            }
            val visibleItems = state.layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) return@derivedStateOf 0f
            val titleItem = visibleItems.find { it.index == 0 } ?: return@derivedStateOf 0f
            val currentOffsetY = titleItem.offset.y
            val height = titleItem.size.height
            when {
                currentOffsetY >= 0 -> 1f
                height <= 0 -> 1f
                currentOffsetY + height <= 0 -> 0f
                else -> (1f + ((currentOffsetY.toFloat() / height) * 1.8f)).coerceIn(0f, 1f)
            }
        }
    }
}

@Composable
private fun rememberShowSmallTitle(alpha: State<Float>, state: LazyListState): State<Boolean> {
    return remember(alpha, state) {
        derivedStateOf {
            alpha.value <= 0f && (state.firstVisibleItemIndex > 0 || state.layoutInfo.visibleItemsInfo.isNotEmpty())
        }
    }
}

@Composable
private fun rememberShowSmallTitle(alpha: State<Float>, state: LazyGridState): State<Boolean> {
    return remember(alpha, state) {
        derivedStateOf {
            alpha.value <= 0f && (state.firstVisibleItemIndex > 0 || state.layoutInfo.visibleItemsInfo.isNotEmpty())
        }
    }
}

@Composable
fun TitleBarIcon(modifier: Modifier = Modifier, icon: ImageVector? = null, onBack: (() -> Unit)? = null) {
    if (icon == null) return
    val glassMode = SettingsLibrary.liquidGlassRenderMode
    val glassBackdrop = LocalTitleGlassBackdrop.current
    val isDark = isFlamingoInDarkMode()
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer

    if (glassMode.isLiquidGlass) {
        LiquidGlassIconButton(
            onClick = { onBack?.invoke() },
            backdrop = glassBackdrop,
            isDark = isDark,
            size = 40.dp,
            surfaceContainer = surfaceContainer,
            modifier = Modifier
                .padding(end = 4.dp)
                .then(modifier)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = Color(0xFF141416) withNight Color.White
            )
        }
    } else {
        Box(
            modifier = Modifier
                .padding(end = 4.dp)
                .size(28.dp)
                .then(modifier)
                .background((Color.LightGray withNight Color.DarkGray).copy(alpha = 0.25f), shape = CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    onBack?.invoke()
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

// Both glass captures cover the same full-size list. Paint an opaque background
// only inside the innermost source, before padding and overscroll, so the list,
// progressive blur and top-bar buttons all see it even with no active sampler.
// Keep the original compositing order for translucent and non-glass pages.
private fun Modifier.titlePageBackground(glass: Boolean, color: Color): Modifier =
    if (glass && color.alpha == 1f) this else background(color)

private fun Modifier.titleContentSource(
    glass: Boolean,
    state: LiquidGlassBackdropState,
    color: Color
): Modifier = when {
    !glass -> this
    color.alpha == 1f -> liquidGlassSource(state).background(color)
    else -> liquidGlassSource(state, backgroundColor = color)
}

// Soft, continuous progressive blur tuning for the floating top bar:
// ULTRA runs 0.5x variable-radius content blur; STANDARD runs 1/4-res blur + veil.
// Kept gentle (Nyquist-safe prefilter step < 1px at 3x) with no upper plateau.
private val TitleProgressiveBlurExtraHeight = 92.dp
private const val TitleProgressiveBlurMaxDp = 11f
private const val TitleProgressiveBlurCurveExponent = 1.35f
private const val TitleProgressiveBlurVeilAlphaLight = 0.54f
private const val TitleProgressiveBlurVeilAlphaDark = 0.48f

/**
 * Two-stage backdrop for Liquid Glass pages: records the scrollable list into
 * [contentBackdropState], composites [TitleProgressiveBlurOverlay] above it,
 * and exposes the combined result through [barBackdropState] so floating top-bar
 * glass buttons sit strictly above the blur layer and refract the already-blurred
 * strip instead of sampling raw unblurred content underneath.
 */
@Composable
private fun TitleBackdropStage(
    isLiquidGlass: Boolean,
    contentBackdropState: LiquidGlassBackdropState,
    barBackdropState: LiquidGlassBackdropState,
    blurProgress: State<Float>,
    pageContainerColor: Color,
    content: @Composable () -> Unit
) {
    if (!isLiquidGlass) {
        content()
        return
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val isDark = isFlamingoInDarkMode()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .liquidGlassSource(
                state = barBackdropState,
                backgroundColor = if (pageContainerColor.alpha == 1f) Color.Unspecified else pageContainerColor
            )
    ) {
        content()
        TitleProgressiveBlurOverlay(
            blurProgress = blurProgress,
            glassBackdropState = contentBackdropState,
            pageContainerColor = pageContainerColor,
            statusBarTop = statusBarTop,
            isDark = isDark,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

@Composable
private fun TitleProgressiveBlurOverlay(
    blurProgress: State<Float>,
    glassBackdropState: LiquidGlassBackdropState,
    pageContainerColor: Color,
    statusBarTop: Dp,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    // Only flip visibility when crossing 0.001f; read exact progress inside draw()
    // via progressProvider so scrolling never recomposes the overlay composable.
    val visible by remember(blurProgress) {
        derivedStateOf { blurProgress.value > 0.001f }
    }
    if (!visible) return
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarTop + TitleProgressiveBlurExtraHeight)
            .clipToBounds()
            .liquidGlassProgressiveBlur(
                backdrop = glassBackdropState,
                veilColor = pageContainerColor,
                maxBlurDp = TitleProgressiveBlurMaxDp,
                veilMaxAlpha = if (isDark) TitleProgressiveBlurVeilAlphaDark else TitleProgressiveBlurVeilAlphaLight,
                curveExponent = TitleProgressiveBlurCurveExponent,
                progressProvider = { blurProgress.value }
            )
    )
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun TitleBar(
    title: String,
    onBack: (() -> Unit)?,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    showSmallTitle: State<Boolean>,
    hazeState: HazeState,
    glassBackdropState: LiquidGlassBackdropState? = null
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val isDark = isFlamingoInDarkMode()
    val glassMode = SettingsLibrary.liquidGlassRenderMode
    val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
    val buttonGlyphTint = Color(0xFF141416) withNight Color.White

    Box(
        modifier = Modifier.fillMaxWidth()
    ) {
        if (!glassMode.isLiquidGlass && showSmallTitle.value) {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusBarTop + 54.dp)
                    .clickable(enabled = false, onClick = {})
                    .then(
                        if (useLegacyHaze) {
                            Modifier
                                .background(Color.White withNight Color.Black)
                                .hazeChild(
                                    hazeState,
                                    HazeMaterials
                                        .thick(Color.White withNight Color.Black)
                                        .copy(
                                            blurRadius = 32.dp,
                                            backgroundColor = Color.White withNight Color.Black,
                                            tint = (Color.White withNight Color.Black).copy(alpha = 0.7f)
                                        )
                                )
                        } else {
                            Modifier.background(Color.White withNight Color.Black)
                        }
                    )
            )
        }

        Column(
            Modifier.fillMaxWidth()
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        top = statusBarTop + 5.dp,
                        end = yos.music.player.ui.theme.LocalLandscapeEndInset.current
                    )
                    .height(48.dp)
            ) {
                if (onBack != null) {
                    if (glassMode.isLiquidGlass) {
                        LiquidGlassIconButton(
                            onClick = onBack,
                            backdrop = glassBackdropState,
                            isDark = isDark,
                            size = 40.dp,
                            surfaceContainer = surfaceContainer,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 14.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_back),
                                contentDescription = null,
                                modifier = Modifier.size(16.5.dp),
                                tint = buttonGlyphTint
                            )
                        }
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_back),
                            contentDescription = null,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(horizontal = 10.dp)
                                .size(17.5.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onBack
                                ),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 68.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    AnimatedVisibility(
                        visible = showSmallTitle.value,
                        enter = fadeIn(animationSpec = tween(140, easing = EaseOut)) +
                                expandVertically(
                                    expandFrom = Alignment.Top,
                                    clip = false,
                                    animationSpec = tween(140, easing = EaseOut)
                                ),
                        exit = fadeOut(animationSpec = tween(120, easing = EaseInCirc)) +
                                shrinkVertically(
                                    shrinkTowards = Alignment.Top,
                                    clip = false,
                                    animationSpec = tween(120, easing = EaseInCirc)
                                )
                    ) {
                        Text(
                            text = title,
                            fontSize = 18.5.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            style = LocalTextStyle.current.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                lineHeightStyle = LineHeightStyle(
                                    alignment = LineHeightStyle.Alignment.Center,
                                    trim = LineHeightStyle.Trim.None
                                )
                            ),
                            modifier = Modifier
                                .graphicsLayer()
                                .basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }

                if (rightBarIcon != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        rightBarIcon()
                    }
                } else if (glassMode.isLiquidGlass && rightIcon != null) {
                    LiquidGlassIconButton(
                        onClick = { onRightIcon?.invoke() },
                        enabled = onRightIcon != null,
                        backdrop = glassBackdropState,
                        isDark = isDark,
                        size = 40.dp,
                        surfaceContainer = surfaceContainer,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 14.dp)
                    ) {
                        Icon(
                            imageVector = rightIcon,
                            contentDescription = null,
                            modifier = Modifier.size(21.dp),
                            tint = buttonGlyphTint
                        )
                    }
                }
            }

            if (!glassMode.isLiquidGlass) {
                AnimatedVisibility(
                    visible = showSmallTitle.value,
                    enter = fadeIn(animationSpec = tween(120, easing = EaseOut)),
                    exit = fadeOut(animationSpec = tween(120, easing = EaseInCirc))
                ) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(0.12f)
                            .height(1.dp)
                            .background(Color.Black withNight Color.White)
                    )
                }
            }
        }
    }
}

@Composable
private fun TitleItem(
    title: String,
    subTitle: String?,
    rightIcon: ImageVector?,
    onRightIcon: (() -> Unit)?,
    alpha: State<Float>,
    grid: Boolean = false
) {
    Row(
        Modifier
            .padding(horizontal = if (grid) 0.dp else 20.dp)
            .padding(bottom = if (grid) 0.dp else 12.dp, top = 8.dp)
            // 横屏安全区域：大标题与右侧图标在安全区内布局
            .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current)
            .graphicsLayer {
                this.alpha = alpha.value
            }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Text(
                text = title,
                fontSize = 35.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 44.sp,
                style = LocalTextStyle.current.copy(
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.None
                    )
                )
            )
            if (subTitle != null) {
                Text(
                    text = subTitle,
                    modifier = Modifier
                        .alpha(0.5f)
                        .padding(horizontal = 2.5.dp)
                )
            }
        }

        if (rightIcon != null) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .align(Alignment.CenterVertically),
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(
                            enabled = onRightIcon != null,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onRightIcon ?: {}
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = rightIcon,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .size(24.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
