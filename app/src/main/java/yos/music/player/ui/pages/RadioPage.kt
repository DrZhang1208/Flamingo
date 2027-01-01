package yos.music.player.ui.pages

import android.os.Build
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.cormor.overscroll.core.overScrollHorizontal
import com.cormor.overscroll.core.rememberOverscrollController
import com.cormor.overscroll.core.rememberOverscrollFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.liquidglass.SmoothPillShape
import yos.music.liquidglass.addSuperellipseRoundRect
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
import kotlin.math.min
import kotlin.math.roundToInt

private val FeaturedStationCardShape = YosRoundedCornerShape(22.dp)
private val FeaturedCoverShape = YosRoundedCornerShape(16.dp)
private val RadioTileShape = YosRoundedCornerShape(18.dp)

private enum class FeaturedArtworkKind { WANDER, FAVORITES }

private data class MeshPalette(
    val baseTop: Color,
    val baseBottom: Color,
    val orbTopRight: Color,
    val orbBottomLeft: Color,
    val accentOrb: Color = Color.Transparent
)

private val WanderCardPalette = MeshPalette(
    baseTop = Color(0xFF262447),
    baseBottom = Color(0xFF14182D),
    orbTopRight = Color(0xFF6B3AA8).copy(alpha = 0.55f),
    orbBottomLeft = Color(0xFF244D85).copy(alpha = 0.42f),
    accentOrb = Color(0xFFDB2777).copy(alpha = 0.22f)
)
private val FavoritesCardPalette = MeshPalette(
    baseTop = Color(0xFF46192C),
    baseBottom = Color(0xFF1D1018),
    orbTopRight = Color(0xFFBE2F56).copy(alpha = 0.55f),
    orbBottomLeft = Color(0xFF7C1F43).copy(alpha = 0.40f),
    accentOrb = Color(0xFFFF6B6B).copy(alpha = 0.20f)
)

private val WanderArtPalette = MeshPalette(
    baseTop = Color(0xFFFF2D55),
    baseBottom = Color(0xFF3B44F6),
    orbTopRight = Color(0xFFE879F9).copy(alpha = 0.78f),
    orbBottomLeft = Color(0xFF38BDF8).copy(alpha = 0.70f),
    accentOrb = Color(0xFFFF6B8B).copy(alpha = 0.65f)
)
private val FavoritesArtPalette = MeshPalette(
    baseTop = Color(0xFFFA233B),
    baseBottom = Color(0xFF9D174D),
    orbTopRight = Color(0xFFFF8A65).copy(alpha = 0.80f),
    orbBottomLeft = Color(0xFFEC4899).copy(alpha = 0.70f),
    accentOrb = Color(0xFFFDA4AF).copy(alpha = 0.52f)
)

private val ArtistBottomScrim = Brush.verticalGradient(
    0.32f to Color.Transparent,
    0.72f to Color.Black.copy(alpha = 0.54f),
    1f to Color.Black.copy(alpha = 0.80f)
)

