package yos.music.player.ui.pages

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.alexzhirkevich.cupertino.icons.CupertinoIcons
import io.github.alexzhirkevich.cupertino.icons.outlined.CalendarBadgePlus
import io.github.alexzhirkevich.cupertino.icons.outlined.Flame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import yos.music.player.R
import yos.music.player.ui.theme.YosRoundedCornerShape
import yos.music.player.ui.theme.withNight
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ListenWeekChartCard(stats: ListenStatsUiData) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = stringResource(id = R.string.listen_stats_last_7_days),
                fontSize = 14.sp,
                color = (Color.Black withNight Color.White).copy(alpha = 0.55f)
            )
            Text(
                text = stringResource(
                    id = R.string.listen_stats_daily_avg,
                    formatHoursMinutes(context, stats.weekDurationMs / 7)
                ),
                fontSize = 11.5.sp,
                color = (Color.Black withNight Color.White).copy(alpha = 0.45f)
            )
        }
        ListenBarsChart(
            daily = stats.weekDaily,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            barHeight = 130.dp,
            showLabels = true
        )
    }
}

/** 最近 7 天柱状图；详情页可开启生长动画，主页概览卡直接静态渲染避免切 Tab 时多协程重绘 */
@Composable
fun ListenBarsChart(
    daily: List<Pair<Long, Long>>,
    modifier: Modifier = Modifier,
    barHeight: Dp = 44.dp,
    barWidth: Dp = 6.dp,
    showLabels: Boolean = false,
    animate: Boolean = true
) {
    val maxMs = remember(daily) { daily.maxOfOrNull { it.second } ?: 0L }
    val todayIndex = daily.size - 1
    val labelFormat = remember(showLabels) {
        if (showLabels) SimpleDateFormat("EEE", Locale.getDefault()) else null
    }

    val progresses = if (animate) {
        remember(daily) { List(daily.size) { Animatable(0f) } }.also { list ->
            LaunchedEffect(daily) {
                list.forEachIndexed { index, animatable ->
                    launch {
                        delay(index * 45L)
                        animatable.animateTo(
                            1f,
                            spring(dampingRatio = 0.8f, stiffness = 380f)
                        )
                    }
                }
            }
        }
    } else {
        null
    }

    val barShape = remember(barWidth) {
        RoundedCornerShape(topStart = barWidth / 2, topEnd = barWidth / 2)
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        daily.forEachIndexed { index, (_, ms) ->
            val fraction = if (maxMs > 0) 0.10f + 0.90f * (ms.toFloat() / maxMs) else 0.10f
            val isToday = index == todayIndex
            val color = if (isToday) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)

            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier
                        .height(barHeight)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        Modifier
                            .width(barWidth)
                            .fillMaxHeight(fraction)
                            .then(
                                if (progresses != null) {
                                    Modifier.graphicsLayer {
                                        scaleY = progresses[index].value
                                        transformOrigin = TransformOrigin(0.5f, 1f)
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .background(color, barShape)
                    )
                }
                if (showLabels && labelFormat != null) {
                    Text(
                        text = labelFormat.format(Date(daily[index].first)).uppercase(Locale.getDefault()),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        maxLines = 1,
                        color = if (isToday) MaterialTheme.colorScheme.primary
                        else (Color.Black withNight Color.White).copy(alpha = 0.45f),
                        modifier = Modifier.padding(top = 7.dp)
                    )
                }
            }
        }
    }
}

