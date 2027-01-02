package app.bookdock.android.ui.library

import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.server.UploadTransferProgress
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.LibraryListDensity
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.ContinuousRoundedCornerShape
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.reader.formatRelativeIdeaTime
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Date
import kotlin.math.roundToInt

/**
 * List row mirroring iOS `BookListRow` across `COMPACT`, `COMFORTABLE`, and `EDITORIAL` densities.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookListRow(
    item: LibraryBookItem,
    coverIdentity: String,
    density: LibraryListDensity,
    displayMode: CoverDisplayMode,
    isTrash: Boolean,
    isConnected: Boolean,
    isSelecting: Boolean,
    isSelected: Boolean,
    isHighlighted: Boolean,
    isDownloading: Boolean,
    modifier: Modifier = Modifier,
    uploadProgress: UploadTransferProgress? = null,
    isHiddenEffective: Boolean,
    canOrganize: Boolean,
    canUploadToServer: Boolean,
    peekCover: CoverPeek,
    loadCover: CoverLoad,
    onOpen: () -> Unit,
    onOpenDetail: () -> Unit,
    onToggleSelect: () -> Unit,
    onOrganize: ((DirectoryKind) -> Unit)? = null,
    shelfMenu: ShelfMenu? = null,
    onTogglePin: (() -> Unit)? = null,
    onToggleHide: (() -> Unit)? = null,
    onMoveToTrash: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onPurge: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    onUploadToServer: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val coverTier = if (density == LibraryListDensity.EDITORIAL) CoverTier.MEDIUM else CoverTier.SMALL
    var coverBytes by remember(coverIdentity) { mutableStateOf(peekCover(item, coverTier)) }
    var coverLoadFinished by remember(coverIdentity) { mutableStateOf(coverBytes != null || !item.hasConfirmedCover) }
    var menuExpanded by remember { mutableStateOf(false) }
    val rowBounds = remember(item.stableId) { ContextMenuAnchorBounds() }
    val anchorKey = "book-row:${item.stableId}"
    val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey

    LaunchedEffect(coverIdentity) {
        if (coverBytes == null) {
            coverBytes = loadCover(item, coverTier)
        }
        coverLoadFinished = true
    }

    val isEditorial = density.showsAmbientBackground && !isTrash
    val coverWidth = when (density) {
        LibraryListDensity.COMPACT -> 54.dp
        LibraryListDensity.COMFORTABLE -> 68.dp
        LibraryListDensity.EDITORIAL -> 84.dp
    }
    val threeFour = displayMode == CoverDisplayMode.CROP_3X4
    val verticalPadding = when (density) {
        LibraryListDensity.COMPACT -> if (threeFour) 9.dp else 10.dp
        LibraryListDensity.COMFORTABLE -> if (threeFour) 10.dp else 12.dp
        LibraryListDensity.EDITORIAL -> if (threeFour) 11.dp else 12.dp
    }
    val textSpacing = when (density) {
        LibraryListDensity.COMPACT -> if (threeFour) 2.5.dp else 3.dp
        LibraryListDensity.COMFORTABLE -> if (threeFour) 4.dp else 6.dp
        LibraryListDensity.EDITORIAL -> if (threeFour) 5.dp else 6.dp
    }
    val hasActionButton = !isSelecting && !isTrash && density.showsActionButton
    val pinned = !isTrash && item.pinned
    val hidden = !isTrash && (item.hidden || isHiddenEffective)
    val palette = remember(item.paletteSeed, item.customPaletteId) {
        MorandiPalette.palette(item.paletteSeed, item.customPaletteId)
    }
    val ambient = palette.background(colors.isDark)
    val cardShape = ContinuousRoundedCornerShape(12.dp)

    val rowBackgroundModifier = if (isEditorial) {
        Modifier
            .clip(cardShape)
            .background(colors.surface)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        ambient.copy(alpha = if (colors.isDark) 0.34f else 0.42f),
                        ambient.copy(alpha = if (colors.isDark) 0.12f else 0.14f),
                        Color.Transparent,
                    ),
                ),
            )
            .border(
                width = 0.5.dp,
                color = if (isHighlighted) colors.ink.copy(alpha = 0.35f) else colors.cardBorder,
                shape = cardShape,
            )
    } else {
        Modifier
            .clip(cardShape)
            .background(colors.canvas)
            .then(
                if (isHighlighted) Modifier.border(1.5.dp, colors.ink.copy(alpha = 0.35f), cardShape)
                else Modifier,
            )
    }

    val onRowClick = {
        when {
            isSelecting -> onToggleSelect()
            hasActionButton -> onOpenDetail()
            else -> onOpen()
        }
    }

    @Composable
    fun RowBody(forPreview: Boolean) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(rowBackgroundModifier)
                .then(
                    if (forPreview) Modifier
                    else Modifier.combinedClickable(
                        onClick = onRowClick,
                        onLongClick = if (!isSelecting) ({
                            if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                contextMenu.show(
                                    BookdockContextMenuRequest(
                                        anchorKey = anchorKey,
                                        anchorBounds = rowBounds.rect,
                                        previewScale = 1.03f,
                                        previewShadowShape = cardShape,
                                        preview = {
                                            Box(Modifier.background(colors.surface, cardShape)) {
                                                RowBody(forPreview = true)
                                            }
                                        },
                                        menuContent = { _, runAfterDismiss ->
                                            BookListMenuItems(
                                                onAction = { action -> runAfterDismiss(action) },
                                                item = item,
                                                isTrash = isTrash,
                                                canOrganize = canOrganize,
                                                canUploadToServer = canUploadToServer,
                                                onOpenDetail = onOpenDetail,
                                                onOrganize = onOrganize,
                                                shelfMenu = shelfMenu,
                                                onTogglePin = onTogglePin,
                                                onToggleHide = onToggleHide,
                                                onMoveToTrash = onMoveToTrash,
                                                onRestore = onRestore,
                                                onPurge = onPurge,
                                                onDownload = onDownload,
                                                onRemoveDownload = onRemoveDownload,
                                                onUploadToServer = onUploadToServer,
                                            )
                                        },
                                    ),
                                )
                            } else {
                                menuExpanded = true
                            }
                        }) else null,
                    ),
                )
                .padding(
                    horizontal = if (isEditorial) 14.dp else 12.dp,
                    vertical = verticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        if (isSelecting) {
            Icon(
                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = null,
                tint = if (isSelected) colors.ink else colors.inkTertiary,
                modifier = Modifier.size(22.dp),
            )
        }

        BookCoverView(
            title = item.title,
            author = item.displayAuthor,
            format = item.format,
            paletteSeed = item.paletteSeed,
            customPaletteId = item.customPaletteId,
            coverBytes = coverBytes,
            coverIdentity = coverIdentity,
            displayMode = displayMode,
            compact = density == LibraryListDensity.COMPACT,
            dense = density == LibraryListDensity.EDITORIAL,
            tier = coverTier,
            isDownloading = isDownloading,
            uploadProgress = uploadProgress,
            showQuietPlaceholder = item.hasConfirmedCover && !coverLoadFinished,
            modifier = Modifier.width(coverWidth),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(textSpacing),
        ) {
            Text(
                text = item.title,
                fontSize = 17.sp,
                fontWeight = if (density == LibraryListDensity.COMPACT) FontWeight.Normal else FontWeight.SemiBold,
                color = colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (isTrash) {
                Text(
                    text = item.displayAuthor ?: item.format.uppercase(),
                    fontSize = 13.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val deletedAt = item.deletedAtMs
                    if (deletedAt != null && deletedAt > 0L) {
                        Text(
                            text = DateFormat.getMediumDateFormat(context).format(Date(deletedAt)),
                            fontSize = 11.5.sp,
                            color = colors.inkTertiary,
                        )
                    }
                    item.fileSize.takeIf { it > 0L }?.let { bytes ->
                        Text(
                            text = Formatter.formatShortFileSize(context, bytes),
                            fontSize = 11.5.sp,
                            color = colors.inkTertiary,
                        )
                    }
                    if (isConnected) {
                        Text(
                            text = stringResource(
                                if (item is LibraryBookItem.Device) R.string.source_device else R.string.source_server,
                            ),
                            fontSize = 11.sp,
                            color = colors.inkSecondary,
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = item.displayAuthor ?: item.format.uppercase(),
                            fontSize = 13.sp,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (density.showsTaxonomy) {
                            val category = when (item) {
                                is LibraryBookItem.Server -> item.book.categoryPath.lastOrNull()
                                is LibraryBookItem.Device -> null
                            }
                            val tags = when (item) {
                                is LibraryBookItem.Server -> item.book.tags.take(2)
                                is LibraryBookItem.Device -> emptyList()
                            }
                            if (category != null || tags.isNotEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (!category.isNullOrBlank()) {
                                        Text(
                                            text = category,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink.copy(alpha = 0.82f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .clip(ContinuousRoundedCornerShape(5.dp))
                                                .background(colors.ink.copy(alpha = if (colors.isDark) 0.12f else 0.06f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    tags.forEach { tag ->
                                        Text(
                                            text = "#$tag",
                                            fontSize = 10.5.sp,
                                            color = colors.inkSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (hasActionButton) {
                        Text(
                            text = stringResource(R.string.list_action_read),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.ink,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.ink.copy(alpha = if (colors.isDark) 0.18f else 0.08f))
                                .border(0.5.dp, colors.ink.copy(alpha = if (colors.isDark) 0.22f else 0.12f), CircleShape)
                                .clickable(role = Role.Button, onClick = onOpen)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                // Progress row
                val pct = item.progressPercent.coerceIn(0.0, 100.0)
                val progressLabel = item.progressDisplayText
                if (density.showsProgressBar && progressLabel != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.5.dp)
                                .clip(CircleShape)
                                .background(colors.ink.copy(alpha = if (colors.isDark) 0.16f else 0.09f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0.02f, 1f))
                                    .height(3.5.dp)
                                    .clip(CircleShape)
                                    .background(colors.ink.copy(alpha = 0.72f)),
                            )
                        }
                        Text(
                            text = progressLabel,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                        )
                    }
                } else if (!density.showsProgressBar && progressLabel != null) {
                    Text(
                        text = progressLabel,
                        fontSize = 11.5.sp,
                        color = colors.inkTertiary,
                    )
                }

                // Metadata + inline status indicators + menu button
                if (density.showsMetadata) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val lastRead = item.lastReadAtMs
                        if (lastRead != null && lastRead > 0L) {
                            Text(
                                text = formatRelativeIdeaTime(lastRead),
                                fontSize = 11.sp,
                                color = colors.inkTertiary,
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (pinned) {
                            Icon(
                                imageVector = Icons.Outlined.PushPin,
                                contentDescription = stringResource(R.string.book_pin),
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (hidden) {
                            Icon(
                                imageVector = Icons.Outlined.VisibilityOff,
                                contentDescription = stringResource(R.string.book_hidden_badge),
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        if (hasActionButton) {
                            BookListMoreMenu(
                                expanded = menuExpanded,
                                onExpandChange = { menuExpanded = it },
                                item = item,
                                isTrash = isTrash,
                                canOrganize = canOrganize,
                                canUploadToServer = canUploadToServer,
                                onOpenDetail = onOpenDetail,
                                onOrganize = onOrganize,
                                shelfMenu = shelfMenu,
                                onTogglePin = onTogglePin,
                                onToggleHide = onToggleHide,
                                onMoveToTrash = onMoveToTrash,
                                onRestore = onRestore,
                                onPurge = onPurge,
                                onDownload = onDownload,
                                onRemoveDownload = onRemoveDownload,
                                onUploadToServer = onUploadToServer,
                            )
                        }
                    }
                }
            }
        }

        if (!isSelecting && !hasActionButton) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                BookListMoreMenu(
                    expanded = menuExpanded,
                    onExpandChange = { menuExpanded = it },
                    item = item,
                    isTrash = isTrash,
                    canOrganize = canOrganize,
                    canUploadToServer = canUploadToServer,
                    onOpenDetail = onOpenDetail,
                    onOrganize = onOrganize,
                    shelfMenu = shelfMenu,
                    onTogglePin = onTogglePin,
                    onToggleHide = onToggleHide,
                    onMoveToTrash = onMoveToTrash,
                    onRestore = onRestore,
                    onPurge = onPurge,
                    onDownload = onDownload,
                    onRemoveDownload = onRemoveDownload,
                    onUploadToServer = onUploadToServer,
                )
                if (pinned || hidden) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (pinned) {
                            Icon(
                                imageVector = Icons.Outlined.PushPin,
                                contentDescription = stringResource(R.string.book_pin),
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        if (hidden) {
                            Icon(
                                imageVector = Icons.Outlined.VisibilityOff,
                                contentDescription = stringResource(R.string.book_hidden_badge),
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (isLifted) 0f else 1f)
            .contextMenuAnchor(rowBounds),
    ) {
        RowBody(forPreview = false)
    }
}

@Composable
private fun BookListMoreMenu(
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    item: LibraryBookItem,
    isTrash: Boolean,
    canOrganize: Boolean,
    canUploadToServer: Boolean,
    onOpenDetail: () -> Unit,
    onOrganize: ((DirectoryKind) -> Unit)?,
    shelfMenu: ShelfMenu?,
    onTogglePin: (() -> Unit)?,
    onToggleHide: (() -> Unit)?,
    onMoveToTrash: (() -> Unit)?,
    onRestore: (() -> Unit)?,
    onPurge: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onRemoveDownload: (() -> Unit)?,
    onUploadToServer: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    Box {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { onExpandChange(true) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.MoreHoriz,
                contentDescription = stringResource(R.string.batch_more),
                tint = colors.inkSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
        BookdockPopupMenu(
            expanded = expanded,
            onDismissRequest = { onExpandChange(false) },
        ) {
            BookListMenuItems(
                onAction = { action ->
                    onExpandChange(false)
                    action()
                },
                item = item,
                isTrash = isTrash,
                canOrganize = canOrganize,
                canUploadToServer = canUploadToServer,
                onOpenDetail = onOpenDetail,
                onOrganize = onOrganize,
                shelfMenu = shelfMenu,
                onTogglePin = onTogglePin,
                onToggleHide = onToggleHide,
                onMoveToTrash = onMoveToTrash,
                onRestore = onRestore,
                onPurge = onPurge,
                onDownload = onDownload,
                onRemoveDownload = onRemoveDownload,
                onUploadToServer = onUploadToServer,
            )
        }
    }
}

@Composable
private fun BookListMenuItems(
    onAction: (() -> Unit) -> Unit,
    item: LibraryBookItem,
    isTrash: Boolean,
    canOrganize: Boolean,
    canUploadToServer: Boolean,
    onOpenDetail: () -> Unit,
    onOrganize: ((DirectoryKind) -> Unit)?,
    shelfMenu: ShelfMenu?,
    onTogglePin: (() -> Unit)?,
    onToggleHide: (() -> Unit)?,
    onMoveToTrash: (() -> Unit)?,
    onRestore: (() -> Unit)?,
    onPurge: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onRemoveDownload: (() -> Unit)?,
    onUploadToServer: (() -> Unit)?,
) {
            if (isTrash) {
                onRestore?.let { action ->
                    BookdockMenuItem(
                        text = stringResource(R.string.trash_restore),
                        leadingIcon = { Icon(Icons.Outlined.RestoreFromTrash, null, Modifier.size(17.dp)) },
                        onClick = { onAction(action) },
                    )
                }
                onPurge?.let { action ->
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.trash_delete_permanently),
                        destructive = true,
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, Modifier.size(17.dp)) },
                        onClick = { onAction(action) },
                    )
                }
            } else {
                BookdockMenuItem(
                    text = stringResource(R.string.book_detail),
                    leadingIcon = { Icon(Icons.Outlined.Info, null, Modifier.size(17.dp)) },
                    onClick = { onAction(onOpenDetail) },
                )
                if (canOrganize && onOrganize != null) {
                    BookdockMenuItem(
                        text = stringResource(R.string.directory_move),
                        leadingIcon = { Icon(Icons.Outlined.Inbox, null, Modifier.size(17.dp)) },
                        onClick = { onAction { onOrganize(DirectoryKind.SHELF) } },
                    )
                } else if (canOrganize && shelfMenu != null) {
                    shelfMenu(item, { open -> open() }, { onAction {} })
                }
                if (item is LibraryBookItem.Server) {
                    if (item.isDownloaded && onRemoveDownload != null) {
                        BookdockMenuItem(
                            text = stringResource(R.string.remove_offline_copy),
                            leadingIcon = { Icon(Icons.Outlined.CloudOff, null, Modifier.size(17.dp)) },
                            onClick = { onAction(onRemoveDownload) },
                        )
                    } else if (!item.isDownloaded && onDownload != null) {
                        BookdockMenuItem(
                            text = stringResource(R.string.cache_for_offline),
                            leadingIcon = { Icon(Icons.Outlined.CloudDownload, null, Modifier.size(17.dp)) },
                            onClick = { onAction(onDownload) },
                        )
                    }
                }
                if (item is LibraryBookItem.Device && canUploadToServer && onUploadToServer != null) {
                    BookdockMenuItem(
                        text = stringResource(R.string.upload_book_to_server),
                        leadingIcon = { Icon(Icons.Outlined.CloudUpload, null, Modifier.size(17.dp)) },
                        onClick = { onAction(onUploadToServer) },
                    )
                }
                if (canOrganize && (onTogglePin != null || onToggleHide != null)) {
                    BookdockMenuDivider()
                    onTogglePin?.let { action ->
                        BookdockMenuItem(
                            text = stringResource(if (item.pinned) R.string.action_unpin else R.string.action_pin),
                            leadingIcon = { Icon(Icons.Outlined.PushPin, null, Modifier.size(17.dp)) },
                            onClick = { onAction(action) },
                        )
                    }
                    onToggleHide?.let { action ->
                        BookdockMenuItem(
                            text = stringResource(if (item.hidden) R.string.action_unhide else R.string.action_hide),
                            leadingIcon = {
                                Icon(
                                    if (item.hidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                    null,
                                    Modifier.size(17.dp),
                                )
                            },
                            onClick = { onAction(action) },
                        )
                    }
                }
                onMoveToTrash?.let { action ->
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.action_delete),
                        destructive = true,
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, Modifier.size(17.dp)) },
                        onClick = { onAction(action) },
                    )
                }
            }
}
