package app.bookdock.android.data.server

import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderVisibility
import org.json.JSONArray
import org.json.JSONObject

data class IdeaLiker(
    val id: String,
    val name: String,
    val avatarKey: String? = null,
)

data class ReaderIdea(
    val mark: ReaderMark, val author: String, val own: Boolean, val liked: Boolean,
    val likes: Int, val comments: Int, val located: Boolean, val avatar: String?,
    val authorId: String? = null,
    val canDelete: Boolean = own,
) {
    fun visibleAt(revision: String) = !own && mark.visibility == ReaderVisibility.SHARED &&
        located && mark.navigation(revision) != null

    companion object {
        fun parse(data: JSONObject, user: String): ReaderIdea {
            val author = data.getJSONObject("author")
            val authorId = author.getString("id")
            val own = data.getBoolean("own")
            val canDelete = data.optBoolean("canDelete", own)
            val mark = requireNotNull(ReaderMark.fromJson(data.getJSONObject("annotation"))).copy(clientId = null)
            require(mark.type == ReaderMarkType.NOTE && own == (authorId == user))
            require(own || mark.visibility == ReaderVisibility.SHARED)
            return ReaderIdea(mark, author.getString("name"), own, data.getBoolean("liked"),
                data.getInt("likeCount"), data.getInt("commentCount"), data.getBoolean("locationAvailable"),
                author.optString("avatarKey").takeUnless { author.isNull("avatarKey") },
                authorId = authorId,
                canDelete = canDelete)
        }
    }
}

data class IdeaDiscussion(val idea: ReaderIdea, val comments: List<JSONObject>, val likers: List<IdeaLiker>)

sealed class IdeaAction(val comment: String?) {
    class Like(id: String?, val liked: Boolean) : IdeaAction(id)
    class Send(id: String?, val text: String, val reply: String?, val requestId: String) : IdeaAction(id)
    class Delete(id: String) : IdeaAction(id)
}

internal fun JSONArray.objects() = List(length()) { getJSONObject(it) }
internal fun JSONArray.likers(): List<IdeaLiker> = objects().map { obj ->
    IdeaLiker(
        id = obj.optString("id"),
        name = obj.getString("name"),
        avatarKey = obj.optString("avatarKey").takeUnless { obj.isNull("avatarKey") || it.isBlank() },
    )
}
