package app.bookdock.android.ui.archive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.filled.Book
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveCardContent
import app.bookdock.android.model.ArchiveDurationContent
import app.bookdock.android.model.ArchiveHourlyPoint
import app.bookdock.android.model.ArchiveMetricContent
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.model.formatArchiveWordsLong
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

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
    "books" -> Icons.Filled.Book
    else -> Icons.Outlined.Schedule
}

// Measure the whole number and its units together so the last unit never loses its width.
internal fun Modifier.fitMetricWidth() = layout { measurable, constraints ->
    val child = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
    val scale = (constraints.maxWidth.toFloat() / child.width.coerceAtLeast(1)).coerceAtMost(1f)
    layout(child.width.coerceIn(constraints.minWidth, constraints.maxWidth), child.height) {
        child.placeWithLayer(0, 0) {
            transformOrigin = TransformOrigin(0f, .5f)
            scaleX = scale
            scaleY = scale
        }
    }
}

@Composable
internal fun ArchiveMetricNumberUnit(value: String, unit: String?, numberSize: TextUnit, unitSize: TextUnit) {
    val colors = BookdockTheme.colors
    Row(Modifier.fitMetricWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            value, Modifier.alignByBaseline(),
            color = colors.ink, fontWeight = FontWeight.Bold, fontSize = numberSize,
            maxLines = 1,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
        if (!unit.isNullOrEmpty()) Text(
            unit, Modifier.alignByBaseline(), fontSize = unitSize, fontWeight = FontWeight.Medium,
            color = colors.inkSecondary, maxLines = 1,
        )
    }
}

@Composable
internal fun ArchiveMetricTile(
    key: String, label: String, content: ArchiveMetricContent, accent: Color,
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
            when (content) {
                is ArchiveDurationContent -> ArchiveDurationHeroText(content.seconds, 22.sp, 12.sp)
                is ArchiveCardContent -> ArchiveMetricNumberUnit(content.value, content.unit, if (key == "started") 16.sp else 22.sp, 12.sp)
            }
            if (comparisonText != null) Text(comparisonText, fontSize = 12.sp, color = colors.inkSecondary, maxLines = 1, style = tnumStyle)
        }
    }
}

@Composable
internal fun TrendSwitch(metric: TrendMetric, onClick: () -> Unit) {
    val colors = BookdockTheme.colors
    Icon(metricIcon(metric.name.lowercase()), stringResource(R.string.archive_switch_metric) + " · " + stringResource(metric.label),
        Modifier.size(28.dp).clip(CircleShape).background(colors.ink.copy(alpha = .08f)).clickable(onClick = onClick)
            .padding(6.dp), tint = colors.inkSecondary)
}

@Composable
internal fun ArchiveHeading(title: Int, actions: @Composable RowScope.() -> Unit = {}) {
    val colors = BookdockTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.inkSecondary)
        actions()
    }
}

internal enum class ArchiveAxis(val divisions: Int) {
    TREND(2), HOURLY(3), BOOK(3);

    // Time bars use seconds. Snap their upper limit in minutes before scaling the plot.
    fun upperBound(maximum: Float, metric: TrendMetric): Float {
        if (metric != TrendMetric.TIME) return ceil(maximum.coerceAtLeast(1f) / divisions) * divisions
        val minutes = maximum / 60f
        val upper = when (this) {
            TREND -> when {
                minutes <= 30 -> 30f
                minutes <= 60 -> 60f
                minutes <= 120 -> 120f
                minutes <= 360 -> ceil(minutes / 60f) * 60f
                else -> ceil(minutes / 120f) * 120f
            }
            HOURLY, BOOK -> {
                val step = if (this == HOURLY) 360f else 180f
                listOf(3, 6, 15, 30, 60, 120, 180).firstOrNull { it >= minutes }?.toFloat()
                    ?: (ceil(minutes / step) * step)
            }
        }
        return upper * 60f
    }

