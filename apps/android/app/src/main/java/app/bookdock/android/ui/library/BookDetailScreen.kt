package app.bookdock.android.ui.library

import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.archiveWordMetric
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.text.format.Formatter
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.get
import androidx.core.graphics.scale
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.model.ReaderReadStatus
import app.bookdock.android.model.ServerBook
import app.bookdock.android.ui.ActiveUpload
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogActionRow
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.UploadDetailBanner
import app.bookdock.android.ui.components.bookdockFrostStyle
import app.bookdock.android.ui.components.consumeChromePointers
import app.bookdock.android.ui.theme.BookdockTheme
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class DetailMetric(
    val id: String,
    val label: String,
    val primary: String,
    val secondary: String? = null,
    val onClick: (() -> Unit)? = null,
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

private val coverAccentCache = LruCache<String, CoverAccent>(128)

internal suspend fun warmCoverAccent(identity: String, bytes: ByteArray) {
    if (coverAccentCache[identity] != null) return
    val accent = withContext(Dispatchers.Default) { extractCoverAccent(bytes) }
    if (accent != null) coverAccentCache.put(identity, accent)
}

internal fun evictCoverAccent(identity: String) {
    coverAccentCache.remove(identity)
}

private val PUBLISHED_ISO_PATTERN =
    Regex("""^(\d{4}-\d{2}-\d{2})[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?$""", RegexOption.IGNORE_CASE)

/**
 * Book detail view mirroring iOS `BookDetailView.swift`:
 * - Fixed 184dp 3:4 bottom-aligned cover hero without shelf badges.
 * - Hue-bucket dominant color extraction (12 buckets) with 300ms animated transitions.
 * - Scroll-position-driven frosted top bar with 180ms transition and 780dp max content width.
 * - Series chevron, 25sp bold title, ideographic-comma clickable authors, solid-icon CTA button with
 *   tabular digits and 0.97x / 0.84 alpha 140ms press feedback.
 * - Description header with inline animated expand/collapse, clickable `#tag` flow chips,
 *   category-first metrics strip, and open more-info rows (all shown when <= 4 rows).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookDetailScreen(
    item: LibraryBookItem,
    coverIdentity: String,
    categoryPath: List<String> = emptyList(),
    tags: List<String> = emptyList(),
    canOrganize: Boolean,
    detailLoadFailed: Boolean = false,
    detailLoading: Boolean = false,
    hasCachedDetail: Boolean = true,
    sharedVersions: List<ServerBook> = emptyList(),
    sharedVisibilitySaving: Boolean = false,
    canManageShared: Boolean = false,
    canRead: Boolean = true,
    canEditMetadataNow: Boolean = true,
    canShareLinkNow: Boolean = true,
    updatingReadStatus: Boolean = false,
    collecting: Boolean = false,
    alreadyCollected: Boolean = false,
    onSelectVersion: (String) -> Unit = {},
    onUpdateReadStatus: ((ReaderReadStatus) -> Unit)? = null,
    onCollectSharedVersion: (() -> Unit)? = null,
    onToggleSharedWorkPin: (() -> Unit)? = null,
    onChangeSharedVisibility: ((Boolean) -> Unit)? = null,
    onDeleteSharedWork: (() -> Unit)? = null,
    onDeleteSharedVersion: (() -> Unit)? = null,
    shelfMenu: ShelfMenu? = null,
    onEditMetadata: (() -> Unit)? = null,
    onRebuildToc: (() -> Unit)? = null,
    onOpenArchive: (() -> Unit)? = null,
    onExportBook: (() -> Unit)? = null,
    onShareLink: (() -> Unit)? = null,
    onExportCover: (suspend (ByteArray) -> Pair<java.io.File, String>?)? = null,
    loadFullCover: suspend (LibraryBookItem.Server) -> ByteArray? = { null },
    peekCover: CoverPeek = { _, _ -> null },
    loadCover: CoverLoad,
    loadCoverBridge: CoverLoad = { _, _ -> null },
    onRetryLoadDetail: () -> Unit = {},
    onShowToast: (String) -> Unit = {},
    onOpenBook: () -> Unit,
    onSearchAuthor: (String) -> Unit,
    onFilterSeries: (String) -> Unit,
    onFilterCategory: (List<String>) -> Unit = {},
    onFilterTag: (String) -> Unit = {},
    onDownload: (() -> Unit)?,
    onRemoveDownload: (() -> Unit)?,
    activeUpload: ActiveUpload? = null,
    canUploadToServer: Boolean = false,
    onUploadToServer: (() -> Unit)? = null,
    onCancelUpload: (() -> Unit)? = null,
    duplicateUploadTitle: String? = null,
    onConfirmPurgeDuplicate: (() -> Unit)? = null,
    onDismissDuplicate: (() -> Unit)? = null,
    onMoveToTrash: (Boolean) -> Unit,
    onBack: () -> Unit,
    reviewSection: (@Composable () -> Unit)? = null,
    canWriteReview: Boolean = false,
    hasOwnReview: Boolean = false,
    onComposeReview: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val scrollState = rememberScrollState()

    var viewportTop by remember { mutableFloatStateOf(0f) }
    var titleTop by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val threshold = with(LocalDensity.current) { 12.dp.toPx() }
    val showNavTitle by remember(threshold) {
        derivedStateOf { titleTop < viewportTop - threshold }
    }
    val navTitleAlpha by animateFloatAsState(
        targetValue = if (showNavTitle) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "detailNavTitleAlpha",
    )

    var coverBytes by remember(coverIdentity) { mutableStateOf(peekCover(item, CoverTier.LARGE)) }
    var bridgeCoverBytes by remember(coverIdentity) { mutableStateOf<ByteArray?>(null) }
    var coverLoadFinished by remember(coverIdentity) { mutableStateOf(coverBytes != null || !item.hasConfirmedCover) }
    var coverAccent by remember(coverIdentity) { mutableStateOf(coverAccentCache[coverIdentity]) }
    var menuExpanded by remember { mutableStateOf(false) }
    var versionMenuExpanded by remember { mutableStateOf(false) }
    var statusMenuExpanded by remember { mutableStateOf(false) }
    var descriptionExpanded by remember(item.stableId) { mutableStateOf(false) }
    var descriptionTruncated by remember(item.stableId) { mutableStateOf(false) }
    var moreInfoExpanded by remember(item.stableId) { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingMigrate by remember(item.stableId) { mutableStateOf(false) }
    val selectedLinkId = (item as? LibraryBookItem.Server)?.book?.libraryVersionLinkId
    var confirmingLastVersion by remember(item.stableId, selectedLinkId) { mutableStateOf(false) }
    var confirmingDeleteVersion by remember(item.stableId, selectedLinkId) { mutableStateOf(false) }
    var confirmingDeleteWork by remember(item.stableId) { mutableStateOf(false) }
    var showCoverViewer by remember(coverIdentity) { mutableStateOf(false) }

    val isSharedBook = item is LibraryBookItem.Server && item.book.sharedLibraryId != null
    val isInitialDetailLoading = item is LibraryBookItem.Server && detailLoading && !hasCachedDetail
    var showDelayedPlaceholder by remember(item.stableId) { mutableStateOf(false) }
    LaunchedEffect(isInitialDetailLoading, item.stableId) {
        if (isInitialDetailLoading) {
            delay(350)
            showDelayedPlaceholder = true
        } else {
            showDelayedPlaceholder = false
        }
    }

    LaunchedEffect(coverIdentity) {
        if (coverBytes == null) {
            val bridgeJob = launch {
                val bridge = loadCoverBridge(item, CoverTier.LARGE)
                if (coverBytes == null && bridge != null && bridge.isNotEmpty()) {
                    bridgeCoverBytes = bridge
                    warmCoverAccent(coverIdentity, bridge)
                    coverAccent = coverAccentCache[coverIdentity]
                }
            }
            val bytes = loadCover(item, CoverTier.LARGE)
            bridgeJob.cancel()
            if (bytes != null) warmCoverAccent(coverIdentity, bytes)
            coverAccent = coverAccentCache[coverIdentity]
            coverBytes = bytes
            if (bytes == null) bridgeCoverBytes = null
        } else {
            coverBytes?.let { warmCoverAccent(coverIdentity, it) }
            coverAccent = coverAccentCache[coverIdentity]
        }
        coverLoadFinished = true
    }

    BackHandler(enabled = true) { onBack() }

    val palette = remember(item.paletteSeed, item.customPaletteId) {
        MorandiPalette.palette(item.paletteSeed, item.customPaletteId)
    }
    val detailSecondary = if (colors.isDark) colors.inkSecondary else colors.inkSecondary.copy(alpha = 0.86f)
    val accent = coverAccent
    val targetAmbientTint = when {
        accent != null && colors.isDark -> accent.ambientDark
        accent != null -> accent.ambientLight
        else -> palette.background(colors.isDark)
    }
    val targetBtnBg = when {
        accent != null && colors.isDark -> accent.buttonBgDark
        accent != null -> accent.buttonBgLight
        else -> colors.ink
    }
    val targetBtnFg = when {
        accent != null && colors.isDark -> accent.buttonFgDark
        accent != null -> accent.buttonFgLight
        else -> colors.canvas
    }

    val ambientTint by animateColorAsState(
        targetValue = targetAmbientTint,
        animationSpec = tween(durationMillis = 300),
        label = "detailAmbientTint",
    )
    val primaryBtnBg by animateColorAsState(
        targetValue = targetBtnBg,
        animationSpec = tween(durationMillis = 300),
        label = "detailPrimaryBtnBg",
    )
    val primaryBtnFg by animateColorAsState(
        targetValue = targetBtnFg,
        animationSpec = tween(durationMillis = 300),
        label = "detailPrimaryBtnFg",
    )

    val description = when (item) {
        is LibraryBookItem.Device -> item.book.effectiveMetadata.description
        is LibraryBookItem.Server -> item.book.description
    }?.trim()?.takeIf { it.isNotEmpty() }

    val seriesText = when (item) {
        is LibraryBookItem.Device -> formatSeries(item.book.effectiveMetadata.series, item.book.effectiveMetadata.seriesIndex)
        is LibraryBookItem.Server -> formatSeries(item.book.series, item.book.seriesIndex)
    }

    val wordCount = (item as? LibraryBookItem.Server)?.book?.wordCount
    val language = when (item) {
        is LibraryBookItem.Device -> item.book.effectiveMetadata.language
        is LibraryBookItem.Server -> item.book.language
    }?.takeIf { it.isNotBlank() }
    val published = when (item) {
        is LibraryBookItem.Device -> item.book.effectiveMetadata.published
        is LibraryBookItem.Server -> item.book.published
    }?.takeIf { it.isNotBlank() }
    val publisher = when (item) {
        is LibraryBookItem.Device -> item.book.effectiveMetadata.publisher
        is LibraryBookItem.Server -> item.book.publisher
    }?.takeIf { it.isNotBlank() }
    val isbn = when (item) {
        is LibraryBookItem.Device -> item.book.effectiveMetadata.isbn
        is LibraryBookItem.Server -> item.book.isbn
    }?.takeIf { it.isNotBlank() }

    val metrics = buildList {
        val leafCategory = categoryPath.lastOrNull()?.takeIf { it.isNotBlank() }
        if (leafCategory != null) {
            val parent = if (categoryPath.size > 1) categoryPath.dropLast(1).joinToString(" / ") else null
            add(
                DetailMetric(
                    id = "category",
                    label = stringResource(R.string.detail_metric_category),
                    primary = leafCategory,
                    secondary = parent,
                    onClick = { onFilterCategory(categoryPath) },
                ),
            )
        }
        if (wordCount != null && wordCount > 0) {
            val words = archiveWordMetric(wordCount, locale.language == "en")
            add(DetailMetric("words", stringResource(R.string.detail_metric_words), words.value, words.unit))
        }
        if (language != null) {
            add(
                DetailMetric(
                    id = "language",
                    label = stringResource(R.string.detail_metric_language),
                    primary = languageMetricCode(language),
                    secondary = formatLanguage(language, locale),
                ),
            )
        }
        if (published != null) {
            val split = splitDateMetric(formatPublishedDate(published), locale)
            add(
                DetailMetric(
                    id = "published",
                    label = stringResource(R.string.detail_metric_published),
                    primary = split.first,
                    secondary = split.second,
                ),
            )
        }
        add(DetailMetric("format", stringResource(R.string.detail_metric_format), item.format.uppercase(Locale.ROOT)))
        if (item.fileSize > 0L) {
            val formatted = Formatter.formatShortFileSize(context, item.fileSize)
            val parts = formatted.split(" ", limit = 2)
            add(
                DetailMetric(
                    id = "size",
                    label = stringResource(R.string.detail_metric_size),
                    primary = parts.firstOrNull() ?: formatted,
                    secondary = parts.getOrNull(1),
                ),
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
        if (item is LibraryBookItem.Server && !isSharedBook && (item.book.ideaLibraryId != null || item.book.source != null)) {
            val sourceName = item.book.sourceLibraryName?.takeIf { it.isNotBlank() }
            val sourceValue = if (sourceName != null && !item.book.sourceUnavailable) {
                sourceName
            } else {
                stringResource(R.string.detail_info_source_unavailable)
            }
            add(DetailInfoRow(stringResource(R.string.detail_info_source_library), sourceValue))
        }
        if (item.addedAtMs > 0L) {
            val formattedDate = remember(item.addedAtMs) {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(item.addedAtMs))
            }
            add(DetailInfoRow(stringResource(R.string.detail_info_added_at), formattedDate))
        }
        if (item is LibraryBookItem.Device && item.book.fileName.isNotBlank()) {
            add(DetailInfoRow(stringResource(R.string.detail_info_filename), item.book.fileName, copyable = true))
        }
    }

    val copiedToast = stringResource(R.string.copied_to_clipboard)
    val topBarHazeState = rememberHazeState()
    val orderedSharedVersions = remember(sharedVersions) {
        sharedVersions.inVersionNumberOrder()
    }
    val readableSharedVersions = remember(sharedVersions) {
        sharedVersions.filter { it.readable }
    }
    val hasTags = tags.isNotEmpty()
    val subjects = when (item) {
        is LibraryBookItem.Device -> item.book.effectiveMetadata.subjects
        is LibraryBookItem.Server -> item.book.subjects
    }
    val shouldFoldInfo = infoRows.size + (if (subjects.isEmpty()) 0 else 1) > 4
    val visibleInfoRows = if (shouldFoldInfo && !moreInfoExpanded) infoRows.take(3) else infoRows
    val versionPickerDisabled = isInitialDetailLoading || sharedVisibilitySaving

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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
                    .background(
                        Brush.verticalGradient(
                            0.00f to ambientTint.copy(alpha = if (colors.isDark) 0.62f else 0.72f),
                            0.48f to ambientTint.copy(alpha = if (colors.isDark) 0.24f else 0.26f),
                            1.00f to Color.Transparent,
                        ),
                    ),
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(top = app.bookdock.android.ui.stableStatusTopPadding())
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(top = 48.dp, bottom = 36.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 780.dp)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(8.dp))
                    val heroShadowColor = if (accent != null) ambientTint else Color.Black
                    BookCoverView(
                        title = item.title,
                        author = item.authorNames.joinToString("、").ifEmpty { item.displayAuthor },
                        format = item.format,
                        paletteSeed = item.paletteSeed,
                        customPaletteId = item.customPaletteId,
                        coverBytes = coverBytes,
                        coverIdentity = coverIdentity,
                        bridgeCoverBytes = bridgeCoverBytes,
                        displayMode = CoverDisplayMode.FULL_BOTTOM,
                        naturalAspectInFullMode = false,
                        showPinnedBadge = false,
                        showHiddenBadge = false,
                        heroShadowColor = heroShadowColor,
                        showQuietPlaceholder = item.hasConfirmedCover && !coverLoadFinished,
                        modifier = Modifier
                            .width(184.dp)
                            .then(
                                if ((coverBytes ?: bridgeCoverBytes) != null && onExportCover != null) {
                                    Modifier.clickable(role = Role.Image) { showCoverViewer = true }
                                } else {
                                    Modifier
                                },
                            ),
                    )

                    // Series, title, and clickable authors
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp, start = 28.dp, end = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val series = item.seriesName
                        if (seriesText != null && !series.isNullOrBlank()) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onFilterSeries(series) }
                                    .padding(horizontal = 8.dp)
                                    .padding(bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = seriesText,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    letterSpacing = 0.3.sp,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        Text(
                            text = item.title,
                            fontSize = 25.sp,
                            lineHeight = 30.sp,
                            letterSpacing = 0.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.ink,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.onGloballyPositioned { coords ->
                                titleTop = coords.positionInRoot().y
                            },
                        )
                        val authorText = item.authorNames.takeIf { it.isNotEmpty() }?.joinToString("、")
                        if (!authorText.isNullOrBlank()) {
                            Row(
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) {
                                        item.authorNames.firstOrNull()?.let(onSearchAuthor)
                                    }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = authorText,
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    letterSpacing = 0.sp,
                                    color = detailSecondary,
                                    textAlign = TextAlign.Center,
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

                    // Primary CTA button with iOS press scale/alpha feedback
                    val ctaInteraction = remember { MutableInteractionSource() }
                    val ctaPressed by ctaInteraction.collectIsPressedAsState()
                    val ctaScale by animateFloatAsState(
                        targetValue = if (ctaPressed && canRead) 0.97f else 1f,
                        animationSpec = tween(durationMillis = 140),
                        label = "detailCtaScale",
                    )
                    val ctaAlpha by animateFloatAsState(
                        targetValue = when {
                            !canRead -> 0.45f
                            ctaPressed -> 0.84f
                            else -> 1f
                        },
                        animationSpec = tween(durationMillis = 140),
                        label = "detailCtaAlpha",
                    )

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 20.dp, bottom = 6.dp)
                            .graphicsLayer {
                                scaleX = ctaScale
                                scaleY = ctaScale
                                alpha = ctaAlpha
                            }
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(primaryBtnBg)
                            .clickable(
                                enabled = canRead,
                                role = Role.Button,
                                interactionSource = ctaInteraction,
                                indication = null,
                                onClick = onOpenBook,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_detail_open_book),
                                contentDescription = null,
                                tint = primaryBtnFg,
                                modifier = Modifier.size(17.dp),
                            )
                            val progressLabel = item.progressDisplayText
                            if (progressLabel != null) {
                                Text(
                                    text = stringResource(R.string.continue_reading),
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    letterSpacing = 0.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryBtnFg,
                                )
                                Text(
                                    text = "·",
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    letterSpacing = 0.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryBtnFg.copy(alpha = 0.55f),
                                )
                                Text(
                                    text = progressLabel,
                                    style = TextStyle(
                                        fontSize = 15.sp,
                                        lineHeight = 20.sp,
                                        letterSpacing = 0.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = primaryBtnFg,
                                        fontFeatureSettings = "tnum",
                                    ),
                                )
                            } else if (item.hasStartedReading) {
                                Text(
                                    text = stringResource(R.string.continue_reading),
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    letterSpacing = 0.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryBtnFg,
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.start_reading),
                                    fontSize = 15.sp,
                                    lineHeight = 20.sp,
                                    letterSpacing = 0.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = primaryBtnFg,
                                )
                            }
                        }
                    }

                    // Secondary action row (iOS HStack): read status or collect pill + Reading Archive capsule.
                    val currentReadStatus = when (item) {
                        is LibraryBookItem.Device -> ReaderReadStatus.fromRaw(item.book.readStatus)
                        is LibraryBookItem.Server -> ReaderReadStatus.fromRaw(item.book.readStatus)
                    }
                    val secondaryPillBg = if (colors.isDark) Color.White.copy(alpha = 0.06f) else colors.surface.copy(alpha = 0.68f)
                    val showReadStatusPill = canOrganize && !isSharedBook && onUpdateReadStatus != null
                    val showCollectPill = !showReadStatusPill && isSharedBook && onCollectSharedVersion != null
                    val showArchiveCapsule = onOpenArchive != null && (!isSharedBook || alreadyCollected)
                    if (showReadStatusPill || showCollectPill || showArchiveCapsule) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showReadStatusPill && onUpdateReadStatus != null) {
                                Box(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(44.dp)
                                            .clip(CircleShape)
                                            .background(secondaryPillBg)
                                            .border(1.dp, colors.ink.copy(alpha = 0.18f), CircleShape)
                                            .alpha(if (updatingReadStatus) 0.55f else 1f)
                                            .clickable(enabled = !updatingReadStatus, role = Role.Button) {
                                                statusMenuExpanded = true
                                            }
                                            .padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                    ) {
                                        Icon(
                                            imageVector = readStatusIcon(currentReadStatus),
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = stringResource(readStatusLabelRes(currentReadStatus)),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Icon(
                                            imageVector = Icons.Outlined.ExpandMore,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    Box(Modifier.align(Alignment.Center).width(196.dp).height(44.dp)) {
                                        BookdockPopupMenu(
                                            expanded = statusMenuExpanded,
                                            modifier = Modifier.width(196.dp),
                                            onDismissRequest = { statusMenuExpanded = false },
                                        ) {
                                            ReaderReadStatus.entries.forEach { status ->
                                                val isSelected = currentReadStatus == status
                                                BookdockMenuItem(
                                                    text = stringResource(readStatusLabelRes(status)),
                                                    selected = isSelected,
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = if (isSelected) Icons.Outlined.Check else readStatusIcon(status),
                                                            contentDescription = null,
                                                            tint = colors.ink,
                                                            modifier = Modifier.size(17.dp),
                                                        )
                                                    },
                                                    onClick = {
                                                        statusMenuExpanded = false
                                                        if (!isSelected) onUpdateReadStatus(status)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            } else if (showCollectPill && onCollectSharedVersion != null) {
                                val collectEnabled = !alreadyCollected && !collecting && item.book.libraryVersionLinkId != null && canRead
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(CircleShape)
                                        .background(secondaryPillBg)
                                        .border(
                                            1.dp,
                                            colors.ink.copy(alpha = if (alreadyCollected) 0.10f else 0.18f),
                                            CircleShape,
                                        )
                                        .alpha(if (!collectEnabled && !alreadyCollected && !collecting) 0.5f else 1f)
                                        .clickable(enabled = collectEnabled, role = Role.Button, onClick = onCollectSharedVersion)
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                ) {
                                    if (collecting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(15.dp),
                                            strokeWidth = 2.dp,
                                            color = colors.ink,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (alreadyCollected) Icons.Outlined.Check else Icons.Outlined.Add,
                                            contentDescription = null,
                                            tint = if (alreadyCollected) colors.inkSecondary else colors.ink,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                    Text(
                                        text = stringResource(if (alreadyCollected) R.string.shared_collect_added else R.string.shared_collect_add),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (alreadyCollected) colors.inkSecondary else colors.ink,
                                        maxLines = 1,
                                    )
                                }
                            }

                            if (showArchiveCapsule && onOpenArchive != null) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(CircleShape)
                                        .background(secondaryPillBg)
                                        .border(1.dp, colors.ink.copy(alpha = 0.18f), CircleShape)
                                        .clickable(role = Role.Button, onClick = onOpenArchive)
                                        .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoStories,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.archive_book_entry),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = activeUpload != null && activeUpload.isVisible,
                        enter = fadeIn(tween(220)) + expandVertically(tween(260)),
                        exit = fadeOut(tween(180)) + shrinkVertically(tween(220)),
                    ) {
                        if (activeUpload != null) {
                            UploadDetailBanner(
                                upload = activeUpload,
                                onCancel = { onCancelUpload?.invoke() },
                                modifier = Modifier
                                    .padding(horizontal = 20.dp)
                                    .padding(top = 14.dp),
                            )
                        }
                    }

                    // Shared version picker placed below action row (mirrors iOS)
                    if (item is LibraryBookItem.Server && readableSharedVersions.size > 1) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(top = 12.dp),
                        ) {
                            val selectedLabel = versionLabel(item.book, orderedSharedVersions, context, markDefault = true)
                            Row(
                                modifier = Modifier
                                    .alpha(if (versionPickerDisabled) 0.45f else 1f)
                                    .clip(CircleShape)
                                    .clickable(enabled = !versionPickerDisabled, role = Role.Button) {
                                        versionMenuExpanded = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = selectedLabel,
                                    fontSize = 14.sp,
                                    color = colors.inkSecondary,
                                )
                                Icon(
                                    imageVector = Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                    tint = colors.inkTertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            BookdockPopupMenu(
                                expanded = versionMenuExpanded,
                                onDismissRequest = { versionMenuExpanded = false },
                            ) {
                                readableSharedVersions.forEach { version ->
                                    val linkId = version.libraryVersionLinkId ?: return@forEach
                                    val fullLabel = versionLabel(version, orderedSharedVersions, context, markDefault = true)
                                    BookdockMenuItem(
                                        text = fullLabel,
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
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(top = 8.dp),
                        )
                    }

                    if (detailLoadFailed) {
                        val retryLabel = if (isSharedBook) {
                            stringResource(R.string.detail_reload_versions)
                        } else {
                            stringResource(R.string.action_retry)
                        }
                        Text(
                            text = retryLabel,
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
                            .padding(top = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(26.dp),
                    ) {
                        // Description + clickable tag chips
                        if (description != null || hasTags) {
                            Column(modifier = Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (description != null) {
                                    Column(
                                        modifier = Modifier.animateContentSize(animationSpec = tween(durationMillis = 200)),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.detail_description),
                                                fontSize = 20.sp,
                                                lineHeight = 24.sp,
                                                letterSpacing = 0.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.ink,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (descriptionTruncated || descriptionExpanded) {
                                                Text(
                                                    text = stringResource(
                                                        if (descriptionExpanded) R.string.detail_collapse else R.string.detail_expand,
                                                    ),
                                                    fontSize = 15.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.inkSecondary,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable(role = Role.Button) { descriptionExpanded = !descriptionExpanded }
                                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = description,
                                            fontSize = 15.sp,
                                            lineHeight = 23.sp,
                                            letterSpacing = 0.sp,
                                            color = detailSecondary,
                                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 4,
                                            overflow = TextOverflow.Ellipsis,
                                            onTextLayout = { layoutResult ->
                                                if (!descriptionExpanded) {
                                                    descriptionTruncated = layoutResult.hasVisualOverflow
                                                }
                                            },
                                        )
                                    }
                                }

                                if (hasTags) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        tags.forEach { tag ->
                                            Row(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(colors.surfaceMuted.copy(alpha = 0.8f))
                                                    .clickable(role = Role.Button) { onFilterTag(tag) }
                                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = "#",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.inkTertiary,
                                                )
                                                Text(
                                                    text = tag,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = colors.inkSecondary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (showDelayedPlaceholder) {
                            Box(Modifier.padding(horizontal = 20.dp)) { DetailDescriptionPlaceholder() }
                        }

                        // Metrics strip: equal width for <= 3 items, horizontal scroll for > 3 items
                        if (!isInitialDetailLoading || metrics.any { it.id != "size" && it.id != "format" }) {
                            Column {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), thickness = 0.5.dp, color = colors.hairline)
                                if (metrics.size <= 3) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        metrics.forEachIndexed { index, metric ->
                                            if (index > 0) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(0.5.dp)
                                                        .height(42.dp)
                                                        .background(colors.hairline.copy(alpha = colors.hairline.alpha * 0.68f)),
                                                )
                                            }
                                            DetailMetricColumn(
                                                metric = metric,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState())
                                            .padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        metrics.forEachIndexed { index, metric ->
                                            if (index > 0) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(0.5.dp)
                                                        .height(42.dp)
                                                        .background(colors.hairline.copy(alpha = colors.hairline.alpha * 0.68f)),
                                                )
                                            }
                                            DetailMetricColumn(
                                                metric = metric,
                                                modifier = Modifier
                                                    .padding(horizontal = 8.dp)
                                                    .widthIn(min = 86.dp),
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), thickness = 0.5.dp, color = colors.hairline)
                            }
                        } else if (showDelayedPlaceholder) {
                            Box(Modifier.padding(horizontal = 20.dp)) { DetailMetricsPlaceholder() }
                        }

                        // Open metadata section: all rows visible when <= 4, fold beyond 4
                        if (infoRows.isNotEmpty() || subjects.isNotEmpty()) {
                            Column(
                                modifier = Modifier.padding(horizontal = 20.dp).animateContentSize(animationSpec = tween(durationMillis = 200)),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                visibleInfoRows.forEach { row ->
                                    val rowModifier = if (row.copyable) {
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable(role = Role.Button) {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText(row.label, row.value))
                                                onShowToast(copiedToast)
                                            }
                                            .padding(vertical = 2.dp)
                                    } else {
                                        Modifier.fillMaxWidth()
                                    }
                                    Row(
                                        modifier = rowModifier,
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(
                                            text = row.label,
                                            fontSize = 15.sp,
                                            color = colors.inkSecondary,
                                        )
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.End),
                                        ) {
                                            Text(
                                                text = row.value,
                                                fontSize = 15.sp,
                                                color = colors.ink,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (row.copyable) {
                                                Icon(
                                                    imageVector = Icons.Outlined.ContentCopy,
                                                    contentDescription = null,
                                                    tint = colors.inkTertiary,
                                                    modifier = Modifier.size(13.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                if (subjects.isNotEmpty() && (!shouldFoldInfo || moreInfoExpanded)) {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(stringResource(R.string.detail_subjects), fontSize = 15.sp, color = colors.inkSecondary)
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            subjects.forEach { subject ->
                                                Text(
                                                    text = subject,
                                                    fontSize = 12.sp,
                                                    color = colors.inkSecondary,
                                                    modifier = Modifier.clip(CircleShape)
                                                        .background(colors.surfaceMuted.copy(alpha = 0.8f))
                                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                if (shouldFoldInfo) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button) { moreInfoExpanded = !moreInfoExpanded }
                                            .padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (moreInfoExpanded) R.string.detail_collapse else R.string.detail_expand_more,
                                            ),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.inkSecondary,
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            imageVector = if (moreInfoExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (reviewSection != null) {
                        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                            reviewSection()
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
                    if (navTitleAlpha > 0.01f) {
                        Modifier.hazeEffect(
                            state = topBarHazeState,
                            style = bookdockFrostStyle(),
                        ) { alpha = navTitleAlpha }
                    } else {
                        Modifier
                    },
                )
                .consumeChromePointers()
                .padding(top = app.bookdock.android.ui.stableStatusTopPadding())
                .onGloballyPositioned { coords ->
                    viewportTop = coords.positionInRoot().y + coords.size.height
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 8.dp),
            ) {
                BookdockIconButton(
                    icon = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.action_back),
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                if (navTitleAlpha > 0.01f) {
                    Text(
                        text = item.title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 52.dp)
                            .alpha(navTitleAlpha),
                    )
                }
                val hasServerDownloadAction = item is LibraryBookItem.Server && canRead &&
                    ((item.isDownloaded && onRemoveDownload != null) || (!item.isDownloaded && onDownload != null))
                val hasSharedWorkActions = item is LibraryBookItem.Server && isSharedBook && canManageShared &&
                    (onToggleSharedWorkPin != null || onChangeSharedVisibility != null)
                val hasSharedDeleteVersion = item is LibraryBookItem.Server && isSharedBook &&
                    onDeleteSharedVersion != null && (canManageShared || item.book.maintainable) &&
                    (sharedVersions.size > 1 || !canManageShared)
                val hasSharedDeleteWork = item is LibraryBookItem.Server && isSharedBook &&
                    onDeleteSharedWork != null && canManageShared
                val hasUploadAction = item is LibraryBookItem.Device && canUploadToServer && onUploadToServer != null
                val hasEditAction = onEditMetadata != null && (canOrganize || (isSharedBook && canManageShared))
                val hasRebuildTocAction = onRebuildToc != null && canOrganize && !isSharedBook &&
                    item.format.equals("txt", ignoreCase = true)
                val hasExportAction = onExportBook != null && canRead
                val hasShareLinkAction = onShareLink != null
                val hasMenu = hasEditAction || hasRebuildTocAction || canOrganize || hasUploadAction || hasExportAction || hasShareLinkAction ||
                    hasServerDownloadAction || hasSharedWorkActions || hasSharedDeleteVersion || hasSharedDeleteWork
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
                            var shelves by remember(item.stableId) { mutableStateOf(false) }
                            if (shelves && shelfMenu != null) {
                                shelfMenu(item, { action -> menuExpanded = false; action() }) { shelves = false }
                                return@BookdockPopupMenu
                            }
                            if (hasShareLinkAction) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.action_share),
                                    enabled = canShareLinkNow,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Share,
                                            contentDescription = null,
                                            tint = if (canShareLinkNow) colors.ink else colors.inkTertiary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onShareLink()
                                    },
                                )
                            }
                            if (canWriteReview && onComposeReview != null) {
                                BookdockMenuItem(
                                    text = stringResource(if (hasOwnReview) R.string.review_edit else R.string.review_write),
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (hasOwnReview) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onComposeReview()
                                    },
                                )
                            }
                            if (hasShareLinkAction || (canWriteReview && onComposeReview != null)) {
                                BookdockMenuDivider()
                            }
                            if (hasEditAction) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.book_edit_metadata),
                                    enabled = canEditMetadataNow,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Edit,
                                            contentDescription = null,
                                            tint = if (canEditMetadataNow) colors.ink else colors.inkTertiary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onEditMetadata()
                                    },
                                )
                            }
                            if (canOrganize && shelfMenu != null) ShelfMenuEntry { shelves = true }
                            if (hasRebuildTocAction) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.toc_rebuild_action),
                                    enabled = canEditMetadataNow,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.FormatListNumbered,
                                            contentDescription = null,
                                            tint = if (canEditMetadataNow) colors.ink else colors.inkTertiary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onRebuildToc()
                                    },
                                )
                            }
                            if (hasEditAction && (hasServerDownloadAction || hasUploadAction || hasExportAction)) {
                                BookdockMenuDivider()
                            }
                            if (hasServerDownloadAction) {
                                if (item.isDownloaded && onRemoveDownload != null) {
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
                            if (hasUploadAction) {
                                BookdockMenuItem(
                                    text = stringResource(
                                        if (activeUpload != null) R.string.upload_book_in_progress
                                        else R.string.upload_book_to_server,
                                    ),
                                    enabled = activeUpload == null,
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.CloudUpload,
                                            contentDescription = null,
                                            tint = if (activeUpload != null) colors.inkTertiary else colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        confirmingMigrate = true
                                    },
                                )
                            }
                            if (hasExportAction) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.book_export_file),
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Download,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onExportBook()
                                    },
                                )
                            }
                            if (hasSharedWorkActions) {
                                if (hasServerDownloadAction || hasExportAction || hasEditAction) BookdockMenuDivider()
                                if (onToggleSharedWorkPin != null) {
                                    BookdockMenuItem(
                                        text = stringResource(if (item.book.pinned) R.string.book_unpin else R.string.book_pin),
                                        enabled = !sharedVisibilitySaving,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.PushPin,
                                                contentDescription = null,
                                                tint = if (sharedVisibilitySaving) colors.inkTertiary else colors.ink,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            onToggleSharedWorkPin()
                                        },
                                    )
                                }
                                if (onChangeSharedVisibility != null) {
                                    val workInheritedHidden = item.book.workEffectiveHidden == true && !item.book.hidden
                                    if (workInheritedHidden) {
                                        BookdockMenuItem(
                                            text = stringResource(
                                                if (item.book.hiddenReason == "tag") R.string.shared_work_tag_hidden
                                                else R.string.shared_work_category_hidden,
                                            ),
                                            enabled = false,
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Outlined.VisibilityOff,
                                                    contentDescription = null,
                                                    tint = colors.inkTertiary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            onClick = {},
                                        )
                                    } else {
                                        val isSingleUnlisted = sharedVersions.size == 1 && item.book.versionStatus == "unlisted"
                                        val workDisplayHidden = item.book.hidden || isSingleUnlisted
                                        BookdockMenuItem(
                                            text = stringResource(if (workDisplayHidden) R.string.shared_work_show else R.string.shared_work_hide),
                                            enabled = !sharedVisibilitySaving,
                                            leadingIcon = {
                                                Icon(
                                                    if (workDisplayHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                                    contentDescription = null,
                                                    tint = if (sharedVisibilitySaving) colors.inkTertiary else colors.ink,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                onChangeSharedVisibility(true)
                                            },
                                        )
                                    }
                                    if (sharedVersions.size > 1) {
                                        val isVersionUnlisted = item.book.versionStatus == "unlisted"
                                        BookdockMenuItem(
                                            text = stringResource(if (isVersionUnlisted) R.string.shared_version_list else R.string.shared_version_unlist),
                                            enabled = !sharedVisibilitySaving,
                                            leadingIcon = {
                                                Icon(
                                                    if (isVersionUnlisted) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                                    contentDescription = null,
                                                    tint = if (sharedVisibilitySaving) colors.inkTertiary else colors.ink,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                if (!isVersionUnlisted && sharedVersions.none {
                                                        it.libraryVersionLinkId != selectedLinkId && it.versionStatus == "published"
                                                    }
                                                ) {
                                                    confirmingLastVersion = true
                                                } else {
                                                    onChangeSharedVisibility(false)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            if (hasSharedDeleteVersion || hasSharedDeleteWork) {
                                if (hasServerDownloadAction || hasSharedWorkActions) BookdockMenuDivider()
                                if (hasSharedDeleteVersion) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.shared_delete_version),
                                        destructive = true,
                                        enabled = !sharedVisibilitySaving,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.Delete,
                                                contentDescription = null,
                                                tint = if (sharedVisibilitySaving) colors.inkTertiary else colors.destructive,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            confirmingDeleteVersion = true
                                        },
                                    )
                                }
                                if (hasSharedDeleteWork) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.shared_delete_work),
                                        destructive = true,
                                        enabled = !sharedVisibilitySaving,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.Delete,
                                                contentDescription = null,
                                                tint = if (sharedVisibilitySaving) colors.inkTertiary else colors.destructive,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            confirmingDeleteWork = true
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

            if (navTitleAlpha > 0.01f) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = colors.hairline.copy(alpha = colors.hairline.alpha * navTitleAlpha),
                )
            }
        }
    }

    val viewerFallbackCover = coverBytes ?: bridgeCoverBytes
    if (showCoverViewer && viewerFallbackCover != null && onExportCover != null) {
        var original by remember(coverIdentity) { mutableStateOf<ByteArray?>(null) }
        LaunchedEffect(coverIdentity) {
            if (item is LibraryBookItem.Server) original = loadFullCover(item)
        }
        val visibleCover = original ?: viewerFallbackCover
        BookCoverViewerDialog(
            title = item.title,
            coverBytes = visibleCover,
            onExportCover = { onExportCover(visibleCover) },
            onShowToast = onShowToast,
            onDismiss = { showCoverViewer = false },
        )
    }

    if (confirmingLastVersion && onChangeSharedVisibility != null && item is LibraryBookItem.Server) {
        val label = versionLabel(item.book, orderedSharedVersions, context)
        BookdockDialog(
            onDismissRequest = { confirmingLastVersion = false },
            title = stringResource(R.string.shared_hide_last_version_title_fmt, label),
            message = stringResource(R.string.shared_hide_last_version_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingLastVersion = false },
                trailingText = stringResource(R.string.shared_version_unlist),
                onTrailingClick = {
                    confirmingLastVersion = false
                    onChangeSharedVisibility(false)
                },
                trailingDestructive = true,
            )
        }
    }

    if (confirmingDeleteVersion && onDeleteSharedVersion != null && item is LibraryBookItem.Server) {
        val label = versionLabel(item.book, orderedSharedVersions, context)
        val messageRes = if (sharedVersions.size <= 1) {
            R.string.shared_delete_last_version_message
        } else {
            R.string.shared_delete_version_message
        }
        BookdockDialog(
            onDismissRequest = { confirmingDeleteVersion = false },
            title = stringResource(R.string.shared_delete_version_title_fmt, label),
            message = stringResource(messageRes),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingDeleteVersion = false },
                trailingText = stringResource(R.string.shared_delete_version),
                onTrailingClick = {
                    confirmingDeleteVersion = false
                    onDeleteSharedVersion()
                },
                trailingDestructive = true,
            )
        }
    }

    if (confirmingDeleteWork && onDeleteSharedWork != null) {
        BookdockDialog(
            onDismissRequest = { confirmingDeleteWork = false },
            title = stringResource(R.string.shared_delete_work_title_fmt, item.title),
            message = stringResource(R.string.shared_delete_work_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingDeleteWork = false },
                trailingText = stringResource(R.string.shared_delete_work),
                onTrailingClick = {
                    confirmingDeleteWork = false
                    onDeleteSharedWork()
                },
                trailingDestructive = true,
            )
        }
    }

    if (confirmingMigrate && onUploadToServer != null) {
        BookdockDialog(
            onDismissRequest = { confirmingMigrate = false },
            title = stringResource(R.string.upload_book_confirm_title_fmt, item.title),
            message = stringResource(R.string.upload_book_confirm_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = { confirmingMigrate = false },
                trailingText = stringResource(R.string.upload_book_confirm_action),
                onTrailingClick = {
                    confirmingMigrate = false
                    onUploadToServer()
                },
                trailingEmphasized = true,
            )
        }
    }

    if (duplicateUploadTitle != null && onConfirmPurgeDuplicate != null && onDismissDuplicate != null) {
        BookdockDialog(
            onDismissRequest = onDismissDuplicate,
            title = stringResource(R.string.upload_book_duplicate_title_fmt, duplicateUploadTitle),
            message = stringResource(R.string.upload_book_duplicate_message),
        ) {
            BookdockDialogActionRow(
                leadingText = stringResource(R.string.action_cancel),
                onLeadingClick = onDismissDuplicate,
                trailingText = stringResource(R.string.upload_book_duplicate_delete),
                onTrailingClick = onConfirmPurgeDuplicate,
                trailingDestructive = true,
            )
        }
    }

    if (confirmingDelete) {
        val isCollectedShared = item is LibraryBookItem.Server && item.book.sharedLibraryId == null && item.book.kind == "shared"
        BookdockDialog(
            onDismissRequest = { confirmingDelete = false },
            title = stringResource(
                if (isCollectedShared) R.string.delete_collected_title_fmt else R.string.move_to_trash_title_fmt,
                item.title,
            ),
            message = stringResource(
                if (isCollectedShared) R.string.delete_collected_message else R.string.move_to_trash_message,
            ),
        ) {
            BookdockDialogAction(
                text = stringResource(
                    if (isCollectedShared) R.string.delete_collected_keep_data else R.string.move_to_trash_keep_data,
                ),
                emphasized = !isCollectedShared,
                destructive = isCollectedShared,
                onClick = {
                    confirmingDelete = false
                    onMoveToTrash(false)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(
                    if (isCollectedShared) R.string.delete_collected_clear_data else R.string.move_to_trash_clear_data,
                ),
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

@Composable
private fun DetailMetricColumn(
    metric: DetailMetric,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    val contentModifier = if (metric.onClick != null) {
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = metric.onClick)
    } else {
        modifier
    }
    Column(
        modifier = contentModifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = metric.label,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            letterSpacing = 0.sp,
            fontWeight = FontWeight.Medium,
            color = colors.inkSecondary,
            maxLines = 1,
        )
        Box(
            modifier = Modifier.heightIn(min = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = metric.primary,
                style = TextStyle(
                    fontSize = if (metric.id == "category") 17.sp else 19.sp,
                    lineHeight = 24.sp,
                    letterSpacing = 0.sp,
                    fontWeight = if (metric.id == "category") FontWeight.Bold else FontWeight.ExtraBold,
                    color = colors.ink,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = metric.secondary ?: " ",
            fontSize = 11.sp,
            lineHeight = 13.sp,
            letterSpacing = 0.sp,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.alpha(if (metric.secondary.isNullOrBlank()) 0f else 1f),
        )
    }
}

@Composable
private fun DetailDescriptionPlaceholder() {
    val colors = BookdockTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.surfaceMuted),
        )
        repeat(3) { idx ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (idx == 2) 0.68f else 1f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(colors.surfaceMuted.copy(alpha = 0.7f)),
            )
        }
    }
}

@Composable
private fun DetailMetricsPlaceholder() {
    val colors = BookdockTheme.colors
    Column {
        HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { index ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(0.5.dp)
                            .height(42.dp)
                            .background(colors.hairline.copy(alpha = colors.hairline.alpha * 0.68f)),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(10.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(colors.surfaceMuted.copy(alpha = 0.7f)),
                    )
                    Box(
                        modifier = Modifier
                            .width(48.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.surfaceMuted),
                    )
                }
            }
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 20.dp), thickness = 0.5.dp, color = colors.hairline)
    }
}

private fun readStatusLabelRes(status: ReaderReadStatus): Int = when (status) {
    ReaderReadStatus.WISHLIST -> R.string.read_status_wishlist
    ReaderReadStatus.IDLE -> R.string.read_status_idle
    ReaderReadStatus.READING -> R.string.read_status_reading
    ReaderReadStatus.FINISHED -> R.string.read_status_finished
    ReaderReadStatus.ABANDONED -> R.string.read_status_abandoned
}

private fun readStatusIcon(status: ReaderReadStatus) = when (status) {
    ReaderReadStatus.WISHLIST -> Icons.Outlined.BookmarkBorder
    ReaderReadStatus.IDLE -> Icons.Outlined.Schedule
    ReaderReadStatus.READING -> Icons.Outlined.Contrast
    ReaderReadStatus.FINISHED -> Icons.Outlined.CheckCircle
    ReaderReadStatus.ABANDONED -> Icons.Outlined.Cancel
}

internal fun List<ServerBook>.inVersionNumberOrder() = sortedWith(
    compareBy<ServerBook> { it.createdAtMs ?: 0L }.thenBy { it.libraryVersionLinkId ?: it.id },
)

internal fun versionLabel(
    book: ServerBook,
    orderedVersions: List<ServerBook>,
    context: Context,
    markDefault: Boolean = false,
): String {
    val label = book.versionName?.trim()?.takeIf { it.isNotEmpty() } ?: run {
        val index = orderedVersions.indexOfFirst { it.libraryVersionLinkId == book.libraryVersionLinkId }
        context.getString(R.string.shared_version_numbered_fmt, index.coerceAtLeast(0) + 1)
    }
    return if (markDefault && book.libraryVersionLinkId != null && book.libraryVersionLinkId == book.defaultVersionLinkId) {
        label + " · " + context.getString(R.string.shared_version_default)
    } else label
}

private fun formatSeries(series: String?, index: Double?): String? {
    val name = series?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (index == null) return name
    val intVal = index.toInt()
    val num = if (intVal.toDouble() == index) intVal.toString() else index.toString()
    return "$name · #$num"
}

private fun formatPublishedDate(value: String): String {
    val trimmed = value.trim()
    val match = PUBLISHED_ISO_PATTERN.matchEntire(trimmed)
    return match?.groupValues?.getOrNull(1) ?: trimmed
}

private fun splitDateMetric(value: String, locale: Locale): Pair<String, String?> {
    val trimmed = value.trim()
    val parts = trimmed.split("-")
    if (parts.size < 2 || parts[0].length != 4) return trimmed to null
    val isZh = locale.language.startsWith("zh")
    val year = if (isZh) "${parts[0]}年" else parts[0]
    val month = parts.getOrNull(1)?.toIntOrNull()
    val day = parts.getOrNull(2)?.toIntOrNull()
    return when {
        parts.size >= 3 && month != null && day != null -> {
            val sec = if (isZh) "${month}月${day}日" else "$month/$day"
            year to sec
        }
        month != null -> {
            val sec = if (isZh) "${month}月" else String.format(locale, "%02d", month)
            year to sec
        }
        else -> year to null
    }
}

private fun languageMetricCode(lang: String): String {
    val normalized = lang.replace('_', '-').trim()
    val primary = normalized.substringBefore('-')
    return primary.uppercase(Locale.ROOT)
}

private fun formatLanguage(lang: String, locale: Locale): String {
    val normalized = lang.replace('_', '-').trim()
    if (normalized.isEmpty()) return lang
    val lower = normalized.lowercase(Locale.ROOT)
    return when {
        lower == "zh-cn" || lower.startsWith("zh-hans") -> "简体中文"
        lower == "zh-tw" || lower == "zh-hk" || lower.startsWith("zh-hant") -> "繁體中文"
        lower.startsWith("en") -> "English"
        lower.startsWith("ja") -> "日本語"
        else -> {
            val parsed = Locale.forLanguageTag(normalized)
            parsed.getDisplayName(locale).takeIf { it.isNotBlank() } ?: lang
        }
    }
}

/**
 * Extracts dominant hue using 12 hue buckets matching iOS `CoverDominantColorExtractor`.
 * Low-saturation and extreme-brightness pixels are skipped so expressive cover tones win over margins.
 */
private fun extractCoverAccent(bytes: ByteArray): CoverAccent? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    // Sample a fixed grid: changing the pixel count with the encoded dimensions
    // can flip the winning hue on covers with several similarly weighted colors.
    val side = 24
    var sampleSize = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > 540) {
        sampleSize *= 2
    }
    val source = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize },
    ) ?: return null
    val bmp = source.scale(side, side, filter = true)
    if (source !== bmp) source.recycle()

    val bucketCount = 12
    val weights = FloatArray(bucketCount)
    val rSums = FloatArray(bucketCount)
    val gSums = FloatArray(bucketCount)
    val bSums = FloatArray(bucketCount)
    val hsv = FloatArray(3)

    for (y in 0 until bmp.height) {
        for (x in 0 until bmp.width) {
            val pixel = bmp[x, y]
            if (AndroidColor.alpha(pixel) / 255f <= 0.6f) continue
            val r = AndroidColor.red(pixel) / 255f
            val g = AndroidColor.green(pixel) / 255f
            val b = AndroidColor.blue(pixel) / 255f
            AndroidColor.RGBToHSV(
                AndroidColor.red(pixel),
                AndroidColor.green(pixel),
                AndroidColor.blue(pixel),
                hsv,
            )
            val hueNormalized = (hsv[0] / 360f).coerceIn(0f, 0.9999f)
            val sat = hsv[1]
            val bri = hsv[2]
            if (sat < 0.16f || bri < 0.10f || bri > 0.94f) continue
            val midLightness = 1f - abs(bri - 0.48f) * 1.15f
            val weight = sat * max(0.25f, midLightness)
            val bucket = min(bucketCount - 1, (hueNormalized * bucketCount).toInt())
            weights[bucket] += weight
            rSums[bucket] += r * weight
            gSums[bucket] += g * weight
            bSums[bucket] += b * weight
        }
    }
    bmp.recycle()

    var bestIndex = 0
    for (i in 1 until bucketCount) {
        if (weights[i] > weights[bestIndex]) bestIndex = i
    }
    val w = weights[bestIndex]
    if (w <= 0.8f) return null

    val avgR = ((rSums[bestIndex] / w) * 255f).roundToInt().coerceIn(0, 255)
    val avgG = ((gSums[bestIndex] / w) * 255f).roundToInt().coerceIn(0, 255)
    val avgB = ((bSums[bestIndex] / w) * 255f).roundToInt().coerceIn(0, 255)
    AndroidColor.RGBToHSV(avgR, avgG, avgB, hsv)
    val h = hsv[0]
    val s = hsv[1]
    val b = hsv[2]

    val ambientLight = Color(AndroidColor.HSVToColor(floatArrayOf(h, min(s * 0.40f, 0.28f), 0.96f)))
    val ambientDark = Color(AndroidColor.HSVToColor(floatArrayOf(h, min(s * 0.62f, 0.46f), (b * 0.42f).coerceIn(0.22f, 0.36f))))
    val buttonBgLight = Color(AndroidColor.HSVToColor(floatArrayOf(h, (s * 0.90f).coerceIn(0.32f, 0.72f), (b * 0.88f).coerceIn(0.36f, 0.56f))))
    val buttonBgDark = Color(AndroidColor.HSVToColor(floatArrayOf(h, (s * 0.68f).coerceIn(0.25f, 0.52f), b.coerceIn(0.74f, 0.88f))))

    return CoverAccent(
        ambientLight = ambientLight,
        ambientDark = ambientDark,
        buttonBgLight = buttonBgLight,
        buttonFgLight = Color.White,
        buttonBgDark = buttonBgDark,
        buttonFgDark = Color.Black.copy(alpha = 0.92f),
    )
}
