package app.bookdock.android.ui.reader

import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.ULocale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import app.bookdock.android.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

internal enum class IdeaTimeUnit { NOW, MINUTES, HOURS, DAYS, WEEKS, MONTHS, YEARS, DATE }
internal data class IdeaTime(val amount: Long, val unit: IdeaTimeUnit)

internal fun ideaTime(timestamp: Long, now: Long, zone: ZoneId, discussion: Boolean): IdeaTime {
    val seconds = (now - timestamp) / 1000
    if (seconds < 60) return IdeaTime(0, IdeaTimeUnit.NOW)
    if (seconds < 3600) return IdeaTime(seconds / 60, IdeaTimeUnit.MINUTES)
    if (seconds < 86400) return IdeaTime(seconds / 3600, IdeaTimeUnit.HOURS)
    val days = seconds / 86400
    if (discussion) return IdeaTime(days, if (days < 30) IdeaTimeUnit.DAYS else IdeaTimeUnit.DATE)
    val date = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val months = ChronoUnit.MONTHS.between(date, today)
    return when {
        months >= 12 -> IdeaTime(months / 12, IdeaTimeUnit.YEARS)
        months > 0 -> IdeaTime(months, IdeaTimeUnit.MONTHS)
        days >= 7 -> IdeaTime(days / 7, IdeaTimeUnit.WEEKS)
        else -> IdeaTime(days, IdeaTimeUnit.DAYS)
    }
}

// Popovers use short locale units. Discussion footers use elapsed days, then a calendar date.
@Composable
internal fun formatRelativeIdeaTime(timestampMs: Long, discussion: Boolean = false): String {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val locale = LocalLocale.current.platformLocale
    val (value, unit) = ideaTime(timestampMs, now, zone, discussion)
    if (unit == IdeaTimeUnit.NOW) return stringResource(R.string.time_just_now)
    if (discussion) {
        return when (unit) {
            IdeaTimeUnit.MINUTES -> stringResource(R.string.time_minutes_ago_fmt, value)
            IdeaTimeUnit.HOURS -> stringResource(R.string.time_hours_ago_fmt, value)
            IdeaTimeUnit.DAYS -> stringResource(R.string.time_days_ago_fmt, value)
            else -> {
                val date = Instant.ofEpochMilli(timestampMs).atZone(zone)
                val sameYear = date.year == Instant.ofEpochMilli(now).atZone(zone).year
                val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, if (sameYear) "MMMd" else "yMMMd")
                date.format(DateTimeFormatter.ofPattern(pattern, locale))
            }
        }
    }
    val formatter = remember(locale) {
        RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null,
            RelativeDateTimeFormatter.Style.SHORT, DisplayContext.CAPITALIZATION_NONE)
    }
    val relativeUnit = when (unit) {
        IdeaTimeUnit.MINUTES -> RelativeUnit.MINUTES
        IdeaTimeUnit.HOURS -> RelativeUnit.HOURS
        IdeaTimeUnit.DAYS -> RelativeUnit.DAYS
        IdeaTimeUnit.WEEKS -> RelativeUnit.WEEKS
        IdeaTimeUnit.MONTHS -> RelativeUnit.MONTHS
        else -> RelativeUnit.YEARS
    }
    return formatter.format(value.toDouble(), RelativeDateTimeFormatter.Direction.LAST, relativeUnit)
}
