@file:OptIn(ExperimentalSharedTransitionApi::class)

package yos.music.player

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOutQuart
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.ripple
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import android.widget.Toast
import kotlinx.coroutines.withContext
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.PlayerArtworkBridge
import yos.music.player.ui.widgets.PlayerArtworkBridgeOverlay
import yos.music.player.ui.widgets.MINI_ARTWORK_ENDPOINT
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.libraries.artistsName
import yos.music.player.ui.widgets.rememberNowPlayingArtwork
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.accompanist.insets.ProvideWindowInsets
import com.google.accompanist.navigation.animation.AnimatedNavHost
import com.google.accompanist.systemuicontroller.rememberSystemUiController
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uk.akane.libphonograph.hasScopedStorageWithMediaTypes
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.models.MainViewModel
import yos.music.player.data.models.MediaViewModel
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.UI
import yos.music.player.ui.UI.Settings.Companion.ExoplayerSetting
import yos.music.player.ui.pages.HomeNav
import yos.music.player.ui.pages.ListenStatsPage
import yos.music.player.ui.pages.NowPlaying
import yos.music.player.ui.pages.NowPlayingPage.Album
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
import yos.music.player.ui.pages.settings.performance.userinterface.ScreenCornerSetDialog
import yos.music.player.ui.pages.settings.performance.userinterface.UserInterfaceSetting
import yos.music.player.ui.theme.YosMusicTheme
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.basic.BottomNavigator
import yos.music.player.ui.widgets.basic.SideNavigator
import yos.music.player.ui.widgets.basic.PaneDivider
import yos.music.player.ui.widgets.basic.SideNavigatorWidth
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.NavItem
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.YosWrapper
import java.io.File
import kotlin.math.abs

/*//MediaPlayer全局控制器
var mediaController = yos.music.player.code.MediaController*/

class MainActivity : androidx.activity.ComponentActivity() {

    private val mediaViewModel: MediaViewModel by viewModels()
    private val mainViewModel: MainViewModel by viewModels()

