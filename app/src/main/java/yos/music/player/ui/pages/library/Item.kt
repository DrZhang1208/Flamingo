package yos.music.player.ui.pages.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import yos.music.player.R

@Composable
internal fun SmallLabelItem(
    icon: Painter,
    label: String,
    trailingText: String? = null,
    selected: Boolean? = null,
    onClick: () -> Unit
) {
    val compact = selected != null
    val active = selected == true
    val palette = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(if (compact) 48.dp else 56.dp)
            .then(if (active) Modifier.background(palette.primary.copy(alpha = 0.11f)) else Modifier)
            .semantics { if (compact) this.selected = active }
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 12.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = palette.primary, modifier = Modifier.size(if (compact) 32.dp else 36.dp))
        Text(
            label, fontSize = if (compact) 16.sp else 20.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) palette.primary else palette.onBackground,
            modifier = Modifier.weight(1f).padding(start = if (compact) 6.dp else 10.dp, end = 6.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (!trailingText.isNullOrBlank()) {
            Text(trailingText, fontSize = 13.sp, color = palette.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp), maxLines = 1)
        }
        Icon(
            painterResource(R.drawable.ic_action_next), contentDescription = null,
            modifier = Modifier.height(12.dp),
            tint = if (active) palette.primary else palette.onBackground.copy(alpha = 0.34f)
        )
    }
}

@Composable
internal fun SmallLabelItem(
    icon: ImageVector,
    label: String,
    trailingText: String? = null,
    selected: Boolean? = null,
    onClick: () -> Unit
) {
    val compact = selected != null
    val active = selected == true
    val palette = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(if (compact) 48.dp else 56.dp)
            .then(if (active) Modifier.background(palette.primary.copy(alpha = 0.11f)) else Modifier)
            .semantics { if (compact) this.selected = active }
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 12.dp else 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(if (compact) 32.dp else 36.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = palette.primary, modifier = Modifier.size(if (compact) 23.dp else 26.dp))
        }
        Text(
            label, fontSize = if (compact) 16.sp else 20.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) palette.primary else palette.onBackground,
            modifier = Modifier.weight(1f).padding(start = if (compact) 6.dp else 10.dp, end = 6.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (!trailingText.isNullOrBlank()) {
            Text(trailingText, fontSize = 13.sp, color = palette.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp), maxLines = 1)
        }
        Icon(
            painterResource(R.drawable.ic_action_next), contentDescription = null,
            modifier = Modifier.height(12.dp),
            tint = if (active) palette.primary else palette.onBackground.copy(alpha = 0.34f)
        )
    }
}
