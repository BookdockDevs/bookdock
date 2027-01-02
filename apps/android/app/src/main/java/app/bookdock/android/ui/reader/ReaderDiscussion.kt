package app.bookdock.android.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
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
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.server.*
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.model.ReadingContent
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSegmentedControl
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.compose.AsyncImage
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun ShareIcon(onClick: () -> Unit) {
    val shareDesc = stringResource(R.string.action_share)
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = shareDesc },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Share, null, Modifier.size(16.dp), tint = BookdockTheme.colors.inkSecondary)
    }
}

@Composable
internal fun IdeaAuthor(
    store: IdeaImages,
    idea: ReaderIdea,
    onOpenAuthor: ((InteractionAuthor) -> Unit)? = null,
) {
    val clickable = onOpenAuthor != null && !idea.authorId.isNullOrBlank()
    IdeaAvatarRow(
        store = store,
        name = idea.author,
        avatarKey = idea.avatar,
        avatarSize = 28,
        onClick = if (clickable) {
            { onOpenAuthor?.invoke(InteractionAuthor(idea.authorId!!, idea.author, idea.avatar)) }
        } else null,
    )
}

@Composable
private fun IdeaAvatarRow(
    store: IdeaImages,
    name: String,
    avatarKey: String?,
    avatarSize: Int = 24,
    onClick: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    var avatar by remember(avatarKey) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(avatarKey) {
        if (!avatarKey.isNullOrBlank()) avatar = runCatching { store.server()?.fetchAvatarBytes(avatarKey, null) }.getOrNull()
    }
    Row(
        modifier = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(avatarSize.dp)
                .clip(CircleShape)
                .background(colors.surfaceMuted),
            contentAlignment = Alignment.Center,
        ) {
            if (avatar != null) AsyncImage(avatar, null, Modifier.fillMaxSize())
            else Text(name.take(1), fontSize = (avatarSize * 0.46f).sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary)
        }
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderIdeaDetailSheet(
    item: ReaderIdeaPopoverItem, imageStore: IdeaImages, content: ReadingContent.Server?, offline: Boolean,
    onEdit: (ReaderMark) -> Unit, onShare: (ReaderMark) -> Unit, onDelete: (ReaderMark) -> Unit,
    onJumpToSource: (() -> Unit)? = null,
    onOpenAuthor: ((InteractionAuthor) -> Unit)? = null,
    onRefresh: () -> Unit, onUnavailable: () -> Unit, onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember(item.id) { mutableStateOf<IdeaDiscussion?>(null) }
    var busy by remember { mutableStateOf(false) }
    var restricted by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf<JSONObject?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var showLikes by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    val online = content != null && !offline
    val requestId = remember(input, editing, reply) { UUID.randomUUID().toString() }

    val editLostMsg = stringResource(R.string.idea_comment_edit_lost)
    val replyLostMsg = stringResource(R.string.idea_comment_reply_lost)
    val forbiddenMsg = stringResource(R.string.idea_deleted_or_forbidden)
    val failedMsg = stringResource(R.string.idea_action_failed)

    fun resetInput() { input = ""; editing = null; reply = null }
    suspend fun refresh(action: IdeaAction? = null) {
        if (busy || !online) return
        busy = true
        error = null
        try {
            val server = requireNotNull(imageStore.server())
            if (action != null) {
                server.interact(content, item.id, action)
                if (action is IdeaAction.Send) resetInput()
                if (action is IdeaAction.Delete && editing == action.comment) resetInput()
                onRefresh()
            }
            val fresh = server.discussion(content, item.id)
            if (server !== imageStore.server()) throw CancellationException()
            require(fresh.idea.mark.id == item.id && fresh.idea.own == item.own)
            restricted = false
            data = fresh
            if (editing != null && fresh.comments.none { it.optString("id") == editing && commentAccess(it).edit }) {
                editing = null
                error = editLostMsg
            }
            if (reply != null && fresh.comments.none { it.optString("id") == reply?.optString("id") && commentAccess(it).live }) {
                reply = null
                error = replyLostMsg
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            restricted = e is ServerException.Api && e.httpStatus in listOf(401, 403, 404, 410)
            if (restricted) {
                data = null
                onUnavailable()
            }
            error = if (restricted) forbiddenMsg else failedMsg
        } finally { busy = false }
    }
    LaunchedEffect(item.id, offline) {
        if (offline) data = null else refresh()
    }
    val subject = data?.idea
    val mark = subject?.mark ?: item.mark.takeIf { item.own && !restricted }
    val shared = subject?.mark?.visibility == ReaderVisibility.SHARED

    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedCanvas,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.88f).imePadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.idea_title),
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (mark != null && item.own) {
                    Text(
                        text = stringResource(R.string.notes_edit_note),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (busy) colors.inkTertiary else colors.ink,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !busy, role = Role.Button) { onEdit(mark) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    Box {
                        BookdockIconButton(
                            icon = Icons.Outlined.MoreHoriz,
                            contentDescription = stringResource(R.string.notes_item_actions),
                            onClick = { showMoreMenu = true },
                            enabled = !busy,
                            modifier = Modifier.size(34.dp),
                            iconSize = 20.dp,
                        )
                        BookdockPopupMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            BookdockMenuItem(
                                text = stringResource(R.string.action_share),
                                leadingIcon = { Icon(Icons.Outlined.Share, null, Modifier.size(16.dp), tint = colors.inkSecondary) },
                                onClick = {
                                    showMoreMenu = false
                                    onShare(mark)
                                },
                            )
                            BookdockMenuItem(
                                text = stringResource(R.string.action_delete),
                                leadingIcon = { Icon(Icons.Outlined.Delete, null, Modifier.size(16.dp), tint = colors.destructive) },
                                destructive = true,
                                onClick = {
                                    showMoreMenu = false
                                    onDelete(mark)
                                },
                            )
                        }
                    }
                }
                BookdockCloseButton(stringResource(R.string.action_close), onDismiss)
            }
            if (busy && data != null) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(1.5.dp),
                    color = colors.ink,
                    trackColor = colors.hairline,
                )
            } else {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            ) {
                if (offline && content != null) {
                    item {
                        Text(
                            text = stringResource(R.string.idea_offline_discussion),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                        )
                    }
                }
                if (error != null || restricted) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(BookdockShapeTokens.card)
                                .background(colors.destructive.copy(alpha = 0.08f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = error ?: stringResource(R.string.idea_unavailable_here),
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp,
                                color = colors.destructive,
                            )
                            Text(
                                text = stringResource(R.string.action_retry),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (!busy && online) colors.ink else colors.inkTertiary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(enabled = !busy && online, role = Role.Button) { scope.launch { refresh() } }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                if (mark != null) {
                    item {
                        BookdockGroupedCard {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (subject != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        IdeaAuthor(imageStore, subject, onOpenAuthor = onOpenAuthor)
                                        if (subject.own) {
                                            Text(
                                                text = stringResource(R.string.idea_me_badge),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.inkSecondary,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(colors.surfaceMuted)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                        if (mark.visibility == ReaderVisibility.PRIVATE) {
                                            Icon(Icons.Outlined.Lock, stringResource(R.string.idea_visibility_private), Modifier.size(13.dp), tint = colors.inkSecondary)
                                        }
                                    }
                                }
                                if (!mark.note.isNullOrBlank()) {
                                    SelectionContainer {
                                        Text(mark.note.trim(), color = colors.ink, fontSize = 16.sp, lineHeight = 24.sp)
                                    }
                                }
                                IdeaStrip(imageStore, mark.images, 68)
                                if (mark.text.isNotBlank()) {
                                    val cleanChapter = mark.chapter?.trim()?.takeIf { it.isNotEmpty() }
                                    val jumpLabel = stringResource(R.string.notes_jump_to_text)
                                    val shortSourceLabel = stringResource(R.string.discussion_jump_source)
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(BookdockShapeTokens.control)
                                            .background(colors.ink.copy(alpha = 0.04f))
                                            .then(
                                                if (onJumpToSource != null) {
                                                    Modifier.clickable(
                                                        role = Role.Button,
                                                        onClickLabel = jumpLabel,
                                                        onClick = onJumpToSource,
                                                    )
                                                } else Modifier,
                                            )
                                            .padding(horizontal = 13.dp, vertical = 11.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(mark.text.trim(), color = colors.inkSecondary, fontSize = 13.5.sp, lineHeight = 20.sp)
                                        if (cleanChapter != null || onJumpToSource != null) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                if (cleanChapter != null) {
                                                    Text(
                                                        text = cleanChapter,
                                                        color = colors.inkTertiary,
                                                        fontSize = 11.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                } else {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                                if (onJumpToSource != null) {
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
                                                }
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    mark.createdAt?.let {
                                        Text(formatRelativeIdeaTime(it, discussion = true), color = colors.inkSecondary, fontSize = 12.sp)
                                    }
                                    if (mark.updatedAt != null && mark.updatedAt != mark.createdAt) {
                                        Text("· ${stringResource(R.string.idea_edited_label)}", color = colors.inkTertiary, fontSize = 12.sp)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (subject != null && shared) {
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(if (subject.liked) colors.destructive.copy(alpha = 0.1f) else colors.surfaceMuted)
                                                .clickable(enabled = !busy && online, role = Role.Button) {
                                                    scope.launch { refresh(IdeaAction.Like(null, !subject.liked)) }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (subject.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                                contentDescription = stringResource(if (subject.liked) R.string.action_unlike else R.string.action_like),
                                                tint = if (subject.liked) colors.destructive else colors.inkSecondary,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = if (subject.likes > 0) "${subject.likes}" else stringResource(R.string.action_like),
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (subject.liked) colors.destructive else colors.inkSecondary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (busy) {
                    item {
                        BookdockGroupedCard {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.size(28.dp).clip(CircleShape).background(colors.surfaceMuted))
                                    Box(Modifier.width(88.dp).height(14.dp).clip(BookdockShapeTokens.segmentedThumb).background(colors.surfaceMuted))
                                }
                                Box(Modifier.fillMaxWidth().height(14.dp).clip(BookdockShapeTokens.segmentedThumb).background(colors.surfaceMuted))
                                Box(Modifier.fillMaxWidth(0.72f).height(14.dp).clip(BookdockShapeTokens.segmentedThumb).background(colors.surfaceMuted))
                            }
                        }
                    }
                }

                val discussion = data
                if (shared && subject != null) {
                    item {
                        BookdockSegmentedControl(
                            options = listOf(
                                stringResource(R.string.idea_comments_count_fmt, subject.comments),
                                stringResource(R.string.idea_likes_count_fmt, subject.likes),
                            ),
                            selectedIndex = if (showLikes) 1 else 0,
                            onSelect = { showLikes = it == 1 },
                        )
                    }
                }

                if (shared && discussion != null) {
                    if (showLikes) {
                        if (discussion.likers.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.idea_no_likes),
                                    color = colors.inkSecondary,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                                )
                            }
                        } else {
                            item {
                                BookdockGroupedCard {
                                    discussion.likers.forEachIndexed { index, liker ->
                                        if (index > 0) BookdockInsetDivider(startIndent = 48.dp)
                                        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                                            IdeaAvatarRow(
                                                store = imageStore,
                                                name = liker.name,
                                                avatarKey = liker.avatarKey,
                                                avatarSize = 26,
                                                onClick = if (onOpenAuthor != null && liker.id.isNotBlank()) {
                                                    { onOpenAuthor(InteractionAuthor(liker.id, liker.name, liker.avatarKey)) }
                                                } else null,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (discussion.comments.isEmpty()) {
                            item {
                                Text(
                                    text = stringResource(R.string.idea_no_comments),
                                    color = colors.inkSecondary,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                                )
                            }
                        } else {
                            val hostAuthorId = subject?.authorId
                            items(discussion.comments, key = { it.getString("id") }) { comment ->
                                val id = comment.getString("id")
                                val access = commentAccess(comment)
                                val authorObj = comment.getJSONObject("author")
                                val authorId = authorObj.optString("id")
                                val authorName = authorObj.getString("name")
                                val authorAvatar = authorObj.optString("avatarKey").takeUnless { authorObj.isNull("avatarKey") }
                                val isReply = !comment.isNull("parentId")
                                val isHostAuthor = hostAuthorId != null && authorId == hostAuthorId
                                val liked = comment.optBoolean("liked")
                                val likeCount = comment.optInt("likeCount")

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = if (isReply) 28.dp else 0.dp)
                                        .clip(ContinuousRoundedCornerShape(10.dp))
                                        .background(colors.surface)
                                        .border(0.5.dp, colors.cardBorder, ContinuousRoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        IdeaAvatarRow(
                                            store = imageStore,
                                            name = authorName,
                                            avatarKey = authorAvatar,
                                            avatarSize = 22,
                                            onClick = if (onOpenAuthor != null && authorId.isNotBlank()) {
                                                { onOpenAuthor(InteractionAuthor(authorId, authorName, authorAvatar)) }
                                            } else null,
                                        )
                                        if (isHostAuthor) {
                                            Text(
                                                text = stringResource(R.string.idea_author_badge),
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.inkSecondary,
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(colors.surfaceMuted)
                                                    .padding(horizontal = 6.dp, vertical = 1.5.dp),
                                            )
                                        }
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            text = formatRelativeIdeaTime(comment.getLong("createdAt"), discussion = true),
                                            fontSize = 11.sp,
                                            color = colors.inkTertiary,
                                        )
                                        if (!comment.isNull("editedAt")) {
                                            Text(
                                                text = "· ${stringResource(R.string.idea_edited_label)}",
                                                fontSize = 11.sp,
                                                color = colors.inkTertiary,
                                            )
                                        }
                                    }
                                    if (access.live && !comment.isNull("replyToName")) {
                                        Text(
                                            text = stringResource(R.string.idea_reply_to_fmt, comment.optString("replyToName")),
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                    if (access.live) {
                                        SelectionContainer {
                                            Text(
                                                text = comment.optString("body"),
                                                fontSize = 14.sp,
                                                lineHeight = 20.sp,
                                                color = colors.ink,
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = stringResource(R.string.idea_comment_deleted),
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            color = colors.inkTertiary,
                                        )
                                    }
                                    if (access.live) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .clickable(enabled = !busy && online, role = Role.Button) {
                                                        scope.launch { refresh(IdeaAction.Like(id, !liked)) }
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Icon(
                                                    imageVector = if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                                                    contentDescription = stringResource(if (liked) R.string.action_unlike else R.string.action_like),
                                                    tint = if (liked) colors.destructive else colors.inkTertiary,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                                if (likeCount > 0) {
                                                    Text("$likeCount", fontSize = 11.5.sp, color = if (liked) colors.destructive else colors.inkSecondary)
                                                }
                                            }
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .clickable(enabled = !busy && online, role = Role.Button) { reply = comment; editing = null }
                                                    .padding(horizontal = 4.dp, vertical = 3.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(13.dp), tint = colors.inkTertiary)
                                                Text(stringResource(R.string.action_reply), fontSize = 11.5.sp, color = colors.inkSecondary)
                                            }
                                            Spacer(Modifier.weight(1f))
                                            Icon(
                                                imageVector = Icons.Outlined.ContentCopy,
                                                contentDescription = stringResource(R.string.action_copy),
                                                tint = colors.inkTertiary,
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clip(CircleShape)
                                                    .clickable(role = Role.Button) {
                                                        val body = comment.optString("body")
                                                        context.getSystemService(ClipboardManager::class.java)
                                                            ?.setPrimaryClip(ClipData.newPlainText(null, body))
                                                    }
                                                    .padding(4.dp),
                                            )
                                            if (access.edit) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Edit,
                                                    contentDescription = stringResource(R.string.notes_edit_note),
                                                    tint = colors.inkTertiary,
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clip(CircleShape)
                                                        .clickable(enabled = !busy && online, role = Role.Button) {
                                                            editing = id
                                                            reply = null
                                                            input = comment.optString("body")
                                                        }
                                                        .padding(4.dp),
                                                )
                                            }
                                            if (access.delete) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Delete,
                                                    contentDescription = stringResource(R.string.action_delete),
                                                    tint = colors.inkTertiary,
                                                    modifier = Modifier
                                                        .size(22.dp)
                                                        .clip(CircleShape)
                                                        .clickable(enabled = !busy && online, role = Role.Button) { deleting = id }
                                                        .padding(4.dp),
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

            if (shared && !showLikes && online) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surface)
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (editing != null || reply != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val editingSummary = editing?.let { id ->
                                data?.comments?.firstOrNull { it.optString("id") == id }?.optString("body")
                                    ?.replace('\n', ' ')?.trim()?.take(24)
                            }.orEmpty()
                            Text(
                                text = if (editing != null) stringResource(R.string.idea_editing_comment_fmt, editingSummary)
                                else stringResource(R.string.idea_reply_to_fmt, reply?.optJSONObject("author")?.optString("name").orEmpty()),
                                fontSize = 12.sp,
                                color = colors.inkSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_cancel),
                                tint = colors.inkTertiary,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        if (editing != null) resetInput() else reply = null
                                    }
                                    .padding(3.dp),
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(ContinuousRoundedCornerShape(20.dp))
                                .background(colors.surfaceMuted)
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            BasicTextField(
                                value = input,
                                onValueChange = { input = it },
                                enabled = !busy,
                                maxLines = 4,
                                textStyle = TextStyle(fontSize = 14.5.sp, lineHeight = 20.sp, color = colors.ink),
                                cursorBrush = SolidColor(colors.ink),
                                modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner ->
                                    Box {
                                        if (input.isEmpty()) {
                                            Text(
                                                text = stringResource(R.string.idea_comment_placeholder),
                                                fontSize = 14.5.sp,
                                                color = colors.inkTertiary,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                        val canSend = !busy && online && input.trim().length in 1..50000
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (canSend) colors.ink else colors.surfaceMuted)
                                .clickable(enabled = canSend, role = Role.Button) {
                                    val action = IdeaAction.Send(editing, input.trim(), reply?.getString("id"), requestId)
                                    scope.launch { refresh(action) }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (editing == null) Icons.AutoMirrored.Outlined.Send else Icons.Outlined.Edit,
                                contentDescription = stringResource(if (editing == null) R.string.action_send else R.string.action_save),
                                tint = if (canSend) colors.surface else colors.inkTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
        deleting?.let { id ->
            BookdockDialog(
                onDismissRequest = { deleting = null },
                title = stringResource(R.string.idea_delete_comment_title),
                actions = {
                    BookdockDialogAction(
                        text = stringResource(R.string.action_delete),
                        destructive = true,
                        onClick = {
                            deleting = null
                            scope.launch { refresh(IdeaAction.Delete(id)) }
                        },
                    )
                    HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                    BookdockDialogAction(
                        text = stringResource(R.string.action_cancel),
                        onClick = { deleting = null },
                    )
                },
            )
        }
    }
}

internal data class CommentAccess(val live: Boolean, val edit: Boolean, val delete: Boolean)
internal fun commentAccess(comment: JSONObject): CommentAccess {
    val live = comment.isNull("deletedAt")
    return CommentAccess(live, live && comment.optBoolean("own"), live && comment.optBoolean("canDelete"))
}
