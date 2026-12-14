@file:OptIn(ExperimentalSharedTransitionApi::class)
@file:Suppress("DEPRECATION")

package yos.music.player

import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.google.accompanist.navigation.animation.AnimatedNavHost
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.launch
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.UI.Settings.Companion.ExoplayerSetting
import yos.music.player.ui.pages.HomeNav
import yos.music.player.ui.pages.ListenStatsPage
import yos.music.player.ui.pages.library.Library
import yos.music.player.ui.pages.library.LibrarySectionPane
import yos.music.player.ui.pages.library.NormalMusic
import yos.music.player.ui.pages.library.albums.AlbumInfo
import yos.music.player.ui.pages.library.albums.LocalAlbums
import yos.music.player.ui.pages.library.artists.ArtistInfo
import yos.music.player.ui.pages.library.artists.LocalArtists
import yos.music.player.ui.pages.library.playlists.PlayLists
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
import yos.music.player.ui.widgets.basic.BottomNavigator
import yos.music.player.ui.widgets.basic.NavItem
import yos.music.player.ui.widgets.basic.PaneDivider
import yos.music.player.ui.widgets.basic.SideNavigator
import yos.music.player.ui.widgets.basic.SideNavigatorWidth
import yos.music.player.ui.widgets.basic.YosWrapper

@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun SharedTransitionScope.AppNavHost(
    navController: NavHostController,
    pagerState: PagerState,
    hazeState: HazeState,
    isLandscapeNow: Boolean,
    landscapeRailInset: Dp,
    onLabelChange: (String) -> Unit
) {
    val context = LocalContext.current
    YosWrapper {
        val offsetSpec = spring<IntOffset>(stiffness = 300f, dampingRatio = 0.85f)
        AnimatedNavHost(
            // haze 内容源常驻，不随播放页展开/收起挂摘：
            // 否则底栏模糊背景会在切换帧采样不到内容源，出现底部闪条
            modifier = Modifier
                .then(
                    if (SettingsLibrary.BarBlurEffect) {
                        Modifier.haze(state = hazeState)
                    } else {
                        Modifier
                    }
                )
                // 横屏避开左侧导航栏；右侧不整体 padding（页面背景需铺满全宽，
                // 否则露出主 Surface 纯白底）——右缘元素消费 LocalLandscapeEndInset
                .then(
                    if (isLandscapeNow) {
                        Modifier.padding(
                            start = landscapeRailInset + SideNavigatorWidth
                        )
                    } else {
                        Modifier
                    }
                ),
            navController = navController,
            startDestination = UI.HomePage,
            enterTransition = { slideInHorizontally(offsetSpec) { it } },
            exitTransition = { slideOutHorizontally(offsetSpec) { -it } },
            popEnterTransition = { slideInHorizontally(offsetSpec) { -it } },
            popExitTransition = { slideOutHorizontally(offsetSpec) { it } }
        ) {
            composable(UI.HomePage) {
                HomeNav(
                    navController,
                    pagerState
                ) {
                    onLabelChange(it)
                }
            }
            composable(UI.Library) {
                Library(navController)
            }

            // 横屏下这些整页路由统一渲染为资料库分栏（带初始分栏映射），
            // 竖屏时保持原整页行为
            composable(UI.PlayLists) {
                if (isLandscapeNow) Library(
                    navController,
                    initialPane = LibrarySectionPane.Playlists
                ) else PlayLists(navController, onBack = { navController.popBackStack() })
            }
            composable(UI.NormalMusic) {
                if (isLandscapeNow) {
                    // 歌曲页=歌曲分栏；歌单详情=播放列表分栏压歌单
                    val target = LibraryObject.getTargetListWithTitle()
                    val songsLabel = context.getString(R.string.page_library_songs)
                    if (target.first == songsLabel) Library(navController) else Library(
                        navController,
                        initialPane = LibrarySectionPane.Playlists,
                        initialDetail = target.first
                    )
                } else NormalMusic(navController, onBack = { navController.popBackStack() })
            }
            composable(UI.LocalAlbums) {
                if (isLandscapeNow) Library(
                    navController,
                    initialPane = LibrarySectionPane.Albums
                ) else LocalAlbums(
                    navController,
                    this@AppNavHost,
                    this@composable,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(UI.LocalArtists) {
                if (isLandscapeNow) Library(
                    navController,
                    initialPane = LibrarySectionPane.Artists
                ) else LocalArtists(navController, onBack = { navController.popBackStack() })
            }
            composable(UI.ArtistInfo) {
                if (isLandscapeNow) Library(
                    navController,
                    initialPane = LibrarySectionPane.Artists,
                    initialDetail = LibraryObject.getTargetArtistName()
                ) else ArtistInfo(navController, onBack = { navController.popBackStack() })
            }

            composable(UI.ListenStats) {
                ListenStatsPage(navController)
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
                    onBack = { navController.popBackStack() }
                )
            }

            composable(UI.Settings.Main) {
                Settings(navController)
            }
            composable(UI.Settings.LibraryOverview) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.LibraryOverview)
                else LibraryOverview(navController)
            }
            composable(UI.Settings.LyricGetter) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.LyricGetter)
                else LyricGetter(navController)
            }
            composable(ExoplayerSetting) {
                ExoPlayerSettings(navController)
            }
            composable(UI.Settings.About) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.About)
                else About(navController)
            }
            composable(UI.Settings.MediaCodec) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.MediaCodec)
                else MediaCodec(navController)
            }

            composable(UI.Settings.LyricSetting) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.LyricSetting)
                else LyricSetting(navController)
            }
            composable(UI.Settings.UserInterfaceSetting) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.UserInterfaceSetting)
                else UserInterfaceSetting(navController)
            }
            composable(UI.Settings.NotificationSetting) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.NotificationSetting)
                else NotificationSetting(navController)
            }
            composable(UI.Settings.RemoteServerManagement) {
                if (isLandscapeNow) Settings(navController, initialPage = UI.Settings.RemoteServerManagement)
                else yos.music.player.ui.pages.settings.remote.RemoteServerManagement(navController)
            }
            composable(
                UI.Settings.RemoteFolderPicker,
                arguments = listOf(navArgument("serverId") { type = NavType.StringType })
            ) {
                val serverId = it.arguments?.getString("serverId")
                yos.music.player.ui.pages.settings.remote.RemoteFolderPicker(navController, serverId)
            }
        }
    }
}

