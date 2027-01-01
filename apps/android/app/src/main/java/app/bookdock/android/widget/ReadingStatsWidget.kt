package app.bookdock.android.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.currentState
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.bookdock.android.R

class ReadingStatsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReadingStatsWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetPreferences.clearWidget(context, it) }
    }
}

class ReadingStatsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        provideContent {
            val revision = currentState(key = WIDGET_REVISION_KEY) ?: 0L
            val scope = remember(revision, appWidgetId) {
                if (appWidgetId >= 0) WidgetPreferences.statsScope(context, appWidgetId) else ReadingStatsScopeOption.WEEK
            }
            val snapshot = remember(revision) { WidgetSnapshotStore.load(context)?.projected() }
            val isDark = WidgetGraphics.isDarkTheme(context)
            ReadingStatsContent(context = context, snapshot = snapshot, scope = scope, isDark = isDark)
        }
    }
}

@Composable
private fun ReadingStatsContent(
    context: Context,
    snapshot: WidgetSnapshot?,
    scope: ReadingStatsScopeOption,
    isDark: Boolean,
) {
    val bucket = when (scope) {
        ReadingStatsScopeOption.WEEK -> snapshot?.weekStats
        ReadingStatsScopeOption.MONTH -> snapshot?.monthStats
        ReadingStatsScopeOption.YEAR -> snapshot?.yearStats
        ReadingStatsScopeOption.ALL_TIME -> snapshot?.allTimeStats
    }
    val isPending = snapshot != null && bucket == null
    val resolved = bucket ?: WidgetStatsBucket.ZERO
    val isMedium = LocalSize.current.width >= WIDGET_MEDIUM_BREAKPOINT
    val destination = BookDockDeepLink.ArchiveStats(scope = scope.raw)

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(Color(WidgetGraphics.statsSurfaceBackground(isDark)))
            .padding(14.dp)
            .clickable(deepLinkAction(context, destination)),
    ) {
        if (isMedium) {
            StatsMedium(context, snapshot, scope, resolved, isPending, isDark)
        } else {
            StatsSmall(context, scope, resolved, isPending, isDark)
        }
    }
}

private fun scopeShortTitle(context: Context, scope: ReadingStatsScopeOption): String = when (scope) {
    ReadingStatsScopeOption.WEEK -> context.getString(R.string.widget_scope_short_week)
    ReadingStatsScopeOption.MONTH -> context.getString(R.string.widget_scope_short_month)
    ReadingStatsScopeOption.YEAR -> context.getString(R.string.widget_scope_short_year)
    ReadingStatsScopeOption.ALL_TIME -> context.getString(R.string.widget_scope_short_all)
}

@Composable
private fun StatsSmall(
    context: Context,
    scope: ReadingStatsScopeOption,
    bucket: WidgetStatsBucket,
    isPending: Boolean,
    isDark: Boolean,
) {
    val primary = ColorProvider(Color(WidgetGraphics.primaryText(isDark)))
    val secondary = ColorProvider(Color(WidgetGraphics.secondaryText(isDark)))

    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = scopeShortTitle(context, scope),
                style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            val trendIcon = remember(isDark) { WidgetGraphics.renderTrendIconBitmap(WidgetGraphics.accentColor(isDark), 42) }
            Image(
                provider = ImageProvider(trendIcon),
                contentDescription = null,
                modifier = GlanceModifier.width(14.dp).height(14.dp),
            )
        }
        Spacer(modifier = GlanceModifier.defaultWeight())
        if (isPending) {
            Text(
                text = context.getString(R.string.widget_stats_open_to_sync),
                style = TextStyle(color = secondary, fontSize = 12.sp),
                maxLines = 2,
            )
        } else {
            DurationSummaryLine(context, bucket.durationSeconds, primary, secondary)
            Spacer(modifier = GlanceModifier.height(6.dp))
            SecondaryMetricLine(context, bucket, primary, secondary)
        }
    }
}

