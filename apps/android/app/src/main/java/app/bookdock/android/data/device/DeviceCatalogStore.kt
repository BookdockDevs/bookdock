package app.bookdock.android.data.device

import android.content.Context
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

data class DeviceCatalogMembership(
    val shelfId: String? = null,
    val categoryPath: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
)

data class DeviceShelfRecord(
    val id: String,
    val name: String,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

data class DeviceValueState(
    val kind: DirectoryKind,
    val value: String,
    val pinned: Boolean = false,
    val hidden: Boolean = false,
    val sortOrder: Int = 0,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

data class DeviceCatalogSnapshot(
    val version: Int = 0,
    val shelves: List<DeviceShelfRecord> = emptyList(),
    val valueStates: List<DeviceValueState> = emptyList(),
    val membership: Map<String, DeviceCatalogMembership> = emptyMap(),
)

data class DeviceCatalogProjection(
    val shelves: List<ServerShelf> = emptyList(),
    val categories: List<ServerCategory> = emptyList(),
    val tags: List<ServerTag> = emptyList(),
    val shelfCounts: Map<String, Int> = emptyMap(),
)

/**
 * Device-local catalog organization store mirroring iOS `DeviceCatalogStore.swift`.
 * Persists device shelves (`device:<uuid>`), category/tag states (pin/hide/order),
 * and per-book memberships atomically under the app's private files directory.
 */
class DeviceCatalogStore internal constructor(private val file: File) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "device_catalog.json"))
    private val lock = Any()

    fun load(): DeviceCatalogSnapshot = synchronized(lock) {
        if (Files.notExists(file.toPath())) return DeviceCatalogSnapshot()
        return run {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val version = root.getInt("version")
            val shelvesArr = root.getJSONArray("shelves")
            val shelves = buildList {
                for (i in 0 until shelvesArr.length()) {
                    val obj = shelvesArr.getJSONObject(i)
                    val id = obj.optString("id")
                    require(isDeviceShelfId(id))
                    add(
                        DeviceShelfRecord(
                            id = id,
                            name = obj.getString("name"),
                            pinned = obj.getBoolean("pinned"),
                            hidden = obj.getBoolean("hidden"),
                            sortOrder = obj.getInt("sortOrder"),
                            createdAtMs = obj.getLong("createdAt"),
                            updatedAtMs = obj.getLong("updatedAt"),
                        ),
                    )
                }
            }
            val statesArr = root.getJSONArray("valueStates")
            val states = buildList {
                for (i in 0 until statesArr.length()) {
                    val obj = statesArr.getJSONObject(i)
                    val kind = requireNotNull(DirectoryKind.fromId(obj.getString("kind")))
                    val value = obj.optString("value")
                    require(value.isNotBlank())
                    add(
                        DeviceValueState(
                            kind = kind,
                            value = value,
                            pinned = obj.getBoolean("pinned"),
                            hidden = obj.getBoolean("hidden"),
                            sortOrder = obj.getInt("sortOrder"),
                            createdAtMs = obj.getLong("createdAt"),
                            updatedAtMs = obj.getLong("updatedAt"),
                        ),
                    )
                }
            }
            val memObj = root.getJSONObject("membership")
            val membership = buildMap {
                val keys = memObj.keys()
                while (keys.hasNext()) {
                    val bookId = keys.next()
                    val m = memObj.getJSONObject(bookId)
                    val shelfId = if (m.get("shelfId") == JSONObject.NULL) null else m.get("shelfId") as String
                    fun values(key: String): List<String> {
                        val array = m.getJSONArray(key)
                        return List(array.length()) { (array.get(it) as String).also { text -> require(text.isNotBlank()) } }
                    }
                    val catPath = values("categoryPath")
                    require(catPath.size <= 2)
                    val tags = values("tags")
                    put(bookId, DeviceCatalogMembership(shelfId = shelfId, categoryPath = catPath, tags = tags))
                }
            }
            DeviceCatalogSnapshot(version = version, shelves = shelves, valueStates = states, membership = membership)
        }
    }

    private fun save(snapshot: DeviceCatalogSnapshot) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val root = JSONObject().apply {
            put("version", snapshot.version)
            put(
                "shelves",
                JSONArray().apply {
                    for (s in snapshot.shelves) {
                        put(
                            JSONObject()
                                .put("id", s.id)
                                .put("name", s.name)
                                .put("pinned", s.pinned)
                                .put("hidden", s.hidden)
                                .put("sortOrder", s.sortOrder)
                                .put("createdAt", s.createdAtMs)
                                .put("updatedAt", s.updatedAtMs),
                        )
                    }
                },
            )
            put(
                "valueStates",
                JSONArray().apply {
                    for (v in snapshot.valueStates) {
                        put(
                            JSONObject()
                                .put("kind", v.kind.id)
                                .put("value", v.value)
                                .put("pinned", v.pinned)
                                .put("hidden", v.hidden)
                                .put("sortOrder", v.sortOrder)
                                .put("createdAt", v.createdAtMs)
                                .put("updatedAt", v.updatedAtMs),
                        )
                    }
                },
            )
            put(
                "membership",
                JSONObject().apply {
                    for ((bookId, m) in snapshot.membership) {
                        put(
                            bookId,
                            JSONObject()
                                .put("shelfId", m.shelfId ?: JSONObject.NULL)
                                .put("categoryPath", JSONArray(m.categoryPath))
                                .put("tags", JSONArray(m.tags)),
                        )
                    }
                },
            )
        }
        try {
            file.parentFile?.mkdirs()
            tmp.writeText(root.toString(), Charsets.UTF_8)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    fun setMembership(bookId: String, value: DeviceCatalogMembership, accountShelves: Set<String>) = synchronized(lock) {
        val snap = load()
        val shelf = value.shelfId
        require(shelf == null || shelf == snap.membership[bookId]?.shelfId ||
            shelf in accountShelves || snap.shelves.any { it.id == shelf }) { "Unknown shelf" }
        val clean = value.copy(categoryPath = value.categoryPath.map(String::trim), tags = value.tags.map(String::trim).distinct())
        require(clean.categoryPath.size <= 2 && (clean.categoryPath + clean.tags).all {
            it.length in 1..100 && CATEGORY_SEP !in it
        }) { "Invalid category or tag" }
        save(snap.copy(version = snap.version + 1, membership = snap.membership + (bookId to clean)))
    }

    fun createShelf(name: String): DeviceShelfRecord = synchronized(lock) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Shelf name cannot be empty" }
        val snap = load()
        require(snap.shelves.none { it.name.equals(trimmed, ignoreCase = true) }) { "Shelf name already exists" }
        val now = System.currentTimeMillis()
        val nextOrder = (snap.shelves.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val record = DeviceShelfRecord(
            id = DEVICE_SHELF_PREFIX + UUID.randomUUID().toString(),
            name = trimmed,
            pinned = false,
            hidden = false,
            sortOrder = nextOrder,
            createdAtMs = now,
            updatedAtMs = now,
        )
        save(snap.copy(version = snap.version + 1, shelves = snap.shelves + record))
        record
    }

    fun updateShelf(id: String, name: String? = null, pinned: Boolean? = null, hidden: Boolean? = null): Unit = synchronized(lock) {
        val snap = load()
        val idx = snap.shelves.indexOfFirst { it.id == id }
        require(idx >= 0) { "Shelf not found" }
        val trimmed = name?.trim()
        if (trimmed != null) {
            require(trimmed.isNotEmpty()) { "Shelf name cannot be empty" }
            require(snap.shelves.none { it.id != id && it.name.equals(trimmed, ignoreCase = true) }) {
                "Shelf name already exists"
            }
        }
        val now = System.currentTimeMillis()
        val nextShelves = snap.shelves.toMutableList()
        val cur = nextShelves[idx]
        nextShelves[idx] = cur.copy(
            name = trimmed ?: cur.name,
            pinned = pinned ?: cur.pinned,
            hidden = hidden ?: cur.hidden,
            updatedAtMs = now,
        )
        save(snap.copy(version = snap.version + 1, shelves = nextShelves))
    }

    fun clearShelf(id: String) = synchronized(lock) {
        val snap = load()
        val membership = snap.membership.mapValues { (_, m) -> if (m.shelfId == id) m.copy(shelfId = null) else m }
        if (membership != snap.membership) save(snap.copy(version = snap.version + 1, membership = membership))
    }

    fun deleteShelf(id: String): Unit = synchronized(lock) {
        val snap = load()
        val nextShelves = snap.shelves.filterNot { it.id == id }
        val nextMem = snap.membership.mapValues { (_, m) ->
            if (m.shelfId == id) m.copy(shelfId = null) else m
        }
        save(snap.copy(version = snap.version + 1, shelves = nextShelves, membership = nextMem))
    }

    fun reorderShelves(ids: List<String>): Unit = synchronized(lock) {
        val snap = load()
        val now = System.currentTimeMillis()
        val orderMap = ids.withIndex().associate { (i, id) -> id to i }
        val nextShelves = snap.shelves.map { s ->
            val ord = orderMap[s.id]
            if (ord != null) s.copy(sortOrder = ord, updatedAtMs = now) else s
        }
        save(snap.copy(version = snap.version + 1, shelves = nextShelves))
    }

    fun updateCategory(
        path: List<String>,
        name: String? = null,
        parentPath: List<String>? = null,
        updateParent: Boolean = false,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
        clear: Boolean = false,
    ): Unit = synchronized(lock) {
        val snap = load()
        val now = System.currentTimeMillis()
        val oldKey = path.joinToString(CATEGORY_SEP)

        if (clear) {
            val nextMem = snap.membership.mapValues { (_, m) ->
                if (m.categoryPath.size >= path.size && m.categoryPath.subList(0, path.size) == path) {
                    m.copy(categoryPath = emptyList())
                } else {
                    m
                }
            }
            val nextStates = snap.valueStates.filterNot {
                it.kind == DirectoryKind.CATEGORY &&
                    (it.value == oldKey || it.value.startsWith(oldKey + CATEGORY_SEP))
            }
            save(snap.copy(version = snap.version + 1, valueStates = nextStates, membership = nextMem))
            return
        }

        val targetName = name?.trim()?.takeIf { it.isNotEmpty() } ?: path.last()
        val targetParent = if (updateParent) parentPath.orEmpty() else path.dropLast(1)
        val newPath = targetParent + targetName
        val newKey = newPath.joinToString(CATEGORY_SEP)

        require(newPath.size <= 2 && newPath.all { it.length in 1..100 && CATEGORY_SEP !in it })
        val nextMem = if (newPath != path) {
            require(snap.membership.values.none { it.categoryPath.take(newPath.size) == newPath }) { "Category already exists" }
            snap.membership.mapValues { (_, m) ->
                if (m.categoryPath.size >= path.size && m.categoryPath.subList(0, path.size) == path) {
                    val moved = newPath + m.categoryPath.drop(path.size)
                    require(moved.size <= 2) { "Category depth exceeds two levels" }
                    m.copy(categoryPath = moved)
                } else {
                    m
                }
            }
        } else {
            snap.membership
        }

        val nextStates = snap.valueStates.map { state ->
            if (state.kind == DirectoryKind.CATEGORY && state.value.startsWith(oldKey + CATEGORY_SEP)) {
                state.copy(value = newKey + state.value.removePrefix(oldKey))
            } else state
        }.toMutableList()
        val existingIdx = nextStates.indexOfFirst { it.kind == DirectoryKind.CATEGORY && it.value == oldKey }
        val existing = if (existingIdx >= 0) nextStates.removeAt(existingIdx) else null
        val updated = DeviceValueState(
            kind = DirectoryKind.CATEGORY,
            value = newKey,
            pinned = pinned ?: existing?.pinned ?: false,
            hidden = hidden ?: existing?.hidden ?: false,
            sortOrder = existing?.sortOrder ?: 0,
            createdAtMs = existing?.createdAtMs ?: now,
            updatedAtMs = now,
        )
        nextStates.removeAll { it.kind == DirectoryKind.CATEGORY && it.value == newKey }
        nextStates.add(updated)
        save(snap.copy(version = snap.version + 1, valueStates = nextStates, membership = nextMem))
    }

    fun updateTag(
        name: String,
        renamedTo: String? = null,
        pinned: Boolean? = null,
        hidden: Boolean? = null,
        clear: Boolean = false,
    ): Unit = synchronized(lock) {
        val snap = load()
        val now = System.currentTimeMillis()
        if (clear) {
            val nextMem = snap.membership.mapValues { (_, m) ->
                m.copy(tags = m.tags.filterNot { it == name })
            }
            val nextStates = snap.valueStates.filterNot { it.kind == DirectoryKind.TAG && it.value == name }
            save(snap.copy(version = snap.version + 1, valueStates = nextStates, membership = nextMem))
            return
        }
        val target = renamedTo?.trim()?.takeIf { it.isNotEmpty() } ?: name
        require(target.length in 1..100 && CATEGORY_SEP !in target)
        val nextMem = if (target != name) {
            require(snap.membership.values.none { target in it.tags }) { "Tag already exists" }
            snap.membership.mapValues { (_, m) ->
                m.copy(tags = m.tags.map { if (it == name) target else it }.distinct())
            }
        } else {
            snap.membership
        }
        val nextStates = snap.valueStates.toMutableList()
        val existingIdx = nextStates.indexOfFirst { it.kind == DirectoryKind.TAG && it.value == name }
        val existing = if (existingIdx >= 0) nextStates.removeAt(existingIdx) else null
        nextStates.removeAll { it.kind == DirectoryKind.TAG && it.value == target }
        nextStates.add(
            DeviceValueState(
                kind = DirectoryKind.TAG,
                value = target,
                pinned = pinned ?: existing?.pinned ?: false,
                hidden = hidden ?: existing?.hidden ?: false,
                sortOrder = existing?.sortOrder ?: 0,
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now,
            ),
        )
        save(snap.copy(version = snap.version + 1, valueStates = nextStates, membership = nextMem))
    }

    fun reorderValues(kind: DirectoryKind, keys: List<String>): Unit = synchronized(lock) {
        val snap = load()
        val now = System.currentTimeMillis()
        val existingByKey = snap.valueStates.filter { it.kind == kind }.associateBy { it.value }
        val untouched = snap.valueStates.filterNot { it.kind == kind }
        val reordered = keys.mapIndexed { idx, key ->
            val cur = existingByKey[key]
            DeviceValueState(
                kind = kind,
                value = key,
                pinned = cur?.pinned ?: false,
                hidden = cur?.hidden ?: false,
                sortOrder = idx,
                createdAtMs = cur?.createdAtMs ?: now,
                updatedAtMs = now,
            )
        }
        val leftover = existingByKey.values.filterNot { it.value in keys }
        save(snap.copy(version = snap.version + 1, valueStates = untouched + reordered + leftover))
    }

    fun removeMembership(bookId: String): Unit = synchronized(lock) {
        val snap = load()
        if (bookId !in snap.membership) return
        save(snap.copy(version = snap.version + 1, membership = snap.membership - bookId))
    }

    companion object {
        const val DEVICE_SHELF_PREFIX = "device:"
        const val CATEGORY_SEP = "\u001f"

        fun isDeviceShelfId(id: String): Boolean = id.startsWith(DEVICE_SHELF_PREFIX)
    }
}
