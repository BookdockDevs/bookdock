package app.bookdock.android.ui.archive

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ArchiveTheme
import app.bookdock.android.model.ReadingGoals
import app.bookdock.android.model.formatArchiveDuration
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.library.BookDetailSheetHeader
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class ExpandedGoal {
    DAILY,
    WEEKLY,
    YEARLY,
}

/**
 * Matches iOS `ReadingGoalsSettingsSheet`:
 * - 3 separate inset-grouped toggle cards (Daily / Weekly / Yearly books)
 * - Value pill row that expands an inline step adjuster when tapped
 * - Footer copy: "按完读记录统计，重读或移除书籍不影响计数。"
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingGoalsSettingsSheet(
    goals: ReadingGoals,
    onSaveGoals: suspend (ReadingGoals) -> String?,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val english = LocalConfiguration.current.locales.get(0)?.language == "en"
    val accent = ArchiveTheme.chartAccent(colors.isDark)

    var dailyEnabled by remember { mutableStateOf(goals.dailyMinutes != null) }
    var dailyMinutes by remember { mutableIntStateOf(snap(goals.dailyMinutes ?: 30, 5, 5..360)) }
    var weeklyEnabled by remember { mutableStateOf(goals.weeklyMinutes != null) }
    var weeklyMinutes by remember { mutableIntStateOf(snap(goals.weeklyMinutes ?: 180, 15, 30..2520)) }
    var yearlyEnabled by remember { mutableStateOf(goals.activeYearlyBooks != null) }
    var yearlyBooks by remember { mutableIntStateOf((goals.activeYearlyBooks ?: 12).coerceIn(1, 365)) }
    var expandedGoal by remember { mutableStateOf<ExpandedGoal?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BookdockSheet(onDismissRequest = { if (!saving) onDismiss() }) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            BookDetailSheetHeader(
                title = stringResource(R.string.archive_goals_title),
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { if (!saving) onDismiss() },
                trailingText = stringResource(R.string.action_done),
                trailingEnabled = !saving,
                onTrailingClick = {
                    if (saving) return@BookDetailSheetHeader
                    saving = true
                    errorMessage = null
                    scope.launch {
                        val error = onSaveGoals(
                            ReadingGoals(
                                dailyMinutes = if (dailyEnabled) dailyMinutes else null,
                                weeklyMinutes = if (weeklyEnabled) weeklyMinutes else null,
                                yearlyBooks = if (yearlyEnabled) yearlyBooks else null,
                            ),
                        )
                        saving = false
                        if (error != null) errorMessage = error else onDismiss()
                    }
                },
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (saving) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = accent)
                    }
                }
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage.orEmpty(),
                        fontSize = 13.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                // Daily Goal Section
                GoalSettingCard(
                    title = stringResource(R.string.archive_goal_daily_minutes),
                    enabled = dailyEnabled,
                    onToggle = { enabled ->
                        dailyEnabled = enabled
                        expandedGoal = if (enabled) ExpandedGoal.DAILY else expandedGoal.takeIf { it != ExpandedGoal.DAILY }
                    },
                    valueText = formatArchiveDuration(dailyMinutes * 60, english),
                    expanded = dailyEnabled && expandedGoal == ExpandedGoal.DAILY,
                    onValueClick = {
                        expandedGoal = if (expandedGoal == ExpandedGoal.DAILY) null else ExpandedGoal.DAILY
                    },
                    accent = accent,
                    onDecrement = { dailyMinutes = (dailyMinutes - 5).coerceAtLeast(5) },
                    onIncrement = { dailyMinutes = (dailyMinutes + 5).coerceAtMost(360) },
                    canDecrement = dailyMinutes > 5,
                    canIncrement = dailyMinutes < 360,
                )

                // Weekly Goal Section
                GoalSettingCard(
                    title = stringResource(R.string.archive_goal_weekly_minutes),
                    enabled = weeklyEnabled,
                    onToggle = { enabled ->
                        weeklyEnabled = enabled
                        expandedGoal = if (enabled) ExpandedGoal.WEEKLY else expandedGoal.takeIf { it != ExpandedGoal.WEEKLY }
                    },
                    valueText = formatArchiveDuration(weeklyMinutes * 60, english),
                    expanded = weeklyEnabled && expandedGoal == ExpandedGoal.WEEKLY,
                    onValueClick = {
                        expandedGoal = if (expandedGoal == ExpandedGoal.WEEKLY) null else ExpandedGoal.WEEKLY
                    },
                    accent = accent,
                    onDecrement = { weeklyMinutes = (weeklyMinutes - 15).coerceAtLeast(30) },
                    onIncrement = { weeklyMinutes = (weeklyMinutes + 15).coerceAtMost(2520) },
                    canDecrement = weeklyMinutes > 30,
                    canIncrement = weeklyMinutes < 2520,
                )

                // Yearly Books Section + footer
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GoalSettingCard(
                        title = stringResource(R.string.archive_goal_yearly_books),
                        enabled = yearlyEnabled,
                        onToggle = { enabled ->
                            yearlyEnabled = enabled
                            expandedGoal = if (enabled) ExpandedGoal.YEARLY else expandedGoal.takeIf { it != ExpandedGoal.YEARLY }
                        },
                        valueText = stringResource(R.string.archive_goal_target_books_fmt, yearlyBooks),
                        expanded = yearlyEnabled && expandedGoal == ExpandedGoal.YEARLY,
                        onValueClick = {
                            expandedGoal = if (expandedGoal == ExpandedGoal.YEARLY) null else ExpandedGoal.YEARLY
                        },
                        accent = accent,
                        onDecrement = { yearlyBooks = (yearlyBooks - 1).coerceAtLeast(1) },
                        onIncrement = { yearlyBooks = (yearlyBooks + 1).coerceAtMost(365) },
                        canDecrement = yearlyBooks > 1,
                        canIncrement = yearlyBooks < 365,
                    )
                    Text(
                        text = stringResource(R.string.archive_goals_yearly_footer),
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GoalSettingCard(
    title: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    valueText: String,
    expanded: Boolean,
    onValueClick: () -> Unit,
    accent: Color,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    canDecrement: Boolean,
    canIncrement: Boolean,
) {
    val colors = BookdockTheme.colors
    BookdockGroupedCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = title, fontSize = 15.sp, color = colors.ink, modifier = Modifier.weight(1f))
            BookdockSwitch(checked = enabled, onCheckedChange = onToggle)
        }
        AnimatedVisibility(visible = enabled) {
            Column {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onValueClick)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.archive_goals_target_label),
                        fontSize = 15.sp,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = valueText,
                        fontSize = 14.sp,
                        fontWeight = if (expanded) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (expanded) accent else colors.ink,
                        modifier = Modifier
                            .clip(BookdockShapeTokens.segmentedTrack)
                            .background(if (expanded) accent.copy(alpha = 0.14f) else colors.ink.copy(alpha = 0.06f))
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Column {
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            StepCircleButton(Icons.Outlined.Remove, canDecrement, onDecrement)
                            Text(
                                text = valueText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            StepCircleButton(Icons.Outlined.Add, canIncrement, onIncrement)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(BookdockShapeTokens.capsule)
            .background(if (enabled) colors.ink.copy(alpha = 0.08f) else colors.ink.copy(alpha = 0.03f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) colors.ink else colors.inkTertiary.copy(alpha = 0.4f),
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun snap(value: Int, step: Int, range: IntRange): Int {
    val clamped = value.coerceIn(range)
    val rounded = (clamped.toDouble() / step.toDouble()).roundToInt() * step
    return rounded.coerceIn(range)
}
