package app.bookdock.android.ui.interactions

import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.loadFailureMessage
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.server.IdeaAction
import app.bookdock.android.data.server.IdeaDiscussion
import app.bookdock.android.data.server.IdeaLiker
import app.bookdock.android.model.InstanceReview
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReviewBodyFormat
import app.bookdock.android.model.ReviewDiscussion
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.reader.IdeaImages
import app.bookdock.android.ui.reader.IdeaStrip
import app.bookdock.android.ui.reader.commentAccess
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.UUID
import kotlinx.coroutines.launch
import org.json.JSONObject

sealed interface DiscussionTarget : java.io.Serializable {
    data class Review(val id: String) : DiscussionTarget
    data class Idea(val id: String, val revisionId: String? = null) : DiscussionTarget
    data class LocalIdea(val markId: String) : DiscussionTarget
}

/**
 * Full-screen discussion page supporting Reviews, remote Ideas, and local Ideas,
 * mirroring iOS `DiscussionDetailView`.
 */
@Composable
internal fun DiscussionDetailScreen(
    target: DiscussionTarget,
    modifier: Modifier = Modifier,
    localIdea: ReaderMark? = null,
    localImages: IdeaImages? = null,
    initialLikesTab: Boolean = false,
    focusCommentId: String? = null,
    reloadKey: Int = 0,
    loadReviewDiscussion: suspend (String) -> Result<ReviewDiscussion>,
    loadIdeaDiscussion: suspend (String, String?) -> Result<IdeaDiscussion>,
    performReviewAction: suspend (String, IdeaAction) -> Result<Unit>,
    performIdeaAction: suspend (String, IdeaAction) -> Result<Unit>,
    deleteReview: suspend (String) -> Result<Unit>,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadContentImage: suspend (String) -> ByteArray?,
    loadCommentLikers: (suspend (reviewId: String, commentId: String) -> Result<List<app.bookdock.android.data.server.IdeaLiker>>)? = null,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onEditReview: ((InstanceReview) -> Unit)? = null,
    onEditIdea: ((ReaderMark) -> Unit)? = null,
    onShareIdea: ((ReaderMark) -> Unit)? = null,
    onDeleteIdea: ((ReaderMark) -> Unit)? = null,
    onBack: () -> Unit,
    onShowToast: (String) -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var reviewData by remember(target) { mutableStateOf<ReviewDiscussion?>(null) }
    var ideaData by remember(target) { mutableStateOf<IdeaDiscussion?>(null) }
    var loading by remember(target) { mutableStateOf(true) }
    var errorMessage by remember(target) { mutableStateOf<String?>(null) }
    var selectedTab by remember(target, initialLikesTab) { mutableIntStateOf(if (initialLikesTab) 1 else 0) }
    var input by remember(target) { mutableStateOf("") }
    var replyTarget by remember(target) { mutableStateOf<Pair<String, String>?>(null) }
    var editingComment by remember(target) { mutableStateOf<JSONObject?>(null) }
    var deletingComment by remember(target) { mutableStateOf<String?>(null) }
    var confirmingDeleteSubject by remember(target) { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pendingSendId by remember { mutableStateOf<String?>(null) }
    var commentLikersSheetId by remember(target) { mutableStateOf<String?>(null) }
    var commentLikers by remember(commentLikersSheetId) { mutableStateOf<List<app.bookdock.android.data.server.IdeaLiker>>(emptyList()) }
    var commentLikersLoading by remember(commentLikersSheetId) { mutableStateOf(false) }
    var likersFailed by remember(commentLikersSheetId) { mutableStateOf(false) }
    var likersRetry by remember(commentLikersSheetId) { mutableIntStateOf(0) }
    LaunchedEffect(target, commentLikersSheetId, likersRetry) {
        val cid = commentLikersSheetId ?: return@LaunchedEffect
        val reviewId = (target as? DiscussionTarget.Review)?.id ?: return@LaunchedEffect
        val loader = loadCommentLikers ?: return@LaunchedEffect
        commentLikersLoading = true
        likersFailed = false
        loader(reviewId, cid).onSuccess { commentLikers = it }.onFailure { likersFailed = true }
        commentLikersLoading = false
    }

    val copiedMsg = stringResource(R.string.copied_to_clipboard)
    val loadFailedFallback = stringResource(R.string.review_load_failed)

    fun handleReadError(error: Throwable) {
        if (error is app.bookdock.android.data.server.ServerException && (error.deniesAccess || error.isPermissionOrMissing)) {
            reviewData = null
            ideaData = null
        }
        if (reviewData == null && ideaData == null) errorMessage = context.loadFailureMessage(error)
    }

    fun reload(force: Boolean = true) {
        scope.launch {
            if (reviewData == null && ideaData == null) loading = true
            errorMessage = null
            when (target) {
                is DiscussionTarget.Review -> {
                    val res = loadReviewDiscussion(target.id)
                    res.onSuccess { reviewData = it }
                        .onFailure(::handleReadError)
                }
                is DiscussionTarget.Idea -> {
                    val res = loadIdeaDiscussion(target.id, target.revisionId)
                    res.onSuccess { ideaData = it }
                        .onFailure(::handleReadError)
                }
                is DiscussionTarget.LocalIdea -> Unit
            }
            loading = false
        }
    }

    LaunchedEffect(target, reloadKey) { reload(force = reloadKey > 0) }

    val listState = rememberLazyListState()
    val comments: List<JSONObject> = when (target) {
        is DiscussionTarget.Review -> reviewData?.comments.orEmpty()
        is DiscussionTarget.Idea -> ideaData?.comments.orEmpty()
        is DiscussionTarget.LocalIdea -> emptyList()
    }
    val likers: List<InteractionAuthor> = when (target) {
        is DiscussionTarget.Review -> reviewData?.likers.orEmpty()
        is DiscussionTarget.Idea -> ideaData?.likers.orEmpty().map { InteractionAuthor(it.id, it.name, it.avatarKey) }
        is DiscussionTarget.LocalIdea -> emptyList()
    }
    val canComment = when (target) {
        is DiscussionTarget.Review -> reviewData?.review?.visibility == ReaderVisibility.SHARED
        is DiscussionTarget.Idea -> ideaData?.idea?.mark?.visibility == ReaderVisibility.SHARED
        is DiscussionTarget.LocalIdea -> false
    }
    val liked = when (target) {
        is DiscussionTarget.Review -> reviewData?.review?.liked == true
        is DiscussionTarget.Idea -> ideaData?.idea?.liked == true
        is DiscussionTarget.LocalIdea -> false
    }
    val likeCount = when (target) {
        is DiscussionTarget.Review -> reviewData?.review?.likeCount ?: 0
        is DiscussionTarget.Idea -> ideaData?.idea?.likes ?: 0
        is DiscussionTarget.LocalIdea -> 0
    }

    LaunchedEffect(focusCommentId, comments, selectedTab) {
        val targetId = focusCommentId ?: return@LaunchedEffect
        if (selectedTab != 0 || comments.isEmpty()) return@LaunchedEffect
        val idx = comments.indexOfFirst { it.optString("id") == targetId }
        if (idx >= 0) {
            // Item 0 = subject card, item 1 = segmented tabs, comments start at index 2.
            listState.animateScrollToItem(idx + 2)
        }
    }

    suspend fun runAction(action: IdeaAction): Result<Unit> = when (target) {
        is DiscussionTarget.Review -> performReviewAction(target.id, action)
        is DiscussionTarget.Idea -> performIdeaAction(target.id, action)
        is DiscussionTarget.LocalIdea -> Result.failure(IllegalStateException("Local ideas do not support discussion actions"))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .padding(top = app.bookdock.android.ui.stableStatusTopPadding())
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding(),
    ) {
        // Nav bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = colors.ink,
                    modifier = Modifier.size(22.dp),
                )
            }
            Text(
                text = stringResource(
                    if (target is DiscussionTarget.Review) R.string.review_detail_title else R.string.idea_title,
                ),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            val rev = reviewData?.review
            val ideaMarkForMenu: ReaderMark? = when (target) {
                is DiscussionTarget.Idea -> ideaData?.idea?.takeIf { it.own }?.mark
                is DiscussionTarget.LocalIdea -> localIdea
                is DiscussionTarget.Review -> null
            }
            val showReviewMenu = target is DiscussionTarget.Review && rev != null && (rev.own || rev.canDelete)
            val showIdeaMenu = ideaMarkForMenu != null &&
                (onEditIdea != null || onShareIdea != null || onDeleteIdea != null)
            if (showReviewMenu || showIdeaMenu) {
                Box {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { menuExpanded = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreHoriz,
                            contentDescription = stringResource(R.string.more_actions),
                            tint = colors.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    BookdockPopupMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (showReviewMenu) {
                            if (rev.own && onEditReview != null) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.resource_edit),
                                    onClick = {
                                        menuExpanded = false
                                        onEditReview(rev)
                                    },
                                )
                            }
                            if (rev.canDelete) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.action_delete),
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        confirmingDeleteSubject = true
                                    },
                                )
                            }
                        } else if (ideaMarkForMenu != null) {
                            if (onEditIdea != null) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.notes_edit_note),
                                    onClick = {
                                        menuExpanded = false
                                        onEditIdea(ideaMarkForMenu)
                                    },
                                )
                            }
                            if (onShareIdea != null) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.action_share),
                                    onClick = {
                                        menuExpanded = false
                                        onShareIdea(ideaMarkForMenu)
                                    },
                                )
                            }
                            if (onDeleteIdea != null) {
                                if (onEditIdea != null || onShareIdea != null) BookdockMenuDivider()
                                BookdockMenuItem(
                                    text = stringResource(R.string.action_delete),
                                    destructive = true,
                                    onClick = {
                                        menuExpanded = false
                                        confirmingDeleteSubject = true
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.size(40.dp))
            }
        }

        when {
            target !is DiscussionTarget.LocalIdea && loading && reviewData == null && ideaData == null -> BookdockSkeleton(SkeletonLayout.DISCUSSION)
            target !is DiscussionTarget.LocalIdea && errorMessage != null && reviewData == null && ideaData == null -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    BookdockPillButton(
                        onClick = { reload() },
                    ) {
                        Text(stringResource(R.string.action_retry))
                    }
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "subject") {
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                when (target) {
                                    is DiscussionTarget.Review -> reviewData?.review?.let { rev ->
                                        ReviewSubjectContent(
                                            review = rev,
                                            loadAvatarBytes = loadAvatarBytes,
                                            loadContentImage = loadContentImage,
                                            onOpenAuthor = onOpenAuthor,
                                        )
                                    }
                                    is DiscussionTarget.Idea -> ideaData?.idea?.let { idea ->
                                        IdeaSubjectContent(
                                            idea = idea,
                                            loadAvatarBytes = loadAvatarBytes,
                                            loadContentImage = loadContentImage,
                                            onOpenAuthor = onOpenAuthor,
                                        )
                                    }
                                    is DiscussionTarget.LocalIdea -> localIdea?.let { mark ->
                                        LocalIdeaSubjectContent(mark, localImages)
                                    }
                                }
                                if (canComment) {
                                    HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable(enabled = !busy) {
                                                    busy = true
                                                    scope.launch {
                                                        val res = runAction(IdeaAction.Like(null, !liked))
                                                        busy = false
                                                        if (res.isSuccess) reload()
                                                        else res.exceptionOrNull()?.message?.let(onShowToast)
                                                    }
                                                }
                                                .padding(vertical = 4.dp, horizontal = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                                contentDescription = null,
                                                tint = if (liked) Color(0xFFFF3B30) else colors.inkSecondary,
                                                modifier = Modifier.size(17.dp),
                                            )
                                            Text("$likeCount", fontSize = 13.sp, color = colors.inkSecondary)
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.ChatBubbleOutline,
                                                contentDescription = null,
                                                tint = colors.inkSecondary,
                                                modifier = Modifier.size(17.dp),
                                            )
                                            Text("${comments.size}", fontSize = 13.sp, color = colors.inkSecondary)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (canComment) {
                        item(key = "tabs") {
                            BookdockSegmentedControl(
                                options = listOf(
                                    stringResource(R.string.idea_comments_count_fmt, comments.size),
                                    stringResource(R.string.idea_likes_count_fmt, likers.size),
                                ),
                                selectedIndex = selectedTab,
                                onSelect = { selectedTab = it },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (selectedTab == 0) {
                            if (comments.isEmpty()) {
                                item(key = "empty-comments") {
                                    Text(
                                        text = stringResource(R.string.idea_no_comments),
                                        fontSize = 14.sp,
                                        color = colors.inkTertiary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    )
                                }
                            } else {
                                items(comments, key = { it.optString("id") }) { comment ->
                                    val commentId = comment.optString("id")
                                    val isFocused = commentId == focusCommentId
                                    val authorObj = comment.optJSONObject("author")
                                    val author = authorObj?.let(InteractionAuthor::fromJson)
                                    val body = comment.optString("body").takeUnless { comment.isNull("body") }
                                    val deletedAt = comment.optLong("deletedAt", 0L).takeIf { it > 0L }
                                    val replyToName = comment.optString("replyToName").takeUnless { comment.isNull("replyToName") || it.isBlank() }
                                    val cLiked = comment.optBoolean("liked", false)
                                    val cLikes = comment.optInt("likeCount", 0)
                                    val access = commentAccess(comment)

                                    BookdockGroupedCard(
                                        shape = BookdockShapeTokens.card,
                                        modifier = Modifier.then(
                                            if (isFocused) {
                                                Modifier.border(
                                                    BorderStroke(1.5.dp, Color(0xFF0A84FF).copy(alpha = 0.55f)),
                                                    BookdockShapeTokens.card,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        ),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(
                                                    if (isFocused) Modifier.background(Color(0xFF0A84FF).copy(alpha = 0.08f))
                                                    else Modifier,
                                                )
                                                .padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                if (author != null) {
                                                    Row(
                                                        modifier = Modifier
                                                            .clickable { onOpenAuthor(author) },
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        UserAvatarCircle(
                                                            name = author.name,
                                                            avatarKey = author.avatarKey,
                                                            size = 26.dp,
                                                            loadAvatarBytes = loadAvatarBytes,
                                                        )
                                                        Text(
                                                            text = author.name,
                                                            fontSize = 13.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = colors.ink,
                                                        )
                                                    }
                                                }
                                                if (!replyToName.isNullOrBlank()) {
                                                    Text(
                                                        text = "→ $replyToName",
                                                        fontSize = 12.sp,
                                                        color = colors.inkSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                Spacer(modifier = Modifier.weight(1f))
                                                val createdAt = comment.optLong("createdAt", 0L)
                                                if (createdAt > 0L) {
                                                    val edited = comment.optLong("editedAt", 0L) > 0L
                                                    val rel = formatRelativeIdeaTime(createdAt, discussion = true)
                                                    val editedLabel = stringResource(R.string.idea_edited_label)
                                                    Text(
                                                        text = if (edited) "$rel · $editedLabel" else rel,
                                                        fontSize = 11.5.sp,
                                                        color = colors.inkTertiary,
                                                    )
                                                }
                                            }

                                            if (deletedAt != null || body.isNullOrBlank()) {
                                                Text(
                                                    text = stringResource(R.string.idea_comment_deleted),
                                                    fontSize = 13.5.sp,
                                                    color = colors.inkTertiary,
                                                )
                                            } else {
                                                SelectionContainer {
                                                    Text(
                                                        text = body,
                                                        fontSize = 14.sp,
                                                        lineHeight = 20.sp,
                                                        color = colors.ink,
                                                    )
                                                }
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.combinedClickable(
                                                            enabled = !busy,
                                                            onLongClickLabel = stringResource(R.string.comment_likes_title),
                                                            onLongClick = if (target is DiscussionTarget.Review && cLikes > 0 && loadCommentLikers != null) {
                                                                { commentLikersSheetId = commentId }
                                                            } else null,
                                                            onClick = {
                                                                busy = true
                                                                scope.launch {
                                                                    val res = runAction(IdeaAction.Like(commentId, !cLiked))
                                                                    busy = false
                                                                    if (res.isSuccess) reload()
                                                                    else res.exceptionOrNull()?.message?.let(onShowToast)
                                                                }
                                                            },
                                                        ),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    ) {
                                                        Icon(
                                                            imageVector = if (cLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                                            contentDescription = null,
                                                            tint = if (cLiked) Color(0xFFFF3B30) else colors.inkTertiary,
                                                            modifier = Modifier.size(14.dp),
                                                        )
                                                        if (cLikes > 0) Text(
                                                            text = "$cLikes",
                                                            fontSize = 11.sp,
                                                            color = colors.inkSecondary,
                                                        )
                                                    }
                                                    Text(
                                                        text = stringResource(R.string.action_reply),
                                                        fontSize = 12.sp,
                                                        color = colors.inkSecondary,
                                                        modifier = Modifier.clickable {
                                                            editingComment = null
                                                            replyTarget = commentId to (author?.name ?: "")
                                                        },
                                                    )
                                                    Icon(
                                                        imageVector = Icons.Outlined.ContentCopy,
                                                        contentDescription = stringResource(R.string.action_copy),
                                                        tint = colors.inkTertiary,
                                                        modifier = Modifier
                                                            .size(15.dp)
                                                            .clickable {
                                                                val cm = context.getSystemService(ClipboardManager::class.java)
                                                                cm?.setPrimaryClip(ClipData.newPlainText("comment", body))
                                                                onShowToast(copiedMsg)
                                                            },
                                                    )
                                                    Spacer(modifier = Modifier.weight(1f))
                                                    if (access.edit) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Edit,
                                                            contentDescription = stringResource(R.string.resource_edit),
                                                            tint = colors.inkTertiary,
                                                            modifier = Modifier.size(15.dp).clickable {
                                                                replyTarget = null
                                                                editingComment = comment
                                                                input = body
                                                            },
                                                        )
                                                    }
                                                    if (access.delete) {
                                                        Icon(
                                                            imageVector = Icons.Outlined.Delete,
                                                            contentDescription = stringResource(R.string.action_delete),
                                                            tint = colors.destructive,
                                                            modifier = Modifier.size(15.dp).clickable {
                                                                deletingComment = commentId
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            if (likers.isEmpty()) {
                                item(key = "empty-likes") {
                                    Text(
                                        text = stringResource(R.string.idea_no_likes),
                                        fontSize = 14.sp,
                                        color = colors.inkTertiary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    )
                                }
                            } else {
                                item(key = "likers-card") {
                                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                                        likers.forEachIndexed { idx, liker ->
                                            if (idx > 0) HorizontalDivider(modifier = Modifier.padding(start = 54.dp), thickness = 0.5.dp, color = colors.hairline)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable { onOpenAuthor(liker) }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                UserAvatarCircle(
                                                    name = liker.name,
                                                    avatarKey = liker.avatarKey,
                                                    size = 32.dp,
                                                    loadAvatarBytes = loadAvatarBytes,
                                                )
                                                Text(
                                                    text = liker.name,
                                                    fontSize = 14.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.ink,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (canComment) {
                    HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (replyTarget != null || editingComment != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val bannerText = editingComment?.let {
                                    stringResource(R.string.idea_editing_comment_fmt, it.optString("body").take(24))
                                } ?: stringResource(R.string.idea_reply_to_fmt, replyTarget?.second.orEmpty())
                                Text(
                                    text = bannerText,
                                    fontSize = 12.sp,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.action_cancel),
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(16.dp).clickable {
                                        replyTarget = null
                                        editingComment = null
                                        input = ""
                                    },
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(colors.surfaceMuted)
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                            ) {
                                if (input.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.idea_comment_placeholder),
                                        fontSize = 14.sp,
                                        color = colors.inkTertiary,
                                    )
                                }
                                BasicTextField(
                                    value = input,
                                    onValueChange = { input = it },
                                    textStyle = TextStyle(fontSize = 14.sp, color = colors.ink),
                                    cursorBrush = SolidColor(colors.ink),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            val canSend = input.isNotBlank() && !busy
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (canSend) colors.ink else colors.surfaceMuted)
                                    .clickable(enabled = canSend) {
                                        val reqId = pendingSendId ?: UUID.randomUUID().toString().also { pendingSendId = it }
                                        val text = input.trim()
                                        val editId = editingComment?.optString("id")
                                        val replyId = replyTarget?.first
                                        busy = true
                                        scope.launch {
                                            val res = runAction(IdeaAction.Send(editId, text, replyId, reqId))
                                            busy = false
                                            if (res.isSuccess) {
                                                pendingSendId = null
                                                input = ""
                                                replyTarget = null
                                                editingComment = null
                                                selectedTab = 0
                                                reload()
                                            } else {
                                                res.exceptionOrNull()?.message?.let(onShowToast)
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.Send,
                                    contentDescription = stringResource(R.string.action_send),
                                    tint = if (canSend) colors.surface else colors.inkTertiary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    deletingComment?.let { commentId ->
        BookdockDialog(
            onDismissRequest = { deletingComment = null },
            title = stringResource(R.string.idea_delete_comment_title),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    deletingComment = null
                    busy = true
                    scope.launch {
                        val res = runAction(IdeaAction.Delete(commentId))
                        busy = false
                        if (res.isSuccess) reload()
                        else res.exceptionOrNull()?.message?.let(onShowToast)
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { deletingComment = null },
            )
        }
    }

    if (confirmingDeleteSubject) {
        val ideaToDelete: ReaderMark? = when (target) {
            is DiscussionTarget.Idea -> ideaData?.idea?.takeIf { it.own }?.mark
            is DiscussionTarget.LocalIdea -> localIdea
            is DiscussionTarget.Review -> null
        }
        if (target is DiscussionTarget.Review) {
            BookdockDialog(
                onDismissRequest = { confirmingDeleteSubject = false },
                title = stringResource(R.string.review_delete_title),
            ) {
                BookdockDialogAction(
                    text = stringResource(R.string.action_delete),
                    destructive = true,
                    onClick = {
                        confirmingDeleteSubject = false
                        busy = true
                        scope.launch {
                            val res = deleteReview(target.id)
                            busy = false
                            if (res.isSuccess) onBack()
                            else res.exceptionOrNull()?.message?.let(onShowToast)
                        }
                    },
                )
                BookdockMenuDivider()
                BookdockDialogAction(
                    text = stringResource(R.string.action_cancel),
                    onClick = { confirmingDeleteSubject = false },
                )
            }
        } else if (ideaToDelete != null && onDeleteIdea != null) {
            BookdockDialog(
                onDismissRequest = { confirmingDeleteSubject = false },
                title = stringResource(R.string.archive_delete_notes_confirm_fmt, 1),
            ) {
                BookdockDialogAction(
                    text = stringResource(R.string.action_delete),
                    destructive = true,
                    onClick = {
                        confirmingDeleteSubject = false
                        onDeleteIdea(ideaToDelete)
                    },
                )
                BookdockMenuDivider()
                BookdockDialogAction(
                    text = stringResource(R.string.action_cancel),
                    onClick = { confirmingDeleteSubject = false },
                )
            }
        }
    }

    if (commentLikersSheetId != null) {
        @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
        app.bookdock.android.ui.components.BookdockSheet(
            onDismissRequest = { commentLikersSheetId = null },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.comment_likes_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                when {
                    commentLikersLoading -> {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.ink)
                        }
                    }
                    likersFailed -> {
                        Text(loadFailedFallback, color = colors.inkSecondary)
                        Text(
                            stringResource(R.string.action_retry),
                            modifier = Modifier.clickable { likersRetry++ }.padding(vertical = 12.dp),
                            color = colors.ink,
                        )
                    }
                    commentLikers.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.comment_likes_empty),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    else -> {
                        BookdockGroupedCard {
                            commentLikers.forEachIndexed { idx, liker ->
                                if (idx > 0) {
                                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            commentLikersSheetId = null
                                            onOpenAuthor(InteractionAuthor(liker.id, liker.name, liker.avatarKey))
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    UserAvatarCircle(
                                        name = liker.name,
                                        avatarKey = liker.avatarKey,
                                        size = 32.dp,
                                        loadAvatarBytes = loadAvatarBytes,
                                    )
                                    Text(
                                        text = liker.name,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewSubjectContent(
    review: InstanceReview,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadContentImage: suspend (String) -> ByteArray?,
    onOpenAuthor: (InteractionAuthor) -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.clickable { onOpenAuthor(review.author) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            UserAvatarCircle(
                name = review.author.name,
                avatarKey = review.author.avatarKey,
                size = 36.dp,
                loadAvatarBytes = loadAvatarBytes,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(review.author.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                    if (review.visibility == ReaderVisibility.PRIVATE) {
                        Icon(Icons.Outlined.Lock, null, tint = colors.inkSecondary, modifier = Modifier.size(12.dp))
                    }
                }
                val rel = formatRelativeIdeaTime(review.createdAt, discussion = true)
                val editedLabel = stringResource(R.string.idea_edited_label)
                Text(
                    text = if (review.editedAt != null) "$rel · $editedLabel" else rel,
                    fontSize = 11.5.sp,
                    color = colors.inkTertiary,
                )
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        review.rating?.let { StarRatingView(rating = it, starSize = 13.dp) }
    }
    if (!review.title.isNullOrBlank()) {
        Text(
            text = review.title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = colors.ink,
        )
    }
    val body = review.body.orEmpty().trim()
    if (body.isNotEmpty()) {
        if (review.bodyFormat == ReviewBodyFormat.MARKDOWN) {
            MarkdownBlockView(
                content = review.body.orEmpty(),
                fontSize = 15.sp,
                loadContentImage = loadContentImage,
            )
        } else {
            SelectionContainer {
                Text(text = body, fontSize = 15.sp, lineHeight = 23.sp, color = colors.ink)
            }
        }
    }
}

@Composable
private fun IdeaSubjectContent(
    idea: app.bookdock.android.data.server.ReaderIdea,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadContentImage: suspend (String) -> ByteArray?,
    onOpenAuthor: (InteractionAuthor) -> Unit,
) {
    val colors = BookdockTheme.colors
    val author = InteractionAuthor(id = idea.authorId.orEmpty(), name = idea.author, avatarKey = idea.avatar)
    Row(
        modifier = Modifier.clickable(enabled = !idea.authorId.isNullOrBlank()) { onOpenAuthor(author) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        UserAvatarCircle(
            name = idea.author,
            avatarKey = idea.avatar,
            size = 36.dp,
            loadAvatarBytes = loadAvatarBytes,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(idea.author, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
            idea.mark.createdAt?.let {
                val rel = formatRelativeIdeaTime(it, discussion = true)
                val edited = idea.mark.updatedAt != null && idea.mark.updatedAt != it
                val editedLabel = stringResource(R.string.idea_edited_label)
                Text(
                    text = if (edited) "$rel · $editedLabel" else rel,
                    fontSize = 11.5.sp,
                    color = colors.inkTertiary,
                )
            }
        }
    }
    if (idea.mark.text.isNotBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(BookdockShapeTokens.control)
                .background(colors.ink.copy(alpha = 0.04f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = idea.mark.text,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = colors.inkSecondary,
            )
        }
    }
    if (!idea.mark.note.isNullOrBlank()) {
        SelectionContainer {
            Text(
                text = idea.mark.note.orEmpty(),
                fontSize = 15.sp,
                lineHeight = 23.sp,
                color = colors.ink,
            )
        }
    }
    idea.mark.images.orEmpty().forEach { img ->
        val peek = LocalContentImagePeek.current
        var bytes by remember(img.id) { mutableStateOf(peek?.invoke(img.id)) }
        LaunchedEffect(img.id) {
            if (bytes == null) {
                bytes = runCatching { loadContentImage(img.id) }.getOrNull()
            }
        }
        bytes?.let { data ->
            coil3.compose.AsyncImage(
                model = data,
                contentDescription = null,
                modifier = Modifier.fillMaxWidth().clip(BookdockShapeTokens.control),
            )
        }
    }
}

@Composable
private fun LocalIdeaSubjectContent(
    mark: ReaderMark,
    store: IdeaImages?,
) {
    val colors = BookdockTheme.colors
    mark.createdAt?.let {
        val rel = formatRelativeIdeaTime(it, discussion = true)
        val edited = mark.updatedAt != null && mark.updatedAt != it
        val editedLabel = stringResource(R.string.idea_edited_label)
        Text(
            text = if (edited) "$rel · $editedLabel" else rel,
            fontSize = 11.5.sp,
            color = colors.inkTertiary,
        )
    }
    if (mark.text.isNotBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(BookdockShapeTokens.control)
                .background(colors.ink.copy(alpha = 0.04f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = mark.text,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = colors.inkSecondary,
            )
        }
    }
    if (!mark.note.isNullOrBlank()) {
        SelectionContainer {
            Text(
                text = mark.note.orEmpty(),
                fontSize = 15.sp,
                lineHeight = 23.sp,
                color = colors.ink,
            )
        }
    }
    if (store != null) IdeaStrip(store, mark.images, size = 96)
}