private val GenrePalettes: List<MeshPalette> = listOf(
    MeshPalette(
        baseTop = Color(0xFFE63757),
        baseBottom = Color(0xFF8B163B),
        orbTopRight = Color(0xFFFF85A1).copy(alpha = 0.68f),
        orbBottomLeft = Color(0xFF5D1132).copy(alpha = 0.55f),
        accentOrb = Color(0xFFFF6B4A).copy(alpha = 0.36f)
    ),
    MeshPalette(
        baseTop = Color(0xFF2B6DF5),
        baseBottom = Color(0xFF152A6E),
        orbTopRight = Color(0xFF56CCF2).copy(alpha = 0.62f),
        orbBottomLeft = Color(0xFF1E3A8A).copy(alpha = 0.55f),
        accentOrb = Color(0xFF818CF8).copy(alpha = 0.42f)
    ),
    MeshPalette(
        baseTop = Color(0xFF8247F5),
        baseBottom = Color(0xFF361A78),
        orbTopRight = Color(0xFFE879F9).copy(alpha = 0.58f),
        orbBottomLeft = Color(0xFF4C1D95).copy(alpha = 0.52f),
        accentOrb = Color(0xFF60A5FA).copy(alpha = 0.34f)
    ),
    MeshPalette(
        baseTop = Color(0xFF0E9E8E),
        baseBottom = Color(0xFF093A40),
        orbTopRight = Color(0xFF5EEAD4).copy(alpha = 0.56f),
        orbBottomLeft = Color(0xFF0E7490).copy(alpha = 0.52f),
        accentOrb = Color(0xFF34D399).copy(alpha = 0.30f)
    ),
    MeshPalette(
        baseTop = Color(0xFFEA7A17),
        baseBottom = Color(0xFF7D2E0C),
        orbTopRight = Color(0xFFFCD34D).copy(alpha = 0.58f),
        orbBottomLeft = Color(0xFFB91C1C).copy(alpha = 0.42f),
        accentOrb = Color(0xFFFB7185).copy(alpha = 0.34f)
    ),
    MeshPalette(
        baseTop = Color(0xFFD9267B),
        baseBottom = Color(0xFF651348),
        orbTopRight = Color(0xFFF472B6).copy(alpha = 0.64f),
        orbBottomLeft = Color(0xFF581C87).copy(alpha = 0.50f),
        accentOrb = Color(0xFFFB923C).copy(alpha = 0.32f)
    ),
    MeshPalette(
        baseTop = Color(0xFF4353E8),
        baseBottom = Color(0xFF1A2060),
        orbTopRight = Color(0xFF22D3EE).copy(alpha = 0.54f),
        orbBottomLeft = Color(0xFF4F46E5).copy(alpha = 0.50f),
        accentOrb = Color(0xFFA78BFA).copy(alpha = 0.40f)
    ),
    MeshPalette(
        baseTop = Color(0xFFC8284B),
        baseBottom = Color(0xFF58132B),
        orbTopRight = Color(0xFFFB7185).copy(alpha = 0.60f),
        orbBottomLeft = Color(0xFF6B21A8).copy(alpha = 0.45f),
        accentOrb = Color(0xFFF59E0B).copy(alpha = 0.28f)
    )
)

private val DecadePalettes: List<MeshPalette> = listOf(
    MeshPalette(
        baseTop = Color(0xFF27344E),
        baseBottom = Color(0xFF121826),
        orbTopRight = Color(0xFF3B82F6).copy(alpha = 0.36f),
        orbBottomLeft = Color(0xFF1E293B).copy(alpha = 0.50f),
        accentOrb = Color(0xFF38BDF8).copy(alpha = 0.18f)
    ),
    MeshPalette(
        baseTop = Color(0xFF3E2B52),
        baseBottom = Color(0xFF1B1226),
        orbTopRight = Color(0xFFA855F7).copy(alpha = 0.34f),
        orbBottomLeft = Color(0xFF312E81).copy(alpha = 0.40f),
        accentOrb = Color(0xFFEC4899).copy(alpha = 0.20f)
    ),
    MeshPalette(
        baseTop = Color(0xFF1E4046),
        baseBottom = Color(0xFF0E1F22),
        orbTopRight = Color(0xFF14B8A6).copy(alpha = 0.34f),
        orbBottomLeft = Color(0xFF0F766E).copy(alpha = 0.30f),
        accentOrb = Color(0xFF2DD4BF).copy(alpha = 0.16f)
    ),
    MeshPalette(
        baseTop = Color(0xFF4D3226),
        baseBottom = Color(0xFF221510),
        orbTopRight = Color(0xFFF59E0B).copy(alpha = 0.32f),
        orbBottomLeft = Color(0xFF7C2D12).copy(alpha = 0.38f),
        accentOrb = Color(0xFFFB923C).copy(alpha = 0.18f)
    )
)

