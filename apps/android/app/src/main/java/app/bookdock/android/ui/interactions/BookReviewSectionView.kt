package app.bookdock.android.ui.interactions

import app.bookdock.android.ui.components.BookdockSkeleton
import app.bookdock.android.ui.components.SkeletonLayout
import app.bookdock.android.ui.loadFailureMessage
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.DeviceBookReview
import app.bookdock.android.model.InstanceReview
import app.bookdock.android.model.InstanceReviewContext
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReviewBodyFormat
import app.bookdock.android.model.ReviewDraft
import app.bookdock.android.model.markdownPlainTextExcerpt
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Locale
import kotlinx.coroutines.launch

data class BookReviewMenuState(
    val canCompose: Boolean = false,
    val hasOwnReview: Boolean = false,
)

/**
 * Per-book review section rendered on `BookDetailScreen`, mirroring iOS `BookReviewSectionView`.
 */
@Composable
fun BookReviewSectionView(
    book: LibraryBookItem,
    isConnected: Boolean,
    modifier: Modifier = Modifier,
    hideWhenEmpty: Boolean = true,
    composeRequestId: Int = 0,
    loadDeviceReview: (bookId: String) -> DeviceBookReview?,
    saveDeviceReview: (bookId: String, draft: ReviewDraft?, expected: DeviceBookReview?) -> Result<DeviceBookReview?>,
    loadServerContext: suspend (bookVersionId: String, force: Boolean) -> Result<InstanceReviewContext>,
    loadServerWorkContext: (suspend (libraryId: String, libraryBookId: String, force: Boolean) -> Result<InstanceReviewContext>)? = null,
    peekServerContext: ((bookVersionId: String) -> InstanceReviewContext?)? = null,
    peekServerWorkContext: ((libraryId: String, libraryBookId: String) -> InstanceReviewContext?)? = null,
    saveServerReview: suspend (bookVersionId: String, existing: InstanceReview?, draft: ReviewDraft) -> Result<InstanceReview>,
    deleteServerReview: suspend (reviewId: String) -> Result<Unit>,
    toggleServerLike: suspend (reviewId: String, liked: Boolean) -> Result<Unit>,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadContentImage: suspend (String) -> ByteArray?,
    onUploadReviewImage: (suspend (bookVersionId: String, draftId: String, targetId: String?, file: java.io.File, fileName: String, mimeType: String) -> Result<String>)? = null,
    onCancelReviewDraft: (suspend (draftId: String) -> Unit)? = null,
    onOpenAllReviews: (InstanceReviewContext) -> Unit,
    onOpenReviewDiscussion: (String) -> Unit,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onShowToast: (String) -> Unit,
    onMenuStateChange: (BookReviewMenuState) -> Unit = {},
) {
    val errorContext = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    val bookKey = book.stableId

    val detailCardColor = if (colors.isDark) colors.surface else colors.groupedCanvas
    var deviceReview by remember(bookKey) {
        mutableStateOf(if (book is LibraryBookItem.Device) loadDeviceReview(book.book.id) else null)
    }
    var serverContext by remember(bookKey, isConnected) {
        mutableStateOf(
            if (isConnected && book is LibraryBookItem.Server) {
                val libId = book.book.sharedLibraryId
                val workId = book.book.libraryBookId
                if (libId != null && workId != null && peekServerWorkContext != null) {
                    peekServerWorkContext(libId, workId)
                } else {
                    peekServerContext?.invoke(book.book.id)
                }
            } else {
                null
            },
        )
    }
    var loading by remember(bookKey, isConnected) { mutableStateOf(isConnected && book is LibraryBookItem.Server && serverContext == null) }
    var errorMessage by remember(bookKey) { mutableStateOf<String?>(null) }
    var editorMode by remember(bookKey) { mutableStateOf<ReviewEditorMode?>(null) }
    var deletingDevice by remember(bookKey) { mutableStateOf(false) }
    var deletingServer by remember(bookKey) { mutableStateOf<InstanceReview?>(null) }

    fun reportActionError(error: Throwable) {
        onShowToast(errorContext.loadFailureMessage(error, R.string.toc_rule_operation_failed))
    }

    fun reload(force: Boolean = false) {
        errorMessage = null
        when (book) {
            is LibraryBookItem.Device -> {
                deviceReview = loadDeviceReview(book.book.id)
            }
            is LibraryBookItem.Server -> {
                if (!isConnected) {
                    serverContext = null
                    return
                }
                loading = serverContext == null
                scope.launch {
                    val sharedLibId = book.book.sharedLibraryId
                    val sharedWorkId = book.book.libraryBookId
                    val res = if (sharedLibId != null && sharedWorkId != null && loadServerWorkContext != null) {
                        loadServerWorkContext(sharedLibId, sharedWorkId, force)
                    } else {
                        loadServerContext(book.book.id, force)
                    }
                    loading = false
                    res.onSuccess { serverContext = it }
                        .onFailure {
                            if (it is app.bookdock.android.data.server.ServerException && (it.deniesAccess || it.isPermissionOrMissing)) serverContext = null
                            if (serverContext == null) errorMessage = errorContext.loadFailureMessage(it)
                        }
                }
            }
        }
    }

    LaunchedEffect(bookKey, isConnected) { reload(force = false) }

    val menuState = when (book) {
        is LibraryBookItem.Device -> BookReviewMenuState(canCompose = true, hasOwnReview = deviceReview != null)
        is LibraryBookItem.Server -> {
            val ctx = serverContext
            val can = isConnected && ctx?.composer?.eligible == true && !ctx.composer.bookVersionId.isNullOrBlank()
            BookReviewMenuState(canCompose = can, hasOwnReview = ctx?.own != null)
        }
    }
    LaunchedEffect(menuState) { onMenuStateChange(menuState) }

    LaunchedEffect(composeRequestId) {
        if (composeRequestId <= 0) return@LaunchedEffect
        when (book) {
            is LibraryBookItem.Device -> editorMode = ReviewEditorMode.Device(deviceReview)
            is LibraryBookItem.Server -> {
                val ctx = serverContext ?: return@LaunchedEffect
                val versionId = ctx.composer.bookVersionId ?: return@LaunchedEffect
                if (isConnected && ctx.composer.eligible) {
                    editorMode = ReviewEditorMode.Server(versionId, ctx.composer, ctx.own)
                }
            }
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (book) {
            is LibraryBookItem.Device -> {
                val review = deviceReview
                if (review != null) {
                    Text(
                        text = stringResource(R.string.review_section_title),
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = BookdockShapeTokens.card,
                        color = detailCardColor,
                        contentColor = colors.ink,
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val r = review.rating
                                if (r != null) {
                                    StarRatingView(rating = r, starSize = 14.dp)
                                    Text(
                                        text = String.format(Locale.US, "%.1f", r),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.inkSecondary,
                                    )
                                } else {
                                    Text(
                                        text = stringResource(R.string.review_private),
                                        fontSize = 12.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                                Spacer(modifier = Modifier.weight(1f))
                                Text(
                                    text = stringResource(R.string.resource_edit),
                                    fontSize = 12.5.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier
                                        .clickable(role = Role.Button) { editorMode = ReviewEditorMode.Device(review) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                                Text(
                                    text = stringResource(R.string.action_delete),
                                    fontSize = 12.5.sp,
                                    color = colors.destructive,
                                    modifier = Modifier
                                        .clickable(role = Role.Button) { deletingDevice = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                            if (review.title.isNotEmpty()) {
                                Text(
                                    text = review.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                )
                            }
                            val trimmed = review.body.trim()
                            if (trimmed.isNotEmpty()) {
                                if (review.bodyFormat == ReviewBodyFormat.MARKDOWN) {
                                    MarkdownBlockView(content = review.body, fontSize = 14.5.sp)
                                } else {
                                    Text(
                                        text = trimmed,
                                        fontSize = 14.5.sp,
                                        lineHeight = 22.sp,
                                        color = colors.inkSecondary,
                                    )
                                }
                            }
                        }
                    }
                } else if (!hideWhenEmpty) {
                    Text(
                        text = stringResource(R.string.review_section_title),
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                    )
                    EmptyReviewCard(
                        actionLabel = stringResource(R.string.review_write),
                        containerColor = detailCardColor,
                        onAction = { editorMode = ReviewEditorMode.Device(null) },
                    )
                }
            }

            is LibraryBookItem.Server -> {
                val ctx = serverContext
                val own = ctx?.own
                val allVisible = remember(ctx) {
                    if (ctx == null) emptyList()
                    else {
                        val list = ctx.reviews.toMutableList()
                        if (own != null && list.none { it.id == own.id }) list.add(0, own)
                        list
                    }
                }
                val featured = remember(allVisible, own) { pickFeaturedReview(allVisible, own) }
                val summary = ctx?.summary
                val canWriteOwn = ctx != null && isConnected && ctx.composer.eligible &&
                    !ctx.composer.bookVersionId.isNullOrBlank() && own == null
                val hasReviews = featured != null || (summary?.count ?: 0) > 0

                if (loading && ctx == null) BookdockSkeleton(SkeletonLayout.REVIEW)
                if (hasReviews || (!hideWhenEmpty && !loading && errorMessage == null)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (allVisible.size > 1 && ctx != null) {
                            Row(
                                modifier = Modifier
                                    .clickable(role = Role.Button) { onOpenAllReviews(ctx) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.review_section_title),
                                    fontSize = 20.sp,
                                    lineHeight = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.ink,
                                )
                                Text(
                                    text = "${allVisible.size}",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        } else {
                            Text(
                                text = stringResource(R.string.review_section_title),
                                fontSize = 20.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.ink,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (featured != null && canWriteOwn) {
                            val versionId = ctx.composer.bookVersionId
                            Text(
                                text = stringResource(R.string.review_write),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceMuted)
                                    .clickable(role = Role.Button) {
                                        editorMode = ReviewEditorMode.Server(versionId, ctx.composer, null)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }

                    if (summary != null && summary.count > 0) {
                        RatingDistributionView(
                            summary = summary,
                            containerColor = detailCardColor,
                            showBorder = false,
                        )
                    }

                    if (featured != null && ctx != null) {
                        ReviewSummaryCard(
                            review = featured,
                            canEdit = featured.own && !ctx.composer.bookVersionId.isNullOrBlank(),
                            containerColor = detailCardColor,
                            showBorder = false,
                            loadAvatarBytes = loadAvatarBytes,
                            onOpenAuthor = onOpenAuthor,
                            onOpenDiscussion = { onOpenReviewDiscussion(featured.id) },
                            onEdit = {
                                val versionId = ctx.composer.bookVersionId ?: return@ReviewSummaryCard
                                editorMode = ReviewEditorMode.Server(versionId, ctx.composer, featured)
                            },
                            onDelete = { deletingServer = featured },
                            onToggleLike = {
                                scope.launch {
                                    toggleServerLike(featured.id, !featured.liked)
                                        .onSuccess { reload(force = true) }
                                        .onFailure(::reportActionError)
                                }
                            },
                        )
                    } else if (!hideWhenEmpty && !loading && errorMessage == null) {
                        EmptyReviewCard(
                            actionLabel = if (canWriteOwn) stringResource(R.string.review_write) else null,
                            containerColor = detailCardColor,
                            onAction = {
                                val versionId = ctx?.composer?.bookVersionId ?: return@EmptyReviewCard
                                editorMode = ReviewEditorMode.Server(versionId, ctx.composer, null)
                            },
                        )
                    }
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = errorMessage.orEmpty(),
                    fontSize = 12.sp,
                    color = colors.destructive,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.action_retry),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier.clickable(role = Role.Button) { reload(force = true) },
                )
            }
        }
    }

    editorMode?.let { mode ->
        BookReviewEditorSheet(
            mode = mode,
            onSave = { draft ->
                when (mode) {
                    is ReviewEditorMode.Device -> {
                        val id = (book as LibraryBookItem.Device).book.id
                        saveDeviceReview(id, draft, mode.existing).map { saved ->
                            deviceReview = saved
                        }
                    }
                    is ReviewEditorMode.Server -> {
                        saveServerReview(mode.bookVersionId, mode.existing, draft).map {
                            reload(force = true)
                        }
                    }
                }
            },
            onUploadImage = if (mode is ReviewEditorMode.Server && onUploadReviewImage != null) {
                { draftId, targetId, file, fileName, mimeType ->
                    onUploadReviewImage(mode.bookVersionId, draftId, targetId, file, fileName, mimeType)
                }
            } else null,
            onCancelDraft = onCancelReviewDraft,
            loadContentImage = loadContentImage,
            onDismiss = { editorMode = null },
        )
    }

    if (deletingDevice && book is LibraryBookItem.Device) {
        BookdockDialog(
            onDismissRequest = { deletingDevice = false },
            title = stringResource(R.string.review_delete_title),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    deletingDevice = false
                    saveDeviceReview(book.book.id, null, deviceReview)
                        .onSuccess { deviceReview = null }
                        .onFailure(::reportActionError)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { deletingDevice = false },
            )
        }
    }

    deletingServer?.let { target ->
        BookdockDialog(
            onDismissRequest = { deletingServer = null },
            title = stringResource(R.string.review_delete_title),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    deletingServer = null
                    scope.launch {
                        deleteServerReview(target.id)
                            .onSuccess { reload(force = true) }
                            .onFailure(::reportActionError)
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { deletingServer = null },
            )
        }
    }
}

@Composable
internal fun ReviewSummaryCard(
    review: InstanceReview,
    canEdit: Boolean,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onOpenDiscussion: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleLike: () -> Unit,
    containerColor: Color = BookdockTheme.colors.surface,
    showBorder: Boolean = true,
) {
    val colors = BookdockTheme.colors
    var menuOpen by remember { mutableStateOf(false) }
    val excerpt = remember(review.body, review.bodyFormat) {
        review.body?.let { markdownPlainTextExcerpt(it, review.bodyFormat, 220) }.orEmpty()
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = BookdockShapeTokens.card,
        color = containerColor,
        contentColor = colors.ink,
        border = if (showBorder) androidx.compose.foundation.BorderStroke(0.5.dp, colors.cardBorder) else null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.clickable { onOpenAuthor(review.author) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    UserAvatarCircle(
                        name = review.author.name,
                        avatarKey = review.author.avatarKey,
                        size = 32.dp,
                        loadAvatarBytes = loadAvatarBytes,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = review.author.name,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (review.own) {
                                Text(
                                    text = stringResource(R.string.review_badge_me),
                                    fontSize = 10.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceMuted)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                            if (review.visibility == ReaderVisibility.PRIVATE) {
                                Icon(Icons.Outlined.Lock, null, tint = colors.inkSecondary, modifier = Modifier.size(11.dp))
                            }
                        }
                        if (review.createdAt > 0L) {
                            Text(
                                text = formatRelativeIdeaTime(review.createdAt, discussion = false),
                                fontSize = 11.sp,
                                color = colors.inkTertiary,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                review.rating?.let { StarRatingView(rating = it, starSize = 12.dp) }
                if (canEdit || review.canDelete) {
                    Box {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { menuOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.MoreHoriz, null, tint = colors.inkSecondary, modifier = Modifier.size(16.dp))
                        }
                        BookdockPopupMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (canEdit) {
                                BookdockMenuItem(text = stringResource(R.string.resource_edit), onClick = { menuOpen = false; onEdit() })
                            }
                            if (review.canDelete) {
                                BookdockMenuItem(text = stringResource(R.string.action_delete), destructive = true, onClick = { menuOpen = false; onDelete() })
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onOpenDiscussion),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!review.title.isNullOrBlank()) {
                    Text(
                        text = review.title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                    )
                }
                if (excerpt.isNotEmpty()) {
                    Text(
                        text = excerpt,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                        color = colors.inkSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (review.visibility == ReaderVisibility.SHARED) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.clickable(role = Role.Button, onClick = onToggleLike),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (review.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = null,
                            tint = if (review.liked) Color(0xFFFF3B30) else colors.inkSecondary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text("${review.likeCount}", fontSize = 12.sp, color = colors.inkSecondary)
                    }
                    Row(
                        modifier = Modifier.clickable(role = Role.Button, onClick = onOpenDiscussion),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Outlined.ChatBubbleOutline, null, tint = colors.inkSecondary, modifier = Modifier.size(14.dp))
                        Text("${review.commentCount}", fontSize = 12.sp, color = colors.inkSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyReviewCard(
    actionLabel: String?,
    containerColor: Color = BookdockTheme.colors.surface,
    onAction: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = BookdockShapeTokens.card,
        color = containerColor,
        contentColor = colors.ink,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.review_empty_prompt),
                fontSize = 14.sp,
                color = colors.inkSecondary,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                Text(
                    text = actionLabel,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.surfaceMuted)
                        .clickable(role = Role.Button, onClick = onAction)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

private fun pickFeaturedReview(reviews: List<InstanceReview>, own: InstanceReview?): InstanceReview? {
    if (reviews.isEmpty()) return null
    if (own != null && !own.body.isNullOrBlank()) return own
    val withBody = reviews.filter { !it.body.isNullOrBlank() }
    val best = withBody.maxWithOrNull(compareBy<InstanceReview> { it.likeCount }.thenBy { it.createdAt })
    return best ?: own ?: reviews.first()
}
