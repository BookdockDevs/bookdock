package app.bookdock.android.model

import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

enum class ReviewBodyFormat(val rawValue: String) {
    PLAIN("plain"),
    MARKDOWN("markdown"),
    ;

    companion object {
        fun fromRaw(raw: String?): ReviewBodyFormat =
            if (raw == "plain") PLAIN else MARKDOWN
    }
}

data class InteractionAuthor(
    val id: String,
    val name: String,
    val avatarKey: String? = null,
    val bio: String? = null,
    val createdAt: Long? = null,
) : java.io.Serializable {
    companion object {
        fun fromJson(obj: JSONObject): InteractionAuthor = InteractionAuthor(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            avatarKey = obj.optString("avatarKey").takeUnless { obj.isNull("avatarKey") || it.isBlank() },
            bio = obj.optString("bio").takeUnless { obj.isNull("bio") || it.isBlank() },
            createdAt = if (obj.has("createdAt") && !obj.isNull("createdAt")) obj.optLong("createdAt") else null,
        )
    }
}

data class DeviceBookReview(
    val ratingHalves: Int? = null,
    val title: String = "",
    val body: String = "",
    val bodyFormat: ReviewBodyFormat = ReviewBodyFormat.MARKDOWN,
    val createdAt: Long,
    val updatedAt: Long,
) {
    val rating: Double? get() = ratingHalves?.let { it / 2.0 }

    fun toJson(): JSONObject = JSONObject().apply {
        put("ratingHalves", ratingHalves ?: JSONObject.NULL)
        put("title", title)
        put("body", body)
        put("bodyFormat", bodyFormat.rawValue)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): DeviceBookReview? {
            val halves = if (obj.has("ratingHalves") && !obj.isNull("ratingHalves")) {
                obj.optInt("ratingHalves", -1).takeIf { it in 1..10 }
            } else {
                null
            }
            val createdAt = obj.optLong("createdAt", 0L)
            val updatedAt = obj.optLong("updatedAt", createdAt)
            if (createdAt <= 0L && updatedAt <= 0L) return null
            return DeviceBookReview(
                ratingHalves = halves,
                title = obj.optString("title", ""),
                body = obj.optString("body", ""),
                bodyFormat = ReviewBodyFormat.fromRaw(obj.optString("bodyFormat", "markdown")),
                createdAt = if (createdAt > 0L) createdAt else updatedAt,
                updatedAt = if (updatedAt > 0L) updatedAt else createdAt,
            )
        }
    }
}

data class ReviewDraft(
    val rating: Double? = null,
    val title: String? = null,
    val body: String? = null,
    val bodyFormat: ReviewBodyFormat = ReviewBodyFormat.PLAIN,
    val visibility: ReaderVisibility = ReaderVisibility.PRIVATE,
    val attachmentDraftId: String? = null,
    val imageIds: List<String>? = null,
) {
    fun validatedFields(): JSONObject {
        val trimmedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        if (rating != null) {
            val validRange = rating in 0.5..5.0
            val halfStep = abs((rating * 2.0).roundToInt() - rating * 2.0) < 1e-6
            require(validRange && halfStep) { "Invalid rating" }
        }
        require((trimmedTitle?.length ?: 0) <= MAX_TITLE_UTF16) { "Review title too long" }
        require((body?.length ?: 0) <= MAX_BODY_UTF16) { "Review body too long" }
        val hasContent = rating != null || !body.isNullOrBlank() || !imageIds.isNullOrEmpty()
        require(hasContent) { "Review content required" }
        return JSONObject().apply {
            put("rating", rating ?: JSONObject.NULL)
            put("title", trimmedTitle ?: JSONObject.NULL)
            put("body", body ?: JSONObject.NULL)
            put("bodyFormat", bodyFormat.rawValue)
            put("visibility", visibility.rawValue)
            if (attachmentDraftId != null) put("draftId", attachmentDraftId)
            if (imageIds != null) put("imageIds", JSONArray(imageIds))
        }
    }

    companion object {
        const val MAX_TITLE_UTF16 = 200
        const val MAX_BODY_UTF16 = 100_000
    }
}

