package yos.music.player.ui.pages

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.SmoothPillShape
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.code.utils.player.RadioArtistEntry
import yos.music.player.code.utils.player.RadioCatalog
import yos.music.player.code.utils.player.RadioDecadeEntry
import yos.music.player.code.utils.player.RadioGenreEntry
import yos.music.player.code.utils.player.RadioStation
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.NowPlayingAudioBars
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.Title

private val FeaturedStationCardShape = YosRoundedCornerShape(22.dp)
private val FeaturedCoverShape = YosRoundedCornerShape(14.dp)
private val RadioTileShape = YosRoundedCornerShape(18.dp)

private val WanderGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF424A63), Color(0xFF1F2536)),
    start = Offset.Zero,
    end = Offset.Infinite
)
private val FavoritesGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF1E4C61), Color(0xFF0E2636)),
    start = Offset.Zero,
    end = Offset.Infinite
)
private val FavoritesStarArtBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFFF2D55), Color(0xFFFF6482)),
    start = Offset.Zero,
    end = Offset.Infinite
)
private val ArtistBottomScrim = Brush.verticalGradient(
    0.32f to Color.Transparent,
    0.72f to Color.Black.copy(alpha = 0.54f),
    1f to Color.Black.copy(alpha = 0.80f)
)
private val GenreBrushes: List<Brush> = listOf(
    listOf(Color(0xFFE03E52), Color(0xFF8E1B3A)),
    listOf(Color(0xFF2E6CE6), Color(0xFF172F6E)),
    listOf(Color(0xFF7B42F6), Color(0xFF391D7A)),
    listOf(Color(0xFF0D9488), Color(0xFF0B3B3E)),
    listOf(Color(0xFFD97706), Color(0xFF78350F)),
    listOf(Color(0xFFDB2777), Color(0xFF701A4B))
).map { colors ->
    Brush.linearGradient(colors = colors, start = Offset.Zero, end = Offset.Infinite)
}
private val DecadeBrushes: List<Brush> = listOf(
    listOf(Color(0xFF27334A), Color(0xFF131926)),
    listOf(Color(0xFF3D2B4C), Color(0xFF1D1326)),
    listOf(Color(0xFF1F3E42), Color(0xFF102022)),
    listOf(Color(0xFF4A3128), Color(0xFF241712))
).map { colors ->
    Brush.linearGradient(colors = colors, start = Offset.Zero, end = Offset.Infinite)
}

private fun Modifier.smoothBrushBackground(shape: Shape, brush: Brush): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
            drawOutline(outline = outline, brush = brush)
        }
    }

