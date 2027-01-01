package yos.music.player

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import androidx.compose.runtime.snapshots.Snapshot
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import com.funny.data_saver.core.DataSaverConverter.registerTypeConverters
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import yos.music.player.code.MediaController.mediaControl
import yos.music.player.code.MediaController.musicPlaying
import yos.music.player.code.PlaybackThread
import yos.music.player.code.YosPlaybackService
import yos.music.player.code.utils.player.playbackIndex
import yos.music.player.data.libraries.Folder
import yos.music.player.data.libraries.MusicLibrary
import yos.music.player.data.libraries.PlayStatus
import yos.music.player.data.libraries.PlayList
import yos.music.player.data.libraries.SettingsLibrary
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.data.libraries.YosStringWrapper
import yos.music.player.data.objects.MediaViewModelObject
import kotlin.system.exitProcess

internal val SharedGson: Gson by lazy {
    GsonBuilder()
        .registerTypeAdapter(Uri::class.java, UriTypeAdapter().nullSafe())
        .create()
}

@Volatile
private var cachedAppVersionName: String? = null

internal fun peekAppVersionName(): String? = cachedAppVersionName

internal fun android.content.Context.appVersionName(): String =
    cachedAppVersionName ?: runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    }.getOrDefault("").also { cachedAppVersionName = it }

internal fun shouldDeferRuntimeInitOnCreate(nowMs: Long, lastCrashMs: Long): Boolean =
    lastCrashMs > 0L && (nowMs - lastCrashMs) in 0L..5_000L

internal fun shouldCompleteRuntimeInitOnUiStart(runtimeInitialized: Boolean): Boolean =
    !runtimeInitialized

internal fun playbackConnectRetryDelayMs(attempt: Int): Long? = when (attempt) {
    0 -> 350L
    1 -> 700L
    2 -> 1_200L
    3 -> 2_000L
    else -> null
}

internal fun shouldKeepSplashScreenOn(
    loadingCatalog: Boolean,
    homePreloadReady: Boolean,
    elapsedMs: Long,
    maxHoldMs: Long = 450L
): Boolean = elapsedMs < maxHoldMs && (loadingCatalog || !homePreloadReady)

