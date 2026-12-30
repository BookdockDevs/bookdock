package app.bookdock.android.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.reader.AutoReadingMode
import app.bookdock.android.reader.AutoReadingPreferences
import app.bookdock.android.reader.AutoReadingState
import app.bookdock.android.reader.AutoReadingStatus
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.roundToInt

@Composable
internal fun autoReadingErrorMessage(error: String?): String? {
    if (error.isNullOrBlank()) return null
    return if (error == "reader.autoReadingFailed") {
        stringResource(R.string.reader_auto_reading_failed)
    } else {
        error
    }
}

/**
 * Edge-to-edge 2.5dp countdown bar displayed at the top of the reader viewport
 * during timed auto-reading. Mirrors iOS `ReaderAutoReadingProgressBar`.
 */
@Composable
internal fun ReaderAutoReadingProgressBar(
    state: AutoReadingState?,
    isScrolling: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val visible = enabled &&
        state != null &&
        !(isScrolling && state.mode == AutoReadingMode.SMOOTH) &&
        state.isActive
    if (!visible || state == null) return

    val colors = BookdockTheme.colors
    var nowMs by remember(state.status, state.stepStartedAtMs, state.stepDurationMs) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(state.status, state.stepStartedAtMs, state.stepDurationMs) {
        if (state.status != AutoReadingStatus.RUNNING) return@LaunchedEffect
        while (true) {
            withFrameMillis {
                nowMs = System.currentTimeMillis()
            }
        }
    }

    val fraction = when (state.status) {
        AutoReadingStatus.PAUSED -> {
            val duration = state.stepDurationMs ?: 0.0
            val remaining = state.stepRemainingMs ?: 0.0
            if (duration > 0.0) ((duration - remaining) / duration).coerceIn(0.0, 1.0).toFloat() else 0f
        }
        AutoReadingStatus.RUNNING -> {
            val started = state.stepStartedAtMs
            val duration = state.stepDurationMs ?: 0.0
            if (started != null && duration > 0.0) {
                ((nowMs.toDouble() - started) / duration.coerceAtLeast(1.0)).coerceIn(0.0, 1.0).toFloat()
            } else {
                0f
            }
        }
        AutoReadingStatus.IDLE -> 0f
    }

    val a11yLabel = stringResource(R.string.reader_auto_reading_progress_bar)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(2.5.dp)
            .background(colors.ink.copy(alpha = 0.12f))
            .semantics { contentDescription = a11yLabel },
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction)
                .background(colors.ink.copy(alpha = 0.45f)),
        )
    }
}

/**
 * Floating auto-reading capsule reusing [ReaderActivityCapsule].
 * Mirrors iOS `ReaderAutoReadingPill`.
 */
@Composable
internal fun ReaderAutoReadingPill(
    state: AutoReadingState,
    onTogglePause: () -> Unit,
    onOpenSettings: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isRunning = state.status == AutoReadingStatus.RUNNING
    val label = stringResource(
        if (isRunning) R.string.reader_auto_reading_active else R.string.reader_auto_reading_paused,
    )
    val primaryA11y = stringResource(
        if (isRunning) R.string.reader_auto_reading_pause_a11y else R.string.reader_auto_reading_resume_a11y,
    )
    ReaderActivityCapsule(
        primaryIcon = if (isRunning) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
        primaryLabel = label,
        primaryContentDescription = primaryA11y,
        onPrimaryClick = onTogglePause,
        secondaryIcon = Icons.Rounded.Tune,
        secondaryContentDescription = stringResource(R.string.reader_auto_reading),
        onSecondaryClick = onOpenSettings,
        stopContentDescription = stringResource(R.string.reader_auto_reading_stop_a11y),
        onStopClick = onStop,
        modifier = modifier,
    )
}