private data class RadioArtworkCacheKey(
    val tag: String,
    val widthPx: Int,
    val heightPx: Int,
    val layoutDirection: LayoutDirection
)

// Cache baked static radio card bitmaps (max 16 MB) so scrolling performs a single drawImage blit
// instead of double superellipse clipPath + 4 layered gradient shaders per card per frame.
private val RadioArtworkBitmapCache = object : LruCache<RadioArtworkCacheKey, ImageBitmap>(16 * 1024) {
    override fun sizeOf(key: RadioArtworkCacheKey, value: ImageBitmap): Int =
        (value.width * value.height * 4 / 1024).coerceAtLeast(1)
}

private fun getOrBakeRadioArtwork(
    tag: String,
    size: Size,
    density: Density,
    layoutDirection: LayoutDirection,
    drawContent: DrawScope.() -> Unit
): ImageBitmap {
    val wPx = size.width.roundToInt().coerceAtLeast(1)
    val hPx = size.height.roundToInt().coerceAtLeast(1)
    val key = RadioArtworkCacheKey(tag, wPx, hPx, layoutDirection)
    synchronized(RadioArtworkBitmapCache) {
        RadioArtworkBitmapCache.get(key)?.let { return it }
    }
    val bitmap = ImageBitmap(wPx, hPx, ImageBitmapConfig.Argb8888)
    val canvas = Canvas(bitmap)
    CanvasDrawScope().draw(
        density = density,
        layoutDirection = layoutDirection,
        canvas = canvas,
        size = Size(wPx.toFloat(), hPx.toFloat()),
        block = drawContent
    )
    synchronized(RadioArtworkBitmapCache) {
        RadioArtworkBitmapCache.put(key, bitmap)
    }
    return bitmap
}

private fun Modifier.cachedRadioArtwork(
    tag: String,
    drawContent: DrawScope.() -> Unit
): Modifier = drawWithCache {
    if (size.width < 1f || size.height < 1f) {
        return@drawWithCache onDrawBehind {}
    }
    val bitmap = getOrBakeRadioArtwork(
        tag = tag,
        size = size,
        density = this,
        layoutDirection = layoutDirection,
        drawContent = drawContent
    )
    val dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
    onDrawBehind {
        drawImage(image = bitmap, dstSize = dstSize)
    }
}

private fun DrawScope.drawMeshGradientCard(
    shape: Shape,
    palette: MeshPalette,
    subtleRim: Boolean = true,
    overlay: (DrawScope.() -> Unit)? = null
) {
    val w = size.width
    val h = size.height
    val outline = shape.createOutline(size, layoutDirection, this)
    val outlinePath = (outline as? Outline.Generic)?.path
    val base = Brush.linearGradient(
        colors = listOf(palette.baseTop, palette.baseBottom),
        start = Offset(0f, 0f),
        end = Offset(w, h)
    )
    val orb1 = Brush.radialGradient(
        colors = listOf(palette.orbTopRight, Color.Transparent),
        center = Offset(w * 0.86f, h * 0.18f),
        radius = min(w, h) * 0.92f
    )
    val orb2 = Brush.radialGradient(
        colors = listOf(palette.orbBottomLeft, Color.Transparent),
        center = Offset(w * 0.16f, h * 0.92f),
        radius = min(w, h) * 0.88f
    )
    val orb3 = if (palette.accentOrb.alpha > 0f) {
        Brush.radialGradient(
            colors = listOf(palette.accentOrb, Color.Transparent),
            center = Offset(w * 0.56f, h * 0.62f),
            radius = min(w, h) * 0.72f
        )
    } else null
    val rimStroke = if (subtleRim) Stroke(width = 1.dp.toPx()) else null
    val rimBrush = if (subtleRim) {
        Brush.verticalGradient(
            colors = listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.03f)),
            startY = 0f,
            endY = h
        )
    } else null

    if (outlinePath != null) {
        clipPath(outlinePath) {
            drawRect(base)
            drawRect(orb1)
            drawRect(orb2)
            if (orb3 != null) drawRect(orb3)
            overlay?.invoke(this)
            if (rimBrush != null && rimStroke != null) {
                drawPath(outlinePath, brush = rimBrush, style = rimStroke)
            }
        }
    } else {
        drawOutline(outline = outline, brush = base)
        drawOutline(outline = outline, brush = orb1)
        drawOutline(outline = outline, brush = orb2)
        if (orb3 != null) drawOutline(outline = outline, brush = orb3)
        overlay?.invoke(this)
        if (rimBrush != null && rimStroke != null) {
            drawOutline(outline = outline, brush = rimBrush, style = rimStroke)
        }
    }
}

