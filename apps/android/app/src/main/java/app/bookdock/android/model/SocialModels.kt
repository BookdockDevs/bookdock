package app.bookdock.android.model

import org.json.JSONObject

data class ProfilePreferences(
    val isPublic: Boolean = true,
    val showPublicStats: Boolean = true,
    val showPublicShowcase: Boolean = true,
    val showPublicActivity: Boolean = false,
) {
    companion object {
        fun fromJson(obj: JSONObject?): ProfilePreferences {
            if (obj == null) return ProfilePreferences()
            val showStats = if (obj.has("showPublicStats") && !obj.isNull("showPublicStats")) {
                obj.optBoolean("showPublicStats", true)
            } else {
                obj.optBoolean("showStats", true)
            }
            val showShowcase = if (obj.has("showPublicShowcase") && !obj.isNull("showPublicShowcase")) {
                obj.optBoolean("showPublicShowcase", true)
            } else {
                obj.optBoolean("showShowcase", true)
            }
            return ProfilePreferences(
                isPublic = obj.optBoolean("isPublic", true),
                showPublicStats = showStats,
                showPublicShowcase = showShowcase,
                showPublicActivity = obj.optBoolean("showPublicActivity", false),
            )
        }
    }
}

data class ProfileReadingSummary(
    val totalSeconds: Int = 0,
    val totalWordsRead: Int = 0,
    val totalBooks: Int = 0,
    val finishedBooks: Int = 0,
    val totalDays: Int = 0,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
) {
    companion object {
        fun fromJson(obj: JSONObject): ProfileReadingSummary = ProfileReadingSummary(
            totalSeconds = kotlin.math.round(obj.optDouble("totalSeconds", 0.0)).toInt(),
            totalWordsRead = kotlin.math.round(obj.optDouble("totalWordsRead", 0.0)).toInt(),
            totalBooks = obj.optInt("totalBooks", 0),
            finishedBooks = obj.optInt("finishedBooks", 0),
            totalDays = obj.optInt("totalDays", 0),
            currentStreak = obj.optInt("currentStreak", 0),
            longestStreak = obj.optInt("longestStreak", 0),
        )
    }
}

data class ProfileReadingBook(
    val id: String,
    val title: String,
    val author: String? = null,
    val format: String = "epub",
    val coverKey: String? = null,
    val progress: Double = 0.0,
) {
    companion object {
        fun fromJson(obj: JSONObject): ProfileReadingBook = ProfileReadingBook(
            id = obj.getString("id"),
            title = obj.optString("title", ""),
            author = obj.optString("author").takeUnless { obj.isNull("author") || it.isBlank() },
            format = obj.optString("format", "epub"),
            coverKey = obj.optString("coverKey").takeUnless { obj.isNull("coverKey") || it.isBlank() },
            progress = obj.optDouble("progress", 0.0).takeIf { it.isFinite() } ?: 0.0,
        )
    }
}

data class ReaderProfile(
    val author: InteractionAuthor,
    val isOwner: Boolean = false,
    val visibility: String? = null,
    val showStats: Boolean = true,
    val showShowcase: Boolean = true,
    val showPublicActivity: Boolean = false,
    val summary: ProfileReadingSummary? = null,
    val currentlyReading: List<ProfileReadingBook> = emptyList(),
    val reviews: InteractionPage<MyInstanceReview>? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): ReaderProfile {
            val author = InteractionAuthor.fromJson(obj.getJSONObject("author"))
            val summary = obj.optJSONObject("summary")?.let(ProfileReadingSummary::fromJson)
            val reading = obj.optJSONArray("currentlyReading")?.let { arr ->
                List(arr.length()) { ProfileReadingBook.fromJson(arr.getJSONObject(it)) }
            }.orEmpty()
            val reviewsPage = obj.optJSONObject("reviews")?.let { rObj ->
                val entries = rObj.optJSONArray("entries")?.let { arr ->
                    List(arr.length()) { MyInstanceReview.fromJson(arr.getJSONObject(it)) }
                }.orEmpty()
                InteractionPage(
                    entries = entries,
                    page = rObj.optInt("page", 1),
                    hasMore = rObj.optBoolean("hasMore", false),
                )
            }
            return ReaderProfile(
                author = author,
                isOwner = obj.optBoolean("isOwner", false),
                visibility = obj.optString("visibility").takeUnless { obj.isNull("visibility") || it.isBlank() },
                showStats = if (obj.has("showStats") && !obj.isNull("showStats")) obj.optBoolean("showStats", true) else true,
                showShowcase = if (obj.has("showShowcase") && !obj.isNull("showShowcase")) obj.optBoolean("showShowcase", true) else true,
                showPublicActivity = obj.optBoolean("showPublicActivity", false),
                summary = summary,
                currentlyReading = reading,
                reviews = reviewsPage,
            )
        }
    }
}

enum class PersonalActivityFilter(val rawValue: String) {
    ALL("all"),
    IDEA("idea"),
    REVIEW("review"),
}

