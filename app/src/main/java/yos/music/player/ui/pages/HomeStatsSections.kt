package yos.music.player.ui.pages

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.cormor.overscroll.core.overScrollHorizontal
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.MediaController
import yos.music.player.code.utils.player.FadeExo.fadePause
import yos.music.player.code.utils.player.FadeExo.fadePlay
import yos.music.player.code.utils.player.RadioStation
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.artistsName
import yos.music.player.data.libraries.defaultArtistsName
import yos.music.player.data.libraries.defaultTitle
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.data.objects.MediaViewModelObject
import yos.music.player.ui.LocalTransitionWork
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.pages.settings.SettingsChevron
import yos.music.player.ui.rememberTransitionListState
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.SongMenuIcon
import yos.music.player.ui.widgets.basic.Title

private val HomeCardShape = YosRoundedCornerShape(16.dp)
private val ForYouCardShape = YosRoundedCornerShape(18.dp)
private val SectionTitleShape = YosRoundedCornerShape(10.dp)
private val ForYouBottomScrim = Brush.verticalGradient(
    0.28f to Color.Transparent,
    0.68f to Color.Black.copy(alpha = 0.56f),
    1f to Color.Black.copy(alpha = 0.84f)
)
private val ForYouFavoriteFallbackBrush = Brush.linearGradient(
    colors = listOf(Color(0xFFFF2D55), Color(0xFFFF6482)),
    start = Offset.Zero,
    end = Offset.Infinite
)
private val ForYouDefaultFallbackBrush = Brush.linearGradient(
    colors = listOf(Color(0xFF3A3F58), Color(0xFF1D2030)),
    start = Offset.Zero,
    end = Offset.Infinite
)

private val MusicPressLayer = Modifier.graphicsLayer()

// Isolate press zoom into its own RenderNode so releasing a card on a scrolled
// list never invalidates Title's backdrop source or progressive blur overlay.
internal fun Modifier.musicPress(onClick: () -> Unit): Modifier =
    this.then(MusicPressLayer)
        .clickable(interactionSource = null, indication = MusicPress, role = Role.Button, onClick = onClick)

private data object MusicPress : IndicationNodeFactory {
    private val spec = spring<Float>(dampingRatio = 0.86f, stiffness = 720f)

    override fun create(interactionSource: InteractionSource): Modifier.Node =
        object : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
            private lateinit var zoom: Animatable<Float, *>

            override fun onAttach() {
                zoom = Animatable(1f)
                coroutineScope.launch {
                    interactionSource.interactions.filterIsInstance<PressInteraction>().collectLatest { press ->
                        if (press is PressInteraction.Press) {
                            zoom.animateTo(0.955f, spec)
                        } else {
                            val transitionWork = currentValueOf(LocalTransitionWork)
                            if (transitionWork == null) {
                                zoom.animateTo(1f, spec)
                            } else if (transitionWork.moving) {
                                zoom.snapTo(1f)
                            } else {
                                coroutineScope {
                                    val animJob = launch { zoom.animateTo(1f, spec) }
                                    val watchJob = launch {
                                        snapshotFlow { transitionWork.moving }.first { it }
                                        animJob.cancel()
                                    }
                                    animJob.join()
                                    watchJob.cancel()
                                }
                                if (zoom.value != 1f) zoom.snapTo(1f)
                            }
                        }
                    }
                }
            }

            override fun ContentDrawScope.draw() {
                val factor = zoom.value
                if (factor == 1f) drawContent()
                else scale(factor) { this@draw.drawContent() }
            }
        }
}

internal fun Modifier.transitionSafePressHighlight(
    enabled: Boolean = true,
    tint: Color = Color.Gray.copy(alpha = 0.14f),
    shape: Shape = RectangleShape,
    onClick: () -> Unit
): Modifier = this.then(MusicPressLayer).clickable(
    interactionSource = null,
    indication = TransitionSafeHighlight(tint, shape),
    enabled = enabled,
    role = Role.Button,
    onClick = onClick
)

