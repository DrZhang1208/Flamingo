package yos.music.player.ui.widgets.basic

import android.annotation.SuppressLint
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import yos.music.player.ui.theme.YosRoundedCornerShape

private val defaultCorner = 16.dp
private val defaultPadding = 20.dp
private val DefaultRoundColumnShape = YosRoundedCornerShape(defaultCorner)
private val FirstRowShape = YosRoundedCornerShape(topStart = defaultCorner, topEnd = defaultCorner)
private val LastRowShape = YosRoundedCornerShape(bottomStart = defaultCorner, bottomEnd = defaultCorner)

@Composable
fun RoundColumn(
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier.padding(horizontal = defaultPadding),
    shape: Shape = DefaultRoundColumnShape,
    backgroundColor: Color = MaterialTheme.colorScheme.onSecondary,
    content: @Composable () -> Unit
) {
    Column(modifier.fillMaxWidth().clip(shape).background(backgroundColor)) {
        content()
    }
}

fun LazyListScope.yosRoundColumn(content: RoundColumnLazyListScope.() -> Unit) {
    content.invoke(RoundColumnLazyListScope(this))
}

class RoundColumnLazyListScope(private val lazyListScope: LazyListScope) : LazyListScope {

    @ExperimentalFoundationApi
    override fun stickyHeader(
        key: Any?,
        contentType: Any?,
        content: @Composable (LazyItemScope.() -> Unit)
    ) {
        lazyListScope.stickyHeader(key, contentType) {
            RoundColumn {
                content()
            }
        }
    }

    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable (LazyItemScope.() -> Unit)
    ) {
        lazyListScope.item(key, contentType) {
            RoundColumn {
                content()
            }
        }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable (LazyItemScope.(index: Int) -> Unit)
    ) {
        lazyListScope.items(count, key, contentType) { index ->
            val shape = when {
                count == 1 -> DefaultRoundColumnShape
                index == 0 -> FirstRowShape
                index == count - 1 -> LastRowShape
                else -> RectangleShape
            }
            RoundColumn(shape = shape) { itemContent(this, index) }
        }
    }
}