private fun Modifier.smoothColorBackground(shape: Shape, color: Color): Modifier =
    drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        onDrawBehind {
            drawOutline(outline = outline, color = color)
        }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RadioPage(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val songs = MusicLibrary.songs
    val favorites = FavPlayListLibrary.favPlayList
    val stats = if (SettingsLibrary.ListenHistory) rememberListenStatsUiData() else null

    val artistScores = remember(stats) {
        buildMap {
            stats?.topArtistsAll?.forEachIndexed { idx, entry ->
                put(entry.name, 1000 - idx + entry.plays * 10)
            }
            stats?.topArtistsWeek?.forEachIndexed { idx, entry ->
                put(entry.name, (this[entry.name] ?: 0) + 200 - idx + entry.plays * 12)
            }
        }
    }

    val playCountVersion = MusicLibrary.playCountVersion
    val cachedCatalog = LibraryIndexCache.peekRadioCatalog(songs, favorites, artistScores, playCountVersion)
    val catalog by produceState<RadioCatalog?>(
        initialValue = cachedCatalog,
        keys = arrayOf(LibraryRef(songs), LibraryRef(favorites), artistScores, playCountVersion)
    ) {
        if (cachedCatalog != null) {
            value = cachedCatalog
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            LibraryIndexCache.getOrComputeRadioCatalog(songs, favorites, artistScores, playCountVersion)
        }
    }

    val activeStation = if (MediaController.wanderMode.value) MediaController.activeRadioStation.value else null
    val isActivelyPlaying = MediaViewModelObject.isPlaying.value

    fun triggerStation(station: RadioStation) {
        Vibrator.click(context)
        if (activeStation?.id == station.id) {
            val player = MediaController.commandPlayer()
            if (isActivelyPlaying || MediaViewModelObject.isBuffering.value) {
                player?.fadePause()
            } else {
                player?.fadePlay()
            }
            return
        }
        scope.launch {
            val started = MediaController.startRadio(station)
            if (!started) {
                val msg = if (station is RadioStation.Favorites) "还没有收藏的歌曲" else "暂无可播放歌曲"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val endInset = LocalLandscapeEndInset.current
    val resolvedCatalog = catalog

    Title(title = stringResource(R.string.page_radio_title)) {
        if (songs.isEmpty()) {
            item("radio_empty") {
                MusicEmptyState(
                    text = stringResource(R.string.tip_no_song),
                    action = stringResource(R.string.mine_add_source)
                ) { navController.toUI(UI.Settings.RemoteServerManagement) }
            }
        } else {
            item("radio_featured") {
                MusicSectionTitle("为你精选的电台")
                val wanderStation = RadioStation.PersonalWander
                val favStation = RadioStation.Favorites
                val favSubtitle = if (favorites.isNotEmpty()) {
                    "从喜爱的 ${favorites.size} 首歌曲连续播放"
                } else {
                    "收藏歌曲后即可连续播放"
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val available = maxWidth - 40.dp - endInset
                    if (available >= 560.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 20.dp + endInset),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            FeaturedStationCard(
                                title = wanderStation.title,
                                subtitle = wanderStation.subtitle,
                                cover = resolvedCatalog?.wanderCover,
                                isFavoriteStyle = false,
                                background = WanderGradient,
                                isActive = activeStation?.id == wanderStation.id,
                                isPlaying = activeStation?.id == wanderStation.id && isActivelyPlaying,
                                modifier = Modifier.weight(1f),
                                onClick = { triggerStation(wanderStation) }
                            )
                            FeaturedStationCard(
                                title = favStation.title,
                                subtitle = favSubtitle,
                                cover = resolvedCatalog?.favoriteCover,
                                isFavoriteStyle = resolvedCatalog?.favoriteCover == null,
                                background = FavoritesGradient,
                                isActive = activeStation?.id == favStation.id,
                                isPlaying = activeStation?.id == favStation.id && isActivelyPlaying,
                                modifier = Modifier.weight(1f),
                                onClick = { triggerStation(favStation) }
                            )
                        }
                    } else {
                        val cardWidth = (available - 18.dp).coerceIn(256.dp, 336.dp)
                        val rowState = rememberTransitionListState(nestedCount = 2)
                        LazyRow(
                            state = rowState,
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            flingBehavior = rememberSnapFlingBehavior(rowState, SnapPosition.Start)
                        ) {
                            item("featured_wander") {
                                FeaturedStationCard(
                                    title = wanderStation.title,
                                    subtitle = wanderStation.subtitle,
                                    cover = resolvedCatalog?.wanderCover,
                                    isFavoriteStyle = false,
                                    background = WanderGradient,
                                    isActive = activeStation?.id == wanderStation.id,
                                    isPlaying = activeStation?.id == wanderStation.id && isActivelyPlaying,
                                    modifier = Modifier.width(cardWidth),
                                    onClick = { triggerStation(wanderStation) }
                                )
                            }
                            item("featured_favorites") {
                                FeaturedStationCard(
                                    title = favStation.title,
                                    subtitle = favSubtitle,
                                    cover = resolvedCatalog?.favoriteCover,
                                    isFavoriteStyle = resolvedCatalog?.favoriteCover == null,
                                    background = FavoritesGradient,
                                    isActive = activeStation?.id == favStation.id,
                                    isPlaying = activeStation?.id == favStation.id && isActivelyPlaying,
                                    modifier = Modifier.width(cardWidth),
                                    onClick = { triggerStation(favStation) }
                                )
                            }
                        }
                    }
                }
            }

            if (resolvedCatalog != null && resolvedCatalog.artists.isNotEmpty()) {
                item("radio_artists") {
                    MusicSectionTitle("艺人电台") {
                        navController.toUI(UI.LocalArtists)
                    }
                    val rowState = rememberTransitionListState(nestedCount = 3)
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberSnapFlingBehavior(rowState, SnapPosition.Start)
                    ) {
                        itemsIndexed(
                            resolvedCatalog.artists,
                            key = { _, entry -> "radio_artist_${entry.name}" },
                            contentType = { _, _ -> "radio_artist" }
                        ) { _, entry ->
                            val station = RadioStation.Artist(entry.name, entry.count)
                            val isActive = activeStation?.id == station.id
                            ArtistRadioCard(
                                entry = entry,
                                isActive = isActive,
                                isPlaying = isActive && isActivelyPlaying,
                                onClick = { triggerStation(station) }
                            )
                        }
                    }
                }
            }

            if (resolvedCatalog != null && resolvedCatalog.genres.isNotEmpty()) {
                item("radio_genres") {
                    MusicSectionTitle("类型电台")
                    val rowState = rememberTransitionListState(nestedCount = 3)
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberSnapFlingBehavior(rowState, SnapPosition.Start)
                    ) {
                        itemsIndexed(
                            resolvedCatalog.genres,
                            key = { _, entry -> "radio_genre_${entry.name}" },
                            contentType = { _, _ -> "radio_genre" }
                        ) { index, entry ->
                            val station = RadioStation.Genre(entry.name, entry.count)
                            val isActive = activeStation?.id == station.id
                            GenreRadioCard(
                                entry = entry,
                                brush = GenreBrushes[index % GenreBrushes.size],
                                isActive = isActive,
                                isPlaying = isActive && isActivelyPlaying,
                                onClick = { triggerStation(station) }
                            )
                        }
                    }
                }
            }

            if (resolvedCatalog != null && resolvedCatalog.decades.isNotEmpty()) {
                item("radio_decades") {
                    MusicSectionTitle("年代电台")
                    val rowState = rememberTransitionListState(nestedCount = 3)
                    LazyRow(
                        state = rowState,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberSnapFlingBehavior(rowState, SnapPosition.Start)
                    ) {
                        itemsIndexed(
                            resolvedCatalog.decades,
                            key = { _, entry -> "radio_decade_${entry.startYear}" },
                            contentType = { _, _ -> "radio_decade" }
                        ) { index, entry ->
                            val station = RadioStation.Decade(entry.startYear, entry.count)
                            val isActive = activeStation?.id == station.id
                            DecadeRadioCard(
                                entry = entry,
                                brush = DecadeBrushes[index % DecadeBrushes.size],
                                isActive = isActive,
                                isPlaying = isActive && isActivelyPlaying,
                                onClick = { triggerStation(station) }
                            )
                        }
                    }
                }
            }

            item("radio_bottom_spacer") {
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun FeaturedStationCard(
    title: String,
    subtitle: String,
    cover: Uri?,
    isFavoriteStyle: Boolean,
    background: Brush,
    isActive: Boolean,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(170.dp)
            .musicPress(onClick)
            .smoothBrushBackground(FeaturedStationCardShape, background)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(end = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tab_radio),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.80f),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (isActive) "正在收听" else "曲库电台",
                        color = Color.White.copy(alpha = 0.80f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioPlayButton(isPlaying = isPlaying, size = 40.dp)
                if (isActive) {
                    Spacer(Modifier.width(10.dp))
                    NowPlayingAudioBars(
                        isActivelyPlaying = isPlaying,
                        color = Color.White.copy(alpha = 0.92f)
                    )
                }
            }
        }

        if (isFavoriteStyle) {
            Box(
                modifier = Modifier
                    .size(134.dp)
                    .smoothBrushBackground(FeaturedCoverShape, FavoritesStarArtBrush),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(64.dp)
                )
            }
        } else {
            ShadowImageWithCache(
                dataLambda = { cover },
                contentDescription = null,
                modifier = Modifier.size(134.dp),
                cornerRadius = 14.dp,
                shadowAlpha = 0f,
                imageQuality = ImageQuality.HIGH
            )
        }
    }
}

