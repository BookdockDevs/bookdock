package app.bookdock.android.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ReaderCombination
import app.bookdock.android.model.ReaderComponentDraft
import app.bookdock.android.model.ReaderCssCardDraft
import app.bookdock.android.model.ReaderDefinition
import app.bookdock.android.model.ReaderHighlightGroup
import app.bookdock.android.model.ReaderHighlightRule
import app.bookdock.android.model.ReaderImageRef
import app.bookdock.android.model.ReaderPaletteDraft
import app.bookdock.android.model.ReaderRuleLine
import app.bookdock.android.model.ReaderRuleStyle
import app.bookdock.android.model.ReaderThemeCardItem
import app.bookdock.android.model.ReaderThemeLibraryHelper
import app.bookdock.android.model.ReaderThemeOption
import app.bookdock.android.model.ReaderThemeResourceScope
import app.bookdock.android.model.ReaderThemeSelectionIndex
import app.bookdock.android.model.ReaderTrial
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockLocalContextMenuHost
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwipeAction
import app.bookdock.android.ui.components.BookdockSwipeActionRow
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.components.BookdockTextField
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.theme.BookdockTheme
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderEditorSheetScaffold(
    title: String,
    canSave: Boolean,
    saving: Boolean,
    showTrial: Boolean,
    trialEnabled: Boolean = !saving,
    onDismiss: () -> Unit,
    onTrial: () -> Unit,
    onSave: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = sheetState,
        containerColor = colors.groupedCanvas,
        showDragHandle = true,
    ) {
        BookdockLocalContextMenuHost {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .imePadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (saving) colors.inkTertiary else colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clip(BookdockShapeTokens.control)
                        .clickable(enabled = !saving, role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                )
                Text(
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 96.dp),
                )
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showTrial) {
                        Text(
                            text = stringResource(R.string.reader_theme_trial),
                            fontSize = 15.sp,
                            color = if (trialEnabled) colors.ink else colors.inkTertiary,
                            modifier = Modifier
                                .clip(BookdockShapeTokens.control)
                                .clickable(enabled = trialEnabled, role = Role.Button, onClick = onTrial)
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                        )
                    }
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp,
                            color = colors.ink,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.action_save),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (canSave) colors.ink else colors.inkTertiary,
                            modifier = Modifier
                                .clip(BookdockShapeTokens.control)
                                .clickable(enabled = canSave, role = Role.Button, onClick = onSave)
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            content()
        }
        }
    }
}

// --- 1. Palette Editor Sheet (1:1 port of iOS ReaderPaletteEditorSheet) ---

@Composable
internal fun ReaderPaletteEditorSheet(
    initial: ReaderPaletteDraft,
    controller: ReaderThemeController,
    onDismiss: () -> Unit,
    onStartTrial: ((ReaderTrial) -> Unit)? = null,
    onSave: suspend (ReaderPaletteDraft) -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()
    var resourceScope by remember { mutableStateOf(initial.scope) }
    var name by remember { mutableStateOf(initial.name) }
    var bgHex by remember { mutableStateOf(initial.backgroundHex) }
    var fgHex by remember { mutableStateOf(initial.foregroundHex) }
    var accentHex by remember { mutableStateOf(initial.accentHex) }
    var wallpaper by remember { mutableStateOf(initial.wallpaper) }
    var opacity by remember { mutableDoubleStateOf(initial.opacity ?: 1.0) }
    var blur by remember { mutableDoubleStateOf(initial.blur ?: 0.0) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pickingColorTarget by remember { mutableStateOf<String?>(null) }

    val bgColor = parseHexComposeColor(bgHex, Color(0xFFF4ECE4))
    val fgColor = parseHexComposeColor(fgHex, Color(0xFF2C2622))
    val accentColor = parseHexComposeColor(accentHex, Color(0xFF8A7A5F))
    val isBuiltIn = initial.id in ReaderThemeLibraryHelper.builtInPaletteIDs
    val canSave = name.trim().isNotEmpty() && !saving

    fun buildDraft() = initial.copy(
        name = name.trim(),
        backgroundHex = bgHex,
        foregroundHex = fgHex,
        accentHex = accentHex,
        scope = resourceScope,
        wallpaper = wallpaper,
        opacity = opacity,
        blur = blur,
    )

    pickingColorTarget?.let { target ->
        val (titleRes, initialValue) = when (target) {
            "bg" -> R.string.reader_palette_bg to bgHex
            "fg" -> R.string.reader_palette_fg to fgHex
            else -> R.string.reader_palette_accent to accentHex
        }
        BookdockColorPickerDialog(
            title = stringResource(titleRes),
            initialHex = initialValue,
            onDismiss = { pickingColorTarget = null },
            onConfirm = { picked ->
                when (target) {
                    "bg" -> bgHex = picked
                    "fg" -> fgHex = picked
                    else -> accentHex = picked
                }
                pickingColorTarget = null
            },
        )
    }

    ReaderEditorSheetScaffold(
        title = stringResource(if (initial.id == null) R.string.reader_palette_new else R.string.reader_palette_edit),
        canSave = canSave,
        saving = saving,
        showTrial = onStartTrial != null,
        onDismiss = onDismiss,
        onTrial = {
            val draft = buildDraft()
            onStartTrial?.invoke(ReaderTrial(draft = ReaderComponentDraft.Palette(draft)))
        },
        onSave = {
            saving = true
            errorMessage = null
            scope.launch {
                try {
                    onSave(buildDraft())
                    onDismiss()
                } catch (e: Exception) {
                    errorMessage = e.message ?: "Failed to save palette"
                } finally {
                    saving = false
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Live preview card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = BookdockShapeTokens.card,
                color = bgColor,
                border = BorderStroke(0.75.dp, colors.ink.copy(alpha = 0.1f)),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    wallpaper?.let { wp ->
                        ReaderWallpaperImage(
                            id = wp.id,
                            data = wp.data,
                            loadImage = controller.loadImageBytes,
                            maxPixelSize = 1200,
                            opacity = opacity.toFloat(),
                            blurRadiusDp = blur.toFloat(),
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.reader_palette_preview_heading),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = 28.dp, height = 3.dp)
                                    .clip(CircleShape)
                                    .background(accentColor.copy(alpha = 0.35f)),
                            )
                        }
                        Text(
                            text = stringResource(R.string.reader_palette_preview_body),
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            color = fgColor,
                        )
                    }
                }
            }

            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                BookdockTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = stringResource(R.string.reader_palette_name),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.reader_palette_colors),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        modifier = Modifier
                            .clip(BookdockShapeTokens.control)
                            .clickable(role = Role.Button) {
                                scope.launch {
                                    runCatching { controller.catalogOps.smartColors(bgHex) }
                                        .onSuccess { smart ->
                                            smart["fg"]?.let { fgHex = it }
                                            smart["primary"]?.let { accentHex = it }
                                        }
                                        .onFailure { errorMessage = it.message }
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(R.string.reader_palette_smart),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                        )
                    }
                }
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    ColorValueRow(stringResource(R.string.reader_palette_bg), bgHex) { pickingColorTarget = "bg" }
                    BookdockInsetDivider(startIndent = 14.dp)
                    ColorValueRow(stringResource(R.string.reader_palette_fg), fgHex) { pickingColorTarget = "fg" }
                    BookdockInsetDivider(startIndent = 14.dp)
                    ColorValueRow(stringResource(R.string.reader_palette_accent), accentHex) { pickingColorTarget = "accent" }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = stringResource(R.string.reader_palette_wallpaper),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    ReaderImagePickerRow(
                        scope = resourceScope,
                        store = controller.store,
                        wallpaper = wallpaper,
                        loadImage = controller.loadImageBytes,
                        onRemove = { wallpaper = null },
                        onPick = { wallpaper = it },
                    )
                    if (wallpaper != null) {
                        BookdockInsetDivider(startIndent = 14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.reader_palette_opacity), fontSize = 14.sp, color = colors.ink)
                                Text("${(opacity * 100).roundToInt()}%", fontSize = 13.sp, color = colors.inkSecondary)
                            }
                            Slider(
                                value = opacity.toFloat(),
                                onValueChange = { opacity = (it * 100).roundToInt() / 100.0 },
                                valueRange = 0.1f..1f,
                                colors = SliderDefaults.colors(thumbColor = colors.ink, activeTrackColor = colors.ink),
                            )
                        }
                        BookdockInsetDivider(startIndent = 14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.reader_palette_blur), fontSize = 14.sp, color = colors.ink)
                                Text("${blur.roundToInt()}", fontSize = 13.sp, color = colors.inkSecondary)
                            }
                            Slider(
                                value = blur.toFloat(),
                                onValueChange = { blur = it.roundToInt().toDouble() },
                                valueRange = 0f..20f,
                                colors = SliderDefaults.colors(thumbColor = colors.ink, activeTrackColor = colors.ink),
                            )
                        }
                    }
                }
            }

            ReaderThemeAvailabilitySection(
                isOwner = controller.isOwner,
                scope = resourceScope,
                builtin = isBuiltIn,
                inCard = true,
                onScopeChange = { resourceScope = it },
            )

            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 13.sp,
                    color = colors.destructive,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ColorValueRow(
    title: String,
    hex: String,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(text = title, fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
        Text(text = hex.uppercase(), fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, color = colors.inkSecondary)
        Surface(
            modifier = Modifier.size(26.dp),
            shape = CircleShape,
            color = parseHexComposeColor(hex, Color.Gray),
            border = BorderStroke(0.75.dp, colors.ink.copy(alpha = 0.2f)),
        ) {}
    }
}

