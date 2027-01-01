package app.bookdock.android.reader

import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.InstanceReviewContext
import app.bookdock.android.model.ReadingSession
import org.json.JSONObject
import java.util.Locale

/**
 * Completion data gathered when the shared reader shell reaches the final readable section.
 * Remote book stats live on the server ledger and are null until that ledger arrives;
 * device books compute them from the local reading sessions.
 */
data class ReaderEndOfBookContext(
    val readStatus: String? = null,
    val durationSeconds: Int? = null,
    val readingDays: Int? = null,
    val earliestDate: String? = null,
    val statsLoaded: Boolean = false,
    /** All-time finished book count; never take a time-scoped archive snapshot as the rank base. */
    val finishedBooksCount: Int? = null,
    val serverReviewContext: InstanceReviewContext? = null,
    val deviceReview: DeviceBookReview? = null,
)

data class ReaderEndOfBookSnapshot(
    val title: String,
    val isRemote: Boolean,
    val isSample: Boolean = false,
    val serverAvailable: Boolean = false,
    val context: ReaderEndOfBookContext = ReaderEndOfBookContext(),
    val annotationCount: Int = 0,
    val busy: Boolean = false,
)

data class ReaderEndOfBookStrings(
    val endTitle: String,
    val finishedTitle: String,
    val achievementLabel: String,
    val rankPrefix: String,
    val rankTextFormat: String,
    val durationLabel: String,
    val daysLabel: String,
    val notesLabel: String,
    val hoursUnit: String,
    val minutesUnit: String,
    val daysUnit: String,
    val notesUnit: String,
    val finishLabel: String,
    val busyLabel: String,
    val closeLabel: String,
    val writeReviewLabel: String,
    val myReviewLabel: String,
    val startedDateFormat: String,
    val dateFormat: String,
)

data class DeviceCompletionStats(
    val totalSeconds: Int = 0,
    val readingDays: Int = 0,
    val earliestDate: String? = null,
)

/**
 * Mirrors iOS `ReaderEndOfBookState` and the fields consumed by `reader-host/end-of-book.js`.
 */
