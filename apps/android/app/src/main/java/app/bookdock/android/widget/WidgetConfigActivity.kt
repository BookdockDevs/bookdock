package app.bookdock.android.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.lifecycleScope
import app.bookdock.android.R
import kotlinx.coroutines.launch

class ReadingGoalsConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val initial = WidgetPreferences.goalFocus(this, appWidgetId)
        val options = listOf(
            ReadingGoalFocusOption.AUTO to R.string.widget_goal_option_auto,
            ReadingGoalFocusOption.DAILY to R.string.widget_goal_option_daily,
            ReadingGoalFocusOption.WEEKLY to R.string.widget_goal_option_weekly,
            ReadingGoalFocusOption.YEARLY to R.string.widget_goal_option_yearly,
        )
        setContent {
            WidgetConfigScaffold(
                title = stringResource(R.string.widget_goal_config_title),
                options = options,
                initial = initial,
                onSave = { selected ->
                    WidgetPreferences.setGoalFocus(this, appWidgetId, selected)
                    confirmWidgetUpdate(appWidgetId, ReadingGoalsWidget())
                },
            )
        }
    }

    private fun confirmWidgetUpdate(appWidgetId: Int, widget: GlanceAppWidget) {
        lifecycleScope.launch {
            runCatching {
                val glanceId = GlanceAppWidgetManager(this@ReadingGoalsConfigActivity).getGlanceIdBy(appWidgetId)
                updateAppWidgetState(this@ReadingGoalsConfigActivity, glanceId) { prefs ->
                    prefs[WIDGET_REVISION_KEY] = System.currentTimeMillis()
                }
                widget.update(this@ReadingGoalsConfigActivity, glanceId)
            }
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        }
    }
}

class ReadingStatsConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val initial = WidgetPreferences.statsScope(this, appWidgetId)
        val options = listOf(
            ReadingStatsScopeOption.WEEK to R.string.widget_scope_option_week,
            ReadingStatsScopeOption.MONTH to R.string.widget_scope_option_month,
            ReadingStatsScopeOption.YEAR to R.string.widget_scope_option_year,
            ReadingStatsScopeOption.ALL_TIME to R.string.widget_scope_option_all,
        )
        setContent {
            WidgetConfigScaffold(
                title = stringResource(R.string.widget_stats_config_title),
                options = options,
                initial = initial,
                onSave = { selected ->
                    WidgetPreferences.setStatsScope(this, appWidgetId, selected)
                    confirmWidgetUpdate(appWidgetId, ReadingStatsWidget())
                },
            )
        }
    }

    private fun confirmWidgetUpdate(appWidgetId: Int, widget: GlanceAppWidget) {
        lifecycleScope.launch {
            runCatching {
                val glanceId = GlanceAppWidgetManager(this@ReadingStatsConfigActivity).getGlanceIdBy(appWidgetId)
                updateAppWidgetState(this@ReadingStatsConfigActivity, glanceId) { prefs ->
                    prefs[WIDGET_REVISION_KEY] = System.currentTimeMillis()
                }
                widget.update(this@ReadingStatsConfigActivity, glanceId)
            }
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        }
    }
}

@Composable
private fun <T> WidgetConfigScaffold(
    title: String,
    options: List<Pair<T, Int>>,
    initial: T,
    onSave: (T) -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val accent = Color(WidgetGraphics.accentColor(isDark))
    val background = Color(WidgetGraphics.surfaceBackground(isDark))
    val card = if (isDark) Color(0xFF242828) else Color.White
    var selected by remember { mutableStateOf(initial) }

    MaterialTheme(
        colorScheme = if (isDark) {
            darkColorScheme(primary = accent, background = background, surface = card)
        } else {
            lightColorScheme(primary = accent, background = background, surface = card)
        },
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(20.dp))
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = card,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        options.forEach { (value, labelRes) ->
                            val isSelected = value == selected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selected = value }
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSelected) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = accent,
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = { onSave(selected) },
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                ) {
                    Text(
                        text = stringResource(R.string.common_done),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
