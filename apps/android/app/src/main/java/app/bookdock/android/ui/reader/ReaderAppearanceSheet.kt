package app.bookdock.android.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.FormatLineSpacing
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewStream
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.PageTurnStyle
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ReaderCssMode
import app.bookdock.android.model.ReaderOverrideGroup
import app.bookdock.android.model.ReaderThemeOption
import app.bookdock.android.model.ReaderThemePalette
import app.bookdock.android.model.ReaderThemeSelectionIndex
import app.bookdock.android.model.ReaderThemeSource
import app.bookdock.android.model.ReaderTrial
import app.bookdock.android.model.ResolvedReaderThemeState
import app.bookdock.android.model.ThemeGallerySlot
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.ui.components.BookdockCloseButton
import app.bookdock.android.ui.components.BookdockContextMenuRequest
import app.bookdock.android.ui.components.BookdockDetentSheet
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockIconButton
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockLocalContextMenuHost
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShadowPreset
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwipeAction
import app.bookdock.android.ui.components.BookdockSwipeActionRow
import app.bookdock.android.ui.components.ContextMenuAnchorBounds
import app.bookdock.android.ui.components.LocalBookdockContextMenu
import app.bookdock.android.ui.components.bookdockShadow
import app.bookdock.android.ui.components.contextMenuAnchor
import app.bookdock.android.ui.theme.BookdockTheme
import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONObject

private val AppearanceCardShape = BookdockShapeTokens.card

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderAppearanceSheet(
    config: ReaderAppearanceConfig,
    isFixedLayout: Boolean,
    isReflowableEpub: Boolean = !isFixedLayout,
    brightness: Float,
    onBrightnessChange: (Float) -> Unit,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onDismiss: () -> Unit,
    themeSource: ReaderThemeSource? = null,
    themeState: ResolvedReaderThemeState? = null,
    onSelectTheme: ((String) -> Unit)? = null,
    onSelectPalette: ((String) -> Unit)? = null,
    onSetCss: ((ReaderCssMode, String?) -> Unit)? = null,
    onToggleHighlight: ((String) -> Unit)? = null,
    onStartTrial: ((ReaderTrial) -> Unit)? = null,
    onSelectPreset: (String?) -> Unit = {},
    onCreatePreset: ((String) -> Unit)? = null,
    onDeletePreset: (String) -> Unit = {},
    onSetBookOverride: (ReaderOverrideGroup?, Boolean) -> Unit = { _, _ -> },
    fontController: ReaderFontController? = null,
    themeController: ReaderThemeController? = null,
    unavailableFontIds: Set<String> = emptySet(),
    onRetryFont: (() -> Unit)? = null,
    automaticTimerEnabled: Boolean = true,
    onAutomaticTimerChange: (Boolean) -> Unit = {},
    chromePrefs: app.bookdock.android.model.ReaderChromePreferences = app.bookdock.android.model.ReaderChromePreferences(),
    selectionPrefs: app.bookdock.android.model.ReaderSelectionToolbarPreferences = app.bookdock.android.model.ReaderSelectionToolbarPreferences(),
    onChromePrefsChange: (app.bookdock.android.model.ReaderChromePreferences) -> Unit = {},
    onSelectionPrefsChange: (app.bookdock.android.model.ReaderSelectionToolbarPreferences) -> Unit = {},
    singleHandMode: Boolean = false,
    onSingleHandModeChange: (Boolean) -> Unit = {},
    portraitLock: Boolean = false,
    onPortraitLockChange: (Boolean) -> Unit = {},
    replacementsContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    replacementCount: Int = 0,
    // Dynamic side-gutter cap reported by the reader shell; null keeps the static 120 ceiling.
    gutterPaddingLimit: Double? = null,
) {
    // Use BookdockDetentSheet so switching between main panel, presets, and subpages
    // preserves stable medium <-> large detents matching iOS `.presentationDetents([.medium, .large])`.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    BookdockDetentSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BookdockTheme.colors.groupedCanvas,
        showDragHandle = true,
        maxHeightFraction = 0.90f,
    ) {
        BookdockLocalContextMenuHost {
            ReaderAppearanceContent(
                config = config,
                isFixedLayout = isFixedLayout,
                isReflowableEpub = isReflowableEpub,
                brightness = brightness,
                onBrightnessChange = onBrightnessChange,
                onUpdateConfig = onUpdateConfig,
                onDismiss = onDismiss,
                themeSource = themeSource,
                themeState = themeState,
                onSelectTheme = onSelectTheme,
                onSelectPalette = onSelectPalette,
                onSetCss = onSetCss,
                onToggleHighlight = onToggleHighlight,
                onStartTrial = onStartTrial,
                onSelectPreset = onSelectPreset,
                onCreatePreset = onCreatePreset,
                onDeletePreset = onDeletePreset,
                onSetBookOverride = onSetBookOverride,
                fontController = fontController,
                themeController = themeController,
                unavailableFontIds = unavailableFontIds,
                onRetryFont = onRetryFont,
                automaticTimerEnabled = automaticTimerEnabled,
                onAutomaticTimerChange = onAutomaticTimerChange,
                chromePrefs = chromePrefs,
                selectionPrefs = selectionPrefs,
                onChromePrefsChange = onChromePrefsChange,
                onSelectionPrefsChange = onSelectionPrefsChange,
                singleHandMode = singleHandMode,
                onSingleHandModeChange = onSingleHandModeChange,
                portraitLock = portraitLock,
                onPortraitLockChange = onPortraitLockChange,
                replacementsContent = replacementsContent,
                replacementCount = replacementCount,
                gutterPaddingLimit = gutterPaddingLimit,
            )
        }
    }
}