private class TransitionSafeHighlight(
    private val tint: Color,
    private val shape: Shape = RectangleShape
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): Modifier.Node =
        object : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {
            private lateinit var alphaAnim: Animatable<Float, *>
            private var cachedSize: Size = Size.Unspecified
            private var cachedLayoutDirection: LayoutDirection? = null
            private var cachedOutline: Outline? = null

            override fun onAttach() {
                alphaAnim = Animatable(0f)
                coroutineScope.launch {
                    interactionSource.interactions.filterIsInstance<PressInteraction>().collectLatest { press ->
                        if (press is PressInteraction.Press) {
                            alphaAnim.animateTo(1f, tween(durationMillis = 60))
                        } else {
                            val transitionWork = currentValueOf(LocalTransitionWork)
                            if (transitionWork == null) {
                                alphaAnim.animateTo(0f, tween(durationMillis = 140))
                            } else if (transitionWork.moving) {
                                alphaAnim.snapTo(0f)
                            } else {
                                coroutineScope {
                                    val animJob = launch { alphaAnim.animateTo(0f, tween(durationMillis = 140)) }
                                    val watchJob = launch {
                                        snapshotFlow { transitionWork.moving }.first { it }
                                        animJob.cancel()
                                    }
                                    animJob.join()
                                    watchJob.cancel()
                                }
                                if (alphaAnim.value != 0f) alphaAnim.snapTo(0f)
                            }
                        }
                    }
                }
            }

            override fun ContentDrawScope.draw() {
                drawContent()
                val a = alphaAnim.value
                if (a > 0.001f) {
                    val color = tint.copy(alpha = tint.alpha * a)
                    if (shape === RectangleShape) {
                        drawRect(color)
                    } else {
                        val outline = cachedOutline?.takeIf {
                            cachedSize == size && cachedLayoutDirection == layoutDirection
                        } ?: shape.createOutline(size, layoutDirection, this).also {
                            cachedSize = size
                            cachedLayoutDirection = layoutDirection
                            cachedOutline = it
                        }
                        drawOutline(outline = outline, color = color)
                    }
                }
            }
        }

    override fun equals(other: Any?): Boolean =
        other is TransitionSafeHighlight && other.tint == tint && other.shape == shape

    override fun hashCode(): Int = 31 * tint.hashCode() + shape.hashCode()
}

@Composable
internal fun MusicSectionTitle(text: String, onClick: (() -> Unit)? = null) {
    val paddingModifier = Modifier.padding(
        start = 20.dp,
        end = 20.dp + LocalLandscapeEndInset.current,
        top = 24.dp,
        bottom = 10.dp
    )
    if (onClick == null) {
        Text(
            text = text, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp,
            modifier = paddingModifier.semantics { heading() }
        )
    } else {
        Row(
            modifier = paddingModifier
                .clip(SectionTitleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 26.sp,
                modifier = Modifier.semantics { heading() }
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp).size(22.dp)
            )
        }
    }
}

