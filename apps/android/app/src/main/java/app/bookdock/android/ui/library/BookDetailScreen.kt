package app.bookdock.android.ui.library

import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockPrimaryButton
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class DetailMetric(
    val label: String,
    val primary: String,
    val secondary: String? = null,
)

private data class DetailInfoRow(
    val label: String,
    val value: String,
)

/**
 * Book detail view mirroring iOS `BookDetailView.swift`:
 * - Ambient Morandi top gradient derived from the book palette.
 * - Centered 184dp cover hero, series badge, title, author, and full-width pill primary button.
 * - Expandable description, horizontal highlight metrics strip, and expandable metadata group.
 */
@Composable
fun BookDetailScreen(
    item: LibraryBookItem,
    canOrganize: Boolean,
    loadCover: suspend (LibraryBookItem) -> ByteArray?,
    onOpenBook: () -> Unit,
    onSearchAuthor: (String) -> Unit,
    onTogglePin: () -> Unit,
    onToggleHide: () -> Unit,
    onDownload: (() -> Unit)?,
    onRemoveDownload: (() -> Unit)?,
    onMoveToTrash: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val scrollState = rememberScrollState()
    val showNavTitle by remember { derivedStateOf { scrollState.value > 220 } }

    var coverBytes by remember(item.stableId) { mutableStateOf<ByteArray?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var descriptionExpanded by remember { mutableStateOf(false) }
    var moreInfoExpanded by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }

    LaunchedEffect(item.stableId) {
        coverBytes = loadCover(item)
    }

    BackHandler(enabled = true) { onBack() }

    val palette = remember(item.paletteSeed, item.customPaletteId) {
        MorandiPalette.palette(item.paletteSeed, item.customPaletteId)
    }
    val ambientTint = palette.background(colors.isDark)

    val description = when (item) {
        is LibraryBookItem.Device -> item.book.fileMetadata?.description
        is LibraryBookItem.Server -> item.book.description
    }?.trim()?.takeIf { it.isNotEmpty() }

    val seriesText = when (item) {
        is LibraryBookItem.Device -> formatSeries(item.book.fileMetadata?.series, item.book.fileMetadata?.seriesIndex)
        is LibraryBookItem.Server -> formatSeries(item.book.series, item.book.seriesIndex)
    }

    val wordCount = (item as? LibraryBookItem.Server)?.book?.wordCount
    val language = when (item) {
        is LibraryBookItem.Device -> item.book.fileMetadata?.language
        is LibraryBookItem.Server -> item.book.language
    }?.takeIf { it.isNotBlank() }
    val published = when (item) {
        is LibraryBookItem.Device -> item.book.fileMetadata?.published
        is LibraryBookItem.Server -> item.book.published
    }?.takeIf { it.isNotBlank() }
    val publisher = when (item) {
        is LibraryBookItem.Device -> item.book.fileMetadata?.publisher
        is LibraryBookItem.Server -> item.book.publisher
    }?.takeIf { it.isNotBlank() }
    val isbn = when (item) {
        is LibraryBookItem.Device -> item.book.fileMetadata?.isbn
        is LibraryBookItem.Server -> item.book.isbn
    }?.takeIf { it.isNotBlank() }

    val metrics = buildList {
        if (wordCount != null && wordCount > 0) {
            if (wordCount >= 10_000) {
                val wan = String.format(locale, "%.1f", wordCount / 10_000.0)
                add(DetailMetric(stringResource(R.string.detail_metric_words), wan, "万字"))
            } else {
                add(DetailMetric(stringResource(R.string.detail_metric_words), wordCount.toString()))
            }
        }
        if (language != null) {
            add(DetailMetric(stringResource(R.string.detail_metric_language), language.uppercase(Locale.ROOT)))
        }
        if (published != null) {
            add(DetailMetric(stringResource(R.string.detail_metric_published), published.take(10)))
        }
        add(DetailMetric(stringResource(R.string.detail_metric_format), item.format.uppercase(Locale.ROOT)))
        if (item.fileSize > 0L) {
            val formatted = Formatter.formatShortFileSize(context, item.fileSize)
            val parts = formatted.split(" ", limit = 2)
            add(
                DetailMetric(
                    label = stringResource(R.string.detail_metric_size),
                    primary = parts.firstOrNull() ?: formatted,
                    secondary = parts.getOrNull(1),
                )
            )
        }
    }

    val infoRows = buildList {
        if (publisher != null) {
            add(DetailInfoRow(stringResource(R.string.detail_info_publisher), publisher))
        }
        if (isbn != null) {
            add(DetailInfoRow(stringResource(R.string.detail_info_isbn), isbn))
        }
        if (item.addedAtMs > 0L) {
            val formattedDate = DateFormat.getMediumDateFormat(context).format(Date(item.addedAtMs))
            add(DetailInfoRow(stringResource(R.string.detail_info_added_at), formattedDate))
        }
        if (item is LibraryBookItem.Device && item.book.fileName.isNotBlank()) {
            add(DetailInfoRow(stringResource(R.string.detail_info_filename), item.book.fileName))
        }
        add(
            DetailInfoRow(
                stringResource(R.string.detail_info_source),
                stringResource(if (item.isDevice) R.string.detail_source_device else R.string.detail_source_server),
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        // Ambient Morandi gradient at top (mirrors iOS BookDetailView background).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(440.dp)
                .background(
                    Brush.verticalGradient(
                        0.00f to ambientTint.copy(alpha = if (colors.isDark) 0.62f else 0.72f),
                        0.48f to ambientTint.copy(alpha = if (colors.isDark) 0.24f else 0.26f),
                        1.00f to Color.Transparent,
                    )
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            // Top bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(if (showNavTitle) colors.glassSurface else Color.Transparent)
                    .padding(horizontal = 8.dp),
            ) {
                BookdockIconButton(
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                if (showNavTitle) {
                    Text(
                        text = item.title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 52.dp),
                    )
                }
                val hasMenu = canOrganize || onDownload != null || onRemoveDownload != null
                if (hasMenu) {
                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        BookdockIconButton(
                            icon = Icons.Outlined.MoreHoriz,
                            contentDescription = stringResource(R.string.more_actions),
                            onClick = { menuExpanded = true },
                        )
                        BookdockPopupMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (canOrganize) {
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
                            if (item is LibraryBookItem.Server) {
                                if (item.isDownloaded && onRemoveDownload != null) {
                                    if (canOrganize) BookdockMenuDivider()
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
                                    if (canOrganize) BookdockMenuDivider()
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
                            if (canOrganize) {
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
                                        confirmingDelete = true
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (showNavTitle) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Hero cover
                Spacer(Modifier.height(8.dp))
                BookCoverView(
                    title = item.title,
                    author = item.displayAuthor,
                    format = item.format,
                    paletteSeed = item.paletteSeed,
                    customPaletteId = item.customPaletteId,
                    coverBytes = coverBytes,
                    displayMode = CoverDisplayMode.FULL_BOTTOM,
                    showPinnedBadge = item.pinned,
                    modifier = Modifier.width(180.dp),
                )

                // Title & author
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp, start = 28.dp, end = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (seriesText != null) {
                        Text(
                            text = seriesText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = item.title,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 29.sp,
                        color = colors.ink,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val authorText = item.displayAuthor
                    if (!authorText.isNullOrBlank()) {
                        Text(
                            text = authorText,
                            fontSize = 14.5.sp,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    val firstAuthor = authorText.substringBefore(" / ").trim()
                                    if (firstAuthor.isNotEmpty()) onSearchAuthor(firstAuthor)
                                }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }

                // Primary Read CTA button (mirrors iOS heroActionRow 50dp capsule)
                BookdockPrimaryButton(
                    onClick = onOpenBook,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 20.dp)
                        .height(48.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.MenuBook,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        if (item.progressPercent >= 0.5) {
                            val pct = item.progressPercent.coerceAtMost(100.0).roundToInt()
                            Text(
                                text = "${stringResource(R.string.continue_reading)} · $pct%",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.start_reading),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                // Content sections
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    if (description != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.detail_description),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                            )
                            Text(
                                text = description,
                                fontSize = 14.sp,
                                lineHeight = 21.sp,
                                color = colors.inkSecondary,
                                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (description.length > 100 || description.contains('\n')) {
                                Text(
                                    text = stringResource(
                                        if (descriptionExpanded) R.string.detail_collapse else R.string.detail_expand
                                    ),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.ink,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) { descriptionExpanded = !descriptionExpanded }
                                        .padding(vertical = 2.dp),
                                )
                            }
                        }
                    }

                    // Horizontal metrics strip
                    if (metrics.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                metrics.forEachIndexed { index, metric ->
                                    Column(
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = metric.label,
                                            fontSize = 11.5.sp,
                                            color = colors.inkTertiary,
                                        )
                                        Text(
                                            text = metric.primary,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.ink,
                                        )
                                        if (!metric.secondary.isNullOrBlank()) {
                                            Text(
                                                text = metric.secondary,
                                                fontSize = 11.sp,
                                                color = colors.inkSecondary,
                                            )
                                        }
                                    }
                                    if (index < metrics.lastIndex) {
                                        Box(
                                            modifier = Modifier
                                                .width(0.5.dp)
                                                .height(34.dp)
                                                .background(colors.hairline),
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        }
                    }

                    // Expandable More Info section
                    if (infoRows.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { moreInfoExpanded = !moreInfoExpanded }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.detail_more_info),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                )
                                Icon(
                                    imageVector = if (moreInfoExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                    tint = colors.inkSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            AnimatedVisibility(visible = moreInfoExpanded) {
                                BookdockGroupedCard {
                                    infoRows.forEachIndexed { index, row ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 44.dp)
                                                .padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Text(
                                                text = row.label,
                                                fontSize = 13.5.sp,
                                                color = colors.inkSecondary,
                                            )
                                            Spacer(Modifier.weight(1f))
                                            Text(
                                                text = row.value,
                                                fontSize = 13.5.sp,
                                                color = colors.ink,
                                                textAlign = TextAlign.End,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (index < infoRows.lastIndex) {
                                            BookdockInsetDivider(startIndent = 16.dp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmingDelete) {
        BookdockDialog(
            onDismissRequest = { confirmingDelete = false },
            title = stringResource(R.string.move_to_trash_title_fmt, item.title),
            message = stringResource(R.string.move_to_trash_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.move_to_trash_keep_data),
                emphasized = true,
                onClick = {
                    confirmingDelete = false
                    onMoveToTrash(false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.move_to_trash_clear_data),
                destructive = true,
                onClick = {
                    confirmingDelete = false
                    onMoveToTrash(true)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmingDelete = false },
            )
        }
    }
}

private fun formatSeries(series: String?, index: Double?): String? {
    val name = series?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (index == null) return name
    val intVal = index.toInt()
    val num = if (intVal.toDouble() == index) intVal.toString() else index.toString()
    return "$name · #$num"
}
