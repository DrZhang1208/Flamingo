package yos.music.player.data.libraries

import androidx.compose.runtime.Stable
import com.funny.data_saver.core.mutableDataSaverStateOf
import yos.music.liquidglass.LiquidGlassRenderMode
import yos.music.player.data.SettingsSaver

@Stable
object SettingsLibrary {
    // Mutable snapshot-backed preferences must not mark their getters @Stable: doing so
    // lets the Compose compiler omit these values from remember invalidation checks.

    /**
     * 一次性预加载所有设置值到内存。
     * 在 Application 的后台线程中调用，避免 UI 线程首次访问时触发 MMKV 磁盘 IO。
     */
    fun preload() {
        try {
            // 触发所有 mutableDataSaverStateOf 的 lazy 初始化
            NowPlayingShowVolumeBar
            CustomTheme
            ScreenCornerSet
            ScreenCorner
            SongSort
            ArtistSortMode
            ArtistSortDescending
            AlbumSortMode
            AlbumSortDescending
            EnableDescending
            PlaylistSongSort
            PlaylistSongDescending
            FolderSongSort
            FolderSongDescending
            RecentAddedSongSort
            RecentAddedSongDescending
            RecentPlayedSongSort
            RecentPlayedSongDescending
            NowPlayingTranslation
            RefreshEveryTime
            LyricFontWeight
            LyricFontScale
            LyricFontSize
            TranslationFontSize
            LyricLineBalance
            LyricBlurEffect
            EnableWordByWordLyric
            LyricTimingOffsetMs
            LyricPreferEmbedded
            LyricCustomFontEnabled
            LyricCustomFontPath
            LyricCustomFontName
            MssGpuAccelerationEnabled
            NowplayingBackgroundEffect
            liquidGlassRenderMode
            TabTransitionStyle
            CollapseTabBarOnScroll
            LyricsHideControls
            NotificationEnableIcon
            NotificationSmallerIcon
            FadePlay
            ListenHistory
            StatusBarLyricEnabled
            StatusBarLyricHooked
            SuperLyricAPIEnabled
            SuperLyricAPIHooked
            TickerLyricEnabled
            LyriconEnabled
            MediaSessionLyricEnabled
            MediaSessionLyricTranslationEnabled
            ColorOsLockScreenLyricEnabled
            ColorOsLockScreenLyricProviderEnabled
            AudioAttributes
            Codec
            HardwareAudioTrackPlayBackParams
            AudioFloatOutput
            ReplayGainMode
            CrossfadeDurationSec
            CrossfadeDisableForAlbum
            RecentSearchQueries
            RemoteCacheSizeMB
            BackupWebDavUrl
            BackupWebDavUsername
            BackupWebDavPath
            BackupWebDavSkipSsl
            EnableExcludeSongsUnderOneMinute
            DebugLyricEnableHighlight
            DebugLyricEnableGlow
            DebugLyricEnableUplift
            DebugLyricEnableSmoothVelocity
            DebugLyricEnableEmaGlow
        } catch (_: Exception) {}
    }

