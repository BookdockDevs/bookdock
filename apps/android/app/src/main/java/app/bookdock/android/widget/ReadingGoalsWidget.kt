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
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.bookdock.android.R
import app.bookdock.android.model.ReadingGoalProgress

class ReadingGoalsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReadingGoalsWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetPreferences.clearWidget(context, it) }
    }
}

class ReadingGoalsWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        provideContent {
            val revision = currentState(key = WIDGET_REVISION_KEY) ?: 0L
            val focus = remember(revision, appWidgetId) {
                if (appWidgetId >= 0) WidgetPreferences.goalFocus(context, appWidgetId) else ReadingGoalFocusOption.AUTO
            }
            val snapshot = remember(revision) { WidgetSnapshotStore.load(context)?.projected() }
            val isDark = WidgetGraphics.isDarkTheme(context)
            ReadingGoalsContent(context = context, snapshot = snapshot, focus = focus, isDark = isDark)
        }
    }
}

private data class ResolvedGoalMetric(
    val kind: ReadingGoalFocusOption,
    val label: String,
    val heroTitle: String,
    val heroValue: String,
    val heroUnit: String,
    val statusText: String,
    val ratio: Double,
    val clampedRatio: Double,
    val percent: Int,
    val isCompleted: Boolean,
    val isOverflow: Boolean,
)

private fun resolveGoalMetrics(context: Context, goals: WidgetGoalSnapshot): List<ResolvedGoalMetric> = buildList {
    goals.goals.dailyMinutes?.takeIf { it > 0 }?.let { targetMinutes ->
        val progress = ReadingGoalProgress.duration(goals.todaySeconds, targetMinutes)
        val (value, unit) = WidgetFormatters.compactHero(context, goals.todaySeconds)
        val targetText = WidgetFormatters.durationShort(context, targetMinutes * 60)
        val statusText = when {
            !progress.hasProgress -> context.getString(R.string.widget_goal_target, targetText)
            progress.isOverflow -> context.getString(R.string.widget_goal_met_overflow, progress.percent)
            progress.isCompleted -> context.getString(R.string.widget_goal_met)
            else -> context.getString(
                R.string.widget_goal_to_go,
                WidgetFormatters.durationShort(context, progress.remainingDisplaySeconds),
            )
        }
        add(
            ResolvedGoalMetric(
                kind = ReadingGoalFocusOption.DAILY,
                label = context.getString(R.string.widget_goal_label_today),
                heroTitle = context.getString(R.string.widget_goal_title_today),
                heroValue = value,
                heroUnit = unit,
                statusText = statusText,
                ratio = progress.ratio,
                clampedRatio = progress.clampedRatio,
                percent = progress.percent,
                isCompleted = progress.isCompleted,
                isOverflow = progress.isOverflow,
            ),
        )
    }

    goals.goals.weeklyMinutes?.takeIf { it > 0 }?.let { targetMinutes ->
        val progress = ReadingGoalProgress.duration(goals.weekSeconds, targetMinutes)
        val (value, unit) = WidgetFormatters.compactHero(context, goals.weekSeconds)
        val targetText = WidgetFormatters.durationShort(context, targetMinutes * 60)
        val statusText = when {
            !progress.hasProgress -> context.getString(R.string.widget_goal_target, targetText)
            progress.isOverflow -> context.getString(R.string.widget_goal_met_overflow, progress.percent)
            progress.isCompleted -> context.getString(R.string.widget_goal_met)
            else -> context.getString(
                R.string.widget_goal_to_go,
                WidgetFormatters.durationShort(context, progress.remainingDisplaySeconds),
            )
        }
        add(
            ResolvedGoalMetric(
                kind = ReadingGoalFocusOption.WEEKLY,
                label = context.getString(R.string.widget_goal_label_week),
                heroTitle = context.getString(R.string.widget_goal_title_week),
                heroValue = value,
                heroUnit = unit,
                statusText = statusText,
                ratio = progress.ratio,
                clampedRatio = progress.clampedRatio,
                percent = progress.percent,
                isCompleted = progress.isCompleted,
                isOverflow = progress.isOverflow,
            ),
        )
    }

    goals.goals.activeYearlyBooks?.let { targetBooks ->
        val finished = goals.yearlyFinishedBooks ?: 0
        val progress = ReadingGoalProgress.books(finished, targetBooks)
        val targetText = context.getString(R.string.widget_books_compact, targetBooks)
        val statusText = when {
            !progress.hasProgress -> context.getString(R.string.widget_goal_target, targetText)
            progress.isOverflow -> context.getString(R.string.widget_goal_done_overflow, progress.percent)
            progress.isCompleted -> context.getString(R.string.widget_goal_done)
            else -> context.getString(R.string.widget_goal_books_to_go, progress.remainingCount)
        }
        add(
            ResolvedGoalMetric(
                kind = ReadingGoalFocusOption.YEARLY,
                label = context.getString(R.string.widget_goal_label_year),
                heroTitle = context.getString(R.string.widget_goal_title_year),
                heroValue = finished.toString(),
                heroUnit = context.getString(R.string.widget_unit_books_full),
                statusText = statusText,
                ratio = progress.ratio,
                clampedRatio = progress.clampedRatio,
                percent = progress.percent,
                isCompleted = progress.isCompleted,
                isOverflow = progress.isOverflow,
            ),
        )
    }
}

