package yos.music.player.ui.widgets.basic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.basicMarquee
import androidx.compose.animation.core.EaseInCirc
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cormor.overscroll.core.overScrollVertical
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import yos.music.player.R
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.withNight

/*@OptIn(ExperimentalCupertinoApi::class)
@Composable
fun NewTitle(
    modifier: Modifier = Modifier,
    title: String,
    subTitle: String? = null,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val state = rememberLazyListState()
    CupertinoScaffold(
        modifier = modifier,
        topBar = {
            CupertinoTopAppBar(
                title = {
                Text(text = title)
                },
                navigationIcon = {
                        CupertinoIcon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                onBack?.invoke()
                            })
                },
                actions = {
                    if (rightIcon != null) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = rememberRipple(
                                        bounded = false
                                    ),
                                    onClick = onRightIcon!!
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = rightIcon,
                                contentDescription = null,
                                modifier = Modifier
                                    .fillMaxSize(),
                                tint = Color.Black withNight Color.White
                            )
                        }
                    }
                }
            )
        }
    ) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize()
        ) {
            content()
        }
    }
}*/

/*@Composable
fun Title(
    title: String,
    subTitle: String? = null,
    individualScroll: Boolean,
    onBack: (() -> Unit)? = null,
    rightIcon: ImageVector? = null,
    onRightIcon: (() -> Unit)? = null,
    content: @Composable () -> Unit
) =
    BaseTitle(
        title = title,
        subTitle = subTitle,
        individualScroll = true,
        onBack = onBack,
        rightIcon = rightIcon,
        onRightIcon = onRightIcon,
        content as Any
    )*/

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
    state: LazyListState = rememberLazyListState(),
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
    state: LazyGridState = rememberLazyGridState(),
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
            state = gridState ?: rememberLazyGridState(),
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
            state = listState ?: rememberLazyListState(),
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

    Box(Modifier.fillMaxSize()) {
        val hazeState = remember(title) { HazeState() }

        LazyVerticalGrid(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                // 设置右栏详情页：列表整体右边距（顶栏背景仍全宽；
                // 非详情页不加，避免影响横向滚动区块的全宽）
                .then(
                    if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                        Modifier.padding(end = yos.music.player.ui.theme.LocalSettingsDetailEndInset.current)
                    else Modifier
                )
                .haze(hazeState)
                .overScrollVertical(),
            flingBehavior = rememberOverscrollFlingBehavior { state },
            columns = GridCells.Fixed(columns()),
            horizontalArrangement = Arrangement.spacedBy(15.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(
                start = 18.dp,
                end = 18.dp/*, bottom = 18.dp*/,
                top = if (showLargeTitle) 54.dp else 66.dp
            )
        ) {
            if (showLargeTitle) {
                item(key = "title", span = { GridItemSpan(columns()) }) {
                    Column {
                        // 该机型上 Accompanist 的状态栏值在隐藏/旋转后不可靠；
                        // foundation 的 statusBarsPadding 随系统真实值走（横屏隐藏后为 0）。
                        Spacer(modifier = Modifier.statusBarsPadding())
                        TitleItem(
                            title,
                            subTitle,
                            rightIcon,
                            onRightIcon,
                            alpha,
                            true
                        )
                    }
                }
            }
            content()
            item("navbar", span = { GridItemSpan(columns()) }) {
                Spacer(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(134.dp))
            }
        }

        TitleBar(
            title = title,
            // 设置横屏右栏内：返回语义改为栏内页面栈（无上层时隐藏返回按钮），
            // 不再用页面自带的 navController 返回（会跳出设置页）
            onBack = if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                yos.music.player.ui.theme.LocalSettingsPaneBack.current else onBack,
            showSmallTitle = showSmallTitle,
            hazeState = hazeState,
            rightBarIcon = rightBarIcon
        )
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
    content: LazyListScope.() -> Unit
) {
    val alpha = rememberAlpha(state, showLargeTitle)
    val showSmallTitle = rememberShowSmallTitle(alpha, state)

    Box(Modifier.fillMaxSize()) {
        val hazeState = remember(title) { HazeState() }

        LazyColumn(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                // 设置右栏详情页：列表整体右边距（顶栏背景仍全宽；
                // 非详情页不加，避免影响横向滚动区块的全宽）
                .then(
                    if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                        Modifier.padding(end = yos.music.player.ui.theme.LocalSettingsDetailEndInset.current)
                    else Modifier
                )
                .haze(hazeState)
                .overScrollVertical(),
            flingBehavior = rememberOverscrollFlingBehavior { state },
            // 顶栏常显（无大标题）时，内容与顶栏分割线之间留一段呼吸间距
            contentPadding = PaddingValues(top = if (showLargeTitle) 54.dp else 66.dp)
        ) {
            if (showLargeTitle) {
                item("title") {
                    Column {
                        // 该机型上 Accompanist 的状态栏值在隐藏/旋转后不可靠；
                    // foundation 的 statusBarsPadding 随系统真实值走（横屏隐藏后为 0）。
                    Spacer(modifier = Modifier.statusBarsPadding())
                        TitleItem(
                            title,
                            subTitle,
                            rightIcon,
                            onRightIcon,
                            alpha,
                            false
                        )
                    }
                }
            }
            content()
            item("navbar") {
                Spacer(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(bottomPadding))
            }
        }

        TitleBar(
            title = title,
            // 设置横屏右栏内：返回语义改为栏内页面栈（无上层时隐藏返回按钮），
            // 不再用页面自带的 navController 返回（会跳出设置页）
            onBack = if (yos.music.player.ui.theme.LocalSettingsDetailPane.current)
                yos.music.player.ui.theme.LocalSettingsPaneBack.current else onBack,
            showSmallTitle = showSmallTitle,
            hazeState = hazeState,
            rightBarIcon = rightBarIcon
        )
    }
}

@Composable
private fun rememberAlpha(state: LazyListState, showLargeTitle: Boolean = true): State<Float> {
    return remember("BaseTitle_alpha") {
        derivedStateOf {
            // 无大标题（顶栏常显模式）时恒为 0，顶栏一直显示
            if (!showLargeTitle) return@derivedStateOf 0f
            val currentOffsetY =
                state.layoutInfo.visibleItemsInfo.find { it.index == 0 }?.offset ?: -1
            val height = state.layoutInfo.visibleItemsInfo.find { it.index == 0 }?.size ?: -1
            when {
                currentOffsetY + height <= 0 -> 0f
                else -> (1f + ((currentOffsetY.toFloat() / height) * 1.8f)).coerceAtLeast(0f)
            }
        }
    }
}

@Composable
private fun rememberAlpha(state: LazyGridState, showLargeTitle: Boolean = true): State<Float> {
    return remember("BaseTitle_alpha") {
        derivedStateOf {
            if (!showLargeTitle) return@derivedStateOf 0f
            val currentOffsetY =
                state.layoutInfo.visibleItemsInfo.find { it.index == 0 }?.offset?.y ?: -1
            val height =
                state.layoutInfo.visibleItemsInfo.find { it.index == 0 }?.size?.height ?: -1
            when {
                currentOffsetY + height <= 0 -> 0f
                else -> (1f + ((currentOffsetY.toFloat() / height) * 1.8f)).coerceAtLeast(0f)
            }
        }
    }
}

@Composable
private fun rememberShowSmallTitle(alpha: State<Float>, state: LazyListState): State<Boolean> {
    return remember("BaseTitle_showSmallTitle") {
        derivedStateOf {
            //println(alpha.value)
            alpha.value <= 0f && state.layoutInfo.visibleItemsInfo.isNotEmpty()
        }
    }
}

@Composable
private fun rememberShowSmallTitle(alpha: State<Float>, state: LazyGridState): State<Boolean> {
    return remember("BaseTitle_showSmallTitle") {
        derivedStateOf {
            //println(alpha.value)

            alpha.value <= 0f && state.layoutInfo.visibleItemsInfo.isNotEmpty()
        }
    }
}

@Composable
fun TitleBarIcon(modifier: Modifier = Modifier, icon: ImageVector? = null, onBack: (() -> Unit)? = null) {
    if (icon != null) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .padding(end = 10.dp)
                .size(28.dp)
                .background((Color.LightGray withNight Color.DarkGray).copy(alpha = 0.25f), shape = CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    onBack?.invoke()
                }.then(modifier),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier
                    .size(19.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
private fun TitleBar(
    title: String,
    onBack: (() -> Unit)?,
    rightBarIcon: @Composable (RowScope.() -> Unit)? = null,
    showSmallTitle: State<Boolean>,
    hazeState: HazeState
) {
    // foundation 实时 insets：accompanist 版在旋转/状态栏显隐后不更新，顶栏高度
    // 会取决于打开时的方向。显式求和（inset+固定高）：内容不被内缩，遮挡面覆盖
    // 状态栏条带；不能用 windowInsetsTopHeight——它的总高=inset 本身，隐藏时塌成 0
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(statusBarTop + 54.dp)
            .clickable(enabled = false, onClick = {})
    ) {
        // Occlusion must be present in the first scrolled frame. Only the title
        // content animates; fading this surface exposes moving list rows.
        if (showSmallTitle.value) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White withNight Color.Black)
                    .then(
                        if (SettingsLibrary.BarBlurEffect)
                            Modifier.hazeChild(
                                hazeState,
                                HazeMaterials
                                    .thick(Color.White withNight Color.Black)
                                    .copy(
                                        blurRadius = 32.dp,
                                        backgroundColor = Color.White withNight Color.Black,
                                        tint = (Color.White withNight Color.Black).copy(alpha = 0.7f)
                                    )
                            )
                        else
                            Modifier.background(Color.White withNight Color.Black)
                    )
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 5.dp)
        ) {
            Box(
                Modifier
                    .height(statusBarTop + 48.dp)
                    // 横屏安全区域：顶栏背景/遮挡层仍全宽到边缘，内容层
                    //（返回键/居中标题/右侧图标）以安全区为布局边界——
                    // 居中以安全区居中，右侧图标不进挖孔
                    .padding(end = yos.music.player.ui.theme.LocalLandscapeEndInset.current),
                contentAlignment = Alignment.CenterStart
            ) {
                if (onBack != null) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_back),
                        contentDescription = null,
                        modifier = Modifier
                            .statusBarsPadding()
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

                Column(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(48.dp)
                        .padding(horizontal = 70.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    AnimatedVisibility(
                        visible = showSmallTitle.value,
                        enter = fadeIn(animationSpec = tween(120, easing = EaseOut)) +
                                expandVertically(
                                    expandFrom = Alignment.Top,
                                    clip = false,
                                    animationSpec = tween(120, easing = EaseOut)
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
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }

                if (rightBarIcon != null) {
                    Row(Modifier.fillMaxSize().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                        rightBarIcon()
                    }
                }
            }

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
                //compositingStrategy = CompositingStrategy.Offscreen
                this.alpha = alpha.value
            }) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Text(
                text = title,
                fontSize = 35.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 40.sp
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
