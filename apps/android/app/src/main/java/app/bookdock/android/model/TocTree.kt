package app.bookdock.android.model

data class TocRow(
    val index: Int,
    val chapter: ReaderChapter,
    val isParent: Boolean,
    val descendantCount: Int,
)

data class TocMetrics(
    val parentIndices: Set<Int>,
    val descendantCounts: Map<Int, Int>,
)

object TocTree {
    fun computeMetrics(chapters: List<ReaderChapter>): TocMetrics {
        val parents = mutableSetOf<Int>()
        val descendants = mutableMapOf<Int, Int>()
        val stack = ArrayDeque<Int>() // stack of ancestor indices

        for (i in chapters.indices) {
            val depth = chapters[i].depth
            while (stack.isNotEmpty() && chapters[stack.last()].depth >= depth) {
                stack.removeLast()
            }
            if (stack.isNotEmpty()) {
                val immediateParent = stack.last()
                parents.add(immediateParent)
                for (ancestor in stack) {
                    descendants[ancestor] = (descendants[ancestor] ?: 0) + 1
                }
            }
            stack.addLast(i)
        }
        return TocMetrics(parentIndices = parents, descendantCounts = descendants)
    }

    /**
     * Mirrors iOS ReaderContentsSheet currentChapterIndex:
     * 1. Exact href match first (prevents duplicate-title collisions).
     * 2. Fallback to chapter title ONLY if the title is unique across the TOC.
     */
    fun findCurrentChapterIndex(
        chapters: List<ReaderChapter>,
        currentChapterHref: String?,
        currentChapterTitle: String?,
    ): Int? {
        if (!currentChapterHref.isNullOrEmpty()) {
            val byHref = chapters.indexOfFirst { it.href == currentChapterHref }
            if (byHref >= 0) return byHref
        }
        if (!currentChapterTitle.isNullOrEmpty()) {
            val matches = chapters.indices.filter { chapters[it].title == currentChapterTitle }
            if (matches.size == 1) return matches.first()
        }
        return null
    }

    /**
     * Returns all ancestor indices of [targetIndex] that must be expanded to reveal it.
     */
    fun ancestorsOf(chapters: List<ReaderChapter>, targetIndex: Int): Set<Int> {
        if (targetIndex !in chapters.indices) return emptySet()
        val result = mutableSetOf<Int>()
        var minDepth = chapters[targetIndex].depth
        for (i in (targetIndex - 1) downTo 0) {
            val d = chapters[i].depth
            if (d < minDepth) {
                result.add(i)
                minDepth = d
                if (d == 0) break
            }
        }
        return result
    }

    /**
     * Computes initial collapsed set on first open: collapse all parents, then expand ancestors
     * of the current chapter (or the first parent if no current chapter is resolved).
     */
    fun initialCollapsedSet(
        chapters: List<ReaderChapter>,
        metrics: TocMetrics,
        currentIndex: Int?,
    ): Set<Int> {
        val collapsed = metrics.parentIndices.toMutableSet()
        if (currentIndex != null) {
            collapsed.removeAll(ancestorsOf(chapters, currentIndex))
        } else {
            metrics.parentIndices.minOrNull()?.let { collapsed.remove(it) }
        }
        return collapsed
    }

    /**
     * Returns visible rows respecting collapsed branches and optional hierarchy-preserving reverse order.
     */
    fun visibleRows(
        chapters: List<ReaderChapter>,
        metrics: TocMetrics,
        collapsedChapters: Set<Int>,
        reversedOrder: Boolean,
    ): List<TocRow> {
        val visible = mutableListOf<TocRow>()
        var hiddenBelowDepth: Int? = null

        for (i in chapters.indices) {
            val chapter = chapters[i]
            val hiddenDepth = hiddenBelowDepth
            if (hiddenDepth != null) {
                if (chapter.depth > hiddenDepth) continue
                hiddenBelowDepth = null
            }
            val isParent = i in metrics.parentIndices
            visible.add(
                TocRow(
                    index = i,
                    chapter = chapter,
                    isParent = isParent,
                    descendantCount = metrics.descendantCounts[i] ?: 0,
                )
            )
            if (isParent && i in collapsedChapters) {
                hiddenBelowDepth = chapter.depth
            }
        }
        return if (reversedOrder) reversePreservingHierarchy(visible) else visible
    }

    /**
     * Mirrors iOS reversePreservingHierarchy: keeps each parent above its descendants while
     * reversing sibling groups at every level.
     */
    fun reversePreservingHierarchy(rows: List<TocRow>): List<TocRow> {
        if (rows.size <= 1) return rows
        val groups = mutableListOf<List<TocRow>>()
        var i = 0
        while (i < rows.size) {
            val root = rows[i]
            val baseDepth = root.chapter.depth
            var end = i + 1
            while (end < rows.size && rows[end].chapter.depth > baseDepth) {
                end++
            }
            val children = if (end > i + 1) {
                reversePreservingHierarchy(rows.subList(i + 1, end))
            } else {
                emptyList()
            }
            val group = ArrayList<TocRow>(1 + children.size)
            group.add(root)
            group.addAll(children)
            groups.add(group)
            i = end
        }
        groups.reverse()
        return groups.flatten()
    }
}