@Composable
internal fun ReaderAppearanceContent(
    config: ReaderAppearanceConfig,
    isFixedLayout: Boolean,
    isReflowableEpub: Boolean = !isFixedLayout,
    brightness: Float,
    onBrightnessChange: (Float) -> Unit,
    onUpdateConfig: ((ReaderAppearanceConfig) -> ReaderAppearanceConfig) -> Unit,
    onDismiss: () -> Unit,
    themeSource: ReaderThemeSource? = null,
    themeState: ResolvedReaderThemeState? = null,
    onSelectTheme: ((String) -> Unit)? = null,
    onSelectPalette: ((String) -> Unit)? = null,
    onSetCss: ((ReaderCssMode, String?) -> Unit)? = null,
    onToggleHighlight: ((String) -> Unit)? = null,
    onStartTrial: ((ReaderTrial) -> Unit)? = null,
    onSelectPreset: (String?) -> Unit = {},
    onCreatePreset: ((String) -> Unit)? = null,
    onDeletePreset: (String) -> Unit = {},
    onSetBookOverride: (ReaderOverrideGroup?, Boolean) -> Unit = { _, _ -> },
    fontController: ReaderFontController? = null,
    themeController: ReaderThemeController? = null,
    unavailableFontIds: Set<String> = emptySet(),
    onRetryFont: (() -> Unit)? = null,
    automaticTimerEnabled: Boolean = true,
    onAutomaticTimerChange: (Boolean) -> Unit = {},
    chromePrefs: app.bookdock.android.model.ReaderChromePreferences = app.bookdock.android.model.ReaderChromePreferences(),
    selectionPrefs: app.bookdock.android.model.ReaderSelectionToolbarPreferences = app.bookdock.android.model.ReaderSelectionToolbarPreferences(),
    onChromePrefsChange: (app.bookdock.android.model.ReaderChromePreferences) -> Unit = {},
    onSelectionPrefsChange: (app.bookdock.android.model.ReaderSelectionToolbarPreferences) -> Unit = {},
    singleHandMode: Boolean = false,
    onSingleHandModeChange: (Boolean) -> Unit = {},
    portraitLock: Boolean = false,
    onPortraitLockChange: (Boolean) -> Unit = {},
    replacementsContent: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    replacementCount: Int = 0,
    gutterPaddingLimit: Double? = null,
) {
    val colors = BookdockTheme.colors
    val systemDark = isSystemInDarkTheme()
    val effectiveThemeState = themeState ?: ResolvedReaderThemeState.fallback(config, systemDark)
    val modeLabel = stringResource(config.themeMode.labelRes)
    val brightnessLabel = stringResource(R.string.reader_brightness)
    val presets = remember(themeSource?.deviceConfig, themeSource?.readingConfig) { themeSource?.presets.orEmpty() }
    val enabledOverrideGroups = remember(themeSource?.bookSettings) {
        val book = themeSource?.bookSettings?.let { runCatching { JSONObject(it) }.getOrNull() }
        ReaderOverrideGroup.entries.filter { book?.optJSONObject(it.key) != null }.toSet()
    }
    var activeSubpage by remember { mutableStateOf<AppearanceSubpage?>(null) }
    var pendingThemeAction by remember { mutableStateOf<PendingThemeAction?>(null) }
    var presetName by remember { mutableStateOf<String?>(null) }
    BackHandler(activeSubpage != null) {
        activeSubpage = if (activeSubpage == AppearanceSubpage.CHAPTER_TITLE) AppearanceSubpage.LAYOUT else null
    }
    when (activeSubpage) {
        AppearanceSubpage.PRESETS -> {
            ReaderPresetManager(
                presets = presets,
                presetDetails = themeSource?.presetDetails.orEmpty(),
                activeId = themeSource?.activePresetId,
                onSelect = onSelectPreset,
                onDelete = onDeletePreset,
                onBack = { activeSubpage = null },
            )
            return
        }
        AppearanceSubpage.FONT -> {
            ReaderFontSubpage(
                config = config,
                isReflowableEpub = isReflowableEpub,
                isBookOverride = ReaderOverrideGroup.FONT in enabledOverrideGroups,
                themeSource = themeSource,
                onUpdateConfig = onUpdateConfig,
                onToggleBookOverride = { onSetBookOverride(ReaderOverrideGroup.FONT, it) },
                onBack = { activeSubpage = null },
                controller = fontController,
                unavailableFontIds = unavailableFontIds,
                onRetryFont = onRetryFont,
            )
            return
        }
        AppearanceSubpage.LAYOUT -> {
            ReaderLayoutSubpage(
                config = config,
                isReflowableEpub = isReflowableEpub,
                isBookOverride = ReaderOverrideGroup.LAYOUT in enabledOverrideGroups,
                hasThemeSource = themeSource != null,
                onUpdateConfig = onUpdateConfig,
                onToggleBookOverride = { onSetBookOverride(ReaderOverrideGroup.LAYOUT, it) },
                onOpenChapterTitle = { activeSubpage = AppearanceSubpage.CHAPTER_TITLE },
                onBack = { activeSubpage = null },
                gutterPaddingLimit = gutterPaddingLimit,
            )
            return
        }
        AppearanceSubpage.CHAPTER_TITLE -> {
            ReaderChapterTitleSubpage(
                config = config,
                onUpdateConfig = onUpdateConfig,
                onBack = { activeSubpage = AppearanceSubpage.LAYOUT },
            )
            return
        }
        AppearanceSubpage.DISPLAY -> {
            ReaderDisplaySubpage(
                config = config,
                isReflowableEpub = isReflowableEpub,
                isBookOverride = ReaderOverrideGroup.DISPLAY in enabledOverrideGroups,
                hasThemeSource = themeSource != null,
                onUpdateConfig = onUpdateConfig,
                onToggleBookOverride = { onSetBookOverride(ReaderOverrideGroup.DISPLAY, it) },
                onBack = { activeSubpage = null },
            )
            return
        }
        AppearanceSubpage.TOOLBAR -> {
            ReaderToolbarSettingsSubpage(
                chromePrefs = chromePrefs,
                selectionPrefs = selectionPrefs,
                onChromePrefsChange = onChromePrefsChange,
                onSelectionPrefsChange = onSelectionPrefsChange,
                onBack = { activeSubpage = null },
            )
            return
        }
        AppearanceSubpage.REPLACEMENTS -> {
            replacementsContent?.invoke { activeSubpage = null }
            return
        }
        AppearanceSubpage.MORE_SETTINGS -> {
            ReaderMoreSettingsSubpage(
                automaticTimerEnabled = automaticTimerEnabled,
                onAutomaticTimerChange = onAutomaticTimerChange,
                singleHandMode = singleHandMode,
                onSingleHandModeChange = onSingleHandModeChange,
                portraitLock = portraitLock,
                onPortraitLockChange = onPortraitLockChange,
                onBack = { activeSubpage = null },
            )
            return
        }
        AppearanceSubpage.THEME -> {
            ReaderThemeSubpage(
                themeState = effectiveThemeState,
                isBookOverride = ReaderOverrideGroup.THEME in enabledOverrideGroups,
                hasThemeSource = themeSource != null,
                controller = themeController,
                pendingAction = pendingThemeAction,
                onConsumePendingAction = { pendingThemeAction = null },
                onSelectTheme = { themeId ->
                    if (onSelectTheme != null) {
                        onSelectTheme(themeId)
                    } else {
                        onUpdateConfig { current ->
                            if (effectiveThemeState.slot == "dark") current.copy(darkThemeId = themeId)
                            else current.copy(lightThemeId = themeId)
                        }
                    }
                },
                onSelectPalette = { paletteId ->
                    if (onSelectPalette != null) {
                        onSelectPalette(paletteId)
                    } else if (onSelectTheme != null) {
                        onSelectTheme(paletteId)
                    }
                },
                onSetCss = { mode, id -> onSetCss?.invoke(mode, id) },
                onToggleHighlight = { id -> onToggleHighlight?.invoke(id) },
                onToggleBookOverride = { onSetBookOverride(ReaderOverrideGroup.THEME, it) },
                onStartTrial = onStartTrial,
                onBack = { activeSubpage = null },
            )
            return
        }
        null -> Unit
    }

    presetName?.let { name ->
        BookdockDialog(
            onDismissRequest = { presetName = null },
            title = stringResource(R.string.reader_create_preset),
            body = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { presetName = it },
                    placeholder = { Text(stringResource(R.string.reader_preset_name)) },
                    singleLine = true,
                    shape = BookdockShapeTokens.control,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.reader_save_preset),
                emphasized = true,
                enabled = name.isNotBlank(),
                onClick = {
                    onCreatePreset?.invoke(name)
                    presetName = null
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { presetName = null },
            )
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Compact sheet header mirroring iOS ReaderAppearanceSheet navigation bar.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = stringResource(R.string.reader_typography_and_theme),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 92.dp),
            )
            if (themeSource != null) {
                ReaderPresetsMenu(
                    presets = presets,
                    activeId = themeSource.activePresetId,
                    onSelect = onSelectPreset,
                    onCreate = onCreatePreset?.let { { presetName = "" } },
                    onManage = { activeSubpage = AppearanceSubpage.PRESETS },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .widthIn(max = 104.dp),
                )
            }
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val themeModeDesc = stringResource(R.string.theme_mode_label)
                AppearanceMenu(
                    options = ThemeMode.entries,
                    selected = config.themeMode,
                    labelRes = { it.labelRes },
                    leadingIcon = { mode ->
                        Icon(
                            painter = painterResource(mode.iconRes),
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onSelect = { mode -> onUpdateConfig { it.copy(themeMode = mode) } },
                ) { openMenu ->
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = openMenu)
                            .semantics {
                                contentDescription = themeModeDesc
                                stateDescription = modeLabel
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(config.themeMode.iconRes),
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                BookdockCloseButton(
                    contentDescription = stringResource(R.string.action_close),
                    onClick = onDismiss,
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 22.dp),
        ) {
            val stackControls = maxWidth < 328.dp || LocalDensity.current.fontScale > 1.2f

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isFixedLayout) {
                    Text(
                        text = stringResource(R.string.reader_fixed_layout_note),
                        fontSize = 13.5.sp,
                        color = colors.inkSecondary,
                    )
                } else {
                    AppearancePair(
                        stacked = stackControls,
                        firstWeight = 1.55f,
                        first = { modifier ->
                            FontSizeStepper(
                                label = stringResource(R.string.reader_font_size),
                                valueText = config.fontSize.toString(),
                                canDecrease = config.fontSize > 12,
                                canIncrease = config.fontSize < 44,
                                onDecrease = { onUpdateConfig { it.copy(fontSize = (it.fontSize - 1).coerceAtLeast(12)) } },
                                onIncrease = { onUpdateConfig { it.copy(fontSize = (it.fontSize + 1).coerceAtMost(44)) } },
                                modifier = modifier,
                            )
                        },
                        second = { modifier ->
                            AppearanceControlCard(modifier) {
                                AppearanceMenu(
                                    options = PageTurnStyle.entries,
                                    selected = config.pageTurnStyle,
                                    labelRes = { it.labelRes },
                                    leadingIcon = { style ->
                                        Icon(
                                            imageVector = style.icon,
                                            contentDescription = null,
                                            tint = colors.ink,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onSelect = { style ->
                                        onUpdateConfig {
                                            val animation = if (style.isScrolled) {
                                                if (it.pageTurnStyle.isScrolled) it.pageAnimationWhenPaged else it.pageTurnStyle.isAnimated
                                            } else {
                                                style.isAnimated
                                            }
                                            it.copy(pageTurnStyle = style, pageAnimationWhenPaged = animation)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { openMenu ->
                                    val label = stringResource(R.string.reader_mode)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(42.dp)
                                            .clickable(role = Role.Button, onClick = openMenu)
                                            .semantics { contentDescription = label }
                                            .padding(horizontal = 10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = config.pageTurnStyle.icon,
                                            contentDescription = null,
                                            tint = colors.inkSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = stringResource(config.pageTurnStyle.labelRes),
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.ink,
                                            maxLines = 1,
                                        )
                                        BookdockPickerChevron()
                                    }
                                }
                            }
                        },
                    )

                    val scrollMode = config.pageTurnStyle.isScrolled
                    val horizontalPadding = if (scrollMode) config.scrollHorizontalPadding else config.horizontalPadding
                    // The shell clamps side gutters to the reported limit; mirror it so the stepper
                    // never promises a margin the paginated layout cannot honor.
                    val marginCap = (gutterPaddingLimit ?: 120.0).coerceIn(0.0, 120.0).toInt()
                    val displayedPadding = horizontalPadding.coerceAtMost(marginCap)
                    AppearancePair(
                        stacked = stackControls,
                        first = { modifier ->
                            CompactStepper(
                                label = stringResource(R.string.reader_line_height),
                                leadingIcon = Icons.Outlined.FormatLineSpacing,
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
                                modifier = modifier,
                            )
                        },
                        second = { modifier ->
                            CompactStepper(
                                label = stringResource(R.string.reader_horizontal_padding),
                                leadingIcon = Icons.Outlined.SwapHoriz,
                                valueText = displayedPadding.toString(),
                                canDecrease = displayedPadding > 0,
                                canIncrease = displayedPadding < marginCap,
                                onDecrease = {
                                    onUpdateConfig {
                                        val next = (displayedPadding - 4).coerceAtLeast(0)
                                        if (scrollMode) it.copy(scrollHorizontalPadding = next) else it.copy(horizontalPadding = next)
                                    }
                                },
                                onIncrease = {
                                    onUpdateConfig {
                                        val next = (displayedPadding + 4).coerceAtMost(marginCap)
                                        if (scrollMode) it.copy(scrollHorizontalPadding = next) else it.copy(horizontalPadding = next)
                                    }
                                },
                                modifier = modifier,
                            )
                        },
                    )
                }

                BrightnessControl(
                    brightness = brightness,
                    label = brightnessLabel,
                    onBrightnessChange = onBrightnessChange,
                )

                ThemeGallery(
                    themeState = effectiveThemeState,
                    columns = if (stackControls) 2 else 4,
                    controller = themeController,
                    onSelectTheme = { themeId ->
                        if (onSelectTheme != null) {
                            onSelectTheme(themeId)
                        } else {
                            onUpdateConfig { current ->
                                if (effectiveThemeState.slot == "dark") {
                                    current.copy(darkThemeId = themeId)
                                } else {
                                    current.copy(lightThemeId = themeId)
                                }
                            }
                        }
                    },
                    onThemeAction = { option, label, op ->
                        pendingThemeAction = PendingThemeAction("themes", option.id, label, op)
                        activeSubpage = AppearanceSubpage.THEME
                    },
                )

                if (!isFixedLayout) {
                    AppearanceDetailGrid(
                        config = config,
                        themeState = effectiveThemeState,
                        themeSource = themeSource,
                        fontController = fontController,
                        onOpenSubpage = { activeSubpage = it },
                    )
                }

                if (themeSource != null) {
                    ReaderBookOverridesCard(
                        themeSource = themeSource,
                        onSetOverride = onSetBookOverride,
                    )
                }

                if (replacementsContent != null) {
                    AppearanceActionRow(
                        icon = Icons.Outlined.FindReplace,
                        iconTint = colors.ink,
                        title = stringResource(R.string.replacements_title),
                        value = if (replacementCount > 0) {
                            stringResource(R.string.replacement_effective_count_fmt, replacementCount)
                        } else {
                            stringResource(R.string.action_manage)
                        },
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(14.dp),
                            )
                        },
                        onClick = { activeSubpage = AppearanceSubpage.REPLACEMENTS },
                    )
                }

                // Matches iOS toolbarEntryCard placement right above moreSettingsEntryCard.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(BookdockShapeTokens.card)
                        .background(colors.surface)
                        .clickable(role = Role.Button) { activeSubpage = AppearanceSubpage.TOOLBAR }
                        .padding(horizontal = 14.dp)
                        .heightIn(min = 46.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_toolbar_settings_title),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }

                // Matches iOS moreSettingsEntryCard placement at the bottom of the appearance sheet.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(BookdockShapeTokens.card)
                        .background(colors.surface)
                        .clickable(role = Role.Button) { activeSubpage = AppearanceSubpage.MORE_SETTINGS }
                        .padding(horizontal = 14.dp)
                        .heightIn(min = 46.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Settings,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_more_settings_title),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearancePair(
    stacked: Boolean,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    firstWeight: Float = 1f,
) {
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.weight(firstWeight))
            second(Modifier.weight(1f))
        }
    }
}