data class InstanceReview(
    val id: String,
    val rating: Double? = null,
    val title: String? = null,
    val body: String? = null,
    val bodyFormat: ReviewBodyFormat = ReviewBodyFormat.MARKDOWN,
    val visibility: ReaderVisibility = ReaderVisibility.PRIVATE,
    val author: InteractionAuthor,
    val own: Boolean,
    val canDelete: Boolean,
    val likeCount: Int,
    val liked: Boolean,
    val commentCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
    val editedAt: Long? = null,
    val files: List<ReaderContentImage> = emptyList(),
    val libraryId: String? = null,
    val libraryBookId: String? = null,
    val libraryName: String? = null,
    val versionName: String? = null,
    val bookVersionId: String? = null,
    val sourceReadable: Boolean = false,
) {
    fun discussionComposer(): ReviewComposer {
        val hasSource = libraryId != null && libraryBookId != null
        return ReviewComposer(
            anchor = if (hasSource) "source" else "private",
            eligible = own,
            sourceReadable = sourceReadable,
            canPublishShared = hasSource,
            defaultVisibility = visibility,
            existing = this,
            bookVersionId = bookVersionId,
        )
    }

    companion object {
        fun fromJson(obj: JSONObject): InstanceReview {
            val source = obj.optJSONObject("source")
            val provenance = obj.optJSONObject("provenance")
            val files = obj.optJSONArray("files")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let(ReaderContentImage::fromJson)?.let(::add)
                    }
                }
            }.orEmpty()
            return InstanceReview(
                id = obj.getString("id"),
                rating = if (obj.has("rating") && !obj.isNull("rating")) obj.optDouble("rating") else null,
                title = obj.optString("title").takeUnless { obj.isNull("title") || it.isBlank() },
                body = obj.optString("body").takeUnless { obj.isNull("body") },
                bodyFormat = ReviewBodyFormat.fromRaw(obj.optString("bodyFormat", "markdown")),
                visibility = ReaderVisibility.fromRaw(obj.optString("visibility")) ?: ReaderVisibility.PRIVATE,
                author = InteractionAuthor.fromJson(obj.getJSONObject("author")),
                own = obj.optBoolean("own", false),
                canDelete = obj.optBoolean("canDelete", false),
                likeCount = obj.optInt("likeCount", 0),
                liked = obj.optBoolean("liked", false),
                commentCount = obj.optInt("commentCount", 0),
                createdAt = obj.optLong("createdAt", 0L),
                updatedAt = obj.optLong("updatedAt", 0L),
                editedAt = if (obj.has("editedAt") && !obj.isNull("editedAt")) obj.optLong("editedAt") else null,
                files = files,
                libraryId = source?.optString("libraryId")?.takeIf { it.isNotBlank() },
                libraryBookId = source?.optString("libraryBookId")?.takeIf { it.isNotBlank() },
                libraryName = source?.optString("libraryName")?.takeUnless { source.isNull("libraryName") || it.isBlank() },
                bookVersionId = provenance?.optString("bookVersionId")?.takeUnless { provenance.isNull("bookVersionId") || it.isBlank() },
                sourceReadable = provenance?.optBoolean("available") == true,
                versionName = provenance?.optString("versionName")?.takeUnless { provenance.isNull("versionName") || it.isBlank() },
            )
        }
    }
}

data class ReviewRatingBucket(val rating: Double, val count: Int)

data class ReviewSummary(
    val average: Double? = null,
    val count: Int = 0,
    val distribution: List<ReviewRatingBucket> = emptyList(),
) {
    companion object {
        fun fromJson(obj: JSONObject): ReviewSummary {
            val dist = obj.optJSONArray("distribution")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        add(ReviewRatingBucket(b.optDouble("rating", 0.0), b.optInt("count", 0)))
                    }
                }
            }.orEmpty()
            return ReviewSummary(
                average = if (obj.has("average") && !obj.isNull("average")) obj.optDouble("average") else null,
                count = obj.optInt("count", 0),
                distribution = dist,
            )
        }
    }
}

