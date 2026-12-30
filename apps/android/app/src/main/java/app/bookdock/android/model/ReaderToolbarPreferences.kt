package app.bookdock.android.model

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reader top-right actions matching iOS `ReaderTopRightAction` raw values.
 * Android UI currently exposes the supported subset while preserving all raw values in storage.
 */
enum class ReaderTopRightAction(val rawValue: String) {
    BOOKMARK("bookmark"),
    SPEECH("speech"),
    AUTO_READING("autoReading"),
    TIMER("timer"),
    ;

    val isSupportedOnAndroid: Boolean get() = true

    companion object {
        val defaultOrder: List<ReaderTopRightAction> = listOf(BOOKMARK, SPEECH, AUTO_READING, TIMER)

        fun fromRaw(raw: String): ReaderTopRightAction? =
            entries.firstOrNull { it.rawValue == raw }
    }
}

/**
 * Optional reader bottom bar tabs matching iOS `ReaderOptionalBottomTab` raw values.
 * Android UI currently exposes `notes` and `data` while preserving `ai` in storage.
 */
enum class ReaderOptionalBottomTab(val rawValue: String) {
    NOTES("notes"),
    DATA("data"),
    AI("ai"),
    ;

    val isSupportedOnAndroid: Boolean get() = this != AI

    companion object {
        val displayOrder: List<ReaderOptionalBottomTab> = listOf(NOTES, DATA, AI)

        fun fromRaw(raw: String): ReaderOptionalBottomTab? =
            entries.firstOrNull { it.rawValue == raw }
    }
}

/**
 * Reader selection toolbar actions matching iOS `ReaderSelectionAction` raw values.
 * Android UI currently exposes the 6 supported actions while preserving all 10 raw values in storage.
 */
enum class ReaderSelectionAction(val rawValue: String) {
    HIGHLIGHT("highlight"),
    NOTE("note"),
    COPY("copy"),
    DICTIONARY("dictionary"),
    TRANSLATE("translate"),
    SEARCH("search"),
    AI("ai"),
    SPEAK("speak"),
    SHARE("share"),
    REPLACE("replace"),
    ;

    val isSupportedOnAndroid: Boolean
        get() = this == HIGHLIGHT || this == NOTE || this == COPY || this == DICTIONARY || this == TRANSLATE || this == SEARCH || this == SPEAK || this == SHARE || this == REPLACE

    companion object {
        val defaultOrder: List<ReaderSelectionAction> = listOf(
            HIGHLIGHT, NOTE, COPY, DICTIONARY, TRANSLATE, SEARCH, AI, SPEAK, SHARE, REPLACE,
        )

        fun fromRaw(raw: String): ReaderSelectionAction? =
            entries.firstOrNull { it.rawValue == raw }
    }
}

data class ReaderChromePreferences(
    val topRightOrder: List<ReaderTopRightAction> = ReaderTopRightAction.defaultOrder,
    val hiddenBottomTabs: Set<ReaderOptionalBottomTab> = emptySet(),
    val showTimerPill: Boolean = true,
) {
    fun normalized(): ReaderChromePreferences {
        val seen = LinkedHashSet<ReaderTopRightAction>()
        (topRightOrder + ReaderTopRightAction.defaultOrder).forEach { seen.add(it) }
        return copy(topRightOrder = seen.toList())
    }

    val isToolbarDefault: Boolean
        get() {
            val n = normalized()
            return n.topRightOrder == ReaderTopRightAction.defaultOrder &&
                n.hiddenBottomTabs.isEmpty() &&
                n.showTimerPill
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("topRightOrder", JSONArray(normalized().topRightOrder.map { it.rawValue }))
        put("hiddenBottomTabs", JSONArray(hiddenBottomTabs.map { it.rawValue }))
        put("showTimerPill", showTimerPill)
    }

    companion object {
        fun fromJson(obj: JSONObject, fallbackShowTimerPill: Boolean = true): ReaderChromePreferences {
            val order = obj.optJSONArray("topRightOrder")?.let { arr ->
                List(arr.length()) { ReaderTopRightAction.fromRaw(arr.optString(it)) }.filterNotNull()
            } ?: ReaderTopRightAction.defaultOrder
            val hidden = obj.optJSONArray("hiddenBottomTabs")?.let { arr ->
                (0 until arr.length()).mapNotNull { ReaderOptionalBottomTab.fromRaw(arr.optString(it)) }.toSet()
            } ?: emptySet()
            val showPill = if (obj.has("showTimerPill")) obj.optBoolean("showTimerPill", fallbackShowTimerPill) else fallbackShowTimerPill
            return ReaderChromePreferences(order, hidden, showPill).normalized()
        }
    }
}

data class ReaderSelectionToolbarPreferences(
    val order: List<ReaderSelectionAction> = ReaderSelectionAction.defaultOrder,
    val hidden: Set<ReaderSelectionAction> = emptySet(),
) {
    fun normalized(): ReaderSelectionToolbarPreferences {
        val seen = LinkedHashSet<ReaderSelectionAction>()
        (order + ReaderSelectionAction.defaultOrder).forEach { seen.add(it) }
        val resolvedOrder = seen.toList()
        val resolvedHidden = if (hidden.size >= resolvedOrder.size) emptySet() else hidden
        return ReaderSelectionToolbarPreferences(resolvedOrder, resolvedHidden)
    }

    val isDefault: Boolean
        get() {
            val n = normalized()
            return n.order == ReaderSelectionAction.defaultOrder && n.hidden.isEmpty()
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("order", JSONArray(normalized().order.map { it.rawValue }))
        put("hidden", JSONArray(hidden.map { it.rawValue }))
    }

    companion object {
        fun fromJson(obj: JSONObject): ReaderSelectionToolbarPreferences {
            val order = obj.optJSONArray("order")?.let { arr ->
                List(arr.length()) { ReaderSelectionAction.fromRaw(arr.optString(it)) }.filterNotNull()
            } ?: ReaderSelectionAction.defaultOrder
            val hidden = obj.optJSONArray("hidden")?.let { arr ->
                (0 until arr.length()).mapNotNull { ReaderSelectionAction.fromRaw(arr.optString(it)) }.toSet()
            } ?: emptySet()
            return ReaderSelectionToolbarPreferences(order, hidden).normalized()
        }
    }
}