/**
 * Auto-reading configuration and transport sheet matching iOS `ReaderAutoReadingSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderAutoReadingSheet(
    isScrolling: Boolean,
    state: AutoReadingState?,
    preferences: AutoReadingPreferences,
    onPreferencesChange: (AutoReadingPreferences) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onConfigure: (AutoReadingMode, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val status = state?.status ?: AutoReadingStatus.IDLE
    val isActive = status == AutoReadingStatus.RUNNING || status == AutoReadingStatus.PAUSED
    val effectiveMode = if (isScrolling) preferences.mode else AutoReadingMode.TIMED
    val showsProgressBarToggle = !(isScrolling && effectiveMode == AutoReadingMode.SMOOTH)
    val errorMessage = autoReadingErrorMessage(state?.error)

    val primaryTitle = stringResource(
        when (status) {
            AutoReadingStatus.RUNNING -> R.string.reader_auto_reading_pause
            AutoReadingStatus.PAUSED -> R.string.reader_auto_reading_resume
            AutoReadingStatus.IDLE -> R.string.reader_auto_reading_start
        },
    )
    val primaryIcon = if (status == AutoReadingStatus.RUNNING) Icons.Rounded.Pause else Icons.Rounded.PlayArrow

    fun setSpeed(next: Int) {
        val clamped = next.coerceIn(1, 100)
        if (clamped == preferences.speed) return
        val updated = preferences.copy(speed = clamped)
        onPreferencesChange(updated)
        onConfigure(effectiveMode, clamped)
    }

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_auto_reading),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    text = stringResource(R.string.action_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (isScrolling) {
                            AutoReadingModePicker(
                                mode = preferences.mode,
                                onSelect = { next ->
                                    if (next != preferences.mode) {
                                        onPreferencesChange(preferences.copy(mode = next))
                                        onConfigure(next, preferences.speed)
                                    }
                                },
                            )
                        }

                        ReaderStepperSliderRow(
                            title = stringResource(R.string.reader_auto_reading_speed),
                            valueLabel = preferences.speed.toString(),
                            value = preferences.speed.toFloat(),
                            valueRange = 1f..100f,
                            onValueChange = { value -> setSpeed(value.roundToInt()) },
                            onDecrement = { setSpeed(preferences.speed - 5) },
                            onIncrement = { setSpeed(preferences.speed + 5) },
                            decrementEnabled = preferences.speed > 1,
                            incrementEnabled = preferences.speed < 100,
                            decrementContentDescription = stringResource(R.string.reader_auto_reading_slower),
                            incrementContentDescription = stringResource(R.string.reader_auto_reading_faster),
                        )

                        if (showsProgressBarToggle) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_auto_reading_progress_bar),
                                    fontSize = 15.sp,
                                    color = colors.ink,
                                )
                                BookdockSwitch(
                                    checked = preferences.showProgressBar,
                                    onCheckedChange = { checked ->
                                        onPreferencesChange(preferences.copy(showProgressBar = checked))
                                    },
                                )
                            }
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        fontSize = 12.5.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }

            ReaderTransportBar(
                primaryTitle = primaryTitle,
                primaryIcon = primaryIcon,
                onPrimaryClick = {
                    when (status) {
                        AutoReadingStatus.RUNNING -> onPause()
                        AutoReadingStatus.PAUSED -> {
                            onResume()
                            onDismiss()
                        }
                        AutoReadingStatus.IDLE -> {
                            onStart()
                            onDismiss()
                        }
                    }
                },
                showStop = isActive,
                stopContentDescription = stringResource(R.string.reader_auto_reading_stop_a11y),
                onStopClick = onStop,
            )
        }
    }
}

@Composable
private fun AutoReadingModePicker(
    mode: AutoReadingMode,
    onSelect: (AutoReadingMode) -> Unit,
) {
    val options = listOf(
        stringResource(R.string.reader_auto_reading_mode_smooth),
        stringResource(R.string.reader_auto_reading_mode_timed),
    )
    BookdockSegmentedControl(
        options = options,
        selectedIndex = if (mode == AutoReadingMode.SMOOTH) 0 else 1,
        onSelect = { index ->
            onSelect(if (index == 0) AutoReadingMode.SMOOTH else AutoReadingMode.TIMED)
        },
    )
}