@Composable
private fun AppearanceControlCard(
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val colors = BookdockTheme.colors
    Surface(
        modifier = modifier.heightIn(min = 42.dp),
        shape = AppearanceCardShape,
        color = colors.surface,
        contentColor = colors.ink,
        border = BorderStroke(0.5.dp, colors.cardBorder),
        content = content,
    )
}

/**
 * Font-size capsule mirroring iOS `fontSizeCapsule`:
 * `A− | 18 | A+` with two 18dp hairline dividers and understated secondary numeric value.
 */
@Composable
private fun FontSizeStepper(
    label: String,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier,
) {
    val colors = BookdockTheme.colors
    val decreaseLabel = stringResource(R.string.reader_decrease_setting_fmt, label)
    val increaseLabel = stringResource(R.string.reader_increase_setting_fmt, label)

    AppearanceControlCard(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(enabled = canDecrease, role = Role.Button, onClick = onDecrease)
                    .alpha(if (canDecrease) 1f else 0.35f)
                    .semantics { contentDescription = decreaseLabel },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "A−",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
            VerticalDivider(
                modifier = Modifier.height(18.dp),
                thickness = 0.75.dp,
                color = colors.hairline,
            )
            Box(
                modifier = Modifier.width(38.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = valueText,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                )
            }
            VerticalDivider(
                modifier = Modifier.height(18.dp),
                thickness = 0.75.dp,
                color = colors.hairline,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(enabled = canIncrease, role = Role.Button, onClick = onIncrease)
                    .alpha(if (canIncrease) 1f else 0.35f)
                    .semantics { contentDescription = increaseLabel },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "A+",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                    modifier = Modifier.clearAndSetSemantics {},
                )
            }
        }
    }
}