class YosBasicApplication : Application(), ImageLoaderFactory {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val loadingCatalog = androidx.compose.runtime.mutableStateOf(false)
    @Volatile internal var homePreloadReady = false

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient { yos.music.player.data.remote.RemoteServerManager.sharedHttpClient }
            .memoryCache {
                // Under largeHeap=true, Coil's default 25% can hold 128MB+ of decoded covers
                // and amplify GC pauses over long sessions; cap at 16% for smooth scrolling.
                MemoryCache.Builder(this)
                    .maxSizePercent(0.16)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()

    override fun onCreate() {
        super.onCreate()

        val crashMarker = java.io.File(cacheDir, ".last_crash_ts")
        val nowMs = System.currentTimeMillis()
        val lastCrashMs = runCatching {
            crashMarker.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
        }.getOrNull() ?: 0L
        // 若刚刚在 5 秒内发生过未捕获异常，此次进程拉起大概率是为了展示 CrashActivity：
        // 消费标记并暂缓自动恢复播放/远程扫描，避免启动路径的崩溃在 CrashActivity 进程里再次触发无限重启；
        // 当用户从报错页重启或重新打开 MainActivity 时，由 playerUiStarted() 幂等补齐初始化。
        val deferredForCrash = shouldDeferRuntimeInitOnCreate(nowMs, lastCrashMs)
        recoveringFromCrash = deferredForCrash
        if (crashMarker.isFile) {
            runCatching { crashMarker.delete() }
        }

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            e.printStackTrace()
            val crashNow = System.currentTimeMillis()
            val prevCrash = runCatching {
                crashMarker.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
            }.getOrNull() ?: 0L
            // 若刚刚在恢复/展示 CrashActivity 过程中 2 秒内再次崩溃，直接交给系统终止以彻底阻断崩溃死循环
            if (recoveringFromCrash || crashNow - prevCrash in 0L..2_000L) {
                previousHandler?.uncaughtException(thread, e)
                android.os.Process.killProcess(android.os.Process.myPid())
                exitProcess(1)
            }
            runCatching { crashMarker.writeText(crashNow.toString()) }
            runCatching {
                // 截断超长堆栈（如 StackOverflowError），防止 Intent 触发 TransactionTooLargeException
                CrashActivity.startActivity(this, e.stackTraceToString().take(32_768))
            }
            android.os.Process.killProcess(android.os.Process.myPid())
            exitProcess(1)
        }

        // 异步清理上次进程异常退出可能遗留在 cacheDir/tag_edit/ 的大号临时音频文件
        appScope.launch {
            runCatching {
                java.io.File(cacheDir, "tag_edit").listFiles()?.forEach { f ->
                    runCatching { f.delete() }
                }
            }
        }

        // 初始化 MMKV
        MMKV.initialize(this)

        // 初始化远程服务器管理器（加密凭据存储）
        yos.music.player.data.remote.RemoteServerManager.init(this)
        // 远程标签数据库（延迟初始化，避免二次启动崩溃）
        yos.music.player.data.remote.RemoteTagDatabase.init(this)
        val gson = SharedGson

        registerTypeConverters(
            save = { bean -> gson.toJson(bean) },
            restore = { str -> gson.fromJson(str, Folder::class.java) }
        )

        registerTypeConverters(
            save = { bean -> gson.toJson(bean) },
            restore = { str -> gson.fromJson(str, PlayList::class.java) }
        )

        registerTypeConverters(
            save = { bean -> gson.toJson(bean) },
            restore = { str -> gson.fromJson(str, IntArray::class.java) }
        )

        registerTypeConverters(
            save = { bean -> gson.toJson(bean) },
            restore = { str -> gson.fromJson(str, YosMediaItem::class.java) }
        )

        registerTypeConverters(
            save = { bean -> gson.toJson(bean) },
            restore = { str -> gson.fromJson(str, YosStringWrapper::class.java) }
        )

        // Register every element converter before starting any reader, including downloads.
        MusicLibrary.initPlaybackPersistence(this)
        MediaViewModelObject.isPlaying.value = false

        if (recoveringFromCrash) {
            // 崩溃展示页仅需 MMKV/主题配置即可渲染，暂缓自动播放恢复与远程扫描以防二次崩溃
            return
        }

        ensureRuntimeInitialized()
    }

