@file:Suppress("DEPRECATION")

package yos.music.player.ui.pages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.toggleShuffle
import yos.music.player.code.YosPlaybackService
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.rememberAdaptive
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.YosWrapper
import yos.music.player.ui.widgets.basic.songMenuTrigger

/**
 * 队列页随机/循环按钮图标：未激活为普通白图标；激活时画白色圆角底并
 * 把字形从底里抠空——镂空处透出流动背景，替代原先的黑色字形。
 * [activeProgress] 随底色动画 0..1，交叉过渡避免突变。
 */
@Composable
private fun QueueLoopIcon(painter: Painter, activeProgress: Float) {
    // 白底沿用应用统一的平滑圆角（连续曲率），与未激活态及其他按钮一致
    val shape = remember { YosRoundedCornerShape(10.dp) }
    Canvas(Modifier.size(36.dp)) {
        val progress = activeProgress.coerceIn(0f, 1f)
        val filter = ColorFilter.tint(Color.White)
        val icon = Size(36.dp.toPx(), 36.dp.toPx())
        if (progress < 1f) {
            with(painter) { draw(icon, alpha = 1f - progress, colorFilter = filter) }
        }
        if (progress > 0f) {
            drawContext.canvas.saveLayer(
                Rect(0f, 0f, size.width, size.height), Paint()
            )
            when (val outline = shape.createOutline(size, layoutDirection, this)) {
                is Outline.Generic -> drawPath(
                    outline.path, color = Color.White.copy(alpha = 0.9f * progress)
                )
                is Outline.Rounded -> drawRoundRect(
                    color = Color.White.copy(alpha = 0.9f * progress),
                    cornerRadius = outline.roundRect.topLeftCornerRadius
                )
                is Outline.Rectangle -> drawRect(
                    color = Color.White.copy(alpha = 0.9f * progress)
                )
            }
            // 抠字形：仅作用于上一个 saveLayer 内的白底，不触碰其后的流动背景
            drawContext.canvas.saveLayer(
                Rect(0f, 0f, size.width, size.height),
                Paint().apply { blendMode = BlendMode.DstOut }
            )
            with(painter) { draw(icon, alpha = progress, colorFilter = filter) }
            drawContext.canvas.restore()
            drawContext.canvas.restore()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayingList(
    navController: NavController,
    shuffleModeEnabledLambda: () -> Boolean,
    shuffleModeOnChanged: (Boolean) -> Unit,
    repeatModeLambda: () -> Int,
    repeatModeOnChanged: (Int) -> Unit,
    thisMusicPlayingLambda: () -> YosMediaItem?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val musicList = remember("PlayingList_musicList") {
        playingMusicList
    }
    val wanderMode = MediaController.wanderMode.value
    val shuffleMode = shuffleModeEnabledLambda() && !wanderMode
    val hide = wanderMode || musicList.value.isNullOrEmpty() || shuffleMode

    YosWrapper {
        Column(modifier.clipToBounds()) {
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = rememberAdaptive(30))
                    .padding(top = 10.dp)
                    .height(65.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    Text(
                        text = stringResource(if (wanderMode) R.string.playlist_wander_title else R.string.page_library_playlists),
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (!wanderMode) Text(
                        text = stringResource(
                            id = R.string.page_library_playlists_music_total,
                            musicList.value?.size ?: 0
                        ),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        // 入场淡入期间 Plus 混合层无法与真实背景合成，动画结束瞬间
                        // 亮度突跳（开页闪烁）；此处与下行控件改普通 alpha 分级
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .alpha(0.55f)
                    )
                }

                Row(
                    modifier = Modifier
                        .alpha(if (wanderMode) 0.35f else 0.95f)
                ) {
                    val dp = 36.dp
                    YosWrapper {
                        val shuffleBackgroundAlpha =
                            animateFloatAsState(targetValue = if (shuffleMode) 0.9f else 0f)
                        Box(
                            modifier = Modifier
                                .clickable(
                                    enabled = !wanderMode,
                                    onClick = {
                                        if (!MediaController.wanderMode.value) {
                                            Vibrator.click(context)
                                            toggleShuffle()
                                            shuffleModeOnChanged(!shuffleModeEnabledLambda())
                                        }
                                    },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() })
                                .size(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            QueueLoopIcon(
                                painter = painterResource(id = R.drawable.ic_nowplaying_shuffle),
                                activeProgress = shuffleBackgroundAlpha.value / 0.9f
                            )
                        }
                    }
                    YosWrapper {
                        val repeatHighlight = !wanderMode &&
                            (repeatModeLambda() == REPEAT_MODE_ALL || repeatModeLambda() == REPEAT_MODE_ONE)
                        val repeatBackgroundAlpha =
                            animateFloatAsState(targetValue = if (repeatHighlight) 0.9f else 0f)
                        val repeatPainter = if ((if (wanderMode) REPEAT_MODE_OFF else repeatModeLambda()) == REPEAT_MODE_ONE) {
                            painterResource(id = R.drawable.ic_nowplaying_repeatone)
                        } else {
                            painterResource(id = R.drawable.ic_nowplaying_repeat)
                        }
                        Box(
                            modifier = Modifier
                                .clickable(
                                    enabled = !wanderMode,
                                    onClick = {
                                        if (!MediaController.wanderMode.value) {
                                            Vibrator.click(context)
                                            val targetMode = when (repeatModeLambda()) {
                                                REPEAT_MODE_OFF -> REPEAT_MODE_ALL
                                                REPEAT_MODE_ALL -> REPEAT_MODE_ONE
                                                else -> REPEAT_MODE_OFF
                                            }
                                            mediaControl?.repeatMode = targetMode
                                            mediaControl?.let { YosPlaybackService.instance?.setCustomButtons(it) }
                                            repeatModeOnChanged(targetMode)
                                        }
                                    },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() })
                                .padding(start = 10.dp)
                                .size(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            QueueLoopIcon(
                                painter = repeatPainter,
                                activeProgress = repeatBackgroundAlpha.value / 0.9f
                            )
                        }
                    }
                }
            }


            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            if (hide) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_uitabbar_library),
                        contentDescription = null,
                        modifier = Modifier
                            .size(70.dp)
                            .alpha(0.95f)
                    )
                    Text(
                        text = stringResource(if (wanderMode) R.string.playlist_wander_title else R.string.playlist_unavailable_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(top = 18.dp, bottom = 12.dp)
                    )
                    YosWrapper {
                        val message = when {
                            wanderMode -> R.string.playlist_wander_desc
                            musicList.value.isNullOrEmpty() -> R.string.playlist_unavailable_desc
                            else -> R.string.playlist_shuffle_desc
                        }
                        Text(
                            text = stringResource(message),
                            fontSize = 16.sp,
                            color = Color.White,
                            modifier = Modifier
                                .alpha(0.6f)
                        )
                    }
                }
            } else {
                val musicIndex = remember(musicList.value, thisMusicPlayingLambda()) {
                    musicList.value?.indexOf(musicPlaying.value) ?: 0
                }
                val scope = rememberCoroutineScope()
                val state = rememberLazyListState(
                    initialFirstVisibleItemIndex = musicIndex + 1,
                    initialFirstVisibleItemScrollOffset = -15
                )

                YosWrapper {
                    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {

                        LazyColumn(state = state, modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                compositingStrategy = CompositingStrategy.Offscreen
                            }
                            .drawWithCache {
                                // 渐变只在尺寸变化时重建一次；颜色列表与 Brush 都挪到
                                // onDrawWithContent 外部，避免 120Hz 滚动时每帧重新分配
                                val colors = listOf(
                                    Color.Transparent,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Black,
                                    Color.Transparent
                                )
                                val fadeBrush = Brush.verticalGradient(colors, startY = 0f, endY = size.height)
                                onDrawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = fadeBrush,
                                        blendMode = BlendMode.DstIn
                                    )
                                }
                            }/*, contentPadding = PaddingValues(vertical = 12.dp)*/
                        ) {
                            item("blank_before") {
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                            itemsIndexed(
                                musicList.value ?: emptyList(),
                                key = { index, music -> "${index}_${music.uri?.toString() ?: music.mediaId ?: "queue"}" }
                            ) { _, music ->
                                SmallMusicListItem(
                                    music, navController
                                ) {
                                    scope.launch(Dispatchers.IO) {
                                        MediaController.prepare(
                                            music,
                                            musicList.value ?: emptyList()
                                        )
                                    }
                                }
                            }
                            item("blank_after") {
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.SmallMusicListItem(music: YosMediaItem, navController: NavController? = null, itemClick: () -> Unit) {
    val isPlaying = MediaController.musicPlaying.value?.uri == music.uri
    val normalColor = Color.White

    Row(
        modifier = Modifier
            .height(64.dp)
            .fillMaxWidth()
            .songMenuTrigger(onClick = itemClick, onLongClick = {})
            .padding(horizontal = rememberAdaptive(30)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShadowImageWithCache(
            dataLambda = { music.thumb },
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            cornerRadius = 4.dp,
            shadowAlpha = 0f,
            imageQuality = ImageQuality.LOW
        )

        Column(Modifier.padding(start = 14.dp).weight(1f)) {
            Text(
                text = music.title ?: defaultTitle,
                modifier = Modifier
                    .padding(bottom = 1.dp)
                    .then(if (isPlaying) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                maxLines = 1,
                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                fontSize = 16.sp,
                lineHeight = 16.sp,
                color = normalColor,
                fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal
            )

            Text(
                text = music.artistsName ?: defaultArtistsName,
                modifier = Modifier
                    .alpha(0.5f)
                    .then(if (isPlaying) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                maxLines = 1,
                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                fontSize = 11.5.sp,
                lineHeight = 11.5.sp,
                color = normalColor.copy(alpha = 0.7f),
                fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal
            )
        }
        SongMenuIcon(music, navController, forceDarkMenu = true)
    }
}
