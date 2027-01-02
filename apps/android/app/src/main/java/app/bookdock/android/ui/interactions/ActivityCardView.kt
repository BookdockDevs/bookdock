package app.bookdock.android.ui.interactions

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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ActivityItem
import app.bookdock.android.model.ActivityPage
import app.bookdock.android.model.InteractionAuthor
import app.bookdock.android.model.LibraryActivityFilter
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

/**
 * Activity feed card for both personal profile and shared library streams,
 * mirroring iOS `ActivityCardView`.
 */
@Composable
fun ActivityCardView(
    item: ActivityItem,
    isLibraryScope: Boolean,
    modifier: Modifier = Modifier,
    libraryFilter: LibraryActivityFilter = LibraryActivityFilter.ALL,
    loadAvatarBytes: suspend (String) -> ByteArray?,
    loadGroupChildren: (suspend (libraryId: String, filter: LibraryActivityFilter, groupEventId: String) -> Result<ActivityPage>)? = null,
    onOpenAuthor: (InteractionAuthor) -> Unit,
    onOpenDiscussion: (DiscussionTarget) -> Unit,
    onOpenCatalogWork: ((workId: String, bookVersionId: String?, workTitle: String) -> Unit)? = null,
) {
    if (item.payload is ActivityItem.Payload.Other) return
    val colors = BookdockTheme.colors
    val isCompact = item.payload is ActivityItem.Payload.Catalog ||
        item.payload is ActivityItem.Payload.CatalogGroup ||
        item.payload is ActivityItem.Payload.Management ||
        item.payload is ActivityItem.Payload.ManagementGroup

    val eventLabel = activityEventLabel(item, isLibraryScope)

    BookdockGroupedCard(modifier = modifier, shape = BookdockShapeTokens.card) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isCompact) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (isCompact) 8.dp else 10.dp),
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isLibraryScope) {
                    if (item.actor.hasNavigableProfile && item.actor.id != null) {
                        Row(
                            modifier = Modifier.clickable {
                                onOpenAuthor(InteractionAuthor(item.actor.id, item.actor.name, item.actor.avatarKey))
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            UserAvatarCircle(
                                name = item.actor.name,
                                avatarKey = item.actor.avatarKey,
                                size = 22.dp,
                                loadAvatarBytes = loadAvatarBytes,
                            )
                            Text(
                                text = item.actor.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = item.actor.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = eventLabel,
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                        maxLines = 1,
                    )
                } else {
                    Text(
                        text = eventLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                    )
                    if (item.visibility == "private") {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = stringResource(R.string.review_visibility_private_desc),
                            tint = colors.inkTertiary,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (item.occurredAt > 0L) {
                    Text(
                        text = formatRelativeIdeaTime(item.occurredAt, discussion = false),
                        fontSize = 11.sp,
                        color = colors.inkTertiary,
                        maxLines = 1,
                    )
                }
            }

            // Content
            when (val p = item.payload) {
                is ActivityItem.Payload.Idea -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                onOpenDiscussion(
                                    DiscussionTarget.Idea(
                                        id = p.ideaId,
                                        revisionId = p.revisionId,
                                        bookVersionId = p.bookVersionId,
                                        workTitle = p.workTitle.takeIf { it.isNotBlank() },
                                        sharedLibraryId = item.libraryId,
                                        showBookSource = true,
                                    ),
                                )
                            },
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (p.excerpt.isNotBlank()) {
                            Text(
                                text = p.excerpt,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = colors.ink,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = p.workTitle.ifBlank { stringResource(R.string.activity_source_unavailable) },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!p.chapter.isNullOrBlank()) {
                                Text(
                                    text = "· ${p.chapter}",
                                    fontSize = 12.sp,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (!isLibraryScope && !p.libraryName.isNullOrBlank()) {
                            Text(
                                text = p.libraryName,
                                fontSize = 11.sp,
                                color = colors.inkTertiary,
                                maxLines = 1,
                            )
                        }
                    }
                }

                is ActivityItem.Payload.Review -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                onOpenDiscussion(
                                    DiscussionTarget.Review(
                                        id = p.reviewId,
                                        bookVersionId = p.bookVersionId,
                                        workTitle = p.workTitle.takeIf { it.isNotBlank() },
                                        sharedLibraryId = item.libraryId,
                                        sharedLibraryBookId = p.libraryBookId,
                                        showBookSource = true,
                                    ),
                                )
                            },
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (p.rating != null || !p.title.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                p.rating?.let { StarRatingView(rating = it, starSize = 13.dp) }
                                if (!p.title.isNullOrBlank()) {
                                    Text(
                                        text = p.title,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (p.excerpt.isNotBlank()) {
                            Text(
                                text = p.excerpt,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                color = colors.inkSecondary,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = p.workTitle.ifBlank { stringResource(R.string.activity_source_unavailable) },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!isLibraryScope && !p.libraryName.isNullOrBlank()) {
                                Text(
                                    text = "· ${p.libraryName}",
                                    fontSize = 11.sp,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                is ActivityItem.Payload.Catalog -> {
                    val label = combineActivityLabel(p.workTitle, p.objectLabel)
                    if (onOpenCatalogWork != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    onOpenCatalogWork(p.workId, p.bookVersionId, p.workTitle)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        Text(text = label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink, maxLines = 1)
                    }
                }

                is ActivityItem.Payload.CatalogGroup -> {
                    ActivityGroupBlock(
                        count = p.count,
                        firstTitle = p.preview.firstOrNull()?.workTitle,
                        libraryId = item.libraryId,
                        filter = libraryFilter,
                        groupEventId = item.eventId,
                        loadGroupChildren = loadGroupChildren,
                        onOpenCatalogWork = onOpenCatalogWork,
                    )
                }

                is ActivityItem.Payload.Management -> {
                    val label = combineActivityLabel(p.workTitle.orEmpty(), p.objectLabel)
                    if (label.isNotBlank()) {
                        Text(text = label, fontSize = 14.sp, color = colors.inkSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }

                is ActivityItem.Payload.ManagementGroup -> {
                    val first = p.preview.firstOrNull()
                    ActivityGroupBlock(
                        count = p.count,
                        firstTitle = first?.let { combineActivityLabel(it.workTitle.orEmpty(), it.objectLabel) },
                        libraryId = item.libraryId,
                        filter = libraryFilter,
                        groupEventId = item.eventId,
                        loadGroupChildren = loadGroupChildren,
                        onOpenCatalogWork = null,
                    )
                }

                ActivityItem.Payload.Other -> Unit
            }
        }
    }
}

@Composable
private fun ActivityGroupBlock(
    count: Int,
    firstTitle: String?,
    libraryId: String?,
    filter: LibraryActivityFilter,
    groupEventId: String,
    loadGroupChildren: (suspend (libraryId: String, filter: LibraryActivityFilter, groupEventId: String) -> Result<ActivityPage>)?,
    onOpenCatalogWork: ((workId: String, bookVersionId: String?, workTitle: String) -> Unit)?,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    var expanded by remember(groupEventId) { mutableStateOf(false) }
    var loading by remember(groupEventId) { mutableStateOf(false) }
    var children by remember(groupEventId) { mutableStateOf<List<ActivityItem>>(emptyList()) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceMuted)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(text = "$count", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.inkSecondary)
            }
            if (!firstTitle.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.activity_group_and_more_fmt, firstTitle),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (libraryId != null && loadGroupChildren != null) {
            if (expanded) {
                if (loading) {
                    CircularProgressIndicator(strokeWidth = 1.5.dp, color = colors.inkSecondary, modifier = Modifier.size(16.dp))
                } else {
                    children.forEach { child ->
                        when (val cp = child.payload) {
                            is ActivityItem.Payload.Catalog -> {
                                val text = combineActivityLabel(cp.workTitle, cp.objectLabel)
                                Text(
                                    text = text,
                                    fontSize = 13.sp,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = onOpenCatalogWork != null) {
                                            onOpenCatalogWork?.invoke(cp.workId, cp.bookVersionId, cp.workTitle)
                                        }
                                        .padding(vertical = 2.dp),
                                )
                            }
                            is ActivityItem.Payload.Management -> {
                                val text = combineActivityLabel(cp.workTitle.orEmpty(), cp.objectLabel)
                                if (text.isNotBlank()) {
                                    Text(text = text, fontSize = 13.sp, color = colors.inkSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            Text(
                text = if (expanded) stringResource(R.string.activity_group_collapse)
                else stringResource(R.string.activity_group_expand_fmt, count),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.inkSecondary,
                modifier = Modifier.clickable(role = Role.Button) {
                    if (expanded) {
                        expanded = false
                    } else {
                        expanded = true
                        if (children.isEmpty() && !loading) {
                            loading = true
                            scope.launch {
                                val res = loadGroupChildren(libraryId, filter, groupEventId)
                                loading = false
                                res.onSuccess { children = it.items }
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun activityEventLabel(item: ActivityItem, isLibraryScope: Boolean): String = when (item.payload) {
    is ActivityItem.Payload.Idea -> stringResource(if (isLibraryScope) R.string.activity_posted_idea else R.string.activity_filter_idea)
    is ActivityItem.Payload.Review -> stringResource(if (isLibraryScope) R.string.activity_posted_review else R.string.activity_filter_review)
    is ActivityItem.Payload.Catalog, is ActivityItem.Payload.CatalogGroup -> stringResource(
        when (item.eventType) {
            "work.added" -> R.string.activity_work_added
            "version.added" -> R.string.activity_version_added
            "revision.published" -> R.string.activity_revision_published
            else -> R.string.activity_catalog_updated
        },
    )
    is ActivityItem.Payload.Management, is ActivityItem.Payload.ManagementGroup -> stringResource(
        when (item.eventType) {
            "work.trashed" -> R.string.activity_work_trashed
            "work.restored" -> R.string.activity_work_restored
            "work.deleted" -> R.string.activity_work_deleted
            "version.deleted" -> R.string.activity_version_deleted
            "idea.deleted" -> R.string.activity_idea_deleted
            "review.deleted" -> R.string.activity_review_deleted
            "comment.deleted" -> R.string.activity_comment_deleted
            "reply.deleted" -> R.string.activity_reply_deleted
            else -> R.string.activity_management_action
        },
    )
    ActivityItem.Payload.Other -> ""
}

private fun combineActivityLabel(workTitle: String, objectLabel: String?): String = when {
    workTitle.isNotBlank() && !objectLabel.isNullOrBlank() -> "$workTitle · $objectLabel"
    workTitle.isNotBlank() -> workTitle
    !objectLabel.isNullOrBlank() -> objectLabel
    else -> ""
}
