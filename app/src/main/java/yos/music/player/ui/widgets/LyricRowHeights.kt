package yos.music.player.ui.widgets

/**
 * A Fenwick tree of deviations from the estimated height. Unmeasured rows need
 * no initialization. Measuring one row, including a changing countdown, updates
 * just its ancestors. Both prefix queries and viewport searches take O(log n).
 */
internal class LyricRowHeights(private val estimate: Int) {
    private var changes = IntArray(0)
    private var sums = LongArray(1)
    val size: Int get() = changes.size

    fun resize(count: Int) {
        if (count == size) return
        val retained = minOf(count, size)
        changes = changes.copyOf(count)
        sums = LongArray(count + 1)
        for (index in 0 until retained) {
            val delta = changes[index]
            if (delta != 0) add(index, delta)
        }
    }

    fun height(index: Int): Int = estimate + (changes.getOrNull(index) ?: 0)

    fun update(index: Int, height: Int) {
        val change = height - estimate
        val delta = change - changes[index]
        if (delta == 0) return
        changes[index] = change
        add(index, delta)
    }

    private fun add(index: Int, delta: Int) {
        var node = index + 1
        while (node < sums.size) {
            sums[node] += delta.toLong()
            node += node and -node
        }
    }

    fun top(index: Int): Float {
        var node = index.coerceIn(0, size)
        var offset = index.coerceAtLeast(0).toLong() * estimate
        while (node > 0) {
            offset += sums[node]
            node -= node and -node
        }
        return offset.toFloat()
    }

    /** Number of rows ending before y, optionally including rows ending exactly at y. */
    fun rowsBefore(y: Float, inclusive: Boolean = false): Int {
        var step = Integer.highestOneBit(size)
        var count = 0
        var change = 0L
        while (step != 0) {
            val candidate = count + step
            if (candidate <= size) {
                val delta = change + sums[candidate]
                val bottom = (candidate.toLong() * estimate + delta).toFloat()
                if (bottom < y || (inclusive && bottom == y)) {
                    count = candidate
                    change = delta
                }
            }
            step = step ushr 1
        }
        return count
    }
}
