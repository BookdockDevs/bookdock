package app.bookdock.android.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.data.device.ReadingResourcesStore
import app.bookdock.android.model.ReaderImageRef
import app.bookdock.android.model.ReaderThemeLibraryHelper
import app.bookdock.android.model.ReaderThemeResourceScope
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.components.ResourceSharingSection
import app.bookdock.android.ui.components.ResourceSharingToggle
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun parseHexComposeColor(hex: String?, fallback: Color): Color {
    val clean = hex?.trim() ?: return fallback
    return runCatching { Color(android.graphics.Color.parseColor(clean)) }.getOrDefault(fallback)
}

internal fun composeColorToHex(color: Color): String {
    val argb = color.toArgb()
    return ReaderThemeLibraryHelper.hexFromRgb(
        r = (argb shr 16) and 0xFF,
        g = (argb shr 8) and 0xFF,
        b = argb and 0xFF,
    )
}

/**
 * Downsampled wallpaper/asset image view mirroring iOS `ReaderWallpaper`.
 */
@Composable
internal fun ReaderWallpaperImage(
    id: String,
    modifier: Modifier = Modifier,
    data: ByteArray? = null,
    loadImage: suspend (String) -> ByteArray?,
    maxPixelSize: Int = 320,
    opacity: Float = 1f,
    blurRadiusDp: Float = 0f,
) {
    var bitmap by remember(id, data?.size) { mutableStateOf<Bitmap?>(null) }
    var missing by remember(id, data?.size) { mutableStateOf(false) }

    LaunchedEffect(id, data) {
        missing = false
        bitmap = null
        val bytes = data ?: runCatching { loadImage(id) }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            missing = true
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            decodeSampledBitmap(bytes, maxPixelSize)
        }
        bitmap = decoded
        missing = decoded == null
    }

    val blurMod = if (blurRadiusDp > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Modifier.blur(blurRadiusDp.dp)
    } else {
        Modifier
    }

    Box(modifier = modifier) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(opacity.coerceIn(0f, 1f))
                    .then(blurMod),
            )
        } else if (missing) {
            val desc = stringResource(R.string.reader_palette_image_unavailable)
            Icon(
                imageVector = Icons.Outlined.BrokenImage,
                contentDescription = desc,
                tint = BookdockTheme.colors.inkTertiary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(18.dp),
            )
        }
    }
}

private fun decodeSampledBitmap(bytes: ByteArray, maxPixelSize: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sampleSize = 1
    val largest = maxOf(bounds.outWidth, bounds.outHeight)
    while (largest / sampleSize > maxPixelSize * 2) {
        sampleSize *= 2
    }
    BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSize },
    )
}.getOrNull()

/**
 * Image picker menu mirroring iOS `ReaderImagePicker` (Photos / Files / optional Remove).
 */
@Composable
internal fun ReaderImagePickerRow(
    scope: ReaderThemeResourceScope,
    store: ReadingResourcesStore,
    wallpaper: ReaderImageRef?,
    loadImage: suspend (String) -> ByteArray?,
    enabled: Boolean = true,
    onRemove: (() -> Unit)? = null,
    onPick: (ReaderImageRef) -> Unit,
) {
    val colors = BookdockTheme.colors
    val coroutineScope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }

    fun handleUri(uri: Uri) {
        coroutineScope.launch {
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val (name, raw) = store.readImageBytesFromUri(uri)
                    store.prepareThemeImage(raw, name, scope)
                }
                failure = null
                onPick(prepared)
            } catch (e: Exception) {
                failure = e.message ?: "Invalid image"
            }
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) handleUri(uri)
    }
    val fileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) handleUri(uri)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = enabled, role = Role.Button) { menuExpanded = true }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (wallpaper != null) {
                    ReaderWallpaperImage(
                        id = wallpaper.id,
                        data = wallpaper.data,
                        loadImage = loadImage,
                        maxPixelSize = 120,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(BookdockShapeTokens.control)
                            .background(colors.surfaceMuted),
                    )
                    Text(
                        text = wallpaper.name,
                        fontSize = 14.sp,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Outlined.SwapHoriz,
                        contentDescription = stringResource(R.string.reader_palette_replace_wallpaper),
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_palette_pick_image),
                        fontSize = 14.sp,
                        color = colors.ink,
                    )
                }
            }
            BookdockPopupMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                BookdockMenuItem(
                    text = stringResource(R.string.reader_palette_source_photos),
                    leadingIcon = { Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    onClick = {
                        menuExpanded = false
                        photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                )
                BookdockMenuItem(
                    text = stringResource(R.string.reader_palette_source_files),
                    leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    onClick = {
                        menuExpanded = false
                        fileLauncher.launch(arrayOf("image/*"))
                    },
                )
                if (wallpaper != null && onRemove != null) {
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.reader_palette_remove_wallpaper),
                        destructive = true,
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        onClick = {
                            menuExpanded = false
                            failure = null
                            onRemove()
                        },
                    )
                }
            }
        }
        failure?.let { msg ->
            Text(
                text = msg,
                fontSize = 12.sp,
                color = colors.destructive,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Mirrors iOS `ThemeAvailability` — strictly hidden for device-local or built-in items
 * and for non-owner accounts.
 */
@Composable
internal fun ReaderThemeAvailabilitySection(
    isOwner: Boolean,
    scope: ReaderThemeResourceScope,
    builtin: Boolean,
    inCard: Boolean = true,
    onScopeChange: (ReaderThemeResourceScope) -> Unit,
) {
    if (!isOwner || builtin || scope == ReaderThemeResourceScope.DEVICE) return
    val colors = BookdockTheme.colors
    if (inCard) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                ResourceSharingToggle(
                    isShared = scope == ReaderThemeResourceScope.INSTANCE,
                    onCheckedChange = { shared ->
                        onScopeChange(if (shared) ReaderThemeResourceScope.INSTANCE else ReaderThemeResourceScope.ACCOUNT)
                    },
                )
            }
            Text(
                text = stringResource(R.string.resource_share_with_members_footer),
                fontSize = 12.sp,
                color = colors.inkSecondary,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(colors.hairline),
            )
            ResourceSharingToggle(
                isShared = scope == ReaderThemeResourceScope.INSTANCE,
                onCheckedChange = { shared ->
                    onScopeChange(if (shared) ReaderThemeResourceScope.INSTANCE else ReaderThemeResourceScope.ACCOUNT)
                },
            )
        }
    }
}