/** 事实胶囊：本周最投入的一天 + 连续在听天数 */
@Composable
internal fun ListenFactChips(stats: ListenStatsUiData) {
    val context = LocalContext.current
    val busiest = stats.weekDaily.maxByOrNull { it.second }?.takeIf { it.second > 0L }
    val streak = stats.listenStreakDays
    if (busiest == null && streak < 2) return
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (busiest != null) {
            ListenFactChip(
                painter = rememberVectorPainter(CupertinoIcons.Outlined.Flame),
                text = stringResource(
                    id = R.string.listen_stats_best_day,
                    dayLabel(busiest.first),
                    formatHoursMinutes(context, busiest.second)
                ),
                modifier = Modifier.weight(1f)
            )
        }
        if (streak >= 2) {
            ListenFactChip(
                painter = rememberVectorPainter(CupertinoIcons.Outlined.CalendarBadgePlus),
                text = stringResource(id = R.string.listen_stats_streak_days, streak),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ListenFactChip(painter: Painter, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(YosRoundedCornerShape(9.dp))
            .background((Color.Black withNight Color.White).copy(alpha = 0.06f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painter,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = text,
            fontSize = 11.5.sp,
            color = (Color.Black withNight Color.White).copy(alpha = 0.55f),
            maxLines = 1,
            modifier = Modifier.padding(start = 5.dp)
        )
    }
}

/** 在听时段：24 小时有效播放分布，直读高峰时段的结论 */
@Composable
internal fun ListenTimeOfDayCard(histogram: List<Int>) {
    val total = histogram.sum()
    if (total <= 0) return
    val max = histogram.max()
    if (max <= 0) return
    val peakHour = histogram.indexOfMax()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(YosRoundedCornerShape(20.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.13f),
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                    )
                )
            )
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = stringResource(id = R.string.listen_stats_time_of_day),
                fontSize = 14.sp,
                color = (Color.Black withNight Color.White).copy(alpha = 0.55f)
            )
            Text(
                text = stringResource(
                    id = R.string.listen_stats_time_of_day_desc,
                    stringResource(id = timeOfDayLabelRes(peakHour))
                ),
                fontSize = 11.5.sp,
                color = (Color.Black withNight Color.White).copy(alpha = 0.45f)
            )
        }
        // 与周柱状图同一语言：6dp 细柱、顶部半圆、平底，居中在等宽槽位（槽位与刻度行一致）
        Row(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(top = 14.dp)
        ) {
            histogram.forEachIndexed { hour, count ->
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        Modifier
                            .width(6.dp)
                            .fillMaxHeight(if (max > 0) 0.10f + 0.90f * (count.toFloat() / max) else 0.10f)
                            .background(
                                if (count == max) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
                                RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
                            )
                    )
                }
            }
        }
        // 24 个等宽槽位让刻度对齐实际柱子：0 点贴左、24 点贴右，明确全天范围
        Row(Modifier.fillMaxWidth().padding(top = 7.dp)) {
            repeat(24) { slot ->
                Box(Modifier.weight(1f)) {
                    val tick = when (slot) {
                        0, 6, 12, 18 -> slot
                        23 -> 24
                        else -> null
                    }
                    if (tick != null) {
                        Text(
                            text = tick.toString(),
                            fontSize = 10.sp,
                            color = (Color.Black withNight Color.White).copy(alpha = 0.45f),
                            modifier = Modifier.align(
                                when {
                                    slot == 0 -> Alignment.CenterStart
                                    slot == 23 -> Alignment.CenterEnd
                                    else -> Alignment.Center
                                }
                            )
                        )
                    }
                }
            }
        }
    }
}

private fun List<Int>.indexOfMax(): Int {
    var index = 0
    for (i in indices) if (this[i] > this[index]) index = i
    return index
}

private fun timeOfDayLabelRes(hour: Int): Int = when (hour) {
    in 0..4, 23 -> R.string.listen_stats_period_late_night
    in 5..7 -> R.string.listen_stats_period_dawn
    in 8..11 -> R.string.listen_stats_period_morning
    in 12..17 -> R.string.listen_stats_period_afternoon
    else -> R.string.listen_stats_period_evening
}

/** 周几标签，与柱状图的 EEE 大写风格一致 */
private fun dayLabel(timeMs: Long): String =
    rememberDayFormat().format(Date(timeMs))

private val dayFormat = ThreadLocal.withInitial { SimpleDateFormat("EEE", Locale.getDefault()) }
private fun rememberDayFormat(): SimpleDateFormat = dayFormat.get()!!
