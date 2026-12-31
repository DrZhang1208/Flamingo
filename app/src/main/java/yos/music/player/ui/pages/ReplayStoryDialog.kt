package yos.music.player.ui.pages

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import yos.music.liquidglass.LiquidGlassOverlayPortal
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.TrackTransition
import yos.music.player.ui.UI
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache

private sealed interface ReplayStorySlide {
    data object Overview : ReplayStorySlide
    data class TopSong(val entry: TopSongEntry) : ReplayStorySlide
    data class TopArtist(val entry: ReplayArtistEntry) : ReplayStorySlide
    data class TopAlbum(val entry: ReplayAlbumEntry) : ReplayStorySlide
    data class Finale(val topThree: List<TopSongEntry>) : ReplayStorySlide
}

private val StoryCardShape = YosRoundedCornerShape(28.dp)
private val StoryArtShape = YosRoundedCornerShape(18.dp)

private fun slideGradient(slide: ReplayStorySlide): Brush = when (slide) {
    ReplayStorySlide.Overview -> Brush.linearGradient(
        listOf(Color(0xFF5D0D3B), Color(0xFFB41350), Color(0xFFE11D5A)),
        start = Offset.Zero, end = Offset.Infinite
    )
    is ReplayStorySlide.TopSong -> Brush.linearGradient(
        listOf(Color(0xFF7A1230), Color(0xFFC81D4E), Color(0xFFEC4899)),
        start = Offset.Zero, end = Offset.Infinite
    )
    is ReplayStorySlide.TopArtist -> Brush.linearGradient(
        listOf(Color(0xFF1F1B4D), Color(0xFF4338CA), Color(0xFF7C3AED)),
        start = Offset.Zero, end = Offset.Infinite
    )
    is ReplayStorySlide.TopAlbum -> Brush.linearGradient(
        listOf(Color(0xFF0F2C3D), Color(0xFF0F766E), Color(0xFF0284C7)),
        start = Offset.Zero, end = Offset.Infinite
    )
    is ReplayStorySlide.Finale -> Brush.linearGradient(
        listOf(Color(0xFF6B1033), Color(0xFFBE185D), Color(0xFFEA580C)),
        start = Offset.Zero, end = Offset.Infinite
    )
}

