package app.bookdock.android.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.PageTurnStyle
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderThemePalette
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Locale
import kotlin.math.roundToInt

internal enum class AppearanceSubpage {
    PRESETS,
    FONT,
    LAYOUT,
    CHAPTER_TITLE,
    DISPLAY,
    THEME,
}

@Composable
internal fun AppearanceDetailGrid(
    config: ReaderAppearanceConfig,
    themeState: ResolvedReaderThemeState,
    onOpenSubpage: (AppearanceSubpage) -> Unit,
) {
    val systemFontLabel = stringResource(R.string.reader_font_system)
    val fontName = if (config.fontFamily == "system" || config.fontFamily == "sans-serif") {
        systemFontLabel
    } else {
        config.fontFamily
    }
    val fontSummary = if (config.fontWeight >= 550) {
        "$fontName · ${stringResource(R.string.reader_font_bold_short)}"
    } else {
        fontName
    }
    val indentText = if (config.indent <= 0.0) {
        stringResource(R.string.reader_indent_none)
    } else {
        "${formatCompactStep(config.indent)}em"
    }
    val layoutSummary = "${stringResource(R.string.reader_line_height)} ${String.format(Locale.US, "%.1f", config.lineHeight)} · $indentText"
    val selectedTheme = themeState.themes.firstOrNull { it.id == themeState.selectedThemeId }
    val themeSummary = when {
        selectedTheme == null -> stringResource(R.string.reader_theme_custom)
        ReaderThemePalette.fromId(selectedTheme.id) != null ->
            stringResource(requireNotNull(ReaderThemePalette.fromId(selectedTheme.id)).labelRes)
        else -> selectedTheme.name
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DetailEntryTile(
                title = stringResource(R.string.reader_override_font),
                icon = Icons.Outlined.TextFields,
                summary = fontSummary,
                onClick = { onOpenSubpage(AppearanceSubpage.FONT) },
                modifier = Modifier.weight(1f),
            )
            DetailEntryTile(
                title = stringResource(R.string.reader_override_layout),
                icon = Icons.AutoMirrored.Outlined.FormatAlignLeft,
                summary = layoutSummary,
                onClick = { onOpenSubpage(AppearanceSubpage.LAYOUT) },
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DetailEntryTile(
                title = stringResource(R.string.reader_override_display),
                icon = Icons.Outlined.Visibility,
                summary = null,
                onClick = { onOpenSubpage(AppearanceSubpage.DISPLAY) },
                modifier = Modifier.weight(1f),
            )
            DetailEntryTile(
                title = stringResource(R.string.reader_override_theme),
                icon = Icons.Outlined.Palette,
                summary = themeSummary,
                onClick = { onOpenSubpage(AppearanceSubpage.THEME) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DetailEntryTile(
    title: String,
    icon: ImageVector,
    summary: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(13.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(13.dp),
        color = colors.surface,
        contentColor = colors.ink,
        border = BorderStroke(0.5.dp, colors.cardBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(15.dp),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(15.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    maxLines = 1,
                )
                Text(
                    text = summary.orEmpty(),
                    fontSize = 11.5.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ReaderFontSubpage(
    config: ReaderAppearanceConfig,
    isReflowableEpub: Boolean,
    isBookOverride: Boolean,
    themeSource: ReaderThemeSource?,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onToggleBookOverride: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val systemLabel = stringResource(R.string.reader_font_system)
    val fontOptions = remember(themeSource, systemLabel) {
        val list = mutableListOf("sans-serif" to systemLabel)
        val hidden = themeSource?.hiddenFontIDs.orEmpty()
        themeSource?.availableFonts.orEmpty().forEach { id ->
            if (id != "sans-serif" && id !in hidden && list.none { it.first == id }) {
                list.add(id to id)
            }
        }
        list
    }
    val selectedFont = if (config.fontFamily == "system") "sans-serif" else config.fontFamily

    SubpageScaffold(
        title = stringResource(R.string.reader_override_font),
        onBack = onBack,
    ) {
        // 2-column font cards
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            fontOptions.chunked(2).forEach { rowFonts ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowFonts.forEach { (id, name) ->
                        val selected = selectedFont == id
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.RadioButton) {
                                    onUpdateConfig { it.copy(fontFamily = id) }
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = colors.surface,
                            border = BorderStroke(
                                width = if (selected) 1.6.dp else 0.5.dp,
                                color = if (selected) colors.ink else colors.cardBorder,
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = name,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = colors.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (rowFonts.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
            ToggleSettingRow(
                title = stringResource(R.string.reader_font_bold),
                checked = config.fontWeight >= 550,
                onCheckedChange = { bold ->
                    onUpdateConfig { it.copy(fontWeight = if (bold) 600 else 400) }
                },
            )
            if (isReflowableEpub) {
                BookdockInsetDivider(startIndent = 16.dp)
                ToggleSettingRow(
                    title = stringResource(R.string.reader_override_book_font),
                    checked = config.overrideBookFont,
                    onCheckedChange = { enabled ->
                        onUpdateConfig { it.copy(overrideBookFont = enabled) }
                    },
                )
            }
        }

        if (themeSource != null) {
            BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
                ToggleSettingRow(
                    title = stringResource(R.string.reader_book_override_font),
                    checked = isBookOverride,
                    onCheckedChange = onToggleBookOverride,
                )
            }
        }
    }
}

@Composable
internal fun ReaderLayoutSubpage(
    config: ReaderAppearanceConfig,
    isReflowableEpub: Boolean,
    isBookOverride: Boolean,
    hasThemeSource: Boolean,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onToggleBookOverride: (Boolean) -> Unit,
    onOpenChapterTitle: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scrollMode = config.pageTurnStyle.isScrolled
    val hPadding = if (scrollMode) config.scrollHorizontalPadding else config.horizontalPadding
    val vPadding = if (scrollMode) config.scrollVerticalPadding else config.verticalPadding
    val alignLabel = stringResource(
        when (config.chapterTitleAlign) {
            "center" -> R.string.reader_align_center
            "end", "right" -> R.string.reader_align_end
            else -> R.string.reader_align_start
        }
    )
    val chapterTitleSummary = "$alignLabel · ${String.format(Locale.US, "%.1f×", config.chapterTitleSize)}"

    SubpageScaffold(
        title = stringResource(R.string.reader_override_layout),
        onBack = onBack,
    ) {
        SubpageSection(title = stringResource(R.string.reader_section_paragraph)) {
            StepperSettingRow(
                title = stringResource(R.string.reader_line_height),
                valueText = String.format(Locale.US, "%.1f", config.lineHeight),
                canDecrease = config.lineHeight > 1.15,
                canIncrease = config.lineHeight < 2.45,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.lineHeight - 0.1) * 10).roundToInt() / 10.0
                        it.copy(lineHeight = next.coerceAtLeast(1.1))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.lineHeight + 0.1) * 10).roundToInt() / 10.0
                        it.copy(lineHeight = next.coerceAtMost(2.5))
                    }
                },
            )
            BookdockInsetDivider(startIndent = 16.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_paragraph_spacing),
                valueText = "${formatCompactStep(config.paragraphSpacing)} em",
                canDecrease = config.paragraphSpacing > 0.05,
                canIncrease = config.paragraphSpacing < 2.45,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.paragraphSpacing - 0.1) * 10).roundToInt() / 10.0
                        it.copy(paragraphSpacing = next.coerceAtLeast(0.0))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.paragraphSpacing + 0.1) * 10).roundToInt() / 10.0
                        it.copy(paragraphSpacing = next.coerceAtMost(2.5))
                    }
                },
            )
            BookdockInsetDivider(startIndent = 16.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_letter_spacing),
                valueText = "${formatCompactStep(config.letterSpacing)} px",
                canDecrease = config.letterSpacing > -0.95,
                canIncrease = config.letterSpacing < 2.95,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.letterSpacing - 0.5) * 2).roundToInt() / 2.0
                        it.copy(letterSpacing = next.coerceAtLeast(-1.0))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.letterSpacing + 0.5) * 2).roundToInt() / 2.0
                        it.copy(letterSpacing = next.coerceAtMost(3.0))
                    }
                },
            )
            BookdockInsetDivider(startIndent = 16.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_indent),
                valueText = "${formatCompactStep(config.indent)} em",
                canDecrease = config.indent > 0.25,
                canIncrease = config.indent < 3.75,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.indent - 0.5) * 2).roundToInt() / 2.0
                        it.copy(indent = next.coerceAtLeast(0.0))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.indent + 0.5) * 2).roundToInt() / 2.0
                        it.copy(indent = next.coerceAtMost(4.0))
                    }
                },
            )
            BookdockInsetDivider(startIndent = 16.dp)
            ToggleSettingRow(
                title = stringResource(R.string.reader_justify),
                checked = config.textAlignJustify,
                onCheckedChange = { enabled ->
                    onUpdateConfig { it.copy(textAlignJustify = enabled) }
                },
            )
        }

        SubpageSection(title = stringResource(R.string.reader_section_page)) {
            StepperSettingRow(
                title = stringResource(R.string.reader_horizontal_padding),
                valueText = hPadding.toString(),
                canDecrease = hPadding > 0,
                canIncrease = hPadding < 120,
                onDecrease = {
                    onUpdateConfig {
                        val next = (hPadding - 4).coerceAtLeast(0)
                        if (scrollMode) it.copy(scrollHorizontalPadding = next) else it.copy(horizontalPadding = next)
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = (hPadding + 4).coerceAtMost(120)
                        if (scrollMode) it.copy(scrollHorizontalPadding = next) else it.copy(horizontalPadding = next)
                    }
                },
            )
            BookdockInsetDivider(startIndent = 16.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_vertical_padding),
                valueText = vPadding.toString(),
                canDecrease = vPadding > 0,
                canIncrease = vPadding < 80,
                onDecrease = {
                    onUpdateConfig {
                        val next = (vPadding - 4).coerceAtLeast(0)
                        if (scrollMode) it.copy(scrollVerticalPadding = next) else it.copy(verticalPadding = next)
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = (vPadding + 4).coerceAtMost(80)
                        if (scrollMode) it.copy(scrollVerticalPadding = next) else it.copy(verticalPadding = next)
                    }
                },
            )
        }

        BookdockGroupedCard(shape = RoundedCornerShape(13.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 42.dp)
                    .clickable(role = Role.Button, onClick = onOpenChapterTitle)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.reader_chapter_title),
                    fontSize = 14.sp,
                    color = colors.ink,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = chapterTitleSummary,
                        fontSize = 13.sp,
                        color = colors.inkSecondary,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (isReflowableEpub) {
                BookdockInsetDivider(startIndent = 14.dp)
                ToggleSettingRow(
                    title = stringResource(R.string.reader_override_book_layout),
                    checked = config.overrideBookLayout,
                    onCheckedChange = { enabled ->
                        onUpdateConfig { it.copy(overrideBookLayout = enabled) }
                    },
                )
            }
        }

        if (hasThemeSource) {
            BookdockGroupedCard(shape = RoundedCornerShape(13.dp)) {
                ToggleSettingRow(
                    title = stringResource(R.string.reader_book_override_layout),
                    checked = isBookOverride,
                    onCheckedChange = onToggleBookOverride,
                )
            }
        }
    }
}

