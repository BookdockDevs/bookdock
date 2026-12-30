package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveNotesTest {
    @Test
    fun archiveBookRecordsPageParsesAnnotationsReviewsAndPageInfo() {
        val data = JSONObject()
            .put(
                "annotations",
                JSONArray().apply {
                    put(
                        JSONObject()
                            .put("id", "h1")
                            .put("type", "highlight")
                            .put("cfiRange", "epubcfi(/6/2!4/2,/1:0,/1:5)")
                            .put("text", "划线原文")
                            .put("chapter", "第一章")
                            .put("color", "yellow")
                            .put("style", "highlight")
                            .put("revisionId", "rev-1")
                            .put("locationAvailable", false)
                            .put("createdAt", 1000)
                            .put("updatedAt", 1000),
                    )
                    put(
                        JSONObject()
                            .put("id", "n1")
                            .put("type", "note")
                            .put("cfiRange", "epubcfi(/6/4!4/2,/1:0,/1:5)")
                            .put("text", "原文")
                            .put("note", "我的想法")
                            .put("createdAt", 2000)
                            .put("updatedAt", 2100),
                    )
                },
            )
            .put(
                "reviews",
                JSONArray().apply {
                    put(
                        JSONObject()
                            .put("id", "r1")
                            .put("title", "值得一读")
                            .put("body", "非常好的书")
                            .put("rating", 4.5)
                            .put("own", true)
                            .put("createdAt", 3000)
                            .put("updatedAt", 3000),
                    )
                    put(
                        JSONObject()
                            .put("id", "r2")
                            .put("body", "无标题书评")
                            .put("own", true)
                            .put("canDelete", true)
                            .put("createdAt", 3100)
                            .put("updatedAt", 3100),
                    )
                },
            )
            .put(
                "page",
                JSONObject()
                    .put("page", 1)
                    .put("pageSize", 2)
                    .put("total", 10)
                    .put("hasMore", true),
            )

        val parsed = ArchiveBookRecordsPage.fromJson(data)
        assertEquals(2, parsed.marks.size)
        assertEquals(ReaderMarkType.HIGHLIGHT, parsed.marks[0].type)
        assertEquals(false, parsed.marks[0].locationAvailable)
        assertNull(parsed.marks[0].navigation("rev-1")) // locationAvailable=false blocks jump
        assertEquals("我的想法", parsed.marks[1].note)
        assertEquals("epubcfi(/6/4!4/2,/1:0,/1:5)", parsed.marks[1].navigation("any-rev")) // revisionId null allows navigation

        assertEquals(2, parsed.reviews.size)
        assertEquals(4.5, parsed.reviews[0].rating ?: 0.0, 0.001)
        assertTrue(parsed.reviews[0].canDelete) // falls back to own when omitted
        assertNull(parsed.reviews[1].rating)
        assertEquals(10, parsed.total)
        assertTrue(parsed.hasMore)
    }

    @Test
    fun bookArchiveTargetWorksWithoutLibraryItem() {
        val stat = ArchiveBookStat(bookId = "b-99", title = "已下架的书", author = "作者", durationSeconds = 60, isDevice = false)
        val target = BookArchiveTarget.fromStat(stat)
        assertEquals("server:b-99", target.stableId)
        assertEquals("已下架的书", target.title)
        assertFalse(target.isDevice)

        val dev = BookArchiveTarget(bookId = "d1", isDevice = true, title = "本机书")
        assertEquals("device:d1", dev.stableId)
    }

    @Test
    fun standaloneExporterProducesMarkdownTextCsvAndJson() {
        val row = JSONObject()
            .put("id", "x")
            .put("chapter", "第一章")
            .put("createdAt", 1000)
            .put("updatedAt", 1000)
            .put("text", "引用 \"原文\"")
            .put("note", "想法备注")
            .put("color", "yellow")
            .put("style", "highlight")
        val payload = JSONObject()
            .put("version", 1)
            .put(
                "books",
                JSONArray().put(
                    JSONObject()
                        .put("title", "测试书")
                        .put("highlights", JSONArray().put(row))
                        .put("ideas", JSONArray().put(row))
                        .put("bookmarks", JSONArray()),
                ),
            )

        val md = formatStandaloneNotesExport(payload, "markdown", false)
        assertTrue(md.startsWith("# 测试书"))
        assertTrue(md.contains("## 划线"))
        assertTrue(md.contains("> 引用 \"原文\""))
        assertTrue(md.contains("想法备注"))

        val txt = formatStandaloneNotesExport(payload, "text", false)
        assertFalse(txt.startsWith("#"))
        assertTrue(txt.contains("测试书"))

        val csv = formatStandaloneNotesExport(payload, "csv", true)
        assertTrue(csv.lines().first().startsWith("type,"))
        assertTrue(csv.contains("\"\"原文\"\""))

        val json = formatStandaloneNotesExport(payload, "json", false)
        assertNotNull(JSONObject(json).optJSONArray("books"))
    }
}
