@file:OptIn(ExperimentalSharedTransitionApi::class)
@file:Suppress("DEPRECATION")

package yos.music.player

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.navigationBars
import yos.music.player.ui.pages.rememberMainTabState
import yos.music.player.ui.pages.library.albums.albumInk
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.layer.CompositingStrategy as LayerCompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import dev.chrisbanes.haze.HazeState
import yos.music.liquidglass.LiquidGlassConfig
import yos.music.liquidglass.LiquidGlassOverlayHost
import yos.music.liquidglass.LocalLiquidGlassBackdrop
import yos.music.liquidglass.LocalLiquidGlassConfig
import yos.music.liquidglass.LocalLiquidGlassMotionPaused
import yos.music.liquidglass.LocalLiquidGlassOverlayHost
import yos.music.liquidglass.LiquidGlassStyle
import yos.music.liquidglass.LiquidGlassQuality
import yos.music.liquidglass.rememberLiquidGlassBackdropState
import yos.music.liquidglass.rememberLiquidGlassOverlayHostState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.MediaController
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.LocalBackgroundUiPaused
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.TrackTransition
import yos.music.player.ui.TransitionWork
import yos.music.player.ui.UI
import yos.music.player.ui.pages.HomeLoadingSkeleton
import yos.music.player.ui.pages.NowPlayingPage.Album
import yos.music.player.ui.pages.settings.performance.userinterface.ScreenCornerSetDialog
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosMusicTheme
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.isFlamingoInDarkMode
import yos.music.player.ui.theme.isLandscape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.widgets.basic.SongMetadataEditorHost
import yos.music.player.ui.widgets.basic.YosWrapper

