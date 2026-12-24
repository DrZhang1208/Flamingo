package yos.music.player.ui.pages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import yos.music.player.R
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.TabTransitionMode
import yos.music.player.ui.TrackTransition
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.Library
import yos.music.player.ui.pages.library.playlists.PlayLists
import yos.music.player.ui.widgets.basic.YosWrapper
import kotlin.math.roundToInt

/**
 * Single source of truth for top-level tab ordering and route-to-tab highlighting:
 * 0 = 主页, 1 = 歌单, 2 = 资料库, 3 = 我的.
 */
internal object MainTabIndex {
    const val HOME = 0
    const val PLAYLISTS = 1
    const val LIBRARY = 2
    const val MINE = 3
    const val COUNT = 4

    /** 单页滑动时长与缓动（对齐 FlClash TabBarView 风格，舒缓且收尾干脆） */
    const val TAB_SLIDE_DURATION_MS = 320
    const val TAB_SLIDE_MIN_REVERSAL_MS = 120
    val TabSlideEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1.0f)

    /** 渐变切页时长与缓动（默认模式：纯透明渐变溶解，零整页平移开销） */
    const val TAB_FADE_DURATION_MS = 200
    const val TAB_FADE_MIN_REVERSAL_MS = 80
    val TabFadeEasing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

    /**
     * 计算 Tab 切换的水平滑动方向：
     * 无论跨越 1 个还是 3 个 Tab，始终只返回单位方向（-1 / 0 / +1），
     * 保证页面切换位移恒为「1 个页面的距离」，不经过、不组合中间 Tab。
     */
    fun slideDirection(fromPage: Int, toPage: Int): Int = when {
        toPage > fromPage -> 1
        toPage < fromPage -> -1
        else -> 0
    }

    /**
     * 计算双槽切换动画的精确参数，保证快速连点也绝不会出现页面错乱或跳变：
     * - 若动画途中点回 `currentOutgoing`，从当前进度原路平滑折返（`initialProgress = 1f - p`）；
     * - 若动画途中点向第 3 个 Tab，以当前屏幕主视觉页作为新的 `outgoing` 衔接目标页。
     */
    fun planSlide(
        currentOutgoing: Int?,
        currentIncoming: Int,
        currentDirection: Int,
        currentProgress: Float,
        targetPage: Int,
        animate: Boolean,
        baseDurationMs: Int = TAB_SLIDE_DURATION_MS,
        minReversalMs: Int = TAB_SLIDE_MIN_REVERSAL_MS
    ): TabSlidePlan {
        if (!animate || targetPage == currentIncoming) {
            return TabSlidePlan(
                outgoingPage = null,
                incomingPage = targetPage,
                direction = 0,
                initialProgress = 1f,
                durationMs = 0
            )
        }
        val clampedProgress = currentProgress.coerceIn(0f, 1f)
        if (currentOutgoing != null && targetPage == currentOutgoing && clampedProgress < 1f) {
            // 原路折返：outgoing 与 incoming 互换，进度镜像为 (1 - p)，零跳变、零覆盖
            val mirroredProgress = (1f - clampedProgress).coerceIn(0f, 1f)
            val remainingMs = (clampedProgress * baseDurationMs)
                .roundToInt()
                .coerceIn(minReversalMs.coerceAtMost(baseDurationMs), baseDurationMs)
            return TabSlidePlan(
                outgoingPage = currentIncoming,
                incomingPage = currentOutgoing,
                direction = -currentDirection,
                initialProgress = mirroredProgress,
                durationMs = remainingMs
            )
        }
        val anchorOutgoing = if (currentOutgoing != null && clampedProgress < 0.5f) {
            currentOutgoing
        } else {
            currentIncoming
        }
        val dir = slideDirection(anchorOutgoing, targetPage)
        return if (dir == 0) {
            TabSlidePlan(
                outgoingPage = null,
                incomingPage = targetPage,
                direction = 0,
                initialProgress = 1f,
                durationMs = 0
            )
        } else {
            TabSlidePlan(
                outgoingPage = anchorOutgoing,
                incomingPage = targetPage,
                direction = dir,
                initialProgress = 0f,
                durationMs = baseDurationMs
            )
        }
    }

    /** 双槽边缘紧贴位移计算：`outgoing` 与 `incoming` 始终相距恰好 `±widthPx`，绝不重叠。 */
    fun computeLockedOffsets(
        widthPx: Int,
        direction: Int,
        progress: Float
    ): Pair<Float, Float> {
        val w = widthPx.toFloat()
        val p = progress.coerceIn(0f, 1f)
        val outgoingX = -direction * p * w
        val incomingX = direction * (1f - p) * w
        return outgoingX to incomingX
    }

    /**
     * 双槽纯渐变溶解透明度：底层 `outgoing` 保持 1f 不透明，上层 `incoming` 按 `p` 渐入，
     * 合成公式精确等于 `p * incoming + (1 - p) * outgoing`（中段零背景透底且折返连续）。
     */
    fun computeFadeAlphas(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f)
        return 1f to p
    }

    fun pageIndexForLabel(
        label: String,
        homeLabel: String,
        playlistsLabel: String,
        libraryLabel: String,
        mineLabel: String
    ): Int = when (label) {
        homeLabel -> HOME
        playlistsLabel -> PLAYLISTS
        libraryLabel -> LIBRARY
        mineLabel -> MINE
        else -> HOME
    }

    fun labelForPageIndex(
        pageIndex: Int,
        homeLabel: String,
        playlistsLabel: String,
        libraryLabel: String,
        mineLabel: String
    ): String = when (pageIndex) {
        PLAYLISTS -> playlistsLabel
        LIBRARY -> libraryLabel
        MINE -> mineLabel
        else -> homeLabel
    }

    fun resolveHighlightedLabel(
        route: String,
        pagerTargetPage: Int,
        settingsRoutes: Set<String>,
        homeLabel: String,
        playlistsLabel: String,
        libraryLabel: String,
        mineLabel: String
    ): String = when {
        route in settingsRoutes || route.startsWith("RemoteFolderPicker") -> mineLabel
        route == UI.PlayLists -> playlistsLabel
        else -> labelForPageIndex(
            pageIndex = pagerTargetPage,
            homeLabel = homeLabel,
            playlistsLabel = playlistsLabel,
            libraryLabel = libraryLabel,
            mineLabel = mineLabel
        )
    }
}