@Composable
internal fun ReplayStoryDialog(
    periodLabel: String,
    period: ReplayPeriodStats,
    navController: NavController,
    onPlayTopSongs: () -> Unit,
    onPlaySong: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val slides = remember(period) {
        buildList {
            add(ReplayStorySlide.Overview)
            period.topSongs.firstOrNull()?.let { add(ReplayStorySlide.TopSong(it)) }
            period.topArtists.firstOrNull()?.let { add(ReplayStorySlide.TopArtist(it)) }
            period.topAlbums.firstOrNull()?.let { add(ReplayStorySlide.TopAlbum(it)) }
            if (period.topSongs.size >= 2) {
                add(ReplayStorySlide.Finale(period.topSongs.take(3)))
            }
        }
    }
    val pagerState = rememberPagerState(pageCount = { slides.size })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val view = LocalView.current
    val portalKey = remember { Any() }
    val progress = remember { Animatable(0f) }
    var dismissing by remember { mutableStateOf(false) }

    TrackTransition { dismissing || progress.isRunning }

    LaunchedEffect(Unit) {
        progress.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 420f))
    }

    fun animateDismiss(after: (() -> Unit)? = null) {
        if (dismissing) return
        dismissing = true
        scope.launch {
            progress.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
            after?.invoke()
            onDismiss()
        }
    }

    BackHandler { animateDismiss() }

    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevLightStatus = controller?.isAppearanceLightStatusBars
        val prevLightNav = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        onDispose {
            if (prevLightStatus != null) controller.isAppearanceLightStatusBars = prevLightStatus
            if (prevLightNav != null) controller.isAppearanceLightNavigationBars = prevLightNav
        }
    }

    val overlayContent: @Composable () -> Unit = {
        val p = progress.value.coerceIn(0f, 1f)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.72f * p))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { animateDismiss() }
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .heightIn(min = 500.dp, max = 620.dp)
                    .graphicsLayer {
                        val anim = progress.value.coerceIn(0f, 1f)
                        alpha = (anim * 1.4f).coerceIn(0f, 1f)
                        val s = 0.88f + 0.12f * anim
                        scaleX = s
                        scaleY = s
                        translationY = (1f - anim) * 28.dp.toPx()
                    }
                    .clip(StoryCardShape)
                    .background(slideGradient(slides[pagerState.currentPage]))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val slide = slides[page]
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(slideGradient(slide))
                            .padding(horizontal = 26.dp, vertical = 28.dp)
                    ) {
                        when (slide) {
                            ReplayStorySlide.Overview -> {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(top = 34.dp, bottom = 52.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "$periodLabel · 音乐回忆",
                                        color = Color.White.copy(alpha = 0.84f),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.4.sp
                                    )
                                    Spacer(Modifier.height(18.dp))
                                    Text(
                                        text = "这段时间你一共听了",
                                        color = Color.White.copy(alpha = 0.78f),
                                        fontSize = 16.sp
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = formatHoursMinutes(context, period.totalDurationMs),
                                        color = Color.White,
                                        fontSize = 40.sp,
                                        lineHeight = 46.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(28.dp))
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        StoryStatPill("听歌 ${period.activeDays} 天")
                                        StoryStatPill("播放 ${period.totalPlays} 次")
                                        StoryStatPill("聆听 ${period.distinctSongs} 首歌曲")
                                    }
                                }
                            }
                            is ReplayStorySlide.TopSong -> {
                                val entry = slide.entry
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(top = 34.dp, bottom = 52.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "#1 最常听的歌",
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(20.dp))
                                    ShadowImageWithCache(
                                        dataLambda = { entry.song.thumb },
                                        contentDescription = null,
                                        modifier = Modifier.size(176.dp),
                                        cornerRadius = 18.dp,
                                        shadowAlpha = 0.25f,
                                        imageQuality = ImageQuality.HIGH
                                    )
                                    Spacer(Modifier.height(22.dp))
                                    Text(
                                        text = entry.song.title ?: defaultTitle,
                                        color = Color.White,
                                        fontSize = 24.sp,
                                        lineHeight = 30.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = entry.song.artistsName ?: defaultArtistsName,
                                        color = Color.White.copy(alpha = 0.80f),
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    val detail = buildString {
                                        append("播放 ${entry.plays} 次")
                                        if (entry.durationMs >= 60_000L) {
                                            append(" · ")
                                            append(formatHoursMinutes(context, entry.durationMs))
                                        }
                                    }
                                    StoryStatPill(detail)
                                    Spacer(Modifier.height(22.dp))
                                    StoryActionPill("播放这首歌", showPlayIcon = true) {
                                        animateDismiss { onPlaySong(0) }
                                    }
                                }
                            }
                            is ReplayStorySlide.TopArtist -> {
                                val entry = slide.entry
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(top = 34.dp, bottom = 52.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "#1 最常听的艺人",
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(20.dp))
                                    ArtistCircleAvatar(entry.thumb, 168.dp)
                                    Spacer(Modifier.height(22.dp))
                                    Text(
                                        text = entry.name,
                                        color = Color.White,
                                        fontSize = 26.sp,
                                        lineHeight = 32.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    StoryStatPill("听过 ${entry.songCount} 首 · 播放 ${entry.plays} 次")
                                    Spacer(Modifier.height(22.dp))
                                    StoryActionPill("查看艺人") {
                                        animateDismiss {
                                            LibraryObject.setTargetArtistName(entry.name)
                                            navController.toUI(UI.ArtistInfo)
                                        }
                                    }
                                }
                            }
                            is ReplayStorySlide.TopAlbum -> {
                                val entry = slide.entry
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(top = 34.dp, bottom = 52.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "#1 最常听的专辑",
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(20.dp))
                                    ShadowImageWithCache(
                                        dataLambda = { entry.representative.thumb },
                                        contentDescription = null,
                                        modifier = Modifier.size(176.dp),
                                        cornerRadius = 18.dp,
                                        shadowAlpha = 0.25f,
                                        imageQuality = ImageQuality.HIGH
                                    )
                                    Spacer(Modifier.height(22.dp))
                                    Text(
                                        text = entry.name,
                                        color = Color.White,
                                        fontSize = 24.sp,
                                        lineHeight = 30.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = entry.representative.artistsName ?: defaultArtistsName,
                                        color = Color.White.copy(alpha = 0.80f),
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    StoryStatPill("${entry.songCount} 首 · 播放 ${entry.plays} 次")
                                    Spacer(Modifier.height(22.dp))
                                    StoryActionPill("查看专辑") {
                                        animateDismiss {
                                            LibraryObject.setTargetAlbumName(entry.name)
                                            navController.toUI(UI.AlbumInfo)
                                        }
                                    }
                                }
                            }
                            is ReplayStorySlide.Finale -> {
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(top = 34.dp, bottom = 52.dp),
                                    verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = "$periodLabel · TOP ${slide.topThree.size}",
                                        color = Color.White.copy(alpha = 0.85f),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = "你的年度旋律",
                                        color = Color.White,
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(22.dp))
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        slide.topThree.forEachIndexed { idx, entry ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(StoryArtShape)
                                                    .background(Color.White.copy(alpha = 0.14f))
                                                    .clickable {
                                                        animateDismiss { onPlaySong(idx) }
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "${idx + 1}",
                                                    color = Color.White,
                                                    fontSize = 18.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.width(24.dp)
                                                )
                                                ShadowImageWithCache(
                                                    dataLambda = { entry.song.thumb },
                                                    contentDescription = null,
                                                    modifier = Modifier.size(46.dp),
                                                    cornerRadius = 10.dp,
                                                    shadowAlpha = 0f,
                                                    imageQuality = ImageQuality.LOW
                                                )
                                                Column(
                                                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp)
                                                ) {
                                                    Text(
                                                        text = entry.song.title ?: defaultTitle,
                                                        color = Color.White,
                                                        fontSize = 15.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = entry.song.artistsName ?: defaultArtistsName,
                                                        color = Color.White.copy(alpha = 0.78f),
                                                        fontSize = 12.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Text(
                                                    text = "${entry.plays} 次",
                                                    color = Color.White.copy(alpha = 0.90f),
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(24.dp))
                                    StoryActionPill("播放完整榜单", showPlayIcon = true) {
                                        animateDismiss { onPlayTopSongs() }
                                    }
                                }
                            }
                        }
                    }
                }

                // 顶部进度条与关闭按钮
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(start = 18.dp, end = 14.dp, top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (i in slides.indices) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(3.dp)
                                    .clip(SmoothPillShape)
                                    .background(
                                        if (i <= pagerState.currentPage) Color.White
                                        else Color.White.copy(alpha = 0.30f)
                                    )
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.25f))
                            .clickable { animateDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // 底部翻页控件
                if (slides.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val hasPrev = pagerState.currentPage > 0
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (hasPrev) 0.20f else 0.08f))
                                .clickable(enabled = hasPrev) {
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                contentDescription = "上一页",
                                tint = Color.White.copy(alpha = if (hasPrev) 1f else 0.35f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Text(
                            text = "${pagerState.currentPage + 1} / ${slides.size}",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        val hasNext = pagerState.currentPage < slides.lastIndex
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (hasNext) 0.20f else 0.08f))
                                .clickable(enabled = hasNext) {
                                    scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "下一页",
                                tint = Color.White.copy(alpha = if (hasNext) 1f else 0.35f),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    val hosted = LiquidGlassOverlayPortal(key = portalKey) {
        overlayContent()
    }
    if (!hosted) {
        overlayContent()
    }
}

@Composable
private fun StoryStatPill(text: String) {
    Box(
        modifier = Modifier
            .clip(SmoothPillShape)
            .background(Color.White.copy(alpha = 0.16f))
            .padding(horizontal = 16.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun StoryActionPill(
    label: String,
    showPlayIcon: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(SmoothPillShape)
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (showPlayIcon) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = Color(0xFF1A1A1A),
                modifier = Modifier.size(18.dp)
            )
        }
        Text(
            text = label,
            color = Color(0xFF1A1A1A),
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
