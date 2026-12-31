@file:OptIn(ExperimentalSharedTransitionApi::class)
@file:Suppress("DEPRECATION")

package yos.music.player

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.input.nestedscroll.nestedScroll
import yos.music.player.ui.pages.library.LibrarySearchPage
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import androidx.compose.material3.MaterialTheme
import yos.music.liquidglass.LiquidGlassBackdropState
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.liquidglass.liquidGlassSource
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.ui.NavigationTransitions
import yos.music.player.ui.UI
import yos.music.player.ui.UI.Settings.Companion.ExoplayerSetting
import yos.music.player.ui.canTransitionNavigate
import yos.music.player.ui.safePopBackStack
import yos.music.player.ui.pages.HomeNav
import yos.music.player.ui.pages.ListenStatsPage
import yos.music.player.ui.pages.PlayCountStatsPage
import yos.music.player.ui.pages.MainTabIndex
import yos.music.player.ui.pages.MainTabState
import yos.music.player.ui.pages.library.DownloadQueuePage
import yos.music.player.ui.pages.library.DownloadsPage
import yos.music.player.ui.pages.library.Library
import yos.music.player.ui.pages.library.LibrarySectionPane
import yos.music.player.ui.pages.library.LocalComposers
import yos.music.player.ui.pages.library.LocalDecades
import yos.music.player.ui.pages.library.LocalFolders
import yos.music.player.ui.pages.library.LocalGenres
import yos.music.player.ui.pages.library.NormalMusic
import yos.music.player.ui.pages.library.albums.AlbumInfo
import yos.music.player.ui.pages.library.albums.LocalAlbums
import yos.music.player.ui.pages.library.artists.ArtistInfo
import yos.music.player.ui.pages.library.artists.LocalArtists
import yos.music.player.ui.pages.library.playlists.PlayLists
import yos.music.player.ui.pages.settings.DownloadAndCache
import yos.music.player.ui.pages.settings.Settings
import yos.music.player.ui.pages.settings.audio.exoPlayer.ExoPlayerSettings
import yos.music.player.ui.pages.settings.audio.exoPlayer.MediaCodec
import yos.music.player.ui.pages.settings.extend.statusBarLyric.LyricGetter
import yos.music.player.ui.pages.settings.library.LibraryOverview
import yos.music.player.ui.pages.settings.others.About
import yos.music.player.ui.pages.settings.performance.LyricSetting
import yos.music.player.ui.pages.settings.performance.NotificationSetting
import yos.music.player.ui.pages.settings.performance.userinterface.UserInterfaceSetting
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.NavItem
import yos.music.player.ui.widgets.basic.PaneDivider
import yos.music.player.ui.widgets.basic.SideNavigator
import yos.music.player.ui.widgets.basic.SideNavigatorWidth
import yos.music.player.ui.widgets.basic.YosWrapper

@Composable
private fun AnimatedContentScope.TransitionCachedRoute(
    sharedTransitionActive: () -> Boolean,
    cacheOnEnter: Boolean = false,
    content: @Composable () -> Unit
) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val sliding = transition.currentState != transition.targetState
                val shouldCache = sliding && !sharedTransitionActive() &&
                    (transition.targetState == EnterExitState.PostExit || cacheOnEnter)
                compositingStrategy = if (shouldCache) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
            }
    ) {
        content()
    }
}

