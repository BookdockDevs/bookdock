package app.bookdock.android.ui.interactions

import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.loadFailureMessage
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Check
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.InstanceReview
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReviewBodyFormat
import app.bookdock.android.model.ReviewDiscussion
import app.bookdock.android.model.ServerBook
import app.bookdock.android.ui.library.BookCoverView
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockPopupMenu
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
    data class Review(
        val id: String,
        val bookVersionId: String? = null,
        val workTitle: String? = null,
        val sharedLibraryId: String? = null,
        val sharedLibraryBookId: String? = null,
        val showBookSource: Boolean = false,
    ) : DiscussionTarget

    data class Idea(
        val id: String,
        val revisionId: String? = null,
        val bookVersionId: String? = null,
        val workTitle: String? = null,
        val sharedLibraryId: String? = null,
        val sharedLibraryBookId: String? = null,
        val showBookSource: Boolean = false,
    ) : DiscussionTarget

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
    canJumpToSource: Boolean? = null,
    resolveBookItem: ((String) -> LibraryBookItem?)? = null,
    peekCover: CoverPeek? = null,
    loadCover: CoverLoad? = null,
    accountScopeKey: String? = null,
    onJumpToSource: ((bookVersionId: String?, cfi: String, revisionId: String?, workTitle: String?) -> Unit)? = null,
    onOpenBookDetail: ((bookVersionId: String, workTitle: String?, sharedLibraryId: String?, sharedLibraryBookId: String?) -> Unit)? = null,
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
    val composerFocusRequester = remember { FocusRequester() }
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
    val jumpUnavailableMsg = stringResource(R.string.notes_jump_unavailable)
    val viewBookFallback = stringResource(R.string.discussion_view_book)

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

    val bookSourceCardData = remember(target, reviewData, ideaData, resolveBookItem, onOpenBookDetail, viewBookFallback) {
        if (onOpenBookDetail == null) return@remember null
        when (target) {
            is DiscussionTarget.Review -> {
                val rev = reviewData?.review ?: return@remember null
                if (!target.showBookSource) return@remember null
                val resolvedVersionId = rev.bookVersionId?.takeIf { it.isNotBlank() }
                    ?: target.bookVersionId?.takeIf { it.isNotBlank() }
                    ?: return@remember null
                val matched = resolveBookItem?.invoke(resolvedVersionId)
                val concreteTitle = target.workTitle?.trim()?.takeIf { it.isNotEmpty() }
                    ?: matched?.title?.trim()?.takeIf { it.isNotEmpty() }
                BookSourceCardData(
                    bookVersionId = resolvedVersionId,
                    title = concreteTitle ?: viewBookFallback,
                    hasConcreteTitle = concreteTitle != null,
                    author = matched?.displayAuthor?.trim()?.takeIf { it.isNotEmpty() },
                    sharedLibraryId = rev.libraryId ?: target.sharedLibraryId,
                    sharedLibraryBookId = rev.libraryBookId ?: target.sharedLibraryBookId,
                    bookItem = matched ?: LibraryBookItem.Server(
                        ServerBook(
                            id = resolvedVersionId,
                            title = concreteTitle.orEmpty(),
                            format = "epub",
                            sharedLibraryId = rev.libraryId ?: target.sharedLibraryId,
                            libraryBookId = rev.libraryBookId ?: target.sharedLibraryBookId,
                        ),
                    ),
                )
            }
            is DiscussionTarget.Idea -> {
                val idea = ideaData?.idea ?: return@remember null
                if (!target.showBookSource) return@remember null
                val resolvedVersionId = idea.mark.bookId?.takeIf { it.isNotBlank() }
                    ?: target.bookVersionId?.takeIf { it.isNotBlank() }
                    ?: return@remember null
                val matched = resolveBookItem?.invoke(resolvedVersionId)
                val concreteTitle = target.workTitle?.trim()?.takeIf { it.isNotEmpty() }
                    ?: matched?.title?.trim()?.takeIf { it.isNotEmpty() }
                BookSourceCardData(
                    bookVersionId = resolvedVersionId,
                    title = concreteTitle ?: viewBookFallback,
                    hasConcreteTitle = concreteTitle != null,
                    author = matched?.displayAuthor?.trim()?.takeIf { it.isNotEmpty() },
                    sharedLibraryId = target.sharedLibraryId,
                    sharedLibraryBookId = target.sharedLibraryBookId,
                    bookItem = matched ?: LibraryBookItem.Server(
                        ServerBook(
                            id = resolvedVersionId,
                            title = concreteTitle.orEmpty(),
                            format = "epub",
                            sharedLibraryId = target.sharedLibraryId,
                            libraryBookId = target.sharedLibraryBookId,
                        ),
                    ),
                )
            }
            is DiscussionTarget.LocalIdea -> null
        }
    }

    val hostAuthorId = when (target) {
        is DiscussionTarget.Review -> reviewData?.review?.author?.id
        is DiscussionTarget.Idea -> ideaData?.idea?.authorId
        is DiscussionTarget.LocalIdea -> null
    }
    val editorialBg = if (colors.isDark) colors.canvas else colors.surface
    val insetCardBg = if (colors.isDark) colors.surface else colors.groupedCanvas

    LaunchedEffect(focusCommentId, comments, selectedTab, bookSourceCardData) {
        val targetId = focusCommentId ?: return@LaunchedEffect
        if (selectedTab != 0 || comments.isEmpty()) return@LaunchedEffect
        val idx = comments.indexOfFirst { it.optString("id") == targetId }
        if (idx >= 0) {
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
            .background(editorialBg)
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
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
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
            val currentIdea = ideaData?.idea
            val isOwnIdea = (target is DiscussionTarget.LocalIdea && localIdea != null) ||
                (target is DiscussionTarget.Idea && currentIdea?.own == true)
            val canDeleteIdea = (target is DiscussionTarget.LocalIdea && localIdea != null) ||
                (target is DiscussionTarget.Idea && currentIdea != null && (currentIdea.own || currentIdea.canDelete))
            val ideaMarkForMenu: ReaderMark? = when (target) {
                is DiscussionTarget.Idea -> currentIdea?.mark
                is DiscussionTarget.LocalIdea -> localIdea
                is DiscussionTarget.Review -> null
            }
            val showReviewMenu = target is DiscussionTarget.Review && rev != null && (rev.own || rev.canDelete)
            val showEditIdea = isOwnIdea && ideaMarkForMenu != null && onEditIdea != null
            val showShareIdea = isOwnIdea && ideaMarkForMenu != null && onShareIdea != null
            val showDeleteIdea = canDeleteIdea && ideaMarkForMenu != null && onDeleteIdea != null
            val showIdeaMenu = showEditIdea || showShareIdea || showDeleteIdea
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
                            if (showEditIdea) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.notes_edit_note),
                                    onClick = {
                                        menuExpanded = false
                                        onEditIdea?.invoke(ideaMarkForMenu)
                                    },
                                )
                            }
                            if (showShareIdea) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.action_share),
                                    onClick = {
                                        menuExpanded = false
                                        onShareIdea?.invoke(ideaMarkForMenu)
                                    },
                                )
                            }
                            if (showDeleteIdea) {
                                if (showEditIdea || showShareIdea) BookdockMenuDivider()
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
                    contentPadding = PaddingValues(bottom = 20.dp),
                ) {
                    item(key = "subject") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(top = 14.dp, bottom = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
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
                                    val effectiveBookVersionId = idea.mark.bookId?.takeIf { it.isNotBlank() }
                                        ?: target.bookVersionId?.takeIf { it.isNotBlank() }
                                    val jumpCfi = idea.mark.navigableCfi
                                    val jumpAvailable = canJumpToSource
                                        ?: (idea.located && effectiveBookVersionId != null && jumpCfi != null)
                                    IdeaSubjectContent(
                                        idea = idea,
                                        insetCardBg = insetCardBg,
                                        loadAvatarBytes = loadAvatarBytes,
                                        loadContentImage = loadContentImage,
                                        onOpenAuthor = onOpenAuthor,
                                        supportsJump = onJumpToSource != null,
                                        jumpAvailable = jumpAvailable && jumpCfi != null,
                                        onJumpClick = {
                                            if (jumpAvailable && jumpCfi != null) {
                                                onJumpToSource?.invoke(effectiveBookVersionId, jumpCfi, idea.mark.revisionId, target.workTitle)
                                            } else {
                                                onShowToast(jumpUnavailableMsg)
                                            }
                                        },
                                    )
                                }
                                is DiscussionTarget.LocalIdea -> localIdea?.let { mark ->
                                    val jumpCfi = mark.navigableCfi
                                    val jumpAvailable = (canJumpToSource ?: (mark.locationAvailable != false)) && jumpCfi != null
                                    LocalIdeaSubjectContent(
                                        mark = mark,
                                        store = localImages,
                                        insetCardBg = insetCardBg,
                                        supportsJump = onJumpToSource != null,
                                        jumpAvailable = jumpAvailable,
                                        onJumpClick = {
                                            if (jumpAvailable && jumpCfi != null) {
                                                onJumpToSource?.invoke(null, jumpCfi, mark.revisionId, null)
                                            } else {
                                                onShowToast(jumpUnavailableMsg)
                                            }
                                        },
                                    )
                                }
                            }
                            bookSourceCardData?.let { source ->
                                BookSourceCard(
                                    data = source,
                                    cardBg = insetCardBg,
                                    accountScopeKey = accountScopeKey,
                                    peekCover = peekCover,
                                    loadCover = loadCover,
                                    onClick = {
                                        onOpenBookDetail?.invoke(
                                            source.bookVersionId,
                                            if (source.hasConcreteTitle) source.title else null,
                                            source.sharedLibraryId,
                                            source.sharedLibraryBookId,
                                        )
                                    },
                                )
                            }
                        }
                    }

                    if (canComment) {
                        item(key = "tabs") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp)
                                        .padding(top = 14.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                                ) {
                                    DiscussionTabItem(
                                        label = stringResource(R.string.idea_comments_count_fmt, comments.size),
                                        selected = selectedTab == 0,
                                        onClick = { selectedTab = 0 },
                                    )
                                    DiscussionTabItem(
                                        label = stringResource(R.string.idea_likes_count_fmt, likers.size),
                                        selected = selectedTab == 1,
                                        onClick = { selectedTab = 1 },
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (liked) Color(0xFFFF3B30).copy(alpha = 0.10f) else insetCardBg)
                                            .clickable(enabled = !busy, role = Role.Button) {
                                                busy = true
                                                scope.launch {
                                                    val res = runAction(IdeaAction.Like(null, !liked))
                                                    busy = false
                                                    if (res.isSuccess) reload()
                                                    else res.exceptionOrNull()?.message?.let(onShowToast)
                                                }
                                            }
                                            .padding(horizontal = 11.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                            contentDescription = stringResource(R.string.action_like),
                                            tint = if (liked) Color(0xFFFF3B30) else colors.inkSecondary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = if (likeCount > 0) "$likeCount" else stringResource(R.string.action_like),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (liked) Color(0xFFFF3B30) else colors.inkSecondary,
                                        )
                                    }
                                }
                            }
                        }

                        if (selectedTab == 0) {
                            if (comments.isEmpty()) {
                                item(key = "empty-comments") {
                                    Text(
                                        text = stringResource(R.string.idea_no_comments),
                                        fontSize = 14.sp,
                                        color = colors.inkTertiary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                                    )
                                }
                            } else {
                                itemsIndexed(comments, key = { _, it -> it.optString("id") }) { index, comment ->
                                    val commentId = comment.optString("id")
                                    val isFocused = commentId == focusCommentId
                                    val isReply = !comment.isNull("parentId")
                                    val authorObj = comment.optJSONObject("author")
                                    val author = authorObj?.let(InteractionAuthor::fromJson)
                                    val body = comment.optString("body").takeUnless { comment.isNull("body") }
                                    val deletedAt = comment.optLong("deletedAt", 0L).takeIf { it > 0L }
                                    val replyToName = comment.optString("replyToName").takeUnless { comment.isNull("replyToName") || it.isBlank() }
                                    val cLiked = comment.optBoolean("liked", false)
                                    val cLikes = comment.optInt("likeCount", 0)
                                    val access = commentAccess(comment)
                                    val isHostAuthor = hostAuthorId != null && author?.id == hostAuthorId

                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        if (index > 0) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(
                                                    start = if (isReply) 86.dp else 58.dp,
                                                    end = 20.dp,
                                                ),
                                                thickness = 0.5.dp,
                                                color = colors.hairline,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(
                                                    if (isFocused) Modifier.background(colors.ink.copy(alpha = 0.05f))
                                                    else Modifier,
                                                )
                                                .padding(
                                                    start = if (isReply) 52.dp else 20.dp,
                                                    end = 20.dp,
                                                    top = 12.dp,
                                                    bottom = 12.dp,
                                                ),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            if (author != null) {
                                                Box(
                                                    modifier = Modifier
                                                        .padding(top = 1.dp)
                                                        .clickable { onOpenAuthor(author) },
                                                ) {
                                                    UserAvatarCircle(
                                                        name = author.name,
                                                        avatarKey = author.avatarKey,
                                                        size = if (isReply) 24.dp else 28.dp,
                                                        loadAvatarBytes = loadAvatarBytes,
                                                    )
                                                }
                                            }
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    if (author != null) {
                                                        Text(
                                                            text = author.name,
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = colors.ink,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.clickable { onOpenAuthor(author) },
                                                        )
                                                    }
                                                    if (isHostAuthor) {
                                                        Text(
                                                            text = stringResource(R.string.idea_author_badge),
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = colors.inkSecondary,
                                                            modifier = Modifier
                                                                .clip(CircleShape)
                                                                .background(insetCardBg)
                                                                .padding(horizontal = 6.dp, vertical = 1.5.dp),
                                                        )
                                                    }
                                                    Spacer(modifier = Modifier.weight(1f))
                                                    if (deletedAt == null && !body.isNullOrBlank()) {
                                                        Row(
                                                            modifier = Modifier
                                                                .combinedClickable(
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
                                                                )
                                                                .padding(vertical = 2.dp),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                        ) {
                                                            Icon(
                                                                imageVector = if (cLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                                                contentDescription = null,
                                                                tint = if (cLiked) Color(0xFFFF3B30) else colors.inkTertiary,
                                                                modifier = Modifier.size(13.5.dp),
                                                            )
                                                            if (cLikes > 0) {
                                                                Text(
                                                                    text = "$cLikes",
                                                                    fontSize = 11.sp,
                                                                    color = if (cLiked) Color(0xFFFF3B30) else colors.inkSecondary,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }

                                                if (deletedAt != null || body.isNullOrBlank()) {
                                                    Text(
                                                        text = stringResource(R.string.idea_comment_deleted),
                                                        fontSize = 14.sp,
                                                        color = colors.inkTertiary,
                                                    )
                                                } else {
                                                    if (!replyToName.isNullOrBlank()) {
                                                        Text(
                                                            text = stringResource(R.string.idea_reply_to_fmt, replyToName),
                                                            fontSize = 12.sp,
                                                            color = colors.inkSecondary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    SelectionContainer {
                                                        Text(
                                                            text = body,
                                                            fontSize = 14.5.sp,
                                                            lineHeight = 21.sp,
                                                            color = colors.ink,
                                                        )
                                                    }
                                                }

                                                Row(
                                                    modifier = Modifier.padding(top = 1.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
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
                                                    if (deletedAt == null && !body.isNullOrBlank()) {
                                                        Text(
                                                            text = stringResource(R.string.action_reply),
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            color = colors.inkSecondary,
                                                            modifier = Modifier
                                                                .clip(CircleShape)
                                                                .clickable {
                                                                    editingComment = null
                                                                    replyTarget = commentId to (author?.name ?: "")
                                                                    runCatching { composerFocusRequester.requestFocus() }
                                                                }
                                                                .padding(horizontal = 4.dp, vertical = 4.dp),
                                                        )
                                                        Spacer(modifier = Modifier.weight(1f))
                                                        Box(
                                                            modifier = Modifier
                                                                .size(28.dp)
                                                                .clip(CircleShape)
                                                                .clickable(role = Role.Button) {
                                                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                                                    cm?.setPrimaryClip(ClipData.newPlainText("comment", body))
                                                                    onShowToast(copiedMsg)
                                                                },
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Outlined.ContentCopy,
                                                                contentDescription = stringResource(R.string.action_copy),
                                                                tint = colors.inkTertiary,
                                                                modifier = Modifier.size(14.dp),
                                                            )
                                                        }
                                                        if (access.edit) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(28.dp)
                                                                    .clip(CircleShape)
                                                                    .clickable(role = Role.Button) {
                                                                        replyTarget = null
                                                                        editingComment = comment
                                                                        input = body
                                                                        runCatching { composerFocusRequester.requestFocus() }
                                                                    },
                                                                contentAlignment = Alignment.Center,
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Edit,
                                                                    contentDescription = stringResource(R.string.resource_edit),
                                                                    tint = colors.inkTertiary,
                                                                    modifier = Modifier.size(14.dp),
                                                                )
                                                            }
                                                        }
                                                        if (access.delete) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(28.dp)
                                                                    .clip(CircleShape)
                                                                    .clickable(role = Role.Button) {
                                                                        deletingComment = commentId
                                                                    },
                                                                contentAlignment = Alignment.Center,
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Outlined.Delete,
                                                                    contentDescription = stringResource(R.string.action_delete),
                                                                    tint = colors.destructive,
                                                                    modifier = Modifier.size(14.dp),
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
                        } else {
                            if (likers.isEmpty()) {
                                item(key = "empty-likes") {
                                    Text(
                                        text = stringResource(R.string.idea_no_likes),
                                        fontSize = 14.sp,
                                        color = colors.inkTertiary,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                                    )
                                }
                            } else {
                                itemsIndexed(likers, key = { _, it -> it.id }) { idx, liker ->
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        if (idx > 0) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(start = 64.dp, end = 20.dp),
                                                thickness = 0.5.dp,
                                                color = colors.hairline,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onOpenAuthor(liker) }
                                                .padding(horizontal = 20.dp, vertical = 11.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                                                modifier = Modifier.weight(1f),
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                                contentDescription = null,
                                                tint = colors.inkTertiary,
                                                modifier = Modifier.size(16.dp),
                                            )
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
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) {
                                            if (editingComment != null) input = ""
                                            replyTarget = null
                                            editingComment = null
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.action_cancel),
                                        tint = colors.inkTertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(app.bookdock.android.ui.components.ContinuousRoundedCornerShape(20.dp))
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
                                    maxLines = 4,
                                    textStyle = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = colors.ink),
                                    cursorBrush = SolidColor(colors.ink),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(composerFocusRequester),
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
                                    imageVector = if (editingComment != null) Icons.Outlined.Check else Icons.AutoMirrored.Outlined.Send,
                                    contentDescription = stringResource(if (editingComment != null) R.string.action_save else R.string.action_send),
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
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { deletingComment = null },
                trailingText = stringResource(R.string.action_delete),
                onTrailingClick = {
                    deletingComment = null
                    busy = true
                    scope.launch {
                        val res = runAction(IdeaAction.Delete(commentId))
                        busy = false
                        if (res.isSuccess) reload()
                        else res.exceptionOrNull()?.message?.let(onShowToast)
                    }
                },
                trailingDestructive = true,
            )
        }
    }

    if (confirmingDeleteSubject) {
        val ideaToDelete: ReaderMark? = when (target) {
            is DiscussionTarget.Idea -> ideaData?.idea?.takeIf { it.own || it.canDelete }?.mark
            is DiscussionTarget.LocalIdea -> localIdea
            is DiscussionTarget.Review -> null
        }
        if (target is DiscussionTarget.Review) {
            BookdockDialog(
                onDismissRequest = { confirmingDeleteSubject = false },
                title = stringResource(R.string.review_delete_title),
            ) {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { confirmingDeleteSubject = false },
                    trailingText = stringResource(R.string.action_delete),
                    onTrailingClick = {
                        confirmingDeleteSubject = false
                        busy = true
                        scope.launch {
                            val res = deleteReview(target.id)
                            busy = false
                            if (res.isSuccess) onBack()
                            else res.exceptionOrNull()?.message?.let(onShowToast)
                        }
                    },
                    trailingDestructive = true,
                )
            }
        } else if (ideaToDelete != null && onDeleteIdea != null) {
            BookdockDialog(
                onDismissRequest = { confirmingDeleteSubject = false },
                title = stringResource(R.string.archive_delete_notes_confirm_fmt, 1),
            ) {
                BookdockDialogActionRow(
                    leadingText = stringResource(R.string.action_cancel),
                    onLeadingClick = { confirmingDeleteSubject = false },
                    trailingText = stringResource(R.string.action_delete),
                    onTrailingClick = {
                        confirmingDeleteSubject = false
                        onDeleteIdea(ideaToDelete)
                    },
                    trailingDestructive = true,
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
private fun DiscussionTabItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Column(
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.ink else colors.inkSecondary,
        )
        Box(
            modifier = Modifier
                .width(18.dp)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(if (selected) colors.ink else Color.Transparent),
        )
    }
}

@Composable
private fun IdeaSubjectContent(
    idea: app.bookdock.android.data.server.ReaderIdea,
    insetCardBg: Color,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadContentImage: suspend (String) -> ByteArray?,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    supportsJump: Boolean = false,
    jumpAvailable: Boolean = false,
    onJumpClick: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val author = InteractionAuthor(id = idea.authorId.orEmpty(), name = idea.author, avatarKey = idea.avatar)
    Row(
        modifier = Modifier.clickable(enabled = !idea.authorId.isNullOrBlank()) { onOpenAuthor(author) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        UserAvatarCircle(
            name = idea.author,
            avatarKey = idea.avatar,
            size = 38.dp,
            loadAvatarBytes = loadAvatarBytes,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(idea.author, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                if (idea.own) {
                    Text(
                        text = stringResource(R.string.idea_me_badge),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(insetCardBg)
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                }
                if (idea.mark.visibility == ReaderVisibility.PRIVATE) {
                    Icon(Icons.Outlined.Lock, null, tint = colors.inkSecondary, modifier = Modifier.size(12.dp))
                }
            }
            idea.mark.createdAt?.let {
                val rel = formatRelativeIdeaTime(it, discussion = true)
                val edited = idea.mark.updatedAt != null && idea.mark.updatedAt != it
                val editedLabel = stringResource(R.string.idea_edited_label)
                Text(
                    text = if (edited) "$rel · $editedLabel" else rel,
                    fontSize = 12.sp,
                    color = colors.inkTertiary,
                )
            }
        }
    }
    if (!idea.mark.note.isNullOrBlank()) {
        SelectionContainer {
            Text(
                text = idea.mark.note.orEmpty(),
                fontSize = 16.sp,
                lineHeight = 25.sp,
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
    if (idea.mark.text.isNotBlank()) {
        IdeaQuoteCard(
            quote = idea.mark.text.trim(),
            chapter = idea.mark.chapter,
            cardBg = insetCardBg,
            supportsJump = supportsJump,
            jumpAvailable = jumpAvailable,
            onJumpClick = onJumpClick,
        )
    }
}

@Composable
private fun LocalIdeaSubjectContent(
    mark: ReaderMark,
    store: IdeaImages?,
    insetCardBg: Color,
    supportsJump: Boolean = false,
    jumpAvailable: Boolean = false,
    onJumpClick: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    mark.createdAt?.let {
        val rel = formatRelativeIdeaTime(it, discussion = true)
        val edited = mark.updatedAt != null && mark.updatedAt != it
        val editedLabel = stringResource(R.string.idea_edited_label)
        Text(
            text = if (edited) "$rel · $editedLabel" else rel,
            fontSize = 12.sp,
            color = colors.inkTertiary,
        )
    }
    if (!mark.note.isNullOrBlank()) {
        SelectionContainer {
            Text(
                text = mark.note.orEmpty(),
                fontSize = 16.sp,
                lineHeight = 25.sp,
                color = colors.ink,
            )
        }
    }
    if (store != null) IdeaStrip(store, mark.images, size = 96)
    if (mark.text.isNotBlank()) {
        IdeaQuoteCard(
            quote = mark.text.trim(),
            chapter = mark.chapter,
            cardBg = insetCardBg,
            supportsJump = supportsJump,
            jumpAvailable = jumpAvailable,
            onJumpClick = onJumpClick,
        )
    }
}

@Composable
private fun IdeaQuoteCard(
    quote: String,
    chapter: String?,
    cardBg: Color,
    supportsJump: Boolean,
    jumpAvailable: Boolean,
    onJumpClick: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    val cleanChapter = chapter?.trim()?.takeIf { it.isNotEmpty() }
    val jumpDesc = stringResource(R.string.notes_jump_to_text)
    val shortSourceLabel = stringResource(R.string.discussion_jump_source)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (supportsJump && !jumpAvailable) 0.68f else 1f)
            .clip(RoundedCornerShape(12.dp))
            .background(cardBg)
            .then(
                if (supportsJump && onJumpClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = jumpDesc,
                        onClick = onJumpClick,
                    )
                } else Modifier,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = quote,
            fontSize = 14.sp,
            lineHeight = 21.sp,
            color = colors.inkSecondary,
        )
        if (cleanChapter != null || supportsJump) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (cleanChapter != null) {
                    Text(
                        text = cleanChapter,
                        fontSize = 12.sp,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (supportsJump) {
                    if (jumpAvailable) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = shortSourceLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.discussion_location_unavailable),
                            fontSize = 12.sp,
                            color = colors.inkTertiary,
                        )
                    }
                }
            }
        }
    }
}

private data class BookSourceCardData(
    val bookVersionId: String,
    val title: String,
    val hasConcreteTitle: Boolean,
    val author: String?,
    val sharedLibraryId: String?,
    val sharedLibraryBookId: String?,
    val bookItem: LibraryBookItem,
)

@Composable
private fun BookSourceCard(
    data: BookSourceCardData,
    cardBg: Color,
    accountScopeKey: String?,
    peekCover: CoverPeek?,
    loadCover: CoverLoad?,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val coverIdentity = data.bookItem.coverIdentity(accountScopeKey)
    var coverLoadFinished by remember(coverIdentity, data.hasConcreteTitle) {
        mutableStateOf(!data.hasConcreteTitle || !data.bookItem.hasConfirmedCover)
    }
    var coverBytes by remember(coverIdentity) {
        mutableStateOf(
            if (data.hasConcreteTitle && peekCover != null) peekCover(data.bookItem, CoverTier.SMALL) else null,
        )
    }
    LaunchedEffect(coverIdentity, data.hasConcreteTitle) {
        if (data.hasConcreteTitle && coverBytes == null && loadCover != null) {
            coverBytes = runCatching { loadCover(data.bookItem, CoverTier.SMALL) }.getOrNull()
        }
        coverLoadFinished = true
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cardBg)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (data.hasConcreteTitle) {
            BookCoverView(
                title = data.title,
                author = data.author,
                format = data.bookItem.format,
                paletteSeed = data.bookItem.paletteSeed,
                customPaletteId = data.bookItem.customPaletteId,
                coverBytes = coverBytes,
                displayMode = CoverDisplayMode.CROP_2X3,
                compact = true,
                tier = CoverTier.SMALL,
                coverIdentity = coverIdentity,
                showQuietPlaceholder = data.bookItem.hasConfirmedCover && !coverLoadFinished,
                modifier = Modifier
                    .width(28.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(4.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(colors.surfaceMuted),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Book,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = data.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!data.author.isNullOrBlank()) {
                Text(
                    text = data.author,
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}
