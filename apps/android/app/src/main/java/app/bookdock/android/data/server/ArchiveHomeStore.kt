package app.bookdock.android.data.server

import app.bookdock.android.model.ArchiveBookStat
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveSummary
import app.bookdock.android.model.ServerAccount
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

// Only remote home fields belong here. Local reading is always recomputed from the vault.
internal data class ArchiveHome(
    val day: LocalDate,
    val summary: ArchiveSummary,
    val yearFinished: Int,
    val daily: List<ArchiveDailyPoint>,
    val books: List<ArchiveBookStat>,
)

internal class ArchiveHomeStore(private val directory: File) {
    private fun file(account: ServerAccount) = File(directory, account.scopeKey + ".json")

    @Synchronized
    fun clear(account: ServerAccount) {
        file(account).delete()
    }

    @Synchronized
    fun load(account: ServerAccount, today: LocalDate): ArchiveHome? = runCatching {
        val source = file(account)
        if (!source.isFile) return null
        val data = JSONObject(source.readText())
        if (data.getInt("version") != 1 || data.getString("scope") != account.scopeKey) return null
        val saved = LocalDate.parse(data.getString("date"))
        val daily = data.getJSONArray("daily")
        val books = data.getJSONArray("books")
        val points = List(daily.length()) {
            val item = daily.getJSONObject(it)
            ArchiveDailyPoint(LocalDate.parse(item.getString("date")).toString(), item.getInt("seconds"))
        }
        val monday = today.with(java.time.DayOfWeek.MONDAY).toString()
        ArchiveHome(
            day = saved,
            summary = ArchiveSummary(
                totalSeconds = data.getInt("total"),
                totalWordsRead = data.getInt("words"),
                todaySeconds = if (today == saved) data.getInt("today") else 0,
                weekSeconds = if (today == saved) data.getInt("week") else points.filter { it.date >= monday }.sumOf { it.durationSeconds },
                totalReadingDays = data.optInt("totalReadingDays", 0),
                currentStreak = if (today == saved) data.optInt("currentStreak", 0) else 0,
                longestStreak = data.optInt("longestStreak", 0),
                booksRead = data.optInt("booksRead", 0),
                finishedBooks = data.optInt("finishedBooks", 0),
                scopeFinishedBooks = if (today == saved) data.optInt("scopeFinishedBooks", 0) else 0,
                scopeSeconds = if (today == saved) data.optInt("scopeSeconds", 0) else 0,
                scopeLongestStreak = if (today == saved) data.optInt("scopeLongestStreak", 0) else 0,
                scopeWordsRead = if (today == saved && data.has("scopeWordsRead") && !data.isNull("scopeWordsRead")) data.optInt("scopeWordsRead") else null,
                scopeWordsPartial = today == saved && data.optBoolean("scopeWordsPartial", false),
            ),
            yearFinished = if (saved.year == today.year) data.getInt("finished") else 0,
            daily = points,
            books = List(books.length()) {
                val b = books.getJSONObject(it)
                fun optional(key: String) = if (b.isNull(key)) null else b.getString(key)
                ArchiveBookStat(
                    bookId = b.getString("id"), title = b.getString("title"), author = b.getString("author"),
                    durationSeconds = b.getInt("seconds"), highlights = b.getInt("highlights"), ideas = b.getInt("ideas"),
                    bookmarks = b.getInt("bookmarks"), reviews = b.getInt("reviews"), firstRecordAt = b.getLong("first"),
                    lastActivityAt = b.getLong("last"), readStatus = optional("status"), format = optional("format"),
                    coverKey = optional("coverKey"), coverUrl = optional("coverUrl"), coverPaletteId = optional("palette"),
                    imported = b.getBoolean("imported"),
                    referenceDurationSeconds = b.optInt("refSeconds", 0),
                )
            },
        )
    }.getOrNull()

    @Synchronized
    fun save(account: ServerAccount, home: ArchiveHome) {
        require(home.books.none { it.isDevice })
        val target = file(account)
        val temp = File(directory, target.name + ".tmp")
        try {
            directory.mkdirs()
            val data = JSONObject().put("version", 1).put("scope", account.scopeKey).put("date", home.day.toString())
                .put("today", home.summary.todaySeconds).put("week", home.summary.weekSeconds)
                .put("total", home.summary.totalSeconds).put("words", home.summary.totalWordsRead)
                .put("totalReadingDays", home.summary.totalReadingDays)
                .put("currentStreak", home.summary.currentStreak)
                .put("longestStreak", home.summary.longestStreak)
                .put("booksRead", home.summary.booksRead)
                .put("finishedBooks", home.summary.finishedBooks)
                .put("scopeFinishedBooks", home.summary.scopeFinishedBooks)
                .put("scopeSeconds", home.summary.scopeSeconds)
                .put("scopeLongestStreak", home.summary.scopeLongestStreak)
                .put("scopeWordsRead", home.summary.scopeWordsRead ?: JSONObject.NULL)
                .put("scopeWordsPartial", home.summary.scopeWordsPartial)
                .put("finished", home.yearFinished)
                .put("daily", JSONArray(home.daily.map {
                    JSONObject().put("date", it.date).put("seconds", it.durationSeconds)
                }))
                .put("books", JSONArray(home.books.map {
                    JSONObject().put("id", it.bookId).put("title", it.title).put("author", it.author)
                        .put("seconds", it.durationSeconds).put("highlights", it.highlights).put("ideas", it.ideas)
                        .put("bookmarks", it.bookmarks).put("reviews", it.reviews).put("first", it.firstRecordAt)
                        .put("last", it.lastActivityAt).put("status", it.readStatus).put("format", it.format)
                        .put("coverKey", it.coverKey).put("coverUrl", it.coverUrl).put("palette", it.coverPaletteId)
                        .put("imported", it.imported)
                        .put("refSeconds", it.referenceDurationSeconds)
                }))
            temp.writeText(data.toString())
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.io.IOException) {
            // Eviction or a full cache must not invalidate an otherwise successful network read.
        } finally {
            temp.delete()
        }
    }
}