    // Main-thread only. A service can disappear while this Application survives.
    @Volatile private var recoveringFromCrash = false
    private var runtimeInitialized = false
    private var startupStatus: Deferred<PlayStatus>? = null
    private var playbackEnabled = false
    private var connecting = false
    private var connectRetryAttempt = 0
    private var pendingRetryRunnable: Runnable? = null
    private var visibleActivities = 0
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Materialize all singleton Compose Snapshot StateObjects on the main thread
     * before any background preload runs. Creating a mutableStateOf/mutableIntStateOf
     * for the first time on Dispatchers.IO while Compose holds an active composition
     * snapshot throws IllegalStateException ("Reading a state that was created after
     * the snapshot was taken...").
     */
    private fun initializeSnapshotStateHolders() {
        yos.music.player.data.libraries.ListenStatsLibrary.version
        SettingsLibrary.CustomTheme
        MediaViewModelObject.isPlaying.value = false
        yos.music.player.code.MediaController.wanderMode.value
        yos.music.player.data.objects.LibraryObject.refreshTrigger.value
        yos.music.player.code.SleepTimerManager.isActive.value
        yos.music.player.data.libraries.PlayListLibrary.playList.size
        yos.music.player.data.libraries.FavPlayListLibrary.preload()
        Snapshot.sendApplyNotifications()
    }

    private fun ensureRuntimeInitialized() {
        if (!shouldCompleteRuntimeInitOnUiStart(runtimeInitialized)) return
        runtimeInitialized = true
        initializeSnapshotStateHolders()
        loadingCatalog.value = true
        val catalogLoad = appScope.launch {
            try {
                MusicLibrary.preload()
                SettingsLibrary.preload()
                yos.music.player.data.libraries.ListenStatsLibrary.preload()
                val songs = MusicLibrary.songs
                val stats = if (SettingsLibrary.ListenHistory) {
                    yos.music.player.ui.pages.prewarmListenStatsUiData()
                } else null
                if (songs.isNotEmpty()) {
                    yos.music.player.ui.pages.prewarmHomeForYouCards(
                        songs = songs,
                        favList = yos.music.player.data.libraries.FavPlayListLibrary.favPlayList,
                        stats = stats
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("Flamingo", "Catalog preload failed", e)
            } finally {
                withContext(Dispatchers.Main.immediate) {
                    Snapshot.sendApplyNotifications()
                    homePreloadReady = true
                    loadingCatalog.value = false
                }
            }
            kotlinx.coroutines.delay(800L)
            withContext(Dispatchers.Default) {
                runCatching {
                    yos.music.player.data.libraries.LibraryIndexCache.prewarmForStartup(
                        songs = MusicLibrary.songs,
                        songSort = SettingsLibrary.SongSort,
                        songDesc = SettingsLibrary.EnableDescending,
                        albumSort = SettingsLibrary.AlbumSortMode,
                        albumDesc = SettingsLibrary.AlbumSortDescending,
                        artistSort = SettingsLibrary.ArtistSortMode,
                        artistDesc = SettingsLibrary.ArtistSortDescending
                    )
                }
            }
        }
        yos.music.player.data.download.OfflineDownloadManager.init(this)
        MediaViewModelObject.isPlaying.value = false

        // The tiny committed preview is available before Activity's first composition.
        val cachedStatus = yos.music.player.data.playback.PlaybackStartupCache.read()
        var prefetchedArtwork: Uri? = null
        fun showStartupStatus(status: yos.music.player.data.libraries.PlayStatus) {
            val music = status.music ?: return
            val safePosition = yos.music.player.code.utils.player.sanitizePersistedPositionMs(
                status.position, music.duration, androidx.media3.common.Player.STATE_READY
            )
            yos.music.player.code.MediaController.restoredPlayStatus.value =
                if (safePosition == status.position) status else status.copy(position = safePosition)
            musicPlaying.value = music
            MediaViewModelObject.setNowPlayingBackground(music.uri?.toString(), music.thumb)
            music.thumb?.takeIf { it != prefetchedArtwork }?.let {
                prefetchedArtwork = it
                val width = yos.music.player.ui.widgets.nowPlayingArtworkWidth(this)
                coil.Coil.imageLoader(this).enqueue(
                    yos.music.player.ui.widgets.nowPlayingArtworkRequest(this, it, width)
                )
            }
        }
        cachedStatus?.let(::showStartupStatus)
        // Read current status independently of service binding and before the potentially large queue.
        startupStatus = appScope.async {
            MusicLibrary.loadPlayStatus().also { status ->
                withContext(Dispatchers.Main) {
                    if (yos.music.player.code.MediaController.livePlayer()?.currentMediaItem == null &&
                        (musicPlaying.value == null || musicPlaying.value === cachedStatus?.music)
                    ) {
                        showStartupStatus(status)
                    }
                }
            }
        }

        playbackEnabled = true
        ensurePlaybackConnection(resetRetries = true)
        appScope.launch { resumeRemoteScans(catalogLoad) }
    }

    internal fun playerUiStarted() {
        visibleActivities++
        recoveringFromCrash = false
        ensureRuntimeInitialized()
        ensurePlaybackConnection(resetRetries = true)
    }

    internal fun playerUiStopped() {
        visibleActivities--
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (mediaControl !== controller) return
            mediaControl = null
            if (visibleActivities > 0) retryConnection()
        }
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    private fun retryConnection() {
        if (visibleActivities <= 0 || pendingRetryRunnable != null) return
        val delayMs = playbackConnectRetryDelayMs(connectRetryAttempt) ?: return
        connectRetryAttempt++
        val runnable = Runnable {
            pendingRetryRunnable = null
            if (visibleActivities > 0) ensurePlaybackConnection(resetRetries = false)
        }
        pendingRetryRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun ensurePlaybackConnection(resetRetries: Boolean = false) {
        if (resetRetries) {
            cancelPendingRetry()
            connectRetryAttempt = 0
        }
        if (!playbackEnabled || connecting || mediaControl?.isConnected == true) return
        val token = SessionToken(this, ComponentName(this, YosPlaybackService::class.java))
        val pending = MediaController.Builder(this, token).setListener(controllerListener).buildAsync()
        connecting = true
        pending.addListener({
            connecting = false
            val next = try {
                pending.get().takeIf { it.isConnected }
            } catch (e: Exception) {
                android.util.Log.w("Flamingo", "Could not connect playback controller", e)
                null
            }
            if (next == null) {
                if (visibleActivities > 0) retryConnection()
                return@addListener
            }
            cancelPendingRetry()
            connectRetryAttempt = 0
            mediaControl = next
            val owner = YosPlaybackService.instance ?: return@addListener
            owner.syncPlaybackUiState()
            val initial = startupStatus
            startupStatus = null
            appScope.launch {
                try {
                    // A new session needs the most recent committed position, never
                    // the old process-start snapshot. Leave a live queue untouched.
                    if (needsRestore(owner)) {
                        restorePlayback(owner, initial?.await() ?: MusicLibrary.loadPlayStatus())
                    }
                } catch (e: Exception) {
                    android.util.Log.e("Flamingo", "Could not restore playback", e)
                }
            }
        }, { mainHandler.post(it) })
    }

    private suspend fun needsRestore(owner: YosPlaybackService): Boolean =
        withContext(PlaybackThread.dispatcher) {
            YosPlaybackService.instance === owner && owner.playerOnPlaybackThread()?.mediaItemCount == 0
        }

    private suspend fun restorePlayback(owner: YosPlaybackService, playStatusData: PlayStatus) {
        val savedMusic = playStatusData.music
        // There is no need to materialize a large saved queue on a
        // fresh launch or after the user has already started playback.
        if (savedMusic != null) {
            val playListData = MusicLibrary.loadPlayList()
            val savedPlayingMusicList = playListData.playingMusicList
            val restoredIndex = playbackIndex(savedPlayingMusicList.orEmpty(),
                playStatusData.queueIndex, savedMusic.uri) { it.uri }
            val queue = savedPlayingMusicList?.takeIf { restoredIndex >= 0 } ?: listOf(savedMusic)
            val source = playListData.sourceMusicList?.takeIf { restoredIndex >= 0 }
            // Hydrate restored queue snapshots against any fresher metadata already loaded in MusicLibrary.
            val librarySongs = MusicLibrary.songs
            val byUri = if (librarySongs.isNotEmpty()) {
                HashMap<android.net.Uri, yos.music.player.data.libraries.YosMediaItem>(librarySongs.size).apply {
                    for (song in librarySongs) {
                        song.uri?.let { put(it, song) }
                    }
                }
            } else emptyMap()
            val hydratedQueue = yos.music.player.code.utils.player.replaceItemsByKey(
                list = queue,
                updatesByKey = byUri,
                keyOf = { it.uri },
                shouldReplace = { old, fresh ->
                    old != fresh && yos.music.player.code.utils.player.shouldAcceptMetadataStatus(
                        old.tagScanStatus, fresh.tagScanStatus
                    )
                }
            )
            val hydratedSource = source?.let {
                yos.music.player.code.utils.player.replaceItemsByKey(
                    list = it,
                    updatesByKey = byUri,
                    keyOf = { item -> item.uri },
                    shouldReplace = { old, fresh ->
                        old != fresh && yos.music.player.code.utils.player.shouldAcceptMetadataStatus(
                            old.tagScanStatus, fresh.tagScanStatus
                        )
                    }
                )
            }
            val hydratedMusic = savedMusic.uri?.let { byUri[it] }?.takeIf { fresh ->
                yos.music.player.code.utils.player.shouldAcceptMetadataStatus(
                    savedMusic.tagScanStatus, fresh.tagScanStatus
                )
            } ?: savedMusic
            // Legacy saves inferred wander from a single item and repeat-off.
            // New saves distinguish an explicitly selected single song.
            val wander = playStatusData.wanderMode ?: (
                restoredIndex >= 0 && hydratedQueue.size == 1 && (hydratedSource?.size ?: 0) <= 1 &&
                    playStatusData.repeatMode == Player.REPEAT_MODE_OFF &&
                    (playListData.mainMusicList?.size ?: 0) > 1
                )
            val safePosition = yos.music.player.code.utils.player.sanitizePersistedPositionMs(
                playStatusData.position, hydratedMusic.duration, androidx.media3.common.Player.STATE_READY
            )
            if (!needsRestore(owner)) return
            yos.music.player.code.MediaController.prepare(
                hydratedMusic, hydratedQueue, safePosition,
                playStatusData.shuffleModeEnabled, playStatusData.repeatMode,
                play = false,
                sourceList = hydratedSource,
                restoredPlayCounted = playStatusData.playCounted,
                queueIndex = restoredIndex.coerceAtLeast(0),
                restoredWander = wander,
                restoreOwner = owner
            )
        }
    }

    private suspend fun resumeRemoteScans(catalogLoad: Job?) {
        // 清理过期标签缓存（超过 30 天未更新的标签，按天节流避免每次冷启动全量扫描 MMKV）
        try { yos.music.player.data.remote.RemoteTagDatabase.cleanupIfDue(30) } catch (_: Exception) {}

        // Wait for local visibility rules before resuming network work.
        try {
            catalogLoad?.join()
            // Hydrate any restored playback queue with metadata already persisted in MusicLibrary.
            val loadedSongs = MusicLibrary.songs
            if (loadedSongs.isNotEmpty()) {
                yos.music.player.code.MediaController.syncQueueMetadata(loadedSongs)
            }
            // 加载服务器配置并连接
            val savedConfigs = MusicLibrary.loadRemoteServers()
            if (!savedConfigs.isNullOrBlank()) {
                yos.music.player.data.remote.RemoteServerManager.loadConfigs(savedConfigs)
            }
            val pendingSongs = MusicLibrary.songs.filter {
                it.serverId != null && (it.tagScanStatus == "PENDING" ||
                    yos.music.player.data.remote.RemoteRetryManager.isRecoverable(it.tagScanStatus))
            }
            // 启动时恢复可重试状态
            pendingSongs.forEach {
                it.uri?.toString()?.let { uri ->
                    yos.music.player.data.remote.RemoteRetryManager.restoreFromTagStatus(
                        uri, it.serverId ?: "", it.uri?.path ?: "", it.tagScanStatus
                    )
                }
            }
            if (pendingSongs.isNotEmpty()) {
                val groups = pendingSongs.groupBy { it.serverId!! }
                for ((serverId, items) in groups) {
                    // 先连接服务器
                    try { yos.music.player.data.remote.RemoteServerManager.connect(serverId) } catch (_: Exception) {}
                    yos.music.player.data.remote.RemoteMetadataScanner.startBackgroundScan(items, serverId)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

class UriTypeAdapter : TypeAdapter<Uri>() {
    override fun write(out: JsonWriter, value: Uri?) {
        if (value == null) out.nullValue() else out.value(value.toString())
    }

    override fun read(`in`: JsonReader): Uri {
        return Uri.parse(`in`.nextString())
    }
}
