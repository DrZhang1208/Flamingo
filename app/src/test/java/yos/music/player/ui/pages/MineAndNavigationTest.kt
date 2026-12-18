package yos.music.player.ui.pages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import yos.music.player.data.libraries.LibraryIndexCache
import yos.music.player.data.libraries.TabTransitionMode
import yos.music.player.data.libraries.YosMediaItem
import yos.music.player.ui.NavigationTransitions
import yos.music.player.ui.UI
import yos.music.player.ui.pages.settings.computeStorageBreakdown
import yos.music.player.ui.pages.settings.formatStorageSize
import yos.music.player.ui.theme.resolveClampedSmoothness
import yos.music.player.ui.theme.smoothCornerExtent

class MineAndNavigationTest {

    private val home = "主页"
    private val playlists = "歌单"
    private val library = "资料库"
    private val mine = "我的"

    private val settingsRoutes = setOf(
        UI.Settings.Main,
        UI.Settings.RemoteServerManagement,
        UI.Settings.DownloadAndCache,
        UI.Settings.About,
        UI.Settings.LibraryOverview
    )

    @Test
    fun fourTabMappingFollowsHomePlaylistsLibraryMineOrder() {
        assertEquals(0, MainTabIndex.pageIndexForLabel(home, home, playlists, library, mine))
        assertEquals(1, MainTabIndex.pageIndexForLabel(playlists, home, playlists, library, mine))
        assertEquals(2, MainTabIndex.pageIndexForLabel(library, home, playlists, library, mine))
        assertEquals(3, MainTabIndex.pageIndexForLabel(mine, home, playlists, library, mine))

        assertEquals(home, MainTabIndex.labelForPageIndex(0, home, playlists, library, mine))
        assertEquals(playlists, MainTabIndex.labelForPageIndex(1, home, playlists, library, mine))
        assertEquals(library, MainTabIndex.labelForPageIndex(2, home, playlists, library, mine))
        assertEquals(mine, MainTabIndex.labelForPageIndex(3, home, playlists, library, mine))
    }

    @Test
    fun tabSlideDirectionAlwaysUsesSingleTabUnitStepRegardlessOfGap() {
        assertEquals(1, MainTabIndex.slideDirection(MainTabIndex.HOME, MainTabIndex.PLAYLISTS))
        assertEquals(1, MainTabIndex.slideDirection(MainTabIndex.HOME, MainTabIndex.LIBRARY))
        assertEquals(1, MainTabIndex.slideDirection(MainTabIndex.HOME, MainTabIndex.MINE))
        assertEquals(-1, MainTabIndex.slideDirection(MainTabIndex.MINE, MainTabIndex.HOME))
        assertEquals(-1, MainTabIndex.slideDirection(MainTabIndex.LIBRARY, MainTabIndex.HOME))
        assertEquals(0, MainTabIndex.slideDirection(MainTabIndex.LIBRARY, MainTabIndex.LIBRARY))

        val state = MainTabState(MainTabIndex.HOME)
        state.animateTo(MainTabIndex.MINE)
        assertEquals(MainTabIndex.MINE, state.currentPage)
        assertEquals(true, state.animateNextTransition)

        state.snapTo(MainTabIndex.PLAYLISTS)
        assertEquals(MainTabIndex.PLAYLISTS, state.currentPage)
        assertEquals(false, state.animateNextTransition)

        state.animateTo(99)
        assertEquals(MainTabIndex.MINE, state.currentPage)
    }

    @Test
    fun rapidTabSlidePlanPreventsOverlapAndReversesSeamlessly() {
        // Jump from HOME (0) -> MINE (3): single-page forward slide
        val forward = MainTabIndex.planSlide(
            currentOutgoing = null,
            currentIncoming = MainTabIndex.HOME,
            currentDirection = 0,
            currentProgress = 1f,
            targetPage = MainTabIndex.MINE,
            animate = true
        )
        assertEquals(MainTabIndex.HOME, forward.outgoingPage)
        assertEquals(MainTabIndex.MINE, forward.incomingPage)
        assertEquals(1, forward.direction)
        assertEquals(0f, forward.initialProgress, 1e-4f)

        // Rapid tap back to HOME at 40% progress: mirrors progress to 0.6 and reverses cleanly
        val reversed = MainTabIndex.planSlide(
            currentOutgoing = forward.outgoingPage,
            currentIncoming = forward.incomingPage,
            currentDirection = forward.direction,
            currentProgress = 0.4f,
            targetPage = MainTabIndex.HOME,
            animate = true
        )
        assertEquals(MainTabIndex.MINE, reversed.outgoingPage)
        assertEquals(MainTabIndex.HOME, reversed.incomingPage)
        assertEquals(-1, reversed.direction)
        assertEquals(0.6f, reversed.initialProgress, 1e-4f)

        // Rapid tap to 3rd tab (LIBRARY) at 30% progress keeps visually dominant page (HOME) as outgoing
        val redirected = MainTabIndex.planSlide(
            currentOutgoing = MainTabIndex.HOME,
            currentIncoming = MainTabIndex.MINE,
            currentDirection = 1,
            currentProgress = 0.3f,
            targetPage = MainTabIndex.LIBRARY,
            animate = true
        )
        assertEquals(MainTabIndex.HOME, redirected.outgoingPage)
        assertEquals(MainTabIndex.LIBRARY, redirected.incomingPage)
        assertEquals(1, redirected.direction)

        // Edge-to-edge lock invariant: |incomingX - outgoingX| == width for every progress
        val width = 1080
        for (dir in listOf(-1, 1)) {
            for (step in 0..10) {
                val p = step / 10f
                val (outX, inX) = MainTabIndex.computeLockedOffsets(width, dir, p)
                assertEquals(dir * width.toFloat(), inX - outX, 1e-3f)
            }
        }
    }

