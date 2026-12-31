package yos.music.player.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridPrefetchScope
import androidx.compose.foundation.lazy.grid.LazyGridPrefetchStrategy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy

/** Activity-local. Overlapping transitions must all settle before speculative work resumes. */
@Stable
internal class TransitionWork {
    private val sources = mutableStateListOf<State<Boolean>>()
    val moving by derivedStateOf(structuralEqualityPolicy()) { sources.any { it.value } }

    // Prefetch callbacks run in layout. Do not subscribe layout to motion.
    fun canPrefetch() = Snapshot.withoutReadObservation { !moving }

    fun register(source: State<Boolean>): () -> Unit {
        sources.add(source)
        return { sources.remove(source) }
    }
}

internal val LocalTransitionWork = staticCompositionLocalOf<TransitionWork?> { null }

internal val LocalBackgroundUiPaused = staticCompositionLocalOf<State<Boolean>> {
    mutableStateOf(false)
}

@Composable
internal fun TrackTransition(active: () -> Boolean) {
    val work = LocalTransitionWork.current ?: return
    val current by rememberUpdatedState(active)
    DisposableEffect(work) {
        val remove = work.register(derivedStateOf(structuralEqualityPolicy()) { current() })
        onDispose(remove)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberTransitionListState(nestedCount: Int = 2): LazyListState {
    val work = LocalTransitionWork.current
    val strategy = remember(work, nestedCount) {
        val normal = LazyListPrefetchStrategy(nestedPrefetchItemCount = nestedCount)
        if (work == null) normal else object : LazyListPrefetchStrategy by normal {
            override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) {
                if (work.canPrefetch()) {
                    with(normal) { onScroll(delta, layoutInfo) }
                }
            }

            override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) {
                if (work.canPrefetch()) {
                    with(normal) { onNestedPrefetch(firstVisibleItemIndex) }
                }
            }
        }
    }
    return rememberLazyListState(prefetchStrategy = strategy)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberTransitionGridState(): LazyGridState {
    val work = LocalTransitionWork.current
    val strategy = remember(work) {
        val normal = LazyGridPrefetchStrategy()
        if (work == null) normal else object : LazyGridPrefetchStrategy by normal {
            override fun LazyGridPrefetchScope.onScroll(delta: Float, layoutInfo: LazyGridLayoutInfo) {
                if (work.canPrefetch()) with(normal) { onScroll(delta, layoutInfo) }
            }

            override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) {
                if (work.canPrefetch()) with(normal) { onNestedPrefetch(firstVisibleItemIndex) }
            }
        }
    }
    return rememberLazyGridState(prefetchStrategy = strategy)
}
