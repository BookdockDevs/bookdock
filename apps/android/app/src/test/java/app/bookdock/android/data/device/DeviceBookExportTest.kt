package app.bookdock.android.data.device

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DeviceBookExportTest {
    @Test
    fun spineFollowsItemReferencesAndDecodesRelativePaths() = runBlocking {
        val file = File.createTempFile("export", ".epub")
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                fun entry(name: String, data: String = "") {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(data.toByteArray())
                }
                entry("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OPS/package.opf"/></rootfiles></container>""")
                entry("OPS/package.opf", """<package xmlns="http://www.idpf.org/2007/opf">
                    <manifest><item id="a" href="10.xhtml"/><item id="b" href="../parts/2%20a.xhtml"/>
                    <item id="n" href="nav.xhtml" media-type="application/xhtml+xml"/>
                    <item id="image" href="cover.svg" media-type="image/svg+xml"/></manifest>
                    <spine><itemref idref="n" linear="no"/><itemref idref="b"/>
                    <itemref idref="image"/><itemref idref="a"/></spine></package>""")
                entry("OPS/cover.svg")
                entry("OPS/10.xhtml")
                entry("OPS/nav.xhtml")
                entry("parts/2 a.xhtml")
            }
            ZipFile(file).use {
                assertEquals(listOf("parts/2 a.xhtml", "OPS/10.xhtml"), publicationSpine(it).second)
            }
        } finally {
            file.delete()
        }
    }
}
