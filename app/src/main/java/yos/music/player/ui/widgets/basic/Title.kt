package yos.music.player.ui.widgets.basic

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseInCirc
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import yos.music.player.ui.rememberTransitionGridState
import yos.music.player.ui.rememberTransitionListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy as LayerCompositingStrategy
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import yos.music.player.dockEase
import yos.music.player.ui.TrackTransition
import yos.music.player.ui.theme.LocalLandscapeEndInset
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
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
import yos.music.liquidglass.LiquidGlassBox
import yos.music.liquidglass.LiquidGlassIconButton
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.liquidglass.LiquidGlassShadow
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.liquidglass.SmoothPillShape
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

@Stable
data class TitleSearchConfig(
    val query: String,
    val onQueryChange: (String) -> Unit,
    val placeholder: String = "搜索"
)

private class TitleSearchAnchors(
    var barRightPx: Float = 0f,
    var searchBtnRightPx: Float = 0f
)

@Composable
fun Title(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    searchConfig: TitleSearchConfig? = null,
    bottomPadding: Dp = 134.dp,
    showLargeTitle: Boolean = true,
    state: LazyListState = rememberTransitionListState(),
    overscrollController: OverscrollController? = null,
    content: LazyListScope.() -> Unit
) =
    BaseTitleList(
        title = title,
        subTitle = subTitle,
        onBack = onBack,
        rightIcon = rightIcon,
        onRightIcon = onRightIcon,
        rightBarIcon = rightBarIcon,
        searchConfig = searchConfig,
        state = state,
        overscrollController = overscrollController ?: rememberOverscrollController(),
        bottomPadding = bottomPadding,
        showLargeTitle = showLargeTitle && !isLandscape(),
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
    searchConfig: TitleSearchConfig? = null,
    columns: () -> Int = { 2 },
    state: LazyGridState = rememberTransitionGridState(),
    content: LazyGridScope.() -> Unit
) =
    BaseTitleGrid(
        title = title,
        subTitle = subTitle,
        onBack = onBack,
        rightIcon = rightIcon,
        onRightIcon = onRightIcon,
        rightBarIcon = rightBarIcon,
        searchConfig = searchConfig,
        columns = columns,
        state = state,
        showLargeTitle = !isLandscape(),
        content = content
    )

