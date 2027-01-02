package app.bookdock.android.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI

@Serializable
data class ServerShelf(
    val id: String,
    val name: String,
    val bookCount: Int = 0,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    @SerialName("createdAt") val createdAtMs: Long = 0L,
    @SerialName("updatedAt") val updatedAtMs: Long = 0L,
    val visibleCount: Int = bookCount,
)

@Serializable
data class ServerCategory(
    val id: String,
    val path: List<String>,
    val name: String,
    val parentId: String? = null,
    val bookCount: Int = 0,
    val subtreeBookCount: Int = 0,
    val visibleSubtreeCount: Int = subtreeBookCount,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    @SerialName("createdAt") val createdAtMs: Long = 0L,
    @SerialName("updatedAt") val updatedAtMs: Long = 0L,
    val visibleCount: Int = bookCount,
)

@Serializable
data class ServerTag(
    val name: String,
    val bookCount: Int = 0,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    @SerialName("createdAt") val createdAtMs: Long = 0L,
    @SerialName("updatedAt") val updatedAtMs: Long = 0L,
    val visibleCount: Int = bookCount,
)

enum class DirectoryKind(val id: String) {
    SHELF("shelf"),
    CATEGORY("category"),
    TAG("tag"),
    ;

    companion object {
        fun fromId(id: String?): DirectoryKind? = entries.firstOrNull { it.id == id }
    }
}

enum class DirectorySortMode(val id: String) {
    MANUAL("manual"),
    NAME("name"),
    BOOK_COUNT("bookCount"),
    RECENTLY_ADDED("recentlyAdded"),
    RECENTLY_UPDATED("recentlyUpdated"),
    ;

    val defaultDirection: DirectorySortDirection
        get() = when (this) {
            MANUAL, NAME -> DirectorySortDirection.ASC
            BOOK_COUNT, RECENTLY_ADDED, RECENTLY_UPDATED -> DirectorySortDirection.DESC
        }

    companion object {
        fun fromId(id: String?): DirectorySortMode = entries.firstOrNull { it.id == id } ?: MANUAL
    }
}

enum class DirectorySortDirection(val id: String) {
    ASC("asc"),
    DESC("desc"),
    ;

    companion object {
        fun fromId(id: String?): DirectorySortDirection? = entries.firstOrNull { it.id == id }
    }
}

data class DirectorySortPreference(
    val mode: DirectorySortMode = DirectorySortMode.MANUAL,
    val dir: DirectorySortDirection? = null,
) {
    val effectiveDirection: DirectorySortDirection
        get() = dir ?: mode.defaultDirection
}

data class DirectoryOrderGroup(
    val device: Boolean,
    val parent: String?,
    val pinned: Boolean,
    val rows: List<DirectoryRow>,
)

sealed interface DirectoryRow {
    val id: String
    val title: String
    val kind: DirectoryKind
    val pinned: Boolean
    val hidden: Boolean
    val orderKey: String

    data class Shelf(val shelf: ServerShelf) : DirectoryRow {
        override val id: String = "shelf:${shelf.id}"
        override val title: String = shelf.name
        override val kind: DirectoryKind = DirectoryKind.SHELF
        override val pinned: Boolean = shelf.pinned
        override val hidden: Boolean = shelf.hidden
        override val orderKey: String = shelf.id
    }

    data class Category(val category: ServerCategory) : DirectoryRow {
        override val id: String = "category:${category.id}"
        override val title: String = category.path.joinToString(" / ")
        override val kind: DirectoryKind = DirectoryKind.CATEGORY
        override val pinned: Boolean = category.pinned
        override val hidden: Boolean = category.hidden
        override val orderKey: String = category.id
    }

    data class Tag(val tag: ServerTag) : DirectoryRow {
        override val id: String = "tag:${tag.name}"
        override val title: String = tag.name
        override val kind: DirectoryKind = DirectoryKind.TAG
        override val pinned: Boolean = tag.pinned
        override val hidden: Boolean = tag.hidden
        override val orderKey: String = tag.name
    }
}

@Serializable
data class LibraryInvitePreview(
    val libraryId: String,
    val libraryName: String,
    val description: String? = null,
    val workCount: Int = 0,
    val memberCount: Int = 0,
    val relation: String? = null,
) {
    fun library() = ServerLibrary(libraryId, libraryName, "shared", description, "private", relation, workCount)
    val alreadyMember get() = library().isJoined
}

private val INVITE_TOKEN_REGEX = Regex("^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{16}$")

fun extractInviteToken(raw: String, instanceUrl: String? = null): String? {
    fun code(value: String) = value.takeIf { it.length == 16 && it.all { c -> c.code < 128 } }
        ?.uppercase()?.takeIf(INVITE_TOKEN_REGEX::matches)
    fun URI.effectivePort() = if (port >= 0) port else if (scheme.equals("https", true)) 443 else 80
    val input = raw.trim()
    code(input.removePrefix("+"))?.let { return it }
    return runCatching {
        val link = URI(input)
        val base = URI(instanceUrl ?: return null)
        if (link.userInfo != null || link.host == null || !link.host.equals(base.host, true) ||
            !link.scheme.equals(base.scheme, true) || link.effectivePort() != base.effectivePort()
        ) return null
        val parts = link.path.trimEnd('/').split('/')
        if (parts.size < 2 || parts[parts.lastIndex - 1] != "library" || !parts.last().startsWith("+")) return null
        code(parts.last().drop(1))
    }.getOrNull()
}