    @Test
    fun smoothCornerClampingPreventsSelfIntersectionOnButtonsAndIcons() {
        // 48dp button (maxExtent = 24) with 16dp radius: clamped smoothness keeps p7 <= 24
        val buttonN = resolveClampedSmoothness(rad = 16f, desiredN = 0.5f, maxExtent = 24f)
        assertTrue(buttonN in 0.2f..0.4f)
        assertTrue(smoothCornerExtent(16f, buttonN) <= 24.001f)

        // 30dp icon (maxExtent = 15) with 8.5dp radius: clamped smoothness keeps p7 <= 15
        val iconN = resolveClampedSmoothness(rad = 8.5f, desiredN = 0.5f, maxExtent = 15f)
        assertTrue(iconN in 0.3f..0.5f)
        assertTrue(smoothCornerExtent(8.5f, iconN) <= 15.001f)

        // Large card (maxExtent = 150) with 22dp radius: preserves full desired smoothness 0.5f
        val cardN = resolveClampedSmoothness(rad = 22f, desiredN = 0.5f, maxExtent = 150f)
        assertEquals(0.5f, cardN, 1e-5f)
    }

    @Test
    fun highlightResolvesMineForSettingsAndCacheSubroutes() {
        assertEquals(
            mine,
            MainTabIndex.resolveHighlightedLabel(
                route = UI.Settings.RemoteServerManagement,
                pagerTargetPage = MainTabIndex.HOME,
                settingsRoutes = settingsRoutes,
                homeLabel = home,
                playlistsLabel = playlists,
                libraryLabel = library,
                mineLabel = mine
            )
        )
        assertEquals(
            mine,
            MainTabIndex.resolveHighlightedLabel(
                route = UI.Settings.DownloadAndCache,
                pagerTargetPage = MainTabIndex.LIBRARY,
                settingsRoutes = settingsRoutes,
                homeLabel = home,
                playlistsLabel = playlists,
                libraryLabel = library,
                mineLabel = mine
            )
        )
        assertEquals(
            mine,
            MainTabIndex.resolveHighlightedLabel(
                route = "RemoteFolderPicker/srv-1",
                pagerTargetPage = MainTabIndex.MINE,
                settingsRoutes = settingsRoutes,
                homeLabel = home,
                playlistsLabel = playlists,
                libraryLabel = library,
                mineLabel = mine
            )
        )
        assertEquals(
            playlists,
            MainTabIndex.resolveHighlightedLabel(
                route = UI.PlayLists,
                pagerTargetPage = MainTabIndex.LIBRARY,
                settingsRoutes = settingsRoutes,
                homeLabel = home,
                playlistsLabel = playlists,
                libraryLabel = library,
                mineLabel = mine
            )
        )
        assertEquals(
            playlists,
            MainTabIndex.resolveHighlightedLabel(
                route = UI.HomePage,
                pagerTargetPage = MainTabIndex.PLAYLISTS,
                settingsRoutes = settingsRoutes,
                homeLabel = home,
                playlistsLabel = playlists,
                libraryLabel = library,
                mineLabel = mine
            )
        )
    }

    @Test
    fun navigationParallaxOffsetMatchesExpectedRatio() {
        assertEquals(-280, NavigationTransitions.parallaxOffset(1000))
        assertEquals(0, NavigationTransitions.parallaxOffset(0))
    }