@Composable
internal fun ReaderChapterTitleSubpage(
    config: ReaderAppearanceConfig,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onBack: () -> Unit,
) {
    val alignOptions = listOf(
        "start" to R.string.reader_align_start,
        "center" to R.string.reader_align_center,
        "end" to R.string.reader_align_end,
    )
    SubpageScaffold(
        title = stringResource(R.string.reader_chapter_title),
        onBack = onBack,
    ) {
        BookdockGroupedCard(shape = RoundedCornerShape(13.dp)) {
            ChoiceSettingRow(
                title = stringResource(R.string.reader_chapter_title_align),
                options = alignOptions,
                selectedKey = config.chapterTitleAlign,
                onSelect = { align -> onUpdateConfig { it.copy(chapterTitleAlign = align) } },
            )
            BookdockInsetDivider(startIndent = 14.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_chapter_title_size),
                valueText = String.format(Locale.US, "%.1f×", config.chapterTitleSize),
                canDecrease = config.chapterTitleSize > 1.05,
                canIncrease = config.chapterTitleSize < 2.35,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.chapterTitleSize - 0.1) * 10).roundToInt() / 10.0
                        it.copy(chapterTitleSize = next.coerceAtLeast(1.0))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.chapterTitleSize + 0.1) * 10).roundToInt() / 10.0
                        it.copy(chapterTitleSize = next.coerceAtMost(2.4))
                    }
                },
            )
            BookdockInsetDivider(startIndent = 14.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_chapter_title_top),
                valueText = "${formatCompactStep(config.chapterTitleTopSpacing)} em",
                canDecrease = config.chapterTitleTopSpacing > 0.1,
                canIncrease = config.chapterTitleTopSpacing < 2.9,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.chapterTitleTopSpacing - 0.2) * 10).roundToInt() / 10.0
                        it.copy(chapterTitleTopSpacing = next.coerceAtLeast(0.0))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.chapterTitleTopSpacing + 0.2) * 10).roundToInt() / 10.0
                        it.copy(chapterTitleTopSpacing = next.coerceAtMost(3.0))
                    }
                },
            )
            BookdockInsetDivider(startIndent = 14.dp)
            StepperSettingRow(
                title = stringResource(R.string.reader_chapter_title_bottom),
                valueText = "${formatCompactStep(config.chapterTitleBottomSpacing)} em",
                canDecrease = config.chapterTitleBottomSpacing > 0.1,
                canIncrease = config.chapterTitleBottomSpacing < 2.9,
                onDecrease = {
                    onUpdateConfig {
                        val next = ((it.chapterTitleBottomSpacing - 0.2) * 10).roundToInt() / 10.0
                        it.copy(chapterTitleBottomSpacing = next.coerceAtLeast(0.0))
                    }
                },
                onIncrease = {
                    onUpdateConfig {
                        val next = ((it.chapterTitleBottomSpacing + 0.2) * 10).roundToInt() / 10.0
                        it.copy(chapterTitleBottomSpacing = next.coerceAtMost(3.0))
                    }
                },
            )
        }
    }
}

