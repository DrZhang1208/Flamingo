package yos.music.player.ui.pages.settings.audio.exoPlayer

import android.media.MediaCodecList
import android.media.MediaCodecInfo
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import yos.music.player.R
import yos.music.player.ui.pages.settings.backOr
import yos.music.player.ui.pages.settings.DefaultItem
import yos.music.player.ui.pages.settings.SettingBackground
import yos.music.player.ui.widgets.basic.Title
import yos.music.player.ui.widgets.basic.yosRoundColumn

@Composable
fun MediaCodec(navController: NavController, onBack: (() -> Unit)? = null) =
    SettingBackground {
        val codecInfos = produceState<List<MediaCodecInfo>>(emptyList()) {
            value = withContext(Dispatchers.IO) {
                MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder }
            }
        }
        Title(title = stringResource(id = R.string.settings_audio_exoplayer_support_mediacodec),
            onBack = {
                navController.backOr(onBack)
            },
            content = {
                yosRoundColumn {
                    itemsIndexed(
                        codecInfos.value,
                        key = { _, codec -> codec.name }/*,
                        contentType = { it.name }*/
                    ) { index, it ->
                        DefaultItem(
                            title = it.supportedTypes.joinToString(", "),
                            onClick = null,
                            desc = it.name
                        )

                        key(index) {
                            val needDivider = index < codecInfos.value.size - 1
                            if (needDivider) {
                                yos.music.player.ui.pages.settings.Divider()
                            }
                        }
                    }
                }
            }
        )
    }
