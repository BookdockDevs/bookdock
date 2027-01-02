package app.bookdock.android.ui.library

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
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.CoverLoad
import app.bookdock.android.model.CoverPeek
import app.bookdock.android.model.CoverTier
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.MorandiPalette
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.bookdock.android.data.server.UploadTransferProgress
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.UploadCoverOverlay
import app.bookdock.android.ui.theme.BookdockTheme
import coil3.BitmapImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Size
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
    dense: Boolean = false,
    /// Explicit tier for surfaces whose display size is not encoded by `compact`/`dense`.
    tier: CoverTier? = null,
    heroPlaceholder: Boolean = false,
    naturalAspectInFullMode: Boolean = false,
    cornerRadius: androidx.compose.ui.unit.Dp? = null,
    centerContent: Boolean = false,
    showPinnedBadge: Boolean = false,
    showHiddenBadge: Boolean = false,
    isHighlighted: Boolean = false,
    isDownloading: Boolean = false,
    uploadProgress: UploadTransferProgress? = null,
    heroShadowColor: Color? = null,
    coverIdentity: String? = null,
    /**
     * Optional cached lower-tier cover bytes displayed immediately while target-tier
     * artwork loads, decoded under the lower tier's memory key so it never caps the target tier.
     */
    bridgeCoverBytes: ByteArray? = null,
    /**
     * Keep a quiet palette surface (without title/author/format typography) while
     * a known real cover is loading so image covers never flash a default cover.
     */
    showQuietPlaceholder: Boolean = false,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val dark = colors.isDark
    val palette = remember(paletteSeed, customPaletteId) {
        MorandiPalette.palette(paletteSeed, customPaletteId)
    }
    val coverTier = tier ?: when {
        compact -> CoverTier.SMALL
        dense -> CoverTier.MEDIUM
        else -> CoverTier.LARGE
    }
    val targetPixelSize = coverTier.decodeMaxPixels
    val hasCoverBytes = coverBytes != null && coverBytes.isNotEmpty()
    val hasBridgeBytes = bridgeCoverBytes != null && bridgeCoverBytes.isNotEmpty()
    // Byte arrays have no stable Coil key. Keep size-specific entries so any
    // cached tier (exact -> higher -> lower) can bridge the first frame without
    // flashing a placeholder or capping the final resolution.
    val memoryKey = coverIdentity?.let { "cover:$targetPixelSize:$it" }
    val bridgeTier = coverTier.lowerTiers.firstOrNull() ?: coverTier
    val bridgeMemoryKey = coverIdentity?.let { "cover:${bridgeTier.decodeMaxPixels}:$it" }
    val preview = remember(context, memoryKey, coverIdentity, coverTier) {
        if (memoryKey == null || coverIdentity == null) return@remember null
        val cache = context.imageLoader.memoryCache ?: return@remember null
        val exact = cache[MemoryCache.Key(memoryKey)]?.image
        val resolvedImage = exact
            ?: coverTier.higherTiers.firstNotNullOfOrNull { t ->
                cache[MemoryCache.Key("cover:${t.decodeMaxPixels}:$coverIdentity")]?.image
            }
            ?: coverTier.lowerTiers.firstNotNullOfOrNull { t ->
                cache[MemoryCache.Key("cover:${t.decodeMaxPixels}:$coverIdentity")]?.image
            }
        (resolvedImage as? BitmapImage)?.let { BitmapPainter(it.bitmap.asImageBitmap()) }
    }
    val imageRequest = remember(context, coverBytes, targetPixelSize, memoryKey) {
        if (hasCoverBytes) {
            ImageRequest.Builder(context)
                .data(coverBytes)
                .apply { if (memoryKey != null) memoryCacheKey(memoryKey) }
                .size(Size(targetPixelSize, targetPixelSize))
                .build()
        } else {
            null
        }
    }
    val bridgeImageRequest = remember(context, bridgeCoverBytes, bridgeTier, bridgeMemoryKey, preview) {
        if (preview == null && hasBridgeBytes) {
            ImageRequest.Builder(context)
                .data(bridgeCoverBytes)
                .apply { if (bridgeMemoryKey != null) memoryCacheKey(bridgeMemoryKey) }
                .size(Size(bridgeTier.decodeMaxPixels, bridgeTier.decodeMaxPixels))
                .build()
        } else {
            null
        }
    }
    val painter = key(memoryKey) {
        val asyncPainter = rememberAsyncImagePainter(model = imageRequest)
        val state by asyncPainter.state.collectAsState()
        val bridgePainter = rememberAsyncImagePainter(model = bridgeImageRequest)
        val bridgeState by bridgePainter.state.collectAsState()
        when {
            hasCoverBytes && state is AsyncImagePainter.State.Success -> asyncPainter
            preview != null -> preview
            hasBridgeBytes && bridgeState is AsyncImagePainter.State.Success -> bridgePainter
            else -> null
        }
    }
    val intrinsicAspect = if (painter != null) {
        val sz = painter.intrinsicSize
        if (sz.width.isFinite() && sz.height.isFinite() && sz.width > 0f && sz.height > 0f) {
            sz.width / sz.height
        } else null
    } else null

    val shape = if (cornerRadius != null) {
        RoundedCornerShape(cornerRadius)
    } else {
        RoundedCornerShape(
            topStart = if (compact) 1.dp else 1.5.dp,
            bottomStart = if (compact) 1.dp else 1.5.dp,
            topEnd = if (compact) 2.5.dp else if (dense) 3.5.dp else 4.dp,
            bottomEnd = if (compact) 2.5.dp else if (dense) 3.5.dp else 4.dp,
        )
    }
    val cropsToFill = displayMode != CoverDisplayMode.FULL_BOTTOM
    val containerAspect = when {
        naturalAspectInFullMode && !cropsToFill && intrinsicAspect != null -> {
            intrinsicAspect.coerceIn(0.52f, 1.4f)
        }
        displayMode == CoverDisplayMode.CROP_2X3 -> 2f / 3f
        else -> 3f / 4f
    }
    val artworkAspect = if (!cropsToFill && intrinsicAspect != null) {
        intrinsicAspect
    } else {
        containerAspect
    }
    val artworkSize = when {
        cropsToFill || naturalAspectInFullMode -> Modifier.fillMaxSize()
        artworkAspect < containerAspect -> Modifier
            .fillMaxHeight()
            .aspectRatio(artworkAspect, matchHeightConstraintsFirst = true)
        else -> Modifier
            .fillMaxWidth()
            .aspectRatio(artworkAspect)
    }

    // Use Compose dropShadow directly (Android elevation Modifier.shadow multiplies alpha by ~0.19).
    val shadowModifier = if (heroShadowColor != null) {
        Modifier
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 28.dp,
                    offset = DpOffset(0.dp, 16.dp),
                    color = heroShadowColor.copy(alpha = if (dark) 0.50f else 0.28f),
                ),
            )
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 6.dp,
                    offset = DpOffset(0.dp, 3.dp),
                    color = Color.Black.copy(alpha = if (dark) 0.35f else 0.10f),
                ),
            )
    } else {
        Modifier
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 12.dp,
                    offset = DpOffset(0.dp, 6.dp),
                    color = Color.Black.copy(alpha = 0.12f),
                ),
            )
            .dropShadow(
                shape = shape,
                shadow = Shadow(
                    radius = 2.dp,
                    offset = DpOffset(0.dp, 1.dp),
                    color = Color.Black.copy(alpha = 0.05f),
                ),
            )
    }

    Box(
        modifier = modifier.aspectRatio(containerAspect),
        contentAlignment = if (cropsToFill || centerContent) Alignment.Center else Alignment.BottomCenter,
    ) {
        Box(
            modifier = artworkSize
                .then(shadowModifier)
                .clip(shape)
                .background(palette.background(dark)),
        ) {
            if (painter != null) {
                Image(
                    painter = painter,
                    contentDescription = title,
                    contentScale = if (cropsToFill) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (showQuietPlaceholder || hasCoverBytes || hasBridgeBytes) {
                QuietCoverLoadingSurface(dark = dark)
            } else {
                MorandiCoverPlaceholder(
                    title = title,
                    author = author,
                    format = format,
                    palette = palette,
                    dark = dark,
                    compact = compact,
                    dense = dense,
                    hero = heroPlaceholder,
                )
            }

            // Book spine sheen + edge hairline border matching iOS BookCoverView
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
                        BorderStroke(0.5.dp, Color.Black.copy(alpha = if (dark) 0.18f else 0.04f)),
                        shape = shape,
                    )
            )

            // Badges anchored strictly inside the real cover artwork bounds (mirrors iOS BookCoverView)
            if (showPinnedBadge) {
                CoverCornerBadge(
                    icon = Icons.Outlined.PushPin,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
            if (showHiddenBadge) {
                CoverCornerBadge(
                    icon = Icons.Outlined.VisibilityOff,
                    contentDescription = stringResource(R.string.book_hidden_badge),
                    modifier = Modifier.align(Alignment.BottomEnd),
                )
            }

            if (isHighlighted) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(
                            width = 2.dp,
                            color = colors.ink.copy(alpha = 0.42f),
                            shape = shape,
                        )
                )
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

            if (uploadProgress != null) {
                UploadCoverOverlay(
                    progress = uploadProgress,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }
}

@Composable
private fun CoverCornerBadge(
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(5.dp)
            .size(24.dp)
            .background(Color.Black.copy(alpha = 0.48f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(13.dp),
        )
    }
}

@Composable
private fun QuietCoverLoadingSurface(dark: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.04f else 0.12f),
                        Color.Transparent,
                        Color.Black.copy(alpha = if (dark) 0.16f else 0.06f),
                    ),
                ),
            ),
    )
}

