package yos.music.player.ui.widgets

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import yos.music.player.ui.widgets.effects.HorizontalEdgeFade
import yos.music.player.ui.widgets.effects.LocalHorizontalEdgeFade
import yos.music.player.ui.widgets.effects.horizontalEdgeFade

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LandscapePlayerLayout(
    interactionEnabled: Boolean,
    onClose: () -> Unit,
    artwork: @Composable () -> Unit,
    controls: @Composable BoxScope.(visible: Boolean) -> Unit,
    lyrics: @Composable BoxScope.(visible: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    initialLyrics: Boolean = false,
    onLyricsSelected: (Boolean) -> Unit = {}
) {
    // 收起不重置页码：重新展开回到退出时的页面（控制页/歌词页），与竖屏
    // nowPage 跨收起保留的行为一致
    val pager = rememberPagerState(initialPage = if (initialLyrics) 1 else 0) { 2 }
    val onSelection = rememberUpdatedState(onLyricsSelected)
    LaunchedEffect(pager) {
        // A cancelled swipe must not change the page restored on rotation.
        snapshotFlow { pager.settledPage }.drop(1).collect { page ->
            onSelection.value(page == 1)
        }
    }
    val scope = rememberCoroutineScope()
    // 条件挂载以确保每次展开播放页时 BackHandler 注册到 OnBackPressedDispatcher 栈顶
    if (interactionEnabled) {
        BackHandler {
            if (pager.currentPage != 0 || pager.targetPage != 0) {
                scope.launch { pager.animateScrollToPage(0) }
            } else onClose()
        }
    }
    val endInset = contentPadding.calculateEndPadding(LocalLayoutDirection.current)
    val pagerCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val fadeWidthPx = with(LocalDensity.current) { 32.dp.toPx() }
    val edgeFade = remember(pager, fadeWidthPx) {
        HorizontalEdgeFade(
            leftEdgeInRootPx = { pagerCoords[0]?.takeIf { it.isAttached }?.positionInRoot()?.x ?: 0f },
            fadeWidthPx = { fadeWidthPx },
            offsetFraction = { pager.currentPageOffsetFraction }
        )
    }
    Row(modifier.padding(contentPadding)) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            artwork()
        }
        // 系统边缘拉伸会把控件隔离到透明图层，导致 Plus 混合失去流光背景。
        // 只关闭分页面板的拉伸，Pager 仍负责拖动、惯性和吸附。
        // 左边缘渐变通过 LocalHorizontalEdgeFade 下发到各元素内部，避免外层 saveLayer 截断 BlendMode.Plus。
        CompositionLocalProvider(
            LocalOverscrollConfiguration provides null,
            LocalHorizontalEdgeFade provides edgeFade
        ) {
            HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f).fillMaxHeight().layout { measurable, constraints ->
                    // 将分页视口延至窗口边缘。把安全边距放回每一页，保持静止位置和歌词预排宽度。
                    val extra = endInset.roundToPx()
                    val viewport = measurable.measure(constraints.offset(horizontal = extra))
                    layout(viewport.width - extra, viewport.height) { viewport.placeRelative(0, 0) }
                }.onGloballyPositioned { pagerCoords[0] = it },
                userScrollEnabled = interactionEnabled
            ) { page ->
                val visible = interactionEnabled && (pager.currentPage == page || pager.targetPage == page)
                val pageModifier = if (page == 0) {
                    Modifier.fillMaxSize().padding(end = endInset)
                } else {
                    Modifier.fillMaxSize().padding(end = endInset).horizontalEdgeFade()
                }
                Box(pageModifier) {
                    if (page == 0) controls(visible) else lyrics(visible)
                }
            }
        }
    }
}