    @Suppress("DEPRECATION")
    @OptIn(
        ExperimentalAnimationApi::class,
        ExperimentalHazeMaterialsApi::class, ExperimentalSharedTransitionApi::class
    )
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installSplashScreen()
        enableEdgeToEdge()
        enableHighRefreshRate()
        setContent {
            // ARR frame-rate votes belong to the actual drawing View; setting
            // only the Window preference does not set the Compose View's vote.
            val drawingView = androidx.compose.ui.platform.LocalView.current
            DisposableEffect(drawingView) {
                val previousRate = if (Build.VERSION.SDK_INT >= 35) drawingView.requestedFrameRate else 0f
                if (Build.VERSION.SDK_INT >= 35) {
                    drawingView.requestedFrameRate = drawingView.display?.supportedModes
                        ?.maxOfOrNull { it.refreshRate } ?: android.view.View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                }
                onDispose {
                    if (Build.VERSION.SDK_INT >= 35) drawingView.requestedFrameRate = previousRate
                }
            }
            // 横屏隐藏状态栏（滑动可短暂呼出），回竖屏恢复
            val orientation = androidx.compose.ui.platform.LocalConfiguration.current.orientation
            val isLandscape = orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            DisposableEffect(isLandscape) {
                val window = (drawingView.context as? android.app.Activity)?.window
                if (window != null) {
                    val controller = androidx.core.view.WindowCompat.getInsetsController(window, drawingView)
                    if (isLandscape) {
                        controller.systemBarsBehavior =
                            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                    } else {
                        controller.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                    }
                }
                onDispose { }
            }
            YosMusicTheme {
                ProvideWindowInsets {
                    val context = LocalContext.current
                    val density = LocalDensity.current

                    val offsetY = remember("MainActivity_offsetY") { Animatable(0f) }
                    val parentHeight =
                        remember("MainActivity_parentHeight") { mutableIntStateOf(0) }
                    val screenCorner = remember("MainActivity_screenCorner") {
                        val corner = SettingsLibrary.ScreenCorner.toIntOrNull() ?: 1
                        if (corner <= 0) 1 else corner
                    }

                    val scope = rememberCoroutineScope()
                    // 实时导航栏高度（底栏留白显式求和用）
                    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

                    /*val parentHeightDp = remember(parentHeight.intValue) {
                        with(density) {
                            parentHeight.intValue.toDp()
                        }
                    }*/


                    /*Surface(
                        modifier = Modifier
                            .fillMaxSize(),
                        color = Color.Transparent,
                        contentColor = Color.Black withNight Color.White
                    ) {*/
                        val miniPlayerHeight = rememberAdaptive(62)
                        val height = remember("MainActivity_height") { mutableIntStateOf(0) }

                        // 横屏：底部 tab 栏移到左侧，页面内容右移让位；
                        // 迷你条收起态平移到侧栏右侧、上滑展开时滑回全宽
                        val isLandscapeNow = isLandscape()

                        // 横屏刘海/挖孔：foundation 响应式 insets（旋转/分发即时更新；
                        // 之前的 ViewTreeObserver 方案在启动即横屏时会读到未分发的旧值）
                        val displayCutout = WindowInsets.displayCutout
                        val cutoutLeftPx = displayCutout.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr)
                        val cutoutRightPx = displayCutout.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr)
                        // 对称安全距离：无论摄像头落在哪一侧，横屏左右两侧都取两侧最大值
                        // 激活，内容不再需要关心挖孔方向
                        val landscapeSafeInset = with(density) {
                            if (isLandscapeNow) maxOf(cutoutLeftPx, cutoutRightPx).toDp() else 0.dp
                        }
                        // 侧栏内容缩进：安全距离抵扣图标自带的 24dp 起始内边距（留 6dp 间隙），
                        // 全额让位会显得过大的空白
                        val landscapeRailInset = (landscapeSafeInset - 18.dp).coerceAtLeast(0.dp)
                        val landscapeContentEndInset = landscapeSafeInset

                        val navHeight = remember("MainActivity_navHeight") {
                            with(density) {
                                height.intValue.toDp().plus(miniPlayerHeight)
                            }
                        }
                        // 逻辑初始化区域
                        val navController = rememberNavController()
                        val navSpec = spring(
                            stiffness = 400f,
                            dampingRatio = 1f,
                            visibilityThreshold = 0.001f
                        )
                        DisposableEffect(navController) {
                            yos.music.player.ui.widgets.basic.SongMetadataEditorHost.bindNavController(
                                navController = navController,
                                closeNowPlaying = {
                                    scope.launch {
                                        offsetY.animateTo(0f, animationSpec = navSpec)
                                    }
                                }
                            )
                            onDispose {
                                yos.music.player.ui.widgets.basic.SongMetadataEditorHost.unbindNavController(navController)
                            }
                        }
                        // Match the critically damped cover-to-lyrics motion, with
                        // a responsive nonlinear transition for mini-to-full travel.
                        val playerOpenSpec = spring<Float>(
                            stiffness = 320f,
                            dampingRatio = 1f,
                            visibilityThreshold = 0.001f
                        )
                        // Gesture settling must respond equally in both directions;
                        // click and drag both preserve velocity and interruption.
                        val playerDragSpec = spring<Float>(
                            stiffness = 300f,
                            dampingRatio = 1f,
                            visibilityThreshold = 0.001f
                        )
                        // val scaffoldState = rememberBottomSheetScaffoldState()
                        val route = rememberSaveable(key = "MainActivity_route") {
                            mutableStateOf(UI.HomePage)
                        }
                        // 记录当前路线

                        YosWrapper {
                            val backstackEntry =
                                navController.currentBackStackEntryAsState()
                            route.value =
                                backstackEntry.value?.destination?.route ?: UI.HomePage
                        }

                        // 显示控制区域
                        val yosBottomSheetConfig = object {
                            val progress
                                get() = if (parentHeight.intValue == 0) 0f else abs(offsetY.value / parentHeight.intValue).coerceIn(
                                    0f,
                                    1f
                                )
                            val menuAlpha
                                get() = 1f - progress
                            val mainContainerCardScale
                                get() = 0.9f + (0.1f * menuAlpha)
                            val thisShowCorner
                                get() = progress > 0f

                            val barShowCorner
                                get() = progress < 1f
                            val showMenu
                                get() = progress < 1f

                            val barShapeValue
                                get() = lerp(12, screenCorner, progress)

                            val RTCorner
                                get() = screenCorner == 0
                        }

                        val showNowPlaying = remember("MainActivity_showNowPlaying") {
                            derivedStateOf {
                                // 阈值取高位：收起动画接近完成（menuAlpha>0.9）才退出展开态，
                                // 避免系统栏图标明暗在收起早期翻转、触发系统侧重绘底栏造成闪烁
                                yosBottomSheetConfig.menuAlpha < 0.9f
                            }
                        }

                        val nowPageNowPlaying =
                            rememberSaveable(key = "MainActivity_nowPageNowPlaying") {
                                mutableStateOf(Album)
                            }

                        val hazeState = remember { HazeState() }

                        YosWrapper {
                            val isNight = isFlamingoInDarkMode()
                            if (showNowPlaying.value) {
                                rememberSystemUiController().run {
                                    setNavigationBarColor(
                                        Color.Transparent,
                                        darkIcons = false,
                                        navigationBarContrastEnforced = false
                                    )
                                    setStatusBarColor(Color.Transparent, darkIcons = false)
                                    var activity = LocalContext.current as? Activity
                                    DisposableEffect(Unit) {
                                        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                        onDispose {
                                            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                            activity = null
                                        }
                                    }
                                }
                            } else {
                                rememberSystemUiController().run {
                                    setNavigationBarColor(
                                        color = Color.Transparent,
                                        darkIcons = !isNight,
                                        navigationBarContrastEnforced = false
                                    )

                                    setStatusBarColor(Color.Transparent, darkIcons = !isNight)
                                }
                            }
                        }

                        // 导航区域
                        val defaultHome = stringResource(id = R.string.page_home_title)

                        val nowLabel = rememberSaveable(key = "MainActivity_nowLabel") {
                            mutableStateOf(defaultHome)
                        }

                        val pagerState = rememberPagerState(pageCount = { 2 })

                        // 以下为实际显示

                        // 主界面
                        YosWrapper {
                            // 形状值在动画期间不变，提到层外避免每帧新建实例触发 outline 重算
                            val mainCardShape = remember(screenCorner) {
                                YosRoundedCornerShape(screenCorner.dp)
                            }
                            // 圆角裁剪走绘制相（Modifier.clip 的 canvas clipPath）：
                            // clipToOutline（graphicsLayer 的 shape+clip）在“缩放 + 离屏合成
                            // 同一节点”时部分设备会丢失轮廓裁剪，表现为展开动画中主界面
                            // 卡片无圆角。canvas 裁剪在所有版本走同一路径。
                            // cornered 仅在 progress 越过 0 时翻转（每次开/关各一次），
                            // 不会逐帧重组。
                            val mainCardCornered by remember("MainActivity_mainCardCornered") {
                                derivedStateOf {
                                    yosBottomSheetConfig.thisShowCorner && !yosBottomSheetConfig.RTCorner
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        // 缩放与离屏合成必须在同一层：若缩放层包在离屏层外，
                                        // 离屏纹理会按缩放后的尺寸逐帧重新光栅化并整屏上传
                                        // （trace 实测 1138x2520→1264x2800 每帧变化）。
                                        // 合入本层后记录尺寸恒为布局尺寸，缩放退化为
                                        // 纯 GPU 变换，渲染结果逐像素不变。
                                        val thisMainContainerCardScale =
                                            yosBottomSheetConfig.mainContainerCardScale
                                        scaleX = thisMainContainerCardScale
                                        scaleY = thisMainContainerCardScale

                                        // 合成策略全程保持 Offscreen，仅在展开时追加圆角裁剪：
                                        // 收起结束帧若从 Offscreen 切回 ModulateAlpha，会连带
                                        // 底栏 haze 模糊层的合成结果跳变一帧（表现为底栏透明度闪没）
                                        compositingStrategy = CompositingStrategy.Offscreen

                                        if (!yosBottomSheetConfig.barShowCorner) {
                                            alpha = 0f
                                        }
                                    }
                                    .then(
                                        if (mainCardCornered) Modifier.clip(mainCardShape)
                                        else Modifier
                                    )

                                ,
                                color = MaterialTheme.colorScheme.background,
                                contentColor = MaterialTheme.colorScheme.onBackground
                            ) {
                                // 主界面本体
                                SharedTransitionLayout {
                                    // 横屏右缘安全边距下发：右缘内容元素自行消费，
                                    // 横向滚动区块不消费保持全宽
                                    androidx.compose.runtime.CompositionLocalProvider(
                                        yos.music.player.ui.theme.LocalLandscapeEndInset provides landscapeSafeInset
                                    ) {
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
                                                    nowLabel.value = it
                                                }
                                            }
                                            composable(UI.Library) {
                                                Library(
                                                    navController
                                                )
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
                                                    this@SharedTransitionLayout,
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
                                                    this@SharedTransitionLayout,
                                                    this@composable,
                                                    onBack = { navController.popBackStack() }
                                                )
                                            }

                                            composable(UI.Settings.Main) {
                                                Settings(
                                                    navController
                                                )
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
                                                else About(
                                                    navController
                                                )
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

                                // 底部导航栏
                                YosWrapper {
                                    val color =
                                        Color(0xFFF5F5F5) withNight /*Color(0xFF111111)*/ Color.Black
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
                                        Modifier
                                            .fillMaxSize(),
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

                                            val home =
                                                context.getString(R.string.page_home_title)
                                            val library =
                                                context.getString(R.string.page_library_title)
                                            when (it) {
                                                // 设置不是 pager 页，直接整页路由。已在设置主页时重复点击
                                                // 不重播进入动画；在设置子页时退回设置主页而非再压一层
                                                settingsLabel -> when (navController.currentDestination?.route) {
                                                    UI.Settings.Main -> Unit
                                                    else -> if (!navController.popBackStack(
                                                            UI.Settings.Main, inclusive = false)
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
                                                        route.value?.startsWith(UI.Settings.RemoteFolderPicker) == true ->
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
                                                derivedStateOf { yosBottomSheetConfig.progress == 0f }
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
                                                            compositingStrategy =
                                                                CompositingStrategy.Offscreen
                                                        }
                                                        // 不透明兜底：模糊效果层偶发缺失的帧显示纯色底
                                                        .background(color)
                                                        .hazeChild(
                                                            hazeState,
                                                            HazeMaterials
                                                                .regular(
                                                                    color
                                                                )
                                                                .copy(
                                                                    blurRadius = 48.dp
                                                                )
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
                                                modifier = Modifier
                                                .onSizeChanged {
                                                    height.intValue = it.height
                                                }
                                        )
                                        }
                                    }
                                }
                                    } // CompositionLocalProvider 横屏右缘安全边距
                            }

                            // 弹窗
                            YosWrapper {
                                val showCornerSetDialog =
                                    remember("MainActivity_showCornerSetDialog") {
                                        mutableStateOf(!SettingsLibrary.ScreenCornerSet)
                                    }

                                if (showCornerSetDialog.value) {
                                    ScreenCornerSetDialog {
                                        showCornerSetDialog.value = false
                                    }
                                } else {
                                    CheckAndRequestPermission()
                                }
                            }
                        }