enum class LibraryActivityFilter(val rawValue: String) {
    ALL("all"),
    IDEA("idea"),
    REVIEW("review"),
    CATALOG("catalog"),
    MANAGEMENT("management"),
    ;

    companion object {
        fun available(canManage: Boolean): List<LibraryActivityFilter> =
            if (canManage) entries else listOf(ALL, IDEA, REVIEW, CATALOG)
    }
}

data class ActivityActor(
    val id: String? = null,
    val name: String,
    val avatarKey: String? = null,
) {
    val hasNavigableProfile: Boolean
        get() = !id.isNullOrBlank() && name != "账号不可用" && name != "Deleted user"

    companion object {
        fun fromJson(obj: JSONObject): ActivityActor = ActivityActor(
            id = obj.optString("id").takeUnless { obj.isNull("id") || it.isBlank() },
            name = obj.optString("name", ""),
            avatarKey = obj.optString("avatarKey").takeUnless { obj.isNull("avatarKey") || it.isBlank() },
        )
    }
}

data class ActivityItem(
    val eventId: String,
    val kind: String,
    val eventType: String,
    val occurredAt: Long,
    val actor: ActivityActor,
    val visibility: String? = null,
    val libraryId: String? = null,
    val operationId: String? = null,
    val payload: Payload,
) {
    sealed interface Payload {
        data class Idea(
            val ideaId: String,
            val libraryBookVersionId: String?,
            val bookVersionId: String?,
            val revisionId: String?,
            val workTitle: String,
            val libraryName: String?,
            val excerpt: String,
            val chapter: String?,
        ) : Payload

        data class Review(
            val reviewId: String,
            val libraryBookId: String?,
            val bookVersionId: String?,
            val workTitle: String,
            val libraryName: String?,
            val title: String?,
            val excerpt: String,
            val ratingHalves: Int?,
        ) : Payload {
            val rating: Double? get() = ratingHalves?.let { it / 2.0 }
        }

        data class Catalog(
            val workId: String,
            val versionId: String?,
            val workTitle: String,
            val objectLabel: String?,
            val bookVersionId: String?,
        ) : Payload

        data class CatalogGroupPreview(
            val workId: String,
            val versionId: String?,
            val workTitle: String,
            val objectLabel: String?,
            val bookVersionId: String?,
        )

        data class CatalogGroup(
            val count: Int,
            val preview: List<CatalogGroupPreview>,
        ) : Payload

        data class Management(
            val targetKind: String,
            val targetId: String,
            val workId: String?,
            val versionId: String?,
            val workTitle: String?,
            val objectLabel: String?,
        ) : Payload

        data class ManagementGroupPreview(
            val targetKind: String,
            val targetId: String,
            val workTitle: String?,
            val objectLabel: String?,
        )

        data class ManagementGroup(
            val count: Int,
            val preview: List<ManagementGroupPreview>,
        ) : Payload

        data object Other : Payload
    }

    companion object {
        fun fromJson(obj: JSONObject): ActivityItem {
            val kind = obj.optString("kind", "")
            val payload: Payload = when (kind) {
                "idea" -> {
                    val t = obj.getJSONObject("target")
                    val c = obj.getJSONObject("content")
                    Payload.Idea(
                        ideaId = t.getString("ideaId"),
                        libraryBookVersionId = t.optString("libraryBookVersionId").takeUnless { t.isNull("libraryBookVersionId") || it.isBlank() },
                        bookVersionId = t.optString("bookVersionId").takeUnless { t.isNull("bookVersionId") || it.isBlank() },
                        revisionId = t.optString("revisionId").takeUnless { t.isNull("revisionId") || it.isBlank() },
                        workTitle = c.optString("workTitle", ""),
                        libraryName = c.optString("libraryName").takeUnless { c.isNull("libraryName") || it.isBlank() },
                        excerpt = c.optString("excerpt", ""),
                        chapter = c.optString("chapter").takeUnless { c.isNull("chapter") || it.isBlank() },
                    )
                }
                "review" -> {
                    val t = obj.getJSONObject("target")
                    val c = obj.getJSONObject("content")
                    Payload.Review(
                        reviewId = t.getString("reviewId"),
                        libraryBookId = t.optString("libraryBookId").takeUnless { t.isNull("libraryBookId") || it.isBlank() },
                        bookVersionId = t.optString("bookVersionId").takeUnless { t.isNull("bookVersionId") || it.isBlank() },
                        workTitle = c.optString("workTitle", ""),
                        libraryName = c.optString("libraryName").takeUnless { c.isNull("libraryName") || it.isBlank() },
                        title = c.optString("title").takeUnless { c.isNull("title") || it.isBlank() },
                        excerpt = c.optString("excerpt", ""),
                        ratingHalves = if (c.has("ratingHalves") && !c.isNull("ratingHalves")) c.optInt("ratingHalves") else null,
                    )
                }
                "catalog" -> {
                    val t = obj.getJSONObject("target")
                    val c = obj.getJSONObject("content")
                    Payload.Catalog(
                        workId = t.getString("workId"),
                        versionId = t.optString("versionId").takeUnless { t.isNull("versionId") || it.isBlank() },
                        workTitle = c.optString("workTitle", ""),
                        objectLabel = c.optString("objectLabel").takeUnless { c.isNull("objectLabel") || it.isBlank() },
                        bookVersionId = c.optString("bookVersionId").takeUnless { c.isNull("bookVersionId") || it.isBlank() },
                    )
                }
                "catalog-group" -> {
                    val preview = obj.optJSONArray("preview")?.let { arr ->
                        List(arr.length()) {
                            val p = arr.getJSONObject(it)
                            Payload.CatalogGroupPreview(
                                workId = p.getString("workId"),
                                versionId = p.optString("versionId").takeUnless { p.isNull("versionId") || it.isBlank() },
                                workTitle = p.optString("workTitle", ""),
                                objectLabel = p.optString("objectLabel").takeUnless { p.isNull("objectLabel") || it.isBlank() },
                                bookVersionId = p.optString("bookVersionId").takeUnless { p.isNull("bookVersionId") || it.isBlank() },
                            )
                        }
                    }.orEmpty()
                    Payload.CatalogGroup(count = obj.optInt("count", preview.size), preview = preview)
                }
                "management" -> {
                    val t = obj.getJSONObject("target")
                    val c = obj.getJSONObject("content")
                    Payload.Management(
                        targetKind = t.optString("kind", ""),
                        targetId = t.optString("id", ""),
                        workId = t.optString("workId").takeUnless { t.isNull("workId") || it.isBlank() },
                        versionId = t.optString("versionId").takeUnless { t.isNull("versionId") || it.isBlank() },
                        workTitle = c.optString("workTitle").takeUnless { c.isNull("workTitle") || it.isBlank() },
                        objectLabel = c.optString("objectLabel").takeUnless { c.isNull("objectLabel") || it.isBlank() },
                    )
                }
                "management-group" -> {
                    val preview = obj.optJSONArray("preview")?.let { arr ->
                        List(arr.length()) {
                            val p = arr.getJSONObject(it)
                            Payload.ManagementGroupPreview(
                                targetKind = p.optString("targetKind", ""),
                                targetId = p.optString("targetId", ""),
                                workTitle = p.optString("workTitle").takeUnless { p.isNull("workTitle") || it.isBlank() },
                                objectLabel = p.optString("objectLabel").takeUnless { p.isNull("objectLabel") || it.isBlank() },
                            )
                        }
                    }.orEmpty()
                    Payload.ManagementGroup(count = obj.optInt("count", preview.size), preview = preview)
                }
                else -> Payload.Other
            }
            return ActivityItem(
                eventId = obj.getString("eventId"),
                kind = kind,
                eventType = obj.optString("eventType", ""),
                occurredAt = obj.optLong("occurredAt", 0L),
                actor = ActivityActor.fromJson(obj.getJSONObject("actor")),
                visibility = obj.optString("visibility").takeUnless { obj.isNull("visibility") || it.isBlank() },
                libraryId = obj.optString("libraryId").takeUnless { obj.isNull("libraryId") || it.isBlank() },
                operationId = obj.optString("operationId").takeUnless { obj.isNull("operationId") || it.isBlank() },
                payload = payload,
            )
        }
    }
}

