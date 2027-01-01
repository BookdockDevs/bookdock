package app.bookdock.android.ui.preview

import app.bookdock.android.model.ArchiveSummary
import app.bookdock.android.model.ArchiveStatsSnapshot
import app.bookdock.android.model.ArchiveDailyPoint
import app.bookdock.android.model.ArchiveHourlyPoint
import app.bookdock.android.ui.archive.ArchiveStatsDetailScreen
import java.time.LocalDate
import java.time.DayOfWeek
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.asImageBitmap
import app.bookdock.android.data.server.ReaderIdea
import app.bookdock.android.model.ReaderIdeaSharing
import app.bookdock.android.model.ReaderMark
import app.bookdock.android.model.ReaderMarkType
import app.bookdock.android.model.ReaderVisibility
import app.bookdock.android.ui.reader.IdeaImages
import app.bookdock.android.ui.reader.ReaderIdeaEditor
import app.bookdock.android.ui.reader.ReaderIdeaPopover
import app.bookdock.android.ui.reader.ReaderIdeaPopoverItem
import app.bookdock.android.ui.reader.ShareCardStyle
import app.bookdock.android.ui.reader.renderCard
import androidx.compose.foundation.layout.width
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import app.bookdock.android.model.AccountProfile
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DeviceBook
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.ReaderAppearanceConfig
import app.bookdock.android.model.ServerAccount
import app.bookdock.android.model.AppLanguage
import app.bookdock.android.model.ThemeMode
import app.bookdock.android.ui.AppUiState
import app.bookdock.android.ui.BookdockBottomBar
import app.bookdock.android.ui.RootTab
import app.bookdock.android.ui.library.BookGridCard
import app.bookdock.android.ui.library.LibraryScreen
import app.bookdock.android.ui.components.BookdockDragHandle
import app.bookdock.android.ui.reader.ReaderAppearanceContent
import app.bookdock.android.ui.settings.SettingsScreen
import app.bookdock.android.ui.theme.BookdockTheme

private val sampleBooks = listOf(
    DeviceBook(
        id = "harbor",
        title = "The Harbor at Dawn",
        authors = listOf("Lin Chen"),
        format = "epub",
        fileName = "harbor.epub",
        addedAtMs = 0L,
        progressPercent = 0.42,
        pinned = true,
    ),
    DeviceBook(
        id = "field-notes",
        title = "Field Notes",
        format = "txt",
        fileName = "field-notes.txt",
        addedAtMs = 1L,
    ),
    DeviceBook(
        id = "atlas",
        title = "An Atlas of Small Islands",
        authors = listOf("Morgan Li"),
        format = "epub",
        fileName = "atlas.epub",
        addedAtMs = 2L,
    ),
)

