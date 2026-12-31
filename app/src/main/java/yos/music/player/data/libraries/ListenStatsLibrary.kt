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
    @Stable
    data class RadioStatRecord(
        val title: String = "",
        val plays: Int = 0
    )

    @Keep
    data class MonthlyBucket(
        var totalMs: Long = 0L,
        val activeDays: MutableSet<Int> = mutableSetOf(),
        val counts: MutableMap<String, Int> = mutableMapOf(),
        val durations: MutableMap<String, Long> = mutableMapOf(),
        val radioPlays: MutableMap<String, RadioStatRecord> = mutableMapOf()
    )

    @Stable
    data class MonthlyBucketSnapshot(
        val monthKey: String,
        val year: Int,
        val month: Int,
        val totalMs: Long,
        val activeDayCount: Int,
        val counts: Map<String, Int>,
        val durations: Map<String, Long>,
        val radioPlays: Map<String, RadioStatRecord>
    )

    @Keep
    data class ListenStatsBackup(
        val history: List<ListenRecord> = emptyList(),
        val durations: Map<String, Long> = emptyMap(),
        val daily: Map<String, Long> = emptyMap(),
        val monthly: Map<String, MonthlyBucket> = emptyMap()
    )

    private const val mmkvID = "yos_listen_stats"
    private const val legacyHistoryKey = "listen_history"
    private const val historyKey = "listen_history_v2"
    private const val durationKey = "listen_duration"
    private const val dailyKey = "listen_daily"
    private const val dailyUriKey = "listen_daily_uri"
    private const val monthlyKey = "listen_monthly_v1"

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
        monthlyMap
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

    /** 永久按月分桶："yyyy-MM" -> MonthlyBucket，用于音乐回忆按年/月查询 */
    private val monthlyMap: MutableMap<String, MonthlyBucket> by lazy {
        val loaded = loadData<Map<String, MonthlyBucket>>(monthlyKey)
        if (loaded != null) {
            val sanitized = HashMap<String, MonthlyBucket>(loaded.size)
            for ((key, value) in loaded) {
                if (isValidMonthKey(key)) {
                    sanitized[key] = sanitizeMonthlyBucket(value)
                }
            }
            sanitized
        } else {
            val seeded = buildInitialMonthlyBuckets(
                daily = dailyMap,
                recent = history.recent,
                dailyDays = history.days.mapValues { (_, day) -> day.counts.toMap() },
                dailyUri = dailyUriMap
            )
            persistExecutor.submit {
                runCatching { mmkv.encode(monthlyKey, gson.toJson(seeded)) }
            }
            seeded
        }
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
        val (plays, daily, dailyUri, monthly) = synchronized(lock) {
            if (includeHistory) historyWritePending = false
            Quadruple(
                if (includeHistory) history.snapshot() else null,
                dailyMap.toMap(),
                dailyUriSnapshot(),
                monthlySnapshotMapLocked()
            )
        }
        plays?.let { runCatching { mmkv.encode(historyKey, gson.toJson(it)) } }
        runCatching { mmkv.encode(durationKey, gson.toJson(getDurationSnapshot())) }
        runCatching { mmkv.encode(dailyKey, gson.toJson(daily)) }
        runCatching { mmkv.encode(dailyUriKey, gson.toJson(dailyUri)) }
        runCatching { mmkv.encode(monthlyKey, gson.toJson(monthly)) }
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    /** 记录一次有效播放（与 incrementPlayCount 同时调用） */
    fun onValidPlay(
        uri: String,
        radioStationId: String? = null,
        radioStationTitle: String? = null
    ) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            history.add(ListenRecord(uri, now))
            if (history.days.size > MAX_DAILY_URI_DAYS) history.prune()
            val dk = dayKey(now)
            val mk = dk.substring(0, 7)
            val dom = dk.substring(8, 10).toIntOrNull()
            val bucket = monthlyMap.getOrPut(mk) { MonthlyBucket() }
            if (dom != null) bucket.activeDays.add(dom)
            bucket.counts[uri] = (bucket.counts[uri] ?: 0) + 1
            if (!radioStationId.isNullOrBlank()) {
                val prev = bucket.radioPlays[radioStationId]
                val resolvedTitle = radioStationTitle?.takeIf { it.isNotBlank() } ?: prev?.title.orEmpty()
                bucket.radioPlays[radioStationId] = RadioStatRecord(
                    title = resolvedTitle,
                    plays = (prev?.plays ?: 0) + 1
                )
            }
            lastFlushAt = now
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
            val now = System.currentTimeMillis()
            accumulatedMs = totalLocked() + ms
            durationMap[uri] = (durationMap[uri] ?: 0L) + ms
            val today = dayKey(now)
            dailyMap[today] = (dailyMap[today] ?: 0L) + ms
            if (dailyMap.size > MAX_DAILY_DAYS) {
                val cutoff = dayKey(daysAgo(MAX_DAILY_DAYS - 1))
                dailyMap.keys.removeAll { it < cutoff }
            }
            dailyUriMap.getOrPut(today) { mutableMapOf() }[uri] =
                (dailyUriMap[today]?.get(uri) ?: 0L) + ms
            pruneDailyUri()
            val mk = today.substring(0, 7)
            val dom = today.substring(8, 10).toIntOrNull()
            val bucket = monthlyMap.getOrPut(mk) { MonthlyBucket() }
            bucket.totalMs += ms
            if (dom != null) bucket.activeDays.add(dom)
            bucket.durations[uri] = (bucket.durations[uri] ?: 0L) + ms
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
            daily = dailyMap.toMap(),
            monthly = monthlySnapshotMapLocked()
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
            if (backup.monthly.isNotEmpty()) {
                added += mergeMonthlyBackup(monthlyMap, backup.monthly)
            }
            accumulatedMs = null
            totalLocked()
            historyWritePending = true
            persist(includeHistory = true)
        }
        bumpVersion()
        return added
    }

    private fun monthlySnapshotMapLocked(): Map<String, MonthlyBucket> {
        val copy = HashMap<String, MonthlyBucket>(monthlyMap.size)
        for ((key, bucket) in monthlyMap) {
            copy[key] = sanitizeMonthlyBucket(bucket)
        }
        return copy
    }

    /** 当前月份键，格式 `"yyyy-MM"` */
    fun getCurrentMonthKey(): String = dayKey(System.currentTimeMillis()).substring(0, 7)

    /** 返回所有非空月度快照，按 `monthKey` 倒序排列 */
    fun getMonthlySnapshots(): List<MonthlyBucketSnapshot> {
        val raw = synchronized(lock) { monthlySnapshotMapLocked() }
        val result = ArrayList<MonthlyBucketSnapshot>(raw.size)
        for ((key, bucket) in raw) {
            if (!isValidMonthKey(key)) continue
            val year = key.substring(0, 4).toIntOrNull() ?: continue
            val month = key.substring(5, 7).toIntOrNull() ?: continue
            if (month !in 1..12) continue
            if (bucket.totalMs <= 0L && bucket.counts.isEmpty() && bucket.radioPlays.isEmpty()) continue
            result.add(
                MonthlyBucketSnapshot(
                    monthKey = key,
                    year = year,
                    month = month,
                    totalMs = bucket.totalMs,
                    activeDayCount = bucket.activeDays.size,
                    counts = bucket.counts.toMap(),
                    durations = bucket.durations.toMap(),
                    radioPlays = bucket.radioPlays.toMap()
                )
            )
        }
        result.sortByDescending { it.monthKey }
        return result
    }

    internal fun isValidMonthKey(key: String): Boolean =
        key.length == 7 && key[4] == '-' &&
            key.substring(0, 4).toIntOrNull() != null &&
            key.substring(5, 7).toIntOrNull() in 1..12

    @Suppress("UNCHECKED_CAST")
    internal fun sanitizeMonthlyBucket(raw: MonthlyBucket?): MonthlyBucket {
        if (raw == null) return MonthlyBucket()
        val safeDays: MutableSet<Int> = (raw.activeDays as Set<Int>?).orEmpty()
            .filterTo(HashSet()) { it in 1..31 }
        val safeCounts: MutableMap<String, Int> = (raw.counts as Map<String, Int>?).orEmpty()
            .filterValues { it > 0 }.toMutableMap()
        val safeDurations: MutableMap<String, Long> = (raw.durations as Map<String, Long>?).orEmpty()
            .filterValues { it > 0L }.toMutableMap()
        val safeRadios: MutableMap<String, RadioStatRecord> = HashMap()
        for ((id, rec) in (raw.radioPlays as Map<String, RadioStatRecord>?).orEmpty()) {
            val safeRec = rec ?: continue
            if (id.isNotBlank() && safeRec.plays > 0) {
                safeRadios[id] = RadioStatRecord(safeRec.title.orEmpty(), safeRec.plays)
            }
        }
        return MonthlyBucket(
            totalMs = raw.totalMs.coerceAtLeast(0L),
            activeDays = safeDays,
            counts = safeCounts,
            durations = safeDurations,
            radioPlays = safeRadios
        )
    }

    /** 首次升级时从已有数据无重复回填月度分桶 */
    internal fun buildInitialMonthlyBuckets(
        daily: Map<String, Long>,
        recent: List<ListenRecord>,
        dailyDays: Map<String, Map<String, Int>>,
        dailyUri: Map<String, Map<String, Long>>
    ): MutableMap<String, MonthlyBucket> {
        val buckets = HashMap<String, MonthlyBucket>()
        fun bucketOf(dk: String): Pair<MonthlyBucket, Int?>? {
            if (dk.length < 10 || dk[4] != '-' || dk[7] != '-') return null
            val mk = dk.substring(0, 7)
            if (!isValidMonthKey(mk)) return null
            val dom = dk.substring(8, 10).toIntOrNull()?.takeIf { it in 1..31 }
            return (buckets[mk] ?: MonthlyBucket().also { buckets[mk] = it }) to dom
        }

        for ((day, ms) in daily) {
            if (ms <= 0L) continue
            val (bucket, dom) = bucketOf(day) ?: continue
            bucket.totalMs += ms
            if (dom != null) bucket.activeDays.add(dom)
        }

        val earliestDailyDay = dailyDays.keys.minOrNull()
        for ((day, perUri) in dailyDays) {
            val (bucket, dom) = bucketOf(day) ?: continue
            var hasPlay = false
            for ((uri, count) in perUri) {
                if (count <= 0) continue
                hasPlay = true
                bucket.counts[uri] = (bucket.counts[uri] ?: 0) + count
            }
            if (hasPlay && dom != null) bucket.activeDays.add(dom)
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        for (record in recent) {
            val recordDay = fmt.format(Date(record.timestamp))
            if (earliestDailyDay != null && recordDay >= earliestDailyDay) continue
            val (bucket, dom) = bucketOf(recordDay) ?: continue
            bucket.counts[record.uri] = (bucket.counts[record.uri] ?: 0) + 1
            if (dom != null) bucket.activeDays.add(dom)
        }

        for ((day, perUri) in dailyUri) {
            val (bucket, _) = bucketOf(day) ?: continue
            for ((uri, ms) in perUri) {
                if (ms <= 0L) continue
                bucket.durations[uri] = (bucket.durations[uri] ?: 0L) + ms
            }
        }
        return buckets
    }

    internal fun mergeMonthlyBackup(
        target: MutableMap<String, MonthlyBucket>,
        incoming: Map<String, MonthlyBucket>
    ): Int {
        var added = 0
        for ((key, rawBucket) in incoming) {
            if (!isValidMonthKey(key)) continue
            val inc = sanitizeMonthlyBucket(rawBucket)
            val existing = target[key] ?: MonthlyBucket().also { target[key] = it }
            if (inc.totalMs > existing.totalMs) {
                existing.totalMs = inc.totalMs
                added++
            }
            for (day in inc.activeDays) {
                if (existing.activeDays.add(day)) added++
            }
            for ((uri, count) in inc.counts) {
                val prev = existing.counts[uri] ?: 0
                if (count > prev) {
                    existing.counts[uri] = count
                    added++
                }
            }
            for ((uri, ms) in inc.durations) {
                val prev = existing.durations[uri] ?: 0L
                if (ms > prev) {
                    existing.durations[uri] = ms
                    added++
                }
            }
            for ((id, rec) in inc.radioPlays) {
                val prev = existing.radioPlays[id]
                if (prev == null || rec.plays > prev.plays) {
                    existing.radioPlays[id] = RadioStatRecord(
                        title = rec.title.ifBlank { prev?.title.orEmpty() },
                        plays = rec.plays
                    )
                    added++
                }
            }
        }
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
