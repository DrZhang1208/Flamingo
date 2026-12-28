package yos.music.player.data.libraries

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One search session per ordered source. Only completed searches enter the prefix stack. */
internal class LibrarySearch<T>(
    private val source: List<T>,
    private val matches: (T, String) -> Boolean
) {
    private val history = ArrayDeque<Pair<String, List<T>>>()
    private var retainedSize = 0L

    suspend fun filter(query: String): List<T> {
        if (query.isEmpty()) return source
        while (history.isNotEmpty()) {
            val (prefix, rows) = history.last()
            if (query.equals(prefix, ignoreCase = true)) return rows
            if (query.startsWith(prefix, ignoreCase = true)) break
            retainedSize -= history.removeLast().second.size
        }
        val base = history.lastOrNull()?.second ?: source
        val context = currentCoroutineContext()
        val result = ArrayList<T>()
        base.forEachIndexed { index, row ->
            if (index % 256 == 0) context.ensureActive()
            if (matches(row, query)) result.add(row)
        }
        context.ensureActive()
        val rows = if (result.size == base.size) base else result
        history.addLast(query to rows)
        retainedSize += rows.size
        while (history.size > 8 || retainedSize > 2L * source.size) {
            retainedSize -= history.removeFirst().second.size
        }
        return rows
    }
}

internal fun matchesSong(song: YosMediaItem, query: String): Boolean {
    if ((song.title ?: defaultTitle).contains(query, ignoreCase = true)) return true
    return (song.artists ?: defaultArtistsName).containsArtist(query)
}