@Composable
private fun MorandiCoverPlaceholder(
    title: String,
    author: String?,
    format: String,
    palette: MorandiPalette,
    dark: Boolean,
    compact: Boolean,
    dense: Boolean,
    hero: Boolean = false,
) {
    val fg = palette.foreground(dark)
    if (hero) {
        // Clothbound centered edition style mirrored 1:1 from iOS BookCoverView.placeholderCover (heroPlaceholder).
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (dark) 0.05f else 0.16f),
                                Color.Transparent,
                                Color.Black.copy(alpha = if (dark) 0.20f else 0.08f),
                            ),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(start = 22.dp, end = 18.dp, top = 20.dp, bottom = 20.dp)
                    .border(
                        BorderStroke(0.75.dp, fg.copy(alpha = 0.10f)),
                        RoundedCornerShape(4.dp),
                    ),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = title,
                    color = fg,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Medium,
                    fontSize = 24.sp,
                    lineHeight = 32.sp,
                    letterSpacing = 0.8.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 28.dp),
                )
                Box(
                    modifier = Modifier
                        .size(width = 24.dp, height = 0.75.dp)
                        .background(fg.copy(alpha = 0.22f)),
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = format.uppercase(),
                    color = fg.copy(alpha = 0.40f),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.sp,
                    letterSpacing = 2.4.sp,
                    modifier = Modifier.padding(bottom = 30.dp),
                )
            }
        }
        return
    }
    if (compact) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = title.take(2),
                color = fg.copy(alpha = 0.85f),
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                lineHeight = 13.sp,
                maxLines = 1,
            )
        }
        return
    }

    // Mirrors iOS BookCoverView.placeholderCover proportions for both regular (2-col) and dense (3-col) grids.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                start = if (dense) 12.dp else 16.dp,
                end = if (dense) 6.dp else 10.dp,
                top = if (dense) 8.dp else 12.dp,
                bottom = if (dense) 8.dp else 12.dp,
            ),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Surface(
            color = fg.copy(alpha = 0.12f),
            shape = CircleShape,
        ) {
            Text(
                text = format.uppercase(),
                color = fg.copy(alpha = 0.85f),
                fontWeight = FontWeight.SemiBold,
                fontSize = if (dense) 8.sp else 9.sp,
                lineHeight = if (dense) 10.sp else 11.sp,
                modifier = Modifier.padding(
                    horizontal = if (dense) 5.dp else 6.dp,
                    vertical = if (dense) 1.5.dp else 2.dp,
                ),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(if (dense) 4.dp else 6.dp)) {
            Text(
                text = title,
                color = fg,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (dense) 11.5.sp else 15.sp,
                lineHeight = if (dense) 14.sp else 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (!author.isNullOrBlank()) {
                Text(
                    text = author,
                    color = fg.copy(alpha = 0.72f),
                    fontSize = if (dense) 9.sp else 11.sp,
                    lineHeight = if (dense) 11.sp else 14.sp,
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
    modifier: Modifier = Modifier,
    coverIdentity: String = item.coverIdentity(null),
    displayMode: CoverDisplayMode,
    dense: Boolean = false,
    isHighlighted: Boolean,
    isDownloading: Boolean,
    uploadProgress: UploadTransferProgress? = null,
    isEffectivelyHidden: Boolean = item.hidden,
    isTrashMode: Boolean = false,
    canOrganize: Boolean = true,
    canUploadToServer: Boolean = false,
    peekCover: CoverPeek = { _, _ -> null },
    loadCover: CoverLoad,
    onOpen: () -> Unit,
    onOpenDetail: (() -> Unit)? = null,
    onOrganize: ((DirectoryKind) -> Unit)? = null,
    shelfMenu: ShelfMenu? = null,
    onTogglePin: (() -> Unit)? = null,
    onToggleHide: (() -> Unit)? = null,
    onUploadToServer: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    onMoveToTrash: (() -> Unit)? = null,
    onRestoreFromTrash: (() -> Unit)? = null,
    onPurgeFromTrash: (() -> Unit)? = null,
    compactCard: (@Composable (ByteArray?) -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val contextMenu = LocalBookdockContextMenu.current
    val haptic = LocalHapticFeedback.current
    var coverBytes by remember(coverIdentity) { mutableStateOf(peekCover(item, CoverTier.MEDIUM)) }
    var coverLoadFinished by remember(coverIdentity) { mutableStateOf(coverBytes != null || !item.hasConfirmedCover) }
    var menuExpanded by remember { mutableStateOf(false) }
    var coverBounds by remember { mutableStateOf<Rect?>(null) }

    LaunchedEffect(coverIdentity) {
        if (coverBytes == null) {
            coverBytes = loadCover(item, CoverTier.MEDIUM)
        }
        coverLoadFinished = true
    }

    val renderMenuContent: @Composable ColumnScope.((() -> Unit) -> Unit) -> Unit = { runAction ->
        BookCardMenuContent(
            item = item,
            isTrashMode = isTrashMode,
            canOrganize = canOrganize,
            runAction = runAction,
            onOpen = onOpen,
            onOpenDetail = onOpenDetail,
            onOrganize = onOrganize,
            shelfMenu = shelfMenu,
            onTogglePin = onTogglePin,
            onToggleHide = onToggleHide,
            onUploadToServer = if (canUploadToServer && uploadProgress == null) onUploadToServer else null,
            onDownload = onDownload,
            onRemoveDownload = onRemoveDownload,
            onMoveToTrash = onMoveToTrash,
            onRestoreFromTrash = onRestoreFromTrash,
            onPurgeFromTrash = onPurgeFromTrash,
        )
    }

    val isLifted = contextMenu?.activeRequest?.anchorKey == item.stableId
    LaunchedEffect(isLifted, menuExpanded, coverIdentity, coverBytes) {
        if (isLifted || menuExpanded) coverBytes?.let { warmCoverAccent(coverIdentity, it) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isLifted) 0f else 1f)
                .then(if (isLifted) Modifier.clearAndSetSemantics {} else Modifier)
                .onGloballyPositioned { coords ->
                    // Use unclipped size + root position so scrolled-edge covers never report shrunk heights.
                    coverBounds = Rect(
                        offset = coords.positionInRoot(),
                        size = androidx.compose.ui.geometry.Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                    )
                }
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = {
                        val bounds = coverBounds
                        if (contextMenu != null && bounds != null && bounds.width > 0f && bounds.height > 0f) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            contextMenu.show(
                                BookdockContextMenuRequest(
                                    anchorKey = item.stableId,
                                    anchorBounds = bounds,
                                    preview = {
                                        if (compactCard != null) compactCard(coverBytes) else BookCoverView(
                                            title = item.title,
                                            author = item.displayAuthor,
                                            format = item.format,
                                            paletteSeed = item.paletteSeed,
                                            customPaletteId = item.customPaletteId,
                                            coverBytes = coverBytes,
                                            coverIdentity = coverIdentity,
                                            displayMode = displayMode,
                                            modifier = Modifier.fillMaxSize(),
                                            dense = dense,
                                            tier = CoverTier.MEDIUM,
                                            showPinnedBadge = item.pinned && !isTrashMode,
                                            showHiddenBadge = isEffectivelyHidden && !isTrashMode,
                                            isHighlighted = isHighlighted,
                                            isDownloading = isDownloading,
                                            uploadProgress = uploadProgress,
                                        )
                                    },
                                    menuContent = { _, runAfterDismiss ->
                                        renderMenuContent(runAfterDismiss)
                                    },
                                ),
                            )
                        } else {
                            menuExpanded = true
                        }
                    },
                )
        ) {
            if (compactCard != null) compactCard(coverBytes) else BookCoverView(
                title = item.title,
                author = item.displayAuthor,
                format = item.format,
                paletteSeed = item.paletteSeed,
                customPaletteId = item.customPaletteId,
                coverBytes = coverBytes,
                coverIdentity = coverIdentity,
                displayMode = displayMode,
                modifier = Modifier.fillMaxWidth(),
                dense = dense,
                tier = CoverTier.MEDIUM,
                showPinnedBadge = item.pinned && !isTrashMode,
                showHiddenBadge = isEffectivelyHidden && !isTrashMode,
                isHighlighted = isHighlighted,
                isDownloading = isDownloading,
                uploadProgress = uploadProgress,
                showQuietPlaceholder = item.hasConfirmedCover && !coverLoadFinished,
            )
        }

        if (compactCard != null) {
            BookdockPopupMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                renderMenuContent { action -> menuExpanded = false; action() }
            }
            return@Column
        }
        // Compact footer row mirroring iOS BookGridCard (20dp height, secondary caption + monospaced digits).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isTrashMode) {
                Text(
                    text = item.title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                val progressLabel = item.progressDisplayText
                if (progressLabel != null) {
                    Text(
                        text = progressLabel,
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(start = 1.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
            }
            Box {
                val moreLabel = stringResource(R.string.more_actions)
                Box(
                    modifier = Modifier
                        .size(width = 24.dp, height = 20.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { menuExpanded = true }
                        .semantics { contentDescription = moreLabel },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreHoriz,
                        contentDescription = null,
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                BookdockPopupMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    renderMenuContent { action ->
                        menuExpanded = false
                        action()
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.BookCardMenuContent(
    item: LibraryBookItem,
    isTrashMode: Boolean,
    canOrganize: Boolean,
    runAction: (() -> Unit) -> Unit,
    onOpen: () -> Unit,
    onOpenDetail: (() -> Unit)?,
    onOrganize: ((DirectoryKind) -> Unit)?,
    shelfMenu: ShelfMenu?,
    onTogglePin: (() -> Unit)?,
    onToggleHide: (() -> Unit)?,
    onUploadToServer: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onRemoveDownload: (() -> Unit)?,
    onMoveToTrash: (() -> Unit)?,
    onRestoreFromTrash: (() -> Unit)?,
    onPurgeFromTrash: (() -> Unit)?,
) {
    val colors = BookdockTheme.colors
    var showingShelves by remember(item.stableId) { mutableStateOf(false) }
    if (showingShelves && shelfMenu != null) {
        shelfMenu(item, runAction) { showingShelves = false }
        return
    }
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
                onClick = { runAction(onRestoreFromTrash) },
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
                onClick = { runAction(onPurgeFromTrash) },
            )
        }
    } else {
        BookdockMenuItem(
            text = stringResource(
                if (item.hasStartedReading) R.string.continue_reading else R.string.start_reading
            ),
            leadingIcon = {
                Icon(
                    Icons.AutoMirrored.Outlined.MenuBook,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = { runAction(onOpen) },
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
                onClick = { runAction(onOpenDetail) },
            )
        }
        if (canOrganize && (onTogglePin != null || onToggleHide != null)) {
            BookdockMenuDivider()
            if (shelfMenu != null) ShelfMenuEntry { showingShelves = true }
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
                    onClick = { runAction(onTogglePin) },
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
                    onClick = { runAction(onToggleHide) },
                )
            }
        }
        if (item is LibraryBookItem.Device && onUploadToServer != null) {
            BookdockMenuDivider()
            BookdockMenuItem(
                text = stringResource(R.string.upload_book_to_server),
                leadingIcon = {
                    Icon(
                        Icons.Outlined.CloudUpload,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = { runAction(onUploadToServer) },
            )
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
                    onClick = { runAction(onRemoveDownload) },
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
                    onClick = { runAction(onDownload) },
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
                onClick = { runAction(onMoveToTrash) },
            )
        }
    }
}