@Composable
internal fun MusicEmptyState(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current,
            top = 34.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(painterResource(R.drawable.ic_library_link_icon_songs), null, Modifier.size(72.dp),
            tint = MaterialTheme.colorScheme.primary)
        Text(text, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) TextButton(onClick = onAction) {
            Text(action, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
    }
}

private enum class ForYouKind { WANDER, FAVORITES, UNPLAYED, RECENT_ADDED, SHUFFLE }

private data class ForYouCardModel(
    val kind: ForYouKind,
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val cover: Uri?
)

private fun pickDistinctCover(
    candidates: Iterable<YosMediaItem>,
    used: MutableSet<Uri>
): Uri? {
    var fallback: Uri? = null
    for (song in candidates) {
        val thumb = song.thumb ?: continue
        if (fallback == null) fallback = thumb
        if (used.add(thumb)) return thumb
    }
    return fallback
}

private class ForYouCacheKey(
    val songs: List<YosMediaItem>,
    val favSize: Int,
    val countVersion: Long,
    val topSongUri: Uri?
) {
    override fun equals(other: Any?): Boolean =
        other is ForYouCacheKey && songs === other.songs && favSize == other.favSize &&
            countVersion == other.countVersion && topSongUri == other.topSongUri
    override fun hashCode(): Int =
        31 * (31 * (31 * System.identityHashCode(songs) + favSize) + countVersion.hashCode()) + (topSongUri?.hashCode() ?: 0)
}

@Volatile private var forYouCache: Pair<ForYouCacheKey, List<ForYouCardModel>>? = null

private fun computeForYouCards(
    songs: List<YosMediaItem>,
    favList: List<YosMediaItem>,
    stats: ListenStatsUiData?
): List<ForYouCardModel> {
    val playCounts = MusicLibrary.getPlayCountSnapshot()
    val used = HashSet<Uri>()
    val result = ArrayList<ForYouCardModel>(5)

    // Single O(N) pass to resolve unplayed cover/presence, newest added cover, and fallback covers.
    var hasUnplayed = false
    var newestDate = Long.MIN_VALUE
    var newestCover: Uri? = null
    val unplayedCandidates = ArrayList<Uri>(8)
    var firstCover: Uri? = null
    var lastCover: Uri? = null
    for (song in songs) {
        val thumb = song.thumb
        val plays = song.uri?.toString()?.let { playCounts[it] } ?: 0
        if (plays == 0) {
            hasUnplayed = true
            if (thumb != null && unplayedCandidates.size < 8) unplayedCandidates.add(thumb)
        }
        if (thumb != null) {
            if (firstCover == null) firstCover = thumb
            lastCover = thumb
            val date = song.addDate ?: 0L
            if (date >= newestDate) {
                newestDate = date
                newestCover = thumb
            }
        }
    }

    fun takeDistinct(vararg uris: Uri?): Uri? {
        var fallback: Uri? = null
        for (u in uris) {
            if (u == null) continue
            if (fallback == null) fallback = u
            if (used.add(u)) return u
        }
        return fallback
    }

    val topSongCover = stats?.topSongsAll?.firstOrNull { it.song.thumb != null }?.song?.thumb
    result.add(
        ForYouCardModel(
            kind = ForYouKind.WANDER,
            eyebrow = "曲库电台",
            title = "私人漫游",
            subtitle = "从你的资料库连续播放",
            cover = takeDistinct(topSongCover, firstCover)
        )
    )

    val favCover = if (favList.isNotEmpty()) pickDistinctCover(favList, used) else null
    result.add(
        ForYouCardModel(
            kind = ForYouKind.FAVORITES,
            eyebrow = "喜爱歌曲",
            title = "我的收藏",
            subtitle = "${favList.size} 首歌曲",
            cover = favCover
        )
    )

    if (hasUnplayed) {
        val unplayedCover = unplayedCandidates.firstOrNull { used.add(it) } ?: unplayedCandidates.firstOrNull()
        result.add(
            ForYouCardModel(
                kind = ForYouKind.UNPLAYED,
                eyebrow = "新发现",
                title = "尚未播放",
                subtitle = "听听还没放过的歌",
                cover = unplayedCover
            )
        )
    }

    result.add(
        ForYouCardModel(
            kind = ForYouKind.RECENT_ADDED,
            eyebrow = "来自资料库",
            title = "最近添加",
            subtitle = "新加入的单曲与专辑",
            cover = takeDistinct(newestCover, lastCover, firstCover)
        )
    )

    val shuffleCover = songs.asReversed().firstNotNullOfOrNull { s ->
        s.thumb?.takeIf { used.add(it) }
    } ?: lastCover ?: firstCover
    result.add(
        ForYouCardModel(
            kind = ForYouKind.SHUFFLE,
            eyebrow = "全部曲库",
            title = "随机畅听",
            subtitle = "${songs.size} 首歌曲",
            cover = shuffleCover
        )
    )
    return result
}

internal suspend fun prewarmHomeForYouCards(
    songs: List<YosMediaItem>,
    favList: List<YosMediaItem>,
    stats: ListenStatsUiData?
) {
    if (songs.isEmpty()) return
    val topSongUri = stats?.topSongsAll?.firstOrNull()?.song?.uri
    val cacheKey = ForYouCacheKey(songs, favList.size, MusicLibrary.playCountVersion, topSongUri)
    if (forYouCache?.first == cacheKey) return
    val computed = withContext(Dispatchers.Default) {
        computeForYouCards(songs, favList, stats)
    }
    forYouCache = cacheKey to computed
}

private val SkeletonBarShape = YosRoundedCornerShape(8.dp)
private val SkeletonTitleShape = YosRoundedCornerShape(10.dp)

@Composable
private fun HomeSkeletonBlock(
    modifier: Modifier,
    shape: Shape = HomeCardShape
) {
    val fill = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    Spacer(modifier.background(fill, shape))
}

@Composable
private fun HomeForYouRowSkeleton() {
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardSize: Dp = if (maxWidth >= 680.dp) 192.dp else 172.dp
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp + endInset),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            HomeSkeletonBlock(Modifier.size(cardSize), ForYouCardShape)
            HomeSkeletonBlock(Modifier.size(cardSize), ForYouCardShape)
        }
    }
}

