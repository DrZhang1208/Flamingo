package yos.music.player.data.libraries

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tencent.mmkv.MMKV
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 听歌统计库：聆听时长、最近播放、每日聆听分布。
 *
 * 数据通过独立的 MMKV 实例持久化，遵循 MusicLibrary 的 Gson+MMKV 模式：
 * - history：有效播放记录（播放超过一半时长记一次，与播放次数口径一致），倒序裁剪。
 * - duration：每首歌的累计聆听毫秒数（真实聆听的墙钟时间，倍速不放大）。
 * - daily：按天的聆听毫秒数，用于最近 7 天分布图与"本周"统计。
 *
 * 所有统计记录均受 SettingsLibrary.ListenHistory 控制（与播放次数一致）。
 */
@Stable
object ListenStatsLibrary {

    /** 一次有效播放记录 */
    @Stable
    data class ListenRecord(val uri: String, val timestamp: Long)

    private const val mmkvID = "yos_listen_stats"
    private const val historyKey = "listen_history"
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
    private val gson by lazy { Gson() }
    private val mmkv by lazy { MMKV.mmkvWithID(mmkvID) }
    // 兼容 minSdk 23（ThreadLocal.withInitial 需 API 26+）
    private val dayKeyFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    }

    private val historyRecords: MutableList<ListenRecord> by lazy {
        loadData<List<ListenRecord>>(historyKey)?.toMutableList() ?: mutableListOf()
    }

    private val durationMap: MutableMap<String, Long> by lazy {
        loadData<Map<String, Long>>(durationKey)?.toMutableMap() ?: mutableMapOf()
    }

    private val dailyMap: MutableMap<String, Long> by lazy {
        val loaded = loadData<Map<String, Long>>(dailyKey) ?: mutableMapOf()
        // 只保留最近一年，防止无限增长
        val cutoff = dayKey(System.currentTimeMillis() - MAX_DAILY_DAYS * 24L * 60L * 60L * 1000L)
        loaded.filterKeys { it >= cutoff }.toMutableMap()
    }

    /** 按天分桶的单曲聆听毫秒数：天键 -> (uri -> 毫秒)，仅保留最近几天 */
    private val dailyUriMap: MutableMap<String, MutableMap<String, Long>> by lazy {
        val loaded = loadData<Map<String, Map<String, Long>>>(dailyUriKey) ?: mutableMapOf()
        val cutoff = dayKey(System.currentTimeMillis() - MAX_DAILY_URI_DAYS * 24L * 60L * 60L * 1000L)
        loaded.filterKeys { it >= cutoff }
            .mapValues { (_, perUri) -> perUri.toMutableMap() }
            .toMutableMap()
    }

    private var lastFlushAt = 0L
    private var lastNotifiedTotalMinutes = -1L

    /**
     * 持久化走单线程后台队列：MMKV 写入串行有序，避免旧快照覆盖新数据；
     * 调用方（播放服务主线程）只做内存更新和快照拷贝，Gson 序列化不占主线程
     */
    private val persistExecutor: java.util.concurrent.ExecutorService by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ListenStatsPersist").apply { isDaemon = true }
        }
    }

    private fun bumpVersion() {
        version++
    }

    /** 一次待落盘的不可变快照集合 */
    private class PersistSnapshot(
        val history: List<ListenRecord>? = null,
        val duration: Map<String, Long>? = null,
        val daily: Map<String, Long>? = null,
        val dailyUri: Map<String, Map<String, Long>>? = null
    )

    private fun persist(snapshot: PersistSnapshot) {
        persistExecutor.execute {
            snapshot.history?.let { runCatching { mmkv.encode(historyKey, gson.toJson(it)) } }
            snapshot.duration?.let { runCatching { mmkv.encode(durationKey, gson.toJson(it)) } }
            snapshot.daily?.let { runCatching { mmkv.encode(dailyKey, gson.toJson(it)) } }
            snapshot.dailyUri?.let { runCatching { mmkv.encode(dailyUriKey, gson.toJson(it)) } }
        }
    }

    /** 记录一次有效播放（与 incrementPlayCount 同时调用） */
    fun onValidPlay(uri: String) {
        val snapshot = synchronized(lock) {
            historyRecords.add(ListenRecord(uri, System.currentTimeMillis()))
            if (historyRecords.size > MAX_HISTORY) {
                historyRecords.subList(0, historyRecords.size - MAX_HISTORY).clear()
            }
            lastFlushAt = System.currentTimeMillis()
            PersistSnapshot(historyRecords.toList(), durationMap.toMap(), dailyMap.toMap(), dailyUriSnapshot())
        }
        persist(snapshot)
        bumpVersion()
    }

    /**
     * 累计聆听时长（毫秒）。播放服务每秒调用一次，内部按 15 秒节流落盘；
     * 仅在总展示分钟数翻转时递增 [version]，避免后台播放期间每 15 秒触发一次无视觉变化的整页统计重组。
     */
    fun addListenDuration(uri: String, ms: Long) {
        if (ms <= 0) return
        var minuteChanged = false
        val snapshot = synchronized(lock) {
            durationMap[uri] = (durationMap[uri] ?: 0L) + ms
            val today = dayKey(System.currentTimeMillis())
            dailyMap[today] = (dailyMap[today] ?: 0L) + ms
            dailyUriMap.getOrPut(today) { mutableMapOf() }[uri] =
                (dailyUriMap[today]?.get(uri) ?: 0L) + ms
            pruneDailyUri()
            val now = System.currentTimeMillis()
            if (now - lastFlushAt >= FLUSH_INTERVAL_MS) {
                lastFlushAt = now
                val totalMinutes = durationMap.values.sum() / 60_000L
                if (totalMinutes != lastNotifiedTotalMinutes) {
                    lastNotifiedTotalMinutes = totalMinutes
                    minuteChanged = true
                }
                PersistSnapshot(duration = durationMap.toMap(), daily = dailyMap.toMap(), dailyUri = dailyUriSnapshot())
            } else null
        }
        if (snapshot != null) {
            persist(snapshot)
            if (minuteChanged) {
                bumpVersion()
            }
        }
    }

    /** 立即落盘（服务销毁等场景调用）；进入同一串行队列，等待完成保证不丢数据 */
    fun flush() {
        val snapshot = synchronized(lock) {
            lastFlushAt = System.currentTimeMillis()
            PersistSnapshot(duration = durationMap.toMap(), daily = dailyMap.toMap(), dailyUri = dailyUriSnapshot())
        }
        val future = persistExecutor.submit {
            runCatching {
                mmkv.encode(durationKey, gson.toJson(snapshot.duration))
                mmkv.encode(dailyKey, gson.toJson(snapshot.daily))
                mmkv.encode(dailyUriKey, gson.toJson(snapshot.dailyUri))
            }
        }
        runCatching { future.get(1, java.util.concurrent.TimeUnit.SECONDS) }
    }

    private fun dailyUriSnapshot(): Map<String, Map<String, Long>> =
        dailyUriMap.mapValues { (_, perUri) -> perUri.toMap() }

    private fun pruneDailyUri() {
        if (dailyUriMap.size <= MAX_DAILY_URI_DAYS) return
        val cutoff = dayKey(System.currentTimeMillis() - MAX_DAILY_URI_DAYS * 24L * 60L * 60L * 1000L)
        dailyUriMap.keys.filter { it < cutoff }.forEach(dailyUriMap::remove)
    }

    // --- 查询 ---

    /** 是否有任何统计数据（用于主页空态判断） */
    fun hasAnyData(): Boolean = synchronized(lock) {
        historyRecords.isNotEmpty() || durationMap.values.sum() > 0
    }

    /** 累计聆听总时长（毫秒） */
    fun getTotalDuration(): Long = synchronized(lock) { durationMap.values.sum() }

    /** 一次性拷贝各歌曲累计聆听时长快照，避免聚合阶段逐首加锁 */
    fun getDurationSnapshot(): Map<String, Long> = synchronized(lock) { durationMap.toMap() }

    /** 单首歌累计聆听时长（毫秒） */
    fun getListenDuration(uri: String): Long = synchronized(lock) { durationMap[uri] ?: 0L }

    /**
     * 最近 N 天每天的聆听时长。返回按日期升序排列的 (当天起始时间戳, 毫秒)，
     * 共 [days] 项，今天在最后一项。
     */
    fun getDailyDurations(days: Int): List<Pair<Long, Long>> {
        val todayStart = startOfDay(System.currentTimeMillis())
        val snapshot = synchronized(lock) { dailyMap.toMap() }
        return (days - 1 downTo 0).map { offset ->
            val dayStart = todayStart - offset * 24L * 60L * 60L * 1000L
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
        val cutoff = if (days > 0) System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L else 0L
        val records = synchronized(lock) { historyRecords.toList() }
        val seen = HashSet<String>()
        val result = ArrayList<String>(limit)
        for (record in records.asReversed()) {
            if (record.timestamp < cutoff) continue
            if (seen.add(record.uri)) {
                result.add(record.uri)
                if (result.size >= limit) break
            }
        }
        return result
    }

    /** 最近 [days] 天（0 = 全部历史记录范围内）各 URI 的有效播放次数 */
    fun getPlayCountsInRecentDays(days: Int): Map<String, Int> {
        val cutoff = if (days > 0) System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L else 0L
        val records = synchronized(lock) { historyRecords.toList() }
        val counts = HashMap<String, Int>()
        for (record in records) {
            if (record.timestamp < cutoff) continue
            counts[record.uri] = (counts[record.uri] ?: 0) + 1
        }
        return counts
    }

    /** 最近 [days] 天内各 URI 的聆听毫秒数（按天分桶数据求和，仅覆盖最近几天） */
    fun getUriDurationsInRecentDays(days: Int): Map<String, Long> {
        val snapshot = synchronized(lock) { dailyUriSnapshot() }
        val cutoff = dayKey(System.currentTimeMillis() - (days - 1).coerceAtLeast(0) * 24L * 60L * 60L * 1000L)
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
        val todayStart = startOfDay(System.currentTimeMillis())
        val oneDay = 24L * 60L * 60L * 1000L
        // 今天还没听不打断连续记录，从昨天起算
        var offset = if ((snapshot[dayKey(todayStart)] ?: 0L) > 0L) 0L else 1L
        while ((snapshot[dayKey(todayStart - offset * oneDay)] ?: 0L) > 0L) {
            streak++
            offset++
            if (streak >= MAX_DAILY_DAYS) break
        }
        return streak
    }

    /** 一天 24 小时的有效播放次数分布；[days] 限定最近天数（0 = 全部记录） */
    fun getHourHistogram(days: Int): IntArray {
        val cutoff = if (days > 0) System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L else 0L
        val records = synchronized(lock) { historyRecords.toList() }
        val histogram = IntArray(24)
        val calendar = Calendar.getInstance()
        for (record in records) {
            if (record.timestamp < cutoff) continue
            calendar.timeInMillis = record.timestamp
            histogram[calendar.get(Calendar.HOUR_OF_DAY)]++
        }
        return histogram
    }

    // --- 工具 ---

    private fun dayKey(timeMs: Long): String = dayKeyFormat.get()!!.format(Date(timeMs))

    private fun startOfDay(timeMs: Long): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = timeMs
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
