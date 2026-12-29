package yos.music.player.ui.pages.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import yos.music.player.ui.theme.LocalLandscapeEndInset

@Composable
fun LibraryDivider(modifier: Modifier = Modifier, start: Dp = 60.dp) {
    Spacer(
        modifier.fillMaxWidth().padding(start = start, end = 20.dp + LocalLandscapeEndInset.current)
            .height(0.5.dp).background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.14f))
    )
}
