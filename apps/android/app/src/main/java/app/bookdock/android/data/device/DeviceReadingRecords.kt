package app.bookdock.android.data.device

import app.bookdock.android.model.DeletedReaderMark
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import java.util.UUID

/**
 * Pure annotation mutation logic shared by device records and server snapshot projections.
 * Mirrors iOS `ReaderDeviceRecords.putMark` and `DeviceReadingRecords.apply`.
 */
object AnnotationMutations {
    const val UNDO_WINDOW_MS = 60_000L

    fun putMark(marks: List<ReaderMark>, incoming: ReaderMark, nowMs: Long = System.currentTimeMillis()): List<ReaderMark> {
        val createdAt = incoming.createdAt ?: nowMs
        val updatedAt = incoming.updatedAt ?: createdAt
        val normalized = incoming.copy(createdAt = createdAt, updatedAt = updatedAt)
        val filtered = marks.filterNot { existing ->
            existing.id == normalized.id || (
                normalized.type != ReaderMarkType.NOTE &&
                    existing.type == normalized.type &&
                    existing.cfiRange == normalized.cfiRange &&
                    existing.revisionId == normalized.revisionId
                )
        }
        return listOf(normalized) + filtered
    }

    fun hasConflict(marks: List<ReaderMark>, candidate: ReaderMark): Boolean = marks.any { existing ->
        existing.id == candidate.id || (
            candidate.type != ReaderMarkType.NOTE &&
                existing.type == candidate.type &&
                existing.cfiRange == candidate.cfiRange &&
                existing.revisionId == candidate.revisionId
            )
    }
}

class DeviceReadingRecords(
    private val vault: DeviceVaultDatabase,
    private val bookId: String,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    fun loadMarks(): List<ReaderMark> = vault.listMarks(bookId)

    private fun validateImages(mark: ReaderMark, marks: List<ReaderMark>) {
        val images = mark.images ?: return
        require(mark.type == ReaderMarkType.NOTE && (images.isNotEmpty() || !mark.note.isNullOrBlank()))
        val ids = images.map { it.id }.toSet()
        require(ids.size == images.size && images.size <= 20)
        require(marks.none { other -> other.id != mark.id && other.images.orEmpty().any { it.id in ids } })
        for (image in images) {
            require(image.url == null && image.size in 1..5242880L)
            val file = java.io.File(vault.imageDirectory(bookId), UUID.fromString(image.id).toString())
            require(file.isFile && file.length() == image.size)
        }
    }

    fun create(mark: ReaderMark): List<ReaderMark> = vault.mutateMarks(bookId) {
        val now = nowMs()
        val current = vault.listMarks(bookId)
        validateImages(mark, current)
        val updated = AnnotationMutations.putMark(current, mark, now)
        vault.writeMarks(bookId, updated)
        updated
    }

    fun edit(mark: ReaderMark): List<ReaderMark> = vault.mutateMarks(bookId) {
        val now = nowMs()
        val current = vault.listMarks(bookId).toMutableList()
        val index = current.indexOfFirst { it.id == mark.id }
        check(index >= 0) { "Annotation is no longer available" }
        val existing = current[index]
        validateImages(mark, current)
        current[index] = mark.copy(
            images = mark.images ?: existing.images,
            createdAt = existing.createdAt,
            updatedAt = now,
        )
        vault.writeMarks(bookId, current)
        current
    }

    fun deleteWithUndo(markId: String, receiptId: String = UUID.randomUUID().toString()): List<ReaderMark> = vault.mutateMarks(bookId) {
        val now = nowMs()
        val current = vault.listMarks(bookId)
        val target = current.firstOrNull { it.id == markId }
            ?: throw IllegalStateException("Mark not found: $markId")
        val remaining = current.filterNot { it.id == markId }
        val deleted = vault.readDeletedMarks(bookId, now).toMutableMap()
        deleted[receiptId] = DeletedReaderMark(
            mark = target,
            expiresAtMs = now + AnnotationMutations.UNDO_WINDOW_MS,
        )
        vault.writeMarks(bookId, remaining)
        vault.writeDeletedMarks(bookId, deleted)
        pruneExpiredImages(remaining, deleted, now)
        remaining
    }

    fun batchDeleteWithUndo(markIds: Collection<String>, receiptId: String = UUID.randomUUID().toString()): List<ReaderMark> = vault.mutateMarks(bookId) {
        val ids = markIds.toSet()
        val now = nowMs()
        val current = vault.listMarks(bookId)
        val targets = current.filter { it.id in ids }
        if (targets.isEmpty() || targets.size != ids.size) {
            throw IllegalStateException("Some marks are no longer available")
        }
        val deleted = vault.readDeletedMarks(bookId, now).toMutableMap()
        val expiresAt = now + AnnotationMutations.UNDO_WINDOW_MS
        for (mark in targets) {
            deleted[UUID.randomUUID().toString()] = DeletedReaderMark(
                mark = mark,
                expiresAtMs = expiresAt,
                batchReceiptId = receiptId,
            )
        }
        val remaining = current.filterNot { it.id in ids }
        vault.writeMarks(bookId, remaining)
        vault.writeDeletedMarks(bookId, deleted)
        pruneExpiredImages(remaining, deleted, now)
        remaining
    }

    fun undoDelete(receiptId: String): List<ReaderMark> = vault.mutateMarks(bookId) {
        val now = nowMs()
        val deleted = vault.readDeletedMarks(bookId, now).toMutableMap()
        val entries = deleted.filter { (key, entry) -> key == receiptId || entry.batchReceiptId == receiptId }
        if (entries.isEmpty()) {
            throw IllegalStateException("Undo receipt expired or unavailable")
        }
        var current = vault.listMarks(bookId)
        for ((key, entry) in entries) {
            if (AnnotationMutations.hasConflict(current, entry.mark)) {
                throw IllegalStateException("Annotation conflicts with an existing mark")
            }
            current = AnnotationMutations.putMark(current, entry.mark, now)
            deleted.remove(key)
        }
        vault.writeMarks(bookId, current)
        vault.writeDeletedMarks(bookId, deleted)
        pruneExpiredImages(current, deleted, now)
        current
    }

    private fun pruneExpiredImages(
        current: List<ReaderMark>,
        activeDeleted: Map<String, DeletedReaderMark>,
        now: Long,
    ) {
        val dir = vault.imageDirectory(bookId)
        if (!dir.isDirectory) return
        val keep = buildSet {
            current.forEach { mark -> mark.images?.forEach { add(it.id) } }
            activeDeleted.values.forEach { entry -> entry.mark.images?.forEach { add(it.id) } }
        }
        val cutoff = now - AnnotationMutations.UNDO_WINDOW_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in keep && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}