@Composable
internal fun SharedTransitionScope.AppNavHost(
    navController: NavHostController,
    dock: MusicDock,
    tabState: MainTabState,
    hazeState: HazeState,
    glassBackdropState: LiquidGlassBackdropState,
    isLandscapeNow: Boolean,
    landscapeRailInset: Dp,
    onLabelChange: (String) -> Unit
) {
    val glassMode = SettingsLibrary.liquidGlassRenderMode
    val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR
    YosWrapper {
        val safeBack = remember(navController) { { navController.safePopBackStack(); Unit } }
        NavHost(
            // 背景源常驻，不随播放页展开/收起挂摘：
            // 否则底栏液态玻璃/模糊背景会在切换帧采样不到内容源，出现底部闪条
            modifier = Modifier
                .nestedScroll(dock.travel)
                .then(
                    when {
                        glassMode.isLiquidGlass -> Modifier.liquidGlassSource(
                            state = glassBackdropState,
                            enabled = true,
                            backgroundColor = MaterialTheme.colorScheme.background
                        )
                        useLegacyHaze -> Modifier.haze(state = hazeState)
                        else -> Modifier
                    }
                )
                // 横屏避开左侧导航栏并严格裁剪左缘，防止页面切换滑出动画渗入侧边栏；
                // 右侧不整体 padding（页面背景需铺满全宽，否则露出主 Surface 纯白底）——右缘元素消费 LocalLandscapeEndInset
                .then(
                    if (isLandscapeNow) {
                        Modifier
                            .padding(
                                start = landscapeRailInset + SideNavigatorWidth
                            )
                            .clipToBounds()
                    } else {
                        Modifier
                    }
                ),
            navController = navController,
            startDestination = UI.HomePage,
            enterTransition = NavigationTransitions.enter,
            exitTransition = {
                if (targetState.destination.route == UI.Search) fadeOut(tween(170))
                else NavigationTransitions.exit(this)
            },
            popEnterTransition = {
                if (initialState.destination.route == UI.Search) fadeIn(tween(190))
                else NavigationTransitions.popEnter(this)
            },
            popExitTransition = NavigationTransitions.popExit
        ) {
            composable(UI.HomePage) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }, cacheOnEnter = true) {
                    HomeNav(
                        navController,
                        tabState
                    ) {
                        onLabelChange(it)
                    }
                }
            }
            composable(UI.Search, enterTransition = { fadeIn(tween(210)) }, popExitTransition = { fadeOut(tween(155)) }) {
                val query = viewModel<LibraryQuery>(it)
                LibrarySearchPage(navController, query.text, query::edit)
            }
            composable(UI.Library) {
                Library(navController)
            }

            // 横屏下这些整页路由统一渲染为资料库分栏（带初始分栏映射），
            // 竖屏时保持原整页行为
            composable(UI.PlayLists) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Playlists
                    ) else PlayLists(navController, onBack = safeBack)
                }
            }
            composable(UI.Downloads) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Downloads
                    ) else DownloadsPage(
                        navController = navController,
                        onBack = safeBack
                    )
                }
            }
            composable(UI.DownloadQueue) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    DownloadQueuePage(onBack = safeBack)
                }
            }

            composable(UI.NormalMusic) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) {
                        // 歌曲页=歌曲分栏；已下载=已下载分栏；歌单详情=播放列表分栏压歌单
                        when (LibraryObject.getTargetListKind()) {
                            LibraryListKind.DOWNLOADS -> Library(navController, initialPane = LibrarySectionPane.Downloads)
                            LibraryListKind.SONGS -> Library(navController)
                            else -> Library(
                                navController,
                                initialPane = LibrarySectionPane.Playlists,
                                initialDetail = LibraryObject.getTargetListWithTitle().first
                            )
                        }
                    } else NormalMusic(
                        navController,
                        onBack = safeBack,
                        animatedContentScope = this@composable
                    )
                }
            }
            composable(UI.LocalAlbums) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Albums
                    ) else LocalAlbums(
                        navController,
                        this@AppNavHost,
                        this@composable,
                        onBack = safeBack
                    )
                }
            }
            composable(UI.LocalArtists) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Artists
                    ) else LocalArtists(navController, onBack = safeBack)
                }
            }
            composable(UI.LocalGenres) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Genres
                    ) else LocalGenres(navController, onBack = safeBack)
                }
            }
            composable(UI.LocalDecades) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Decades
                    ) else LocalDecades(navController, onBack = safeBack)
                }
            }
            composable(UI.LocalFolders) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Folders
                    ) else LocalFolders(navController, onBack = safeBack)
                }
            }
            composable(UI.LocalComposers) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Composers
                    ) else LocalComposers(navController, onBack = safeBack)
                }
            }
            composable(UI.ArtistInfo) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Library(
                        navController,
                        initialPane = LibrarySectionPane.Artists,
                        initialDetail = LibraryObject.getTargetArtistName()
                    ) else ArtistInfo(
                        navController,
                        animatedContentScope = this@composable,
                        onBack = safeBack
                    )
                }
            }

            composable(UI.ListenStats) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    ListenStatsPage(navController)
                }
            }

            composable(UI.PlayCountStats) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    PlayCountStatsPage(navController, onBack = safeBack)
                }
            }

            composable(UI.EditMetadata) {
                yos.music.player.ui.widgets.basic.SongMetadataEditPage(navController)
            }

            composable(UI.AlbumInfo) {
                if (isLandscapeNow) Library(
                    navController,
                    initialPane = LibrarySectionPane.Albums,
                    initialDetail = LibraryObject.getTargetAlbumName()
                ) else AlbumInfo(
                    navController,
                    this@AppNavHost,
                    this@composable,
                    onBack = safeBack
                )
            }

            composable(UI.Settings.Main) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    Settings(navController)
                }
            }
            composable(UI.Settings.LibraryOverview) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.LibraryOverview)
                    else LibraryOverview(navController)
                }
            }
            composable(UI.Settings.LyricGetter) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.LyricGetter)
                    else LyricGetter(navController)
                }
            }
            composable(ExoplayerSetting) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    ExoPlayerSettings(navController)
                }
            }
            composable(UI.Settings.About) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.About)
                    else About(navController)
                }
            }
            composable(UI.Settings.MediaCodec) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.MediaCodec)
                    else MediaCodec(navController)
                }
            }

            composable(UI.Settings.LyricSetting) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.LyricSetting)
                    else LyricSetting(navController)
                }
            }
            composable(UI.Settings.UserInterfaceSetting) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.UserInterfaceSetting)
                    else UserInterfaceSetting(navController)
                }
            }
            composable(UI.Settings.NotificationSetting) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.NotificationSetting)
                    else NotificationSetting(navController)
                }
            }
            composable(UI.Settings.RemoteServerManagement) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.RemoteServerManagement)
                    else yos.music.player.ui.pages.settings.remote.RemoteServerManagement(navController)
                }
            }
            composable(UI.Settings.DownloadAndCache) {
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.DownloadAndCache)
                    else DownloadAndCache(navController)
                }
            }
            composable(
                UI.Settings.RemoteFolderPicker,
                arguments = listOf(navArgument("serverId") { type = NavType.StringType })
            ) {
                val serverId = it.arguments?.getString("serverId")
                TransitionCachedRoute({ this@AppNavHost.isTransitionActive }) {
                    yos.music.player.ui.pages.settings.remote.RemoteFolderPicker(navController, serverId)
                }
            }
        }
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun MainNavigationChrome(
    navController: NavHostController,
    dock: MusicDock,
    tabState: MainTabState,
    route: State<String>,
    nowLabel: MutableState<String>,
    hazeState: HazeState,
    glassBackdropState: LiquidGlassBackdropState,
    sheetState: PlayerSheetState,
    isLandscapeNow: Boolean,
    landscapeRailInset: Dp,
    navBarBottom: Dp,
    onBottomBarHeightChanged: (Int) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val glassMode = SettingsLibrary.liquidGlassRenderMode
    val useLegacyHaze = glassMode == LiquidGlassRenderMode.LEGACY_BLUR

    YosWrapper {
        val defaultColor = Color(0xFFF5F5F5) withNight Color.Black
        val colors = LocalNavigationColors.current
        val color = if (glassMode.isLiquidGlass) defaultColor else colors?.background(defaultColor) ?: defaultColor
        // Keep the fade above the tabs; navigation insets only extend the opaque part.
        val bottomMaskHeight = navBarBottom + if (isLandscapeNow) 76.dp else 128.dp
        val bottomBarBrush = remember(color, density) {
            Brush.verticalGradient(
                0f to Color.Transparent,
                0.35f to color.copy(alpha = 0.6f),
                1f to color,
                endY = with(density) { 48.dp.toPx() }
            )
        }
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            val homeLabel = stringResource(id = R.string.page_home_title)
            val radioLabel = stringResource(id = R.string.page_radio_title)
            val libraryLabel = stringResource(id = R.string.page_library_title)
            val mineLabel = stringResource(id = R.string.page_mine_title)
            val navItems = remember(homeLabel, radioLabel, libraryLabel, mineLabel) {
                listOf(
                    NavItem(homeLabel, R.drawable.flamingo_icon),
                    NavItem(radioLabel, R.drawable.ic_tab_radio),
                    NavItem(libraryLabel, R.drawable.ic_uitabbar_library),
                    NavItem(mineLabel, R.drawable.ic_tab_mine)
                )
            }
            val searchLabel = stringResource(R.string.search_tab)
            // A search is scoped to the point of entry. Reopening it from an
            // album must not pop that album or discard its saved scroll position.
            val openSearch = remember(navController) { { navController.toUI(UI.Search) } }
            val onTabSelected: (String) -> Unit = remember(
                homeLabel,
                radioLabel,
                libraryLabel,
                mineLabel,
                navController,
                tabState,
                route,
                nowLabel
            ) {
                { selected ->
                    nowLabel.value = selected
                    val targetPage = MainTabIndex.pageIndexForLabel(
                        label = selected,
                        homeLabel = homeLabel,
                        radioLabel = radioLabel,
                        libraryLabel = libraryLabel,
                        mineLabel = mineLabel
                    )
                    if (route.value == UI.HomePage) {
                        tabState.animateTo(targetPage)
                    } else if (navController.canTransitionNavigate()) {
                        tabState.snapTo(targetPage)
                        navController.popBackStack(
                            UI.HomePage,
                            false
                        )
                    }
                }
            }

            // Tab 高亮跟随真实路由：进入设置/来源/缓存/关于等二级页时
            // 高亮"我的"，返回时按 pager 当前页恢复
            val settingsRoutes = remember {
                setOf(
                    UI.Settings.Main,
                    UI.Settings.LibraryOverview,
                    UI.Settings.LyricGetter,
                    UI.Settings.ExoplayerSetting,
                    UI.Settings.About,
                    UI.Settings.MediaCodec,
                    UI.Settings.LyricSetting,
                    UI.Settings.UserInterfaceSetting,
                    UI.Settings.NotificationSetting,
                    UI.Settings.RemoteServerManagement,
                    UI.Settings.DownloadAndCache,
                    UI.PlayCountStats
                )
            }
            LaunchedEffect(route.value, tabState.currentPage, homeLabel, radioLabel, libraryLabel, mineLabel) {
                if (route.value == UI.Search) return@LaunchedEffect
                nowLabel.value = MainTabIndex.resolveHighlightedLabel(
                    route = route.value,
                    pagerTargetPage = tabState.currentPage,
                    settingsRoutes = settingsRoutes,
                    homeLabel = homeLabel,
                    radioLabel = radioLabel,
                    libraryLabel = libraryLabel,
                    mineLabel = mineLabel
                )
            }
            // 横屏左侧栏渐变：左缘实色向右淡出（镜像底栏"下实上淡"）；
            // 端点随栏宽（含挖孔让位增量）同步
            val railBrush = remember(defaultColor, density, landscapeRailInset) {
                Brush.horizontalGradient(
                    0f to defaultColor,
                    0.55f to defaultColor.copy(alpha = 0.6f),
                    1f to Color.Transparent,
                    endX = with(density) { (SideNavigatorWidth + landscapeRailInset).toPx() }
                )
            }
            if (glassMode.isLiquidGlass) {
                // Protect Android's on-screen buttons without shading the floating
                // tabs or adding a background to gesture navigation.
                val buttons = WindowInsets.tappableElement.getBottom(density)
                if (buttons > 0 && navBarBottom > 0.dp && !(isLandscapeNow && (route.value == UI.AlbumInfo || route.value == UI.ArtistInfo))) {
                    val barColor = MaterialTheme.colorScheme.background
                    val fade = remember(barColor, density) {
                        Brush.verticalGradient(
                            listOf(barColor.copy(alpha = 0f), barColor),
                            endY = with(density) { 14.dp.toPx() }
                        )
                    }
                    Spacer(Modifier.fillMaxWidth().height(navBarBottom + 14.dp).graphicsLayer {
                        alpha = if (isLandscapeNow) 1f else colors?.backgroundVisibility ?: 1f
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }.background(fade))
                }
            } else {
                // 传统模式：底层常驻静态渐变；实时模糊层仅在收起静止后 240ms 淡入盖上、
                // 展开时淡出。过渡期间露出的是同色系渐变而非页面内容，
                // 避免"先变不透明再恢复模糊"的两段式跳变
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(bottomMaskHeight)
                        // 横屏遮罩与通栏迷你条同区（内容区宽），不横穿侧栏；
                        // 与内容区同步让位刘海
                        .padding(start = if (isLandscapeNow) landscapeRailInset + SideNavigatorWidth else 0.dp)
                        .background(bottomBarBrush)
                )
                if (useLegacyHaze) {
                    val settled = remember(sheetState) {
                        derivedStateOf { sheetState.progress == 0f }
                    }
                    val blurAlpha = animateFloatAsState(
                        targetValue = if (settled.value) 1f else 0f,
                        animationSpec = tween(240),
                        label = "barBlurAlpha"
                    )
                    val showBarBlur = remember(blurAlpha) {
                        derivedStateOf { blurAlpha.value > 0.01f }
                    }
                    if (showBarBlur.value) {
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(bottomMaskHeight)
                                .padding(start = if (isLandscapeNow) landscapeRailInset + SideNavigatorWidth else 0.dp)
                                .graphicsLayer {
                                    alpha = blurAlpha.value
                                    compositingStrategy = CompositingStrategy.Offscreen
                                }
                                // 不透明兜底：模糊效果层偶发缺失的帧显示纯色底
                                .background(color)
                                .hazeChild(
                                    hazeState,
                                    HazeMaterials
                                        .regular(color)
                                        .copy(blurRadius = 48.dp)
                                )
                                .drawWithCache {
                                    onDrawWithContent {
                                        drawContent()
                                        drawRect(
                                            brush = bottomBarBrush,
                                            blendMode = BlendMode.DstIn
                                        )
                                    }
                                }
                        )
                    }
                }
            }

            if (isLandscapeNow) {
                // 横屏一律使用经典固定侧边栏，避免悬浮胶囊在横屏遮挡左侧内容
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        // 栏宽随让位增长：文字可用宽度与原样式一致，不换行
                        .width(SideNavigatorWidth + landscapeRailInset)
                        .background(railBrush)
                ) {
                    // 侧栏与内容之间的竖线，与分栏竖线同源
                    PaneDivider(
                        modifier = Modifier.align(Alignment.CenterEnd)
                    )
                    SideNavigator(
                        nowLabel = { if (dock.searching) searchLabel else nowLabel.value },
                        onLabelChange = { if (it == searchLabel) openSearch() else onTabSelected(it) },
                        items = navItems + NavItem(searchLabel, R.drawable.ic_uitabbar_search),
                        // 栏本体保持原样式（渐变从屏幕左缘开始），
                        // 仅图标+文字缩进避开挖孔
                        contentStartInset = landscapeRailInset,
                        modifier = Modifier.padding(bottom = navBarBottom)
                    )
                }
            } else {
                val entry = navController.currentBackStackEntryAsState().value
                MusicTabBar(
                    dock = dock,
                    query = if (entry?.destination?.route == UI.Search) viewModel<LibraryQuery>(entry) else null,
                    items = navItems,
                    current = nowLabel.value,
                    select = onTabSelected,
                    backdrop = glassBackdropState,
                    bottom = navBarBottom,
                    onHeight = onBottomBarHeightChanged,
                    onSearch = openSearch,
                    onBack = { if (navController.currentDestination?.route == UI.Search) navController.safePopBackStack() }
                )
            }
        }
    }
}