/**
 * Compact stepper capsule mirroring iOS `compactStepperCapsule` for line height & horizontal margins.
 */
@Composable
private fun CompactStepper(
    label: String,
    leadingIcon: ImageVector,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier,
) {
    val colors = BookdockTheme.colors
    val decreaseLabel = stringResource(R.string.reader_decrease_setting_fmt, label)
    val increaseLabel = stringResource(R.string.reader_increase_setting_fmt, label)

    AppearanceControlCard(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .padding(start = 6.dp)
                    .width(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
            VerticalDivider(
                modifier = Modifier.height(16.dp),
                thickness = 0.5.dp,
                color = colors.hairline,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(enabled = canDecrease, role = Role.Button, onClick = onDecrease)
                    .alpha(if (canDecrease) 1f else 0.35f)
                    .semantics { contentDescription = decreaseLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Remove,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = valueText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 28.dp),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(enabled = canIncrease, role = Role.Button, onClick = onIncrease)
                    .alpha(if (canIncrease) 1f else 0.35f)
                    .semantics { contentDescription = increaseLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrightnessControl(
    brightness: Float,
    label: String,
    onBrightnessChange: (Float) -> Unit,
) {
    val colors = BookdockTheme.colors
    val level = brightness.coerceIn(0.05f, 1.0f)
    val trackFraction = (level - 0.05f) / 0.95f

    AppearanceControlCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_lucide_sun_dim),
                contentDescription = null,
                tint = colors.inkSecondary,
                modifier = Modifier.size(16.dp),
            )
            Slider(
                value = level,
                onValueChange = onBrightnessChange,
                valueRange = 0.05f..1.0f,
                modifier = Modifier
                    .weight(1f)
                    .semantics { contentDescription = label },
                thumb = {
                    Box(
                        Modifier
                            .size(18.dp)
                            .bookdockShadow(CircleShape, BookdockShadowPreset.Subtle)
                            .background(Color(0xFFFFFFFF), CircleShape)
                            .border(0.5.dp, Color.Black.copy(alpha = 0.14f), CircleShape),
                    )
                },
                track = {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(colors.hairline),
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .fillMaxWidth(trackFraction)
                                .fillMaxHeight()
                                .background(colors.ink, CircleShape),
                        )
                    }
                },
            )
            Icon(
                painter = painterResource(R.drawable.ic_lucide_sun),
                contentDescription = null,
                tint = colors.ink,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun <T> AppearanceMenu(
    options: List<T>,
    selected: T,
    labelRes: (T) -> Int,
    leadingIcon: @Composable (T) -> Unit,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    trigger: @Composable (openMenu: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        trigger { expanded = true }
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            BookdockPopupMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    BookdockMenuItem(
                        text = stringResource(labelRes(option)),
                        leadingIcon = { leadingIcon(option) },
                        selected = option == selected,
                        onClick = {
                            expanded = false
                            onSelect(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeGallery(
    themeState: ResolvedReaderThemeState,
    columns: Int,
    controller: ReaderThemeController? = null,
    onSelectTheme: (String) -> Unit,
    onThemeAction: ((ReaderThemeOption, String, ThemeMenuOperation) -> Unit)? = null,
) {
    val pendingThemeOrders by (controller?.orderSync?.pendingOrders?.collectAsState()
        ?: remember { mutableStateOf(emptyMap<String, List<String>>()) })
    val slots = remember(
        themeState,
        controller?.orderScope,
        controller?.accountThemesRaw,
        pendingThemeOrders,
    ) {
        val sortedThemes = if (controller != null) {
            val local = controller.prefs.loadThemeOrder(controller.orderScope, "themes")
            if (local.isEmpty()) {
                themeState.themes
            } else {
                val pending = pendingThemeOrders[app.bookdock.android.data.ReadingOrderSync.key(controller.orderScope, "themes")]
                val synced = pending ?: run {
                    val lib = runCatching {
                        app.bookdock.android.model.ReaderThemeLibraryHelper.themeLibraryObject(controller.accountThemesRaw)
                    }.getOrNull()
                    val arr = lib?.optJSONArray("themes")
                    if (arr != null) {
                        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
                    } else {
                        emptyList()
                    }
                }
                val orderedIds = app.bookdock.android.model.ReaderFontOrdering.orderedFontIds(
                    themeState.themes.map { it.id },
                    local,
                    synced,
                )
                val byId = themeState.themes.associateBy { it.id }
                orderedIds.mapNotNull { byId[it] }
            }
        } else {
            themeState.themes
        }
        themeState.copy(themes = sortedThemes).resolveGallerySlots()
    }
    val resources = remember(
        controller?.deviceThemesRaw,
        controller?.accountThemesRaw,
        controller?.ownedInstanceThemes,
        controller?.canManageAccountThemes,
    ) {
        ReaderThemeSelectionIndex(
            device = controller?.deviceThemesRaw,
            account = if (controller?.canManageAccountThemes == true) controller.accountThemesRaw else null,
            ownedInstance = controller?.ownedInstanceThemes,
        )
    }
    val haptics = LocalHapticFeedback.current
    val contextMenu = LocalBookdockContextMenu.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        slots.chunked(columns).forEach { rowSlots ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowSlots.forEach { slot ->
                    when (slot) {
                        is ThemeGallerySlot.Theme -> {
                            val option = slot.option
                            val selected = themeState.selectedThemeId == option.id
                            val builtInLabel = ReaderThemePalette.fromId(option.id)?.labelRes
                            val label = if (builtInLabel != null) stringResource(builtInLabel) else option.name
                            var menuOpen by remember { mutableStateOf(false) }
                            val anchorKey = "gallery-theme:${option.id}"
                            val tileBounds = remember(option.id) { ContextMenuAnchorBounds() }
                            val isLifted = contextMenu?.activeRequest?.anchorKey == anchorKey
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .alpha(if (isLifted) 0f else 1f)
                                    .contextMenuAnchor(tileBounds),
                            ) {
                                ThemeGalleryTile(
                                    option = option,
                                    label = label,
                                    selected = selected,
                                    loadImage = controller?.loadImageBytes,
                                    onClick = { onSelectTheme(option.id) },
                                    onLongClick = if (controller != null && onThemeAction != null) ({
                                        if (contextMenu != null && !tileBounds.rect.isEmpty) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            contextMenu.show(
                                                BookdockContextMenuRequest(
                                                    anchorKey = anchorKey,
                                                    anchorBounds = tileBounds.rect,
                                                    previewScale = 1.06f,
                                                    previewShadowShape = AppearanceCardShape,
                                                    preview = {
                                                        ThemeGalleryTile(
                                                            option = option,
                                                            label = label,
                                                            selected = selected,
                                                            loadImage = controller.loadImageBytes,
                                                            onClick = null,
                                                            modifier = Modifier.fillMaxWidth(),
                                                        )
                                                    },
                                                    menuContent = { _, runAfterDismiss ->
                                                        ThemeResourceMenuItems(
                                                            kind = "themes",
                                                            id = option.id,
                                                            resources = resources,
                                                            onOperation = { op -> runAfterDismiss { onThemeAction(option, label, op) } },
                                                        )
                                                    },
                                                ),
                                            )
                                        } else {
                                            menuOpen = true
                                        }
                                    }) else null,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (controller != null && onThemeAction != null) {
                                    ThemeResourcePopupMenu(
                                        expanded = menuOpen,
                                        kind = "themes",
                                        id = option.id,
                                        resources = resources,
                                        onDismiss = { menuOpen = false },
                                        onOperation = { op -> onThemeAction(option, label, op) },
                                    )
                                }
                            }
                        }
                        is ThemeGallerySlot.Custom -> {
                            ThemeGalleryTile(
                                option = slot.palette,
                                label = stringResource(R.string.reader_theme_custom),
                                selected = true,
                                loadImage = controller?.loadImageBytes,
                                onClick = null,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ThemeGalleryTile(
    option: ReaderThemeOption,
    label: String,
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    loadImage: (suspend (String) -> ByteArray?)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = BookdockTheme.colors
    val background = remember(option.backgroundHex) {
        runCatching { Color(android.graphics.Color.parseColor(option.backgroundHex)) }.getOrElse { Color(0xFFF4F4F4) }
    }
    val foreground = remember(option.foregroundHex) {
        runCatching { Color(android.graphics.Color.parseColor(option.foregroundHex)) }.getOrElse { Color(0xFF1C1917) }
    }
    val accent = remember(option.accentHex) {
        runCatching { Color(android.graphics.Color.parseColor(option.accentHex)) }.getOrElse { foreground }
    }

    Surface(
        modifier = modifier
            .heightIn(min = 78.dp)
            .clip(AppearanceCardShape)
            .then(
                if (onClick != null) {
                    if (onLongClick != null) {
                        Modifier.combinedClickable(
                            role = Role.RadioButton,
                            onClick = onClick,
                            onLongClick = onLongClick,
                        )
                    } else {
                        Modifier.selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = onClick,
                        )
                    }
                } else {
                    Modifier.semantics { this.selected = selected }
                }
            ),
        shape = AppearanceCardShape,
        color = background,
        contentColor = foreground,
        border = BorderStroke(
            width = if (selected) 2.dp else 0.75.dp,
            color = if (selected) colors.ink else colors.ink.copy(alpha = 0.12f),
        ),
    ) {
        Box(modifier = Modifier.heightIn(min = 78.dp)) {
            if (option.wallpaperId != null && loadImage != null) {
                ReaderWallpaperImage(
                    id = option.wallpaperId,
                    loadImage = loadImage,
                    maxPixelSize = 320,
                    opacity = option.wallpaperOpacity.toFloat(),
                    blurRadiusDp = option.wallpaperBlur.toFloat(),
                    modifier = Modifier.matchParentSize(),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.Center)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
            ) {
                Text(
                    text = "Aa",
                    style = TextStyle(
                        fontSize = 18.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = foreground,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(2.dp)
                            .background(foreground.copy(alpha = 0.22f), CircleShape),
                    )
                    Box(
                        modifier = Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .background(accent.copy(alpha = 0.55f), CircleShape),
                    )
                }
                Text(
                    text = label,
                    style = TextStyle(
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = foreground.copy(alpha = if (selected) 0.95f else 0.72f),
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(colors.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaderPresetsMenu(
    presets: Map<String, String>,
    activeId: String?,
    onSelect: (String?) -> Unit,
    onCreate: (() -> Unit)?,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = BookdockTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val enabled = presets.isNotEmpty() || onCreate != null
    Box(modifier) {
        Row(
            modifier = Modifier
                .clip(BookdockShapeTokens.control)
                .clickable(enabled = enabled, role = Role.Button) { expanded = true }
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = presets[activeId] ?: stringResource(R.string.reader_presets),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.ink else colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = if (enabled) colors.inkSecondary else colors.inkTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
        BookdockPopupMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for ((id, name) in presets) {
                val active = activeId == id
                BookdockMenuItem(
                    text = name,
                    selected = active,
                    onClick = {
                        expanded = false
                        onSelect(if (active) null else id)
                    },
                )
            }
            if (presets.isNotEmpty()) BookdockMenuDivider()
            if (onCreate != null) {
                BookdockMenuItem(
                    text = stringResource(R.string.reader_create_preset),
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        expanded = false
                        onCreate()
                    },
                )
            }
            if (presets.isNotEmpty()) {
                BookdockMenuItem(
                    text = stringResource(R.string.reader_manage_presets),
                    leadingIcon = {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        expanded = false
                        onManage()
                    },
                )
            }
        }
    }
}

@Composable
private fun ReaderPresetManager(
    presets: Map<String, String>,
    presetDetails: Map<String, Pair<Int, Double>>,
    activeId: String?,
    onSelect: (String?) -> Unit,
    onDelete: (String) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val accentTint = if (colors.isDark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    val lineHeightLabel = stringResource(R.string.reader_line_height)
    var deleting by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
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
                text = stringResource(R.string.reader_manage_presets),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (presets.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = stringResource(R.string.reader_no_presets),
                        fontSize = 14.sp,
                        color = colors.inkSecondary,
                    )
                }
            } else {
                BookdockGroupedCard(shape = AppearanceCardShape) {
                    val entries = presets.entries.toList()
                    entries.forEachIndexed { index, (id, name) ->
                        val active = activeId == id
                        val detail = presetDetails[id]
                        BookdockSwipeActionRow(
                            trailingAction = BookdockSwipeAction(
                                label = stringResource(R.string.action_delete),
                                background = colors.destructive,
                                onClick = { deleting = id },
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .background(colors.surface)
                                    .selectable(
                                        selected = active,
                                        onClick = { onSelect(if (active) null else id) },
                                    )
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = name,
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                    )
                                    if (detail != null) {
                                        Text(
                                            text = "${detail.first}pt · $lineHeightLabel ${String.format(Locale.US, "%.1f", detail.second)}",
                                            fontSize = 12.sp,
                                            color = colors.inkSecondary,
                                        )
                                    }
                                }
                                if (active) {
                                    Icon(
                                        Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = accentTint,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        if (index < entries.lastIndex) {
                            BookdockInsetDivider(startIndent = 16.dp)
                        }
                    }
                }
            }
        }
    }
    deleting?.let { id ->
        BookdockDialog(
            onDismissRequest = { deleting = null },
            title = stringResource(R.string.reader_delete_preset, presets[id].orEmpty()),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.action_delete),
                destructive = true,
                onClick = {
                    deleting = null
                    onDelete(id)
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.action_cancel),
                onClick = { deleting = null },
            )
        }
    }
}

@Composable
private fun AppearanceActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    value: String,
    trailing: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(BookdockShapeTokens.card)
            .background(colors.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp)
            .heightIn(min = 46.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = 13.5.sp,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 142.dp),
        )
        trailing()
    }
}

@Composable
private fun ReaderBookOverridesCard(
    themeSource: ReaderThemeSource,
    onSetOverride: (ReaderOverrideGroup?, Boolean) -> Unit,
) {
    val colors = BookdockTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val book = remember(themeSource.bookSettings) {
        themeSource.bookSettings?.let { runCatching { JSONObject(it) }.getOrNull() }
    }
    val enabled = ReaderOverrideGroup.entries.filter { book?.optJSONObject(it.key) != null }
    val hasOverrides = enabled.isNotEmpty()
    val separator = stringResource(R.string.reader_override_separator)
    val summary = if (!hasOverrides) stringResource(R.string.reader_override_none)
    else enabled.map { stringResource(it.label) }.joinToString(separator)
    val accentTint = if (colors.isDark) Color(0xFF0A84FF) else Color(0xFF007AFF)

    Box(Modifier.fillMaxWidth()) {
        AppearanceActionRow(
            icon = if (hasOverrides) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            iconTint = if (hasOverrides) accentTint else colors.ink,
            title = stringResource(R.string.reader_book_overrides),
            value = summary,
            trailing = { BookdockPickerChevron() },
            onClick = { expanded = true },
        )
        Box(Modifier.align(Alignment.BottomEnd)) {
            BookdockPopupMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (group in ReaderOverrideGroup.entries) {
                    val active = group in enabled
                    BookdockMenuItem(
                        text = stringResource(group.label),
                        selected = active,
                        onClick = { onSetOverride(group, !active) },
                    )
                }
                if (enabled.isNotEmpty()) {
                    BookdockMenuDivider()
                    BookdockMenuItem(
                        text = stringResource(R.string.reader_reset_book_overrides),
                        destructive = true,
                        onClick = {
                            expanded = false
                            onSetOverride(null, false)
                        },
                    )
                }
            }
        }
    }
}

private val ReaderOverrideGroup.label: Int
    get() = when (this) {
        ReaderOverrideGroup.FONT -> R.string.reader_override_font
        ReaderOverrideGroup.LAYOUT -> R.string.reader_override_layout
        ReaderOverrideGroup.DISPLAY -> R.string.reader_override_display
        ReaderOverrideGroup.THEME -> R.string.reader_override_theme
    }

private val ThemeMode.labelRes: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.theme_mode_system
        ThemeMode.LIGHT -> R.string.theme_mode_light
        ThemeMode.DARK -> R.string.theme_mode_dark
    }

internal val PageTurnStyle.labelRes: Int
    get() = when (this) {
        PageTurnStyle.SLIDE -> R.string.reader_mode_slide
        PageTurnStyle.CURL -> R.string.reader_mode_curl
        PageTurnStyle.FAST -> R.string.reader_mode_fast
        PageTurnStyle.SCROLL -> R.string.reader_mode_scroll
    }

internal val ReaderThemePalette.labelRes: Int
    get() = when (this) {
        ReaderThemePalette.PAPER -> R.string.palette_paper
        ReaderThemePalette.CREAM -> R.string.palette_cream
        ReaderThemePalette.SEPIA -> R.string.palette_sepia
        ReaderThemePalette.NIGHT -> R.string.palette_night
    }

private val ThemeMode.iconRes: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.drawable.ic_lucide_contrast
        ThemeMode.LIGHT -> R.drawable.ic_lucide_sun
        ThemeMode.DARK -> R.drawable.ic_lucide_moon
    }

private val PageTurnStyle.icon: ImageVector
    get() = when (this) {
        PageTurnStyle.SLIDE -> Icons.Outlined.FilterNone
        PageTurnStyle.CURL -> Icons.Outlined.AutoStories
        PageTurnStyle.FAST -> Icons.Outlined.Bolt
        PageTurnStyle.SCROLL -> Icons.Outlined.ViewStream
    }
