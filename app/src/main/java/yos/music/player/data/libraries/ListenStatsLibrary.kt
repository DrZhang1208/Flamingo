package yos.music.player.data.libraries

import androidx.annotation.Keep
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.google.gson.reflect.TypeToken
import com.tencent.mmkv.MMKV
import yos.music.player.SharedGson
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 听歌统计库：聆听时长、最近播放、每日聆听分布。
 *
 * 数据通过独立的 MMKV 实例持久化，遵循 MusicLibrary 的 Gson+MMKV 模式：
 * - history：最近 300 条有效播放记录、近 9 天的单曲和小时计数，以及累计小时计数。
 * - duration：每首歌的累计聆听毫秒数（真实聆听的墙钟时间，倍速不放大）。
 * - daily：按天的聆听毫秒数，用于最近 7 天分布图与"本周"统计。
 *
 * 所有统计记录均受 SettingsLibrary.ListenHistory 控制（与播放次数一致）。
 */
@Stable
object ListenStatsLibrary {

    /** 一次有效播放记录 */
    @Keep
    @Stable
    data class ListenRecord(val uri: String, val timestamp: Long)

    @Keep
    data class ListenStatsBackup(
        val history: List<ListenRecord> = emptyList(),
        val durations: Map<String, Long> = emptyMap(),
        val daily: Map<String, Long> = emptyMap()
    )

    private const val mmkvID = "yos_listen_stats"
    private const val legacyHistoryKey = "listen_history"
    private const val historyKey = "listen_history_v2"
    private const val durationKey = "listen_duration"
    private const val dailyKey = "listen_daily"
    private const val dailyUriKey = "listen_daily_uri"

    private const val MAX_HISTORY = 300
    private const val MAX_DAILY_DAYS = 366
    private const val MAX_DAILY_URI_DAYS = 9
    private const val FLUSH_INTERVAL_MS = 15_000L

    /** 数据版本号，UI 读取后即可在数据变更时重组 */
    var version by mutableIntStateOf(0)
        private set