data class ReaderEndOfBookState(
    val title: String,
    val finished: Boolean,
    val finishedTitle: String,
    val endTitle: String,
    val achievementLabel: String,
    val finishedRankPrefix: String,
    val finishedRankText: String,
    val durationLabel: String,
    val daysLabel: String,
    val notesLabel: String,
    val hoursUnit: String,
    val minutesUnit: String,
    val daysUnit: String,
    val notesUnit: String,
    val finishLabel: String,
    val busyLabel: String,
    val closeLabel: String,
    val durationHours: Int,
    val durationMinutes: Int,
    val readingDays: Int,
    val annotationCount: Int,
    val statsPending: Boolean,
    val startedText: String?,
    val canReview: Boolean,
    val reviewRating: Double?,
    val reviewTitle: String?,
    val reviewLabel: String,
    val busy: Boolean,
) {
    companion object {
        private const val MIN_READING_DAY_SECONDS = 60

        /** Mirrors iOS `ReaderTime.dailyTotals` for device completion stats. */
        fun deviceCompletionStats(sessions: List<ReadingSession>): DeviceCompletionStats {
            val daily = mutableMapOf<String, Int>()
            for (session in sessions) {
                for (bucket in session.buckets()) {
                    if (bucket.durationSeconds <= 0) continue
                    daily[bucket.date] = (daily[bucket.date] ?: 0) + bucket.durationSeconds
                }
            }
            return DeviceCompletionStats(
                totalSeconds = daily.values.sum(),
                readingDays = daily.values.count { it >= MIN_READING_DAY_SECONDS },
                earliestDate = daily.keys.minOrNull(),
            )
        }

        /** Mirrors iOS `syncEndOfBookState`: sub-minute sessions still show 1 minute. */
        fun splitDuration(totalSeconds: Int): Pair<Int, Int> {
            val total = maxOf(0, totalSeconds)
            val hours = total / 3_600
            val rawMinutes = (total % 3_600) / 60
            val effectiveMinutes = if (hours > 0) rawMinutes else if (total > 0) maxOf(1, rawMinutes) else 0
            return hours to effectiveMinutes
        }

        fun formatStartedDate(raw: String?, strings: ReaderEndOfBookStrings): String? {
            val date = raw?.takeIf { it.isNotBlank() } ?: return null
            val parts = date.split("-")
            val formatted = if (parts.size == 3) {
                val month = parts[1].toIntOrNull()
                val day = parts[2].toIntOrNull()
                if (month != null && day != null && month in 1..12 && day in 1..31) {
                    String.format(Locale.US, strings.dateFormat, month, day)
                } else {
                    date
                }
            } else {
                date
            }
            return String.format(Locale.US, strings.startedDateFormat, formatted)
        }

        fun from(snapshot: ReaderEndOfBookSnapshot, strings: ReaderEndOfBookStrings): ReaderEndOfBookState {
            val context = snapshot.context
            val isFinished = snapshot.isSample || context.readStatus == "finished"
            val statsPending = !snapshot.isSample && snapshot.isRemote && !context.statsLoaded
            val (hours, minutes) = splitDuration(context.durationSeconds ?: 0)
            val finishedRank = maxOf(1, (context.finishedBooksCount ?: 0) + if (isFinished) 0 else 1)
            val rankText = String.format(Locale.US, strings.rankTextFormat, finishedRank)

            val reviewRating: Double?
            val reviewTitle: String?
            val hasOwnReview: Boolean
            if (snapshot.isRemote) {
                val own = context.serverReviewContext?.own
                hasOwnReview = own != null
                reviewRating = own?.rating?.takeIf { it > 0.0 && it.isFinite() }
                reviewTitle = own?.title?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                val own = context.deviceReview
                hasOwnReview = own != null
                reviewRating = own?.rating?.takeIf { it > 0.0 && it.isFinite() }
                reviewTitle = own?.title?.trim()?.takeIf { it.isNotEmpty() }
            }
            val canReview = !snapshot.isSample && if (snapshot.isRemote) {
                snapshot.serverAvailable && context.serverReviewContext?.composer?.bookVersionId?.isNotBlank() == true
            } else {
                true
            }

            return ReaderEndOfBookState(
                title = snapshot.title,
                finished = isFinished,
                finishedTitle = strings.finishedTitle,
                endTitle = strings.endTitle,
                achievementLabel = strings.achievementLabel,
                finishedRankPrefix = strings.rankPrefix,
                finishedRankText = rankText,
                durationLabel = strings.durationLabel,
                daysLabel = strings.daysLabel,
                notesLabel = strings.notesLabel,
                hoursUnit = strings.hoursUnit,
                minutesUnit = strings.minutesUnit,
                daysUnit = strings.daysUnit,
                notesUnit = strings.notesUnit,
                finishLabel = strings.finishLabel,
                busyLabel = strings.busyLabel,
                closeLabel = strings.closeLabel,
                durationHours = hours,
                durationMinutes = minutes,
                readingDays = context.readingDays ?: 0,
                annotationCount = maxOf(0, snapshot.annotationCount),
                statsPending = statsPending,
                startedText = if (statsPending) null else formatStartedDate(context.earliestDate, strings),
                canReview = canReview,
                reviewRating = reviewRating,
                reviewTitle = reviewTitle,
                reviewLabel = if (hasOwnReview) strings.myReviewLabel else strings.writeReviewLabel,
                busy = snapshot.busy,
            )
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("finished", finished)
        put("finishedTitle", finishedTitle)
        put("endTitle", endTitle)
        put("achievementLabel", achievementLabel)
        put("finishedRankPrefix", finishedRankPrefix)
        put("finishedRankText", finishedRankText)
        put("durationLabel", durationLabel)
        put("daysLabel", daysLabel)
        put("notesLabel", notesLabel)
        put("hoursUnit", hoursUnit)
        put("minutesUnit", minutesUnit)
        put("daysUnit", daysUnit)
        put("notesUnit", notesUnit)
        put("finishLabel", finishLabel)
        put("busyLabel", busyLabel)
        put("closeLabel", closeLabel)
        put("durationHours", durationHours)
        put("durationMinutes", durationMinutes)
        put("readingDays", readingDays)
        put("annotationCount", annotationCount)
        put("statsPending", statsPending)
        put("startedText", startedText ?: JSONObject.NULL)
        put("canReview", canReview)
        put("reviewRating", reviewRating ?: JSONObject.NULL)
        put("reviewTitle", reviewTitle ?: JSONObject.NULL)
        put("reviewLabel", reviewLabel)
        put("busy", busy)
    }
}
