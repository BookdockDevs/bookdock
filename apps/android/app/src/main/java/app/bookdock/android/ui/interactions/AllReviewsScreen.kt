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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.InstanceReview
import app.bookdock.android.model.InstanceReviewContext
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.ReviewDraft
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

private enum class ReviewSortOption(val labelRes: Int) {
    NEWEST(R.string.review_sort_newest),
    OLDEST(R.string.review_sort_oldest),
    HIGHEST(R.string.review_sort_highest),
    LOWEST(R.string.review_sort_lowest),
}

/**
 * Full list of server reviews for a book mirroring iOS `AllReviewsView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllReviewsScreen(
    bookVersionId: String,
    initialContext: InstanceReviewContext?,
    sharedLibraryId: String? = null,
    sharedLibraryBookId: String? = null,
    loadContext: suspend (String, Boolean) -> Result<InstanceReviewContext>,
    loadWorkContext: (suspend (String, String, Boolean) -> Result<InstanceReviewContext>)? = null,
    saveReview: suspend (String, InstanceReview?, ReviewDraft) -> Result<InstanceReview>,
    deleteReview: suspend (String) -> Result<Unit>,
    toggleLike: suspend (String, Boolean) -> Result<Unit>,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadContentImage: suspend (String) -> ByteArray?,
    onUploadReviewImage: (suspend (bookVersionId: String, draftId: String, targetId: String?, file: java.io.File, fileName: String, mimeType: String) -> Result<String>)? = null,
    onCancelReviewDraft: (suspend (draftId: String) -> Unit)? = null,
    onOpenDiscussion: (String) -> Unit,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val errorContext = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()

    var context by remember(bookVersionId) { mutableStateOf(initialContext) }
    var filterTab by remember { mutableIntStateOf(0) } // 0 = all, 1 = mine
    var sortOption by remember { mutableStateOf(ReviewSortOption.NEWEST) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var loading by remember(bookVersionId) { mutableStateOf(initialContext == null) }
    var refreshing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var editorMode by remember { mutableStateOf<ReviewEditorMode.Server?>(null) }
    var deleting by remember { mutableStateOf<InstanceReview?>(null) }

    fun reload(force: Boolean, userInitiated: Boolean = false) {
        scope.launch {
            if (userInitiated) refreshing = true else if (context == null) loading = true
            val res = if (sharedLibraryId != null && sharedLibraryBookId != null && loadWorkContext != null) {
                loadWorkContext(sharedLibraryId, sharedLibraryBookId, force)
            } else {
                loadContext(bookVersionId, force)
            }
            loading = false
            refreshing = false
            res.onSuccess {
                context = it
                errorMessage = null
                if (it.own == null && filterTab == 1) filterTab = 0
            }.onFailure {
                if (it is app.bookdock.android.data.server.ServerException && (it.deniesAccess || it.isPermissionOrMissing)) context = null
                val message = errorContext.loadFailureMessage(it)
                if (context == null) errorMessage = message else if (userInitiated) onShowToast(message)
            }
        }
    }

    LaunchedEffect(bookVersionId) { reload(force = false) }

    val combined = remember(context) {
        val ctx = context ?: return@remember emptyList()
        val list = ctx.reviews.toMutableList()
        ctx.own?.let { own -> if (list.none { it.id == own.id }) list.add(0, own) }
        list
    }
    val filtered = remember(combined, context?.own, filterTab, sortOption) {
        val base = if (filterTab == 1) listOfNotNull(context?.own) else combined
        when (sortOption) {
            ReviewSortOption.NEWEST -> base.sortedWith(compareByDescending<InstanceReview> { it.createdAt }.thenBy { it.id })
            ReviewSortOption.OLDEST -> base.sortedWith(compareBy<InstanceReview> { it.createdAt }.thenBy { it.id })
            ReviewSortOption.HIGHEST -> base.sortedWith(compareByDescending<InstanceReview> { it.rating ?: 0.0 }.thenByDescending { it.createdAt }.thenBy { it.id })
            ReviewSortOption.LOWEST -> base.sortedWith(compareBy<InstanceReview> { it.rating ?: 0.0 }.thenByDescending { it.createdAt }.thenBy { it.id })
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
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
                text = stringResource(R.string.review_all_title),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            val ctx = context
            if (ctx != null && ctx.composer.eligible && !ctx.composer.bookVersionId.isNullOrBlank()) {
                val versionId = ctx.composer.bookVersionId
                Text(
                    text = stringResource(if (ctx.own != null) R.string.review_edit else R.string.review_write),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            editorMode = ReviewEditorMode.Server(versionId, ctx.composer, ctx.own)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            } else {
                Spacer(modifier = Modifier.size(40.dp))
            }
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { reload(force = true, userInitiated = true) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                context?.summary?.takeIf { it.count > 0 }?.let { summary ->
                    item(key = "summary") { RatingDistributionView(summary = summary) }
                }

                item(key = "filter-bar") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (context?.own != null) {
                            BookdockSegmentedControl(
                                options = listOf(
                                    stringResource(R.string.review_filter_all),
                                    stringResource(R.string.review_filter_mine),
                                ),
                                selectedIndex = filterTab,
                                onSelect = { filterTab = it },
                                modifier = Modifier.size(width = 160.dp, height = 34.dp),
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.review_count_fmt, combined.size),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Box {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.surface)
                                    .clickable(role = Role.Button) { sortMenuOpen = true }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Outlined.SwapVert, null, tint = colors.inkSecondary, modifier = Modifier.size(14.dp))
                                Text(
                                    text = stringResource(sortOption.labelRes),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.inkSecondary,
                                )
                            }
                            BookdockPopupMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                                ReviewSortOption.entries.forEach { option ->
                                    BookdockMenuItem(
                                        text = stringResource(option.labelRes),
                                        selected = sortOption == option,
                                        onClick = {
                                            sortOption = option
                                            sortMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                when {
                    context == null && loading -> {
                        item(key = "loading") { BookdockSkeleton(SkeletonLayout.ACTIVITY) }
                    }
                    context == null && errorMessage != null -> {
                        item(key = "error") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(errorMessage.orEmpty(), fontSize = 14.sp, color = colors.inkSecondary, textAlign = TextAlign.Center)
                                BookdockPillButton(onClick = { reload(force = true) }) {
                                    Text(stringResource(R.string.action_retry))
                                }
                            }
                        }
                    }
                    filtered.isEmpty() -> {
                        item(key = "empty") {
                            Text(
                                text = stringResource(R.string.review_empty),
                                fontSize = 14.sp,
                                color = colors.inkTertiary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            )
                        }
                    }
                    else -> {
                        items(filtered, key = { it.id }) { review ->
                            val ctx = context
                            ReviewSummaryCard(
                                review = review,
                                canEdit = review.own && !ctx?.composer?.bookVersionId.isNullOrBlank(),
                                loadAvatarBytes = loadAvatarBytes,
                                onOpenAuthor = onOpenAuthor,
                                onOpenDiscussion = { onOpenDiscussion(review.id) },
                                onEdit = {
                                    val versionId = ctx?.composer?.bookVersionId ?: return@ReviewSummaryCard
                                    editorMode = ReviewEditorMode.Server(versionId, ctx.composer, review)
                                },
                                onDelete = { deleting = review },
                                onToggleLike = {
                                    scope.launch {
                                        toggleLike(review.id, !review.liked)
                                            .onSuccess { reload(force = true) }
                                            .onFailure { it.message?.let(onShowToast) }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    editorMode?.let { mode ->
        BookReviewEditorSheet(
            mode = mode,
            onSave = { draft ->
                saveReview(mode.bookVersionId, mode.existing, draft).map {
                    reload(force = true)
                }
            },
            onUploadImage = onUploadReviewImage?.let { uploader ->
                { draftId, targetId, file, fileName, mimeType ->
                    uploader(mode.bookVersionId, draftId, targetId, file, fileName, mimeType)
                }
            },
            onCancelDraft = onCancelReviewDraft,
            loadContentImage = loadContentImage,
            onDismiss = { editorMode = null },
        )
    }

    deleting?.let { target ->
        BookdockDialog(
            onDismissRequest = { deleting = null },
            title = stringResource(R.string.review_delete_title),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    deleting = null
                    scope.launch {
                        deleteReview(target.id)
                            .onSuccess { reload(force = true) }
                            .onFailure { it.message?.let(onShowToast) }
                    }
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { deleting = null },
            )
        }
    }
}
