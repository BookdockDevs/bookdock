package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject

data class FontPreference(
    val displayName: String? = null,
    val enabled: Boolean? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (displayName != null) put("displayName", displayName)
        if (enabled != null) put("enabled", enabled)
    }

    companion object {
        fun fromJson(obj: JSONObject?): FontPreference? {
            if (obj == null) return null
            val displayName = if (obj.has("displayName") && !obj.isNull("displayName")) {
                obj.optString("displayName").takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val enabled = if (obj.has("enabled") && !obj.isNull("enabled")) {
                obj.optBoolean("enabled")
            } else {
                null
            }
            return FontPreference(displayName = displayName, enabled = enabled)
        }
    }
}

data class BuiltinReadingFont(
    val id: String,
    val name: String,
    val url: String,
    val mime: String,
    val approximatelyMB: Int,
) {
    companion object {
        fun listFromJson(raw: String): List<BuiltinReadingFont> = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val name = obj.optString("name").takeIf { it.isNotBlank() } ?: id
                    val url = obj.optString("url").takeIf { it.startsWith("https://") } ?: continue
                    val mime = obj.optString("mime").takeIf { it.isNotBlank() } ?: "font/ttf"
                    val approx = obj.optInt("approximatelyMB", 1).coerceAtLeast(1)
                    add(BuiltinReadingFont(id = id, name = name, url = url, mime = mime, approximatelyMB = approx))
                }
            }
        }.getOrDefault(emptyList())
    }
}

data class ReaderFontOption(
    val id: String,
    val name: String,
    val isServer: Boolean,
    val isDevice: Boolean = false,
    val isInstance: Boolean = false,
    val canDelete: Boolean = false,
    val preference: FontPreference? = null,
    val builtin: BuiltinReadingFont? = null,
    val isDownloaded: Boolean = false,
) {
    fun displayName(localAlias: String? = null): String {
        if (preference?.displayName != null) return preference.displayName
        if (!localAlias.isNullOrBlank()) return localAlias
        return name
    }

    fun isHidden(localHidden: Boolean = false): Boolean {
        if (id == SYSTEM_FONT_ID) return false
        if (preference?.enabled != null) return !preference.enabled
        return localHidden
    }

    companion object {
        const val SYSTEM_FONT_ID = "sans-serif"

        fun resolvedId(id: String): String = when (id) {
            "system", "serif-en", "sans-en", "literata" -> SYSTEM_FONT_ID
            else -> id
        }
    }
}

/**
 * Ordering helpers matching iOS `ReaderTheme.orderedFontIDs` (`ReaderTheme.swift`).
 */
object ReaderFontOrdering {
    fun orderedFontIds(available: List<String>, preference: List<String>): List<String> {
        val unique = available.distinct()
        val remaining = unique.toMutableSet()
        val result = mutableListOf<String>()
        for (id in preference) {
            if (remaining.remove(id)) result.add(id)
        }
        for (id in unique) {
            if (remaining.remove(id)) result.add(id)
        }
        return result
    }

    fun orderedFontIds(available: List<String>, local: List<String>, synced: List<String>): List<String> {
        val visible = available.toSet()
        val filteredSynced = synced.filter { it in visible }
        val syncedSet = filteredSynced.toSet()
        val syncedIter = filteredSynced.iterator()
        val merged = local.map { id ->
            if (id in syncedSet && syncedIter.hasNext()) syncedIter.next() else id
        }
        val remaining = buildList {
            while (syncedIter.hasNext()) add(syncedIter.next())
        }
        return orderedFontIds(available, merged + remaining)
    }

    fun mergeSavedOrder(previousOrder: List<String>, visibleReorderedIds: List<String>): List<String> {
        val visibleSet = visibleReorderedIds.toSet()
        val iter = visibleReorderedIds.iterator()
        val updated = previousOrder.map { id ->
            if (id in visibleSet && iter.hasNext()) iter.next() else id
        }
        val tail = buildList {
            while (iter.hasNext()) add(iter.next())
        }
        return updated + tail
    }

    /**
     * Exact port of iOS `ReaderTheme.replaceFontInOrder`:
     * removes any duplicate [accountId] and replaces [localId] in place.
     */
    fun replaceFontInOrder(order: List<String>, localId: String, accountId: String): List<String> {
        if (localId !in order) return order
        val next = order.filterNot { it == accountId }.toMutableList()
        val index = next.indexOf(localId)
        if (index >= 0) next[index] = accountId
        return next
    }

    /**
     * Single source of truth for resolving a user-visible font name across
     * `ReaderFontSubpage`, `AppearanceDetailGrid`, and `ReaderShareSheet`.
     */
    fun resolveDisplayName(
        rawId: String,
        systemLabel: String,
        fallbackLabel: String,
        themeSource: ReaderThemeSource?,
        localAlias: (id: String, isServer: Boolean) -> String? = { _, _ -> null },
        builtinCatalogName: (id: String) -> String? = { null },
    ): String {
        val resolved = ReaderFontOption.resolvedId(rawId)
        val mapped = themeSource?.fontAliases?.get(resolved) ?: resolved
        if (mapped == ReaderFontOption.SYSTEM_FONT_ID) return systemLabel
        val isServer = mapped in themeSource?.availableFonts.orEmpty() &&
            !mapped.startsWith("device-") &&
            builtinCatalogName(mapped) == null
        val accountPrefName = themeSource?.fontPreferences?.get(mapped)?.displayName
        val alias = localAlias(mapped, isServer)
        val catalogName = themeSource?.availableFontNames?.get(mapped) ?: builtinCatalogName(mapped)
        return accountPrefName?.takeIf { it.isNotBlank() }
            ?: alias?.takeIf { it.isNotBlank() }
            ?: catalogName?.takeIf { it.isNotBlank() }
            ?: fallbackLabel
    }
}
