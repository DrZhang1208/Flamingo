package yos.music.player.ui

import androidx.compose.runtime.Stable
import androidx.navigation.NavController

/*object UI {
    const val HomePage = "HomePage"

    const val Settings = "Settings"

    object Settings {
        const val LyricGetter = "LyricGetter"
    }
}*/

@Stable
interface UI {
    companion object {
        const val HomePage = "HomePage"
        const val Library = "Library"
        const val Search = "Search"

        const val NormalMusic = "NormalMusic"
        const val PlayLists = "PlayLists"
        const val LocalArtists = "LocalArtists"
        const val LocalAlbums = "LocalAlbums"
        const val LocalGenres = "LocalGenres"
        const val LocalDecades = "LocalDecades"
        const val LocalFolders = "LocalFolders"
        const val LocalComposers = "LocalComposers"
        const val ListenStats = "ListenStats"
        const val PlayCountStats = "PlayCountStats"

        const val AlbumInfo = "AlbumInfo"
        const val ArtistInfo = "ArtistInfo"
        const val EditMetadata = "EditMetadata"
        const val Downloads = "Downloads"
        const val DownloadQueue = "DownloadQueue"
    }

    @Stable
    interface Settings {
        companion object {
            const val Main = "Main"
            const val LibraryOverview = "LibraryOverview"

            const val LyricGetter = "LyricGetter"
            const val ExoplayerSetting = "ExoplayerSetting"
            const val About = "About"
            const val MediaCodec = "MediaCodec"

            const val LyricSetting = "LyricSetting"
            const val UserInterfaceSetting = "UserInterfaceSetting"
            const val NotificationSetting = "NotificationSetting"
            const val RemoteServerManagement = "RemoteServerManagement"
            const val RemoteFolderPicker = "RemoteFolderPicker/{serverId}"
            const val DownloadAndCache = "DownloadAndCache"
        }
    }
}


fun NavController.toUI(route: String, data: String? = null) {
    // 过渡未收敛时不重复入栈，避免 pop 途中抢占 navigate 导致 NavHost isPop/zIndex 错乱
    if (!canTransitionNavigate()) return
    // 已在该路由时不再入栈：每次 navigate 都会新建目的地实例并重播进入动画
    // （如多次点击设置按钮，设置页反复滑入）。带参数的路由不适用此判断。
    if (data.isNullOrEmpty() && currentDestination?.route == route) return
    if (data.isNullOrEmpty()) {
        this.navigate(route)
    } else {
        this.navigate(getNavUri(route, data))
    }
}

fun getNavUri(route: String, data: String? = null): String {
    return if (data == null) {
        route
    } else {
        "$route/$data"
    }
}