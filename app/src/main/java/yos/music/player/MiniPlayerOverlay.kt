@file:OptIn(ExperimentalSharedTransitionApi::class)
@file:Suppress("DEPRECATION")

package yos.music.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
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
import yos.music.player.ui.widgets.basic.UnboundedRippleIndication
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.pages.NowPlaying
import yos.music.player.ui.pages.NowPlayingPage.Album
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.theme.withNight
import yos.music.player.ui.widgets.MINI_ARTWORK_ENDPOINT
import yos.music.player.ui.widgets.PlayerArtworkBridge
import yos.music.player.ui.widgets.PlayerArtworkBridgeOverlay
import yos.music.player.ui.widgets.basic.SideNavigatorWidth
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.rememberNowPlayingArtwork
import kotlin.math.abs

internal class PlayerSheetState(
    val offsetY: Animatable<Float, AnimationVector1D>,
    val parentHeight: MutableIntState,
    val screenCorner: Int
) {
    val progress: Float
        get() = if (parentHeight.intValue == 0) 0f else abs(offsetY.value / parentHeight.intValue).coerceIn(
            0f,
            1f
        )
    val menuAlpha: Float
        get() = 1f - progress
    val mainContainerCardScale: Float
        get() = 0.9f + (0.1f * menuAlpha)
    val thisShowCorner: Boolean
        get() = progress > 0f
    val barShowCorner: Boolean
        get() = progress < 1f
    val showMenu: Boolean
        get() = progress < 1f
    val barShapeValue: Int
        get() = lerp(12, screenCorner, progress)
    val RTCorner: Boolean
        get() = screenCorner == 0
}