@Composable
private fun StatsMedium(
    context: Context,
    snapshot: WidgetSnapshot?,
    scope: ReadingStatsScopeOption,
    bucket: WidgetStatsBucket,
    isPending: Boolean,
    isDark: Boolean,
) {
    val primary = ColorProvider(Color(WidgetGraphics.primaryText(isDark)))
    val secondary = ColorProvider(Color(WidgetGraphics.secondaryText(isDark)))
    val divider = Color(WidgetGraphics.dividerColor(isDark))

    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
            Text(
                text = scopeShortTitle(context, scope),
                style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            if (isPending) {
                Text(
                    text = context.getString(R.string.widget_stats_open_to_sync),
                    style = TextStyle(color = secondary, fontSize = 12.sp),
                    maxLines = 2,
                )
            } else {
                DurationSummaryLine(context, bucket.durationSeconds, primary, secondary)
                Spacer(modifier = GlanceModifier.height(6.dp))
                SecondaryMetricLine(context, bucket, primary, secondary)
            }
        }
        Spacer(modifier = GlanceModifier.width(12.dp))
        Box(modifier = GlanceModifier.width(1.dp).fillMaxHeight().background(divider)) {}
        Spacer(modifier = GlanceModifier.width(12.dp))
        Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
            if (scope == ReadingStatsScopeOption.WEEK) {
                val labels = listOf(
                    context.getString(R.string.widget_weekday_mon),
                    context.getString(R.string.widget_weekday_tue),
                    context.getString(R.string.widget_weekday_wed),
                    context.getString(R.string.widget_weekday_thu),
                    context.getString(R.string.widget_weekday_fri),
                    context.getString(R.string.widget_weekday_sat),
                    context.getString(R.string.widget_weekday_sun),
                )
                val chart = WidgetGraphics.renderWeeklyBarsBitmap(
                    bars = snapshot?.recentDaily.orEmpty(),
                    weekdayLabels = labels,
                    isDark = isDark,
                    weekKey = snapshot?.weekKey,
                )
                Text(
                    text = context.getString(R.string.widget_weekly_rhythm),
                    style = TextStyle(color = secondary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                )
                Spacer(modifier = GlanceModifier.height(6.dp))
                Image(
                    provider = ImageProvider(chart),
                    contentDescription = context.getString(R.string.widget_weekly_rhythm),
                    modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                )
            } else {
                val days = bucket.readingDays
                if (days != null) {
                    HighlightItem(
                        label = context.getString(R.string.widget_reading_days),
                        value = context.getString(R.string.widget_days_count, days),
                        primary = primary,
                        secondary = secondary,
                    )
                    Spacer(modifier = GlanceModifier.height(8.dp))
                }
                val words = bucket.totalWordsRead
                val books = bucket.totalBooks
                if (words != null && words > 0) {
                    HighlightItem(
                        label = context.getString(R.string.widget_words_read),
                        value = WidgetFormatters.wordCount(context, words),
                        primary = primary,
                        secondary = secondary,
                    )
                    Spacer(modifier = GlanceModifier.height(8.dp))
                } else if (books != null) {
                    HighlightItem(
                        label = context.getString(R.string.widget_books_read),
                        value = context.getString(R.string.widget_books_count, books),
                        primary = primary,
                        secondary = secondary,
                    )
                    Spacer(modifier = GlanceModifier.height(8.dp))
                }
                val streak = bucket.longestStreak
                if (streak != null && streak > 0) {
                    HighlightItem(
                        label = context.getString(R.string.widget_longest_streak),
                        value = context.getString(R.string.widget_days_count, streak),
                        primary = primary,
                        secondary = secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun DurationSummaryLine(
    context: Context,
    seconds: Int,
    primary: ColorProvider,
    secondary: ColorProvider,
) {
    val totalMinutes = seconds.coerceAtLeast(0) / 60
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = context.getString(R.string.widget_label_read),
            style = TextStyle(color = secondary, fontSize = 11.sp),
            maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.width(3.dp))
        if (hours > 0) {
            Text(
                text = hours.toString(),
                style = TextStyle(color = primary, fontSize = 20.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            Text(
                text = context.getString(R.string.widget_unit_h),
                style = TextStyle(color = secondary, fontSize = 11.sp),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.width(2.dp))
        }
        Text(
            text = minutes.toString(),
            style = TextStyle(color = primary, fontSize = 20.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        Text(
            text = context.getString(R.string.widget_unit_m),
            style = TextStyle(color = secondary, fontSize = 11.sp),
            maxLines = 1,
        )
    }
}

@Composable
private fun SecondaryMetricLine(
    context: Context,
    bucket: WidgetStatsBucket,
    primary: ColorProvider,
    secondary: ColorProvider,
) {
    val finished = bucket.finishedBooks
    val label = if (finished != null) R.string.widget_label_finished else R.string.widget_label_read
    val value = finished ?: (bucket.readingDays ?: 0)
    val unit = if (finished != null) R.string.widget_unit_books_full else R.string.widget_unit_days_full
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            text = context.getString(label),
            style = TextStyle(color = secondary, fontSize = 11.sp),
            maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.width(3.dp))
        Text(
            text = value.toString(),
            style = TextStyle(color = primary, fontSize = 17.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.width(2.dp))
        Text(
            text = context.getString(unit),
            style = TextStyle(color = secondary, fontSize = 11.sp),
            maxLines = 1,
        )
    }
}

@Composable
private fun HighlightItem(
    label: String,
    value: String,
    primary: ColorProvider,
    secondary: ColorProvider,
) {
    Column {
        Text(text = label, style = TextStyle(color = secondary, fontSize = 10.sp), maxLines = 1)
        Text(
            text = value,
            style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}