internal data class TabSlidePlan(
    val outgoingPage: Int?,
    val incomingPage: Int,
    val direction: Int,
    val initialProgress: Float,
    val durationMs: Int
)

@Stable
class MainTabState(initialPage: Int = MainTabIndex.HOME) {
    var currentPage by mutableIntStateOf(initialPage.coerceIn(0, MainTabIndex.COUNT - 1))
        private set

    internal var animateNextTransition: Boolean = true
        private set

    fun animateTo(page: Int) {
        val target = page.coerceIn(0, MainTabIndex.COUNT - 1)
        if (target == currentPage) return
        animateNextTransition = true
        currentPage = target
    }

    fun snapTo(page: Int) {
        val target = page.coerceIn(0, MainTabIndex.COUNT - 1)
        animateNextTransition = false
        currentPage = target
    }

    companion object {
        val Saver: Saver<MainTabState, Int> = Saver(
            save = { it.currentPage },
            restore = { MainTabState(it) }
        )
    }
}

@Composable
fun rememberMainTabState(initialPage: Int = MainTabIndex.HOME): MainTabState =
    rememberSaveable(saver = MainTabState.Saver) {
        MainTabState(initialPage)
    }

@Composable
fun HomeNav(
    navController: NavController,
    tabState: MainTabState,
    nowPageOnChanged: (String) -> Unit
) =
    YosWrapper {
        val context = LocalContext.current
        val home = context.getString(R.string.page_home_title)
        val playlists = context.getString(R.string.page_playlists_tab_title)
        val library = context.getString(R.string.page_library_title)
        val mine = context.getString(R.string.page_mine_title)

        // 仅按需挂载访问过的 Tab：首屏只组合当前 Tab（零启动开销），
        // 访问过的 Tab 保留在组合树内但隐藏时不参与测量/布局/绘制，
        // 再次切回时零整页重建，消除切 Tab 首帧掉帧。
        val visitedPages = remember { mutableStateListOf(tabState.currentPage) }
        if (tabState.currentPage !in visitedPages) {
            visitedPages.add(tabState.currentPage)
        }

        // 双槽过渡状态：最多只有 outgoing + incoming 两页参与过渡；
        // 默认渐变溶解，也可在界面设置中切回单页边缘锁定平移。
        // 用 MutableState 持有本次过渡锁定的模式，避免 MeasurePolicy 闭包捕获旧值，
        // 同时保证单次过渡内时长、缓动与绘制路径完全一致。
        var activeTransitionMode by remember { mutableStateOf(SettingsLibrary.tabTransitionMode) }
        var outgoingPage by remember { mutableStateOf<Int?>(null) }
        var incomingPage by remember { mutableIntStateOf(tabState.currentPage) }
        var slideDirection by remember { mutableIntStateOf(0) }
        val slideProgress = remember { Animatable(1f) }
        TrackTransition { outgoingPage != null || slideProgress.isRunning }

        val configuredTransitionMode = SettingsLibrary.tabTransitionMode
        LaunchedEffect(configuredTransitionMode) {
            if (outgoingPage == null) {
                activeTransitionMode = configuredTransitionMode
            }
        }

        YosWrapper {
            LaunchedEffect(tabState.currentPage) {
                nowPageOnChanged(
                    MainTabIndex.labelForPageIndex(
                        pageIndex = tabState.currentPage,
                        homeLabel = home,
                        playlistsLabel = playlists,
                        libraryLabel = library,
                        mineLabel = mine
                    )
                )
            }
        }

        LaunchedEffect(tabState.currentPage) {
            val target = tabState.currentPage
            if (target !in visitedPages) {
                visitedPages.add(target)
            }
            val mode = SettingsLibrary.tabTransitionMode
            val isFade = mode == TabTransitionMode.FADE
            activeTransitionMode = mode
            val plan = MainTabIndex.planSlide(
                currentOutgoing = outgoingPage,
                currentIncoming = incomingPage,
                currentDirection = slideDirection,
                currentProgress = slideProgress.value,
                targetPage = target,
                animate = tabState.animateNextTransition,
                baseDurationMs = if (isFade) MainTabIndex.TAB_FADE_DURATION_MS else MainTabIndex.TAB_SLIDE_DURATION_MS,
                minReversalMs = if (isFade) MainTabIndex.TAB_FADE_MIN_REVERSAL_MS else MainTabIndex.TAB_SLIDE_MIN_REVERSAL_MS
            )
            outgoingPage = plan.outgoingPage
            incomingPage = plan.incomingPage
            slideDirection = plan.direction
            slideProgress.snapTo(plan.initialProgress)
            if (plan.outgoingPage != null && plan.durationMs > 0) {
                slideProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = plan.durationMs,
                        easing = if (isFade) MainTabIndex.TabFadeEasing else MainTabIndex.TabSlideEasing
                    )
                )
                outgoingPage = null
                slideDirection = 0
                activeTransitionMode = SettingsLibrary.tabTransitionMode
            }
        }

        Layout(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
            content = {
                visitedPages.forEach { page ->
                    key(page) {
                        Box(
                            modifier = Modifier
                                .layoutId(page)
                                .fillMaxSize()
                        ) {
                            when (page) {
                                MainTabIndex.HOME -> Home(navController)
                                MainTabIndex.PLAYLISTS -> PlayLists(
                                    navController = navController,
                                    title = stringResource(id = R.string.page_playlists_tab_title)
                                )
                                MainTabIndex.LIBRARY -> Library(
                                    navController, isActive = tabState.currentPage == MainTabIndex.LIBRARY
                                )
                                MainTabIndex.MINE -> Mine(
                                    navController = navController,
                                    onOpenPlaylistsTab = {
                                        tabState.animateTo(MainTabIndex.PLAYLISTS)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val outPage = outgoingPage
            val inPage = incomingPage
            val dir = slideDirection

            // 仅测量当前可见的 1~2 个槽位，隐藏 Tab 跳过测量与绘制（零布局/GPU 开销）
            val incomingPlaceable = measurables.firstOrNull { it.layoutId == inPage }?.measure(constraints)
            val outgoingPlaceable = if (outPage != null && outPage != inPage) {
                measurables.firstOrNull { it.layoutId == outPage }?.measure(constraints)
            } else {
                null
            }

            layout(width, height) {
                val mode = activeTransitionMode
                if (outgoingPlaceable != null && dir != 0) {
                    if (mode == TabTransitionMode.FADE) {
                        // Keep placement stable. Only the incoming layer changes during a fade.
                        outgoingPlaceable.placeWithLayer(0, 0) {
                            translationX = 0f
                            alpha = 1f
                        }
                        incomingPlaceable?.placeWithLayer(0, 0) {
                            translationX = 0f
                            alpha = slideProgress.value.coerceIn(0f, 1f)
                        }
                    } else {
                        outgoingPlaceable.placeWithLayer(0, 0) {
                            translationX = -dir * slideProgress.value.coerceIn(0f, 1f) * width
                            alpha = 1f
                        }
                        incomingPlaceable?.placeWithLayer(0, 0) {
                            translationX = dir * (1f - slideProgress.value.coerceIn(0f, 1f)) * width
                            alpha = 1f
                        }
                    }
                } else {
                    incomingPlaceable?.placeWithLayer(0, 0) {
                        translationX = 0f
                        alpha = 1f
                    }
                }
            }
        }
    }
