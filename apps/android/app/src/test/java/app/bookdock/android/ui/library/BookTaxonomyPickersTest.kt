package app.bookdock.android.ui.library

import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookTaxonomyPickersTest {

    private fun category(
        path: List<String>,
        id: String = path.joinToString("/"),
        parentId: String? = if (path.size == 2) path[0] else null,
    ) = ServerCategory(
        id = id,
        name = path.last(),
        path = path,
        parentId = parentId,
    )

    private fun tag(name: String) = ServerTag(name = name)

    @Test
    fun parseCustomCategoryPath_acceptsOneAndTwoLevelsAndTrims() {
        assertEquals(listOf("文学"), parseCustomCategoryPath(" 文学 "))
        assertEquals(listOf("文学", "小说"), parseCustomCategoryPath("文学/小说"))
        assertEquals(listOf("文学", "小说"), parseCustomCategoryPath("  文学 / 小说  "))
        assertEquals(listOf("文学"), parseCustomCategoryPath("文学 / "))
    }

    @Test
    fun parseCustomCategoryPath_rejectsBlankTooDeepAndTooLong() {
        assertNull(parseCustomCategoryPath(""))
        assertNull(parseCustomCategoryPath("   /   "))
        assertNull(parseCustomCategoryPath("一级 / 二级 / 三级"))
        assertNull(parseCustomCategoryPath("a".repeat(101)))
        assertNull(parseCustomCategoryPath("文学 / ${"b".repeat(101)}"))

        assertFalse(isInvalidCustomCategoryPath(""))
        assertFalse(isInvalidCustomCategoryPath("文学 / 小说"))
        assertTrue(isInvalidCustomCategoryPath("一级 / 二级 / 三级"))
        assertTrue(isInvalidCustomCategoryPath("a".repeat(101)))
    }

    @Test
    fun validateCategoryName_enforcesLengthAndNonBlank() {
        assertNull(validateCategoryName(""))
        assertNull(validateCategoryName("   "))
        assertNull(validateCategoryName("x".repeat(101)))
        assertEquals("科幻", validateCategoryName("  科幻  "))
        assertEquals("x".repeat(100), validateCategoryName("x".repeat(100)))
    }

    @Test
    fun isCategoryPathExactMatch_matchesFullPathOnly() {
        val cats = listOf(category(listOf("文学")), category(listOf("文学", "小说")))
        assertTrue(isCategoryPathExactMatch(cats, listOf("文学")))
        assertTrue(isCategoryPathExactMatch(cats, listOf("文学", "小说")))
        assertFalse(isCategoryPathExactMatch(cats, listOf("文学", "散文")))
    }

    @Test
    fun orderCategoryTree_groupsChildrenImmediatelyUnderParent() {
        val input = listOf(
            category(listOf("文学")),
            category(listOf("历史")),
            category(listOf("文学", "小说")),
            category(listOf("历史", "中国史")),
            category(listOf("文学", "散文")),
        )
        val ordered = orderCategoryTree(input).map { it.path }
        assertEquals(
            listOf(
                listOf("文学"),
                listOf("文学", "小说"),
                listOf("文学", "散文"),
                listOf("历史"),
                listOf("历史", "中国史"),
            ),
            ordered,
        )
    }

    @Test
    fun filterDraftCategories_matchesNameAndJoinedPathCaseInsensitive() {
        val cats = listOf(
            category(listOf("Fiction")),
            category(listOf("Fiction", "Sci-Fi")),
            category(listOf("History")),
        )
        assertEquals(cats, filterDraftCategories(cats, "  "))
        assertEquals(
            listOf(listOf("Fiction"), listOf("Fiction", "Sci-Fi")),
            filterDraftCategories(cats, "fiction").map { it.path },
        )
        assertEquals(
            listOf(listOf("Fiction", "Sci-Fi")),
            filterDraftCategories(cats, "fiction / sci").map { it.path },
        )
        assertTrue(filterDraftCategories(cats, "poetry").isEmpty())
    }

    @Test
    fun splitDraftTags_supportsAllSeparatorsAndDropsEmpties() {
        assertEquals(
            listOf("科幻", "经典", "必读", "长篇", "雨果奖", "重读"),
            splitDraftTags(" 科幻, 经典，必读、长篇;雨果奖； 重读 , , "),
        )
        assertTrue(splitDraftTags(" , ， 、 ; ； ").isEmpty())
    }

    @Test
    fun mergeDraftTags_deduplicatesAndSkipsOversized() {
        val parts = listOf("科幻", "经典", "a".repeat(101), "经典")
        assertTrue(hasOversizedTag(parts))
        assertEquals(
            listOf("经典", "科幻"),
            mergeDraftTags(listOf("经典"), parts),
        )
    }

    @Test
    fun buildAvailableDraftTags_placesSelectedFirstAndDeduplicates() {
        val selected = listOf("重读", "隐藏标签")
        val available = listOf(tag("经典"), tag("重读"), tag("科幻"))
        assertEquals(
            listOf("重读", "隐藏标签", "经典", "科幻"),
            buildAvailableDraftTags(selected, available),
        )
    }
}
