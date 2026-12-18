package yos.music.player.ui.widgets.basic

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import yos.music.player.R

@Composable
internal fun LibrarySortDialog(
    options: List<String>,
    selected: Int,
    descending: Boolean,
    anchorBounds: Rect = Rect.Zero,
    controller: FloatingPopupMenuController? = null,
    onSelect: (Int, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sortItems = options.mapIndexed { index, label ->
        val isSelected = index == selected
        FloatingMenuItem(
            label = label,
            isSelected = isSelected,
            trailingIcon = if (isSelected) {
                if (descending) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward
            } else {
                null
            },
            onClick = { onSelect(index, if (isSelected) !descending else descending) }
        )
    }

    FloatingPopupMenu(
        anchorBounds = anchorBounds,
        items = sortItems,
        onDismissRequest = onDismiss,
        controller = controller,
        header = {
            Text(
                text = stringResource(R.string.library_sort_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .alpha(0.55f)
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            )
        }
    )
}