    @Test
    fun libraryIndexCacheHitsForSameSongListAndInvalidatesOnChange() {
        LibraryIndexCache.clear()
        val songsA = emptyList<YosMediaItem>()
        assertNull(LibraryIndexCache.peekAlbumIndex(songsA))
        val computedA = LibraryIndexCache.getOrComputeAlbumIndex(songsA)
        assertSame(computedA, LibraryIndexCache.peekAlbumIndex(songsA))

        val songsB = listOf<YosMediaItem>()
        LibraryIndexCache.putSortedSongs(songsA, sortMode = 1, descending = false, sorted = songsA)
        assertSame(songsA, LibraryIndexCache.peekSortedSongs(songsA, sortMode = 1, descending = false))
        assertNull(LibraryIndexCache.peekSortedSongs(songsA, sortMode = 1, descending = true))
        LibraryIndexCache.clear()
        assertNull(LibraryIndexCache.peekAlbumIndex(songsB))
    }

    @Test
    fun storageSizeFormattingCoversUnits() {
        assertEquals("0 B", formatStorageSize(-10L))
        assertEquals("512 B", formatStorageSize(512L))
        assertEquals("2.5 KB", formatStorageSize(2560L))
        assertEquals("12.5 MB", formatStorageSize((12.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", formatStorageSize((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun storageBreakdownComputesFractionsAndLimitUsage() {
        val breakdown = computeStorageBreakdown(
            audioBytes = 750L * 1024L * 1024L,
            coverBytes = 250L * 1024L * 1024L,
            limitMb = 1000
        )
        assertEquals(1000L * 1024L * 1024L, breakdown.totalBytes)
        assertEquals(0.75f, breakdown.audioFraction, 0.001f)
        assertEquals(0.25f, breakdown.coverFraction, 0.001f)
        assertEquals(0.75f, breakdown.limitUsageFraction!!, 0.001f)

        val unlimited = computeStorageBreakdown(audioBytes = 1024L, coverBytes = 0L, limitMb = 0)
        assertNull(unlimited.limitUsageFraction)
    }

    @Test
    fun mineDurationFormatsCleanly() {
        assertEquals("0 分钟", formatMineDurationShort(0L))
        assertEquals("45 分钟", formatMineDurationShort(45L * 60_000L))
        assertEquals("2 小时", formatMineDurationShort(120L * 60_000L))
        assertEquals("1h 25m", formatMineDurationShort(85L * 60_000L))
    }

    @Test
    fun tabFadeTransitionDefaultsAndReversesContinuously() {
        assertEquals(TabTransitionMode.FADE, TabTransitionMode.fromKey(null))
        assertEquals(TabTransitionMode.FADE, TabTransitionMode.fromKey("unknown"))
        assertEquals(TabTransitionMode.FADE, TabTransitionMode.fromKey("fade"))
        assertEquals(TabTransitionMode.SLIDE, TabTransitionMode.fromKey("slide"))

        // Optical cross-dissolve: outgoing stays opaque (1f) underneath while incoming fades 0 -> 1.
        assertEquals(1f to 0f, MainTabIndex.computeFadeAlphas(0f))
        assertEquals(1f to 0.5f, MainTabIndex.computeFadeAlphas(0.5f))
        assertEquals(1f to 1f, MainTabIndex.computeFadeAlphas(1f))

        val fadePlan = MainTabIndex.planSlide(
            currentOutgoing = null,
            currentIncoming = MainTabIndex.HOME,
            currentDirection = 0,
            currentProgress = 1f,
            targetPage = MainTabIndex.LIBRARY,
            animate = true,
            baseDurationMs = MainTabIndex.TAB_FADE_DURATION_MS,
            minReversalMs = MainTabIndex.TAB_FADE_MIN_REVERSAL_MS
        )
        assertEquals(MainTabIndex.TAB_FADE_DURATION_MS, fadePlan.durationMs)
        assertEquals(MainTabIndex.HOME, fadePlan.outgoingPage)
        assertEquals(MainTabIndex.LIBRARY, fadePlan.incomingPage)

        val reversed = MainTabIndex.planSlide(
            currentOutgoing = fadePlan.outgoingPage,
            currentIncoming = fadePlan.incomingPage,
            currentDirection = fadePlan.direction,
            currentProgress = 0.35f,
            targetPage = MainTabIndex.HOME,
            animate = true,
            baseDurationMs = MainTabIndex.TAB_FADE_DURATION_MS,
            minReversalMs = MainTabIndex.TAB_FADE_MIN_REVERSAL_MS
        )
        assertEquals(0.65f, reversed.initialProgress, 1e-4f)
        assertTrue(reversed.durationMs in MainTabIndex.TAB_FADE_MIN_REVERSAL_MS..MainTabIndex.TAB_FADE_DURATION_MS)
    }
}
