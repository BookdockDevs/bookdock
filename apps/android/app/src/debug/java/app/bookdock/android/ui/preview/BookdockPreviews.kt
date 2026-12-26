package app.bookdock.android.ui.preview

import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
    val registryOwner = remember {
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

    BookdockTheme(ThemeMode.SYSTEM) {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
            LibraryScreen(
                state = state,
                loadCover = { null },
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
                loadCover = { null },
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
    var brightness by remember { mutableStateOf(0.65f) }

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