@Composable
private fun ArtistRadioCard(
    entry: RadioArtistEntry,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(168.dp)
            .musicPress(onClick)
    ) {
        ShadowImageWithCache(
            dataLambda = { entry.cover },
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            cornerRadius = 18.dp,
            shadowAlpha = 0f,
            imageQuality = ImageQuality.HIGH
        )
        Spacer(Modifier.matchParentSize().smoothBrushBackground(RadioTileShape, ArtistBottomScrim))
        if (isActive) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .smoothColorBackground(SmoothPillShape, Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NowPlayingAudioBars(
                    isActivelyPlaying = isPlaying,
                    color = Color.White,
                    modifier = Modifier.size(width = 13.dp, height = 11.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (isPlaying) "播放中" else "已暂停",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = entry.name,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${entry.count} 首歌曲",
                    color = Color.White.copy(alpha = 0.80f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp)
                )
            }
            RadioPlayButton(isPlaying = isPlaying, size = 34.dp)
        }
    }
}

@Composable
private fun GenreRadioCard(
    entry: RadioGenreEntry,
    brush: Brush,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(156.dp)
            .musicPress(onClick)
            .smoothBrushBackground(RadioTileShape, brush)
            .padding(14.dp)
    ) {
        if (entry.cover != null) {
            ShadowImageWithCache(
                dataLambda = { entry.cover },
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(58.dp),
                cornerRadius = 12.dp,
                shadowAlpha = 0f,
                imageQuality = ImageQuality.LOW
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_tab_radio),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.78f),
            modifier = Modifier.align(Alignment.TopStart).size(18.dp)
        )
        Row(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                Text(
                    text = entry.name,
                    color = Color.White,
                    fontSize = 17.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isActive) (if (isPlaying) "播放中" else "已暂停") else "${entry.count} 首歌曲",
                    color = Color.White.copy(alpha = 0.80f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            RadioPlayButton(isPlaying = isPlaying, size = 34.dp)
        }
    }
}

@Composable
private fun DecadeRadioCard(
    entry: RadioDecadeEntry,
    brush: Brush,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .width(156.dp)
            .height(110.dp)
            .musicPress(onClick)
            .smoothBrushBackground(RadioTileShape, brush)
            .padding(14.dp)
    ) {
        Text(
            text = "${entry.startYear}s",
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.align(Alignment.TopStart)
        )
        Row(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isActive) (if (isPlaying) "播放中" else "已暂停") else "${entry.count} 首歌曲",
                color = Color.White.copy(alpha = 0.80f),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            RadioPlayButton(isPlaying = isPlaying, size = 32.dp)
        }
    }
}

@Composable
private fun RadioPlayButton(
    isPlaying: Boolean,
    size: androidx.compose.ui.unit.Dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .background(Color.White, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "暂停" else "播放",
            tint = Color(0xFF141824),
            modifier = Modifier.size(size * 0.56f)
        )
    }
}