@Composable
private fun ReadingGoalsContent(
    context: Context,
    snapshot: WidgetSnapshot?,
    focus: ReadingGoalFocusOption,
    isDark: Boolean,
) {
    val goals = snapshot?.goals ?: WidgetGoalSnapshot()
    val metrics = resolveGoalMetrics(context, goals)
    val primary = if (focus == ReadingGoalFocusOption.AUTO) {
        metrics.firstOrNull()
    } else {
        metrics.firstOrNull { it.kind == focus } ?: metrics.firstOrNull()
    }
    val secondary = if (primary != null) metrics.filter { it.kind != primary.kind } else emptyList()
    val destination = if (metrics.isEmpty()) BookDockDeepLink.ArchiveGoals else BookDockDeepLink.Archive
    val isMedium = LocalSize.current.width >= WIDGET_MEDIUM_BREAKPOINT

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(Color(WidgetGraphics.surfaceBackground(isDark)))
            .padding(14.dp)
            .clickable(deepLinkAction(context, destination)),
    ) {
        if (primary == null) {
            GoalsUnconfigured(context, isDark)
        } else if (isMedium) {
            GoalsMedium(context, goals, primary, secondary, isDark)
        } else {
            GoalsSmall(context, goals, primary, isDark)
        }
    }
}

