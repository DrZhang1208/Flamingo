package yos.music.player.ui.widgets.basic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.promeg.pinyinhelper.Pinyin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.code.utils.others.Vibrator
import yos.music.player.ui.theme.LocalLandscapeEndInset
import yos.music.player.ui.theme.YosRoundedCornerShape
import java.util.Locale

private val INDEX_LETTERS = ('A'..'Z').toList() + '#'

internal fun indexLetterOf(text: String?): Char {
    val first = text?.trim()?.firstOrNull() ?: return '#'
    val mapped = if (first.code < 128) first.toString() else Pinyin.toPinyin(first)
    val ch = mapped.firstOrNull()?.uppercaseChar() ?: '#'
    return if (ch in 'A'..'Z') ch else '#'
}

internal fun <T> buildAlphabetIndexMap(
    items: List<T>,
    labelOf: (T) -> String?
): Map<Char, Int> {
    val map = LinkedHashMap<Char, Int>()
    for ((index, item) in items.withIndex()) {
        val letter = indexLetterOf(labelOf(item))
        if (letter !in map) map[letter] = index
    }
    return map
}

private data class AlphabetIndexCacheKey(
    val listIdentity: Int,
    val size: Int,
    val salt: Any?
)

private object AlphabetIndexMapCache {
    private val lock = Any()
    private val lru = LinkedHashMap<AlphabetIndexCacheKey, Map<Char, Int>>(8, 0.75f, true)

    fun get(key: AlphabetIndexCacheKey): Map<Char, Int>? = synchronized(lock) { lru[key] }

    fun put(key: AlphabetIndexCacheKey, value: Map<Char, Int>) = synchronized(lock) {
        lru[key] = value
        while (lru.size > 8) {
            val eldest = lru.entries.iterator()
            if (eldest.hasNext()) {
                eldest.next()
                eldest.remove()
            } else break
        }
    }
}

internal fun <T> prewarmAlphabetIndexMap(
    items: List<T>,
    keySalt: Any? = null,
    labelOf: (T) -> String?
) {
    if (items.size < 24) return
    val key = AlphabetIndexCacheKey(System.identityHashCode(items), items.size, keySalt)
    if (AlphabetIndexMapCache.get(key) != null) return
    AlphabetIndexMapCache.put(key, buildAlphabetIndexMap(items, labelOf))
}

@Composable
internal fun <T> rememberAlphabetIndexMap(
    items: List<T>,
    enabled: Boolean,
    keySalt: Any? = null,
    labelOf: (T) -> String?
): Map<Char, Int> {
    if (!enabled || items.isEmpty()) return emptyMap()
    val key = remember(System.identityHashCode(items), items.size, keySalt) {
        AlphabetIndexCacheKey(System.identityHashCode(items), items.size, keySalt)
    }
    val cached = AlphabetIndexMapCache.get(key)
    val result by produceState(initialValue = cached.orEmpty(), key1 = key) {
        if (cached != null) {
            value = cached
            return@produceState
        }
        val computed = withContext(Dispatchers.Default) {
            buildAlphabetIndexMap(items, labelOf)
        }
        AlphabetIndexMapCache.put(key, computed)
        value = computed
    }
    return result
}

@Composable
fun BoxScope.AlphabetIndexBar(
    sections: Map<Char, Int>,
    listState: LazyListState,
    headerItemCount: Int,
    modifier: Modifier = Modifier
) {
    if (sections.size < 2) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var railHeightPx by remember { mutableIntStateOf(1) }
    var activeLetter by remember { mutableStateOf<Char?>(null) }

    fun letterAt(y: Float): Char {
        val fraction = (y / railHeightPx.coerceAtLeast(1)).coerceIn(0f, 0.999f)
        return INDEX_LETTERS[(fraction * INDEX_LETTERS.size).toInt().coerceIn(0, INDEX_LETTERS.lastIndex)]
    }

    fun jumpTo(letter: Char) {
        val target = sections[letter] ?: return
        if (activeLetter != letter) {
            activeLetter = letter
            Vibrator.click(context)
            scope.launch {
                listState.scrollToItem(headerItemCount + target)
            }
        }
    }

    val endInset = LocalLandscapeEndInset.current

    Column(
        modifier = modifier
            .align(Alignment.CenterEnd)
            .padding(top = 110.dp, bottom = 152.dp, end = 2.dp + endInset)
            .width(22.dp)
            .fillMaxHeight(0.76f)
            .onSizeChanged { railHeightPx = it.height }
            .pointerInput(sections, headerItemCount) {
                detectTapGestures { offset ->
                    val letter = letterAt(offset.y)
                    if (letter in sections) {
                        jumpTo(letter)
                    }
                    activeLetter = null
                }
            }
            .pointerInput(sections, headerItemCount) {
                detectVerticalDragGestures(
                    onDragStart = { offset -> jumpTo(letterAt(offset.y)) },
                    onVerticalDrag = { change, _ ->
                        change.consume()
                        jumpTo(letterAt(change.position.y))
                    },
                    onDragEnd = { activeLetter = null },
                    onDragCancel = { activeLetter = null }
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        val primary = MaterialTheme.colorScheme.primary
        val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        val available = MaterialTheme.colorScheme.onSurfaceVariant
        for (letter in INDEX_LETTERS) {
            val present = letter in sections
            val selected = activeLetter == letter
            Text(
                text = letter.toString(),
                fontSize = 9.5.sp,
                lineHeight = 10.sp,
                fontWeight = if (selected || present) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    selected -> primary
                    present -> available
                    else -> muted
                }
            )
        }
    }

    AnimatedVisibility(
        visible = activeLetter != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(end = 36.dp + endInset)
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(YosRoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = activeLetter?.toString().orEmpty(),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}
