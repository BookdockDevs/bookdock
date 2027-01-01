package app.bookdock.android.widget

import android.content.Context
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val WIDGET_REVISION_KEY = longPreferencesKey("widget_revision")

object WidgetSyncManager {
    suspend fun publish(
        context: Context,
        snapshot: WidgetSnapshot,
        coverBytes: ByteArray? = null,
        coverFileName: String? = null,
    ) {
        val diff = withContext(Dispatchers.IO) {
            val previous = WidgetSnapshotStore.load(context)
            val prevBook = previous?.recentBook
            val nextBook = snapshot.recentBook
            val sameBook = prevBook != null && nextBook != null &&
                prevBook.source == nextBook.source &&
                prevBook.bookId == nextBook.bookId &&
                prevBook.ownerKey == nextBook.ownerKey &&
                prevBook.coverFileName == coverFileName &&
                WidgetSnapshotStore.coverFile(context, coverFileName)?.exists() == true

            var resolvedCoverName: String? = null
            var ambient: WidgetColorRGBA? = nextBook?.ambientColor

            if (sameBook) {
                resolvedCoverName = prevBook?.coverFileName
                ambient = prevBook?.ambientColor ?: ambient
            } else if (coverBytes != null && !coverFileName.isNullOrBlank()) {
                val prepared = WidgetGraphics.prepareCoverThumbnail(coverBytes)
                if (prepared != null) {
                    val (thumbBytes, dominant) = prepared
                    if (WidgetSnapshotStore.saveCoverBytes(context, coverFileName, thumbBytes)) {
                        resolvedCoverName = coverFileName
                    }
                    ambient = dominant ?: ambient
                }
            } else if (!coverFileName.isNullOrBlank()) {
                val existingFile = WidgetSnapshotStore.coverFile(context, coverFileName)
                if (existingFile != null && existingFile.exists()) {
                    resolvedCoverName = coverFileName
                }
            }

            val updatedBook = nextBook?.copy(
                coverFileName = resolvedCoverName,
                ambientColor = ambient,
            )
            val finalSnapshot = snapshot.copy(recentBook = updatedBook)
            val keeping = setOfNotNull(resolvedCoverName)
            WidgetSnapshotStore.pruneUnusedCovers(context, keeping)
            val saved = WidgetSnapshotStore.save(context, finalSnapshot)
            if (!saved) {
                null
            } else {
                WidgetUpdateScope(
                    continueReading = previous == null ||
                        previous.dayKey != finalSnapshot.dayKey ||
                        previous.recentBook != finalSnapshot.recentBook ||
                        previous.goals.todaySeconds != finalSnapshot.goals.todaySeconds ||
                        previous.goals.goals.dailyMinutes != finalSnapshot.goals.goals.dailyMinutes,
                    goals = previous == null ||
                        previous.dayKey != finalSnapshot.dayKey ||
                        previous.weekKey != finalSnapshot.weekKey ||
                        previous.yearKey != finalSnapshot.yearKey ||
                        previous.goals != finalSnapshot.goals,
                    stats = previous == null ||
                        previous.dayKey != finalSnapshot.dayKey ||
                        previous.weekKey != finalSnapshot.weekKey ||
                        previous.monthKey != finalSnapshot.monthKey ||
                        previous.yearKey != finalSnapshot.yearKey ||
                        previous.weekStats != finalSnapshot.weekStats ||
                        previous.monthStats != finalSnapshot.monthStats ||
                        previous.yearStats != finalSnapshot.yearStats ||
                        previous.allTimeStats != finalSnapshot.allTimeStats ||
                        previous.recentDaily != finalSnapshot.recentDaily,
                )
            }
        }
        if (diff != null) {
            val rev = System.currentTimeMillis()
            if (diff.continueReading) {
                refreshWidgets(context, ContinueReadingWidget(), ContinueReadingWidget::class.java, rev)
            }
            if (diff.goals) {
                refreshWidgets(context, ReadingGoalsWidget(), ReadingGoalsWidget::class.java, rev)
            }
            if (diff.stats) {
                refreshWidgets(context, ReadingStatsWidget(), ReadingStatsWidget::class.java, rev)
            }
        }
    }

    private data class WidgetUpdateScope(
        val continueReading: Boolean,
        val goals: Boolean,
        val stats: Boolean,
    )

    suspend fun clearAndUpdate(context: Context) {
        withContext(Dispatchers.IO) {
            WidgetSnapshotStore.clear(context)
        }
        updateAllWidgets(context)
    }

    suspend fun updateAllWidgets(context: Context) {
        val rev = System.currentTimeMillis()
        refreshWidgets(context, ContinueReadingWidget(), ContinueReadingWidget::class.java, rev)
        refreshWidgets(context, ReadingGoalsWidget(), ReadingGoalsWidget::class.java, rev)
        refreshWidgets(context, ReadingStatsWidget(), ReadingStatsWidget::class.java, rev)
    }

    private suspend fun refreshWidgets(
        context: Context,
        widget: GlanceAppWidget,
        cls: Class<out GlanceAppWidget>,
        revision: Long,
    ) {
        runCatching {
            val manager = GlanceAppWidgetManager(context)
            val ids = manager.getGlanceIds(cls)
            ids.forEach { glanceId ->
                updateAppWidgetState(context, glanceId) { prefs ->
                    prefs[WIDGET_REVISION_KEY] = revision
                }
                widget.update(context, glanceId)
            }
        }
    }
}