@Composable
internal fun ReaderDisplaySubpage(
    config: ReaderAppearanceConfig,
    isReflowableEpub: Boolean,
    isBookOverride: Boolean,
    hasThemeSource: Boolean,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onToggleBookOverride: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val marginalOptions = remember {
        listOf(
            "none" to R.string.reader_marginal_none,
            "bookTitle" to R.string.reader_marginal_book_title,
            "chapter" to R.string.reader_marginal_chapter,
            "chapterProgress" to R.string.reader_marginal_chapter_progress,
            "bookProgress" to R.string.reader_marginal_book_progress,
            "chapterWordCount" to R.string.reader_marginal_chapter_words,
            "chapterRemainingTime" to R.string.reader_marginal_chapter_remaining,
            "time" to R.string.reader_marginal_time,
        )
    }
    val chineseOptions = remember {
        listOf(
            "off" to R.string.reader_chinese_off,
            "simplified" to R.string.reader_chinese_simplified,
            "traditional" to R.string.reader_chinese_traditional,
        )
    }

    SubpageScaffold(
        title = stringResource(R.string.reader_override_display),
        onBack = onBack,
    ) {
        // Segmented page-turn mode selector
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceMuted,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                PageTurnStyle.entries.forEach { style ->
                    val selected = config.pageTurnStyle == style
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (selected) colors.surface else Color.Transparent)
                            .clickable(role = Role.RadioButton) {
                                onUpdateConfig {
                                    val anim = if (style.isScrolled) {
                                        if (it.pageTurnStyle.isScrolled) it.pageAnimationWhenPaged else it.pageTurnStyle.isAnimated
                                    } else {
                                        style.isAnimated
                                    }
                                    it.copy(pageTurnStyle = style, pageAnimationWhenPaged = anim)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(style.labelRes),
                            fontSize = 13.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) colors.ink else colors.inkSecondary,
                        )
                    }
                }
            }
        }

        // Header settings
        BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
            ToggleSettingRow(
                title = stringResource(R.string.reader_header),
                checked = config.showHeader,
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(showHeader = enabled) } },
            )
            if (config.showHeader) {
                BookdockInsetDivider(startIndent = 16.dp)
                ChoiceSettingRow(
                    title = stringResource(R.string.reader_pos_left),
                    options = marginalOptions,
                    selectedKey = config.headerLeft,
                    onSelect = { v -> onUpdateConfig { it.copy(headerLeft = v) } },
                )
                BookdockInsetDivider(startIndent = 16.dp)
                ChoiceSettingRow(
                    title = stringResource(R.string.reader_pos_center),
                    options = marginalOptions,
                    selectedKey = config.headerCenter,
                    onSelect = { v -> onUpdateConfig { it.copy(headerCenter = v) } },
                )
                BookdockInsetDivider(startIndent = 16.dp)
                ChoiceSettingRow(
                    title = stringResource(R.string.reader_pos_right),
                    options = marginalOptions,
                    selectedKey = config.headerRight,
                    onSelect = { v -> onUpdateConfig { it.copy(headerRight = v) } },
                )
            }
        }

        // Footer settings
        BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
            ToggleSettingRow(
                title = stringResource(R.string.reader_footer),
                checked = config.showFooter,
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(showFooter = enabled) } },
            )
            if (config.showFooter) {
                BookdockInsetDivider(startIndent = 16.dp)
                ChoiceSettingRow(
                    title = stringResource(R.string.reader_pos_left),
                    options = marginalOptions,
                    selectedKey = config.footerLeft,
                    onSelect = { v -> onUpdateConfig { it.copy(footerLeft = v) } },
                )
                BookdockInsetDivider(startIndent = 16.dp)
                ChoiceSettingRow(
                    title = stringResource(R.string.reader_pos_center),
                    options = marginalOptions,
                    selectedKey = config.footerCenter,
                    onSelect = { v -> onUpdateConfig { it.copy(footerCenter = v) } },
                )
                BookdockInsetDivider(startIndent = 16.dp)
                ChoiceSettingRow(
                    title = stringResource(R.string.reader_pos_right),
                    options = marginalOptions,
                    selectedKey = config.footerRight,
                    onSelect = { v -> onUpdateConfig { it.copy(footerRight = v) } },
                )
            }
        }

        // Text transforms
        BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
            ChoiceSettingRow(
                title = stringResource(R.string.reader_chinese_conversion),
                options = chineseOptions,
                selectedKey = config.chineseConversion,
                onSelect = { v -> onUpdateConfig { it.copy(chineseConversion = v) } },
            )
            if (isReflowableEpub) {
                BookdockInsetDivider(startIndent = 16.dp)
                ToggleSettingRow(
                    title = stringResource(R.string.reader_clean_reading),
                    checked = config.cleanReading,
                    onCheckedChange = { enabled -> onUpdateConfig { it.copy(cleanReading = enabled) } },
                )
            }
            BookdockInsetDivider(startIndent = 16.dp)
            ToggleSettingRow(
                title = stringResource(R.string.reader_display_show_friend_ideas),
                checked = config.showFriendIdeas,
                onCheckedChange = { enabled -> onUpdateConfig { it.copy(showFriendIdeas = enabled) } },
            )
        }

        if (hasThemeSource) {
            BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
                ToggleSettingRow(
                    title = stringResource(R.string.reader_book_override_display),
                    checked = isBookOverride,
                    onCheckedChange = onToggleBookOverride,
                )
            }
        }
    }
}