data class ActivityPage(
    val items: List<ActivityItem>,
    val nextCursor: String? = null,
    val canManage: Boolean = false,
    val groupEventId: String? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): ActivityPage = ActivityPage(
            items = obj.optJSONArray("items")?.let { arr ->
                List(arr.length()) { ActivityItem.fromJson(arr.getJSONObject(it)) }
            }.orEmpty(),
            nextCursor = obj.optString("nextCursor").takeUnless { obj.isNull("nextCursor") || it.isBlank() },
            canManage = obj.optBoolean("canManage", false),
            groupEventId = obj.optString("groupEventId").takeUnless { obj.isNull("groupEventId") || it.isBlank() },
        )
    }
}

data class ReaderNotification(
    val id: String,
    val domain: String,
    val event: String,
    val targetId: String,
    val commentId: String? = null,
    val actor: InteractionAuthor,
    val preview: String,
    val createdAt: Long,
    val readAt: Long? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): ReaderNotification = ReaderNotification(
            id = obj.getString("id"),
            domain = obj.optString("domain", ""),
            event = obj.optString("event", ""),
            targetId = obj.optString("targetId", ""),
            commentId = obj.optString("commentId").takeUnless { obj.isNull("commentId") || it.isBlank() },
            actor = InteractionAuthor.fromJson(obj.getJSONObject("actor")),
            preview = obj.optString("preview", ""),
            createdAt = obj.optLong("createdAt", 0L),
            readAt = if (obj.has("readAt") && !obj.isNull("readAt")) obj.optLong("readAt") else null,
        )
    }
}

data class ReaderNotificationTarget(
    val available: Boolean,
    val notification: ReaderNotification? = null,
)

data class UnreadNotifications(
    val count: Int,
    val hasAny: Boolean,
)