private fun DrawScope.drawGenreMotif(motifIndex: Int) {
    val w = size.width
    val h = size.height
    val motif = ((motifIndex % 4) + 4) % 4
    when (motif) {
        0 -> {
            val center = Offset(w * 0.84f, h * 0.22f)
            val r1 = w * 0.16f
            val r2 = w * 0.28f
            val r3 = w * 0.41f
            val strokeThin = Stroke(width = 2.dp.toPx())
            val strokeMid = Stroke(width = 3.dp.toPx())
            drawCircle(Color.White.copy(alpha = 0.18f), radius = w * 0.06f, center = center)
            drawCircle(Color.White.copy(alpha = 0.16f), radius = r1, center = center, style = strokeMid)
            drawCircle(Color.White.copy(alpha = 0.12f), radius = r2, center = center, style = strokeThin)
            drawCircle(Color.White.copy(alpha = 0.08f), radius = r3, center = center, style = strokeThin)
        }
        1 -> {
            val barW = 7.dp.toPx()
            val gap = 5.dp.toPx()
            val startX = w - 16.dp.toPx() - (5 * barW + 4 * gap)
            val heights = floatArrayOf(0.20f, 0.34f, 0.46f, 0.28f, 0.18f)
            val alphas = floatArrayOf(0.12f, 0.18f, 0.22f, 0.16f, 0.12f)
            val baseline = h * 0.56f
            val radiusPx = barW * 0.5f
            val barPath = Path()
            for (i in heights.indices) {
                val bh = h * heights[i]
                val left = startX + i * (barW + gap)
                val top = baseline - bh
                barPath.reset()
                barPath.addSuperellipseRoundRect(Rect(left, top, left + barW, baseline), radiusPx)
                drawPath(path = barPath, color = Color.White.copy(alpha = alphas[i]))
            }
        }
        2 -> {
            val center = Offset(w * 0.88f, h * 0.20f)
            val stroke1 = Stroke(width = 12.dp.toPx())
            val stroke2 = Stroke(width = 4.dp.toPx())
            val stroke3 = Stroke(width = 2.dp.toPx())
            drawCircle(Color.White.copy(alpha = 0.11f), radius = w * 0.22f, center = center, style = stroke1)
            drawCircle(Color.White.copy(alpha = 0.16f), radius = w * 0.35f, center = center, style = stroke2)
            drawCircle(Color.White.copy(alpha = 0.10f), radius = w * 0.46f, center = center, style = stroke3)
        }
        else -> {
            val stroke = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
            val alphas = floatArrayOf(0.20f, 0.15f, 0.10f)
            for (i in alphas.indices) {
                val yBase = h * (0.20f + i * 0.11f)
                val amp = h * (0.09f - i * 0.015f)
                val path = Path().apply {
                    moveTo(w * 0.28f, yBase)
                    cubicTo(
                        w * 0.48f, yBase - amp * 1.4f,
                        w * 0.66f, yBase + amp * 1.5f,
                        w * 1.04f, yBase - amp * 0.6f
                    )
                }
                drawPath(path, color = Color.White.copy(alpha = alphas[i]), style = stroke)
            }
        }
    }
}

