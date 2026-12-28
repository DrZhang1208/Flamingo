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
