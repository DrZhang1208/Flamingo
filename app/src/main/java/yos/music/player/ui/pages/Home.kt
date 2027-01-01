package yos.music.player.ui.pages

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.data.libraries.FavPlayListLibrary
import yos.music.player.data.libraries.ListenStatsLibrary
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.LibraryListKind
import yos.music.player.data.objects.LibraryObject
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.Title

@Composable
fun Home(navController: NavController) {
    val songs = MusicLibrary.songs
    val favorites = FavPlayListLibrary.favPlayList
    val historyEnabled = SettingsLibrary.ListenHistory
    val stats = if (historyEnabled) rememberListenStatsUiData() else null
    val statsLoading = historyEnabled && stats == null
    LaunchedEffect(stats, LibraryRef(songs), LibraryRef(favorites)) {
        val s = stats ?: return@LaunchedEffect
        delay(400L)
        prewarmDefaultReplayPeriodStats(s, songs, favorites)
    }
    val recent = stats?.recentSongs.orEmpty()
    val scope = rememberCoroutineScope()
    val recentTitle = stringResource(R.string.listen_stats_recent_songs)
    // A first launch or disabled history can still show playable library artwork.
    // Only read the visible preview, never group or sort the entire catalog here.
    val preview = remember(LibraryRef(songs), recent.isEmpty(), statsLoading) {
        if (!statsLoading && recent.isEmpty()) songs.take(12) else emptyList()
    }
    Title(title = stringResource(R.string.page_home_title)) {
        if (songs.isEmpty()) {
            item("home_empty") {
                MusicEmptyState(
                    text = stringResource(R.string.tip_no_song),
                    action = stringResource(R.string.mine_add_source)
                ) { navController.toUI(UI.Settings.RemoteServerManagement) }
            }
        } else {
            item("home_for_you") {
                MusicSectionTitle(stringResource(R.string.home_for_you_title))
                HomeForYouCarousel(navController, songs, stats)
            }
            if (statsLoading) {
                item("home_albums_skeleton") {
                    HomeAlbumRowSkeleton()
                }
                item("home_songs_skeleton") {
                    HomeSongRowsSkeleton()
                }
            } else {
                if (stats != null && stats.recentAlbums.isNotEmpty()) {
                    item("home_albums") {
                        MusicSectionTitle(stringResource(R.string.listen_stats_recent_albums)) {
                            navController.toUI(UI.LocalAlbums)
                        }
                        TopAlbumRow(navController, stats.recentAlbums, showPlays = false)
                    }
                }
                item("home_songs") {
                    MusicSectionTitle(
                        text = stringResource(
                            if (recent.isEmpty()) R.string.home_recommend_subtitle
                            else R.string.listen_stats_recent_songs
                        ),
                        onClick = if (recent.isNotEmpty()) {
                            {
                                scope.launch {
                                    val tracks = withContext(Dispatchers.Default) {
                                        val uris = ListenStatsLibrary.getRecentUris(200)
                                        if (uris.isEmpty()) emptyList() else {
                                            val byUri = MusicLibrary.indexSongs(MusicLibrary.songs)
                                            uris.mapNotNull { byUri[Uri.parse(it)] }
                                        }
                                    }
                                    LibraryObject.setTargetListWithTitle(recentTitle, tracks, LibraryListKind.RECENT_PLAYED)
                                    navController.toUI(UI.NormalMusic)
                                }
                            }
                        } else null
                    )
                    HomeSongsSection(navController, recent.ifEmpty { preview })
                }
            }
        }
        if (stats != null) {
            item("home_stats") { HomeListenStatsCard(navController, stats) }
        }
    }
}