    /**
     * 是否显示音量条
     */
    var NowPlayingShowVolumeBar by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_nowplaying_show_volume_bar",
        initialValue = true
    )

    /**
     * 定时关闭"延长到整首歌曲播完"的最近选择，弹窗默认跟随该状态
     */
    var SleepTimerExtendToSongEnd by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_sleep_timer_extend_to_song_end",
        initialValue = false
    )

    /**
     * 定时关闭最近设置的时长（分钟，5–120 且为 5 的倍数），弹窗默认跟随该时长
     */
    var SleepTimerMinutes by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_sleep_timer_minutes",
        initialValue = 15
    )

    /**
     * 应用主题
     */
    var CustomTheme by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_theme",
        initialValue = "Auto"
    )

    /**
     * 是否已设置过屏幕圆角大小
     */
    var ScreenCornerSet by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_corner_set",
        initialValue = false
    )

    /**
     * 屏幕圆角大小
     */
    var ScreenCorner by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_corner",
        initialValue = "30"
    )

    /**
     * 歌曲排序
     */
    var SongSort by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "yos_player_song_sort",
        initialValue = SongSortEnum.MUSIC_TITLE.ordinal
    )

    @Stable
    enum class SongSortEnum {
        MUSIC_TITLE, MUSIC_DURATION, ARTIST_NAME, MODIFIED_DATE, MUSIC_ADD_DATE, MUSIC_ALBUM, PLAY_COUNT,
        // 追加在末尾，不打乱已持久化的旧序号。表示“保持调用方传入的原始顺序”，
        // 用于最近播放这类顺序本身即含义义（按时间）的列表，不参与升/降序切换。
        ORIGINAL_ORDER
    }

    var ArtistSortMode by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_artist_sort", initialValue = 0)

    var ArtistSortDescending by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_artist_descending", initialValue = false)

    var AlbumSortMode by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_album_sort", initialValue = 0)

    var AlbumSortDescending by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_album_descending", initialValue = false)

    var LibraryCategoryOrder by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_category_order", initialValue = "")
    var LibraryCategoryHidden by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_category_hidden", initialValue = "composers,favorites,recent_added")

    var GenreSortMode by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_genre_sort", initialValue = 0)
    var GenreSortDescending by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_genre_sort_desc", initialValue = false)

    var FolderListSortMode by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_folder_list_sort", initialValue = 0)
    var FolderListSortDescending by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_folder_list_sort_desc", initialValue = false)

    var DecadeSortMode by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_decade_sort", initialValue = 0)
    var DecadeSortDescending by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_decade_sort_desc", initialValue = true)

    var ComposerSortMode by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_composer_sort", initialValue = 0)
    var ComposerSortDescending by mutableDataSaverStateOf(dataSaverInterface = SettingsSaver, key = "library_composer_sort_desc", initialValue = false)

    /**
     * 启用降序（资料库 - 歌曲列表，即「资料库→歌曲」）
     */
    var EnableDescending by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "yos_player_enable_descending",
        initialValue = false
    )

    // 以下为各列表入口各自独立的排序偏好：歌单内歌曲、文件夹内歌曲、主页「最近添加」「最近播放」，
    // 均不与上面的资料库歌曲排序共享，互不影响（NormalMusic 页面按来源类别读取对应一组）

    var PlaylistSongSort by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "library_playlist_song_sort",
        initialValue = SongSortEnum.MUSIC_TITLE.ordinal
    )
    var PlaylistSongDescending by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "library_playlist_song_descending", initialValue = false
    )

    var FolderSongSort by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "library_folder_song_sort",
        initialValue = SongSortEnum.MUSIC_TITLE.ordinal
    )
    var FolderSongDescending by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "library_folder_song_descending", initialValue = false
    )

    /** 主页「最近添加」：默认按添加时间倒序 */
    var RecentAddedSongSort by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "home_recent_added_song_sort",
        initialValue = SongSortEnum.MUSIC_ADD_DATE.ordinal
    )
    var RecentAddedSongDescending by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "home_recent_added_song_descending", initialValue = true
    )

    /** 主页「最近播放」：默认保持传入顺序（已经是按播放时间倒序） */
    var RecentPlayedSongSort by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "home_recent_played_song_sort",
        initialValue = SongSortEnum.ORIGINAL_ORDER.ordinal
    )
    var RecentPlayedSongDescending by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver, key = "home_recent_played_song_descending", initialValue = false
    )

    /**
     * 逐字歌词
     */
    var EnableWordByWordLyric by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "yos_player_word_by_word_lyric",
        initialValue = true
    )

    /**
     * 歌词界面 - 翻译
     */
    val nowPlayingTranslationState = mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "now_playing_translation",
        initialValue = true
    )
    var NowPlayingTranslation by nowPlayingTranslationState

    /**
     * 歌词界面 - 罗马音（独立于翻译开关）
     */
    val nowPlayingRomajiState = mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "now_playing_romaji",
        initialValue = true
    )
    var NowPlayingRomaji by nowPlayingRomajiState

    /**
     * 每次启动时刷新媒体库
     */
    var RefreshEveryTime by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_library_refresh_everytime",
        initialValue = false
    )

    /**
     * 歌词字体字重
     */
    var LyricFontWeight by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_font_weight",
        initialValue = "Bold"
    )

    /** APK-compatible lyric font multiplier. Renderers clamp it to 0.8..1.2. */
    var LyricFontScale by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_font_scale",
        initialValue = 1f
    )

    /**
     * 歌词字体大小
     */
    var LyricFontSize by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_font_size",
        initialValue = 32
    )

    /**
     * 翻译字体大小
     */
    var TranslationFontSize by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_translation_font_size",
        initialValue = 20
    )

    /**
     * 歌词平衡行模式
     */
    var LyricLineBalance by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_line_balance",
        initialValue = false
    )

    /**
     * 歌词模糊效果
     */
    var LyricBlurEffect by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_blur_effect",
        initialValue = false
    )

    /** 全局歌词校时，正值提前、负值延后，单位毫秒。 */
    var LyricTimingOffsetMs by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_gradient_timing_offset_ms",
        initialValue = 0
    )

    var LyricPreferEmbedded by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_prefer_embedded",
        initialValue = true
    )

    var LyricCustomFontEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_custom_font_enabled",
        initialValue = false
    )

    var LyricCustomFontPath by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_custom_font_path",
        initialValue = ""
    )

    var LyricCustomFontName by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_lyric_custom_font_name",
        initialValue = ""
    )

    var MssGpuAccelerationEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_mss_gpu_acceleration_enabled",
        initialValue = true
    )

    /**
     * 播放界面背景动态效果
     */
    var NowplayingBackgroundEffect by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_nowplaying_background_effect",
        initialValue = false
    )

    private const val GLASS_MODE_KEY = "settings_performance_ui_liquid_glass_mode"
    private const val LEGACY_BLUR_KEY = "settings_performance_ui_blur_effect"

    // 首次读取时完成迁移，避免页面先于后台预加载显示旧模式。
    private val glassModeSetting by lazy {
        val hasLegacySwitch = SettingsSaver.contains(LEGACY_BLUR_KEY)
        val saved = SettingsSaver.readData(GLASS_MODE_KEY, "")
        // 老版本即使选择了液态玻璃也会写入旧开关，优先保留明确的档位。
        if ((hasLegacySwitch && saved.isEmpty()) || !LiquidGlassRenderMode.fromKey(saved).isLiquidGlass) {
            SettingsSaver.saveData(GLASS_MODE_KEY, LiquidGlassRenderMode.GLASS_STANDARD.key)
        }
        if (hasLegacySwitch) SettingsSaver.remove(LEGACY_BLUR_KEY)
        mutableDataSaverStateOf(
            dataSaverInterface = SettingsSaver,
            key = GLASS_MODE_KEY,
            initialValue = LiquidGlassRenderMode.GLASS_ULTRA.key,
            async = false
        )
    }

    val liquidGlassRenderMode: LiquidGlassRenderMode
        get() = LiquidGlassRenderMode.fromKey(glassModeSetting.value)

    fun setLiquidGlassRenderMode(mode: LiquidGlassRenderMode) {
        glassModeSetting.value = if (mode.isLiquidGlass) mode.key else LiquidGlassRenderMode.GLASS_STANDARD.key
    }

    /**
     * 主界面底栏 Tab 切换动画模式（渐变 / 平移，默认渐变）
     */
    var TabTransitionStyle by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_tab_transition_style",
        initialValue = TabTransitionMode.FADE.key,
        async = false
    )

    val tabTransitionMode: TabTransitionMode
        get() = TabTransitionMode.fromKey(TabTransitionStyle)

    fun setTabTransitionMode(mode: TabTransitionMode) {
        TabTransitionStyle = mode.key
    }

    var CollapseTabBarOnScroll by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_collapse_tab_bar_on_scroll",
        initialValue = true,
        async = false
    )

    /**
     * 歌词页自动隐藏控制按钮
     */
    var LyricsHideControls by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_ui_lyrics_hide_controls",
        initialValue = true
    )

    /**
     * 媒体通知-额外的媒体图标
     */
    var NotificationEnableIcon by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_notification_enable_icon",
        initialValue = true
    )

    /**
     * 媒体通知-小一号图标
     */
    var NotificationSmallerIcon by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_performance_notification_smaller_icon",
        initialValue = false
    )

    /**
     * 渐入渐出播放
     */
    var FadePlay by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_fade_in_out",
        initialValue = true
    )

    /**
     * 播放历史
     */
    var ListenHistory by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_play_history",
        initialValue = true
    )

    /**
     * 状态栏歌词
     */
    var StatusBarLyricEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "lyricGetterAPIEnabled",
        initialValue = false
    )

    /**
     * 状态栏歌词 Hook 状态
     */
    var StatusBarLyricHooked by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "lyricGetterAPIHooked",
        initialValue = false
    )

    var SuperLyricAPIEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "superLyricAPIEnabled",
        initialValue = false
    )

    var SuperLyricAPIHooked by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "superLyricAPIHooked",
        initialValue = false
    )

    var TickerLyricEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "ticker_lyric_enabled",
        initialValue = false
    )

    var LyriconEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "lyriconEnabled",
        initialValue = false
    )

    var MediaSessionLyricEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "media_session_lyric_enabled",
        initialValue = false
    )

    var MediaSessionLyricTranslationEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "media_session_lyric_trans_enabled",
        initialValue = false
    )

    var ColorOsLockScreenLyricEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "coloros_lock_screen_lyric_enabled",
        initialValue = false
    )

    var ColorOsLockScreenLyricProviderEnabled by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "coloros_lock_screen_lyric_provider_enabled",
        initialValue = false
    )

    /**
     * ExoPlayer行为 - 音频属性
     */
    var AudioAttributes by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_exoplayer_audio_attributes",
        initialValue = true
    )

    /**
     * ExoPlayer解码 - 编解码器
     */
    var Codec by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_exoplayer_codec",
        initialValue = "Auto"
    )

    /**
     * ExoPlayer解码 - 硬件音频轨道播放参数
     */
    var HardwareAudioTrackPlayBackParams by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_exoplayer_hardware_audio_track_playback_params",
        initialValue = false
    )

    /**
     * ExoPlayer解码 - 音频浮点输出
     */
    var AudioFloatOutput by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_exoplayer_audio_float_output",
        initialValue = false
    )

    var RemoteCacheSizeMB by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "remote_cache_size_mb",
        initialValue = 512
    )

    var DownloadWifiOnly by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_download_wifi_only",
        initialValue = false,
        async = false
    )

    var DownloadsSongSort by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "downloads_song_sort",
        initialValue = SongSortEnum.ORIGINAL_ORDER.ordinal,
        async = false
    )

    var DownloadsSongDescending by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "downloads_song_descending",
        initialValue = false,
        async = false
    )

    /**
     * 排除一分钟以内的歌曲
     */
    var EnableExcludeSongsUnderOneMinute by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_library_enable_exclude_songs_under_one_minute",
        initialValue = true
    )

    // ── 逐字歌词调试开关 ─────────────────────────────────────────────
    // 全部默认开启，与正式逐字歌词效果一致。逐项关闭可以隔离每个 pass，
    // 用于定位闪烁等渲染问题。

    /**
     * Debug: 启用逐字高光绘制。关闭则当前行只显示暗色底图，便于观察上浮/EMA 等基础层。
     */
    var DebugLyricEnableHighlight by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "debug_lyric_enable_highlight",
        initialValue = true
    )

    /**
     * Debug: 启用高光右侧光晕羽化。关闭则只剩硬边遮罩，无渐变拖尾。
     */
    var DebugLyricEnableGlow by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "debug_lyric_enable_glow",
        initialValue = true
    )

    /**
     * Debug: 启用逐字上浮。关闭则全行不再做 Y 位移（仍走 per-char 裁剪逻辑）。
     */
    var DebugLyricEnableUplift by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "debug_lyric_enable_uplift",
        initialValue = true
    )

    /**
     * Debug: 启用 Hermite 平滑变速。关闭则字内进度走线性，便于核对原始时间映射。
     */
    var DebugLyricEnableSmoothVelocity by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "debug_lyric_enable_smooth_velocity",
        initialValue = true
    )

    /**
     * Debug: 启用 EMA 平滑光晕宽度。关闭则光晕宽度直接采用瞬时值。
     */
    var DebugLyricEnableEmaGlow by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "debug_lyric_enable_ema_glow",
        initialValue = true
    )

    /** 音量均衡 (ReplayGain)：Off / Track / Album，立即生效 */
    var ReplayGainMode by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_replay_gain_mode",
        initialValue = "Off"
    )

    /** 切歌平滑过渡时长（秒）：0 表示关闭 */
    var CrossfadeDurationSec by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_crossfade_sec",
        initialValue = 0
    )

    /** 整张专辑顺序播放时自动关闭平滑过渡（对齐 Apple Music 27） */
    var CrossfadeDisableForAlbum by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "settings_audio_crossfade_disable_for_album",
        initialValue = true
    )

    /** 搜索页最近搜索词（换行分隔，最多保留 6 条） */
    var RecentSearchQueries by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "library_recent_search_queries",
        initialValue = ""
    )

    /** 独立备份 WebDAV 配置（密码单独存入 EncryptedSharedPreferences，不与音乐来源共享） */
    var BackupWebDavUrl by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "backup_webdav_url",
        initialValue = ""
    )

    var BackupWebDavUsername by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "backup_webdav_username",
        initialValue = ""
    )

    var BackupWebDavPath by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "backup_webdav_path",
        initialValue = "/flamingo_backup.json"
    )

    var BackupWebDavSkipSsl by mutableDataSaverStateOf(
        dataSaverInterface = SettingsSaver,
        key = "backup_webdav_skip_ssl",
        initialValue = false
    )
}

internal fun parseRecentSearches(raw: String): List<String> =
    raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(6).toList()

internal fun appendRecentSearch(raw: String, query: String, limit: Int = 6): String {
    val clean = query.trim().replace("\n", " ").replace("\r", " ")
    if (clean.isEmpty()) return raw
    val existing = parseRecentSearches(raw).filterNot { it.equals(clean, ignoreCase = true) }
    return (listOf(clean) + existing).take(limit).joinToString("\n")
}

@Stable
enum class TabTransitionMode(val key: String) {
    FADE("fade"),
    SLIDE("slide");

    companion object {
        fun fromKey(key: String?): TabTransitionMode =
            entries.firstOrNull { it.key == key } ?: FADE
    }
}
