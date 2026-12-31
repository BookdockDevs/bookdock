package app.bookdock.android.ui.archive

import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveHourlyPoint
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.ceil

internal enum class TrendMetric(val label: Int) {
    TIME(R.string.archive_trend_time), WORDS(R.string.archive_trend_words),
    DAYS(R.string.archive_trend_days), FINISHED(R.string.archive_trend_finished),
    PROGRESS(R.string.archive_trend_progress)
}

private fun metricIcon(key: String) = when (key) {
    "days", "started" -> Icons.Outlined.CalendarToday
    "progress", "average" -> Icons.AutoMirrored.Outlined.ShowChart
    "peak" -> Icons.Outlined.LocalFireDepartment
    "words" -> Icons.AutoMirrored.Outlined.Subject
    "streak" -> Icons.Outlined.Bolt
    "remaining" -> Icons.Outlined.HourglassEmpty
    "pace" -> Icons.Outlined.Speed
    "finished" -> Icons.Outlined.CheckCircle
    "books" -> Icons.AutoMirrored.Outlined.MenuBook
    else -> Icons.Outlined.Schedule
}

@Composable
internal fun ArchiveMetricTile(
    key: String, label: String, value: String, unit: String?, accent: Color,
    modifier: Modifier = Modifier, comparisonText: String? = null,
) {
    val colors = BookdockTheme.colors
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 12.sp, color = colors.inkSecondary, fontWeight = FontWeight.Medium)
            Icon(metricIcon(key), null, Modifier.size(26.dp).background(accent.copy(alpha = .13f), CircleShape)
                .padding(6.dp), tint = accent)
        }
        val tnumStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(value, Modifier.alignByBaseline().weight(1f, fill = false), color = colors.ink,
                    fontWeight = FontWeight.Bold, fontSize = if (key == "started") 16.sp else 22.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = tnumStyle)
                if (!unit.isNullOrEmpty()) Text(unit, Modifier.alignByBaseline(), fontSize = 12.sp, color = colors.inkSecondary)
            }
            if (comparisonText != null) Text(comparisonText, fontSize = 11.sp, color = colors.inkSecondary, maxLines = 1, style = tnumStyle)
        }
    }
}

@Composable
internal fun TrendSwitch(metric: TrendMetric, accent: Color, onClick: () -> Unit) {
    Icon(metricIcon(metric.name.lowercase()), stringResource(R.string.archive_switch_metric) + " · " + stringResource(metric.label),
        Modifier.size(32.dp).clip(CircleShape).background(accent.copy(alpha = .1f)).clickable(onClick = onClick)
            .padding(7.dp), tint = accent)
}

@Composable
internal fun ArchiveHeading(title: Int, actions: @Composable RowScope.() -> Unit = {}) {
    val colors = BookdockTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.inkSecondary)
        actions()
    }
}

@Composable
internal fun ArchiveBars(
    values: List<Float>, labels: List<String>, metric: TrendMetric, accent: Color, selected: Int,
    scrollable: Boolean = false, onSelect: (Int) -> Unit,
) {
    if (values.isEmpty()) return
    val colors = BookdockTheme.colors
    val raw = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
    val step = if (metric == TrendMetric.TIME) 60f else 1f
    val minutes = raw / step
    val upper = if (metric == TrendMetric.TIME) {
        (listOf(3, 6, 15, 30, 60, 120, 180).firstOrNull { it >= minutes }?.toFloat()
            ?: (ceil(minutes / 60) * 60)) * step
    } else ceil(raw / 3) * 3
    val plotHeight = 104.dp
    Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = maxWidth
            val slot = (width / values.size).coerceAtLeast(if (scrollable) 28.dp else 1.dp)
            val state = rememberLazyListState()
            LaunchedEffect(values.size, width, scrollable) {
                if (scrollable && slot * values.size > width) state.scrollToItem(values.lastIndex)
            }
            Canvas(Modifier.fillMaxWidth().height(plotHeight)) {
                for (i in 0..3) {
                    val y = size.height * i / 3
                    drawLine(colors.hairline, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(),
                        pathEffect = if (i == 3) null else PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
                }
            }
            LazyRow(state = state, modifier = Modifier.fillMaxWidth()) {
                items(values.size) { index ->
                    val fraction = (values[index] / upper).coerceIn(0f, 1f)
                    Column(Modifier.width(slot).clickable(onClickLabel = labels[index]) { onSelect(index) },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        // Only the plot participates in baseline alignment. Labels cannot move a bar.
                        Box(Modifier.fillMaxWidth().height(plotHeight).clipToBounds(), contentAlignment = Alignment.BottomCenter) {
                            if (fraction > 0) Box(Modifier.width((slot * .68f).coerceAtMost(24.dp))
                                .height((plotHeight * fraction).coerceIn(1.dp, plotHeight))
                                .background(accent.copy(alpha = if (selected < 0 || selected == index) .88f else .24f),
                                    RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        }
                        Text(labels[index], Modifier.padding(top = 5.dp).wrapContentWidth(unbounded = true),
                            fontSize = 10.sp, color = colors.inkSecondary, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        Column(Modifier.padding(start = 6.dp).height(plotHeight + 12.dp).offset(y = (-6).dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            for (i in 3 downTo 0) {
                val tick = upper / step * i / 3
                val suffix = when (metric) { TrendMetric.TIME -> "m"; TrendMetric.PROGRESS -> "%"; else -> "" }
                Text(if (tick >= 10000) (tick / 1000).toInt().toString() + "k" else tick.toInt().toString() + suffix,
                    fontSize = 10.sp, lineHeight = 12.sp, color = colors.inkSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun ArchiveHours(points: List<ArchiveHourlyPoint>, english: Boolean) {
    val colors = BookdockTheme.colors
    val accent = ArchiveTheme.indigoAccent(colors.isDark)
    val hours = remember(points) {
        val byHour = points.associate { it.hour to it.durationSeconds }
        List(24) { byHour[it] ?: 0 }
    }
    var selected by remember(points) { mutableIntStateOf(-1) }
    val peak = hours.indices.maxBy { hours[it] }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ArchiveHeading(R.string.archive_section_hourly) {
            if (hours[peak] > 0) Text(
                if (selected < 0) stringResource(R.string.archive_peak_hour, peak)
                else "%02d:00 · ".format(selected) + formatArchiveDuration(hours[selected], english) + " ×",
                Modifier.clip(CircleShape).clickable(enabled = selected >= 0) { selected = -1 }.padding(4.dp),
                fontSize = 12.sp, color = if (selected < 0) colors.inkSecondary else accent)
        }
        BookdockGroupedCard {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                if (hours[peak] == 0) Text(stringResource(R.string.archive_empty_hours), color = colors.inkSecondary, fontSize = 13.sp)
                else ArchiveBars(hours.map { it.toFloat() }, hours.indices.map { if (it % 6 == 0 || it == 23) it.toString() else "" },
                    TrendMetric.TIME, accent, selected) { selected = if (it == selected) -1 else it }
            }
        }
    }
}

@Composable
internal fun ArchivePlaceholders() {
    val colors = BookdockTheme.colors
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(220)
        visible = true
    }
    if (visible) BookdockGroupedCard {
        repeat(3) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val block = Modifier.background(colors.ink.copy(alpha = .07f), RoundedCornerShape(6.dp))
                Box(Modifier.size(40.dp, 56.dp).then(block))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.fillMaxWidth(.65f).height(14.dp).then(block))
                    Box(Modifier.fillMaxWidth(.4f).height(10.dp).then(block))
                }
            }
        }
    }
}