// --- 2. Custom CSS Editor Sheet (1:1 port of iOS ReaderCssEditorSheet) ---

private class CssSyntaxVisualTransformation(
    private val commentColor: Color,
    private val stringColor: Color,
    private val propertyColor: Color,
    private val literalColor: Color,
) : VisualTransformation {
    private val regex = Regex(
        """(/\*[\s\S]*?\*/)|("[^"\n]*"|'[^'\n]*')|([-\w]+(?=\s*:))|(#[\da-fA-F]{3,8}\b|\b\d+(?:\.\d+)?(?:px|rem|em|%)?)""",
    )

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val styled = buildAnnotatedString {
            append(raw)
            regex.findAll(raw).forEach { match ->
                val color = when {
                    match.groups[1] != null -> commentColor
                    match.groups[2] != null -> stringColor
                    match.groups[3] != null -> propertyColor
                    match.groups[4] != null -> literalColor
                    else -> null
                }
                if (color != null) {
                    addStyle(SpanStyle(color = color), match.range.first, match.range.last + 1)
                }
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }
}

@Composable
internal fun ReaderCssEditorSheet(
    initial: ReaderCssCardDraft,
    controller: ReaderThemeController,
    onDismiss: () -> Unit,
    onStartTrial: ((ReaderTrial) -> Unit)? = null,
    initialCursorStart: Int? = null,
    initialCursorEnd: Int? = null,
    onSave: suspend (ReaderCssCardDraft) -> Unit,
) {
    val colors = BookdockTheme.colors
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var resourceScope by remember { mutableStateOf(initial.scope) }
    var name by remember { mutableStateOf(initial.name) }
    val assets = remember { mutableStateListOf<ReaderImageRef>().apply { addAll(initial.assets) } }
    var cssField by remember {
        val start = (initialCursorStart ?: initial.contentCss.length).coerceIn(0, initial.contentCss.length)
        val end = (initialCursorEnd ?: start).coerceIn(start, initial.contentCss.length)
        mutableStateOf(TextFieldValue(initial.contentCss, TextRange(start, end)))
    }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showImagesSheet by remember { mutableStateOf(false) }
    var fontsMenuOpen by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var matchIndex by remember { mutableIntStateOf(0) }
    var addingImage by remember { mutableStateOf(false) }
    val cssImagesLimitMsg = stringResource(R.string.reader_css_images_limit)

    val matchPositions = remember(cssField.text, findQuery) {
        if (findQuery.isEmpty()) emptyList()
        else buildList {
            var idx = cssField.text.indexOf(findQuery, ignoreCase = true)
            while (idx >= 0) {
                add(idx)
                idx = cssField.text.indexOf(findQuery, startIndex = idx + findQuery.length, ignoreCase = true)
            }
        }
    }

    fun insertSnippet(snippet: String) {
        val current = cssField
        val sel = current.selection
        val start = minOf(sel.start, sel.end).coerceIn(0, current.text.length)
        val end = maxOf(sel.start, sel.end).coerceIn(start, current.text.length)
        val nextText = current.text.substring(0, start) + snippet + current.text.substring(end)
        cssField = TextFieldValue(nextText, TextRange(start + snippet.length))
    }

    fun validateAndBuild(trial: Boolean) {
        val css = cssField.text
        if (assets.size > ReaderThemeLibraryHelper.MAX_CSS_ASSETS) {
            errorMessage = cssImagesLimitMsg
            return
        }
        saving = !trial
        errorMessage = null
        scope.launch {
            try {
                val issues = controller.catalogOps.cssIssues(css, assets.map { it.id })
                if (issues.isNotEmpty()) {
                    val first = issues.first()
                    errorMessage = "${first.line} · ${first.message}"
                    saving = false
                    return@launch
                }
                val draft = initial.copy(
                    name = name.trim(),
                    assets = assets.toList(),
                    contentCss = css,
                    scope = resourceScope,
                )
                if (trial && onStartTrial != null) {
                    onStartTrial(
                        ReaderTrial(
                            draft = ReaderComponentDraft.Css(draft),
                            cursorStart = cssField.selection.start,
                            cursorEnd = cssField.selection.end,
                        ),
                    )
                    return@launch
                }
                onSave(draft)
                onDismiss()
            } catch (e: Exception) {
                errorMessage = e.message ?: "Failed to save CSS"
            } finally {
                saving = false
            }
        }
    }

    val visualTransformation = remember(colors.inkSecondary, colors.ink) {
        CssSyntaxVisualTransformation(
            commentColor = colors.inkTertiary,
            stringColor = Color(0xFF2E7D32),
            propertyColor = Color(0xFF1565C0),
            literalColor = Color(0xFF6A1B9A),
        )
    }

    val lineCount = remember(cssField.text) {
        (cssField.text.count { it == '\n' } + 1).coerceAtLeast(1)
    }

    if (showImagesSheet) {
        CssImagesManagerSheet(
            scope = resourceScope,
            assets = assets,
            controller = controller,
            addingImage = addingImage,
            onAddImage = { image ->
                if (assets.size >= ReaderThemeLibraryHelper.MAX_CSS_ASSETS || addingImage) return@CssImagesManagerSheet
                addingImage = true
                scope.launch {
                    try {
                        val duplicate = assets.any { it.id == image.id } || assets.any { existing ->
                            val existingBytes = existing.data ?: controller.loadImageBytes(existing.id)
                            existingBytes != null && image.data != null && existingBytes.contentEquals(image.data)
                        }
                        if (!duplicate && assets.size < ReaderThemeLibraryHelper.MAX_CSS_ASSETS) {
                            assets.add(image)
                        }
                    } finally {
                        addingImage = false
                    }
                }
            },
            onInsert = { id ->
                showImagesSheet = false
                insertSnippet("""url("bd-asset:$id")""")
            },
            onRemove = { id -> assets.removeAll { it.id == id } },
            onDismiss = { showImagesSheet = false },
        )
    }

    ReaderEditorSheetScaffold(
        title = stringResource(if (initial.id == null) R.string.reader_css_new else R.string.reader_css_edit),
        canSave = name.trim().isNotEmpty() && !saving && !addingImage,
        saving = saving,
        showTrial = onStartTrial != null,
        trialEnabled = !saving && !addingImage,
        onDismiss = onDismiss,
        onTrial = { validateAndBuild(trial = true) },
        onSave = { validateAndBuild(trial = false) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(colors.surface),
        ) {
            BookdockTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = stringResource(R.string.reader_css_name),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))

            if (showFindBar) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceMuted)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BookdockTextField(
                            value = findQuery,
                            onValueChange = {
                                findQuery = it
                                matchIndex = 0
                            },
                            placeholder = stringResource(R.string.reader_css_find),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        if (matchPositions.isNotEmpty()) {
                            Text(
                                text = "${(matchIndex % matchPositions.size) + 1}/${matchPositions.size}",
                                fontSize = 11.5.sp,
                                color = colors.inkSecondary,
                            )
                        }
                        BookdockIconButton(
                            icon = Icons.Outlined.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.reader_css_prev),
                            enabled = matchPositions.isNotEmpty(),
                            iconSize = 18.dp,
                            onClick = {
                                if (matchPositions.isNotEmpty()) {
                                    matchIndex = (matchIndex - 1 + matchPositions.size) % matchPositions.size
                                    val pos = matchPositions[matchIndex]
                                    cssField = cssField.copy(selection = TextRange(pos, pos + findQuery.length))
                                }
                            },
                        )
                        BookdockIconButton(
                            icon = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.reader_css_next),
                            enabled = matchPositions.isNotEmpty(),
                            iconSize = 18.dp,
                            onClick = {
                                if (matchPositions.isNotEmpty()) {
                                    matchIndex = (matchIndex + 1) % matchPositions.size
                                    val pos = matchPositions[matchIndex]
                                    cssField = cssField.copy(selection = TextRange(pos, pos + findQuery.length))
                                }
                            },
                        )
                        BookdockIconButton(
                            icon = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.action_close),
                            iconSize = 16.dp,
                            onClick = { showFindBar = false },
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        BookdockTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            placeholder = stringResource(R.string.reader_css_replace),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(R.string.reader_css_replace),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (matchPositions.isNotEmpty()) colors.ink else colors.inkTertiary,
                            modifier = Modifier
                                .clip(BookdockShapeTokens.control)
                                .clickable(enabled = matchPositions.isNotEmpty()) {
                                    val pos = matchPositions[matchIndex % matchPositions.size]
                                    val next = cssField.text.replaceRange(pos, pos + findQuery.length, replaceQuery)
                                    cssField = TextFieldValue(next, TextRange(pos + replaceQuery.length))
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                        Text(
                            text = stringResource(R.string.reader_css_replace_all),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (matchPositions.isNotEmpty()) colors.ink else colors.inkTertiary,
                            modifier = Modifier
                                .clip(BookdockShapeTokens.control)
                                .clickable(enabled = matchPositions.isNotEmpty()) {
                                    val next = cssField.text.replace(findQuery, replaceQuery, ignoreCase = true)
                                    cssField = TextFieldValue(next, TextRange(next.length))
                                    matchIndex = 0
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            }

            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 12.sp,
                    color = colors.destructive,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            }

            // Code editor with line numbers + syntax highlighting
            val editorScroll = rememberScrollState()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(editorScroll)
                    .padding(vertical = 8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .width(34.dp)
                        .padding(end = 6.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    for (line in 1..lineCount) {
                        Text(
                            text = line.toString(),
                            fontSize = 10.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.inkTertiary,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                ) {
                    if (cssField.text.isEmpty()) {
                        Text(
                            text = "/* 示例:\np {\n  text-indent: 2em;\n}\n*/",
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.inkTertiary.copy(alpha = 0.65f),
                        )
                    }
                    BasicTextField(
                        value = cssField,
                        onValueChange = { cssField = it },
                        textStyle = TextStyle(
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.ink,
                        ),
                        cursorBrush = SolidColor(colors.ink),
                        visualTransformation = visualTransformation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp),
                    )
                }
            }

            ReaderThemeAvailabilitySection(
                isOwner = controller.isOwner,
                scope = resourceScope,
                builtin = false,
                inCard = false,
                onScopeChange = { resourceScope = it },
            )

            // Quick symbol bar
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceMuted.copy(alpha = 0.7f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("{", "}", ":", ";", "!important").forEach { snippet ->
                        Surface(
                            shape = BookdockShapeTokens.control,
                            color = colors.surface,
                            border = BorderStroke(0.5.dp, colors.cardBorder),
                            modifier = Modifier
                                .clip(BookdockShapeTokens.control)
                                .clickable { insertSnippet(snippet) },
                        ) {
                            Text(
                                text = snippet,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colors.ink,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                BookdockIconButton(
                    icon = Icons.Outlined.KeyboardHide,
                    contentDescription = stringResource(R.string.reader_css_hide_keyboard),
                    iconSize = 18.dp,
                    onClick = { focusManager.clearFocus() },
                )
            }

            // Bottom tool bar: Find | Images N | Fonts
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.hairline))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .background(colors.groupedCanvas)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable { showFindBar = !showFindBar }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.Search, contentDescription = null, tint = colors.ink, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.reader_css_find), fontSize = 13.5.sp, color = colors.ink)
                }
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier
                        .clip(BookdockShapeTokens.control)
                        .clickable { showImagesSheet = true }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, tint = colors.ink, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.reader_css_images_fmt, assets.size), fontSize = 13.5.sp, color = colors.ink)
                }
                Box {
                    Text(
                        text = stringResource(R.string.reader_css_fonts),
                        fontSize = 13.5.sp,
                        color = colors.ink,
                        modifier = Modifier
                            .clip(BookdockShapeTokens.control)
                            .clickable { fontsMenuOpen = true }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                    BookdockPopupMenu(expanded = fontsMenuOpen, onDismissRequest = { fontsMenuOpen = false }) {
                        controller.visibleFonts.forEach { font ->
                            val value = if (font.id == "sans-serif") "sans-serif" else "\"bd-font:${font.id}\""
                            BookdockMenuItem(
                                text = "${font.name} · font-family: …;",
                                onClick = {
                                    fontsMenuOpen = false
                                    insertSnippet("font-family: $value;")
                                },
                            )
                            BookdockMenuItem(
                                text = "${font.name} · ${stringResource(R.string.reader_css_insert_font_value)}",
                                onClick = {
                                    fontsMenuOpen = false
                                    insertSnippet(value)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CssImagesManagerSheet(
    scope: ReaderThemeResourceScope,
    assets: List<ReaderImageRef>,
    controller: ReaderThemeController,
    addingImage: Boolean,
    onAddImage: (ReaderImageRef) -> Unit,
    onInsert: (String) -> Unit,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    BookdockSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.groupedCanvas,
        showDragHandle = true,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.reader_css_images),
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.align(Alignment.Center),
                )
                Text(
                    text = stringResource(R.string.resource_done),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(BookdockShapeTokens.control)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (assets.size < ReaderThemeLibraryHelper.MAX_CSS_ASSETS) {
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        ReaderImagePickerRow(
                            scope = scope,
                            store = controller.store,
                            wallpaper = null,
                            loadImage = controller.loadImageBytes,
                            enabled = !addingImage,
                            onPick = onAddImage,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.reader_css_images_limit),
                    fontSize = 12.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                if (assets.isNotEmpty()) {
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        assets.forEachIndexed { index, asset ->
                            BookdockSwipeActionRow(
                                trailingAction = BookdockSwipeAction(
                                    label = stringResource(R.string.reader_css_remove),
                                    background = colors.destructive,
                                    onClick = { onRemove(asset.id) },
                                ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surface)
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    ReaderWallpaperImage(
                                        id = asset.id,
                                        data = asset.data,
                                        loadImage = controller.loadImageBytes,
                                        maxPixelSize = 160,
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(BookdockShapeTokens.control)
                                            .background(colors.surfaceMuted),
                                    )
                                    Text(
                                        text = asset.name,
                                        fontSize = 14.sp,
                                        color = colors.ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = stringResource(R.string.reader_css_insert),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        modifier = Modifier
                                            .clip(BookdockShapeTokens.control)
                                            .clickable { onInsert(asset.id) }
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            if (index < assets.lastIndex) BookdockInsetDivider(startIndent = 74.dp)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

// --- 3 & 4. Theme Combination & Highlight Rule Editor (1:1 port of iOS ReaderDefinitionEditor) ---

@Composable
internal fun ReaderRuleSample(style: ReaderRuleStyle?) {
    val colors = BookdockTheme.colors
    val ink = parseHexComposeColor(style?.textColor, colors.ink)
    val bg = parseHexComposeColor(style?.backgroundColor, Color.Transparent)
    val lineStyle = style?.line?.style ?: if (style?.underline == true) "solid" else null
    val lineColor = parseHexComposeColor(style?.line?.color, ink)

    Box(
        modifier = Modifier
            .background(bg, BookdockShapeTokens.control)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            text = "Aa",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = ink,
        )
        if (lineStyle != null) {
            Canvas(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(4.dp),
            ) {
                val path = Path().apply {
                    moveTo(0f, 2f)
                    val steps = maxOf(1, size.width.toInt())
                    for (x in 1..steps) {
                        val y = if (lineStyle == "wavy") 2f + sin(x * 0.8f) * 1.4f else 2f
                        lineTo(x.toFloat(), y)
                    }
                }
                val effect = if (lineStyle == "dashed") PathEffect.dashPathEffect(floatArrayOf(6f, 4f)) else null
                drawPath(path, color = lineColor, style = Stroke(width = 2.2f, pathEffect = effect))
            }
        }
    }
}

@Composable
private fun ReaderRuleStyleEditor(
    style: ReaderRuleStyle,
    onChange: (ReaderRuleStyle) -> Unit,
) {
    val colors = BookdockTheme.colors
    var pickingTarget by remember { mutableStateOf<String?>(null) }
    var lineMenuOpen by remember { mutableStateOf(false) }

    pickingTarget?.let { target ->
        val (titleRes, initHex) = when (target) {
            "text" -> R.string.reader_palette_fg to (style.textColor ?: composeColorToHex(colors.ink))
            "bg" -> R.string.reader_palette_bg to (style.backgroundColor ?: "#E5BC63")
            else -> R.string.reader_highlight_line_color to (style.line?.color ?: "#B8860B")
        }
        BookdockColorPickerDialog(
            title = stringResource(titleRes),
            initialHex = initHex,
            onDismiss = { pickingTarget = null },
            onConfirm = { picked ->
                when (target) {
                    "text" -> onChange(style.copy(textColor = picked))
                    "bg" -> onChange(style.copy(backgroundColor = picked))
                    else -> onChange(
                        style.copy(
                            underline = null,
                            line = ReaderRuleLine(style = style.line?.style ?: "solid", color = picked),
                        ),
                    )
                }
                pickingTarget = null
            },
        )
    }

    OptionalColorRow(
        title = stringResource(R.string.reader_palette_fg),
        hex = style.textColor,
        onPick = { pickingTarget = "text" },
        onClear = { onChange(style.copy(textColor = null)) },
    )
    BookdockInsetDivider(startIndent = 14.dp)
    OptionalColorRow(
        title = stringResource(R.string.reader_palette_bg),
        hex = style.backgroundColor,
        onPick = { pickingTarget = "bg" },
        onClear = { onChange(style.copy(backgroundColor = null)) },
    )
    BookdockInsetDivider(startIndent = 14.dp)
    val lineStyle = style.line?.style ?: if (style.underline == true) "solid" else ""
    val lineOptions = listOf(
        "" to R.string.reader_highlight_line_none,
        "solid" to R.string.reader_highlight_line_solid,
        "dashed" to R.string.reader_highlight_line_dashed,
        "wavy" to R.string.reader_highlight_line_wavy,
    )
    val currentLineLabel = stringResource(lineOptions.firstOrNull { it.first == lineStyle }?.second ?: R.string.reader_highlight_line_none)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable { lineMenuOpen = true }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.reader_highlight_line_style), fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(currentLineLabel, fontSize = 13.5.sp, color = colors.inkSecondary)
                BookdockPickerChevron()
            }
            BookdockPopupMenu(expanded = lineMenuOpen, onDismissRequest = { lineMenuOpen = false }) {
                lineOptions.forEach { (key, labelRes) ->
                    BookdockMenuItem(
                        text = stringResource(labelRes),
                        selected = key == lineStyle,
                        onClick = {
                            lineMenuOpen = false
                            onChange(
                                style.copy(
                                    underline = null,
                                    line = if (key.isEmpty()) null else ReaderRuleLine(key, style.line?.color),
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
    if (lineStyle.isNotEmpty()) {
        BookdockInsetDivider(startIndent = 14.dp)
        OptionalColorRow(
            title = stringResource(R.string.reader_highlight_line_color),
            hex = style.line?.color,
            onPick = { pickingTarget = "line" },
            onClear = {
                onChange(style.copy(underline = null, line = ReaderRuleLine(lineStyle, null)))
            },
        )
    }
}

@Composable
private fun OptionalColorRow(
    title: String,
    hex: String?,
    onPick: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(onClick = onPick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
        if (hex != null) {
            Surface(
                modifier = Modifier.size(24.dp),
                shape = CircleShape,
                color = parseHexComposeColor(hex, Color.Gray),
                border = BorderStroke(0.75.dp, colors.ink.copy(alpha = 0.2f)),
            ) {}
            BookdockIconButton(
                icon = Icons.Outlined.Close,
                contentDescription = stringResource(R.string.reader_color_clear),
                iconSize = 16.dp,
                onClick = onClear,
            )
        } else {
            Text(stringResource(R.string.reader_color_default), fontSize = 13.5.sp, color = colors.inkSecondary)
        }
    }
}

@Composable
internal fun ReaderDefinitionEditorSheet(
    initial: ReaderDefinition,
    themeState: ResolvedReaderThemeState,
    controller: ReaderThemeController,
    initialSavedComponents: List<ReaderComponentDraft> = emptyList(),
    onDismiss: () -> Unit,
    onStartTrial: ((ReaderTrial) -> Unit)? = null,
    onSave: suspend (ReaderDefinition) -> Unit,
) {
    val colors = BookdockTheme.colors
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    val scope = rememberCoroutineScope()
    val isTheme = initial.kind == "themes"
    var draft by remember { mutableStateOf(initial) }
    val savedComponents = remember { mutableStateListOf<ReaderComponentDraft>().apply { addAll(initialSavedComponents) } }
    var nestedComponent by remember { mutableStateOf<ReaderComponentDraft?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var captureCount by remember { mutableIntStateOf(0) }
    val msgRequireComponent = stringResource(R.string.reader_def_require_component)
    val msgTrialIssue = stringResource(R.string.reader_highlight_issue_trial)
    val msgSaveIssue = stringResource(R.string.reader_highlight_issue_save)
    val resources = remember(controller.deviceThemesRaw, controller.accountThemesRaw, controller.ownedInstanceThemes) {
        ReaderThemeSelectionIndex(
            device = controller.deviceThemesRaw,
            account = if (controller.canManageAccountThemes) controller.accountThemesRaw else null,
            ownedInstance = controller.ownedInstanceThemes,
        )
    }

    LaunchedEffect(isTheme, draft.rule.pattern, draft.rule.isRegex) {
        if (!isTheme && draft.rule.isRegex && draft.rule.pattern.isNotEmpty()) {
            captureCount = runCatching {
                controller.catalogOps.captureCount(draft.rule.toJson(includeId = true))
            }.getOrDefault(0)
        } else {
            captureCount = 0
        }
    }

    fun sourceOf(kind: String, id: String): ReaderThemeResourceScope? {
        savedComponents.firstOrNull { it.kind == kind && it.id == id }?.let { return it.scope }
        if (kind == "palettes" && id in ReaderThemeLibraryHelper.builtInPaletteIDs) {
            return if (controller.canManageAccountThemes) ReaderThemeResourceScope.ACCOUNT else ReaderThemeResourceScope.DEVICE
        }
        return resources.editableScope(kind, id)
    }

    fun rawFor(s: ReaderThemeResourceScope): String? = when (s) {
        ReaderThemeResourceScope.DEVICE -> controller.deviceThemesRaw
        ReaderThemeResourceScope.INSTANCE -> controller.ownedInstanceThemes
        ReaderThemeResourceScope.ACCOUNT -> controller.accountThemesRaw
    }

    fun itemsOf(kind: String): List<ReaderThemeCardItem> {
        val list = when (kind) {
            "palettes" -> themeState.palettes.map { ReaderThemeCardItem(it.id, it.name) }
            "css" -> themeState.cssCards
            else -> themeState.highlightCards
        }.toMutableList()
        savedComponents.filter { it.kind == kind }.forEach { saved ->
            val option = ReaderThemeCardItem(saved.id, saved.name)
            val idx = list.indexOfFirst { it.id == saved.id }
            if (idx >= 0) list[idx] = option else list.add(option)
        }
        return list
    }

    fun editComponent(kind: String, id: String? = null) {
        if (id != null) {
            savedComponents.firstOrNull { it.kind == kind && it.id == id }?.let {
                nestedComponent = it
                return
            }
        }
        val origin = id?.let { sourceOf(kind, it) }
            ?: if (controller.canManageAccountThemes) ReaderThemeResourceScope.ACCOUNT else ReaderThemeResourceScope.DEVICE
        val raw = rawFor(origin)
        when (kind) {
            "palettes" -> {
                val base = if (id != null) {
                    ReaderThemeLibraryHelper.findPalette(id, raw)?.copy(scope = origin)
                        ?: ReaderThemeLibraryHelper.builtInDefaultsLibrary()
                            .let { ReaderThemeLibraryHelper.findPalette(id, it.toString())?.copy(scope = origin) }
                } else {
                    ReaderPaletteDraft(scope = origin)
                }
                if (base != null) nestedComponent = ReaderComponentDraft.Palette(base)
            }
            "css" -> {
                val base = if (id != null) {
                    ReaderThemeLibraryHelper.findCssCard(id, raw)?.copy(scope = origin)
                } else {
                    ReaderCssCardDraft(scope = origin)
                }
                if (base != null) nestedComponent = ReaderComponentDraft.Css(base)
            }
            else -> {
                val rule = if (id != null) {
                    ReaderThemeLibraryHelper.findHighlight(id, raw) ?: ReaderHighlightRule()
                } else {
                    ReaderHighlightRule()
                }
                nestedComponent = ReaderComponentDraft.Definition(
                    ReaderDefinition(kind = "highlights", originalId = id, scope = origin, rule = rule),
                )
            }
        }
    }

    // Nested component editor sheet (preserves parent draft & records savedComponents)
    val nested = nestedComponent
    val nestedTrialCallback: ((ReaderTrial) -> Unit)? = onStartTrial?.let { parentTrial ->
        { childTrial ->
            parentTrial(
                childTrial.copy(
                    parent = draft,
                    saved = savedComponents.toList(),
                ),
            )
        }
    }
    when (nested) {
        is ReaderComponentDraft.Palette -> ReaderPaletteEditorSheet(
            initial = nested.draft,
            controller = controller,
            onDismiss = { nestedComponent = null },
            onStartTrial = nestedTrialCallback,
            onSave = { saved ->
                controller.onSavePalette(saved)
                draft = draft.recordSavedComponent(ReaderComponentDraft.Palette(saved), savedComponents)
            },
        )
        is ReaderComponentDraft.Css -> ReaderCssEditorSheet(
            initial = nested.draft,
            controller = controller,
            onDismiss = { nestedComponent = null },
            onStartTrial = nestedTrialCallback,
            onSave = { saved ->
                controller.onSaveCssCard(saved)
                draft = draft.recordSavedComponent(ReaderComponentDraft.Css(saved), savedComponents)
            },
        )
        is ReaderComponentDraft.Definition -> ReaderDefinitionEditorSheet(
            initial = nested.definition,
            themeState = themeState,
            controller = controller,
            onDismiss = { nestedComponent = null },
            onStartTrial = nestedTrialCallback,
            onSave = { saved ->
                controller.onSaveDefinition(saved)
                draft = draft.recordSavedComponent(ReaderComponentDraft.Definition(saved), savedComponents)
            },
        )
        null -> Unit
    }

    ReaderEditorSheetScaffold(
        title = stringResource(if (isTheme) R.string.reader_def_theme_title else R.string.reader_def_highlight_title),
        canSave = draft.rule.name.trim().isNotEmpty() && !saving,
        saving = saving,
        showTrial = onStartTrial != null,
        onDismiss = onDismiss,
        onTrial = {
            if (onStartTrial == null) return@ReaderEditorSheetScaffold
            scope.launch {
                val request = ReaderTrial(
                    draft = ReaderComponentDraft.Definition(draft),
                    saved = savedComponents.toList(),
                )
                if (!isTheme) {
                    val issue = runCatching {
                        controller.catalogOps.highlightIssue(draft.rule.toJson(includeId = true))
                    }.getOrDefault("invalid")
                    if (issue.isNotEmpty()) {
                        failure = msgTrialIssue
                        return@launch
                    }
                }
                onStartTrial(request)
            }
        },
        onSave = {
            val trimmed = draft.copy(
                rule = draft.rule.copy(
                    name = draft.rule.name.trim(),
                    groups = if (!isTheme && !draft.rule.isRegex) null else draft.rule.groups,
                ),
            )
            saving = true
            failure = null
            scope.launch {
                try {
                    if (isTheme) {
                        val c = trimmed.cards
                        if (c.paletteId == null && c.cssId == null && c.highlightIds.isEmpty()) {
                            failure = msgRequireComponent
                            saving = false
                            return@launch
                        }
                    } else {
                        val groups = trimmed.rule.groups.orEmpty()
                        val issue = controller.catalogOps.highlightIssue(trimmed.rule.toJson(includeId = true))
                        if (issue.isNotEmpty() || groups.map { it.index }.toSet().size != groups.size) {
                            failure = msgSaveIssue
                            saving = false
                            return@launch
                        }
                    }
                    onSave(trimmed)
                    onDismiss()
                } catch (e: Exception) {
                    failure = e.message ?: "Save failed"
                } finally {
                    saving = false
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                BookdockTextField(
                    value = draft.rule.name,
                    onValueChange = { next -> draft = draft.copy(rule = draft.rule.copy(name = next)) },
                    placeholder = stringResource(R.string.reader_def_name),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
            failure?.let { msg ->
                Text(text = msg, fontSize = 12.5.sp, color = colors.destructive, modifier = Modifier.padding(horizontal = 6.dp))
            }

            if (isTheme) {
                // Palettes horizontal swatch picker
                ComponentSectionHeader(stringResource(R.string.reader_theme_palettes)) { editComponent("palettes") }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsOf("palettes").forEach { item ->
                        val active = draft.cards.paletteId == item.id
                        val savedPalette = savedComponents.firstOrNull { it.kind == "palettes" && it.id == item.id }
                            as? ReaderComponentDraft.Palette
                        val sample = savedPalette?.let { p ->
                            ReaderThemeOption(
                                id = item.id,
                                name = p.name,
                                backgroundHex = p.draft.backgroundHex,
                                foregroundHex = p.draft.foregroundHex,
                                accentHex = p.draft.accentHex,
                                wallpaperId = p.draft.wallpaper?.id,
                                wallpaperOpacity = p.draft.opacity ?: 1.0,
                                wallpaperBlur = p.draft.blur ?: 0.0,
                            )
                        } ?: themeState.palettes.firstOrNull { it.id == item.id }
                        var menuOpen by remember { mutableStateOf(false) }
                        val anchorKey = "edit-pal:${item.id}"
                        val tileBounds = remember(item.id) { ContextMenuAnchorBounds() }
                        val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                        val palBody: @Composable () -> Unit = {
                            Column(
                                modifier = Modifier.width(56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(
                                    modifier = Modifier.size(46.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(CircleShape)
                                            .background(parseHexComposeColor(sample?.backgroundHex, colors.surface))
                                            .border(
                                                width = if (active) 2.dp else 1.dp,
                                                color = if (active) colors.ink else colors.ink.copy(alpha = 0.12f),
                                                shape = CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        sample?.wallpaperId?.let { wid ->
                                            ReaderWallpaperImage(
                                                id = wid,
                                                loadImage = controller.loadImageBytes,
                                                maxPixelSize = 120,
                                                opacity = sample.wallpaperOpacity.toFloat(),
                                                blurRadiusDp = sample.wallpaperBlur.toFloat(),
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        Text(
                                            text = "A",
                                            fontSize = 18.sp,
                                            color = parseHexComposeColor(sample?.foregroundHex, colors.ink),
                                        )
                                    }
                                    if (active) {
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .size(16.dp)
                                                .background(colors.surface, CircleShape),
                                        )
                                    }
                                }
                                Text(item.name, fontSize = 11.5.sp, color = colors.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .alpha(if (isLifted) 0f else 1f)
                                .contextMenuAnchor(tileBounds)
                                .clip(BookdockShapeTokens.control)
                                .combinedClickable(
                                    onClick = {
                                        draft = draft.copy(
                                            cards = draft.cards.copy(paletteId = if (active) null else item.id),
                                        )
                                    },
                                    onLongClick = {
                                        if (contextMenu != null && !tileBounds.rect.isEmpty) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextMenu.show(
                                                BookdockContextMenuRequest(
                                                    anchorKey = anchorKey,
                                                    anchorBounds = tileBounds.rect,
                                                    previewScale = 1.08f,
                                                    preview = { palBody() },
                                                    menuContent = { _, runAfterDismiss ->
                                                        ComponentContextMenuItems(
                                                            origin = sourceOf("palettes", item.id),
                                                            onEdit = { runAfterDismiss { editComponent("palettes", item.id) } },
                                                            onCopy = {
                                                                runAfterDismiss {
                                                                    scope.launch {
                                                                        runCatching { controller.onCopyResource("palettes", item.id, sourceOf("palettes", item.id)) }
                                                                            .onFailure { failure = it.message }
                                                                    }
                                                                }
                                                            },
                                                        )
                                                    },
                                                ),
                                            )
                                        } else {
                                            menuOpen = true
                                        }
                                    },
                                ),
                        ) {
                            palBody()
                            ComponentContextMenu(
                                expanded = menuOpen,
                                origin = sourceOf("palettes", item.id),
                                onDismiss = { menuOpen = false },
                                onEdit = { editComponent("palettes", item.id) },
                                onCopy = {
                                    scope.launch {
                                        runCatching { controller.onCopyResource("palettes", item.id, sourceOf("palettes", item.id)) }
                                            .onFailure { failure = it.message }
                                    }
                                },
                            )
                        }
                    }
                }

                // CSS rows
                ComponentSectionHeader(stringResource(R.string.reader_theme_css_section)) { editComponent("css") }
                val cssList = itemsOf("css")
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    if (cssList.isEmpty()) {
                        Text(
                            text = stringResource(R.string.reader_theme_css_empty),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    } else {
                        cssList.forEachIndexed { index, item ->
                            val active = draft.cards.cssId == item.id
                            var menuOpen by remember { mutableStateOf(false) }
                            val anchorKey = "edit-css:${item.id}"
                            val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                            val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                            val cssRowBody: @Composable () -> Unit = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(item.name, fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                    if (active) Icon(Icons.Outlined.Check, null, tint = colors.ink, modifier = Modifier.size(16.dp))
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(rowBounds)
                                    .combinedClickable(
                                        onClick = {
                                            draft = draft.copy(
                                                cards = draft.cards.copy(cssId = if (active) null else item.id),
                                            )
                                        },
                                        onLongClick = {
                                            if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextMenu.show(
                                                    BookdockContextMenuRequest(
                                                        anchorKey = anchorKey,
                                                        anchorBounds = rowBounds.rect,
                                                        previewScale = 1.03f,
                                                        previewShadowShape = BookdockShapeTokens.card,
                                                        preview = {
                                                            Box(Modifier.background(colors.surface, BookdockShapeTokens.card)) { cssRowBody() }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            ComponentContextMenuItems(
                                                                origin = sourceOf("css", item.id),
                                                                onEdit = { runAfterDismiss { editComponent("css", item.id) } },
                                                                onCopy = {
                                                                    runAfterDismiss {
                                                                        scope.launch {
                                                                            runCatching { controller.onCopyResource("css", item.id, sourceOf("css", item.id)) }
                                                                                .onFailure { failure = it.message }
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        },
                                                    ),
                                                )
                                            } else {
                                                menuOpen = true
                                            }
                                        },
                                    ),
                            ) {
                                cssRowBody()
                                ComponentContextMenu(
                                    expanded = menuOpen,
                                    origin = sourceOf("css", item.id),
                                    onDismiss = { menuOpen = false },
                                    onEdit = { editComponent("css", item.id) },
                                    onCopy = {
                                        scope.launch {
                                            runCatching { controller.onCopyResource("css", item.id, sourceOf("css", item.id)) }
                                                .onFailure { failure = it.message }
                                        }
                                    },
                                )
                            }
                            if (index < cssList.lastIndex) BookdockInsetDivider(startIndent = 14.dp)
                        }
                    }
                }

                // Highlight rules rows
                ComponentSectionHeader(stringResource(R.string.reader_theme_highlights_section)) { editComponent("highlights") }
                val hlList = itemsOf("highlights")
                BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                    if (hlList.isEmpty()) {
                        Text(
                            text = stringResource(R.string.reader_theme_highlights_empty),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    } else {
                        hlList.forEachIndexed { index, item ->
                            val active = item.id in draft.cards.highlightIds
                            val sampleStyle = remember(item.id, savedComponents.size, controller.deviceThemesRaw, controller.accountThemesRaw) {
                                (savedComponents.firstOrNull { it.kind == "highlights" && it.id == item.id } as? ReaderComponentDraft.Definition)
                                    ?.definition?.rule?.style
                                    ?: sourceOf("highlights", item.id)?.let { s ->
                                        ReaderThemeLibraryHelper.findHighlight(item.id, rawFor(s))?.style
                                    }
                            }
                            var menuOpen by remember { mutableStateOf(false) }
                            val anchorKey = "edit-hl:${item.id}"
                            val rowBounds = remember(item.id) { ContextMenuAnchorBounds() }
                            val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                            val hlRowBody: @Composable () -> Unit = {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ReaderRuleSample(sampleStyle)
                                    Text(item.name, fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
                                    if (active) Icon(Icons.Outlined.Check, null, tint = colors.ink, modifier = Modifier.size(16.dp))
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(rowBounds)
                                    .combinedClickable(
                                        onClick = {
                                            val next = if (active) draft.cards.highlightIds - item.id
                                            else draft.cards.highlightIds + item.id
                                            draft = draft.copy(cards = draft.cards.copy(highlightIds = next))
                                        },
                                        onLongClick = {
                                            if (contextMenu != null && !rowBounds.rect.isEmpty) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                contextMenu.show(
                                                    BookdockContextMenuRequest(
                                                        anchorKey = anchorKey,
                                                        anchorBounds = rowBounds.rect,
                                                        previewScale = 1.03f,
                                                        previewShadowShape = BookdockShapeTokens.card,
                                                        preview = {
                                                            Box(Modifier.background(colors.surface, BookdockShapeTokens.card)) { hlRowBody() }
                                                        },
                                                        menuContent = { _, runAfterDismiss ->
                                                            ComponentContextMenuItems(
                                                                origin = sourceOf("highlights", item.id),
                                                                onEdit = { runAfterDismiss { editComponent("highlights", item.id) } },
                                                                onCopy = {
                                                                    runAfterDismiss {
                                                                        scope.launch {
                                                                            runCatching { controller.onCopyResource("highlights", item.id, sourceOf("highlights", item.id)) }
                                                                                .onFailure { failure = it.message }
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        },
                                                    ),
                                                )
                                            } else {
                                                menuOpen = true
                                            }
                                        },
                                    ),
                            ) {
                                hlRowBody()
                                ComponentContextMenu(
                                    expanded = menuOpen,
                                    origin = sourceOf("highlights", item.id),
                                    onDismiss = { menuOpen = false },
                                    onEdit = { editComponent("highlights", item.id) },
                                    onCopy = {
                                        scope.launch {
                                            runCatching { controller.onCopyResource("highlights", item.id, sourceOf("highlights", item.id)) }
                                                .onFailure { failure = it.message }
                                        }
                                    },
                                )
                            }
                            if (index < hlList.lastIndex) BookdockInsetDivider(startIndent = 14.dp)
                        }
                    }
                }
            } else {
                // Highlight rule editor
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(stringResource(R.string.reader_highlight_match), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary, modifier = Modifier.padding(horizontal = 6.dp))
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.reader_highlight_regex), fontSize = 14.sp, color = colors.ink, modifier = Modifier.weight(1f))
                            BookdockSwitch(
                                checked = draft.rule.isRegex,
                                onCheckedChange = { regex ->
                                    draft = draft.copy(
                                        rule = draft.rule.copy(
                                            isRegex = regex,
                                            groups = if (!regex) null else draft.rule.groups,
                                        ),
                                    )
                                },
                            )
                        }
                        BookdockInsetDivider(startIndent = 14.dp)
                        BookdockTextField(
                            value = draft.rule.pattern,
                            onValueChange = { next -> draft = draft.copy(rule = draft.rule.copy(pattern = next)) },
                            placeholder = stringResource(R.string.reader_highlight_pattern),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                    if (draft.rule.isRegex && captureCount > 0) {
                        Text(
                            text = stringResource(R.string.reader_highlight_groups_available_fmt, captureCount),
                            fontSize = 12.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                    }
                }

                // Base style section
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.reader_highlight_base_style), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary, modifier = Modifier.weight(1f))
                        ReaderRuleSample(draft.rule.style)
                    }
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        ReaderRuleStyleEditor(
                            style = draft.rule.style ?: ReaderRuleStyle(),
                            onChange = { nextStyle -> draft = draft.copy(rule = draft.rule.copy(style = nextStyle)) },
                        )
                    }
                }

                // Capture group styles
                if (draft.rule.isRegex) {
                    val groups = draft.rule.groups.orEmpty()
                    groups.forEachIndexed { idx, group ->
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_highlight_group_fmt, group.index),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (group.index > captureCount) colors.destructive else colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(R.string.reader_css_remove),
                                    fontSize = 13.sp,
                                    color = colors.destructive,
                                    modifier = Modifier
                                        .clip(BookdockShapeTokens.control)
                                        .clickable {
                                            val next = groups.toMutableList().apply { removeAt(idx) }
                                            draft = draft.copy(rule = draft.rule.copy(groups = next))
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            }
                            BookdockInsetDivider(startIndent = 14.dp)
                            ReaderRuleStyleEditor(
                                style = group.style,
                                onChange = { nextStyle ->
                                    val next = groups.toMutableList().apply { this[idx] = group.copy(style = nextStyle) }
                                    draft = draft.copy(rule = draft.rule.copy(groups = next))
                                },
                            )
                        }
                    }
                    val used = groups.map { it.index }.toSet()
                    val nextAvailable = (1..captureCount).firstOrNull { it !in used }
                    if (nextAvailable != null) {
                        BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .clickable {
                                        val next = groups + ReaderHighlightGroup(
                                            index = nextAvailable,
                                            style = ReaderRuleStyle(textColor = "#B8860B"),
                                        )
                                        draft = draft.copy(rule = draft.rule.copy(groups = next))
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.reader_highlight_add_group), fontSize = 14.sp, color = colors.ink)
                            }
                        }
                    }
                }

                // Web Worker live preview
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(stringResource(R.string.reader_highlight_preview), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.inkSecondary, modifier = Modifier.padding(horizontal = 6.dp))
                    BookdockGroupedCard(shape = BookdockShapeTokens.card) {
                        ReaderHighlightPreview(
                            rule = draft.rule,
                            onSampleChange = { sample ->
                                draft = draft.copy(rule = draft.rule.copy(sampleText = sample.ifEmpty { null }))
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            ReaderThemeAvailabilitySection(
                isOwner = controller.isOwner,
                scope = draft.scope,
                builtin = isTheme && draft.originalId in ReaderThemeLibraryHelper.builtInPaletteIDs,
                inCard = true,
                onScopeChange = { next -> draft = draft.copy(scope = next) },
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ComponentSectionHeader(
    title: String,
    onAdd: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val desc = stringResource(R.string.reader_theme_new_fmt, title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = colors.inkSecondary,
            modifier = Modifier.weight(1f),
        )
        BookdockIconButton(
            icon = Icons.Outlined.Add,
            contentDescription = desc,
            iconSize = 19.dp,
            onClick = onAdd,
        )
    }
}

@Composable
private fun ComponentContextMenuItems(
    origin: ReaderThemeResourceScope?,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
) {
    if (origin != null) {
        BookdockMenuItem(
            text = stringResource(R.string.resource_edit),
            leadingIcon = { Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(16.dp)) },
            onClick = onEdit,
        )
    }
    BookdockMenuItem(
        text = stringResource(R.string.reader_theme_copy),
        leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp)) },
        onClick = onCopy,
    )
}

@Composable
private fun ComponentContextMenu(
    expanded: Boolean,
    origin: ReaderThemeResourceScope?,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
) {
    BookdockPopupMenu(expanded = expanded, onDismissRequest = onDismiss) {
        ComponentContextMenuItems(
            origin = origin,
            onEdit = {
                onDismiss()
                onEdit()
            },
            onCopy = {
                onDismiss()
                onCopy()
            },
        )
    }
}
