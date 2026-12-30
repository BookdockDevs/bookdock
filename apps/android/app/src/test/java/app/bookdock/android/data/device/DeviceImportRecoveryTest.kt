package app.bookdock.android.data.device

import java.io.File
import java.nio.file.Files

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceImportRecoveryTest {
    @Test
    fun `trash policy survives reload and is not invented for old records`() {
        val book = app.bookdock.android.model.DeviceBook(
            id = "book", title = "Book", fileName = "book.epub", format = "epub",
            deletedAtMs = 100L, trashExpiresAtMs = 604800100L, removeReadingData = true,
        )
        val payload = DeviceVaultDatabase.encodeBook(book)
        val restored = requireNotNull(DeviceVaultDatabase.decodeBook(payload.toString()))
        assertEquals(book.trashExpiresAtMs, restored.trashExpiresAtMs)
        assertTrue(restored.removeReadingData)
        payload.remove("trashExpiresAtMs")
        payload.remove("removeReadingData")
        val legacy = requireNotNull(DeviceVaultDatabase.decodeBook(payload.toString()))
        assertNull(legacy.trashExpiresAtMs)
        assertFalse(legacy.removeReadingData)
    }

    @Test
    fun `trash retention snapshots only supported finite periods without integer overflow`() {
        val deleted = 1_800_000_000_000L
        assertEquals(deleted + 604_800_000L, trashExpiry(deleted, 7))
        assertEquals(deleted + 2_592_000_000L, trashExpiry(deleted, 30))
        assertNull(trashExpiry(deleted, 0))
        assertNull(trashExpiry(deleted, -1))
    }

    @Test
    fun `import and persisted metadata preserve optional nulls and existing values`() {
        val metadata = JSONObject(
            """{"title":null,"authors":[null,"Author"],"subjects":["History",null," "],"description":"Description","publisher":" ",
                "published":"2020","series":"Series","seriesIndex":"2.5","isbn":null}""",
        )
        val imported = decodeDeviceBookMetadata(metadata)
        assertNull(imported.title)
        assertNull(imported.publisher)
        assertNull(imported.isbn)
        assertNull(imported.language)
        assertEquals(listOf("Author"), imported.authors)
        assertEquals(listOf("History"), imported.subjects)
        assertEquals("Description", imported.description)
        assertEquals("2020", imported.published)
        assertEquals("Series", imported.series)
        assertEquals(2.5, imported.seriesIndex)

        val stored = JSONObject().put("id", "book").put("title", "Book").put("fileMetadata", metadata)
        assertEquals(imported, DeviceVaultDatabase.decodeBook(stored.toString())?.fileMetadata)
    }

    @Test
    fun `orphan cleanup protects both another in-flight import and a pending vault row`() {
        val root = Files.createTempDirectory("bookdock-import-stages").toFile()
        try {
            val active = File(root, ".import-active").apply { mkdir() }
            val pending = File(root, ".import-pending").apply { mkdir() }
            val orphan = File(root, ".import-orphan").apply { mkdir() }
            val published = File(root, "published").apply { mkdir() }
            removeOrphanedImportStages(root, setOf("active")) { it == "pending" }
            assertTrue(active.isDirectory)
            assertTrue(pending.isDirectory)
            assertFalse(orphan.exists())
            assertTrue(published.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `failed move preserves staging so a later recovery can publish it`() {
        val root = Files.createTempDirectory("bookdock-import-recovery").toFile()
        try {
            val stage = File(root, ".import-book").apply { mkdir() }
            File(stage, "book.epub").writeText("staged bytes")
            val parent = File(root, "vault").apply { writeText("blocks directory creation") }
            val destination = File(parent, "book")

            assertEquals(ImportFileRecovery.RETRY, recoverImportFiles(stage, destination))
            assertTrue(stage.isDirectory)
            assertTrue(parent.delete())
            assertTrue(parent.mkdir())
            assertEquals(ImportFileRecovery.READY, recoverImportFiles(stage, destination))
            assertEquals("staged bytes", File(destination, "book.epub").readText())
            assertEquals(ImportFileRecovery.READY, recoverImportFiles(stage, destination))
            assertEquals(ImportFileRecovery.MISSING, recoverImportFiles(stage, File(parent, "missing")))
        } finally {
            root.deleteRecursively()
        }
    }
}
