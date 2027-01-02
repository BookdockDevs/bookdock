package app.bookdock.android.ui.reader

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.reader.ManualReadingTimerState
import app.bookdock.android.reader.formatTimerClock
import app.bookdock.android.ui.components.BookdockGlassSurface
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.delay

/**
 * Reusable circular 40dp glass icon button for collapsed floating reader tools.
 * Mirrors iOS `ReaderTimerPill` idle button geometry.
 */
@Composable
fun ReaderCapsuleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = BookdockTheme.colors.ink,
    size: Dp = 40.dp,
    iconSize: Dp = 18.dp,
) {
    BookdockGlassSurface(
        shape = CircleShape,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { this.contentDescription = contentDescription }
                .alpha(if (enabled) 1f else 0.45f),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Reusable 36dp-tall glass activity capsule for ongoing reader tools:
 * manual timer, automatic page turning, and read-aloud speech.
 * Mirrors iOS `ReaderTimerPill` / `ReaderAutoReadingPill` / `ReaderSpeechPill`.
 */
@Composable
fun ReaderActivityCapsule(
    primaryIcon: ImageVector,
    primaryContentDescription: String,
    onPrimaryClick: () -> Unit,
    stopContentDescription: String,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
    primaryLabel: String? = null,
    secondaryIcon: ImageVector? = null,
    secondaryContentDescription: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    stopEnabled: Boolean = enabled,
    primaryTint: Color = BookdockTheme.colors.ink,
    secondaryTint: Color = BookdockTheme.colors.ink,
    stopTint: Color = BookdockTheme.colors.ink,
) {
    val colors = BookdockTheme.colors
    BookdockGlassSurface(
        shape = CircleShape,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onPrimaryClick,
                    )
                    .padding(start = 12.dp, end = 8.dp)
                    .semantics { contentDescription = primaryContentDescription }
                    .alpha(if (enabled) 1f else 0.45f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = primaryIcon,
                    contentDescription = null,
                    tint = primaryTint,
                    modifier = Modifier.size(15.dp),
                )
                if (!primaryLabel.isNullOrEmpty()) {
                    Text(
                        text = primaryLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }

            if (secondaryIcon != null && onSecondaryClick != null) {
                VerticalDivider(
                    modifier = Modifier.height(16.dp),
                    thickness = 0.5.dp,
                    color = colors.hairline,
                )
                Box(
                    modifier = Modifier
                        .size(width = 32.dp, height = 36.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClick = onSecondaryClick,
                        )
                        .semantics {
                            if (secondaryContentDescription != null) {
                                contentDescription = secondaryContentDescription
                            }
                        }
                        .alpha(if (enabled) 1f else 0.45f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = secondaryIcon,
                        contentDescription = null,
                        tint = secondaryTint,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            VerticalDivider(
                modifier = Modifier.height(16.dp),
                thickness = 0.5.dp,
                color = colors.hairline,
            )

            Box(
                modifier = Modifier
                    .width(32.dp)
                    .height(36.dp)
                    .clip(CircleShape)
                    .clickable(
                        enabled = stopEnabled,
                        role = Role.Button,
                        onClick = onStopClick,
                    )
                    .semantics { contentDescription = stopContentDescription }
                    .alpha(if (stopEnabled) 1f else 0.45f),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = null,
                    tint = stopTint,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/**
 * Floating manual reading timer control matching iOS `ReaderTimerPill`.
 * Shows a 40dp circular button when idle and expands into a live monospaced capsule while active.
 */
@Composable
fun ReaderTimerPill(
    timer: ManualReadingTimerState?,
    busy: Boolean,
    onStartTimer: () -> Unit,
    onTogglePause: () -> Unit,
    onStopTimer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val startLabel = stringResource(R.string.reader_timer_start)
    val pauseLabel = stringResource(R.string.reader_timer_pause)
    val resumeLabel = stringResource(R.string.reader_timer_resume)
    val stopLabel = stringResource(R.string.reader_timer_stop)

    var displaySeconds by remember(timer?.startedAtMs, timer?.isPaused, timer?.accumulatedSeconds) {
        mutableIntStateOf(
            timer?.elapsedSeconds(SystemClock.elapsedRealtime()) ?: 0,
        )
    }

    LaunchedEffect(timer?.startedAtMs, timer?.isPaused, timer?.accumulatedSeconds, timer?.startUptimeMs) {
        val current = timer ?: return@LaunchedEffect
        displaySeconds = current.elapsedSeconds(SystemClock.elapsedRealtime())
        if (current.isPaused) return@LaunchedEffect
        while (true) {
            delay(500L)
            displaySeconds = current.elapsedSeconds(SystemClock.elapsedRealtime())
        }
    }

    AnimatedContent(
        targetState = timer != null,
        transitionSpec = {
            (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.92f)) togetherWith
                (fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.92f))
        },
        label = "ReaderTimerPill",
        modifier = modifier,
    ) { running ->
        if (running && timer != null) {
            val paused = timer.isPaused
            ReaderActivityCapsule(
                primaryIcon = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                primaryLabel = formatTimerClock(displaySeconds),
                primaryContentDescription = if (paused) resumeLabel else pauseLabel,
                onPrimaryClick = onTogglePause,
                stopContentDescription = stopLabel,
                onStopClick = onStopTimer,
                enabled = !busy,
            )
        } else {
            ReaderCapsuleIconButton(
                icon = Icons.Outlined.Timer,
                contentDescription = startLabel,
                onClick = onStartTimer,
                enabled = !busy,
            )
        }
    }
}

@Preview(name = "Timer Pill - Idle", showBackground = true, backgroundColor = 0xFFFAF5E6)
@Composable
private fun ReaderTimerPillIdlePreview() {
    BookdockTheme(themeMode = ThemeMode.LIGHT) {
        Box(modifier = Modifier.padding(16.dp)) {
            ReaderTimerPill(
                timer = null,
                busy = false,
                onStartTimer = {},
                onTogglePause = {},
                onStopTimer = {},
            )
        }
    }
}

@Preview(name = "Timer Pill - Running", showBackground = true, backgroundColor = 0xFFFAF5E6)
@Composable
private fun ReaderTimerPillRunningPreview() {
    BookdockTheme(themeMode = ThemeMode.LIGHT) {
        Box(modifier = Modifier.padding(16.dp)) {
            ReaderActivityCapsule(
                primaryIcon = Icons.Rounded.Pause,
                primaryLabel = "02:06",
                primaryContentDescription = "Pause timer",
                onPrimaryClick = {},
                stopContentDescription = "Stop timer",
                onStopClick = {},
            )
        }
    }
}

@Preview(name = "Timer Pill - Paused Dark", showBackground = true, backgroundColor = 0xFF121214)
@Composable
private fun ReaderTimerPillPausedDarkPreview() {
    BookdockTheme(themeMode = ThemeMode.DARK) {
        Box(modifier = Modifier.padding(16.dp)) {
            ReaderActivityCapsule(
                primaryIcon = Icons.Rounded.PlayArrow,
                primaryLabel = "1:04:29",
                primaryContentDescription = "Resume timer",
                onPrimaryClick = {},
                stopContentDescription = "Stop timer",
                onStopClick = {},
            )
        }
    }
}
