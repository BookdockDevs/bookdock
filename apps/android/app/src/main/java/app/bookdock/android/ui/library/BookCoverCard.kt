package app.bookdock.android.ui.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun BookCoverView(
    title: String,
    author: String?,
    format: String,
    paletteSeed: String,
    customPaletteId: String?,
    coverBytes: ByteArray?,
    displayMode: CoverDisplayMode,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showPinnedBadge: Boolean = false,
) {
    val dark = BookdockTheme.colors.isDark
    val palette = remember(paletteSeed, customPaletteId) {
        MorandiPalette.palette(paletteSeed, customPaletteId)
    }
    var bitmap by remember(coverBytes) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(coverBytes) {
        bitmap = if (coverBytes != null && coverBytes.isNotEmpty()) {
            withContext(Dispatchers.Default) {
                runCatching { BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.size) }.getOrNull()
            }
        } else {
            null
        }
    }

    val shape = RoundedCornerShape(
        topStart = if (compact) 1.dp else 1.5.dp,
        bottomStart = if (compact) 1.dp else 1.5.dp,
        topEnd = if (compact) 2.5.dp else 4.dp,
        bottomEnd = if (compact) 2.5.dp else 4.dp,
    )
    val aspect = when (displayMode) {
        CoverDisplayMode.CROP_2X3 -> 2f / 3f
        CoverDisplayMode.FULL_BOTTOM, CoverDisplayMode.CROP_3X4 -> 3f / 4f
    }

    val loaded = bitmap
    val artworkAspect = if (loaded != null && displayMode == CoverDisplayMode.FULL_BOTTOM) {
        loaded.width.toFloat() / loaded.height
    } else {
        aspect
    }
    val artworkSize = if (artworkAspect < aspect) {
        Modifier.fillMaxHeight().aspectRatio(artworkAspect, matchHeightConstraintsFirst = true)
    } else {
        Modifier.fillMaxWidth().aspectRatio(artworkAspect)
    }

    Box(
        modifier = modifier.aspectRatio(aspect),
        contentAlignment = if (displayMode == CoverDisplayMode.FULL_BOTTOM) Alignment.BottomCenter else Alignment.Center,
    ) {
        Box(
            modifier = artworkSize
                .shadow(
                    elevation = 6.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = 0.10f),
                    spotColor = Color.Black.copy(alpha = 0.16f),
                )
                .clip(shape)
                .background(palette.background(dark)),
        ) {
            if (loaded != null) {
                Image(
                    bitmap = loaded.asImageBitmap(),
                    contentDescription = title,
                    contentScale = if (displayMode == CoverDisplayMode.FULL_BOTTOM) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                MorandiCoverPlaceholder(
                    title = title,
                    author = author,
                    format = format,
                    palette = palette,
                    dark = dark,
                    compact = compact,
                )
            }

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            0.000f to Color.Black.copy(alpha = 0.04f),
                            0.014f to Color.White.copy(alpha = 0.06f),
                            0.032f to Color.Black.copy(alpha = 0.08f),
                            0.050f to Color.White.copy(alpha = 0.05f),
                            0.085f to Color.Transparent,
                        )
                    )
                    .border(
                        BorderStroke(0.5.dp, Color.Black.copy(alpha = if (dark) 0.18f else 0.05f)),
                        shape = shape,
                    )
            )

            if (showPinnedBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(20.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MorandiCoverPlaceholder(
    title: String,
    author: String?,
    format: String,
    palette: MorandiPalette,
    dark: Boolean,
    compact: Boolean,
) {
    val fg = palette.foreground(dark)
    if (compact) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = title.take(2),
                color = fg,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Surface(
            color = fg.copy(alpha = 0.12f),
            shape = CircleShape,
        ) {
            Text(
                text = format.uppercase(),
                color = fg.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 9.sp,
                ),
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                color = fg,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (!author.isNullOrBlank()) {
                Text(
                    text = author,
                    color = fg.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BookGridCard(
    item: LibraryBookItem,
    displayMode: CoverDisplayMode,
    isHighlighted: Boolean,
    isDownloading: Boolean,
    isTrashMode: Boolean = false,
    canOrganize: Boolean = true,
    loadCover: suspend (LibraryBookItem) -> ByteArray?,
    onOpen: () -> Unit,
    onOpenDetail: (() -> Unit)? = null,
    onTogglePin: (() -> Unit)? = null,
    onToggleHide: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    onMoveToTrash: (() -> Unit)? = null,
    onRestoreFromTrash: (() -> Unit)? = null,
    onPurgeFromTrash: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    var coverBytes by remember(item.stableId) { mutableStateOf<ByteArray?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(item.stableId) {
        coverBytes = loadCover(item)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (item.hidden && !isTrashMode) 0.62f else 1f),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isHighlighted) {
                        Modifier.border(
                            width = 2.dp,
                            color = colors.ink,
                            shape = RoundedCornerShape(6.dp),
                        )
                    } else {
                        Modifier
                    }
                )
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = { menuExpanded = true },
                )
        ) {
            BookCoverView(
                title = item.title,
                author = item.displayAuthor,
                format = item.format,
                paletteSeed = item.paletteSeed,
                customPaletteId = item.customPaletteId,
                coverBytes = coverBytes,
                displayMode = displayMode,
                modifier = Modifier.fillMaxWidth(),
                showPinnedBadge = item.pinned && !isTrashMode,
            )

            if (item.hidden && !isTrashMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(5.dp)
                        .size(20.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VisibilityOff,
                        contentDescription = stringResource(R.string.book_hidden_badge),
                        tint = Color.White,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }

            if (isDownloading) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                    )
                }
            }
        }

        // Compact footer row mirroring iOS BookGridCard (24dp height instead of M3's 48dp IconButton).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!isTrashMode && item.progressPercent >= 0.5) {
                val pct = item.progressPercent.coerceAtMost(100.0).roundToInt()
                Text(
                    text = "$pct%",
                    fontSize = 11.5.sp,
                    color = colors.inkTertiary,
                    modifier = Modifier.padding(start = 1.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Box {
                val moreLabel = stringResource(R.string.more_actions)
                Box(
                    modifier = Modifier
                        .size(width = 28.dp, height = 24.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { menuExpanded = true }
                        .semantics { contentDescription = moreLabel },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreHoriz,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(17.dp),
                    )
                }
                BookdockPopupMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    if (isTrashMode) {
                        if (onRestoreFromTrash != null) {
                            BookdockMenuItem(
                                text = stringResource(R.string.trash_restore),
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.RestoreFromTrash,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRestoreFromTrash()
                                },
                            )
                        }
                        if (onPurgeFromTrash != null) {
                            BookdockMenuDivider()
                            BookdockMenuItem(
                                text = stringResource(R.string.trash_delete_permanently),
                                destructive = true,
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = null,
                                        tint = colors.destructive,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onPurgeFromTrash()
                                },
                            )
                        }
                    } else {
                        BookdockMenuItem(
                            text = stringResource(
                                if (item.progressPercent >= 0.5) R.string.continue_reading else R.string.start_reading
                            ),
                            leadingIcon = {
                                Icon(
                                    Icons.AutoMirrored.Outlined.MenuBook,
                                    contentDescription = null,
                                    tint = colors.ink,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onOpen()
                            },
                        )
                        if (onOpenDetail != null) {
                            BookdockMenuItem(
                                text = stringResource(R.string.book_detail),
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Info,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onOpenDetail()
                                },
                            )
                        }
                        if (canOrganize && (onTogglePin != null || onToggleHide != null)) {
                            BookdockMenuDivider()
                            if (onTogglePin != null) {
                                BookdockMenuItem(
                                    text = stringResource(if (item.pinned) R.string.book_unpin else R.string.book_pin),
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.PushPin,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onTogglePin()
                                    },
                                )
                            }
                            if (onToggleHide != null) {
                                BookdockMenuItem(
                                    text = stringResource(if (item.hidden) R.string.book_unhide else R.string.book_hide),
                                    leadingIcon = {
                                        Icon(
                                            if (item.hidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onToggleHide()
                                    },
                                )
                            }
                        }
                        if (item is LibraryBookItem.Server) {
                            if (item.isDownloaded && onRemoveDownload != null) {
                                BookdockMenuDivider()
                                BookdockMenuItem(
                                    text = stringResource(R.string.remove_offline_copy),
                                    destructive = true,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.CloudOff,
                                            contentDescription = null,
                                            tint = colors.destructive,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onRemoveDownload()
                                    },
                                )
                            } else if (!item.isDownloaded && onDownload != null) {
                                BookdockMenuDivider()
                                BookdockMenuItem(
                                    text = stringResource(R.string.cache_for_offline),
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.CloudDownload,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDownload()
                                    },
                                )
                            }
                        }
                        if (canOrganize && onMoveToTrash != null) {
                            BookdockMenuDivider()
                            BookdockMenuItem(
                                text = stringResource(R.string.action_delete),
                                destructive = true,
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = null,
                                        tint = colors.destructive,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onMoveToTrash()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
