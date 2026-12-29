package yos.music.player.ui.pages.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun Divider(modifier: Modifier = Modifier) = Spacer(
    modifier.fillMaxWidth().padding(start = 16.dp).height(0.5.dp)
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
)

@Composable
fun GroupSpacer(modifier: Modifier = Modifier) = Spacer(modifier.height(22.dp))

@Composable
fun GroupSpacerMedium(modifier: Modifier = Modifier) = Spacer(modifier.height(16.dp))