private fun DrawScope.drawDecadeWatermark(watermark: String) {
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(20, 255, 255, 255)
        textSize = 64.sp.toPx()
        textAlign = android.graphics.Paint.Align.RIGHT
        typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 900, false)
        } else {
            android.graphics.Typeface.DEFAULT_BOLD
        }
    }
    val fm = paint.fontMetrics
    val x = size.width - 10.dp.toPx()
    val y = -fm.top - 4.dp.toPx()
    drawContext.canvas.nativeCanvas.drawText(watermark, x, y, paint)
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
                                artworkKind = FeaturedArtworkKind.WANDER,
                                cardPalette = WanderCardPalette,
                                isActive = activeStation?.id == wanderStation.id,
                                isPlaying = activeStation?.id == wanderStation.id && isActivelyPlaying,
                                modifier = Modifier.weight(1f),
                                onClick = { triggerStation(wanderStation) }
                            )
                            FeaturedStationCard(
                                title = favStation.title,
                                subtitle = favSubtitle,
                                artworkKind = FeaturedArtworkKind.FAVORITES,
                                cardPalette = FavoritesCardPalette,
                                isActive = activeStation?.id == favStation.id,
                                isPlaying = activeStation?.id == favStation.id && isActivelyPlaying,
                                modifier = Modifier.weight(1f),
                                onClick = { triggerStation(favStation) }
                            )
                        }
                    } else {
                        val cardWidth = (available - 18.dp).coerceIn(256.dp, 336.dp)
                        val rowState = rememberTransitionListState(nestedCount = 2)
                        val rowOverscroll = rememberOverscrollController()
                        LazyRow(
                            state = rowState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .overScrollHorizontal(controller = rowOverscroll, nestedScrollToParent = false),
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            flingBehavior = rememberOverscrollFlingBehavior(controller = rowOverscroll) { rowState }
                        ) {
                            item("featured_wander") {
                                FeaturedStationCard(
                                    title = wanderStation.title,
                                    subtitle = wanderStation.subtitle,
                                    artworkKind = FeaturedArtworkKind.WANDER,
                                    cardPalette = WanderCardPalette,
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
                                    artworkKind = FeaturedArtworkKind.FAVORITES,
                                    cardPalette = FavoritesCardPalette,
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
                    val rowOverscroll = rememberOverscrollController()
                    LazyRow(
                        state = rowState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .overScrollHorizontal(controller = rowOverscroll, nestedScrollToParent = false),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberOverscrollFlingBehavior(controller = rowOverscroll) { rowState }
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
                    val rowOverscroll = rememberOverscrollController()
                    LazyRow(
                        state = rowState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .overScrollHorizontal(controller = rowOverscroll, nestedScrollToParent = false),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberOverscrollFlingBehavior(controller = rowOverscroll) { rowState }
                    ) {
                        itemsIndexed(
                            resolvedCatalog.genres,
                            key = { _, entry -> "radio_genre_${entry.name}" },
                            contentType = { _, _ -> "radio_genre" }
                        ) { index, entry ->
                            val station = RadioStation.Genre(entry.name, entry.count)
                            val isActive = activeStation?.id == station.id
                            val paletteIndex = index % GenrePalettes.size
                            GenreRadioCard(
                                entry = entry,
                                paletteIndex = paletteIndex,
                                palette = GenrePalettes[paletteIndex],
                                motifIndex = index,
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
                    val rowOverscroll = rememberOverscrollController()
                    LazyRow(
                        state = rowState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .overScrollHorizontal(controller = rowOverscroll, nestedScrollToParent = false),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp + endInset),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        flingBehavior = rememberOverscrollFlingBehavior(controller = rowOverscroll) { rowState }
                    ) {
                        itemsIndexed(
                            resolvedCatalog.decades,
                            key = { _, entry -> "radio_decade_${entry.startYear}" },
                            contentType = { _, _ -> "radio_decade" }
                        ) { index, entry ->
                            val station = RadioStation.Decade(entry.startYear, entry.count)
                            val isActive = activeStation?.id == station.id
                            val paletteIndex = index % DecadePalettes.size
                            DecadeRadioCard(
                                entry = entry,
                                paletteIndex = paletteIndex,
                                palette = DecadePalettes[paletteIndex],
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
    artworkKind: FeaturedArtworkKind,
    cardPalette: MeshPalette,
    isActive: Boolean,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .height(170.dp)
            .musicPress(onClick)
            .cachedRadioArtwork("featured_card_${artworkKind.name}") {
                drawMeshGradientCard(FeaturedStationCardShape, cardPalette, subtleRim = true)
            }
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

        FeaturedStationArtwork(kind = artworkKind)
    }
}

@Composable
private fun FeaturedStationArtwork(kind: FeaturedArtworkKind) {
    val palette = if (kind == FeaturedArtworkKind.WANDER) WanderArtPalette else FavoritesArtPalette
    Box(
        modifier = Modifier
            .size(134.dp)
            .cachedRadioArtwork("featured_art_${kind.name}") {
                drawMeshGradientCard(FeaturedCoverShape, palette, subtleRim = true) {
                    val center = Offset(size.width * 0.5f, size.height * 0.5f)
                    val minDim = min(size.width, size.height)
                    val glow = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = 0.24f), Color.Transparent),
                        center = center,
                        radius = minDim * 0.44f
                    )
                    val stroke = Stroke(width = 1.5.dp.toPx())
                    drawCircle(brush = glow, radius = minDim * 0.44f, center = center)
                    drawCircle(
                        color = Color.White.copy(alpha = 0.22f),
                        radius = minDim * 0.24f,
                        center = center,
                        style = stroke
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.13f),
                        radius = minDim * 0.36f,
                        center = center,
                        style = stroke
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.07f),
                        radius = minDim * 0.48f,
                        center = center,
                        style = stroke
                    )
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (kind == FeaturedArtworkKind.WANDER) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(Color.White.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tab_radio),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(46.dp)
                )
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(58.dp)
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
        Spacer(
            Modifier
                .matchParentSize()
                .cachedRadioArtwork("artist_bottom_scrim") {
                    val outline = RadioTileShape.createOutline(size, layoutDirection, this)
                    drawOutline(outline = outline, brush = ArtistBottomScrim)
                }
        )
        if (isActive) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .background(Color.Black.copy(alpha = 0.45f), SmoothPillShape)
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
    paletteIndex: Int,
    palette: MeshPalette,
    motifIndex: Int,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val motif = ((motifIndex % 4) + 4) % 4
    Box(
        modifier = Modifier
            .size(156.dp)
            .musicPress(onClick)
            .cachedRadioArtwork("genre_${paletteIndex}_$motif") {
                drawMeshGradientCard(RadioTileShape, palette, subtleRim = true) {
                    drawGenreMotif(motif)
                }
            }
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.align(Alignment.TopStart),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_tab_radio),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.size(17.dp)
            )
            if (isActive) {
                Spacer(Modifier.width(6.dp))
                NowPlayingAudioBars(
                    isActivelyPlaying = isPlaying,
                    color = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(width = 13.dp, height = 11.dp)
                )
            }
        }
        Row(
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(Modifier.weight(1f).padding(end = 6.dp)) {
                Text(
                    text = entry.name,
                    color = Color.White,
                    fontSize = 19.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isActive) (if (isPlaying) "播放中" else "已暂停") else "${entry.count} 首歌曲",
                    color = Color.White.copy(alpha = 0.84f),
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
    paletteIndex: Int,
    palette: MeshPalette,
    isActive: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    val watermark = remember(entry.startYear) {
        (entry.startYear % 100).toString().padStart(2, '0')
    }
    Box(
        modifier = Modifier
            .width(156.dp)
            .height(110.dp)
            .musicPress(onClick)
            .cachedRadioArtwork("decade_${paletteIndex}_$watermark") {
                drawMeshGradientCard(RadioTileShape, palette, subtleRim = true) {
                    drawDecadeWatermark(watermark)
                }
            }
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
    size: Dp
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