@Composable
internal fun ReaderThemeSubpage(
    themeState: ResolvedReaderThemeState,
    isBookOverride: Boolean,
    hasThemeSource: Boolean,
    onSelectTheme: (String) -> Unit,
    onSelectPalette: (String) -> Unit,
    onToggleBookOverride: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    SubpageScaffold(
        title = stringResource(R.string.reader_override_theme),
        onBack = onBack,
    ) {
        // All available themes
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.reader_theme_combinations),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.inkSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                themeState.themes.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { option ->
                            val builtInLabel = ReaderThemePalette.fromId(option.id)?.labelRes
                            val label = if (builtInLabel != null) stringResource(builtInLabel) else option.name
                            ThemeGalleryTile(
                                option = option,
                                label = label,
                                selected = themeState.selectedThemeId == option.id,
                                onClick = { onSelectTheme(option.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // All available palettes
        if (themeState.palettes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.reader_theme_palettes),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    themeState.palettes.chunked(4).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { option ->
                                val builtInLabel = ReaderThemePalette.fromId(option.id)?.labelRes
                                val label = if (builtInLabel != null) stringResource(builtInLabel) else option.name
                                ThemeGalleryTile(
                                    option = option,
                                    label = label,
                                    selected = themeState.effectivePaletteId == option.id,
                                    onClick = { onSelectPalette(option.id) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        if (hasThemeSource) {
            BookdockGroupedCard(shape = RoundedCornerShape(15.dp)) {
                ToggleSettingRow(
                    title = stringResource(R.string.reader_book_override_theme),
                    checked = isBookOverride,
                    onCheckedChange = onToggleBookOverride,
                )
            }
        }
    }
}

@Composable
private fun SubpageScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = BookdockTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .padding(horizontal = 6.dp),
        ) {
            BookdockIconButton(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.action_back),
                iconSize = 19.dp,
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun SubpageSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = BookdockTheme.colors.inkSecondary,
            modifier = Modifier.padding(start = 10.dp),
        )
        BookdockGroupedCard(shape = RoundedCornerShape(13.dp), content = content)
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        BookdockSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StepperSettingRow(
    title: String,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = valueText,
            fontSize = 13.sp,
            color = colors.inkSecondary,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(min = 40.dp),
        )
        Surface(
            shape = CircleShape,
            color = colors.surfaceMuted,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(width = 30.dp, height = 26.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canDecrease, role = Role.Button, onClick = onDecrease)
                        .alpha(if (canDecrease) 1f else 0.35f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Remove,
                        contentDescription = stringResource(R.string.reader_decrease_setting_fmt, title),
                        tint = colors.ink,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .width(0.5.dp)
                        .height(12.dp)
                        .background(colors.hairline),
                )
                Box(
                    modifier = Modifier
                        .size(width = 30.dp, height = 26.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canIncrease, role = Role.Button, onClick = onIncrease)
                        .alpha(if (canIncrease) 1f else 0.35f),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.reader_increase_setting_fmt, title),
                        tint = colors.ink,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ChoiceSettingRow(
    title: String,
    options: List<Pair<String, Int>>,
    selectedKey: String,
    onSelect: (String) -> Unit,
) {
    val colors = BookdockTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val currentLabelRes = options.firstOrNull { it.first == selectedKey }?.second ?: options.first().second
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(role = Role.Button) { expanded = true }
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 14.sp,
            color = colors.ink,
        )
        Box {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = stringResource(currentLabelRes),
                    fontSize = 13.5.sp,
                    color = colors.inkSecondary,
                )
                BookdockPickerChevron()
            }
            Box(Modifier.align(Alignment.BottomEnd)) {
                BookdockPopupMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    options.forEach { (key, labelRes) ->
                        BookdockMenuItem(
                            text = stringResource(labelRes),
                            selected = key == selectedKey,
                            onClick = {
                                expanded = false
                                onSelect(key)
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun formatCompactStep(value: Double): String {
    val rounded = (value * 10).roundToInt() / 10.0
    return if (rounded == rounded.toInt().toDouble()) {
        rounded.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", rounded)
    }
}