                        // 播放条&播放界面
                        YosWrapper {
                            // 竖屏等底栏完成首次测量（translationY 需要它的真实高度）；
                            // 横屏下 height 只有这一门槛用途——侧栏不上报、冷启动横屏
                            // 时不能因此把整个播放层跳过（否则要先竖再横才能见迷你条）
                            if (!isLandscapeNow && height.intValue == 0) return@YosWrapper

                            // 横屏让位侧栏全走绘制相位：播放层布局恒满宽，收起态由
                            // Surface 的裁剪形状左缘（railInset，随展开平滑收拢到 0）
                            // 与迷你条内容的静态 start padding 共同呈现；动画期零重排，
                            // 也没有中点切宽的单帧跳变
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onSizeChanged {
                                        val previousHeight = parentHeight.intValue
                                        val nextHeight = it.height
                                        if (previousHeight != nextHeight && nextHeight > 0) {
                                            val progress = if (previousHeight > 0)
                                                (offsetY.value / previousHeight).coerceIn(0f, 1f) else 0f
                                            parentHeight.intValue = nextHeight
                                            if (previousHeight > 0) scope.launch {
                                                // Preserve expanded/collapsed/dragged state when
                                                // a freeform window or split-screen changes size.
                                                offsetY.updateBounds(0f, nextHeight.toFloat())
                                                offsetY.snapTo(progress * nextHeight)
                                            }
                                        }
                                    }
                                    .graphicsLayer {
                                        //compositingStrategy = CompositingStrategy.Offscreen
                                        val plus =
                                            0.07f * yosBottomSheetConfig.progress
                                        this.scaleX = 0.93f + plus
                                        this.scaleY = 0.93f + plus
                                        // 收起态整体上移给底栏腾位——竖屏专用；
                                        // 横屏底栏在侧边，仅保留一小段缝隙不贴死
                                        this.translationY =
                                            if (isLandscapeNow)
                                                -10.dp.toPx() * (yosBottomSheetConfig.menuAlpha)
                                            else
                                                -(height.intValue + 10) * (yosBottomSheetConfig.menuAlpha)
                                        this.transformOrigin = TransformOrigin(0.5f, 1f)
                                    },
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                YosWrapper {
                                    val miniPlayerHeightPx = remember("MainActivity_miniPlayerHeightPx") {
                                        with(density) {
                                            miniPlayerHeight.toPx()
                                        }
                                    }

                                    val miniPlayerShadow = remember("MainActivity_miniPlayerShadow") {
                                        with(density) {
                                            7.5.dp.toPx()
                                        }
                                    }

                                    val color = Color.White withNight Color(0xFF1C1C1E)


                                    val dragState = rememberDraggableState { delta ->
                                        scope.launch {
                                            offsetY.snapTo(offsetY.value + delta)
                                        }
                                    }

                                    /*.graphicsLayer {
                                        if (yosBottomSheetConfig.barShowCorner) {
                                            shadowElevation = 7.5.dp.toPx()
                                            spotShadowColor = Color.Black.copy(alpha = 0.2f)

                                            *//*compositingStrategy =
                                                        CompositingStrategy.Offscreen*//*
                                                }
                                            }*/
                                    /*.drawWithContent {
                                        drawContent()
                                        drawOutline(
                                            outline = navShape.createOutline(size, layoutDirection, this),
                                            color = color.copy(alpha = yosBottomSheetConfig.menuAlpha),
                                            style = Stroke(width = 0.3.dp.toPx())
                                        )
                                    }*/

                                    Surface(
                                        modifier = Modifier.graphicsLayer {
                                            translationY =
                                                ((parentHeight.intValue - miniPlayerHeightPx) * (1 - yosBottomSheetConfig.progress))

                                            // 横屏让位侧栏：形状左缘随展开从侧栏宽平滑收拢到 0，
                                            // 与竖屏共用同一套逐帧变形形状（纯绘制相位，零重排）
                                            val railInset = if (isLandscapeNow)
                                                (landscapeRailInset + SideNavigatorWidth).toPx() * (1f - yosBottomSheetConfig.progress) else 0f

                                            if (yosBottomSheetConfig.barShowCorner) {
                                                shape = YosRoundedCornerShape(
                                                    roundSize = yosBottomSheetConfig.barShapeValue.dp,
                                                    mSize = Size(
                                                        width = size.width - railInset,
                                                        height = (miniPlayerHeightPx + (parentHeight.intValue - miniPlayerHeightPx) * yosBottomSheetConfig.progress)
                                                    ),
                                                    mOffset = Offset(railInset, 0f)
                                                )
                                                shadowElevation = miniPlayerShadow
                                                spotShadowColor = Color.Black.copy(alpha = 0.2f)
                                            }
                                        }
                                            // 投影与裁剪必须分属两个节点：elevation（Z 投影）与
                                            // CompositingStrategy.Offscreen + clipToOutline 同节点组合时，
                                            // 部分 HWUI 版本会丢弃轮廓裁剪（表现为迷你条无圆角、
                                            // 全高矩形遮挡底栏）。投影节点不设离屏/裁剪，
                                            // 裁剪节点不设 elevation，两者各自走已验证的渲染路径。
                                            .graphicsLayer {
                                                if (yosBottomSheetConfig.barShowCorner) {
                                                    compositingStrategy = CompositingStrategy.Offscreen
                                                    clip = true
                                                    val railInset = if (isLandscapeNow)
                                                        (landscapeRailInset + SideNavigatorWidth).toPx() * (1f - yosBottomSheetConfig.progress) else 0f
                                                    shape = YosRoundedCornerShape(
                                                        roundSize = yosBottomSheetConfig.barShapeValue.dp,
                                                        mSize = Size(
                                                            width = size.width - railInset,
                                                            height = (miniPlayerHeightPx + (parentHeight.intValue - miniPlayerHeightPx) * yosBottomSheetConfig.progress)
                                                        ),
                                                        mOffset = Offset(railInset, 0f)
                                                    )
                                                } else {
                                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                                    clip = false
                                                }
                                            }
                                            .draggable(
                                                reverseDirection = true,
                                                orientation = Orientation.Vertical,
                                                state = dragState,
                                                onDragStopped = { velocity ->
                                                    offsetY.updateBounds(
                                                        0f,
                                                        parentHeight.intValue.toFloat()
                                                    )
                                                    scope.launch {
                                                        //println("速度：$velocity 高度：${miniPlayerHeight + (parentHeightDp - miniPlayerHeight) * progress}")
                                                        if (velocity < 0f) {
                                                            offsetY.animateTo(
                                                                0f,
                                                                animationSpec = playerDragSpec,
                                                                initialVelocity = velocity
                                                            )
                                                        } else {
                                                            offsetY.animateTo(
                                                                parentHeight.intValue.toFloat(),
                                                                animationSpec = playerDragSpec,
                                                                initialVelocity = velocity
                                                            )
                                                        }
                                                    }
                                                }
                                            )
                                            .layout { measurable, constraints ->
                                                val placeable = measurable.measure(
                                                    constraints.copy(
                                                        minHeight = parentHeight.intValue,
                                                        maxHeight = parentHeight.intValue
                                                    )
                                                )
                                                layout(
                                                    placeable.width,
                                                    placeable.height
                                                ) {
                                                    placeable.placeRelative(0, 0)
                                                }
                                            },
                                        color = Color.Transparent
                                    ) {

                                        val isPlaying = MediaViewModelObject.isPlaying
                                        val playerArtwork = rememberNowPlayingArtwork(MediaController.musicPlaying.value?.thumb)
                                        val artworkBridge = remember { PlayerArtworkBridge { yosBottomSheetConfig.progress } }

                                        // NowPlaying
                                        YosWrapper {
                                            NowPlaying(
                                                artwork = playerArtwork,
                                                artworkBridge = artworkBridge,
                                                mainViewModel = mainViewModel,
                                                mediaViewModel = mediaViewModel,
                                                navController = navController,
                                                isPlayingStatusLambda = { isPlaying.value },
                                                isPlayingOnChanged = {
                                                    isPlaying.value = it
                                                },
                                                nowPageLambda = { nowPageNowPlaying.value },
                                                showMiniPlayer = { yosBottomSheetConfig.showMenu },
                                                closeSheet = { scope.launch { offsetY.animateTo(0f, animationSpec = navSpec) } }
                                            ) {
                                                nowPageNowPlaying.value = it
                                            }
                                        }

                                        // 迷你播放状态
                                        YosWrapper {
                                            //println("变换：菜单透明度 $menuAlpha")
                                            if (yosBottomSheetConfig.showMenu) {
                                                YosWrapper {
                                                    Column(
                                                        Modifier
                                                            .fillMaxSize()
                                                            .graphicsLayer {
                                                                compositingStrategy =
                                                                    CompositingStrategy.ModulateAlpha
                                                                this.alpha =
                                                                    (1f - 4f * yosBottomSheetConfig.progress).coerceIn(0f, 1f)
                                                            }
                                                            // 白底不是静态矩形：左缘在绘制相位与 Surface 裁剪形状
                                                            // 同步收拢——展开时白色卡片随窗口一起放大再淡出（竖屏
                                                            // 同款效果）；下方 padding 只负责让内容行让位侧栏
                                                            .drawBehind {
                                                                val inset = if (isLandscapeNow)
                                                                    (landscapeRailInset + SideNavigatorWidth).toPx() * (1f - yosBottomSheetConfig.progress) else 0f
                                                                drawRect(
                                                                    color = color,
                                                                    topLeft = Offset(inset, 0f),
                                                                    size = Size(size.width - inset, size.height)
                                                                )
                                                            }
                                                            // 迷你条内容：左侧让位侧栏+刘海，右侧让位刘海（背景白卡仍通栏，仅内容缩进）
                                                            .padding(start = if (isLandscapeNow) landscapeRailInset + SideNavigatorWidth else 0.dp,
                                                                end = if (isLandscapeNow) landscapeContentEndInset else 0.dp)
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .height(miniPlayerHeight)
                                                                .clickable(
                                                                    interactionSource = remember { MutableInteractionSource() },
                                                                    indication = null,
                                                                    onClick = {
                                                                        scope.launch {
                                                                            offsetY.animateTo(
                                                                                parentHeight.intValue.toFloat(),
                                                                                animationSpec = playerOpenSpec
                                                                            )
                                                                        }
                                                                    })
                                                        ) {

                                                            Row(
                                                                Modifier
                                                                    .height(miniPlayerHeight)
                                                                    .fillMaxWidth()
                                                                    .padding(
                                                                        horizontal = 8.dp
                                                                    )
                                                            ) {
                                                                Row(
                                                                    Modifier
                                                                        .height(
                                                                            miniPlayerHeight
                                                                        )
                                                                        .weight(1f),
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    YosWrapper {
                                                                        Spacer(Modifier.size(rememberAdaptive(47))
                                                                            .onGloballyPositioned {
                                                                                artworkBridge.record(MINI_ARTWORK_ENDPOINT, it)
                                                                            })
                                                                    }
                                                                    Column(
                                                                        Modifier
                                                                            .padding(
                                                                                start = 10.dp,
                                                                                end = 5.dp
                                                                            )
                                                                    ) {
                                                                        Text(
                                                                            text = MediaController.musicPlaying.value?.title
                                                                                ?: defaultTitle,
                                                                            fontWeight = FontWeight.Medium,
                                                                            fontSize = 16.sp,
                                                                            lineHeight = 16.sp,
                                                                            maxLines = 1,
                                                                            overflow = TextOverflow.Ellipsis,
                                                                            color = Color.Black withNight Color.White
                                                                        )
                                                                        /*Text(
                                                                text = musicPlaying.value?.Artist
                                                                    ?: "未知艺术家",
                                                                fontSize = 13.5.sp,
                                                                lineHeight = 13.5.sp,
                                                                modifier = Modifier.alpha(
                                                                    0.6f
                                                                ),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                color = Color.Black withNight Color.White
                                                            )*/
                                                                    }
                                                                }
                                                                Row(
                                                                    Modifier
                                                                        .fillMaxHeight()
                                                                        .padding(end = 10.dp),
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .size(rememberAdaptive(34))
                                                                            .clickable(
                                                                                interactionSource = remember { MutableInteractionSource() },
                                                                                indication = ripple(
                                                                                    bounded = false
                                                                                ),
                                                                                onClick = {
                                                                                    Vibrator.click(
                                                                                        context
                                                                                    )
                                                                                    isPlaying.value =
                                                                                        !(isPlaying.value || MediaViewModelObject.isBuffering.value)
                                                                                    if (isPlaying.value) {
                                                                                        MediaController.mediaControl?.fadePlay()
                                                                                    } else {
                                                                                        MediaController.mediaControl?.fadePause()
                                                                                    }
                                                                                }),
                                                                        contentAlignment = Alignment.Center
                                                                    ) {
                                                                        if (MediaViewModelObject.isBuffering.value) {
                                                                            androidx.compose.material3.CircularProgressIndicator(
                                                                                modifier = Modifier.size(22.dp),
                                                                                color = Color.Black withNight Color.White,
                                                                                strokeWidth = 2.dp
                                                                            )
                                                                        } else AnimatedContent(
                                                                            targetState = isPlaying.value,
                                                                            transitionSpec = {
                                                                                (scaleIn(
                                                                                    initialScale = 0.3f
                                                                                ) + fadeIn()).togetherWith(
                                                                                    scaleOut(
                                                                                        targetScale = 0.3f
                                                                                    ) + fadeOut()
                                                                                )
                                                                            }) {
                                                                            if (it) {
                                                                                Icon(
                                                                                    painterResource(
                                                                                        id = R.drawable.ic_nowplaying_mp_pause
                                                                                    ),
                                                                                    contentDescription = "Pause",
                                                                                    modifier = Modifier
                                                                                        .fillMaxSize(),
                                                                                    tint = Color.Black withNight Color.White
                                                                                )
                                                                            } else {
                                                                                Icon(
                                                                                    painterResource(
                                                                                        id = R.drawable.ic_nowplaying_mp_play
                                                                                    ),
                                                                                    contentDescription = "Play",
                                                                                    modifier = Modifier
                                                                                        .fillMaxSize(),
                                                                                    tint = Color.Black withNight Color.White
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                    Spacer(
                                                                        modifier = Modifier.width(
                                                                            18.dp
                                                                        )
                                                                    )
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .size(rememberAdaptive(36))
                                                                            .clickable(
                                                                                interactionSource = remember { MutableInteractionSource() },
                                                                                indication = ripple(
                                                                                    bounded = false
                                                                                ),
                                                                                onClick = {
                                                                                    Vibrator.click(
                                                                                        context
                                                                                    )
                                                                                    MediaController.skipToNext()
                                                                                }),
                                                                        contentAlignment = Alignment.Center
                                                                    ) {
                                                                        Icon(
                                                                            painterResource(
                                                                                id = R.drawable.ic_nowplaying_mp_fforward
                                                                            ),
                                                                            contentDescription = "Next",
                                                                            modifier = Modifier
                                                                                .fillMaxSize(),
                                                                            tint = Color.Black withNight Color.White
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        PlayerArtworkBridgeOverlay(
                                            artworkBridge, playerArtwork,
                                            destination = { artworkBridge.expandedEndpoint },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        // 必须条件挂载而非长期驻留 BackHandler(enabled = ...)：
                                        // OnBackPressedDispatcher 按注册时间 LIFO 调度，长期驻留的 BackHandler
                                        // 即使代码写在后面，也会排在后打开的 NavHost 页面（如编辑信息页）之下。
                                        // 仅在 showNowPlaying 为 true 时挂载，保证每次展开播放页都注册到栈顶。
                                        if (showNowPlaying.value) {
                                            BackHandler {
                                                if (nowPageNowPlaying.value != Album) {
                                                    nowPageNowPlaying.value = Album
                                                } else {
                                                    scope.launch {
                                                        offsetY.animateTo(0f, animationSpec = navSpec)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    /*}*/
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 小窗/分屏切回全屏时，系统可能重置 edge-to-edge 标志。
        // post 到下一帧执行，等系统完成窗口过渡后再重新应用，避免时序冲突。
        Handler(Looper.getMainLooper()).post {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            ViewCompat.requestApplyInsets(window.decorView)
        }
    }

    @Composable
    fun CheckAndRequestPermission() {
        val context = LocalContext.current
        val requestPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->
            val audioPerm = if (hasScopedStorageWithMediaTypes()) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
            val audioGranted = permissions[audioPerm] == true ||
                ContextCompat.checkSelfPermission(context, audioPerm) == PackageManager.PERMISSION_GRANTED
            if (audioGranted) {
                loadMusic(context, enforce = true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                permissions[Manifest.permission.BLUETOOTH_CONNECT] == true) {
                sendBroadcast(Intent("yos.music.player.BLUETOOTH_STATUS_REFRESH"))
            }
        }

        YosWrapper {
            LaunchedEffect(Unit) {

                var permissions = emptyArray<String>()

                if (hasScopedStorageWithMediaTypes()) {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        permissions += Manifest.permission.READ_MEDIA_AUDIO
                    }
                } else {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                        permissions += Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                }

                if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        permissions += Manifest.permission.BLUETOOTH_CONNECT
                }

                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissions += Manifest.permission.POST_NOTIFICATIONS
                }

                if (permissions.isNotEmpty()) {
                    requestPermissionLauncher.launch(permissions)
                }
                else {
                    loadMusic(context)
                }
            }
        }
    }

    private fun loadMusic(context: Context, enforce: Boolean = false) {
        val needRefresh = SettingsLibrary.RefreshEveryTime
        if (needRefresh || enforce) {
            val appContext = context.applicationContext
            mediaViewModel.viewModelScope.launch(Dispatchers.Main) {
                val scanningToast = Toast.makeText(
                    appContext,
                    R.string.tip_scanning,
                    Toast.LENGTH_SHORT
                )
                scanningToast.show()
                val scanned = withContext(Dispatchers.IO) {
                    runCatching { MusicLibrary.scanMedia(appContext) }
                }
                scanningToast.cancel()
                if (scanned.isSuccess) {
                    val size = MediaController.mainMusicList.size
                    val msg = if (size == 0) {
                        appContext.getString(R.string.tip_no_song)
                    } else {
                        appContext.getString(R.string.tip_scan_finished, size)
                    }
                    Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(appContext, "媒体库刷新失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun enableHighRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val display = windowManager.defaultDisplay
            val modes = display?.supportedModes ?: return
            val maxRefreshRate = modes.maxOfOrNull { it.refreshRate } ?: return
            window.attributes = window.attributes.apply {
                preferredRefreshRate = maxRefreshRate
            }
        }
    }

}

fun readFile(path: String): String? {
    return try {
        File(path).readText()
    } catch (e: Exception) {
        //e.printStackTrace()
        null
    }
}
