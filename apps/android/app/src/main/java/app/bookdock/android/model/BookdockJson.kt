package app.bookdock.android.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Shared declarative JSON codec for Bookdock Android wire DTOs and local vault records.
 * Mirrors iOS `JSONDecoder`/`JSONEncoder` expectations: tolerates additive fields from newer
 * servers, preserves explicit nulls only when intended, and keeps defaults consistent.
 */
@OptIn(ExperimentalSerializationApi::class)
val BookdockJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
}

@Serializable
data class PortableBookScope(
    val kind: String,
    val vaultId: String? = null,
    val connectionId: String? = null,
    val accountId: String? = null,
)

@Serializable
data class PortableBookRef(
    val scope: PortableBookScope,
    val bookId: String,
)

@Serializable
data class PortableContentRef(
    val book: PortableBookRef,
    val contentId: String,
)

@Serializable
data class PortableLayoutLocator(
    val engine: String,
    val version: String,
    val value: String,
)

@Serializable
data class PortableQuoteAnchor(
    val exact: String,
    val prefix: String? = null,
    val suffix: String? = null,
)

@Serializable
data class PortablePositionLocator(
    val content: PortableContentRef,
    val schemaVersion: Int,
    val kind: String,
    val value: String,
    val href: String? = null,
    val layout: PortableLayoutLocator? = null,
)

@Serializable
data class PortableHighlightLocator(
    val content: PortableContentRef,
    val schemaVersion: Int,
    val kind: String,
    val value: String,
    val href: String? = null,
    val quote: PortableQuoteAnchor? = null,
)

@Serializable
data class PortableUnsupportedLocator(
    val schemaVersion: Int,
    val kind: String,
    val value: String,
)

@Serializable
data class PortableTxtChapter(
    val title: String,
    val level: Int,
    val startOffset: Int,
    val endOffset: Int,
    val contentStartOffset: Int,
    val wordCount: Int,
)

@Serializable
data class PortableTxtPublication(
    val schemaVersion: Int,
    val fileName: String,
    val encoding: String,
    val artifactVersion: Int,
    val normalizedLength: Int,
    val chapters: List<PortableTxtChapter> = emptyList(),
)

@Serializable
data class PortableTimeFragment(
    val startedAt: Long,
    val endedAt: Long,
)

@Serializable
data class PortableReadingCapture(
    val book: PortableBookRef,
    val requestId: String,
    val source: String,
    val date: String,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val durationSeconds: Int,
    val timezone: String? = null,
    val fragments: List<PortableTimeFragment> = emptyList(),
)

@Serializable
data class PortableTimedCaptureGroup(
    val id: String,
    val book: PortableBookRef,
    val captures: List<PortableReadingCapture> = emptyList(),
)

@Serializable
data class PortablePresetOwner(
    val kind: String,
    val connectionId: String? = null,
    val accountId: String? = null,
)

@Serializable
data class PortablePresetBinding(
    val presetId: String,
    val owner: PortablePresetOwner,
)

@Serializable
data class PortableManualTimerSnapshot(
    val book: PortableBookRef,
    val requestId: String,
    val deviceId: String,
    val date: String,
    val timezone: String,
    val phase: String,
    val startedAt: Long,
    val elapsedMs: Long,
    val lastResumeAt: Long? = null,
    val suspendedAt: Long? = null,
    val expiresAt: Long? = null,
    val updatedAt: Long,
    val fragments: List<PortableTimeFragment> = emptyList(),
    val startCfi: String? = null,
    val lastCfi: String? = null,
    val startFraction: Double? = null,
    val lastFraction: Double? = null,
    val startChapterIndex: Int? = null,
    val lastChapterIndex: Int? = null,
)

@Serializable
data class PortableReadingCompletion(
    val id: String,
    val completedAt: Long,
    val createdAt: Long,
)

@Serializable
data class PortableLocalCompletions(
    val book: PortableBookRef,
    val version: Int,
    val completions: List<PortableReadingCompletion> = emptyList(),
)

@Serializable
data class PortableLocalReadingEntry(
    val capture: PortableReadingCapture,
    val finished: Boolean,
)

@Serializable
data class PortableReadingFixtures(
    val schemaVersion: Int,
    val book: PortableBookRef,
    val position: PortablePositionLocator,
    val highlight: PortableHighlightLocator,
    val invalidFractions: List<Double> = emptyList(),
    val unsupportedLocator: PortableUnsupportedLocator,
    val unavailablePosition: PortablePositionLocator? = null,
    val txtNormalizedText: String,
    val txtPublication: PortableTxtPublication,
    val untimedLocalReadingCapture: PortableReadingCapture,
    val localTimedCaptureGroup: PortableTimedCaptureGroup,
    val presetBindings: List<PortablePresetBinding> = emptyList(),
    val manualTimerSnapshots: List<PortableManualTimerSnapshot> = emptyList(),
    val localReadingCompletions: PortableLocalCompletions,
    val localReadingEntry: PortableLocalReadingEntry,
)