@Composable
internal fun MiniPlayerOverlay(
    sheetState: PlayerSheetState,
    showNowPlaying: State<Boolean>,
    nowPageNowPlaying: MutableState<String>,
    miniPlayerHeight: Dp,
    bottomBarHeightPx: Int,
    isLandscapeNow: Boolean,
    landscapeRailInset: Dp,
    landscapeContentEndInset: Dp,
    navController: NavHostController,
    playerOpenSpec: AnimationSpec<Float>,
    playerDragSpec: AnimationSpec<Float>,
    navSpec: AnimationSpec<Float>
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val offsetY = sheetState.offsetY
    val parentHeight = sheetState.parentHeight

    // 播放条&播放界面
    YosWrapper {
        // 竖屏等底栏完成首次测量（translationY 需要它的真实高度）；
        // 横屏下 height 只有这一门槛用途——侧栏不上报、冷启动横屏
        // 时不能因此把整个播放层跳过（否则要先竖再横才能见迷你条）
        if (!isLandscapeNow && bottomBarHeightPx == 0) return@YosWrapper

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
                    val plus = 0.07f * sheetState.progress
                    this.scaleX = 0.93f + plus
                    this.scaleY = 0.93f + plus
                    // 收起态整体上移给底栏腾位——竖屏专用；
                    // 横屏底栏在侧边，仅保留一小段缝隙不贴死
                    this.translationY =
                        if (isLandscapeNow)
                            -10.dp.toPx() * (sheetState.menuAlpha)
                        else
                            -(bottomBarHeightPx + 10) * (sheetState.menuAlpha)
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

                Surface(
                    modifier = Modifier.graphicsLayer {
                        translationY =
                            ((parentHeight.intValue - miniPlayerHeightPx) * (1 - sheetState.progress))

                        // 横屏让位侧栏：形状左缘随展开从侧栏宽平滑收拢到 0，
                        // 与竖屏共用同一套逐帧变形形状（纯绘制相位，零重排）
                        val railInset = if (isLandscapeNow)
                            (landscapeRailInset + SideNavigatorWidth).toPx() * (1f - sheetState.progress) else 0f

                        if (sheetState.barShowCorner) {
                            shape = YosRoundedCornerShape(
                                roundSize = sheetState.barShapeValue.dp,
                                mSize = Size(
                                    width = size.width - railInset,
                                    height = (miniPlayerHeightPx + (parentHeight.intValue - miniPlayerHeightPx) * sheetState.progress)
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
                            if (sheetState.barShowCorner) {
                                compositingStrategy = CompositingStrategy.Offscreen
                                clip = true
                                val railInset = if (isLandscapeNow)
                                    (landscapeRailInset + SideNavigatorWidth).toPx() * (1f - sheetState.progress) else 0f
                                shape = YosRoundedCornerShape(
                                    roundSize = sheetState.barShapeValue.dp,
                                    mSize = Size(
                                        width = size.width - railInset,
                                        height = (miniPlayerHeightPx + (parentHeight.intValue - miniPlayerHeightPx) * sheetState.progress)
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
                    val artworkBridge = remember { PlayerArtworkBridge { sheetState.progress } }

                    // NowPlaying
                    YosWrapper {
                        NowPlaying(
                            artwork = playerArtwork,
                            artworkBridge = artworkBridge,
                            navController = navController,
                            isPlayingStatusLambda = { isPlaying.value },
                            isPlayingOnChanged = {
                                isPlaying.value = it
                            },
                            nowPageLambda = { nowPageNowPlaying.value },
                            showMiniPlayer = { sheetState.showMenu },
                            closeSheet = { scope.launch { offsetY.animateTo(0f, animationSpec = navSpec) } }
                        ) {
                            nowPageNowPlaying.value = it
                        }
                    }

                    // 迷你播放状态
                    YosWrapper {
                        if (sheetState.showMenu) {
                            YosWrapper {
                                Column(
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            compositingStrategy = CompositingStrategy.ModulateAlpha
                                            this.alpha =
                                                (1f - 4f * sheetState.progress).coerceIn(0f, 1f)
                                        }
                                        // 白底不是静态矩形：左缘在绘制相位与 Surface 裁剪形状
                                        // 同步收拢——展开时白色卡片随窗口一起放大再淡出（竖屏
                                        // 同款效果）；下方 padding 只负责让内容行让位侧栏
                                        .drawBehind {
                                            val inset = if (isLandscapeNow)
                                                (landscapeRailInset + SideNavigatorWidth).toPx() * (1f - sheetState.progress) else 0f
                                            drawRect(
                                                color = color,
                                                topLeft = Offset(inset, 0f),
                                                size = Size(size.width - inset, size.height)
                                            )
                                        }
                                        // 迷你条内容：左侧让位侧栏+刘海，右侧让位刘海（背景白卡仍通栏，仅内容缩进）
                                        .padding(
                                            start = if (isLandscapeNow) landscapeRailInset + SideNavigatorWidth else 0.dp,
                                            end = if (isLandscapeNow) landscapeContentEndInset else 0.dp
                                        )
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
                                                .padding(horizontal = 8.dp)
                                        ) {
                                            Row(
                                                Modifier
                                                    .height(miniPlayerHeight)
                                                    .weight(1f),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                YosWrapper {
                                                    Spacer(
                                                        Modifier
                                                            .size(rememberAdaptive(47))
                                                            .onGloballyPositioned {
                                                                artworkBridge.record(MINI_ARTWORK_ENDPOINT, it)
                                                            }
                                                    )
                                                }
                                                Column(
                                                    Modifier.padding(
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
                                                            indication = UnboundedRippleIndication,
                                                            onClick = {
                                                                Vibrator.click(context)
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
                                                        CircularProgressIndicator(
                                                            modifier = Modifier.size(22.dp),
                                                            color = Color.Black withNight Color.White,
                                                            strokeWidth = 2.dp
                                                        )
                                                    } else AnimatedContent(
                                                        targetState = isPlaying.value,
                                                        transitionSpec = {
                                                            (scaleIn(initialScale = 0.3f) + fadeIn()).togetherWith(
                                                                scaleOut(targetScale = 0.3f) + fadeOut()
                                                            )
                                                        }) {
                                                        if (it) {
                                                            Icon(
                                                                painterResource(id = R.drawable.ic_nowplaying_mp_pause),
                                                                contentDescription = "Pause",
                                                                modifier = Modifier.fillMaxSize(),
                                                                tint = Color.Black withNight Color.White
                                                            )
                                                        } else {
                                                            Icon(
                                                                painterResource(id = R.drawable.ic_nowplaying_mp_play),
                                                                contentDescription = "Play",
                                                                modifier = Modifier.fillMaxSize(),
                                                                tint = Color.Black withNight Color.White
                                                            )
                                                        }
                                                    }
                                                }
                                                Spacer(modifier = Modifier.width(18.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .size(rememberAdaptive(36))
                                                        .clickable(
                                                            interactionSource = remember { MutableInteractionSource() },
                                                            indication = UnboundedRippleIndication,
                                                            onClick = {
                                                                Vibrator.click(context)
                                                                MediaController.skipToNext()
                                                            }),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        painterResource(id = R.drawable.ic_nowplaying_mp_fforward),
                                                        contentDescription = "Next",
                                                        modifier = Modifier.fillMaxSize(),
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
}