@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun MainNavigationChrome(
    navController: NavHostController,
    pagerState: PagerState,
    route: State<String>,
    nowLabel: MutableState<String>,
    hazeState: HazeState,
    sheetState: PlayerSheetState,
    isLandscapeNow: Boolean,
    landscapeRailInset: Dp,
    navBarBottom: Dp,
    onBottomBarHeightChanged: (Int) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    YosWrapper {
        val color = Color(0xFFF5F5F5) withNight Color.Black
        // Keep the fade above the tabs; navigation insets only extend the opaque part.
        val bottomMaskHeight = if (isLandscapeNow) 76.dp else navBarBottom + 128.dp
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
            val settingsLabel = stringResource(id = R.string.page_settings_title)
            val navItems = buildList {
                add(
                    NavItem(
                        stringResource(id = R.string.page_home_title),
                        R.drawable.flamingo_icon
                    )
                )
                add(
                    NavItem(
                        stringResource(id = R.string.page_library_title),
                        R.drawable.ic_uitabbar_library
                    )
                )
                // 横屏侧栏多一个设置入口；竖屏底栏保持两项
                if (isLandscapeNow) {
                    add(NavItem(settingsLabel, R.drawable.ic_tab_settings))
                }
            }
            val onTabSelected: (String) -> Unit = {
                nowLabel.value = it

                val home = context.getString(R.string.page_home_title)
                val library = context.getString(R.string.page_library_title)
                when (it) {
                    // 设置不是 pager 页，直接整页路由。已在设置主页时重复点击
                    // 不重播进入动画；在设置子页时退回设置主页而非再压一层
                    settingsLabel -> when (navController.currentDestination?.route) {
                        UI.Settings.Main -> Unit
                        else -> if (!navController.popBackStack(
                                UI.Settings.Main, inclusive = false
                            )
                        ) navController.toUI(UI.Settings.Main)
                    }

                    else -> if (route.value == UI.HomePage) {
                        scope.launch {
                            pagerState.animateScrollToPage(
                                when (it) {
                                    home -> 0
                                    library -> 1
                                    else -> 0
                                }
                            )
                        }
                    } else {
                        scope.launch {
                            pagerState.scrollToPage(
                                when (it) {
                                    home -> 0
                                    library -> 1
                                    else -> 0
                                }
                            )
                        }
                        navController.popBackStack(
                            UI.HomePage,
                            false
                        )
                    }
                }
            }

            // 侧栏高亮跟随真实路由：进入设置（含其子页）时
            // 高亮"设置"，返回时按 pager 当前页恢复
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
                    UI.Settings.RemoteServerManagement
                )
            }
            LaunchedEffect(route.value, pagerState.currentPage) {
                nowLabel.value = when {
                    route.value in settingsRoutes ||
                        route.value.startsWith(UI.Settings.RemoteFolderPicker) ->
                        settingsLabel

                    else -> when (pagerState.currentPage) {
                        1 -> context.getString(R.string.page_library_title)
                        else -> context.getString(R.string.page_home_title)
                    }
                }
            }
            // 横屏左侧栏渐变：左缘实色向右淡出（镜像底栏"下实上淡"）；
            // 端点随栏宽（含挖孔让位增量）同步
            val railBrush = remember(color, density, landscapeRailInset) {
                Brush.horizontalGradient(
                    0f to color,
                    0.55f to color.copy(alpha = 0.6f),
                    1f to Color.Transparent,
                    endX = with(density) { (SideNavigatorWidth + landscapeRailInset).toPx() }
                )
            }
            // 背景
            // 底层常驻静态渐变；实时模糊层仅在收起静止后 240ms 淡入盖上、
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
            if (SettingsLibrary.BarBlurEffect) {
                val settled = remember("MainActivity_barSettled") {
                    derivedStateOf { sheetState.progress == 0f }
                }
                val blurAlpha = animateFloatAsState(
                    targetValue = if (settled.value) 1f else 0f,
                    animationSpec = tween(240),
                    label = "barBlurAlpha"
                )
                if (blurAlpha.value > 0.01f) {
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

            if (isLandscapeNow) {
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
                        nowLabel = { nowLabel.value },
                        onLabelChange = onTabSelected,
                        items = navItems,
                        // 栏本体保持原样式（渐变从屏幕左缘开始），
                        // 仅图标+文字缩进避开挖孔
                        contentStartInset = landscapeRailInset,
                        modifier = Modifier
                    )
                }
            } else {
                BottomNavigator(
                    nowLabel = { nowLabel.value },
                    onLabelChange = onTabSelected,
                    items = navItems,
                    modifier = Modifier.onSizeChanged {
                        onBottomBarHeightChanged(it.height)
                    }
                )
            }
        }
    }
}
