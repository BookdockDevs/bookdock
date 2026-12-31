package app.bookdock.android.data.server

import android.content.SharedPreferences
import org.json.JSONArray

/** Display-only labels. Never deserialize these into an editable configuration. */
internal class SettingsPreview(private val prefs: SharedPreferences, private val scope: String) {
    init {
        if (prefs.getString("scope", null) != scope) prefs.edit().clear().putString("scope", scope).apply()
    }

    fun labels(key: String): List<String>? {
        if (prefs.getString("scope", null) != scope) return null
        val raw = prefs.getString(key, null) ?: return null
        return runCatching {
            val rows = JSONArray(raw)
            List(rows.length()) { rows.getString(it) }
        }.getOrNull()
    }

    fun save(key: String, labels: List<String>?) {
        if (prefs.getString("scope", null) != scope) return
        val raw = labels?.takeIf { it.size <= 200 && it.all { label -> label.length <= 256 } }
            ?.let { JSONArray(it).toString() }
        prefs.edit().putString(key, raw).apply()
    }

    fun clear() {
        if (prefs.getString("scope", null) == scope) prefs.edit().clear().apply()
    }
}