    fun label(value: Float, metric: TrendMetric, english: Boolean): String {
        if (metric == TrendMetric.PROGRESS) return "${value.roundToInt()}%"
        if (this == BOOK && metric == TrendMetric.WORDS) return formatArchiveWordsLong(value.roundToInt(), english)
        if (metric != TrendMetric.TIME) return String.format(Locale.US, "%,d", value.roundToInt())
        val minutes = (value / 60f).roundToInt()
        if (minutes == 0) return "0"
        val hours = minutes / 60
        val remainder = minutes % 60
        return buildString {
            if (hours > 0) append(hours).append(if (english) "h" else "小时")
            if (remainder > 0) {
                if (hours > 0 && english) append(' ')
                append(remainder).append(if (english) "m" else "分")
            }
        }
    }
}

@Composable
internal fun ArchiveBars(
    values: List<Float>, labels: List<String>, metric: TrendMetric, accent: Color, selected: Int,
    axis: ArchiveAxis, english: Boolean, scrollable: Boolean = false, onSelect: (Int) -> Unit,
) {
    if (values.isEmpty()) return
    val colors = BookdockTheme.colors
    val upper = axis.upperBound(values.maxOrNull() ?: 0f, metric)
    val divisions = axis.divisions
    val plotHeight = if (axis == ArchiveAxis.TREND) 130.dp else 104.dp
    val labelColor = if (axis == ArchiveAxis.TREND) colors.inkTertiary else colors.inkSecondary
    Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = maxWidth
            val slot = (width / values.size).coerceAtLeast(if (scrollable) 28.dp else 1.dp)
            val state = rememberLazyListState()
            LaunchedEffect(values.size, width, scrollable) {
                if (scrollable && slot * values.size > width) state.scrollToItem(values.lastIndex)
            }
            Canvas(Modifier.fillMaxWidth().height(plotHeight)) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
                for (i in 0..divisions) {
                    val y = size.height * i / divisions
                    drawLine(colors.hairline, Offset(0f, y), Offset(size.width, y), 0.5.dp.toPx(), pathEffect = dash)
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
                                .background(accent.copy(alpha = if (selected == index) 1f else if (selected < 0) .85f else .24f),
                                    RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)))
                        }
                        Text(labels[index], Modifier.padding(top = 5.dp).wrapContentWidth(unbounded = true),
                            fontSize = 10.sp, color = colors.inkSecondary, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        val labelHeight = with(androidx.compose.ui.platform.LocalDensity.current) { 14.sp.toDp() }
        Column(
            Modifier.padding(start = 6.dp).height(plotHeight + labelHeight).offset(y = -labelHeight / 2),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            for (i in divisions downTo 0) {
                Text(
                    axis.label(upper * i / divisions, metric, english),
                    modifier = Modifier.height(labelHeight),
                    fontSize = 11.sp, lineHeight = 14.sp, color = labelColor, maxLines = 1,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
internal fun ArchiveHours(points: List<ArchiveHourlyPoint>, english: Boolean, axis: ArchiveAxis, clearTick: Int = 0) {
    val colors = BookdockTheme.colors
    val accent = ArchiveTheme.indigoAccent(colors.isDark)
    val hours = remember(points) {
        val byHour = points.associate { it.hour to it.durationSeconds }
        List(24) { byHour[it] ?: 0 }
    }
    var selected by remember(points) { mutableIntStateOf(-1) }
    LaunchedEffect(clearTick) { if (clearTick > 0) selected = -1 }
    val peak = hours.indices.maxBy { hours[it] }
    BookdockGroupedCard(shape = RoundedCornerShape(16.dp), showBorder = false) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.archive_section_hourly),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                if (hours[peak] > 0) {
                    if (selected < 0) {
                        Text(
                            text = stringResource(R.string.archive_peak_hour, peak),
                            fontSize = 12.sp,
                            color = colors.inkSecondary,
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(accent.copy(alpha = .12f))
                                .clickable { selected = -1 }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "%02d:00 · ".format(selected) + formatArchiveDuration(hours[selected], english),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = accent,
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_clear),
                                tint = accent,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
            if (hours[peak] == 0) {
                Text(
                    text = stringResource(R.string.archive_empty_hours),
                    color = colors.inkTertiary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                )
            } else {
                ArchiveBars(hours.map { it.toFloat() }, hours.indices.map { if (it % 6 == 0 || it == 23) it.toString() else "" },
                    TrendMetric.TIME, accent, selected, axis, english) { selected = if (it == selected) -1 else it }
            }
        }
    }
}