@Composable
internal fun HomeAlbumRowSkeleton() {
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardSize: Dp = if (maxWidth >= 680.dp) 152.dp else 136.dp
        Column {
            HomeSkeletonBlock(
                Modifier
                    .padding(start = 20.dp, end = 20.dp + endInset, top = 24.dp, bottom = 10.dp)
                    .width(128.dp)
                    .height(24.dp),
                SkeletonTitleShape
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp + endInset),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                repeat(3) {
                    Column(Modifier.width(cardSize)) {
                        HomeSkeletonBlock(Modifier.size(cardSize), HomeCardShape)
                        HomeSkeletonBlock(
                            Modifier.padding(top = 8.dp).fillMaxWidth(0.75f).height(14.dp),
                            SkeletonBarShape
                        )
                        HomeSkeletonBlock(
                            Modifier.padding(top = 5.dp).fillMaxWidth(0.5f).height(12.dp),
                            SkeletonBarShape
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeSongRowsSkeleton() {
    val endInset = LocalLandscapeEndInset.current
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + endInset)) {
        HomeSkeletonBlock(
            Modifier.padding(top = 24.dp, bottom = 10.dp).width(96.dp).height(24.dp),
            SkeletonTitleShape
        )
        repeat(4) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HomeSkeletonBlock(Modifier.size(48.dp), YosRoundedCornerShape(10.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    HomeSkeletonBlock(Modifier.fillMaxWidth(0.58f).height(15.dp), SkeletonBarShape)
                    HomeSkeletonBlock(
                        Modifier.padding(top = 6.dp).fillMaxWidth(0.36f).height(12.dp),
                        SkeletonBarShape
                    )
                }
            }
        }
    }
}

@Composable
internal fun HomeLoadingSkeleton() {
    Title(title = stringResource(R.string.page_home_title)) {
        item("home_skeleton_for_you") {
            HomeSkeletonBlock(
                Modifier.padding(start = 20.dp, top = 24.dp, bottom = 10.dp).width(96.dp).height(24.dp),
                SkeletonTitleShape
            )
            HomeForYouRowSkeleton()
        }
        item("home_skeleton_albums") {
            HomeAlbumRowSkeleton()
        }
        item("home_skeleton_songs") {
            HomeSongRowsSkeleton()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeForYouCarousel(
    navController: NavController,
    songs: List<YosMediaItem>,
    stats: ListenStatsUiData?
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val favList = FavPlayListLibrary.favPlayList
    val activeStation = if (MediaController.wanderMode.value) MediaController.activeRadioStation.value else null
    val isActivelyPlaying = MediaViewModelObject.isPlaying.value
    val topSongUri = stats?.topSongsAll?.firstOrNull()?.song?.uri
    val playCountVersion = MusicLibrary.playCountVersion
    val cacheKey = remember(LibraryRef(songs), favList.size, playCountVersion, topSongUri) {
        ForYouCacheKey(songs, favList.size, playCountVersion, topSongUri)
    }
    val cachedCards = forYouCache?.takeIf { it.first == cacheKey }?.second

    val cards by produceState<List<ForYouCardModel>>(
        initialValue = cachedCards.orEmpty(),
        key1 = cacheKey
    ) {
        if (cachedCards != null) {
            value = cachedCards
            return@produceState
        }
        val computed = withContext(Dispatchers.Default) {
            computeForYouCards(songs, favList, stats)
        }
        forYouCache = cacheKey to computed
        value = computed
    }

    fun toggleRadio(station: RadioStation) {
        if (activeStation?.id == station.id) {
            val player = MediaController.commandPlayer()
            if (isActivelyPlaying || MediaViewModelObject.isBuffering.value) player?.fadePause()
            else player?.fadePlay()
            return
        }
        scope.launch(Dispatchers.IO) {
            val started = MediaController.startRadio(station)
            if (!started) {
                withContext(Dispatchers.Main) {
                    val msg = if (station is RadioStation.Favorites) "还没有收藏歌曲" else "暂无可播放的歌曲"
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun openList(title: String, kind: LibraryListKind, load: () -> List<YosMediaItem>) {
        scope.launch {
            val tracks = withContext(Dispatchers.Default) { load() }
            LibraryObject.setTargetListWithTitle(title, tracks, kind)
            navController.toUI(UI.NormalMusic)
        }
    }

    fun handleCardClick(kind: ForYouKind) {
        when (kind) {
            ForYouKind.WANDER -> toggleRadio(RadioStation.PersonalWander)
            ForYouKind.FAVORITES -> {
                LibraryObject.setTargetListWithTitle(
                    context.getString(R.string.page_library_playlists_fav_title),
                    emptyList(),
                    LibraryListKind.PLAYLIST
                )
                navController.toUI(UI.NormalMusic)
            }
            ForYouKind.UNPLAYED -> openList("尚未播放", LibraryListKind.UNPLAYED) {
                MusicLibrary.songs.filter { MusicLibrary.getPlayCount(it.uri) == 0 }
            }
            ForYouKind.RECENT_ADDED -> openList(
                context.getString(R.string.home_quick_recent_added),
                LibraryListKind.RECENT_ADDED
            ) {
                MusicLibrary.songs.sortedByDescending { it.addDate ?: 0L }
            }
            ForYouKind.SHUFFLE -> scope.launch(Dispatchers.IO) {
                val all = MusicLibrary.songs
                if (all.isNotEmpty()) {
                    val shuffled = all.shuffled()
                    MediaController.prepare(shuffled.first(), shuffled, queueIndex = 0)
                }
            }
        }
    }

    fun handlePlayClick(kind: ForYouKind) {
        when (kind) {
            ForYouKind.WANDER -> toggleRadio(RadioStation.PersonalWander)
            ForYouKind.FAVORITES -> toggleRadio(RadioStation.Favorites)
            ForYouKind.UNPLAYED -> scope.launch(Dispatchers.IO) {
                val unplayed = MusicLibrary.songs.filter { MusicLibrary.getPlayCount(it.uri) == 0 }
                if (unplayed.isNotEmpty()) {
                    val shuffled = unplayed.shuffled()
                    MediaController.prepare(shuffled.first(), shuffled, queueIndex = 0)
                }
            }
            ForYouKind.RECENT_ADDED -> scope.launch(Dispatchers.IO) {
                val recentAdded = MusicLibrary.songs.sortedByDescending { it.addDate ?: 0L }
                if (recentAdded.isNotEmpty()) {
                    MediaController.prepare(recentAdded.first(), recentAdded, queueIndex = 0)
                }
            }
            ForYouKind.SHUFFLE -> scope.launch(Dispatchers.IO) {
                val all = MusicLibrary.songs
                if (all.isNotEmpty()) {
                    val shuffled = all.shuffled()
                    MediaController.prepare(shuffled.first(), shuffled, queueIndex = 0)
                }
            }
        }
    }

    if (cards.isEmpty()) {
        HomeForYouRowSkeleton()
        return
    }
    val endInset = LocalLandscapeEndInset.current
    val listState = rememberTransitionListState(nestedCount = 3)
    val overscroll = rememberOverscrollController()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cardSize: Dp = if (maxWidth >= 680.dp) 192.dp else 172.dp
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { listState }
        ) {
            itemsIndexed(cards, key = { _, card -> card.kind.name }, contentType = { _, _ -> "for_you_card" }) { _, card ->
                val isStationPlaying = when (card.kind) {
                    ForYouKind.WANDER -> activeStation?.id == RadioStation.PersonalWander.id && isActivelyPlaying
                    ForYouKind.FAVORITES -> activeStation?.id == RadioStation.Favorites.id && isActivelyPlaying
                    else -> false
                }
                ForYouCard(
                    card = card,
                    size = cardSize,
                    isPlaying = isStationPlaying,
                    onCardClick = { handleCardClick(card.kind) },
                    onPlayClick = { handlePlayClick(card.kind) }
                )
            }
        }
    }
}

@Composable
private fun ForYouCard(
    card: ForYouCardModel,
    size: Dp,
    isPlaying: Boolean,
    onCardClick: () -> Unit,
    onPlayClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .musicPress(onCardClick)
    ) {
        if (card.cover != null) {
            ShadowImageWithCache(
                dataLambda = { card.cover },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 18.dp,
                shadowAlpha = 0f,
                imageQuality = ImageQuality.HIGH
            )
        } else {
            val fallbackBrush = if (card.kind == ForYouKind.FAVORITES) ForYouFavoriteFallbackBrush
            else ForYouDefaultFallbackBrush
            Spacer(
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val outline = ForYouCardShape.createOutline(this@drawWithCache.size, layoutDirection, this)
                        onDrawBehind {
                            drawOutline(outline = outline, brush = fallbackBrush)
                        }
                    }
            )
            if (card.kind == ForYouKind.FAVORITES) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = 42.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(62.dp)
                    )
                }
            }
        }

        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val outline = ForYouCardShape.createOutline(this@drawWithCache.size, layoutDirection, this)
                    onDrawBehind {
                        drawOutline(outline = outline, brush = ForYouBottomScrim)
                    }
                }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(start = 13.dp, end = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = card.eyebrow,
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = card.title,
                    color = Color.White,
                    fontSize = 18.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = card.subtitle,
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable(onClick = onPlayClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = Color(0xFF1A1A1A),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
internal fun HomeListenStatsCard(navController: NavController, stats: ListenStatsUiData) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current, top = 24.dp, bottom = 10.dp)
            .musicPress { navController.toUI(UI.ListenStats) }
            .background(MaterialTheme.colorScheme.surfaceVariant, HomeCardShape)
            .padding(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                stringResource(R.string.listen_stats_title),
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() }
            )
            SettingsChevron()
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                AnimatedListenDurationText(stats.totalDurationMs, fontSize = 26.sp)
                Text(
                    stringResource(
                        R.string.listen_stats_week_and_plays,
                        formatHoursMinutes(LocalContext.current, stats.weekDurationMs),
                        stats.weekPlays
                    ),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            ListenBarsChart(stats.weekDaily, Modifier.width(104.dp), barHeight = 46.dp, barWidth = 8.dp, animate = false)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeSongsSection(navController: NavController, songs: List<YosMediaItem>) {
    if (songs.isEmpty()) return
    val scope = rememberCoroutineScope()
    val columns = remember(songs) { songs.chunked(3) }
    val listState = rememberTransitionListState(nestedCount = 3)
    val overscroll = rememberOverscrollController()
    val endInset = LocalLandscapeEndInset.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Measure the actual content pane, including when a rail or cutout
        // occupies one side of a narrow landscape window.
        val available = (maxWidth - 40.dp - endInset).coerceAtLeast(1.dp)
        val visible = (available / 286.dp).toInt().coerceIn(1, 4)
        val peek = if (columns.size > visible) 22.dp else 0.dp
        val columnWidth = (available - 20.dp * (visible - 1) - peek).coerceAtLeast(1.dp) / visible
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .overScrollHorizontal(controller = overscroll, nestedScrollToParent = false),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            flingBehavior = rememberOverscrollFlingBehavior(controller = overscroll) { listState }
        ) {
            itemsIndexed(columns, key = { i, _ -> i }, contentType = { _, _ -> "recent_column" }) { i, column ->
                Column(Modifier.width(columnWidth).heightIn(min = 66.dp * minOf(3, songs.size))) {
                    column.forEachIndexed { row, song ->
                        RecentSongItem(song, navController) {
                            scope.launch(Dispatchers.IO) {
                                MediaController.prepare(song, songs, queueIndex = i * 3 + row)
                            }
                        }
                        if (row < column.lastIndex) {
                            Spacer(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 64.dp)
                                    .height(0.5.dp)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentSongItem(song: YosMediaItem, navController: NavController, onClick: () -> Unit) {
    val isPlaying by remember(song.uri) {
        derivedStateOf { song.uri != null && MediaController.musicPlaying.value?.uri == song.uri }
    }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(66.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShadowImageWithCache(
            dataLambda = { song.thumb }, contentDescription = null,
            modifier = Modifier.size(52.dp), cornerRadius = 10.dp,
            shadowAlpha = 0f, imageQuality = ImageQuality.LOW
        )
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 4.dp)) {
            Text(
                text = song.title ?: defaultTitle, fontSize = 16.sp, lineHeight = 20.sp,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) colors.primary else colors.onSurface
            )
            Text(
                text = song.artistsName ?: defaultArtistsName, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant
            )
        }
        SongMenuIcon(music = song, navController = navController)
    }
}
