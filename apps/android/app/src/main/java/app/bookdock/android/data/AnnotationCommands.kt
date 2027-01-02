package app.bookdock.android.data

import app.bookdock.android.data.device.DeviceReadingRecords
import app.bookdock.android.data.device.DeviceVaultDatabase
import app.bookdock.android.data.server.RemoteReadingStore
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReadingContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AnnotationCommands(
    private val content: ReadingContent,
    private val deviceVault: DeviceVaultDatabase,
    private val remoteStore: RemoteReadingStore,
) {
    val isSupported: Boolean get() = content !is ReadingContent.BundledSample

    fun loadMarks(): List<ReaderMark> = when (content) {
        is ReadingContent.Device -> DeviceReadingRecords(deviceVault, content.bookId).loadMarks()
        is ReadingContent.Server -> remoteStore.snapshotMarks(content.account, content.bookId, content.revisionId)
        ReadingContent.BundledSample -> emptyList()
    }

    suspend fun saveMark(mark: ReaderMark, creating: Boolean): Unit = withContext(Dispatchers.IO) {
        when (content) {
            is ReadingContent.Device -> {
                val records = DeviceReadingRecords(deviceVault, content.bookId)
                if (creating) records.create(mark) else records.edit(mark)
            }
            is ReadingContent.Server -> {
                if (creating) {
                    remoteStore.enqueueAnnotationCreate(content.account, content.bookId, content.revisionId, mark)
                } else {
                    remoteStore.enqueueAnnotationEdit(content.account, content.bookId, content.revisionId, mark)
                }
            }
            ReadingContent.BundledSample -> error("Sample book annotations are unsupported")
        }
    }

    suspend fun delete(markId: String): Unit = withContext(Dispatchers.IO) {
        deleteWithUndo(markId)
    }

    suspend fun deleteWithUndo(markId: String): String? = withContext(Dispatchers.IO) {
        when (content) {
            is ReadingContent.Device -> {
                val receiptId = java.util.UUID.randomUUID().toString()
                DeviceReadingRecords(deviceVault, content.bookId).deleteWithUndo(markId, receiptId)
                receiptId
            }
            is ReadingContent.Server -> {
                remoteStore.deleteAnnotation(content.account, content.bookId, content.revisionId, markId)
            }
            ReadingContent.BundledSample -> error("Sample book annotations are unsupported")
        }
    }

    suspend fun undoDelete(receiptId: String): Unit = withContext(Dispatchers.IO) {
        when (content) {
            is ReadingContent.Device -> DeviceReadingRecords(deviceVault, content.bookId).undoDelete(receiptId)
            is ReadingContent.Server -> {
                remoteStore.undoAnnotationDeletion(content.account, content.bookId, content.revisionId, receiptId)
            }
            ReadingContent.BundledSample -> Unit
        }
    }

    suspend fun deleteBatch(markIds: Set<String>): Unit = withContext(Dispatchers.IO) {
        when (content) {
            is ReadingContent.Device -> DeviceReadingRecords(deviceVault, content.bookId).batchDeleteWithUndo(markIds)
            is ReadingContent.Server -> remoteStore.deleteAnnotations(content.account, content.bookId, content.revisionId, markIds)
            ReadingContent.BundledSample -> error("Sample book annotations are unsupported")
        }
    }
}