data class ReviewComposer(
    val anchor: String? = null,
    val eligible: Boolean = false,
    val sourceReadable: Boolean = false,
    val canPublishShared: Boolean = false,
    val defaultVisibility: ReaderVisibility = ReaderVisibility.PRIVATE,
    val existing: InstanceReview? = null,
    val bookVersionId: String? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): ReviewComposer = ReviewComposer(
            anchor = obj.optString("anchor").takeUnless { obj.isNull("anchor") || it.isBlank() },
            eligible = obj.optBoolean("eligible", false),
            sourceReadable = obj.optBoolean("sourceReadable", false),
            canPublishShared = obj.optBoolean("canPublishShared", false),
            defaultVisibility = ReaderVisibility.fromRaw(obj.optString("defaultVisibility")) ?: ReaderVisibility.PRIVATE,
            existing = obj.optJSONObject("existing")?.let(InstanceReview::fromJson),
            bookVersionId = obj.optString("bookVersionId").takeUnless { obj.isNull("bookVersionId") || it.isBlank() },
        )
    }
}

data class InstanceReviewContext(
    val composer: ReviewComposer,
    val own: InstanceReview? = null,
    val summary: ReviewSummary? = null,
    val reviews: List<InstanceReview> = emptyList(),
) {
    companion object {
        fun fromJson(obj: JSONObject): InstanceReviewContext = InstanceReviewContext(
            composer = ReviewComposer.fromJson(obj.getJSONObject("composer")),
            own = obj.optJSONObject("own")?.let(InstanceReview::fromJson),
            summary = obj.optJSONObject("summary")?.let(ReviewSummary::fromJson),
            reviews = obj.optJSONArray("reviews")?.let { arr ->
                List(arr.length()) { InstanceReview.fromJson(arr.getJSONObject(it)) }
            }.orEmpty(),
        )
    }
}

data class MyInstanceReview(
    val review: InstanceReview,
    val sourceStatus: String,
    val workTitle: String? = null,
) {
    companion object {
        fun fromJson(obj: JSONObject): MyInstanceReview = MyInstanceReview(
            review = InstanceReview.fromJson(obj.getJSONObject("review")),
            sourceStatus = obj.optString("sourceStatus", ""),
            workTitle = obj.optString("workTitle").takeUnless { obj.isNull("workTitle") || it.isBlank() },
        )
    }
}

data class ReviewDiscussion(
    val review: InstanceReview,
    val comments: List<JSONObject>,
    val likers: List<InteractionAuthor>,
)

data class InteractionPage<T>(
    val entries: List<T>,
    val page: Int,
    val hasMore: Boolean,
)

/**
 * Strips basic Markdown syntax for plain-text excerpts (mirrors iOS `MarkdownBlockView.plainTextExcerpt`).
 */
fun markdownPlainTextExcerpt(raw: String, format: ReviewBodyFormat, maxLength: Int = 220): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    var text = if (format == ReviewBodyFormat.MARKDOWN) {
        trimmed
            .replace(Regex("""!\[[^\]]*\]\([^)]*\)"""), "")
            .replace(Regex("""\[([^\]]+)\]\([^)]*\)"""), "$1")
            .replace(Regex("""```[\s\S]*?```"""), " ")
            .replace(Regex("""`([^`]+)`"""), "$1")
            .replace(Regex("""(?m)^#{1,6}\s+"""), "")
            .replace(Regex("""(?m)^>\s?"""), "")
            .replace(Regex("""(?m)^(?:[-*+]|\d+\.)\s+"""), "")
            .replace(Regex("""\*\*([^*]+)\*\*"""), "$1")
            .replace(Regex("""__([^_]+)__"""), "$1")
            .replace(Regex("""\*([^*]+)\*"""), "$1")
            .replace(Regex("""~~([^~]+)~~"""), "$1")
    } else {
        trimmed
    }
    text = text.replace(Regex("""\s+"""), " ").trim()
    return if (text.length > maxLength) text.take(maxLength).trimEnd() + "…" else text
}
