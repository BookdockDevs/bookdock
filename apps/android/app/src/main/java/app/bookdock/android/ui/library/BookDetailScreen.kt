package app.bookdock.android.ui.library

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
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
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ServerBook
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.bookdockFrostStyle
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor

private data class DetailMetric(
    val label: String,
    val primary: String,
    val secondary: String? = null,
)

private data class DetailInfoRow(
    val label: String,
    val value: String,
    val copyable: Boolean = false,
)

private data class CoverAccent(
    val ambientLight: Color,
    val ambientDark: Color,
    val buttonBgLight: Color,
    val buttonFgLight: Color,
    val buttonBgDark: Color,
    val buttonFgDark: Color,
)

/**
 * Book detail view mirroring iOS `BookDetailView.swift`:
 * - Dominant color extraction from the real cover image (falls back to Morandi palette).
 * - Ambient top gradient, dual-shadow 184dp cover hero, series badge, title, clickable author with chevron,
 *   and cover-accented capsule read button.
 * - Real overflow-checked description expansion, horizontal highlight metrics strip, copyable metadata rows,
 *   and server detail retry affordance.
 */
@Composable
fun BookDetailScreen(
    item: LibraryBookItem,
    coverIdentity: String,
    canOrganize: Boolean,
    isEffectivelyHidden: Boolean = item.hidden,
    detailLoadFailed: Boolean = false,
    sharedVersions: List<ServerBook> = emptyList(),
    canRead: Boolean = true,
    onSelectVersion: (String) -> Unit = {},
    onChangeSharedVisibility: ((Boolean) -> Unit)? = null,
    peekCover: (LibraryBookItem) -> ByteArray? = { null },
    loadCover: suspend (LibraryBookItem) -> ByteArray?,
    onRetryLoadDetail: () -> Unit = {},
    onShowToast: (String) -> Unit = {},
    onOpenBook: () -> Unit,
    onSearchAuthor: (String) -> Unit,
    onFilterSeries: (String) -> Unit,
    onOrganize: ((DirectoryKind) -> Unit)? = null,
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

    var coverBytes by remember(coverIdentity) { mutableStateOf(peekCover(item)) }
    var coverAccent by remember(coverIdentity) { mutableStateOf<CoverAccent?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var versionMenuExpanded by remember { mutableStateOf(false) }
    var descriptionExpanded by remember(item.stableId) { mutableStateOf(false) }
    var descriptionTruncated by remember(item.stableId) { mutableStateOf(false) }
    var moreInfoExpanded by remember(item.stableId) { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val selectedLinkId = (item as? LibraryBookItem.Server)?.book?.libraryVersionLinkId
    var confirmingLastVersion by remember(item.stableId, selectedLinkId) { mutableStateOf(false) }

    LaunchedEffect(coverIdentity) {
        val bytes = coverBytes ?: loadCover(item)
        coverBytes = bytes
        coverAccent = if (bytes != null && bytes.isNotEmpty()) {
            withContext(Dispatchers.Default) { extractCoverAccent(bytes) }
        } else {
            null
        }
    }

    BackHandler(enabled = true) { onBack() }

    val palette = remember(item.paletteSeed, item.customPaletteId) {
        MorandiPalette.palette(item.paletteSeed, item.customPaletteId)
    }
    val accent = coverAccent
    val ambientTint = when {
        accent != null && colors.isDark -> accent.ambientDark
        accent != null -> accent.ambientLight
        else -> palette.background(colors.isDark)
    }
    val primaryBtnBg = when {
        accent != null && colors.isDark -> accent.buttonBgDark
        accent != null -> accent.buttonBgLight
        else -> colors.ink
    }
    val primaryBtnFg = when {
        accent != null && colors.isDark -> accent.buttonFgDark
        accent != null -> accent.buttonFgLight
        else -> colors.canvas
    }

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
            add(DetailInfoRow(stringResource(R.string.detail_info_isbn), isbn, copyable = true))
        }
        if (item.addedAtMs > 0L) {
            val formattedDate = DateFormat.getMediumDateFormat(context).format(Date(item.addedAtMs))
            add(DetailInfoRow(stringResource(R.string.detail_info_added_at), formattedDate))
        }
        if (item is LibraryBookItem.Device && item.book.fileName.isNotBlank()) {
            add(DetailInfoRow(stringResource(R.string.detail_info_filename), item.book.fileName, copyable = true))
        }
        add(
            DetailInfoRow(
                stringResource(R.string.detail_info_source),
                stringResource(if (item.isDevice) R.string.detail_source_device else R.string.detail_source_server),
            )
        )
    }

    val copiedToast = stringResource(R.string.copied_to_clipboard)
    val topBarHazeState = rememberHazeState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas),
    ) {
        // Wrap ambient gradient and scrolling content in a single Haze source for the frosted top bar.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(topBarHazeState),
        ) {
            // Ambient gradient at top derived from cover dominant color or Morandi palette.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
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
                    .verticalScroll(scrollState)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(top = 48.dp, bottom = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Hero cover with layered ambient shadow and natural aspect ratio mirroring iOS BookDetailView
                Spacer(Modifier.height(8.dp))
                val heroShadowColor = if (accent != null) ambientTint else Color.Black
                BookCoverView(
                    title = item.title,
                    author = item.displayAuthor,
                    format = item.format,
                    paletteSeed = item.paletteSeed,
                    customPaletteId = item.customPaletteId,
                    coverBytes = coverBytes,
                    displayMode = CoverDisplayMode.FULL_BOTTOM,
                    naturalAspectInFullMode = true,
                    showPinnedBadge = item.pinned,
                    showHiddenBadge = isEffectivelyHidden,
                    heroShadowColor = heroShadowColor,
                    modifier = Modifier.width(184.dp),
                )

                // Title & clickable author with chevron
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp, start = 28.dp, end = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    val series = item.seriesName
                    if (seriesText != null && !series.isNullOrBlank()) {
                        Text(
                            text = seriesText,
                            modifier = Modifier.clickable(role = Role.Button) { onFilterSeries(series) },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = item.title,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 30.sp,
                        color = colors.ink,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val authorText = item.displayAuthor
                    if (!authorText.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    item.authorNames.firstOrNull()?.let(onSearchAuthor)
                                }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = authorText,
                                fontSize = 14.5.sp,
                                color = colors.inkSecondary,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                if (item is LibraryBookItem.Server && sharedVersions.size > 1) {
                    Box(modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp)) {
                        Text(
                            text = stringResource(R.string.shared_version_selected, versionTitle(item.book)),
                            color = colors.inkSecondary,
                            modifier = Modifier.clickable(role = Role.Button) { versionMenuExpanded = true }.padding(8.dp),
                        )
                        BookdockPopupMenu(
                            expanded = versionMenuExpanded,
                            onDismissRequest = { versionMenuExpanded = false },
                        ) {
                            sharedVersions.forEach { version ->
                                val linkId = version.libraryVersionLinkId ?: return@forEach
                                BookdockMenuItem(
                                    text = versionTitle(version),
                                    selected = linkId == item.book.libraryVersionLinkId,
                                    onClick = {
                                        versionMenuExpanded = false
                                        onSelectVersion(linkId)
                                    },
                                )
                            }
                        }
                    }
                }
                if (item is LibraryBookItem.Server && item.book.sharedLibraryId != null && item.book.effectiveHidden == true) {
                    val reason = when {
                        item.book.versionStatus == "unlisted" -> R.string.shared_version_unlisted
                        item.book.hidden -> R.string.shared_work_hidden
                        item.book.hiddenReason == "tag" -> R.string.shared_work_tag_hidden
                        item.book.hiddenReason == "category" -> R.string.shared_work_category_hidden
                        else -> R.string.shared_work_inherited_hidden
                    }
                    Text(
                        text = stringResource(reason),
                        fontSize = 13.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                    )
                }

                // Primary Read CTA button tinted with cover accent
                Button(
                    onClick = onOpenBook,
                    enabled = canRead,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = primaryBtnBg,
                        contentColor = primaryBtnFg,
                    ),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 20.dp)
                        .height(50.dp),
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

                if (detailLoadFailed) {
                    Text(
                        text = "${stringResource(R.string.detail_load_failed)} · ${stringResource(R.string.action_retry)}",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onRetryLoadDetail)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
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
                                onTextLayout = { layoutResult ->
                                    if (!descriptionExpanded) {
                                        descriptionTruncated = layoutResult.hasVisualOverflow
                                    }
                                },
                            )
                            if (descriptionTruncated || descriptionExpanded) {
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

                    // Expandable More Info section with copyable ISBN / filename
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
                                        val rowModifier = if (row.copyable) {
                                            Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 44.dp)
                                                .clickable(role = Role.Button) {
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                    cm?.setPrimaryClip(ClipData.newPlainText(row.label, row.value))
                                                    onShowToast(copiedToast)
                                                }
                                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                        } else {
                                            Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 44.dp)
                                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                        }
                                        Row(
                                            modifier = rowModifier,
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (row.copyable) {
                                                Icon(
                                                    imageVector = Icons.Outlined.ContentCopy,
                                                    contentDescription = null,
                                                    tint = colors.inkTertiary,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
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

        // Frosted top bar floating above scrolling detail content (mirrors iOS BookDetailView).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .then(
                    if (showNavTitle) {
                        Modifier.hazeEffect(
                            state = topBarHazeState,
                            style = bookdockFrostStyle(),
                        )
                    } else {
                        Modifier
                    },
                )
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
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
                val hasMenu = canOrganize || onDownload != null || onRemoveDownload != null || onChangeSharedVisibility != null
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
                                if (onOrganize != null) DeviceOrganizationActions { kind ->
                                    menuExpanded = false
                                    onOrganize(kind)
                                }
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
                            if (item is LibraryBookItem.Server && onChangeSharedVisibility != null) {
                                BookdockMenuItem(
                                    text = stringResource(if (item.book.hidden) R.string.shared_work_show else R.string.shared_work_hide),
                                    onClick = { menuExpanded = false; onChangeSharedVisibility(true) },
                                )
                                BookdockMenuItem(
                                    text = stringResource(if (item.book.versionStatus == "unlisted") R.string.shared_version_list else R.string.shared_version_unlist),
                                    onClick = {
                                        menuExpanded = false
                                        if (item.book.versionStatus != "unlisted" && sharedVersions.none {
                                            it.libraryVersionLinkId != selectedLinkId && it.versionStatus == "published"
                                        }) {
                                            confirmingLastVersion = true
                                        } else {
                                            onChangeSharedVisibility(false)
                                        }
                                    },
                                )
                                BookdockMenuDivider()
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
        }
    }

    if (confirmingLastVersion && onChangeSharedVisibility != null) {
        BookdockDialog(
            onDismissRequest = { confirmingLastVersion = false },
            title = stringResource(R.string.shared_version_last_unlist_title),
            message = stringResource(R.string.shared_version_last_unlist_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.shared_version_unlist),
                destructive = true,
                onClick = {
                    confirmingLastVersion = false
                    onChangeSharedVisibility(false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { confirmingLastVersion = false },
            )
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

private fun versionTitle(book: ServerBook): String =
    book.versionName?.takeIf { it.isNotBlank() } ?: book.format.uppercase()

private fun formatSeries(series: String?, index: Double?): String? {
    val name = series?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (index == null) return name
    val intVal = index.toInt()
    val num = if (intVal.toDouble() == index) intVal.toString() else index.toString()
    return "$name · #$num"
}

private fun extractCoverAccent(bytes: ByteArray): CoverAccent? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 48) {
        sampleSize *= 2
    }
    val bmp = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize },
    ) ?: return null

    var sumR = 0.0
    var sumG = 0.0
    var sumB = 0.0
    var weightSum = 0.0
    val hsv = FloatArray(3)
    for (y in 0 until bmp.height) {
        for (x in 0 until bmp.width) {
            val pixel = bmp.getPixel(x, y)
            if (AndroidColor.alpha(pixel) < 200) continue
            AndroidColor.colorToHSV(pixel, hsv)
            val s = hsv[1]
            val v = hsv[2]
            if (v < 0.08f || v > 0.96f) continue
            val weight = (0.25 + s * 1.6) * (1.0 - kotlin.math.abs(v - 0.55) * 0.5)
            sumR += AndroidColor.red(pixel) * weight
            sumG += AndroidColor.green(pixel) * weight
            sumB += AndroidColor.blue(pixel) * weight
            weightSum += weight
        }
    }
    bmp.recycle()
    if (weightSum <= 0.0) return null

    val avgColor = AndroidColor.rgb(
        (sumR / weightSum).roundToInt().coerceIn(0, 255),
        (sumG / weightSum).roundToInt().coerceIn(0, 255),
        (sumB / weightSum).roundToInt().coerceIn(0, 255),
    )
    AndroidColor.colorToHSV(avgColor, hsv)
    val hue = hsv[0]
    val sat = hsv[1]

    val ambientLight = Color(AndroidColor.HSVToColor(floatArrayOf(hue, (sat * 0.45f).coerceIn(0.06f, 0.34f), 0.90f)))
    val ambientDark = Color(AndroidColor.HSVToColor(floatArrayOf(hue, (sat * 0.55f).coerceIn(0.10f, 0.44f), 0.34f)))
    val buttonBgLight = Color(AndroidColor.HSVToColor(floatArrayOf(hue, (sat * 0.72f).coerceIn(0.08f, 0.56f), 0.28f)))
    val buttonBgDark = Color(AndroidColor.HSVToColor(floatArrayOf(hue, (sat * 0.32f).coerceIn(0.05f, 0.26f), 0.88f)))
    val buttonFgLight = if (buttonBgLight.luminance() > 0.45f) Color(0xFF1C1917) else Color.White
    val buttonFgDark = if (buttonBgDark.luminance() > 0.45f) Color(0xFF1C1917) else Color.White

    return CoverAccent(
        ambientLight = ambientLight,
        ambientDark = ambientDark,
        buttonBgLight = buttonBgLight,
        buttonFgLight = buttonFgLight,
        buttonBgDark = buttonBgDark,
        buttonFgDark = buttonFgDark,
    )
}