class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        (application as YosBasicApplication).playerUiStarted()
    }

    override fun onStop() {
        (application as YosBasicApplication).playerUiStopped()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val splashScreen = installSplashScreen()
        val splashStartMs = android.os.SystemClock.uptimeMillis()
        val app = application as YosBasicApplication
        splashScreen.setKeepOnScreenCondition {
            shouldKeepSplashScreenOn(
                loadingCatalog = app.loadingCatalog.value,
                homePreloadReady = app.homePreloadReady,
                elapsedMs = android.os.SystemClock.uptimeMillis() - splashStartMs
            )
        }
        enableEdgeToEdge()
        enableHighRefreshRate()
        setContent {
            val drawingView = LocalView.current
            HighRefreshRateVote(drawingView)
            // 横屏隐藏状态栏（滑动可短暂呼出），回竖屏恢复
            val orientation = LocalConfiguration.current.orientation
            val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE
            DisposableEffect(isLandscape) {
                val window = (drawingView.context as? Activity)?.window
                if (window != null) {
                    val controller = WindowCompat.getInsetsController(window, drawingView)
                    if (isLandscape) {
                        controller.systemBarsBehavior =
                            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                    } else {
                        controller.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
                    }
                }
                onDispose { }
            }
            YosMusicTheme {
                val density = LocalDensity.current

                    val sheetProgress = remember("MainActivity_sheetProgress") {
                        Animatable(0f).apply { updateBounds(0f, 1f) }
                    }
                    val parentHeight = remember("MainActivity_parentHeight") { mutableIntStateOf(0) }
                    val screenCorner = remember("MainActivity_screenCorner") {
                        val corner = SettingsLibrary.ScreenCorner.toIntOrNull() ?: 1
                        if (corner <= 0) 1 else corner
                    }

                    val scope = rememberCoroutineScope()
                    // 实时导航栏高度（底栏留白显式求和用）
                    val navigationBars = WindowInsets.navigationBars
                    val navBarBottom = navigationBars.asPaddingValues().calculateBottomPadding()

                    val miniPlayerHeight = rememberAdaptive(62)
                    val height = remember("MainActivity_height") { mutableIntStateOf(0) }

                    // 横屏：底部 tab 栏移到左侧，页面内容右移让位；
                    // 迷你条收起态平移到侧栏右侧、上滑展开时滑回全宽
                    val isLandscapeNow = isLandscape()

                    // 横屏刘海/挖孔：foundation 响应式 insets（旋转/分发即时更新；
                    // 之前的 ViewTreeObserver 方案在启动即横屏时会读到未分发的旧值）
                    val displayCutout = WindowInsets.displayCutout
                    val cutoutLeftPx = displayCutout.getLeft(density, LayoutDirection.Ltr)
                    val cutoutRightPx = displayCutout.getRight(density, LayoutDirection.Ltr)
                    // 对称安全距离：无论摄像头落在哪一侧，横屏左右两侧都取两侧最大值
                    // 激活，内容不再需要关心挖孔方向
                    val landscapeSafeInset = with(density) {
                        if (isLandscapeNow) maxOf(cutoutLeftPx, cutoutRightPx).toDp() else 0.dp
                    }
                    // 侧栏内容缩进：安全距离抵扣图标自带的 24dp 起始内边距（留 6dp 间隙），
                    // 全额让位会显得过大的空白
                    val landscapeRailInset = with(density) {
                        if (isLandscapeNow) maxOf(
                            landscapeSafeInset - 18.dp,
                            navigationBars.getLeft(this, LayoutDirection.Ltr).toDp()
                        ) else 0.dp
                    }
                    val landscapeContentEndInset = with(density) {
                        if (isLandscapeNow) maxOf(
                            landscapeSafeInset,
                            navigationBars.getRight(this, LayoutDirection.Ltr).toDp()
                        ) else 0.dp
                    }

                    // 逻辑初始化区域
                    val navController = rememberNavController()
                    val navSpec = spring(
                        stiffness = 400f,
                        dampingRatio = 1f,
                        visibilityThreshold = 0.0002f
                    )
                    DisposableEffect(navController) {
                        SongMetadataEditorHost.bindNavController(
                            navController = navController,
                            closeNowPlaying = {
                                scope.launch {
                                    sheetProgress.animateTo(0f, animationSpec = navSpec)
                                }
                            }
                        )
                        onDispose {
                            SongMetadataEditorHost.unbindNavController(navController)
                        }
                    }
                    // Match the critically damped cover-to-lyrics motion, with
                    // a slightly softer feel for mini-to-full travel.
                    val playerOpenSpec = spring<Float>(
                        stiffness = 250f,
                        dampingRatio = 1f,
                        visibilityThreshold = 0.0008f
                    )
                    // Gesture settling must respond equally in both directions;
                    // click and drag both preserve velocity and interruption.
                    val playerDragSpec = spring<Float>(
                        stiffness = 300f,
                        dampingRatio = 1f,
                        visibilityThreshold = 0.0008f
                    )
                    val route = rememberSaveable(key = "MainActivity_route") {
                        mutableStateOf(UI.HomePage)
                    }
                    // 通过 OnDestinationChangedListener 同步路由，避免在组合阶段写 State 触发额外重组
                    DisposableEffect(navController) {
                        val listener = androidx.navigation.NavController.OnDestinationChangedListener { _, destination, _ ->
                            val nextRoute = destination.route ?: UI.HomePage
                            if (route.value != nextRoute) {
                                route.value = nextRoute
                            }
                        }
                        navController.addOnDestinationChangedListener(listener)
                        onDispose {
                            navController.removeOnDestinationChangedListener(listener)
                        }
                    }

                    // 显示控制区域
                    val sheetState = remember(sheetProgress, parentHeight, screenCorner) {
                        PlayerSheetState(sheetProgress, parentHeight, screenCorner)
                    }

                    val showNowPlaying = remember("MainActivity_showNowPlaying") {
                        derivedStateOf {
                            // 阈值取中位（p > 0.5）：避免展开初段（p = 0.10）翻转系统栏明暗、
                            // FLAG_KEEP_SCREEN_ON 与挂载 BackHandler 触发 WindowManager IPC 卡顿
                            sheetState.menuAlpha < 0.5f
                        }
                    }

                    val nowPageNowPlaying = rememberSaveable(key = "MainActivity_nowPageNowPlaying") {
                        mutableStateOf(Album)
                    }

                    val hazeState = remember { HazeState() }
                    // Bake the shared AppNavHost backdrop once per frame into an offscreen texture
                    // so MiniPlayer, BottomDock, and FloatingPopupMenu sample it instead of replaying
                    // the full NavHost display list 4-5x during scrolls and route transitions.
                    val glassMode = SettingsLibrary.liquidGlassRenderMode
                    val navigationColors = remember { NavigationColors() }
                    val night = isFlamingoInDarkMode()
                    val container = MaterialTheme.colorScheme.surfaceContainer
                    val sharedStyle = remember(glassMode, night, container) {
                        val base = LiquidGlassStyle.pill(night, container)
                        derivedStateOf {
                            val pill = navigationColors.glassStyle(base)
                            if (glassMode.quality == LiquidGlassQuality.STANDARD) pill.standardTier() else pill
                        }
                    }
                    val glassBackdropState = rememberLiquidGlassBackdropState(
                        compositingStrategy = LayerCompositingStrategy.Offscreen,
                        sharedPill = sharedStyle
                    )
                    val overlayHostState = rememberLiquidGlassOverlayHostState()
                    val glassConfig = remember(glassMode) {
                        LiquidGlassConfig(
                            enabled = glassMode.isLiquidGlass,
                            quality = glassMode.quality
                        )
                    }
                    LaunchedEffect(glassMode) {
                        if (!glassMode.isLiquidGlass) return@LaunchedEffect
                        delay(500L)
                        withContext(Dispatchers.Default) {
                            yos.music.liquidglass.prewarmLiquidGlassShaders()
                        }
                    }

                    val systemChromeInPlayer = remember("MainActivity_systemChromeInPlayer") {
                        mutableStateOf(sheetState.progress >= 0.96f)
                    }
                    LaunchedEffect(sheetState) {
                        snapshotFlow { sheetState.progress }.collect { p ->
                            if (p >= 0.96f && !systemChromeInPlayer.value) {
                                systemChromeInPlayer.value = true
                            } else if (p <= 0.04f && systemChromeInPlayer.value) {
                                systemChromeInPlayer.value = false
                            }
                        }
                    }

                    YosWrapper {
                        val isNight = isFlamingoInDarkMode()
                        val useDarkIcons = !systemChromeInPlayer.value &&
                            (navigationColors.surface?.let { it.albumInk() == Color.Black } ?: !isNight)
                        val darkStatus = !systemChromeInPlayer.value && (navigationColors.darkStatusIcons ?: !isNight)
                        DisposableEffect(drawingView, useDarkIcons, darkStatus) {
                            val window = (drawingView.context as? Activity)?.window
                            if (window != null) {
                                window.statusBarColor = android.graphics.Color.TRANSPARENT
                                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    window.isNavigationBarContrastEnforced = false
                                }
                                WindowCompat.getInsetsController(window, drawingView).apply {
                                    isAppearanceLightStatusBars = darkStatus
                                    isAppearanceLightNavigationBars = useDarkIcons
                                }
                            }
                            onDispose { }
                        }
                        if (systemChromeInPlayer.value) {
                            DisposableEffect(drawingView) {
                                val window = (drawingView.context as? Activity)?.window
                                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                onDispose {
                                    window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                }
                            }
                        }
                    }

                    // 导航区域
                    val defaultHome = stringResource(id = R.string.page_home_title)
                    val nowLabel = rememberSaveable(key = "MainActivity_nowLabel") {
                        mutableStateOf(defaultHome)
                    }
                    val tabState = rememberMainTabState()
                    val dock = rememberMusicDock(route, tabState, isLandscapeNow)

                    // 主界面
                    val transitionWork = remember { TransitionWork() }
                    val appContext = drawingView.context.applicationContext
                    LaunchedEffect(appContext, transitionWork) {
                        delay(1200L)
                        if (!transitionWork.canPrefetch()) delay(400L)
                        withContext(Dispatchers.IO) {
                            val songs = MusicLibrary.songs
                            val songList = yos.music.player.data.libraries.LibraryIndexCache.peekSortedSongs(
                                songs, SettingsLibrary.SongSort, SettingsLibrary.EnableDescending
                            ) ?: songs
                            songList.asSequence()
                                .mapNotNull { it.thumb }
                                .distinct()
                                .take(14)
                                .forEach { uri ->
                                    yos.music.player.ui.widgets.basic.prefetchLibraryThumbnail(
                                        appContext, uri, yos.music.player.ui.widgets.basic.ImageQuality.LOW
                                    )
                                }
                            val albumMode = yos.music.player.data.libraries.AlbumSort.entries
                                .getOrElse(SettingsLibrary.AlbumSortMode) { yos.music.player.data.libraries.AlbumSort.NAME }
                            val albumEntries = yos.music.player.data.libraries.LibraryIndexCache
                                .peekAlbumIndex(songs)?.peek(albumMode, SettingsLibrary.AlbumSortDescending)
                            albumEntries?.asSequence()
                                ?.mapNotNull { entry -> entry.songs.firstNotNullOfOrNull { it.thumb } }
                                ?.distinct()
                                ?.take(8)
                                ?.forEach { uri ->
                                    yos.music.player.ui.widgets.basic.prefetchLibraryThumbnail(
                                        appContext, uri, yos.music.player.ui.widgets.basic.ImageQuality.HIGH
                                    )
                                }
                            yos.music.player.data.libraries.LibraryIndexCache
                                .peekArtistCovers(songs)?.values?.asSequence()
                                ?.distinct()
                                ?.take(12)
                                ?.forEach { uri ->
                                    yos.music.player.ui.widgets.basic.prefetchLibraryThumbnail(
                                        appContext, uri, yos.music.player.ui.widgets.basic.ImageQuality.LOW
                                    )
                                }
                        }
                    }
                    val backgroundUiPaused = remember(sheetState) {
                        derivedStateOf { sheetState.progress > 0.001f }
                    }
                    val glassMotionPaused = remember(transitionWork) {
                        derivedStateOf { transitionWork.moving }
                    }
                    val visibleRoutes = navController.visibleEntries.collectAsState()
                    // The app owns edge motion. Keep Android stretch out of lists and nested sheets.
                    @OptIn(ExperimentalFoundationApi::class)
                    CompositionLocalProvider(
                        LocalOverscrollConfiguration provides null,
                        LocalNavigationColors provides navigationColors,
                        LocalTransitionWork provides transitionWork,
                        LocalBackgroundUiPaused provides backgroundUiPaused,
                        LocalLiquidGlassConfig provides glassConfig,
                        LocalLiquidGlassMotionPaused provides glassMotionPaused,
                        LocalLiquidGlassBackdrop provides glassBackdropState,
                        LocalLiquidGlassOverlayHost provides overlayHostState
                    ) {
                    TrackTransition {
                        sheetProgress.isRunning || (sheetState.progress > 0f && sheetState.progress < 1f) ||
                            visibleRoutes.value.size > 1
                    }
                    YosWrapper {
                        val mainCardShape = remember(screenCorner) {
                            YosRoundedCornerShape(screenCorner.dp)
                        }
                        val mainCardCornered = remember(sheetState) {
                            derivedStateOf { sheetState.thisShowCorner && !sheetState.RTCorner }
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
                                    val thisMainContainerCardScale = sheetState.mainContainerCardScale
                                    scaleX = thisMainContainerCardScale
                                    scaleY = thisMainContainerCardScale

                                    // 仅传统 haze 模式或播放页展开过渡期需要整屏 Offscreen：
                                    // 传统 haze 在收起结束帧切回时底栏模糊会闪一帧；液态玻璃模式
                                    // 静止时使用 Auto 避免每帧拷贝整屏离屏纹理。
                                    val useLegacyHaze = glassMode == yos.music.liquidglass.LiquidGlassRenderMode.LEGACY_BLUR
                                    // 弹簧起始帧准备纹理。按下时不额外合成整屏，取消点击也无需重绘。
                                    compositingStrategy = if (useLegacyHaze || sheetProgress.isRunning || sheetState.progress > 0f) {
                                        CompositingStrategy.Offscreen
                                    } else {
                                        CompositingStrategy.Auto
                                    }

                                    if (!sheetState.barShowCorner) {
                                        alpha = 0f
                                    }
                                }
                                // 圆角和缩放保持分层，避免部分设备合层后丢失裁剪。
                                // 保持图层常驻，展开时只更新裁剪属性，无需重组导航容器。
                                .graphicsLayer {
                                    shape = mainCardShape
                                    clip = mainCardCornered.value
                                },
                            color = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onBackground
                        ) {
                            // 主界面本体
                            SharedTransitionLayout {
                                TrackTransition { isTransitionActive }
                                // 横屏右缘安全边距下发：右缘内容元素自行消费，
                                // 横向滚动区块不消费保持全宽
                                CompositionLocalProvider(
                                    LocalLandscapeEndInset provides landscapeContentEndInset
                                ) content@{
                                    val catalogReady = !(application as YosBasicApplication).loadingCatalog.value
                                    if (!catalogReady) {
                                        HomeLoadingSkeleton()
                                    } else {
                                        AppNavHost(
                                            dock = dock,
                                            navController = navController,
                                            tabState = tabState,
                                            hazeState = hazeState,
                                            glassBackdropState = glassBackdropState,
                                            isLandscapeNow = isLandscapeNow,
                                            landscapeRailInset = landscapeRailInset,
                                            onLabelChange = { nowLabel.value = it }
                                        )
                                    }

                                    MainNavigationChrome(
                                        dock = dock,
                                        navController = navController,
                                        tabState = tabState,
                                        route = route,
                                        nowLabel = nowLabel,
                                        hazeState = hazeState,
                                        glassBackdropState = glassBackdropState,
                                        sheetState = sheetState,
                                        isLandscapeNow = isLandscapeNow,
                                        landscapeRailInset = landscapeRailInset,
                                        navBarBottom = navBarBottom,
                                        onBottomBarHeightChanged = { height.intValue = it }
                                    )
                                } // CompositionLocalProvider 横屏右缘安全边距
                            }
                        }

                        // 弹窗
                        YosWrapper {
                            val showCornerSetDialog = remember("MainActivity_showCornerSetDialog") {
                                mutableStateOf(!SettingsLibrary.ScreenCornerSet)
                            }

                            if (showCornerSetDialog.value) {
                                ScreenCornerSetDialog {
                                    showCornerSetDialog.value = false
                                }
                            } else {
                                StoragePermissionGate(onLoadMusic = ::loadMusic)
                            }
                        }
                    }

                    MiniPlayerOverlay(
                        dock = dock,
                        sheetState = sheetState,
                        showNowPlaying = showNowPlaying,
                        nowPageNowPlaying = nowPageNowPlaying,
                        miniPlayerHeight = miniPlayerHeight,
                        // 底栏测量值已包含系统导航栏。改用侧栏后，仅保留系统底部安全距离。
                        bottomInsetPx = if (isLandscapeNow) navigationBars.getBottom(density) else height.intValue,
                        isLandscapeNow = isLandscapeNow,
                        landscapeRailInset = landscapeRailInset,
                        landscapeContentEndInset = landscapeContentEndInset,
                        navController = navController,
                        playerOpenSpec = playerOpenSpec,
                        playerDragSpec = playerDragSpec,
                        navSpec = navSpec,
                        glassBackdropState = glassBackdropState
                    )

                    LiquidGlassOverlayHost(state = overlayHostState)
                    }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyEdgeToEdgeInsets()
        // 仅回全屏时下一帧补一次（部分系统会延后重置 edge-to-edge 标志）；
        // 切入小窗不再异步二次 requestApplyInsets，避免多一帧高度重算导致封面闪一下。
        if (!isInMultiWindowMode) {
            Handler(Looper.getMainLooper()).post(::applyEdgeToEdgeInsets)
        }
    }

    private fun applyEdgeToEdgeInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.requestApplyInsets(window.decorView)
    }

    private fun loadMusic(context: Context, enforce: Boolean = false) {
        val needRefresh = SettingsLibrary.RefreshEveryTime
        if (needRefresh || enforce) {
            val appContext = context.applicationContext
            lifecycleScope.launch(Dispatchers.Main) {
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
                if (scanned.getOrNull() != null) {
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
}

internal fun Display.fastestRefreshRate(): Float {
    val current = mode
    return supportedModes.asSequence().filter {
        it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
    }.maxOfOrNull { it.refreshRate } ?: current.refreshRate
}

internal fun ComponentActivity.enableHighRefreshRate() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val rate = display?.fastestRefreshRate() ?: return
    window.attributes = window.attributes.apply { preferredRefreshRate = rate }
}

/** The overlays share the activity window. ARR also needs a vote on its drawing view. */
@androidx.compose.runtime.Composable
internal fun HighRefreshRateVote(view: View) {
    if (Build.VERSION.SDK_INT < 35) return
    DisposableEffect(view) {
        val previous = view.requestedFrameRate
        view.requestedFrameRate = view.display?.fastestRefreshRate() ?: View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        onDispose { view.requestedFrameRate = previous }
    }
}
