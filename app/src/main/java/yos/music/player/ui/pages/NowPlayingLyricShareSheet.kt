package yos.music.player.ui.pages

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cormor.overscroll.core.overScrollVertical
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.R
import yos.music.player.code.utils.lrc.LyricCardExporter
import yos.music.player.code.utils.lrc.YosLyricLine
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.widgets.basic.ImageQuality
import yos.music.player.ui.widgets.basic.LocalDialogContainerColor
import yos.music.player.ui.widgets.basic.OptionDialog
import yos.music.player.ui.widgets.basic.ShadowImageWithCache
import yos.music.player.ui.widgets.basic.dialogListFade

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LyricShareSheet(
    entries: List<YosLyricLine>,
    initialIndex: Int,
    music: YosMediaItem?,
    backgroundArtworkUri: Uri?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shareEntries = remember(entries) { entries.filter { it.text.isNotBlank() && !it.isCountdown } }
    val initialTime = entries.getOrNull(initialIndex)?.startMs
    val initialShareIndex = remember(shareEntries, initialTime) {
        shareEntries.indexOfFirst { it.startMs == initialTime }
            .takeIf { it >= 0 }
            ?: shareEntries.indices.firstOrNull()
            ?: -1
    }
    val selected = remember(shareEntries, initialShareIndex) {
        mutableStateOf(if (initialShareIndex >= 0) setOf(initialShareIndex) else emptySet())
    }
    val selectedLines = selected.value.sorted().mapNotNull(shareEntries::getOrNull)
    val saveSuccess = stringResource(R.string.tip_lyric_share_save_success)
    val saveFailed = stringResource(R.string.tip_lyric_share_save_fail)
    val shareFailed = stringResource(R.string.tip_lyric_share_to_fail_desc)
    val working = remember { mutableStateOf(false) }

    suspend fun renderCard() = withContext(Dispatchers.IO) {
        LyricCardExporter.render(
            context = context,
            lines = selectedLines,
            title = music?.title,
            artist = music?.artists,
            artworkUri = music?.thumb,
            includeTranslation = SettingsLibrary.NowPlayingTranslation,
            backgroundArtworkUri = backgroundArtworkUri
        )
    }

    fun share() {
        if (selectedLines.isEmpty() || working.value) return
        scope.launch {
            working.value = true
            runCatching {
                val bitmap = renderCard()
                val intent = try {
                    withContext(Dispatchers.IO) { LyricCardExporter.createShareIntent(context, bitmap) }
                } finally { bitmap.recycle() }
                context.startActivity(Intent.createChooser(intent, context.getString(R.string.lyric_share_to)))
            }.onFailure { Toast.makeText(context, shareFailed, Toast.LENGTH_SHORT).show() }
            working.value = false
        }
    }

    fun save() {
        if (selectedLines.isEmpty() || working.value) return
        scope.launch {
            working.value = true
            runCatching {
                val bitmap = renderCard()
                try {
                    withContext(Dispatchers.IO) { LyricCardExporter.saveToPictures(context, bitmap) }
                } finally { bitmap.recycle() }
            }.onSuccess {
                Toast.makeText(context, saveSuccess, Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, saveFailed, Toast.LENGTH_SHORT).show()
            }
            working.value = false
        }
    }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialShareIndex.coerceAtLeast(0))
    // Remember overflow once observed at rest so a medium-length lyric list that fits fully
    // once expanded to 90% stays expanded instead of immediately bouncing back to 56%.
    val observedOverflow = remember(shareEntries.size) { mutableStateOf(false) }
    val currentlyOverflows = listState.canScrollForward ||
        listState.canScrollBackward ||
        listState.layoutInfo.let { info -> info.totalItemsCount > 0 && info.visibleItemsInfo.size < info.totalItemsCount }
    if (currentlyOverflows && !observedOverflow.value) {
        observedOverflow.value = true
    }
    val canExpandLyrics = observedOverflow.value || currentlyOverflows

    OptionDialog(
        icon = {
            ShadowImageWithCache(
                dataLambda = { music?.thumb }, contentDescription = null,
                modifier = Modifier.size(52.dp), cornerRadius = 6.dp,
                shadowAlpha = 0f, imageQuality = ImageQuality.LOW
            )
        },
        title = stringResource(R.string.lyric_share_title, selected.value.size),
        subTitle = stringResource(R.string.lyric_share_subtitle, selected.value.size),
        horizontalTitle = true,
        contentBottomSpacing = 0.dp,
        bottomContentPadding = 16.dp,
        scrollContent = false,
        restingHeightFraction = 0.56f,
        canExpandContent = canExpandLyrics,
        content = {
            val rowShape = remember { YosRoundedCornerShape(18.dp) }
            val sheetBackground = LocalDialogContainerColor.current
            val listHeight = (LocalConfiguration.current.screenHeightDp - 180)
                .coerceIn(120, 720).dp
            Column(Modifier.fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = listHeight)
                        .dialogListFade(sheetBackground)
                        .overScrollVertical(nestedScrollToParent = false, onlyAfterScroll = true),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 16.dp)
                ) {
                    itemsIndexed(shareEntries, key = { index, _ -> index }, contentType = { _, _ -> "lyric" }) { index, line ->
                        val checked = index in selected.value
                        val foreground = if (checked) Color.White else MaterialTheme.colorScheme.onSurface
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(rowShape)
                                .background(if (checked) yos.music.player.ui.theme.primary else MaterialTheme.colorScheme.onSecondary)
                                .toggleable(
                                    value = checked, enabled = !working.value, role = Role.Checkbox,
                                    onValueChange = { choose ->
                                        selected.value = if (!choose) selected.value - index
                                            else if (selected.value.size < 14) selected.value + index
                                            else selected.value
                                    }
                                )
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Text(line.text, fontSize = 20.sp, lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold, color = foreground)
                            if (SettingsLibrary.NowPlayingTranslation && line.translation.isNotBlank()) {
                                Text(line.translation, fontSize = 13.sp, color = foreground.copy(alpha = 0.65f),
                                    modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val enabled = selected.value.isNotEmpty() && !working.value
                    Surface(
                        modifier = Modifier.weight(1f).clickable(enabled = enabled, onClick = ::save),
                        shape = YosRoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    ) {
                        Text(stringResource(R.string.lyric_share_save), Modifier.padding(15.dp),
                            textAlign = TextAlign.Center)
                    }
                    Surface(
                        modifier = Modifier.weight(1f).clickable(enabled = enabled, onClick = ::share),
                        shape = YosRoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ) {
                        Text(stringResource(R.string.lyric_share_to), Modifier.padding(15.dp),
                            textAlign = TextAlign.Center)
                    }
                }
            }
        },
        onDismissRequest = onDismiss
    )
}