@Composable
private fun GoalsSmall(
    context: Context,
    goals: WidgetGoalSnapshot,
    metric: ResolvedGoalMetric,
    isDark: Boolean,
) {
    val secondary = ColorProvider(Color(WidgetGraphics.secondaryText(isDark)))
    val amber = ColorProvider(Color(WidgetGraphics.amberColor(isDark)))
    val accent = ColorProvider(Color(WidgetGraphics.accentColor(isDark)))
    val gauge = WidgetGraphics.renderArcGaugeBitmap(
        ratio = metric.ratio,
        clampedRatio = metric.clampedRatio,
        isOverflow = metric.isOverflow,
        heroValue = metric.heroValue,
        heroUnit = metric.heroUnit,
        isDark = isDark,
    )

    Column(
        modifier = GlanceModifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = metric.heroTitle,
                style = TextStyle(color = secondary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            if (goals.currentStreak > 0) {
                val flameBitmap = remember(isDark) { WidgetGraphics.renderFlameBitmap(WidgetGraphics.amberColor(isDark), 36) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        provider = ImageProvider(flameBitmap),
                        contentDescription = null,
                        modifier = GlanceModifier.width(11.dp).height(11.dp),
                    )
                    Spacer(modifier = GlanceModifier.width(2.dp))
                    Text(
                        text = goals.currentStreak.toString(),
                        style = TextStyle(color = amber, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(modifier = GlanceModifier.defaultWeight())
        Image(
            provider = ImageProvider(gauge),
            contentDescription = metric.statusText,
            modifier = GlanceModifier.width(124.dp).height(68.dp),
        )
        Spacer(modifier = GlanceModifier.height(4.dp))
        Text(
            text = metric.statusText,
            style = TextStyle(
                color = if (metric.isCompleted) accent else secondary,
                fontSize = 11.sp,
                fontWeight = if (metric.isCompleted) FontWeight.Bold else FontWeight.Normal,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun GoalsMedium(
    context: Context,
    goals: WidgetGoalSnapshot,
    primary: ResolvedGoalMetric,
    secondaryMetrics: List<ResolvedGoalMetric>,
    isDark: Boolean,
) {
    val primaryColor = ColorProvider(Color(WidgetGraphics.primaryText(isDark)))
    val secondaryColor = ColorProvider(Color(WidgetGraphics.secondaryText(isDark)))
    val accent = ColorProvider(Color(WidgetGraphics.accentColor(isDark)))
    val amber = ColorProvider(Color(WidgetGraphics.amberColor(isDark)))
    val divider = Color(WidgetGraphics.dividerColor(isDark))
    val gauge = WidgetGraphics.renderArcGaugeBitmap(
        ratio = primary.ratio,
        clampedRatio = primary.clampedRatio,
        isOverflow = primary.isOverflow,
        heroValue = primary.heroValue,
        heroUnit = primary.heroUnit,
        isDark = isDark,
    )

    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(
            modifier = GlanceModifier.defaultWeight().fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = primary.heroTitle,
                style = TextStyle(color = secondaryColor, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Image(
                provider = ImageProvider(gauge),
                contentDescription = primary.statusText,
                modifier = GlanceModifier.width(124.dp).height(68.dp),
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = primary.statusText,
                style = TextStyle(
                    color = if (primary.isCompleted) accent else secondaryColor,
                    fontSize = 11.sp,
                    fontWeight = if (primary.isCompleted) FontWeight.Bold else FontWeight.Normal,
                ),
                maxLines = 1,
            )
        }
        Spacer(modifier = GlanceModifier.width(10.dp))
        Box(modifier = GlanceModifier.width(1.dp).fillMaxHeight().background(divider)) {}
        Spacer(modifier = GlanceModifier.width(12.dp))
        Column(
            modifier = GlanceModifier.defaultWeight().fillMaxHeight().padding(top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (secondaryMetrics.isNotEmpty()) {
                secondaryMetrics.forEachIndexed { idx, item ->
                    if (idx > 0) Spacer(modifier = GlanceModifier.height(8.dp))
                    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = item.label,
                            style = TextStyle(color = secondaryColor, fontSize = 11.sp),
                            modifier = GlanceModifier.defaultWeight(),
                            maxLines = 1,
                        )
                        Text(
                            text = "${item.percent}%",
                            style = TextStyle(
                                color = if (item.isCompleted) accent else primaryColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                    Spacer(modifier = GlanceModifier.height(2.dp))
                    Text(
                        text = item.statusText,
                        style = TextStyle(color = secondaryColor, fontSize = 10.sp),
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    text = context.getString(R.string.widget_week_total),
                    style = TextStyle(color = secondaryColor, fontSize = 11.sp),
                    maxLines = 1,
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = WidgetFormatters.durationShort(context, goals.weekSeconds),
                    style = TextStyle(color = primaryColor, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
            }
            Spacer(modifier = GlanceModifier.defaultWeight())
            val flameBitmap = remember(isDark, goals.currentStreak > 0) {
                WidgetGraphics.renderFlameBitmap(
                    if (goals.currentStreak > 0) WidgetGraphics.amberColor(isDark) else WidgetGraphics.secondaryText(isDark),
                    36,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (goals.currentStreak > 0) {
                    Image(
                        provider = ImageProvider(flameBitmap),
                        contentDescription = null,
                        modifier = GlanceModifier.width(11.dp).height(11.dp),
                    )
                    Spacer(modifier = GlanceModifier.width(3.dp))
                }
                Text(
                    text = if (goals.currentStreak > 0) {
                        context.getString(R.string.widget_streak_days, goals.currentStreak)
                    } else {
                        context.getString(R.string.widget_no_reading_today)
                    },
                    style = TextStyle(
                        color = if (goals.currentStreak > 0) amber else secondaryColor,
                        fontSize = 11.sp,
                        fontWeight = if (goals.currentStreak > 0) FontWeight.Medium else FontWeight.Normal,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun GoalsUnconfigured(context: Context, isDark: Boolean) {
    val primary = ColorProvider(Color(WidgetGraphics.primaryText(isDark)))
    val secondary = ColorProvider(Color(WidgetGraphics.secondaryText(isDark)))
    val brand = remember(isDark) { WidgetGraphics.renderBrandMarkBitmap(WidgetGraphics.accentColor(isDark), 56) }

    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(brand),
            contentDescription = context.getString(R.string.widget_goals_title),
            modifier = GlanceModifier.size(22.dp),
        )
        Spacer(modifier = GlanceModifier.defaultWeight())
        Text(
            text = context.getString(R.string.widget_goals_title),
            style = TextStyle(color = primary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            text = context.getString(R.string.widget_goals_tap_to_set),
            style = TextStyle(color = secondary, fontSize = 12.sp),
            maxLines = 2,
        )
    }
}