@Preview(name = "Bottom bar · Light", widthDp = 390, locale = "zh")
@Preview(name = "Bottom bar · Dark", widthDp = 390, locale = "zh", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun BottomBarPreview() {
    var selectedTab by remember { mutableStateOf(RootTab.LIBRARY) }

    BookdockTheme(ThemeMode.SYSTEM) {
        BookdockBottomBar(selectedTab = selectedTab, onSelectTab = { selectedTab = it })
    }
}

@Preview(name = "Library · Empty", widthDp = 390, heightDp = 780, locale = "zh")
@Composable
private fun EmptyLibraryPreview() {
    LibraryPreview(AppUiState(catalogInitialized = true))
}

@Preview(name = "Library · Imported books", widthDp = 390, heightDp = 780, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PopulatedLibraryPreview() {
    LibraryPreview(AppUiState(catalogInitialized = true, deviceBooks = sampleBooks))
}

@Composable
private fun LibraryPreview(state: AppUiState) {
    val registryOwner = previewRegistryOwner()
    BookdockTheme(ThemeMode.SYSTEM) {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
            LibraryScreen(
                state = state,
                visibleBooks = state.visibleBooks,
                active = true,
                loadCover = { _, _ -> null },
                onImportUris = {},
                onSelectLibrary = {},
                onSetViewingTrash = {},
                onSetSearchQuery = {},
                onSetSourceFilter = {},
                onSelectSort = {},
                onSetShowsHiddenBooks = {},
                onResetFilters = {},
                onSetGridColumns = {},
                onSetCoverDisplayMode = {},
                onRefresh = {},
                onOpenBook = {},
                onOpenBookDetail = {},
                onToggleBookPinned = {},
                onToggleBookHidden = {},
                onDownloadBook = {},
                onRemoveDownload = {},
                onMoveBookToTrash = { _, _ -> },
                onRestoreBookFromTrash = {},
                onPurgeBookFromTrash = {},
                onEmptyTrash = {},
            )
        }
    }
}

@Preview(name = "Book card · Light", showBackground = true)
@Preview(name = "Book card · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun BookCardPreview() {
    BookdockTheme(ThemeMode.SYSTEM) {
        Surface {
            BookGridCard(
                item = LibraryBookItem.Device(sampleBooks.first()),
                displayMode = CoverDisplayMode.FULL_BOTTOM,
                isHighlighted = false,
                isDownloading = false,
                loadCover = { _, _ -> null },
                onOpen = {},
                onDownload = null,
                onRemoveDownload = null,
                onMoveToTrash = {},
                modifier = Modifier.width(144.dp),
            )
        }
    }
}

@Preview(name = "Settings · Local", widthDp = 390, heightDp = 780, locale = "zh")
@Composable
private fun LocalSettingsPreview() {
    SettingsPreview(AppUiState())
}

@Preview(name = "Settings · Connected", widthDp = 390, heightDp = 780, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ConnectedSettingsPreview() {
    SettingsPreview(
        AppUiState(
            connectedAccount = ServerAccount(instanceUrl = "https://bookdock.example", userId = "reader"),
            accountProfile = AccountProfile(id = "reader", username = "reader", displayName = "Lin Chen"),
        ),
    )
}

@Composable
private fun SettingsPreview(state: AppUiState) {
    BookdockTheme(ThemeMode.SYSTEM) {
        SettingsScreen(
            state = state,
            appLanguage = AppLanguage.SYSTEM,
            onSetAppLanguage = {},
            onOpenConnect = {},
            onSyncNow = {},
            onSignOut = {},
            onSetThemeMode = {},
            onOpenSampleBook = {},
        )
    }
}

@Preview(name = "Reader appearance · Light", widthDp = 390, heightDp = 620, locale = "zh")
@Preview(name = "Reader appearance · Dark", widthDp = 390, heightDp = 620, locale = "zh", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Reader appearance · Compact, large text", widthDp = 320, heightDp = 620, fontScale = 1.3f)
@Composable
private fun ReaderAppearancePreview() {
    ReaderAppearancePreviewContent(isFixedLayout = false)
}

@Preview(name = "Reader appearance · Fixed layout", widthDp = 390, heightDp = 400, locale = "zh")
@Composable
private fun FixedLayoutAppearancePreview() {
    ReaderAppearancePreviewContent(isFixedLayout = true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderAppearancePreviewContent(isFixedLayout: Boolean) {
    var config by remember { mutableStateOf(ReaderAppearanceConfig()) }
    var brightness by remember { mutableFloatStateOf(0.65f) }

    BookdockTheme(ThemeMode.SYSTEM) {
        Surface(color = BookdockTheme.colors.groupedCanvas) {
            Column {
                BookdockDragHandle()
                ReaderAppearanceContent(
                    config = config,
                    isFixedLayout = isFixedLayout,
                    brightness = brightness,
                    onBrightnessChange = { brightness = it },
                    onUpdateConfig = { update -> config = update(config) },
                    onDismiss = {},
                )
            }
        }
    }
}

@Composable
private fun previewRegistryOwner(): ActivityResultRegistryOwner = remember {
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) = Unit
            }
        }
    }


@Preview(name = "Idea editor · Light", widthDp = 390, heightDp = 288, locale = "zh")
@Preview(name = "Idea editor · Dark", widthDp = 390, heightDp = 288, locale = "zh", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun IdeaEditorPreview() {
    BookdockTheme(ThemeMode.SYSTEM) {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides previewRegistryOwner()) {
            Surface(color = BookdockTheme.colors.surface) {
                ReaderIdeaEditor(
                    imageStore = remember { IdeaImages(java.io.File("preview")) { null } },
                    initialImages = emptyList(),
                    initialText = "这一段值得再读一次。",
                    initialVisibility = ReaderVisibility.SHARED,
                    sharing = ReaderIdeaSharing(true, ReaderVisibility.PRIVATE),
                    saving = false,
                    error = "保存失败，请重试",
                    onSave = { _, _, _ -> },
                    onCancel = {},
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Preview(name = "Private idea · Two days ago", widthDp = 390, heightDp = 500, locale = "zh")
@Composable
private fun PrivateIdeaPreview() = IdeaPopoverPreview(privateOnly = true)

@Preview(name = "Shared ideas · Light", widthDp = 390, heightDp = 500, locale = "zh")
@Preview(name = "Shared ideas · Dark", widthDp = 390, heightDp = 500, locale = "zh", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SharedIdeaPreview() = IdeaPopoverPreview(privateOnly = false)

@Composable
private fun IdeaPopoverPreview(privateOnly: Boolean) {
    val mark = ReaderMark("idea", ReaderMarkType.NOTE, text = "海上有一盏灯。", note = "这里的灯与开篇的灯相呼应。")
    val idea = ReaderIdea(mark, "林远", false, false, 5, 2, true, null)
    val first = ReaderIdeaPopoverItem(mark.id, mark, "epubcfi(/6/2)", null, idea)
    val mine = first.copy(id = "mine", mark = mark.copy(id = "mine", visibility = ReaderVisibility.PRIVATE,
        updatedAt = System.currentTimeMillis() - 172800000L), remote = null)
    BookdockTheme(ThemeMode.SYSTEM) {
        Surface(color = BookdockTheme.colors.surface) {
            ReaderIdeaPopover(
                imageStore = remember { IdeaImages(java.io.File("preview")) { null } },
                items = if (privateOnly) listOf(mine) else listOf(first, mine),
                overlappingHighlight = null, onFocusItem = {}, onEdit = {}, editingId = null, sharing = null,
                saving = false, editError = null, onInlineSave = { _, _, _, _ -> }, onCancelEdit = {},
                onDelete = {}, onOpenDetail = {}, onOpenAllList = {}, onSelectHighlight = {},
                onWriteOwn = {}, onShare = {},
            )
        }
    }
}

@Preview(name = "Excerpt · Classic", widthDp = 440)
@Composable
private fun ClassicExcerptPreview() = ExcerptPreview(0, 1, "海上有一盏灯。")

@Preview(name = "Excerpt · Long idea", widthDp = 440)
@Composable
private fun LongExcerptPreview() = ExcerptPreview(3, 6, "海上有一盏灯。".repeat(90))

@Composable
private fun ExcerptPreview(template: Int, background: Int, body: String) {
    val image = remember {
        val mark = ReaderMark("idea", ReaderMarkType.NOTE, text = "天快亮了，灯还亮着。", note = body, chapter = "第一章")
        renderCard("海港", "林远", mark, "读者", null, ShareCardStyle(template, background, "sans-serif", 0),
            android.graphics.Typeface.DEFAULT, true)
    }
    androidx.compose.foundation.Image(image.asImageBitmap(), null, Modifier.width(440.dp).aspectRatio(1320f / image.height))
}

@Preview(name = "Archive · Week", widthDp = 390, heightDp = 920, locale = "zh")
@Preview(name = "Archive · Narrow", widthDp = 320, heightDp = 920, fontScale = 1.3f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ArchiveWeekPreview() {
    val monday = LocalDate.now().with(DayOfWeek.MONDAY)
    val seconds = listOf(0, 1, 1200, 600, 7200, 0, 59)
    val snapshot = ArchiveStatsSnapshot(
        summary = ArchiveSummary(scopeSeconds = seconds.sum(), totalReadingDays = 3),
        daily = seconds.mapIndexed { i, value -> ArchiveDailyPoint(monday.plusDays(i.toLong()).toString(), value) },
        hourly = listOf(ArchiveHourlyPoint(0, 1), ArchiveHourlyPoint(12, 7200), ArchiveHourlyPoint(23, 1859)),
    )
    BookdockTheme(ThemeMode.SYSTEM) {
        ArchiveStatsDetailScreen(
            state = AppUiState(archiveHasSnapshot = true, archiveStatsDetail = snapshot),
            cover = { _, _, _ -> }, resolveBook = { null }, onSelectRange = {}, onSelectPeriodOffset = {},
            onSaveSummaryCards = { _, _ -> }, onResetSummaryCards = {}, onSetSummaryComparison = {},
            onSelectDay = {}, onRetryStats = {}, onRetryComparison = {}, onOpenTagBooks = {}, onOpenArchiveStat = {},
            onOpenBookArchive = {}, onBack = {},
        )
    }
}
