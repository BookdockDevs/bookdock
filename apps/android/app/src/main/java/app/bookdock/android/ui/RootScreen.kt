package app.bookdock.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.AppLanguage
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.ui.components.BookdockToastBanner
import app.bookdock.android.ui.library.BookDetailScreen
import app.bookdock.android.ui.library.LibraryScreen
import app.bookdock.android.ui.reader.ReaderScreen
import app.bookdock.android.ui.settings.ServerConnectSheet
import app.bookdock.android.ui.settings.SettingsScreen
import app.bookdock.android.ui.settings.StorageManagementScreen
import app.bookdock.android.ui.theme.BookdockTheme

internal enum class RootTab { LIBRARY, SETTINGS }

@Composable
fun RootScreen(
    viewModel: AppViewModel,
    appLanguage: AppLanguage,
    onSetAppLanguage: (AppLanguage) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    var selectedTab by rememberSaveable { mutableStateOf(RootTab.LIBRARY) }
    var showConnectSheet by rememberSaveable { mutableStateOf(false) }
    var showStorageScreen by rememberSaveable { mutableStateOf(false) }
    val libraryGridState = rememberLazyGridState()

    BookdockTheme(themeMode = state.appThemeMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            val activeReader = state.activeReader
            if (activeReader != null) {
                val themeAccount = state.connectedAccount
                ReaderScreen(
                    session = activeReader,
                    appearance = state.appearance,
                    themeSource = remember(
                        state.appearance, activeReader.content.bookKey, state.connectedAccount,
                        state.accountReaderTheme, state.readerThemeGeneration,
                    ) {
                        viewModel.prefs.buildThemeSource(
                            state.appearance, activeReader.content.bookKey, state.connectedAccount, state.accountReaderTheme,
                        )
                    },
                    themeGeneration = state.readerThemeGeneration,
                    remoteStore = viewModel.remoteStore,
                    loadCover = { item -> viewModel.loadCoverBytes(item) },
                    onUpdateAppearance = viewModel::updateAppearance,
                    onApplyThemePatch = viewModel::applyThemePatch,
                    onSelectPreset = viewModel::selectReaderPreset,
                    onCreatePreset = viewModel::createReaderPreset,
                    onDeletePreset = viewModel::deleteReaderPreset,
                    onSetBookOverride = viewModel::setBookAppearanceOverride,
                    loadThemeResource = { kind, id, cacheOnly ->
                        viewModel.loadReaderThemeResource(themeAccount, kind, id, cacheOnly)
                    },
                    onRelocate = viewModel::onReaderRelocate,
                    onRenderProcessGone = viewModel::onRenderProcessGone,
                    onConsumeRemoteSync = viewModel::consumePendingRemoteSync,
                    onRetryOpen = viewModel::retryOpenReader,
                    onClose = viewModel::closeReader,
                )
            } else if (showStorageScreen) {
                StorageManagementScreen(
                    state = state,
                    onRefresh = viewModel::refreshStorageSummary,
                    onClearServerCaches = viewModel::clearServerBookCaches,
                    onDeleteDeviceBooks = viewModel::deleteDeviceBooks,
                    onBack = { showStorageScreen = false },
                )
            } else if (state.detailBookId != null) {
                val detailItem = state.resolveBookByStableId(state.detailBookId!!)
                if (detailItem != null) {
                    val canOrganize = state.activeLibrary == null &&
                        (detailItem.isDevice || (detailItem as? LibraryBookItem.Server)?.book?.isOwned == true)
                    BookDetailScreen(
                        item = detailItem,
                        canOrganize = canOrganize,
                        loadCover = { item -> viewModel.loadCoverBytes(item) },
                        onOpenBook = { viewModel.openBook(detailItem) },
                        onSearchAuthor = { author ->
                            viewModel.closeBookDetail()
                            viewModel.setSearchQuery(author)
                        },
                        onTogglePin = { viewModel.toggleBookPinned(detailItem) },
                        onToggleHide = { viewModel.toggleBookHidden(detailItem) },
                        onDownload = if (detailItem is LibraryBookItem.Server) {
                            { viewModel.downloadServerBook(detailItem.book) }
                        } else null,
                        onRemoveDownload = if (detailItem is LibraryBookItem.Server) {
                            { viewModel.removeServerDownload(detailItem.book) }
                        } else null,
                        onMoveToTrash = { clearReadingData ->
                            viewModel.moveBookToTrash(detailItem, clearReadingData)
                        },
                        onBack = viewModel::closeBookDetail,
                    )
                } else {
                    viewModel.closeBookDetail()
                }
            } else {
                Scaffold(
                    containerColor = BookdockTheme.colors.canvas,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        BookdockBottomBar(
                            selectedTab = selectedTab,
                            onSelectTab = { selectedTab = it },
                        )
                    },
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        when (selectedTab) {
                            RootTab.LIBRARY -> LibraryScreen(
                                state = state,
                                gridState = libraryGridState,
                                loadCover = { item -> viewModel.loadCoverBytes(item) },
                                onImportUris = viewModel::importDeviceUris,
                                onSelectLibrary = viewModel::selectLibrary,
                                onSetViewingTrash = viewModel::setViewingTrash,
                                onSetSearchQuery = viewModel::setSearchQuery,
                                onSetSourceFilter = viewModel::setSourceFilter,
                                onSelectSort = viewModel::selectSort,
                                onSetShowsHiddenBooks = viewModel::setShowsHiddenBooks,
                                onResetFilters = viewModel::resetLibraryFilters,
                                onSetGridColumns = viewModel::setGridColumns,
                                onSetCoverDisplayMode = viewModel::setCoverDisplayMode,
                                onRefresh = {
                                    if (state.viewingTrash) viewModel.refreshTrash()
                                    else viewModel.refreshLibrary(userInitiated = true)
                                },
                                onOpenBook = viewModel::openBook,
                                onOpenBookDetail = viewModel::openBookDetail,
                                onToggleBookPinned = viewModel::toggleBookPinned,
                                onToggleBookHidden = viewModel::toggleBookHidden,
                                onDownloadBook = { viewModel.downloadServerBook(it.book) },
                                onRemoveDownload = { viewModel.removeServerDownload(it.book) },
                                onMoveBookToTrash = viewModel::moveBookToTrash,
                                onRestoreBookFromTrash = viewModel::restoreBookFromTrash,
                                onPurgeBookFromTrash = viewModel::permanentlyDeleteBookFromTrash,
                                onEmptyTrash = viewModel::emptyTrash,
                            )
                            RootTab.SETTINGS -> SettingsScreen(
                                state = state,
                                appLanguage = appLanguage,
                                onSetAppLanguage = onSetAppLanguage,
                                onOpenConnect = {
                                    viewModel.clearConnectError()
                                    showConnectSheet = true
                                },
                                onSyncNow = viewModel::syncNow,
                                onDiscardFailedSyncOps = viewModel::discardFailedSyncOps,
                                onSignOut = viewModel::logout,
                                onSetThemeMode = viewModel::setAppThemeMode,
                                onOpenSampleBook = viewModel::openSampleBook,
                                onOpenStorageManagement = { showStorageScreen = true },
                                onRefreshStorage = viewModel::refreshStorageSummary,
                            )
                        }
                    }
                }
            }

            if (showConnectSheet) {
                ServerConnectSheet(
                    connecting = state.connecting,
                    errorMessage = state.connectError,
                    onDismiss = { showConnectSheet = false },
                    onSubmit = { address, username, password ->
                        viewModel.connect(address, username, password) {
                            showConnectSheet = false
                        }
                    },
                )
            }

            AnimatedVisibility(
                visible = state.toastMessage != null,
                enter = fadeIn() + slideInVertically { -it / 2 },
                exit = fadeOut() + slideOutVertically { -it / 2 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                BookdockToastBanner(
                    message = state.toastMessage.orEmpty(),
                    onDismiss = viewModel::dismissToast,
                )
            }
        }
    }
}

@Composable
internal fun BookdockBottomBar(selectedTab: RootTab, onSelectTab: (RootTab) -> Unit) {
    val colors = BookdockTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.glassSurface),
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(54.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            RootTab.entries.forEach { tab ->
                val selected = selectedTab == tab
                val icon = when (tab) {
                    RootTab.LIBRARY -> if (selected) {
                        Icons.AutoMirrored.Filled.LibraryBooks
                    } else {
                        Icons.AutoMirrored.Outlined.LibraryBooks
                    }
                    RootTab.SETTINGS -> if (selected) {
                        Icons.Filled.Settings
                    } else {
                        Icons.Outlined.Settings
                    }
                }
                val label = when (tab) {
                    RootTab.LIBRARY -> R.string.tab_library
                    RootTab.SETTINGS -> R.string.tab_settings
                }
                val tint = if (selected) colors.ink else colors.inkTertiary

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelectTab(tab) },
                        )
                        .semantics { this.selected = selected },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        text = stringResource(label),
                        fontSize = 10.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = tint,
                    )
                }
            }
        }
    }
}
