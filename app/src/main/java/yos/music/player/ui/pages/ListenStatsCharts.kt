package yos.music.player.ui.pages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.outlined.CalendarBadgePlus
import io.github.alexzhirkevich.cupertino.icons.outlined.Flame
import yos.music.liquidglass.addSuperellipseRoundRect
import yos.music.player.R
import yos.music.player.ui.theme.LocalLandscapeEndInset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ListenWeekChartCard(stats: ListenStatsUiData) {
    MusicSectionTitle(stringResource(R.string.listen_stats_last_7_days))
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)) {
        Text(stringResource(R.string.listen_stats_daily_avg, formatHoursMinutes(LocalContext.current, stats.weekDurationMs / 7)),
            fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ListenBarsChart(stats.weekDaily, Modifier.fillMaxWidth().padding(top = 16.dp),
            barHeight = 120.dp, barWidth = 20.dp, showLabels = true)
    }
}

@Composable
internal fun ListenBarsChart(
    daily: List<Pair<Long, Long>>,
    modifier: Modifier = Modifier,
    barHeight: Dp = 44.dp,
    barWidth: Dp = 6.dp,
    showLabels: Boolean = false,
    animate: Boolean = true
) {
    if (daily.isEmpty()) return
    val context = LocalContext.current
    val values = remember(daily) { daily.map { it.second } }
    val labels = remember(daily, showLabels, Locale.getDefault()) {
        if (showLabels) {
            val date = SimpleDateFormat("EEE", Locale.getDefault())
            daily.map { date.format(Date(it.first)) }
        } else emptyList()
    }
    Column(modifier) {
        ListeningBars(values, barWidth, barHeight, animate) { index -> index == daily.lastIndex }
        if (showLabels) Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            labels.forEachIndexed { index, day ->
                val spoken = day + " " + formatHoursMinutes(context, values[index])
                Text(day, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, textAlign = TextAlign.Center,
                    color = if (index == daily.lastIndex) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).semantics { contentDescription = spoken })
            }
        }
    }
}

// One draw pass and one optional animation clock serve the whole chart. A zero
// measurement gets only a neutral baseline mark, never a fictitious duration.
@Composable
private fun ListeningBars(
    values: List<Long>, barWidth: Dp, barHeight: Dp, animate: Boolean, emphasize: (Int) -> Boolean
) {
    if (values.isEmpty()) return
    val maxValue = remember(values) { values.maxOrNull()?.coerceAtLeast(1L) ?: 1L }
    val progress = if (animate) remember { Animatable(0f) } else null
    if (progress != null) LaunchedEffect(progress) { progress.animateTo(1f, tween(360)) }
    val accent = MaterialTheme.colorScheme.primary
    val neutral = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
    val barPath = remember { Path() }
    Canvas(Modifier.fillMaxWidth().height(barHeight)) {
        val cell = size.width / values.size
        val width = minOf(cell * 0.65f, barWidth.toPx())
        val growth = progress?.value ?: 1f
        values.forEachIndexed { index, value ->
            val slot = if (layoutDirection == LayoutDirection.Rtl) values.lastIndex - index else index
            val fraction = value.toFloat() / maxValue
            val height = maxOf(2.dp.toPx(), size.height * growth * fraction)
            val color = when {
                value <= 0L -> neutral
                emphasize(index) -> accent
                else -> accent.copy(alpha = 0.43f)
            }
            val left = cell * (slot + 0.5f) - width / 2f
            val top = size.height - height
            barPath.reset()
            barPath.addSuperellipseRoundRect(
                Rect(left, top, left + width, size.height),
                minOf(height, width) * 0.36f
            )
            drawPath(barPath, color)
        }
    }
}

@Composable
internal fun ListenFactChips(stats: ListenStatsUiData) {
    val busiest = stats.weekDaily.maxByOrNull { it.second }?.takeIf { it.second > 0L }
    val streak = stats.listenStreakDays
    if (busiest == null && streak < 2) return
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current, top = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (busiest != null) {
            val day = remember(busiest.first, Locale.getDefault()) {
                SimpleDateFormat("EEE", Locale.getDefault()).format(Date(busiest.first))
            }
            ListenFact(rememberVectorPainter(CupertinoIcons.Outlined.Flame),
                stringResource(R.string.listen_stats_best_day, day, formatHoursMinutes(LocalContext.current, busiest.second)))
        }
        if (streak >= 2) {
            ListenFact(rememberVectorPainter(CupertinoIcons.Outlined.CalendarBadgePlus),
                stringResource(R.string.listen_stats_streak_days, streak))
        }
    }
}

@Composable
private fun ListenFact(painter: Painter, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painter, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(text, fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ListenTimeOfDayCard(histogram: List<Int>) {
    val peakHour = histogram.indices.maxByOrNull { histogram[it] } ?: return
    val peak = histogram[peakHour]
    if (peak <= 0) return
    val values = remember(histogram) { histogram.map { it.toLong() } }
    MusicSectionTitle(stringResource(R.string.listen_stats_time_of_day))
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp + LocalLandscapeEndInset.current)) {
        Text(stringResource(R.string.listen_stats_time_of_day_desc, stringResource(timeOfDayLabelRes(peakHour))),
            fontSize = 14.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 14.dp))
        ListeningBars(values, 9.dp, 76.dp, animate = false) { histogram[it] == peak }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (hour in 0..24 step 6) {
                Text(hour.toString(), fontSize = 12.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun timeOfDayLabelRes(hour: Int): Int = when (hour) {
    in 0..4, 23 -> R.string.listen_stats_period_late_night
    in 5..7 -> R.string.listen_stats_period_dawn
    in 8..11 -> R.string.listen_stats_period_morning
    in 12..17 -> R.string.listen_stats_period_afternoon
    else -> R.string.listen_stats_period_evening
}
