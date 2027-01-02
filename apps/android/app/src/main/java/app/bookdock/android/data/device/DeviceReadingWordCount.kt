package app.bookdock.android.data.device

import app.bookdock.android.model.BookdockJson
import app.bookdock.android.model.ChapterProgressSource
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.ReadingSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Device-local book word counts and reading pace, mirroring iOS `DeviceReadingStatistics.swift`:
 * - EPUB counts live in an `epub-word-count-v1.json` sidecar inside the active edition directory;
 *   a missing count is backfilled once with a headless word-count-only shell pass and cached.
 * - TXT counts sum the per-chapter values recorded in `txt.json` at import time.
 * - Reading pace follows iOS `wordsPerMinute(for:revision:wordCount:)`: sessions from other
 *   revisions or without coverage are ignored, words are the count scaled by covered fraction.
 */
object DeviceReadingWordCount {
    private const val SIDECAR_NAME = "epub-word-count-v1.json"
    // Serializes the headless backfill so repeated reader mounts reuse one pass.
    private val backfillMutex = Mutex()

    @Serializable
    private data class TxtFactsFile(
        val chapters: List<TxtFactsChapter> = emptyList(),
    )

    @Serializable
    private data class TxtFactsChapter(
        val id: String? = null,
        val title: String = "",
        val level: Int = 1,
        val startOffset: Long? = null,
        val endOffset: Long? = null,
        val wordCount: Int? = null,
    )

    fun readLocalChapterProgress(book: DeviceBook, vault: DeviceVaultDatabase): List<ChapterProgressSource> {
        if (book.format.equals("epub", ignoreCase = true)) return emptyList()
        return try {
            val facts = File(vault.activePublicationDirectory(book), "txt.json")
            if (!facts.isFile) return emptyList()
            val parsed = BookdockJson.decodeFromString<TxtFactsFile>(facts.readText())
            parsed.chapters.mapIndexed { index, ch ->
                ChapterProgressSource(
                    id = ch.id?.takeIf { it.isNotBlank() } ?: "ch-$index",
                    title = ch.title,
                    level = ch.level,
                    startOffset = ch.startOffset,
                    endOffset = ch.endOffset,
                    wordCount = ch.wordCount,
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun contentWordCount(book: DeviceBook, vault: DeviceVaultDatabase): Int? {
        return try {
            val directory = vault.activePublicationDirectory(book)
            if (book.format.equals("epub", ignoreCase = true)) {
                val sidecar = File(directory, SIDECAR_NAME)
                if (!sidecar.isFile) return null
                // iOS writes a bare JSON integer; accept both shapes so edition directories
                // copied across platforms still resolve.
                val text = sidecar.readText().trim()
                val count = if (text.startsWith("{")) {
                    JSONObject(text).optInt("wordCount", -1)
                } else {
                    text.toIntOrNull() ?: -1
                }
                count.takeIf { it >= 0 }
            } else {
                val facts = File(directory, "txt.json")
                if (!facts.isFile) {
                    null
                } else {
                    val chapters = JSONObject(facts.readText()).optJSONArray("chapters") ?: JSONArray()
                    var total = 0
                    for (i in 0 until chapters.length()) {
                        val chapter = chapters.optJSONObject(i) ?: continue
                        if (!chapter.isNull("wordCount")) total += chapter.optInt("wordCount")
                    }
                    total.takeIf { it > 0 }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun ensureEpubWordCount(
        book: DeviceBook,
        vault: DeviceVaultDatabase,
        importer: DeviceBookImporter,
    ): Int? {
        if (!book.format.equals("epub", ignoreCase = true)) return null
        contentWordCount(book, vault)?.let { return it }
        return backfillMutex.withLock {
            // A concurrent load may have finished the pass while this caller waited.
            contentWordCount(book, vault)?.let { return it }
            try {
                val count = importer.computeEpubWordCount(vault.epubFile(book)) ?: return@withLock null
                File(vault.activePublicationDirectory(book), SIDECAR_NAME).writeText(count.toString())
                count
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }

    fun wordsPerMinute(sessions: List<ReadingSession>, revisionId: String?, wordCount: Int?): Double? {
        if (wordCount == null || wordCount <= 0) return null
        var totalWords = 0.0
        var totalSeconds = 0
        for (session in sessions) {
            if (session.durationSeconds <= 0 || session.revisionId != revisionId) continue
            val length = progressDelta(session) ?: continue
            val words = wordCount * length
            if (words <= 0) continue
            totalWords += words
            totalSeconds += session.durationSeconds
        }
        if (totalWords <= 0 || totalSeconds <= 0) return null
        return totalWords / totalSeconds * 60.0
    }

    private fun progressDelta(session: ReadingSession): Double? {
        val coverage = if (session.coverage.isNotEmpty()) {
            session.coverage
        } else {
            listOfNotNull(
                session.startFraction?.let { start -> session.endFraction?.let { end -> start to end } },
            )
        }
        if (coverage.isEmpty()) return null
        var length = 0.0
        for ((start, end) in coverage) {
            if (start < 0 || end > 1 || start >= end) continue
            length += end - start
        }
        return if (length > 0) length.coerceAtMost(1.0) else null
    }
}
