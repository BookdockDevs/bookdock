package app.bookdock.android.widget

import android.content.Context

enum class ReadingGoalFocusOption(val raw: String) {
    AUTO("auto"),
    DAILY("daily"),
    WEEKLY("weekly"),
    YEARLY("yearly");

    companion object {
        fun fromRaw(raw: String?): ReadingGoalFocusOption =
            entries.firstOrNull { it.raw == raw } ?: AUTO
    }
}

enum class ReadingStatsScopeOption(val raw: String) {
    WEEK("week"),
    MONTH("month"),
    YEAR("year"),
    ALL_TIME("all");

    companion object {
        fun fromRaw(raw: String?): ReadingStatsScopeOption =
            entries.firstOrNull { it.raw == raw } ?: WEEK
    }
}

object WidgetPreferences {
    private const val PREFS_NAME = "bookdock_widgets"
    private const val KEY_GOAL_FOCUS_PREFIX = "goal_focus_"
    private const val KEY_STATS_SCOPE_PREFIX = "stats_scope_"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun goalFocus(context: Context, appWidgetId: Int): ReadingGoalFocusOption =
        ReadingGoalFocusOption.fromRaw(prefs(context).getString("$KEY_GOAL_FOCUS_PREFIX$appWidgetId", null))

    fun setGoalFocus(context: Context, appWidgetId: Int, option: ReadingGoalFocusOption) {
        prefs(context).edit().putString("$KEY_GOAL_FOCUS_PREFIX$appWidgetId", option.raw).apply()
    }

    fun statsScope(context: Context, appWidgetId: Int): ReadingStatsScopeOption =
        ReadingStatsScopeOption.fromRaw(prefs(context).getString("$KEY_STATS_SCOPE_PREFIX$appWidgetId", null))

    fun setStatsScope(context: Context, appWidgetId: Int, option: ReadingStatsScopeOption) {
        prefs(context).edit().putString("$KEY_STATS_SCOPE_PREFIX$appWidgetId", option.raw).apply()
    }

    fun clearWidget(context: Context, appWidgetId: Int) {
        prefs(context).edit()
            .remove("$KEY_GOAL_FOCUS_PREFIX$appWidgetId")
            .remove("$KEY_STATS_SCOPE_PREFIX$appWidgetId")
            .apply()
    }
}