/**
 * Lightweight HSV + Hex color picker dialog for palette & highlight rule editors.
 */
@Composable
internal fun BookdockColorPickerDialog(
    title: String,
    initialHex: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val colors = BookdockTheme.colors
    val initialColor = remember(initialHex) { parseHexComposeColor(initialHex, Color(0xFFF4ECE4)) }
    val initialHsv = remember(initialColor) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialColor.toArgb(), it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hexInput by remember { mutableStateOf(composeColorToHex(initialColor)) }

    val selectedColor = remember(hue, sat, value) {
        Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value)))
    }

    BookdockDialog(
        onDismissRequest = onDismiss,
        title = title,
        body = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Saturation / Value 2D picker
                val pureHue = remember(hue) {
                    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(BookdockShapeTokens.control)
                        .border(0.5.dp, colors.cardBorder, BookdockShapeTokens.control)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                sat = (offset.x / size.width).coerceIn(0f, 1f)
                                value = (1f - offset.y / size.height).coerceIn(0f, 1f)
                                hexInput = composeColorToHex(
                                    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))),
                                )
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                sat = (change.position.x / size.width).coerceIn(0f, 1f)
                                value = (1f - change.position.y / size.height).coerceIn(0f, 1f)
                                hexInput = composeColorToHex(
                                    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))),
                                )
                            }
                        },
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawRect(brush = Brush.horizontalGradient(listOf(Color.White, pureHue)))
                        drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                        val cx = sat * size.width
                        val cy = (1f - value) * size.height
                        drawCircle(color = Color.White, radius = 9.dp.toPx(), center = Offset(cx, cy), style = Stroke(2.5.dp.toPx()))
                        drawCircle(color = Color.Black.copy(alpha = 0.5f), radius = 10.5.dp.toPx(), center = Offset(cx, cy), style = Stroke(1.dp.toPx()))
                    }
                }

                // Hue bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(
                                (0..6).map { i ->
                                    Color(android.graphics.Color.HSVToColor(floatArrayOf(i * 60f, 1f, 1f)))
                                },
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Slider(
                        value = hue,
                        onValueChange = { next ->
                            hue = next
                            hexInput = composeColorToHex(
                                Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))),
                            )
                        },
                        valueRange = 0f..360f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.Transparent,
                            inactiveTrackColor = Color.Transparent,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        color = selectedColor,
                        border = BorderStroke(0.75.dp, colors.cardBorder),
                    ) {}
                    BookdockTextField(
                        value = hexInput,
                        onValueChange = { raw ->
                            val normalized = raw.take(7)
                            hexInput = normalized
                            if (ReaderThemeLibraryHelper.isValidHexColor(normalized)) {
                                val parsed = parseHexComposeColor(normalized, selectedColor)
                                val hsv = FloatArray(3)
                                android.graphics.Color.colorToHSV(parsed.toArgb(), hsv)
                                hue = hsv[0]
                                sat = hsv[1]
                                value = hsv[2]
                            }
                        },
                        placeholder = "#F4ECE4",
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    ) {
        BookdockDialogAction(
            text = stringResource(R.string.action_save),
            emphasized = true,
            onClick = {
                val out = if (ReaderThemeLibraryHelper.isValidHexColor(hexInput)) {
                    hexInput.uppercase()
                } else {
                    composeColorToHex(selectedColor)
                }
                onConfirm(out)
            },
        )
        BookdockMenuDivider()
        BookdockDialogAction(
            text = stringResource(R.string.action_cancel),
            onClick = onDismiss,
        )
    }
}