private fun compareDirectoryStrings(a: String, b: String): Int =
    a.compareTo(b, ignoreCase = true).takeIf { it != 0 } ?: a.compareTo(b)

fun sortDirectoryShelves(
    shelves: List<ServerShelf>,
    pref: DirectorySortPreference,
): List<ServerShelf> {
    val asc = pref.effectiveDirection == DirectorySortDirection.ASC
    return shelves.sortedWith { a, b ->
        val pinCmp = b.pinned.compareTo(a.pinned)
        if (pinCmp != 0) return@sortedWith pinCmp
        val primary = when (pref.mode) {
            DirectorySortMode.MANUAL -> a.sortOrder.compareTo(b.sortOrder)
            DirectorySortMode.NAME -> if (asc) compareDirectoryStrings(a.name, b.name) else compareDirectoryStrings(b.name, a.name)
            DirectorySortMode.BOOK_COUNT -> if (asc) a.bookCount.compareTo(b.bookCount) else b.bookCount.compareTo(a.bookCount)
            DirectorySortMode.RECENTLY_ADDED -> if (asc) a.createdAtMs.compareTo(b.createdAtMs) else b.createdAtMs.compareTo(a.createdAtMs)
            DirectorySortMode.RECENTLY_UPDATED -> if (asc) a.updatedAtMs.compareTo(b.updatedAtMs) else b.updatedAtMs.compareTo(a.updatedAtMs)
        }
        if (primary != 0) primary else compareDirectoryStrings(a.name, b.name)
    }
}

fun sortDirectoryCategories(
    categories: List<ServerCategory>,
    pref: DirectorySortPreference,
): List<ServerCategory> {
    val asc = pref.effectiveDirection == DirectorySortDirection.ASC
    fun compareGroup(a: ServerCategory, b: ServerCategory): Int {
        val pinCmp = b.pinned.compareTo(a.pinned)
        if (pinCmp != 0) return pinCmp
        val primary = when (pref.mode) {
            DirectorySortMode.MANUAL -> a.sortOrder.compareTo(b.sortOrder)
            DirectorySortMode.NAME -> if (asc) compareDirectoryStrings(a.name, b.name) else compareDirectoryStrings(b.name, a.name)
            DirectorySortMode.BOOK_COUNT -> if (asc) a.subtreeBookCount.compareTo(b.subtreeBookCount) else b.subtreeBookCount.compareTo(a.subtreeBookCount)
            DirectorySortMode.RECENTLY_ADDED -> if (asc) a.createdAtMs.compareTo(b.createdAtMs) else b.createdAtMs.compareTo(a.createdAtMs)
            DirectorySortMode.RECENTLY_UPDATED -> if (asc) a.updatedAtMs.compareTo(b.updatedAtMs) else b.updatedAtMs.compareTo(a.updatedAtMs)
        }
        return if (primary != 0) primary else compareDirectoryStrings(a.name, b.name)
    }

    val byParent = categories.groupBy { it.parentId }
    val out = mutableListOf<ServerCategory>()
    val visited = mutableSetOf<String>()
    fun appendChildren(parentId: String?) {
        val children = byParent[parentId].orEmpty().sortedWith(::compareGroup)
        for (child in children) {
            if (!visited.add(child.id)) continue
            out.add(child)
            appendChildren(child.id)
        }
    }
    appendChildren(null)
    // Append any orphaned categories deterministically.
    val remaining = categories.filter { it.id !in visited }.sortedWith(::compareGroup)
    out.addAll(remaining)
    return out
}

fun sortDirectoryTags(
    tags: List<ServerTag>,
    pref: DirectorySortPreference,
): List<ServerTag> {
    val asc = pref.effectiveDirection == DirectorySortDirection.ASC
    return tags.sortedWith { a, b ->
        val pinCmp = b.pinned.compareTo(a.pinned)
        if (pinCmp != 0) return@sortedWith pinCmp
        val primary = when (pref.mode) {
            DirectorySortMode.MANUAL -> a.sortOrder.compareTo(b.sortOrder)
            DirectorySortMode.NAME -> if (asc) compareDirectoryStrings(a.name, b.name) else compareDirectoryStrings(b.name, a.name)
            DirectorySortMode.BOOK_COUNT -> if (asc) a.bookCount.compareTo(b.bookCount) else b.bookCount.compareTo(a.bookCount)
            DirectorySortMode.RECENTLY_ADDED -> if (asc) a.createdAtMs.compareTo(b.createdAtMs) else b.createdAtMs.compareTo(a.createdAtMs)
            DirectorySortMode.RECENTLY_UPDATED -> if (asc) a.updatedAtMs.compareTo(b.updatedAtMs) else b.updatedAtMs.compareTo(a.updatedAtMs)
        }
        if (primary != 0) primary else compareDirectoryStrings(a.name, b.name)
    }
}
