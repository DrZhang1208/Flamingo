package yos.music.player.ui.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import yos.music.player.R
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.utils.lrc.YosMediaEvent
import yos.music.player.code.utils.lrc.YosUIConfig
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.objects.NowPlayingLyricState
import yos.music.player.ui.widgets.LyricSeekPreviewState
import yos.music.player.ui.widgets.YosLyricView
import yos.music.player.ui.widgets.basic.YosWrapper

@Composable
internal fun Lyric(
    lyricState: () -> NowPlayingLyricState,
    weightLambda: () -> Boolean,
    onViewportInsetChanged: (Int) -> Unit,
    compactWindow: Boolean = false,
    splitWindow: Boolean = false,
    insetsHandled: Boolean = false,
    translationLambda: () -> Boolean,
    romajiLambda: () -> Boolean = { true },
    seekPreviewState: LyricSeekPreviewState,
    shouldRenderContent: Boolean,
    showMiniPlayer: () -> Boolean,
    userScrollEnabled: Boolean = true,
    renderActive: Boolean = true,
    onLineLongPress: (Int) -> Unit,
    onBackClick: () -> Unit,
    topInsetDp: Dp? = null
) = YosWrapper {

    val context = LocalContext.current


    Column(
        Modifier
            .fillMaxSize()
    ) {
        YosWrapper {

            // Measure the fixed spacer, not global bounds inside the animated layer.
            // Graphics-layer motion need not dispatch another layout callback.
            // onSizeChanged 必须在最外层：挂到 windowInsetsPadding 内层只报 height()
            // 的值、少一个状态栏 inset，lyricsTop 比歌词视口真实顶部矮一截，
            // 顶部 32dp 渐变整段落进空白垫高层——遮罩永远不可见。
            val topSpace = if (insetsHandled) Modifier.height(16.dp)
            else if (topInsetDp != null) Modifier.padding(top = topInsetDp)
                .height(if (splitWindow) 16.dp else if (compactWindow) 94.dp else 110.dp)
            else Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top))
                .height(if (splitWindow) 16.dp else if (compactWindow) 94.dp else 110.dp)
            Spacer(modifier = Modifier.onSizeChanged { onViewportInsetChanged(it.height) }.then(topSpace))

            // 歌词控件较重，首次打开播放页时延后到展开动画结束后再初始化；
            // 若用户直接切到歌词页，则立即渲染，避免和页面展开动画争主线程。
            if (shouldRenderContent) {
                YosLyricView(
                    lyricStateLambda = lyricState,
                    liveTimeLambda = {
                        (mediaControl?.currentPosition ?: 0).toInt()
                    },
                    userScrollEnabled = userScrollEnabled,
                    interactionEnabled = userScrollEnabled,
                    renderActive = renderActive,
                    mediaEvent = object : YosMediaEvent {
                        override fun onSeek(position: Int) {
                            mediaControl?.seekTo(position.toLong())
                        }
                    },
                    translationLambda = translationLambda,
                    romajiLambda = romajiLambda,
                    seekPreviewState = seekPreviewState,
                    blurLambda = {
                        SettingsLibrary.LyricBlurEffect
                    },
                    uiConfig = YosUIConfig(
                        noLrcText = stringResource(id = R.string.tip_no_lyrics),
                        mainTextSize = SettingsLibrary.LyricFontSize,
                        subTextSize = SettingsLibrary.TranslationFontSize
                    ),
                    weightLambda = weightLambda,
                    modifier = Modifier,
                    onLineLongPress = onLineLongPress,
                    onBackClick = onBackClick
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}
