package app.bookdock.android.data.device

import app.bookdock.android.model.ReaderResourceKey
import app.bookdock.android.model.ReaderThemeResourceScope
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePackageProtocolTest {

    @Test
    fun chunkLimitsEnforceAllowlistAndRejectTraversal() {
        val validAsset = "device-" + "a".repeat(64)
        assertEquals(ThemePackageProtocol.MAX_ASSET_BYTES, ThemePackageProtocol.allowedChunkLimit(validAsset, isExport = false, isLegado = false))
        assertNull(ThemePackageProtocol.allowedChunkLimit(validAsset, isExport = true, isLegado = false))
        assertEquals(ThemePackageProtocol.MAX_ASSET_BYTES, ThemePackageProtocol.allowedChunkLimit("hash-12", isExport = false, isLegado = false))
        assertEquals(ThemePackageProtocol.MAX_PACKAGE_BYTES, ThemePackageProtocol.allowedChunkLimit("package.zip", isExport = true, isLegado = false))
        assertNull(ThemePackageProtocol.allowedChunkLimit("package.zip", isExport = false, isLegado = false))
        assertNull(ThemePackageProtocol.allowedChunkLimit("../evil", isExport = false, isLegado = false))
        assertNull(ThemePackageProtocol.allowedChunkLimit("device-UPPER" + "a".repeat(59), isExport = false, isLegado = false))
        assertTrue(ThemePackageProtocol.isValidDeviceAssetName(validAsset))
        assertFalse(ThemePackageProtocol.isValidDeviceAssetName("device-short"))
        assertNotNull(ThemePackageProtocol.allowedChunkLimit("bookshelf.json", isExport = false, isLegado = true))
    }

    @Test
    fun exportFilenameMatchesScopeCombination() {
        assertEquals("bookdock-device-themes.zip", ThemePackageProtocol.exportFilename(null))
        assertEquals(
            "bookdock-device-themes.zip",
            ThemePackageProtocol.exportFilename(setOf(ReaderResourceKey("css", "c1", ReaderThemeResourceScope.DEVICE))),
        )
        assertEquals(
            "bookdock-account-themes.zip",
            ThemePackageProtocol.exportFilename(setOf(ReaderResourceKey("css", "c1", ReaderThemeResourceScope.ACCOUNT))),
        )
        assertEquals(
            "bookdock-mixed-themes.zip",
            ThemePackageProtocol.exportFilename(
                setOf(
                    ReaderResourceKey("css", "c1", ReaderThemeResourceScope.DEVICE),
                    ReaderResourceKey("palettes", "p1", ReaderThemeResourceScope.ACCOUNT),
                ),
            ),
        )
    }

    @Test
    fun sha256HexMatchesKnownVector() {
        val file = File.createTempFile("sha-", ".bin")
        try {
            file.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ThemePackageProtocol.sha256Hex(file))
        } finally {
            file.delete()
        }
    }
}