@Composable
private fun BaseTitleGrid(
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    searchConfig: TitleSearchConfig? = null,
    columns: () -> Int = { 2 },
    state: LazyGridState,
    showLargeTitle: Boolean = true,
    content: LazyGridScope.() -> Unit
) {
    val alpha = rememberAlpha(state, showLargeTitle)
    val compactFadeDistance = with(LocalDensity.current) { 32.dp.toPx() }
    val blurProgress = remember(alpha, showLargeTitle, state, compactFadeDistance) {
        derivedStateOf {
            if (!state.canScrollForward && !state.canScrollBackward) {
                0f
            } else if (!showLargeTitle) {
                if (state.firstVisibleItemIndex > 0) 1f
                else (state.firstVisibleItemScrollOffset / compactFadeDistance).coerceIn(0f, 1f)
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
    // At scroll=0, nothing sits under the top bar buttons (only solid pageContainerColor).
    // Defer the nested offscreen liquidGlassSource capture via enabledProvider so scrolling
    // never recomposes Title/TitleBar or triggers first-scroll FBO allocation churn.
    val needsLiveTopGlass = remember(state, glassMode) {
        derivedStateOf {
            glassMode.isLiquidGlass &&
                (state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0)
        }
    }
    val captureEnabledProvider = remember(needsLiveTopGlass) {
        { needsLiveTopGlass.value }
    }
    Box(
        Modifier
            .fillMaxSize()
            .titlePageBackground(glassMode.isLiquidGlass, pageContainerColor)
            .clipToBounds()
    ) {
        val hazeState = remember(title) { HazeState() }
        val contentBackdropState = rememberLiquidGlassBackdropState(
            compositingStrategy = LayerCompositingStrategy.Offscreen
        )
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val topCaptureHeight = statusBarTop + TitleBackdropExtraHeight
        val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR

        val overscrollController = rememberOverscrollController()
        TitleBackdropStage(
            isLiquidGlass = glassMode.isLiquidGlass,
            contentBackdropState = contentBackdropState,
            blurProgress = blurProgress,
            pageContainerColor = pageContainerColor
        ) {
            @OptIn(ExperimentalFoundationApi::class)
            CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                LazyVerticalGrid(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .titleContentSource(
                            glass = glassMode.isLiquidGlass,
                            captureEnabled = true,
                            state = contentBackdropState,
                            color = pageContainerColor,
                            maxCaptureHeight = topCaptureHeight,
                            captureEnabledProvider = captureEnabledProvider
                        )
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
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp + LocalLandscapeEndInset.current,
                        top = titleTopInset(showLargeTitle, onBack != null || rightIcon != null || rightBarIcon != null || searchConfig != null)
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

        val activeBarBackdrop = if (glassMode.isLiquidGlass) contentBackdropState else null
        CompositionLocalProvider(LocalTitleGlassBackdrop provides activeBarBackdrop) {
            TitleBar(
                title = title,
                onBack = if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                    yos.music.player.ui.theme.LocalSettingsPaneBack.current else onBack,
                largeTitleAlpha = alpha,
                hazeState = hazeState,
                glassBackdropState = activeBarBackdrop,
                rightBarIcon = rightBarIcon,
                rightIcon = rightIcon,
                onRightIcon = onRightIcon,
                searchConfig = searchConfig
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
    searchConfig: TitleSearchConfig? = null,
    bottomPadding: Dp = 134.dp,
    showLargeTitle: Boolean = true,
    state: LazyListState,
    overscrollController: OverscrollController,
    content: LazyListScope.() -> Unit
) {
    val alpha = rememberAlpha(state, showLargeTitle)
    val compactFadeDistance = with(LocalDensity.current) { 32.dp.toPx() }
    val blurProgress = remember(alpha, showLargeTitle, state, compactFadeDistance) {
        derivedStateOf {
            if (!state.canScrollForward && !state.canScrollBackward) {
                0f
            } else if (!showLargeTitle) {
                if (state.firstVisibleItemIndex > 0) 1f
                else (state.firstVisibleItemScrollOffset / compactFadeDistance).coerceIn(0f, 1f)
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
    val needsLiveTopGlass = remember(state, glassMode) {
        derivedStateOf {
            glassMode.isLiquidGlass &&
                (state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0)
        }
    }
    val captureEnabledProvider = remember(needsLiveTopGlass) {
        { needsLiveTopGlass.value }
    }
    Box(
        Modifier
            .fillMaxSize()
            .titlePageBackground(glassMode.isLiquidGlass, pageContainerColor)
            .clipToBounds()
    ) {
        val hazeState = remember(title) { HazeState() }
        val contentBackdropState = rememberLiquidGlassBackdropState(
            compositingStrategy = LayerCompositingStrategy.Offscreen
        )
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val topCaptureHeight = statusBarTop + TitleBackdropExtraHeight
        val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR

        TitleBackdropStage(
            isLiquidGlass = glassMode.isLiquidGlass,
            contentBackdropState = contentBackdropState,
            blurProgress = blurProgress,
            pageContainerColor = pageContainerColor
        ) {
            @OptIn(ExperimentalFoundationApi::class)
            CompositionLocalProvider(LocalOverscrollConfiguration provides null) {
                LazyColumn(
                    state = state,
                    modifier = Modifier
                        .fillMaxSize()
                        .titleContentSource(
                            glass = glassMode.isLiquidGlass,
                            captureEnabled = true,
                            state = contentBackdropState,
                            color = pageContainerColor,
                            maxCaptureHeight = topCaptureHeight,
                            captureEnabledProvider = captureEnabledProvider
                        )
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
                    contentPadding = PaddingValues(top = titleTopInset(showLargeTitle, onBack != null || rightIcon != null || rightBarIcon != null || searchConfig != null))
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

        val activeBarBackdrop = if (glassMode.isLiquidGlass) contentBackdropState else null
        CompositionLocalProvider(LocalTitleGlassBackdrop provides activeBarBackdrop) {
            TitleBar(
                title = title,
                onBack = if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                    yos.music.player.ui.theme.LocalSettingsPaneBack.current else onBack,
                largeTitleAlpha = alpha,
                hazeState = hazeState,
                glassBackdropState = activeBarBackdrop,
                rightBarIcon = rightBarIcon,
                rightIcon = rightIcon,
                onRightIcon = onRightIcon,
                searchConfig = searchConfig
            )
        }
    }
}

@Composable
private fun titleTopInset(large: Boolean, hasControls: Boolean): Dp = when {
    // Root tabs without a navigation button do not need an empty toolbar row.
    large && !hasControls -> 12.dp
    large -> 54.dp
    else -> 62.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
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
            size = 44.dp,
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
                .size(44.dp)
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
    captureEnabled: Boolean,
    state: LiquidGlassBackdropState,
    color: Color,
    maxCaptureHeight: Dp = Dp.Unspecified,
    captureEnabledProvider: (() -> Boolean)? = null
): Modifier = when {
    !glass -> this
    color.alpha == 1f -> liquidGlassSource(
        state,
        enabled = captureEnabled,
        maxCaptureHeight = maxCaptureHeight,
        enabledProvider = captureEnabledProvider
    ).background(color)
    else -> liquidGlassSource(
        state,
        enabled = captureEnabled,
        backgroundColor = color,
        maxCaptureHeight = maxCaptureHeight,
        enabledProvider = captureEnabledProvider
    )
}

private val TitleProgressiveBlurExtraHeight = 92.dp
private const val TitleProgressiveBlurMaxDp = 11f
// Capture real rows below the bar for the 3σ blur, with room for texel rounding.
private val TitleBackdropExtraHeight = TitleProgressiveBlurExtraHeight + (3 * TitleProgressiveBlurMaxDp).dp + 3.dp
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
    Box(modifier = Modifier.fillMaxSize()) {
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
    // Keep the progressive blur node mounted so its GPU layers and RenderEffect
    // stay warm across scroll-to-top cycles; when progress <= 0.001f draw() returns early.
    val progressProvider = remember(blurProgress) {
        { if (blurProgress.value > 0.001f) 1f else 0f }
    }
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarTop + TitleProgressiveBlurExtraHeight)
            .graphicsLayer {
                clip = true
                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                alpha = blurProgress.value
            }
            .liquidGlassProgressiveBlur(
                backdrop = glassBackdropState,
                veilColor = pageContainerColor,
                maxBlurDp = TitleProgressiveBlurMaxDp,
                veilMaxAlpha = if (isDark) TitleProgressiveBlurVeilAlphaDark else TitleProgressiveBlurVeilAlphaLight,
                curveExponent = TitleProgressiveBlurCurveExponent,
                progressProvider = progressProvider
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
    searchConfig: TitleSearchConfig? = null,
    largeTitleAlpha: State<Float>,
    hazeState: HazeState,
    glassBackdropState: LiquidGlassBackdropState? = null
) {
    // Follow the same drag in both directions, including a reversal halfway
    // through the transition. Only entering/leaving the fade recomposes the bar.
    val showSmallTitle by remember(largeTitleAlpha) { derivedStateOf { largeTitleAlpha.value < 0.5f } }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val isDark = isFlamingoInDarkMode()
    val glassMode = SettingsLibrary.liquidGlassRenderMode
    val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer
    val buttonGlyphTint = Color(0xFF141416) withNight Color.White
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val density = LocalDensity.current
    var searchExpanded by rememberSaveable(title) { mutableStateOf(false) }
    val searchAnchors = remember { TitleSearchAnchors() }

    LaunchedEffect(searchConfig?.query) {
        if (searchConfig != null && searchConfig.query.isNotEmpty() && !searchExpanded) {
            searchExpanded = true
        }
    }

    val closeSearch: () -> Unit = {
        searchConfig?.onQueryChange?.invoke("")
        keyboardController?.hide()
        searchExpanded = false
    }
    BackHandler(enabled = searchConfig != null && searchExpanded, onBack = closeSearch)

    val expandProgress by animateFloatAsState(
        targetValue = if (searchConfig != null && searchExpanded) 1f else 0f,
        animationSpec = if (searchExpanded) {
            tween(durationMillis = 300, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
        } else {
            tween(durationMillis = 230, easing = FastOutSlowInEasing)
        },
        label = "TitleSearchExpand"
    )
    val searchActive = searchConfig != null && (searchExpanded || expandProgress > 0.001f)
    val normalAlpha = (1f - expandProgress * 2.4f).coerceIn(0f, 1f)
    TrackTransition { expandProgress > 0.001f && expandProgress < 0.999f }

    Box(
        modifier = Modifier.fillMaxWidth()
    ) {
        if (!glassMode.isLiquidGlass && showSmallTitle) {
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
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = statusBarTop + 5.dp, end = 12.dp + LocalLandscapeEndInset.current)
                    .height(48.dp)
                    .then(
                        if (searchConfig != null) {
                            Modifier.onGloballyPositioned { coords ->
                                searchAnchors.barRightPx = coords.positionInRoot().x + coords.size.width
                            }
                        } else Modifier
                    )
            ) {
                Layout(
                    modifier = Modifier.fillMaxSize(),
                    content = {
                        Box {
                            if (onBack != null && normalAlpha > 0.01f) {
                                val back = stringResource(R.string.navigation_back)
                                if (glassMode.isLiquidGlass) {
                                    LiquidGlassIconButton(
                                        onClick = { if (!searchExpanded) onBack() },
                                        backdrop = glassBackdropState,
                                        isDark = isDark,
                                        size = 44.dp,
                                        surfaceContainer = surfaceContainer,
                                        modifier = Modifier.graphicsLayer {
                                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                            val s = 0.72f + 0.28f * normalAlpha
                                            scaleX = s
                                            scaleY = s
                                            alpha = normalAlpha
                                        }
                                    ) {
                                        Icon(
                                            painterResource(R.drawable.ic_back),
                                            back,
                                            Modifier.size(18.dp),
                                            tint = buttonGlyphTint
                                        )
                                    }
                                } else {
                                    Box(
                                        Modifier.size(44.dp).clip(CircleShape)
                                            .graphicsLayer {
                                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                                val s = 0.72f + 0.28f * normalAlpha
                                                scaleX = s
                                                scaleY = s
                                                alpha = normalAlpha
                                            }
                                            .clickable(enabled = !searchExpanded, onClick = onBack),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(painterResource(R.drawable.ic_back), back, Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val hasTrailingActions = rightBarIcon != null || rightIcon != null
                            if (searchConfig != null) {
                                if (!searchActive) {
                                    TitleBarIcon(
                                        modifier = Modifier.onGloballyPositioned { coords ->
                                            searchAnchors.searchBtnRightPx = coords.positionInRoot().x + coords.size.width
                                        },
                                        icon = Icons.Rounded.Search
                                    ) {
                                        if (!searchExpanded) searchExpanded = true
                                    }
                                    if (hasTrailingActions) {
                                        Spacer(Modifier.width(4.dp))
                                    }
                                } else if (normalAlpha > 0.01f && hasTrailingActions) {
                                    Spacer(Modifier.width(52.dp))
                                }
                            }
                            if (hasTrailingActions && (!searchActive || normalAlpha > 0.01f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.graphicsLayer {
                                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                        val s = 0.72f + 0.28f * normalAlpha
                                        scaleX = s
                                        scaleY = s
                                        alpha = normalAlpha
                                    }
                                ) {
                                    if (rightBarIcon != null) rightBarIcon()
                                    else if (rightIcon != null && (glassMode.isLiquidGlass || showSmallTitle)) {
                                        TitleBarIcon(icon = rightIcon, onBack = onRightIcon)
                                    }
                                }
                            }
                        }
                        Box {
                            if (showSmallTitle) Text(
                                text = title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() }.graphicsLayer {
                                    val fraction = dockEase(1f - largeTitleAlpha.value * 2f)
                                    alpha = fraction * normalAlpha
                                    translationY = (1f - fraction) * 7.dp.toPx()
                                }
                            )
                        }
                    }
                ) { children, constraints ->
                    // Centre when possible, then shift only as far as needed to clear
                    // the measured controls. Long names never scroll under a button.
                    val loose = constraints.copy(minWidth = 0, minHeight = 0)
                    val back = children[0].measure(loose)
                    val actions = children[1].measure(loose.copy(maxWidth = (loose.maxWidth - back.width).coerceAtLeast(0)))
                    val start = back.width + 8.dp.roundToPx()
                    val end = loose.maxWidth - actions.width - 8.dp.roundToPx()
                    val titleView = children[2].measure(loose.copy(maxWidth = (end - start).coerceAtLeast(0)))
                    val width = constraints.maxWidth
                    val height = constraints.maxHeight
                    layout(width, height) {
                        val centerX = (width - titleView.width) / 2 - 2.dp.roundToPx()
                        val x = centerX.coerceIn(start, maxOf(start, end - titleView.width))
                        back.placeRelative(0, (height - back.height) / 2)
                        actions.placeRelative(width - actions.width, (height - actions.height) / 2)
                        titleView.placeRelative(x, (height - titleView.height) / 2)
                    }
                }

                if (searchActive) {
                    LaunchedEffect(searchExpanded) {
                        if (searchExpanded) {
                            withFrameNanos { }
                            runCatching { focusRequester.requestFocus() }
                            keyboardController?.show()
                        }
                    }
                    BoxWithConstraints(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        val p = expandProgress.coerceIn(0f, 1f)
                        val closeSlot = 54.dp
                        val fallbackStartEndPad = if (rightBarIcon != null || rightIcon != null) 54.dp else 4.dp
                        val maxEndPad = (maxWidth - 44.dp).coerceAtLeast(4.dp)
                        val measuredEndPad = if (searchAnchors.barRightPx > 0f && searchAnchors.searchBtnRightPx > 0f) {
                            with(density) { (searchAnchors.barRightPx - searchAnchors.searchBtnRightPx).toDp() }.coerceIn(4.dp, maxEndPad)
                        } else fallbackStartEndPad
                        val pillEndPad = lerp(measuredEndPad, closeSlot, p).coerceAtLeast(0.dp)
                        val maxPillWidth = (maxWidth - closeSlot).coerceAtLeast(44.dp)
                        val pillWidth = lerp(44.dp, maxPillWidth, p)
                        val fieldAlpha = ((p - 0.14f) / 0.66f).coerceIn(0f, 1f)
                        val iconStartPad = lerp(12.dp, 14.dp, p)
                        val closeIconP = ((p - 0.36f) / 0.64f).coerceIn(0f, 1f)
                        val pillContent: @Composable () -> Unit = {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = iconStartPad, end = if (p > 0.25f) 14.dp else 0.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = buttonGlyphTint.copy(alpha = 0.72f + 0.28f * (1f - p)),
                                    modifier = Modifier.size(20.dp)
                                )
                                if (fieldAlpha > 0.01f) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .graphicsLayer { alpha = fieldAlpha },
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        if (searchConfig.query.isEmpty()) {
                                            Text(
                                                text = searchConfig.placeholder,
                                                fontSize = 15.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        BasicTextField(
                                            value = searchConfig.query,
                                            onValueChange = searchConfig.onQueryChange,
                                            singleLine = true,
                                            textStyle = TextStyle(
                                                color = MaterialTheme.colorScheme.onSurface,
                                                fontSize = 15.sp
                                            ),
                                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                            keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .focusRequester(focusRequester)
                                        )
                                    }
                                    if (searchConfig.query.isNotEmpty() && fieldAlpha > 0.2f) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.Cancel,
                                            contentDescription = "清除",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .clickable { searchConfig.onQueryChange("") }
                                        )
                                    }
                                }
                            }
                        }

                        if (glassMode.isLiquidGlass) {
                            LiquidGlassBox(
                                backdrop = glassBackdropState,
                                style = LiquidGlassStyle.regular(isDark, surfaceContainer),
                                shape = SmoothPillShape,
                                shadows = LiquidGlassShadow.barButtonShadows(isDark),
                                pressGlow = false,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = pillEndPad)
                                    .width(pillWidth)
                                    .height(44.dp)
                            ) {
                                pillContent()
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .padding(end = pillEndPad)
                                    .width(pillWidth)
                                    .height(44.dp)
                                    .clip(SmoothPillShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                pillContent()
                            }
                        }

                        if (closeIconP > 0.01f) {
                            if (glassMode.isLiquidGlass) {
                                LiquidGlassIconButton(
                                    onClick = closeSearch,
                                    backdrop = glassBackdropState,
                                    isDark = isDark,
                                    size = 44.dp,
                                    surfaceContainer = surfaceContainer,
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 4.dp)
                                        .graphicsLayer {
                                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                            alpha = closeIconP
                                            val s = 0.72f + 0.28f * closeIconP
                                            scaleX = s
                                            scaleY = s
                                        }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "关闭搜索",
                                        tint = buttonGlyphTint,
                                        modifier = Modifier.size(20.dp).graphicsLayer {
                                            rotationZ = (1f - closeIconP) * -90f
                                        }
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .padding(end = 4.dp)
                                        .size(44.dp)
                                        .graphicsLayer {
                                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                            alpha = closeIconP
                                            val s = 0.72f + 0.28f * closeIconP
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .background((Color.LightGray withNight Color.DarkGray).copy(alpha = 0.25f), shape = CircleShape)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                            onClick = closeSearch
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "关闭搜索",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(19.dp).graphicsLayer {
                                            rotationZ = (1f - closeIconP) * -90f
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!glassMode.isLiquidGlass) {
                AnimatedVisibility(
                    visible = showSmallTitle,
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
            .padding(end = if (grid) 0.dp else LocalLandscapeEndInset.current)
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
                modifier = Modifier.semantics { heading() },
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 41.sp,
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