    private val lock = Any()
    private val gson get() = SharedGson
    private val mmkv by lazy { MMKV.mmkvWithID(mmkvID) }
    // 兼容 minSdk 23（ThreadLocal.withInitial 需 API 26+）
    private val dayKeyFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }

    private class PlayDay(
        val counts: MutableMap<String, Int> = mutableMapOf(),
        val hours: IntArray = IntArray(24)
    )

    // Serialize recent rows and both summaries together. Evicting rows from
    // "Recently played" must not change the week or all-time histogram.
    private class History(
        val recent: MutableList<ListenRecord> = mutableListOf(),
        val days: MutableMap<String, PlayDay> = mutableMapOf(),
        val hours: IntArray = IntArray(24)
    ) {
        fun add(record: ListenRecord) {
            val calendar = Calendar.getInstance().apply { timeInMillis = record.timestamp }
            val hour = calendar.get(Calendar.HOUR_OF_DAY)
            hours[hour]++
            val day = days.getOrPut(dayKey(record.timestamp)) { PlayDay() }
            day.hours[hour]++
            day.counts[record.uri] = (day.counts[record.uri] ?: 0) + 1
            recent.add(record)
            if (recent.size > MAX_HISTORY) recent.removeAt(0)
        }

        fun prune() {
            val oldest = dayKey(daysAgo(MAX_DAILY_URI_DAYS - 1))
            days.keys.removeAll { it < oldest }
        }

        fun snapshot() = History(
            recent.toMutableList(),
            days.mapValuesTo(mutableMapOf()) { (_, day) ->
                PlayDay(day.counts.toMutableMap(), day.hours.copyOf())
            },
            hours.copyOf()
        )
    }

    private val history: History by lazy {
        val loaded = loadData<History>(historyKey) ?: History().also { state ->
            loadData<List<ListenRecord>>(legacyHistoryKey)?.forEach(state::add)
        }
        loaded.apply { prune() }
    }

    internal fun preload() {
        history
        getTotalDuration()
        dailyMap
        dailyUriMap
    }

    private val durationMap: MutableMap<String, Long> by lazy {
        ConcurrentHashMap(loadData<Map<String, Long>>(durationKey).orEmpty())
    }

    private val dailyMap: MutableMap<String, Long> by lazy {
        val loaded = loadData<Map<String, Long>>(dailyKey) ?: mutableMapOf()
        // 只保留最近一年，防止无限增长
        val cutoff = dayKey(daysAgo(MAX_DAILY_DAYS - 1))
        loaded.filterKeys { it >= cutoff }.toMutableMap()
    }

    /** 按天分桶的单曲聆听毫秒数：天键 -> (uri -> 毫秒)，仅保留最近几天 */
    private val dailyUriMap: MutableMap<String, MutableMap<String, Long>> by lazy {
        val loaded = loadData<Map<String, Map<String, Long>>>(dailyUriKey) ?: mutableMapOf()
        val cutoff = dayKey(daysAgo(MAX_DAILY_URI_DAYS - 1))
        loaded.filterKeys { it >= cutoff }
            .mapValues { (_, perUri) -> perUri.toMutableMap() }
            .toMutableMap()
    }

    private var accumulatedMs: Long? = null
    private fun totalLocked(): Long = accumulatedMs ?: durationMap.values.sum().also { accumulatedMs = it }

    private var historyWritePending = false
    private var lastFlushAt = 0L
    private var lastNotifiedTotalMinutes = -1L

    // Only the serial writer walks the full library. Playback updates one key per tick.
    private val persistExecutor: java.util.concurrent.ExecutorService by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ListenStatsPersist").apply { isDaemon = true }
        }
    }

    private fun bumpVersion() {
        version++
    }

    private fun persist(includeHistory: Boolean = false) = persistExecutor.submit {
        val (plays, daily, dailyUri) = synchronized(lock) {
            if (includeHistory) historyWritePending = false
            Triple(if (includeHistory) history.snapshot() else null, dailyMap.toMap(), dailyUriSnapshot())
        }
        plays?.let { runCatching { mmkv.encode(historyKey, gson.toJson(it)) } }
        runCatching { mmkv.encode(durationKey, gson.toJson(getDurationSnapshot())) }
        runCatching { mmkv.encode(dailyKey, gson.toJson(daily)) }
        runCatching { mmkv.encode(dailyUriKey, gson.toJson(dailyUri)) }
    }

    /** 记录一次有效播放（与 incrementPlayCount 同时调用） */
    fun onValidPlay(uri: String) {
        synchronized(lock) {
            history.add(ListenRecord(uri, System.currentTimeMillis()))
            if (history.days.size > MAX_DAILY_URI_DAYS) history.prune()
            lastFlushAt = System.currentTimeMillis()
            if (!historyWritePending) {
                historyWritePending = true
                persist(includeHistory = true)
            }
        }
        bumpVersion()
    }

    /**
     * 累计聆听时长（毫秒）。播放服务每秒调用一次，内部按 15 秒节流落盘；
     * 仅在总展示分钟数翻转时递增 [version]，避免后台播放期间每 15 秒触发一次无视觉变化的整页统计重组。
     */
    fun addListenDuration(uri: String, ms: Long) {
        if (ms <= 0) return
        var minuteChanged = false
        synchronized(lock) {
            accumulatedMs = totalLocked() + ms
            durationMap[uri] = (durationMap[uri] ?: 0L) + ms
            val today = dayKey(System.currentTimeMillis())
            dailyMap[today] = (dailyMap[today] ?: 0L) + ms
            if (dailyMap.size > MAX_DAILY_DAYS) {
                val cutoff = dayKey(daysAgo(MAX_DAILY_DAYS - 1))
                dailyMap.keys.removeAll { it < cutoff }
            }
            dailyUriMap.getOrPut(today) { mutableMapOf() }[uri] =
                (dailyUriMap[today]?.get(uri) ?: 0L) + ms
            pruneDailyUri()
            val now = System.currentTimeMillis()
            if (now - lastFlushAt >= FLUSH_INTERVAL_MS) {
                lastFlushAt = now
                val totalMinutes = totalLocked() / 60_000L
                if (totalMinutes != lastNotifiedTotalMinutes) {
                    lastNotifiedTotalMinutes = totalMinutes
                    minuteChanged = true
                }
                persist()
            }
        }
        if (minuteChanged) bumpVersion()
    }

    /** On shutdown the barrier includes all earlier writes, including the play history. */
    fun flush() {
        val future = synchronized(lock) {
            lastFlushAt = System.currentTimeMillis()
            persist(includeHistory = true)
        }
        runCatching { future.get(1, java.util.concurrent.TimeUnit.SECONDS) }
    }

    fun exportBackup(): ListenStatsBackup = synchronized(lock) {
        ListenStatsBackup(
            history = history.recent.toList(),
            durations = getDurationSnapshot(),
            daily = dailyMap.toMap()
        )
    }

    fun importBackup(backup: ListenStatsBackup): Int {
        var added = 0
        synchronized(lock) {
            val existingRecords = history.recent.map { it.uri to it.timestamp }.toHashSet()
            val mergedRecords = (history.recent + backup.history.filter { (it.uri to it.timestamp) !in existingRecords })
                .sortedBy { it.timestamp }
                .takeLast(MAX_HISTORY)
            history.recent.clear()
            history.days.clear()
            history.hours.fill(0)
            mergedRecords.forEach { record ->
                history.add(record)
            }
            added += (mergedRecords.size - existingRecords.size).coerceAtLeast(0)

            for ((uri, ms) in backup.durations) {
                val prev = durationMap[uri] ?: 0L
                if (ms > prev) {
                    durationMap[uri] = ms
                    added++
                }
            }
            val cutoff = dayKey(daysAgo(MAX_DAILY_DAYS - 1))
            for ((day, ms) in backup.daily) {
                if (day < cutoff) continue
                val prev = dailyMap[day] ?: 0L
                if (ms > prev) {
                    dailyMap[day] = ms
                    added++
                }
            }
            accumulatedMs = null
            totalLocked()
            historyWritePending = true
            persist(includeHistory = true)
        }
        bumpVersion()
        return added
    }

    private fun dailyUriSnapshot(): Map<String, Map<String, Long>> =
        dailyUriMap.mapValues { (_, perUri) -> perUri.toMap() }

    private fun pruneDailyUri() {
        if (dailyUriMap.size <= MAX_DAILY_URI_DAYS) return
        val cutoff = dayKey(daysAgo(MAX_DAILY_URI_DAYS - 1))
        dailyUriMap.keys.removeAll { it < cutoff }
    }

    // --- 查询 ---

    /** 是否有任何统计数据（用于主页空态判断） */
    fun hasAnyData(): Boolean = synchronized(lock) {
        history.recent.isNotEmpty() || totalLocked() > 0
    }

    /** 累计聆听总时长（毫秒） */
    fun getTotalDuration(): Long = synchronized(lock) { totalLocked() }

    /** 一次性拷贝各歌曲累计聆听时长快照，避免聚合阶段逐首加锁 */
    fun getDurationSnapshot(): Map<String, Long> = durationMap.toMap()

    /** 单首歌累计聆听时长（毫秒） */
    fun getListenDuration(uri: String): Long = synchronized(lock) { durationMap[uri] ?: 0L }

    /**
     * 最近 N 天每天的聆听时长。返回按日期升序排列的 (当天起始时间戳, 毫秒)，
     * 共 [days] 项，今天在最后一项。
     */
    fun getDailyDurations(days: Int): List<Pair<Long, Long>> {
        val todayStart = daysAgo(0)
        val snapshot = synchronized(lock) { dailyMap.toMap() }
        return (days - 1 downTo 0).map { offset ->
            val dayStart = daysAgo(offset, todayStart)
            val ms = snapshot[dayKey(dayStart)] ?: 0L
            Pair(dayStart, ms)
        }
    }

    /** 最近 [days] 天内的聆听总时长（含今天） */
    fun getDurationInRecentDays(days: Int): Long =
        getDailyDurations(days).sumOf { it.second }

    /**
     * 最近播放的歌曲 URI（按播放时间倒序，按 URI 去重，仅限最近 [days] 天内、0 表示不限）。
     */
    fun getRecentUris(limit: Int, days: Int = 0): List<String> {
        if (limit <= 0) return emptyList()
        val cutoff = if (days > 0) daysAgo(days - 1) else 0L
        val records = synchronized(lock) { history.recent.toList() }
        val seen = HashSet<String>()
        val result = ArrayList<String>(minOf(limit, records.size))
        for (record in records.asReversed()) {
            if (record.timestamp < cutoff) continue
            if (seen.add(record.uri)) {
                result.add(record.uri)
                if (result.size >= limit) break
            }
        }
        return result
    }

    /** 按本地自然日汇总。0 保留旧版“最近记录内”的查询口径。 */
    fun getPlayCountsInRecentDays(days: Int): Map<String, Int> {
        if (days !in 1..MAX_DAILY_URI_DAYS) {
            val cutoff = if (days > 0) daysAgo(days - 1) else 0L
            val rows = synchronized(lock) { history.recent.toList() }
            return rows.filter { it.timestamp >= cutoff }.groupingBy { it.uri }.eachCount()
        }
        val cutoff = dayKey(daysAgo(days - 1))
        val counts = HashMap<String, Int>()
        synchronized(lock) {
            for ((date, day) in history.days) {
                if (date < cutoff) continue
                for ((uri, count) in day.counts) counts[uri] = (counts[uri] ?: 0) + count
            }
        }
        return counts
    }

    /** 最近 [days] 天内各 URI 的聆听毫秒数（按天分桶数据求和，仅覆盖最近几天） */
    fun getUriDurationsInRecentDays(days: Int): Map<String, Long> {
        val snapshot = synchronized(lock) { dailyUriSnapshot() }
        val cutoff = dayKey(daysAgo((days - 1).coerceAtLeast(0)))
        val result = HashMap<String, Long>()
        for ((day, perUri) in snapshot) {
            if (day < cutoff) continue
            for ((uri, ms) in perUri) result[uri] = (result[uri] ?: 0L) + ms
        }
        return result
    }

    /** 连续在听天数：从今天（今天尚无数据则从昨天）向前数有聆听记录的天数 */
    fun getActiveDayStreak(): Int {
        val snapshot = synchronized(lock) { dailyMap.toMap() }
        var streak = 0
        val todayStart = daysAgo(0)
        // 今天还没听不打断连续记录，从昨天起算
        var offset = if ((snapshot[dayKey(todayStart)] ?: 0L) > 0L) 0 else 1
        while ((snapshot[dayKey(daysAgo(offset, todayStart))] ?: 0L) > 0L) {
            streak++
            offset++
            if (streak >= MAX_DAILY_DAYS) break
        }
        return streak
    }

    /** 0 包含所有已记录的小时计数，近一周按与聆听时长相同的自然日统计。 */
    fun getHourHistogram(days: Int): IntArray {
        if (days <= 0) return synchronized(lock) { history.hours.copyOf() }
        val histogram = IntArray(24)
        if (days > MAX_DAILY_URI_DAYS) {
            val start = daysAgo(days - 1)
            val calendar = Calendar.getInstance()
            val rows = synchronized(lock) { history.recent.toList() }
            for (row in rows) {
                if (row.timestamp < start) continue
                calendar.timeInMillis = row.timestamp
                histogram[calendar.get(Calendar.HOUR_OF_DAY)]++
            }
            return histogram
        }
        val cutoff = dayKey(daysAgo(days - 1))
        synchronized(lock) {
            for ((date, day) in history.days) {
                if (date < cutoff) continue
                for (hour in histogram.indices) histogram[hour] += day.hours[hour]
            }
        }
        return histogram
    }

    // --- 工具 ---

    private fun dayKey(timeMs: Long): String = dayKeyFormat.get()!!.format(Date(timeMs))

    private fun daysAgo(offset: Int, timeMs: Long = System.currentTimeMillis()): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = timeMs
        calendar.add(Calendar.DAY_OF_MONTH, -offset)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        return calendar.timeInMillis
    }

    private inline fun <reified T> loadData(key: String): T? {
        val json = runCatching { mmkv.decodeString(key) }.getOrNull() ?: return null
        return runCatching {
            gson.fromJson<T>(json, object : TypeToken<T>() {}.type)
        }.getOrNull()
    }
}
