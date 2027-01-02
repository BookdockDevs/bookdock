package app.bookdock.android.ui.interactions

import app.bookdock.android.ui.loadFailureMessage
import androidx.compose.ui.platform.LocalContext
import app.bookdock.android.ui.components.BookdockDelayedLoading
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.InteractionPage
import app.bookdock.android.model.ReaderNotification
import app.bookdock.android.model.ReaderNotificationTarget
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPillButton
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

/**
 * Notifications inbox mirroring iOS `NotificationsView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    unreadCount: Int,
    loadPage: suspend (page: Int, unreadOnly: Boolean, force: Boolean) -> Result<InteractionPage<ReaderNotification>>,
    peekCache: (unreadOnly: Boolean) -> InteractionPage<ReaderNotification>?,
    resolveTarget: suspend (String) -> Result<ReaderNotificationTarget>,
    setRead: suspend (id: String, read: Boolean) -> Result<Unit>,
    markAllRead: suspend () -> Result<Unit>,
    deleteNotification: suspend (String) -> Result<Unit>,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onOpenDiscussion: (target: DiscussionTarget, focusCommentId: String?, initialLikesTab: Boolean) -> Unit,
    onShowToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val errorContext = LocalContext.current
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()

    var unreadOnly by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf(peekCache(false)?.entries.orEmpty()) }
    var page by remember { mutableIntStateOf(peekCache(false)?.page ?: 1) }
    var hasMore by remember { mutableStateOf(peekCache(false)?.hasMore == true) }
    var loaded by remember { mutableStateOf(peekCache(false) != null) }
    var loading by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var mutating by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var unavailableAlert by remember { mutableStateOf(false) }

    val hasUnread = unreadCount > 0 || entries.any { it.readAt == null }

    fun reload(filterUnread: Boolean, force: Boolean, userInitiated: Boolean = false) {
        scope.launch {
            if (userInitiated) refreshing = true else if (!loaded) loading = true
            errorMessage = null
            val res = loadPage(1, filterUnread, force)
            if (filterUnread != unreadOnly) return@launch
            loading = false
            refreshing = false
            res.onSuccess { p ->
                if (filterUnread == unreadOnly) {
                    entries = p.entries
                    page = p.page
                    hasMore = p.hasMore
                    loaded = true
                }
            }.onFailure {
                if (filterUnread == unreadOnly) {
                    if (it is app.bookdock.android.data.server.ServerException && (it.deniesAccess || it.isPermissionOrMissing)) {
                        entries = emptyList()
                        hasMore = false
                        loaded = false
                    }
                    val message = errorContext.loadFailureMessage(it)
                    if (!loaded) errorMessage = message else if (userInitiated) onShowToast(message)
                }
            }
        }
    }

    LaunchedEffect(Unit) { reload(false, force = false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.groupedCanvas)
            .padding(top = app.bookdock.android.ui.stableStatusTopPadding())
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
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
                text = stringResource(if (unreadOnly) R.string.notifications_unread_title else R.string.notifications_title),
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasUnread) {
                    val markAllDesc = stringResource(R.string.notifications_mark_all_read)
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !mutating, role = Role.Button) {
                                val prev = entries
                                val now = System.currentTimeMillis()
                                entries = if (unreadOnly) emptyList() else entries.map {
                                    if (it.readAt != null) it else it.copy(readAt = now)
                                }
                                mutating = true
                                scope.launch {
                                    val res = markAllRead()
                                    mutating = false
                                    res.onSuccess { reload(unreadOnly, force = true) }
                                        .onFailure { entries = prev; it.message?.let(onShowToast) }
                                }
                            }
                            .semantics { contentDescription = markAllDesc },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = colors.ink, modifier = Modifier.size(20.dp))
                    }
                }
                val filterDesc = stringResource(
                    if (unreadOnly) R.string.notifications_show_all else R.string.notifications_unread_only,
                )
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) {
                            val next = !unreadOnly
                            unreadOnly = next
                            val cached = peekCache(next)
                            if (cached != null) {
                                entries = cached.entries
                                page = cached.page
                                hasMore = cached.hasMore
                                loaded = true
                            } else if (next) {
                                val allCached = peekCache(false)
                                if (allCached != null) {
                                    entries = allCached.entries.filter { it.readAt == null }
                                    page = 1
                                    hasMore = allCached.hasMore
                                    loaded = true
                                }
                            }
                            reload(next, force = false)
                        }
                        .semantics { contentDescription = filterDesc },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (unreadOnly) Icons.Filled.FilterList else Icons.Outlined.FilterList,
                        contentDescription = null,
                        tint = if (unreadOnly) Color(0xFF0A84FF) else colors.ink,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { reload(unreadOnly, force = true, userInitiated = true) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                !loaded && (loading || errorMessage == null) -> {
                    BookdockDelayedLoading {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(26.dp))
                        }
                    }
                }
                entries.isEmpty() && errorMessage != null -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(errorMessage.orEmpty(), fontSize = 14.sp, color = colors.inkSecondary, textAlign = TextAlign.Center)
                        Spacer(modifier = Modifier.height(14.dp))
                        BookdockPillButton(onClick = { reload(unreadOnly, force = true) }) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
                loaded && entries.isEmpty() -> {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Outlined.NotificationsOff, null, tint = colors.inkTertiary, modifier = Modifier.size(40.dp))
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(
                                if (unreadOnly) R.string.notifications_empty_unread else R.string.notifications_empty,
                            ),
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        item(key = "card") {
                            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                                entries.forEachIndexed { idx, entry ->
                                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(start = 60.dp), thickness = 0.5.dp, color = colors.hairline)
                                    NotificationRow(
                                        entry = entry,
                                        loadAvatarBytes = loadAvatarBytes,
                                        onOpenAuthor = { onOpenAuthor(entry.actor) },
                                        onOpen = {
                                            if (mutating) return@NotificationRow
                                            mutating = true
                                            scope.launch {
                                                val res = resolveTarget(entry.id)
                                                mutating = false
                                                res.onSuccess { resolvedTarget ->
                                                    if (entry.readAt == null) {
                                                        val prevEntries = entries
                                                        val now = System.currentTimeMillis()
                                                        entries = if (unreadOnly) {
                                                            entries.filterNot { it.id == entry.id }
                                                        } else {
                                                            entries.map {
                                                                if (it.id == entry.id) it.copy(readAt = now) else it
                                                            }
                                                        }
                                                        scope.launch {
                                                            val markRes = setRead(entry.id, true)
                                                            if (markRes.isFailure) {
                                                                entries = prevEntries
                                                                markRes.exceptionOrNull()?.message?.let(onShowToast)
                                                            }
                                                        }
                                                    }
                                                    if (!resolvedTarget.available) {
                                                        unavailableAlert = true
                                                        return@onSuccess
                                                    }
                                                    val resolved = resolvedTarget.notification ?: entry
                                                    val dest = if (resolved.domain == "idea") {
                                                        DiscussionTarget.Idea(resolved.targetId, showBookSource = true)
                                                    } else {
                                                        DiscussionTarget.Review(resolved.targetId, showBookSource = true)
                                                    }
                                                    val likesTab = resolved.event == "like" && resolved.commentId == null
                                                    onOpenDiscussion(dest, resolved.commentId, likesTab)
                                                }.onFailure { it.message?.let(onShowToast) }
                                            }
                                        },
                                        onToggleRead = {
                                            if (mutating) return@NotificationRow
                                            val targetRead = entry.readAt == null
                                            val prev = entries
                                            entries = if (unreadOnly && targetRead) {
                                                entries.filterNot { it.id == entry.id }
                                            } else {
                                                entries.map {
                                                    if (it.id == entry.id) it.copy(readAt = if (targetRead) System.currentTimeMillis() else null) else it
                                                }
                                            }
                                            mutating = true
                                            scope.launch {
                                                val res = setRead(entry.id, targetRead)
                                                mutating = false
                                                res.onSuccess { reload(unreadOnly, force = true) }
                                                    .onFailure { entries = prev; it.message?.let(onShowToast) }
                                            }
                                        },
                                        onDelete = {
                                            if (mutating) return@NotificationRow
                                            val prev = entries
                                            entries = entries.filterNot { it.id == entry.id }
                                            mutating = true
                                            scope.launch {
                                                val res = deleteNotification(entry.id)
                                                mutating = false
                                                res.onSuccess { reload(unreadOnly, force = true) }
                                                    .onFailure { entries = prev; it.message?.let(onShowToast) }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        if (hasMore) {
                            item(key = "load-more") {
                                LaunchedEffect(page, hasMore) {
                                    if (loadingMore) return@LaunchedEffect
                                    val filterUnread = unreadOnly
                                    loadingMore = true
                                    val res = loadPage(page + 1, filterUnread, true)
                                    loadingMore = false
                                    res.onSuccess { p ->
                                        if (filterUnread == unreadOnly) {
                                            val existingIds = entries.map { it.id }.toSet()
                                            entries = entries + p.entries.filter { it.id !in existingIds }
                                            page = p.page
                                            hasMore = p.hasMore
                                        }
                                    }.onFailure { it.message?.let(onShowToast) }
                                }
                                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, color = colors.inkSecondary, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (unavailableAlert) {
        BookdockDialog(
            onDismissRequest = { unavailableAlert = false },
            title = stringResource(R.string.notifications_unavailable_title),
            message = stringResource(R.string.notifications_unavailable_msg),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.reader_ok),
                emphasized = true,
                onClick = { unavailableAlert = false },
            )
        }
    }
}

@Composable
private fun NotificationRow(
    entry: ReaderNotification,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    onOpenAuthor: () -> Unit,
    onOpen: () -> Unit,
    onToggleRead: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var menuOpen by remember { mutableStateOf(false) }
    val actionCopy = stringResource(
        when {
            entry.event == "like" && entry.commentId != null ->
                if (entry.domain == "idea") R.string.notifications_like_idea_comment else R.string.notifications_like_review_comment
            entry.event == "reply" ->
                if (entry.domain == "idea") R.string.notifications_reply_idea else R.string.notifications_reply_review
            entry.event == "like" ->
                if (entry.domain == "idea") R.string.notifications_like_idea else R.string.notifications_like_review
            else ->
                if (entry.domain == "idea") R.string.notifications_comment_idea else R.string.notifications_comment_review
        },
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(modifier = Modifier.clickable(onClick = onOpenAuthor)) {
            UserAvatarCircle(
                name = entry.actor.name,
                avatarKey = entry.actor.avatarKey,
                size = 36.dp,
                loadAvatarBytes = loadAvatarBytes,
            )
            if (entry.readAt == null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF3B30)),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.ink)) {
                            append(entry.actor.name)
                        }
                        append(" ")
                        withStyle(SpanStyle(color = colors.inkSecondary)) {
                            append(actionCopy)
                        }
                    },
                    fontSize = 13.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (entry.createdAt > 0L) {
                    Text(
                        text = formatRelativeIdeaTime(entry.createdAt, discussion = false),
                        fontSize = 11.sp,
                        color = colors.inkTertiary,
                        maxLines = 1,
                    )
                }
            }
            if (entry.preview.isNotBlank()) {
                Text(
                    text = entry.preview,
                    fontSize = 12.5.sp,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { menuOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.MoreHoriz, null, tint = colors.inkTertiary, modifier = Modifier.size(16.dp))
            }
            BookdockPopupMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                BookdockMenuItem(
                    text = stringResource(if (entry.readAt == null) R.string.notifications_mark_read else R.string.notifications_mark_unread),
                    onClick = { menuOpen = false; onToggleRead() },
                )
                BookdockMenuItem(
                    text = stringResource(R.string.action_delete),
                    destructive = true,
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}
