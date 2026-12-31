package yos.music.player.code.utils.player

import kotlinx.coroutines.Job
import kotlin.random.Random

/** A queued UI update must still belong to an active refresh when it executes. */
internal fun postPlaybackUpdate(job: Job, post: (() -> Unit) -> Unit, update: () -> Unit) {
    post { if (job.isActive) update() }
}

/** The player index distinguishes repeated occurrences of the same URI. */
internal inline fun <T, K> playbackIndex(
    queue: List<T>, preferred: Int?, current: K, key: (T) -> K
): Int {
    if (preferred != null && preferred in queue.indices && key(queue[preferred]) == current) return preferred
    return queue.indexOfFirst { key(it) == current }
}

/**
 * The natural queue is cyclic. When starting on a later occurrence of the same
 * URI, make it the first occurrence in the persisted source too. Unique songs
 * keep the existing source by reference, including the common long-list case.
 */
internal inline fun <T, K> shuffleSource(queue: List<T>, index: Int, key: (T) -> K): List<T> {
    if (index !in 1 until queue.size) return queue
    val current = key(queue[index])
    for (i in 0 until index) {
        if (key(queue[i]) == current) {
            val tailSize = queue.size - index
            return List(queue.size) { offset ->
                queue[if (offset < tailSize) offset + index else offset - tailSize]
            }
        }
    }
    return queue
}

/** Room decodes a repeated URI once. Match by occurrence, never by object identity. */
internal inline fun <T, K> naturalQueueIndex(
    queue: List<T>, source: List<T>, index: Int, key: (T) -> K
): Int {
    if (index !in queue.indices) return -1
    if (source === queue) return index
    val current = key(queue[index])
    var occurrence = 0
    for (i in 0 until index) if (key(queue[i]) == current) occurrence++
    var first = -1
    for (i in source.indices) {
        if (key(source[i]) != current) continue
        if (first == -1) first = i
        if (occurrence-- == 0) return i
    }
    return first // Legacy queues may have discarded some duplicates.
}

/** Skip only the active occurrence. A user can explicitly queue the same song twice. */
internal fun <T, K> playbackTail(
    queue: List<T>, source: List<T>?, current: K, shuffled: Boolean, preferred: Int? = null,
    key: (T) -> K
): List<T> {
    val ordered = if (shuffled) queue else source ?: queue
    val index = playbackIndex(ordered, preferred, current, key)
    if (!shuffled && index < 0) return ordered
    val tail = ArrayList<T>(ordered.size)
    if (shuffled) {
        ordered.forEachIndexed { i, item -> if (i != index) tail.add(item) }
        tail.shuffle()
    } else {
        for (i in index + 1 until ordered.size) tail.add(ordered[i])
        for (i in 0 until index) tail.add(ordered[i])
    }
    return tail
}

internal data class RestoredNaturalQueue<T>(
    val queue: List<T>,
    val currentIndex: Int,
    val prefix: List<T>,
    val suffix: List<T>
)

/**
 * Restore the original queue order when turning shuffle off, keeping the
 * active track at its natural index instead of rotating it to position 0.
 */
internal inline fun <T, K> restoreNaturalQueue(
    queue: List<T>,
    source: List<T>,
    index: Int,
    key: (T) -> K
): RestoredNaturalQueue<T> {
    val current = queue[index]
    val natural = naturalQueueIndex(queue, source, index, key)
    if (natural !in source.indices) {
        return RestoredNaturalQueue(
            queue = listOf(current) + source,
            currentIndex = 0,
            prefix = emptyList(),
            suffix = source
        )
    }
    val restored = if (source[natural] === current) source else {
        source.toMutableList().apply { this[natural] = current }
    }
    return RestoredNaturalQueue(
        queue = restored,
        currentIndex = natural,
        prefix = restored.subList(0, natural),
        suffix = restored.subList(natural + 1, restored.size)
    )
}

/** Choose uniformly without allocating a filtered copy of the library on every skip. */
internal inline fun <T> pickUnplayed(
    songs: List<T>, random: Random = Random.Default, played: (T) -> Boolean
): T? {
    if (songs.isEmpty()) return null
    repeat(8) {
        val candidate = songs.random(random)
        if (!played(candidate)) return candidate
    }
    var choice: T? = null
    var count = 0
    for (song in songs) {
        if (!played(song) && random.nextInt(++count) == 0) choice = song
    }
    return choice
}

internal fun <T> moveListItem(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex == toIndex || fromIndex !in list.indices || toIndex !in list.indices) return list
    val copy = list.toMutableList()
    val item = copy.removeAt(fromIndex)
    copy.add(toIndex, item)
    return copy
}

internal fun <T> removeListItem(list: List<T>, index: Int): List<T> {
    if (index !in list.indices) return list
    val copy = list.toMutableList()
    copy.removeAt(index)
    return copy
}

internal fun <T> clearAfterIndex(list: List<T>, currentIndex: Int): List<T> {
    if (currentIndex < 0 || currentIndex >= list.lastIndex) return list
    return list.subList(0, currentIndex + 1).toList()
}

/**
 * Prevents an older background scan failure or pending snapshot from overwriting
 * metadata that was already extracted (e.g. during active playback).
 */
internal fun shouldAcceptMetadataStatus(currentStatus: String?, incomingStatus: String?): Boolean {
    if (currentStatus == "COMPLETE" && incomingStatus != "COMPLETE") return false
    return true
}

/**
 * Replaces matching entries in [list] by key while preserving order and duplicate rows.
 * Returns the original [list] reference unchanged when nothing changed so Compose
 * `referentialEqualityPolicy()` observers avoid redundant recompositions.
 */
internal inline fun <T, K> replaceItemsByKey(
    list: List<T>,
    updatesByKey: Map<K, T>,
    keyOf: (T) -> K?,
    shouldReplace: (current: T, incoming: T) -> Boolean = { current, incoming -> current != incoming }
): List<T> {
    if (list.isEmpty() || updatesByKey.isEmpty()) return list
    var copy: MutableList<T>? = null
    for (i in list.indices) {
        val current = list[i]
        val key = keyOf(current) ?: continue
        val incoming = updatesByKey[key] ?: continue
        if (!shouldReplace(current, incoming)) continue
        if (copy == null) copy = list.toMutableList()
        copy[i] = incoming
    }
    return copy ?: list
}
