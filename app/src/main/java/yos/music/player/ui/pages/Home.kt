package yos.music.player.ui.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import yos.music.player.R
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.ui.UI
import yos.music.player.ui.pages.library.LibraryRef
import yos.music.player.ui.toUI
import yos.music.player.ui.widgets.basic.Title

@Composable
fun Home(navController: NavController) {
    val songs = MusicLibrary.songs
    val stats = if (SettingsLibrary.ListenHistory) rememberListenStatsUiData() else null
    val recent = stats?.recentSongs.orEmpty()
    // A first launch or disabled history can still show playable library artwork.
    // Only read the visible preview, never group or sort the entire catalog here.
    val preview = remember(LibraryRef(songs), recent.isEmpty()) {
        if (recent.isEmpty()) songs.take(12) else emptyList()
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
            item("home_quick") { HomeQuickEntries(navController, songs, stats) }
            if (stats != null && stats.recentAlbums.isNotEmpty()) {
                item("home_albums") {
                    MusicSectionTitle(stringResource(R.string.listen_stats_recent_albums))
                    TopAlbumRow(navController, stats.recentAlbums, showPlays = false)
                }
            }
            item("home_songs") {
                MusicSectionTitle(stringResource(if (recent.isEmpty()) R.string.home_recommend_subtitle
                    else R.string.listen_stats_recent_songs))
                HomeSongsSection(navController, recent.ifEmpty { preview })
            }
        }
        if (stats != null) {
            item("home_stats") { HomeListenStatsCard(navController, stats) }
        }
    }
}
