@file:Suppress("DEPRECATION")

package yos.music.player.ui.pages

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import kotlin.math.roundToInt
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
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
import androidx.compose.ui.graphics.drawscope.clipPath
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
import com.cormor.overscroll.core.overScrollVertical
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.playingMusicList
import yos.music.player.code.MediaController.toggleShuffle
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.ui.pages.library.LibraryRef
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
private fun QueueLoopIcon(painter: Painter, activeProgress: State<Float>) {
    // 白底沿用应用统一的平滑圆角（连续曲率），与未激活态及其他按钮一致
    val shape = remember { YosRoundedCornerShape(10.dp) }
    Spacer(Modifier.size(36.dp).drawWithCache {
        val filter = ColorFilter.tint(Color.White)
        val icon = Size(36.dp.toPx(), 36.dp.toPx())
        val bounds = Rect(0f, 0f, size.width, size.height)
        val layerPaint = Paint()
        val cutoutPaint = Paint().apply { blendMode = BlendMode.DstOut }
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
            val progress = activeProgress.value.coerceIn(0f, 1f)
            if (progress < 1f) {
                with(painter) { draw(icon, alpha = 1f - progress, colorFilter = filter) }
            }
            if (progress > 0f) {
                drawContext.canvas.saveLayer(bounds, layerPaint)
                when (outline) {
                    is Outline.Generic -> drawPath(
                        outline.path, color = Color.White.copy(alpha = 0.9f * progress)
                    )
                    else -> drawRect(
                        color = Color.White.copy(alpha = 0.9f * progress)
                    )
                }
                // 抠字形：仅作用于上一个 saveLayer 内的白底，不触碰其后的流动背景
                drawContext.canvas.saveLayer(bounds, cutoutPaint)
                with(painter) { draw(icon, alpha = progress, colorFilter = filter) }
                drawContext.canvas.restore()
                drawContext.canvas.restore()
            }
        }
    })
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayingList(
    navController: NavController,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val trackCount = playingMusicList.value?.size ?: 0
    val wanderMode = MediaController.wanderMode.value
    val activeStation = MediaController.activeRadioStation.value
    val shuffleMode = MediaController.shuffleEnabled.value && !wanderMode
    val repeatMode = MediaViewModelObject.repeatMode.intValue
    val currentQueueIdx = MediaController.currentQueueIndex.intValue
    val canClearUpcoming = !wanderMode && currentQueueIdx >= 0 && currentQueueIdx < trackCount - 1
    val hide = trackCount == 0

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
                        text = if (wanderMode) {
                            activeStation?.title ?: stringResource(R.string.playlist_wander_title)
                        } else {
                            stringResource(R.string.playback_queue)
                        },
                        fontSize = 21.sp, lineHeight = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            wanderMode -> "无限播放 · 自动续播下一首"
                            shuffleMode -> "随机播放 · ${stringResource(id = R.string.page_library_playlists_music_total, trackCount)}"
                            else -> stringResource(
                                id = R.string.page_library_playlists_music_total,
                                trackCount
                            )
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        // 入场淡入期间 Plus 混合层无法与真实背景合成，动画结束瞬间
                        // 亮度突跳（开页闪烁）；此处与下行控件改普通 alpha 分级
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .alpha(0.68f)
                    )
                }

                Row(
                    modifier = Modifier
                        .alpha(if (wanderMode) 0.35f else 0.95f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (canClearUpcoming) {
                        Box(
                            modifier = Modifier
                                .clickable(
                                    onClick = {
                                        Vibrator.click(context)
                                        MediaController.clearUpcomingQueue()
                                    },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() }
                                )
                                .size(40.dp)
                                .semantics { contentDescription = "清空后续" },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ClearAll,
                                contentDescription = "清空后续",
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    val shuffleLabel = stringResource(R.string.normal_button_shuffle)
                    val repeatLabel = stringResource(
                        if (repeatMode == REPEAT_MODE_ONE) R.string.playback_repeat_one else R.string.playback_repeat
                    )
                    YosWrapper {
                        val shuffleBackgroundAlpha =
                            animateFloatAsState(targetValue = if (shuffleMode) 1f else 0f)
                        Box(
                            modifier = Modifier
                                .clickable(
                                    enabled = !wanderMode,
                                    onClick = {
                                        if (!MediaController.wanderMode.value) {
                                            Vibrator.click(context)
                                            toggleShuffle()
                                        }
                                    },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() })
                                .size(44.dp).semantics { selected = shuffleMode; contentDescription = shuffleLabel },
                            contentAlignment = Alignment.Center
                        ) {
                            QueueLoopIcon(
                                painter = painterResource(id = R.drawable.ic_nowplaying_shuffle),
                                activeProgress = shuffleBackgroundAlpha
                            )
                        }
                    }
                    YosWrapper {
                        val repeatHighlight = !wanderMode &&
                            (repeatMode == REPEAT_MODE_ALL || repeatMode == REPEAT_MODE_ONE)
                        val repeatBackgroundAlpha =
                            animateFloatAsState(targetValue = if (repeatHighlight) 1f else 0f)
                        val repeatPainter = if ((if (wanderMode) REPEAT_MODE_OFF else repeatMode) == REPEAT_MODE_ONE) {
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
                                            val targetMode = when (mediaControl?.repeatMode ?: repeatMode) {
                                                REPEAT_MODE_OFF -> REPEAT_MODE_ALL
                                                REPEAT_MODE_ALL -> REPEAT_MODE_ONE
                                                else -> REPEAT_MODE_OFF
                                            }
                                            mediaControl?.repeatMode = targetMode
                                        }
                                    },
                                    indication = null,
                                    interactionSource = remember { MutableInteractionSource() })
                                .padding(start = 4.dp)
                                .size(44.dp).semantics { selected = repeatHighlight; contentDescription = repeatLabel },
                            contentAlignment = Alignment.Center
                        ) {
                            QueueLoopIcon(
                                painter = repeatPainter,
                                activeProgress = repeatBackgroundAlpha
                            )
                        }
                    }
                }
            }


            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            if (hide) {
                Column(
                    Modifier.fillMaxSize().overScrollVertical().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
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
                            trackCount == 0 -> R.string.playlist_unavailable_desc
                            else -> R.string.playlist_shuffle_desc
                        }
                        Text(
                            text = stringResource(message),
                            fontSize = 15.sp, textAlign = TextAlign.Center,
                            color = Color.White,
                            modifier = Modifier
                                .alpha(0.6f)
                        )
                    }
                }
            } else {
                val sourceList = playingMusicList.value.orEmpty()
                val musicIndex = remember(trackCount) {
                    MediaController.currentQueueIndex.intValue.coerceIn(0, (trackCount - 1).coerceAtLeast(0))
                }
                val state = rememberLazyListState(
                    initialFirstVisibleItemIndex = musicIndex + 1,
                    initialFirstVisibleItemScrollOffset = -15
                )
                var lastShuffleMode by remember { mutableStateOf(shuffleMode) }
                LaunchedEffect(shuffleMode, LibraryRef(sourceList)) {
                    if (shuffleMode != lastShuffleMode) {
                        lastShuffleMode = shuffleMode
                        if (sourceList.isNotEmpty()) {
                            val target = MediaController.currentQueueIndex.intValue
                                .coerceIn(0, sourceList.lastIndex)
                            state.scrollToItem(target + 1, -15)
                        }
                    }
                }
                val rowHeightPx = with(LocalDensity.current) { 66.dp.toPx() }
                var draggingIndex by remember { mutableIntStateOf(-1) }
                var dragOffsetY by remember { mutableFloatStateOf(0f) }
                val targetIndex = if (draggingIndex < 0) -1
                    else (draggingIndex + (dragOffsetY / rowHeightPx).roundToInt())
                        .coerceIn(0, (sourceList.size - 1).coerceAtLeast(0))

                LaunchedEffect(targetIndex) {
                    if (draggingIndex >= 0 && targetIndex >= 0 && targetIndex != draggingIndex) {
                        Vibrator.click(context)
                    }
                }

                YosWrapper {
                    CompositionLocalProvider(LocalOverscrollConfiguration provides null) {

                        LazyColumn(
                            state = state,
                            userScrollEnabled = draggingIndex == -1,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    compositingStrategy = CompositingStrategy.Offscreen
                                }
                                .drawWithCache {
                                    // 渐变只在尺寸变化时重建一次；颜色列表与 Brush 都挪到
                                    // onDrawWithContent 外部，避免 120Hz 滚动时每帧重新分配
                                    val fadeBrush = Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        1f / 15f to Color.Black,
                                        14f / 15f to Color.Black,
                                        1f to Color.Transparent
                                    )
                                    onDrawWithContent {
                                        drawContent()
                                        drawRect(
                                            brush = fadeBrush,
                                            blendMode = BlendMode.DstIn
                                        )
                                    }
                                }
                                .overScrollVertical()
                        ) {
                            item("blank_before") {
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                            itemsIndexed(
                                sourceList,
                                contentType = { _, _ -> "track" }
                            ) { index, music ->
                                val isDragging = draggingIndex == index
                                val rawShift = when {
                                    draggingIndex < 0 || isDragging -> 0f
                                    draggingIndex < targetIndex && index in (draggingIndex + 1)..targetIndex -> -rowHeightPx
                                    draggingIndex > targetIndex && index in targetIndex until draggingIndex -> rowHeightPx
                                    else -> 0f
                                }
                                val animatedShift by animateFloatAsState(rawShift, label = "queueShift")
                                val rowTranslationY = if (isDragging) dragOffsetY
                                    else if (draggingIndex >= 0) animatedShift else 0f
                                // Only visible rows need a track key. Reset a menu or marquee
                                // if this index gets a different song after an insertion.
                                key(music.uri ?: music.mediaId) {
                                    SmallMusicListItem(
                                        index = index,
                                        music = music,
                                        navController = navController,
                                        isDragging = isDragging,
                                        dragOffsetY = rowTranslationY,
                                        canDrag = sourceList.size > 1,
                                        onDragStart = {
                                            draggingIndex = index
                                            dragOffsetY = 0f
                                            Vibrator.click(context)
                                        },
                                        onDragDelta = { deltaY ->
                                            if (draggingIndex < 0) return@SmallMusicListItem
                                            val minOffset = -(draggingIndex * rowHeightPx)
                                            val maxOffset = (sourceList.lastIndex - draggingIndex) * rowHeightPx
                                            dragOffsetY = (dragOffsetY + deltaY).coerceIn(minOffset, maxOffset)
                                        },
                                        onDragEnd = {
                                            val from = draggingIndex
                                            val to = targetIndex
                                            draggingIndex = -1
                                            dragOffsetY = 0f
                                            if (from >= 0 && to >= 0 && from != to) {
                                                MediaController.moveQueueItem(from, to)
                                            }
                                        },
                                        onRemove = if (sourceList.size > 1) {
                                            { MediaController.removeQueueItem(index, music) }
                                        } else null,
                                        itemClick = {
                                            if (draggingIndex == -1) {
                                                MediaController.playQueueItem(index, music)
                                            }
                                        }
                                    )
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

@Composable
internal fun Modifier.queueRowSurface(
    isPlaying: Boolean,
    isDragging: Boolean,
    onClick: () -> Unit
): Modifier {
    val selection = remember { YosRoundedCornerShape(14.dp) }
    val color = when {
        isDragging -> Color.White.copy(alpha = 0.22f)
        isPlaying -> Color.White.copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    return this
        .semantics { selected = isPlaying }
        .background(color, selection)
        // A shaped background alone leaves the pressed indication rectangular.
        .drawWithCache {
            val outline = selection.createOutline(size, layoutDirection, this)
            onDrawWithContent {
                if (outline is Outline.Generic) {
                    clipPath(outline.path) { this@onDrawWithContent.drawContent() }
                } else {
                    drawContent()
                }
            }
        }
        .songMenuTrigger(onClick = onClick, onLongClick = {})
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LazyItemScope.SmallMusicListItem(
    index: Int,
    music: YosMediaItem,
    navController: NavController? = null,
    isDragging: Boolean = false,
    dragOffsetY: Float = 0f,
    canDrag: Boolean = false,
    onDragStart: () -> Unit = {},
    onDragDelta: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onRemove: (() -> Unit)? = null,
    itemClick: () -> Unit
) {
    val isPlaying by remember(index) {
        derivedStateOf(structuralEqualityPolicy()) { MediaController.currentQueueIndex.intValue == index }
    }
    val normalColor = Color.White
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragDelta by rememberUpdatedState(onDragDelta)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)

    Row(
        modifier = Modifier
            .height(66.dp)
            .fillMaxWidth()
            .zIndex(if (isDragging) 1f else 0f)
            .graphicsLayer {
                translationY = dragOffsetY
                val scale = if (isDragging) 1.02f else 1f
                scaleX = scale
                scaleY = scale
            }
            .padding(horizontal = rememberAdaptive(20))
            .queueRowSurface(isPlaying, isDragging, itemClick)
            .padding(horizontal = rememberAdaptive(10)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShadowImageWithCache(
            dataLambda = { music.thumb },
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            cornerRadius = 10.dp,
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
                lineHeight = 21.sp,
                color = normalColor,
                fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal
            )

            Text(
                text = music.artistsName ?: defaultArtistsName,
                modifier = Modifier
                    .then(if (isPlaying) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier),
                maxLines = 1,
                overflow = if (isPlaying) TextOverflow.Visible else TextOverflow.Ellipsis,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = normalColor.copy(alpha = 0.7f),
                fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Normal
            )
        }
        SongMenuIcon(music, navController, forceDarkMenu = true, onRemoveFromQueue = onRemove)
        if (canDrag) {
            Icon(
                imageVector = Icons.Rounded.DragHandle,
                contentDescription = "拖动排序",
                tint = Color.White.copy(alpha = if (isDragging) 0.95f else 0.55f),
                modifier = Modifier
                    .size(34.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragStart = { latestOnDragStart() },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                latestOnDragDelta(dragAmount)
                            },
                            onDragEnd = { latestOnDragEnd() },
                            onDragCancel = { latestOnDragEnd() }
                        )
                    }
                    .padding(6.dp)
            )
        }
    }
}
