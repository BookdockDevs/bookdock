package app.bookdock.android.ui.library

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Check
import app.bookdock.android.model.DirectoryKind
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerTag
import app.bookdock.android.model.sortDirectoryCategories
import app.bookdock.android.model.sortDirectoryTags
import app.bookdock.android.ui.AppUiState
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.BookCoverChange
import app.bookdock.android.model.BookMetadataSource
import app.bookdock.android.model.BookMetadataSourceField
import app.bookdock.android.model.CoverDisplayMode
import app.bookdock.android.model.DeviceBookMetadata
import app.bookdock.android.model.LibraryBookItem
import app.bookdock.android.model.MetadataLookupDraft
import app.bookdock.android.model.MetadataLookupProvider
import app.bookdock.android.model.MetadataLookupSelection
import app.bookdock.android.model.MetadataSearchCandidate
import app.bookdock.android.model.MetadataSearchResult
import app.bookdock.android.model.MorandiPalette
import app.bookdock.android.model.ServerBook
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.components.BookdockSwitch
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val METADATA_DESCRIPTION_MAX_LENGTH = 4000

private enum class MetadataEditPage {
    FORM,
    CATEGORY,
    TAGS,
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BookMetadataEditSheet(
    item: LibraryBookItem,
    coverIdentity: String,
    initialAuthors: List<String>,
    initialMetadata: DeviceBookMetadata,
    classificationState: AppUiState,
    refreshDirectory: () -> Unit,
    initialCategoryPath: List<String>,
    initialTags: List<String>,
    isCollectedShared: Boolean,
    descriptionOverridden: Boolean,
    isSharedWork: Boolean,
    sharedVersionCount: Int,
    sharedVersion: ServerBook?,
    connectedToServer: Boolean,
    existingCoverBytes: ByteArray?,
    initialLookupProvider: String? = null,
    initialLookupWeReadScope: String = "all",
    initialLookupReplaceExisting: Boolean = false,
    initialLookupApplyCover: Boolean? = null,
    onLookupPrefsChanged: (provider: String, weReadScope: String, replaceExisting: Boolean, applyCover: Boolean) -> Unit = { _, _, _, _ -> },
    onLoadSource: suspend () -> BookMetadataSource?,
    onLoadSharedTaxonomy: (suspend () -> Result<Pair<List<ServerCategory>, List<ServerTag>>>)? = null,
    onLoadProviderIcon: suspend (String) -> ByteArray?,
    onLoadLookupProviders: suspend () -> List<MetadataLookupProvider>,
    onSearchMetadata: suspend (String, String, String?) -> MetadataSearchResult,
    formatLookupError: (Throwable) -> String,
    onFetchMetadataDetail: suspend (MetadataSearchCandidate) -> MetadataSearchCandidate?,
    onFetchMetadataCover: suspend (MetadataSearchCandidate, String) -> ByteArray?,
    onSave: suspend (
        title: String,
        authors: List<String>,
        metadata: DeviceBookMetadata,
        categoryPath: List<String>,
        tags: List<String>,
        taxonomyChanged: Boolean,
        categoryPathChanged: Boolean,
        tagsChanged: Boolean,
        coverChange: BookCoverChange,
        paletteId: String?,
        paletteChanged: Boolean,
        descriptionChanged: Boolean,
        versionName: String,
        makeDefaultVersion: Boolean,
    ) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val coverReadFailedText = stringResource(R.string.metadata_cover_read_failed)
    val coverDownloadFailedNoticeText = stringResource(R.string.metadata_cover_download_failed_notice)
    val invalidSeriesIndexText = stringResource(R.string.metadata_invalid_series_index)
    val metadataSaveFailedText = stringResource(R.string.metadata_save_failed)

    val initialAuthorsText = remember(initialAuthors) { initialAuthors.joinToString("、") }
    val initialSubjectsText = remember(initialMetadata.subjects) { initialMetadata.subjects.joinToString(", ") }
    val initialSeriesIndexText = remember(initialMetadata.seriesIndex) {
        initialMetadata.seriesIndex?.let {
            if (it % 1.0 == 0.0) it.toLong().toString() else it.toString()
        }.orEmpty()
    }
    val initialVersionName = remember(sharedVersion) { sharedVersion?.versionName.orEmpty() }

    var title by remember { mutableStateOf(item.title) }
    var authorsText by remember { mutableStateOf(initialAuthorsText) }
    var descriptionText by remember { mutableStateOf(initialMetadata.description.orEmpty()) }
    var categoryPath by remember { mutableStateOf(initialCategoryPath) }
    var tags by remember { mutableStateOf(initialTags) }
    var activePage by remember { mutableStateOf(MetadataEditPage.FORM) }
    var pendingTagInput by remember { mutableStateOf("") }
    val formScrollState = rememberScrollState()

    var sharedCategories by remember { mutableStateOf<List<ServerCategory>?>(null) }
    var sharedTags by remember { mutableStateOf<List<ServerTag>?>(null) }
    var sharedTaxonomyLoading by remember { mutableStateOf(false) }
    var sharedTaxonomyError by remember { mutableStateOf<String?>(null) }
    var sharedTaxonomyAttempt by remember { mutableIntStateOf(0) }
    val taxonomyLoadFailedText = stringResource(R.string.directory_taxonomy_load_failed)
    var publisher by remember { mutableStateOf(initialMetadata.publisher.orEmpty()) }
    var published by remember { mutableStateOf(initialMetadata.published.orEmpty()) }
    var language by remember { mutableStateOf(initialMetadata.language.orEmpty()) }
    var isbn by remember { mutableStateOf(initialMetadata.isbn.orEmpty()) }
    var series by remember { mutableStateOf(initialMetadata.series.orEmpty()) }
    var seriesIndexText by remember { mutableStateOf(initialSeriesIndexText) }
    var subjectsText by remember { mutableStateOf(initialSubjectsText) }
    var versionName by remember { mutableStateOf(initialVersionName) }
    var makeDefaultVersion by remember { mutableStateOf(false) }

    var coverChange by remember { mutableStateOf<BookCoverChange>(BookCoverChange.Unchanged) }
    var selectedPaletteId by remember { mutableStateOf(item.customPaletteId) }
    var coverMenuExpanded by remember { mutableStateOf(false) }
    var showPalettePicker by remember { mutableStateOf(false) }
    var lookupProvider by remember(classificationState.connectedAccount) { mutableStateOf<String?>(null) }
    var providers by remember { mutableStateOf<List<MetadataLookupProvider>>(emptyList()) }
    val icons = remember(classificationState.connectedAccount) { androidx.compose.runtime.mutableStateMapOf<String, ByteArray>() }
    LaunchedEffect(connectedToServer, classificationState.connectedAccount) {
        lookupProvider = null
        providers = emptyList()
        providers = onLoadLookupProviders()
        providers.filter { it.isPersonal && it.hasIcon }.forEach { provider ->
            launch { onLoadProviderIcon(provider.id)?.let { icons[provider.id] = it } }
        }
    }
    var metadataSource by remember { mutableStateOf<BookMetadataSource?>(null) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var confirmingDiscard by remember { mutableStateOf(false) }

    val hasExistingCover = existingCoverBytes != null && existingCoverBytes.isNotEmpty()
    val isCoverRemoved = coverChange is BookCoverChange.Remove
    val hasCoverChange = coverChange !is BookCoverChange.Unchanged
    val previewBytes = (coverChange as? BookCoverChange.Replace)?.bytes
    val hasActiveImageCover = previewBytes != null || (!isCoverRemoved && hasExistingCover)
    val allowedSourceFields = if (isCollectedShared) BookMetadataSourceField.collectedShared else BookMetadataSourceField.privateAll

    val isTitleEmpty = title.trim().isEmpty()
    val isDescriptionOversized = descriptionText.length > METADATA_DESCRIPTION_MAX_LENGTH
    val paletteChanged = !isCollectedShared && !isSharedWork && selectedPaletteId != item.customPaletteId

    val categoryPathChanged = categoryPath != initialCategoryPath
    val tagsChanged = tags != initialTags
    val taxonomyChanged = categoryPathChanged || tagsChanged

    val isDirty = title != item.title ||
        authorsText != initialAuthorsText ||
        descriptionText != initialMetadata.description.orEmpty() ||
        taxonomyChanged ||
        publisher != initialMetadata.publisher.orEmpty() ||
        published != initialMetadata.published.orEmpty() ||
        language != initialMetadata.language.orEmpty() ||
        isbn != initialMetadata.isbn.orEmpty() ||
        series != initialMetadata.series.orEmpty() ||
        seriesIndexText != initialSeriesIndexText ||
        subjectsText != initialSubjectsText ||
        versionName != initialVersionName ||
        makeDefaultVersion ||
        hasCoverChange ||
        paletteChanged

    LaunchedEffect(item.stableId, sharedVersion?.libraryVersionLinkId) {
        metadataSource = onLoadSource()
    }

    LaunchedEffect(isSharedWork, sharedVersion?.sharedLibraryId, classificationState.connectedAccount, sharedTaxonomyAttempt) {
        if (!isSharedWork) {
            refreshDirectory()
            return@LaunchedEffect
        }
        val loader = onLoadSharedTaxonomy ?: return@LaunchedEffect
        sharedCategories = null
        sharedTags = null
        sharedTaxonomyLoading = true
        sharedTaxonomyError = null
        loader().fold(
            onSuccess = { (cats, tgs) ->
                sharedCategories = cats
                sharedTags = tgs
                sharedTaxonomyLoading = false
            },
            onFailure = {
                sharedTaxonomyError = taxonomyLoadFailedText
                sharedTaxonomyLoading = false
            },
        )
    }

    val directoryProjection = remember(
        isSharedWork,
        classificationState.deviceCatalogSnapshot,
        classificationState.directoryCategories,
        classificationState.directoryTags,
        classificationState.showsHiddenBooks,
        classificationState.activeLibrary,
        classificationState.sourceFilter,
        classificationState.connectedAccount,
    ) {
        if (isSharedWork) null else classificationState.directory(includeHidden = classificationState.showsHiddenBooks)
    }

    val availableCategories = remember(isSharedWork, sharedCategories, directoryProjection, classificationState.directorySorts) {
        val raw = if (isSharedWork) sharedCategories.orEmpty() else directoryProjection?.categories.orEmpty()
        sortDirectoryCategories(raw, classificationState.directorySort(DirectoryKind.CATEGORY))
    }

    val availableTags = remember(isSharedWork, sharedTags, directoryProjection, classificationState.directorySorts) {
        val raw = if (isSharedWork) sharedTags.orEmpty() else directoryProjection?.tags.orEmpty()
        sortDirectoryTags(raw, classificationState.directorySort(DirectoryKind.TAG))
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    coverChange = BookCoverChange.Replace(bytes = bytes, mimeType = "image/jpeg", extension = "jpg")
                    showPalettePicker = false
                    noticeMessage = null
                } else {
                    errorMessage = coverReadFailedText
                }
            }
        }
    }

    fun commitPendingTagsAndReturn() {
        val parts = splitDraftTags(pendingTagInput)
        if (parts.isNotEmpty() && !hasOversizedTag(parts)) {
            tags = mergeDraftTags(tags, parts)
            pendingTagInput = ""
        }
        activePage = MetadataEditPage.FORM
    }

    fun requestDismiss() {
        if (saving) return
        if (isDirty) confirmingDiscard = true else onDismiss()
    }

    BackHandler(enabled = true) {
        when (activePage) {
            MetadataEditPage.FORM -> requestDismiss()
            MetadataEditPage.CATEGORY -> activePage = MetadataEditPage.FORM
            MetadataEditPage.TAGS -> commitPendingTagsAndReturn()
        }
    }

    fun splitList(raw: String): List<String> = raw
        .split(',', '，', '、', ';', '；', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    fun draftValue(field: BookMetadataSourceField): String = when (field) {
        BookMetadataSourceField.TITLE -> title
        BookMetadataSourceField.AUTHORS -> authorsText
        BookMetadataSourceField.DESCRIPTION -> descriptionText
        BookMetadataSourceField.PUBLISHER -> publisher
        BookMetadataSourceField.PUBLISHED -> published
        BookMetadataSourceField.LANGUAGE -> language
        BookMetadataSourceField.ISBN -> isbn
        BookMetadataSourceField.SUBJECTS -> subjectsText
        BookMetadataSourceField.SERIES -> series
        BookMetadataSourceField.SERIES_INDEX -> seriesIndexText
    }

    fun setDraftValue(field: BookMetadataSourceField, value: String) {
        when (field) {
            BookMetadataSourceField.TITLE -> title = value
            BookMetadataSourceField.AUTHORS -> authorsText = value
            BookMetadataSourceField.DESCRIPTION -> descriptionText = value
            BookMetadataSourceField.PUBLISHER -> publisher = value
            BookMetadataSourceField.PUBLISHED -> published = value
            BookMetadataSourceField.LANGUAGE -> language = value
            BookMetadataSourceField.ISBN -> isbn = value
            BookMetadataSourceField.SUBJECTS -> subjectsText = value
            BookMetadataSourceField.SERIES -> series = value
            BookMetadataSourceField.SERIES_INDEX -> seriesIndexText = value
        }
    }

    fun applyLookup(selection: MetadataLookupSelection) {
        selection.title?.takeIf { it.isNotBlank() }?.let { title = it }
        selection.authors?.takeIf { it.isNotEmpty() }?.let { authorsText = it.joinToString("、") }
        selection.description?.let { descriptionText = it }
        selection.category?.trim()?.takeIf { it.isNotEmpty() }?.let { categoryPath = listOf(it) }
        selection.tags?.takeIf { it.isNotEmpty() }?.let { incoming ->
            tags = (tags + incoming.map { it.trim() }.filter { it.isNotEmpty() }).distinct()
        }
        if (!isCollectedShared) {
            selection.publisher?.let { publisher = it }
            selection.published?.let { published = it }
            selection.language?.let { language = it }
            selection.isbn?.let { isbn = it }
            selection.series?.let { series = it }
            selection.seriesIndex?.let { seriesIndexText = it }
            selection.subjects?.takeIf { it.isNotEmpty() }?.let { subjectsText = it.joinToString(", ") }
            selection.coverBytes?.takeIf { it.isNotEmpty() }?.let {
                coverChange = BookCoverChange.Replace(bytes = it, mimeType = "image/jpeg", extension = "jpg")
                showPalettePicker = false
            }
        }
        noticeMessage = if (selection.coverDownloadFailed) {
            coverDownloadFailedNoticeText
        } else {
            null
        }
        lookupProvider = null
    }

    fun save() {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty() || isDescriptionOversized || saving) return
        val trimmedIndex = seriesIndexText.trim()
        val parsedIndex = if (isCollectedShared || trimmedIndex.isEmpty()) {
            null
        } else {
            val v = trimmedIndex.toDoubleOrNull()
            if (v == null || !v.isFinite() || v < 0.0) {
                errorMessage = invalidSeriesIndexText
                return
            }
            v
        }
        val authors = if (authorsText == initialAuthorsText) initialAuthors else splitList(authorsText)
        val subjects = if (subjectsText == initialSubjectsText) initialMetadata.subjects else splitList(subjectsText)
        val metadata = DeviceBookMetadata(
            title = trimmedTitle,
            authors = authors,
            description = descriptionText,
            language = language.trim().takeIf { it.isNotEmpty() },
            publisher = publisher.trim().takeIf { it.isNotEmpty() },
            published = published.trim().takeIf { it.isNotEmpty() },
            isbn = isbn.trim().takeIf { it.isNotEmpty() },
            series = series.trim().takeIf { it.isNotEmpty() },
            seriesIndex = parsedIndex,
            subjects = subjects,
        )
        saving = true
        errorMessage = null
        scope.launch {
            try {
                onSave(
                    trimmedTitle,
                    authors,
                    metadata,
                    categoryPath,
                    tags,
                    taxonomyChanged,
                    categoryPathChanged,
                    tagsChanged,
                    if (isCollectedShared) BookCoverChange.Unchanged else coverChange,
                    selectedPaletteId,
                    paletteChanged,
                    descriptionText != initialMetadata.description.orEmpty(),
                    versionName.trim(),
                    makeDefaultVersion,
                ).fold(
                    onSuccess = { onDismiss() },
                    onFailure = { err ->
                        errorMessage = err.message ?: metadataSaveFailedText
                    },
                )
            } finally {
                saving = false
            }
        }
    }

    val canRestoreAll = metadataSource?.hasAnyRestorableField(allowedSourceFields, ::draftValue) == true

    BookdockSheet(
        onDismissRequest = ::requestDismiss,
    ) {
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        fun openLookup(provider: String) {
            focus.clearFocus()
            lookupProvider = provider
        }
        Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            AnimatedContent(
                targetState = activePage,
                transitionSpec = {
                    if (targetState != MetadataEditPage.FORM && initialState == MetadataEditPage.FORM) {
                        (slideInHorizontally(tween(240)) { it } + fadeIn(tween(200)))
                            .togetherWith(slideOutHorizontally(tween(240)) { -it / 4 } + fadeOut(tween(180)))
                    } else {
                        (slideInHorizontally(tween(240)) { -it / 4 } + fadeIn(tween(200)))
                            .togetherWith(slideOutHorizontally(tween(240)) { it } + fadeOut(tween(180)))
                    }
                },
                label = "metadataEditPage",
            ) { page ->
                when (page) {
                    MetadataEditPage.CATEGORY -> {
                        BookCategoryDraftPickerPage(
                            categoryPath = categoryPath,
                            categories = availableCategories,
                            loading = isSharedWork && sharedTaxonomyLoading,
                            errorMessage = if (isSharedWork) sharedTaxonomyError else null,
                            onRetry = if (isSharedWork) ({ sharedTaxonomyAttempt++ }) else null,
                            onSelectCategory = { nextPath ->
                                focus.clearFocus()
                                categoryPath = nextPath
                                activePage = MetadataEditPage.FORM
                            },
                            onBack = {
                                focus.clearFocus()
                                activePage = MetadataEditPage.FORM
                            },
                        )
                    }
                    MetadataEditPage.TAGS -> {
                        BookTagDraftPickerPage(
                            selectedTags = tags,
                            availableTags = availableTags,
                            loading = isSharedWork && sharedTaxonomyLoading,
                            errorMessage = if (isSharedWork) sharedTaxonomyError else null,
                            onRetry = if (isSharedWork) ({ sharedTaxonomyAttempt++ }) else null,
                            pendingInput = pendingTagInput,
                            onPendingInputChange = { pendingTagInput = it },
                            onTagsChange = { tags = it },
                            onBack = {
                                focus.clearFocus()
                                activePage = MetadataEditPage.FORM
                            },
                        )
                    }
                    MetadataEditPage.FORM -> {
                        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                            BookDetailSheetHeader(
                                title = stringResource(R.string.metadata_edit_title),
                                leadingText = stringResource(R.string.action_cancel),
                                onLeadingClick = ::requestDismiss,
                                trailingText = stringResource(R.string.action_save),
                                trailingEnabled = !isTitleEmpty && !isDescriptionOversized && !saving,
                                onTrailingClick = ::save,
                                extraAction = if (isCollectedShared && connectedToServer) {
                                    { LookupSourceMenu(providers, icons, initialLookupProvider, !saving, compact = true) { openLookup(it) } }
                                } else null,
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(formScrollState)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                if (!noticeMessage.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.ink.copy(alpha = 0.06f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = noticeMessage.orEmpty(),
                            fontSize = 12.5.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = colors.inkTertiary,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { noticeMessage = null },
                        )
                    }
                }

                // Shared version section
                if (isSharedWork && sharedVersion != null && sharedVersionCount > 1) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel(stringResource(R.string.metadata_section_version))
                        BookdockGroupedCard {
                            EditTextRow(
                                label = stringResource(R.string.metadata_field_version_name),
                                value = versionName,
                                placeholder = stringResource(R.string.metadata_optional),
                                onValueChange = { versionName = it },
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            val isDefault = sharedVersion.defaultVersionLinkId == sharedVersion.libraryVersionLinkId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(
                                        if (isDefault) R.string.metadata_default_version else R.string.metadata_set_default_version,
                                    ),
                                    fontSize = 15.sp,
                                    color = colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isDefault) {
                                    Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = colors.ink)
                                } else {
                                    BookdockSwitch(
                                        checked = makeDefaultVersion,
                                        onCheckedChange = { makeDefaultVersion = it },
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isCollectedShared) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val previewBitmap = remember(previewBytes) {
                            previewBytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                        }
                        Box(
                            modifier = Modifier
                                .size(width = 100.dp, height = 144.dp)
                                .clip(RoundedCornerShape(10.dp)),
                        ) {
                            when {
                                previewBitmap != null -> {
                                    Image(
                                        bitmap = previewBitmap.asImageBitmap(),
                                        contentDescription = title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.matchParentSize(),
                                    )
                                }
                                isCoverRemoved -> {
                                    BookCoverView(
                                        title = title.ifBlank { item.title },
                                        author = authorsText,
                                        format = item.format,
                                        paletteSeed = item.paletteSeed,
                                        customPaletteId = selectedPaletteId,
                                        coverBytes = null,
                                        coverIdentity = "removed:${selectedPaletteId ?: ""}:$title",
                                        displayMode = CoverDisplayMode.FULL_BOTTOM,
                                        showPinnedBadge = false,
                                        showHiddenBadge = false,
                                        modifier = Modifier.matchParentSize(),
                                    )
                                }
                                else -> {
                                    BookCoverView(
                                        title = title.ifBlank { item.title },
                                        author = authorsText,
                                        format = item.format,
                                        paletteSeed = item.paletteSeed,
                                        customPaletteId = selectedPaletteId,
                                        coverBytes = existingCoverBytes,
                                        coverIdentity = "$coverIdentity:${selectedPaletteId ?: ""}",
                                        displayMode = CoverDisplayMode.FULL_BOTTOM,
                                        showPinnedBadge = false,
                                        showHiddenBadge = false,
                                        modifier = Modifier.matchParentSize(),
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box {
                                Row(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.ink.copy(alpha = 0.08f))
                                        .clickable(enabled = !saving, role = Role.Button) {
                                            coverMenuExpanded = true
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Image,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.metadata_edit_cover),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                    )
                                }
                                BookdockPopupMenu(
                                    expanded = coverMenuExpanded,
                                    onDismissRequest = { coverMenuExpanded = false },
                                ) {
                                    BookdockMenuItem(
                                        text = stringResource(R.string.metadata_pick_photo),
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Image, null, tint = colors.ink, modifier = Modifier.size(17.dp))
                                        },
                                        onClick = {
                                            coverMenuExpanded = false
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                            )
                                        },
                                    )
                                    if (!hasActiveImageCover && !isSharedWork) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.metadata_cover_color),
                                            leadingIcon = {
                                                Icon(Icons.Outlined.Palette, null, tint = colors.ink, modifier = Modifier.size(17.dp))
                                            },
                                            onClick = {
                                                coverMenuExpanded = false
                                                showPalettePicker = !showPalettePicker
                                            },
                                        )
                                    }
                                    if (hasCoverChange) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.metadata_restore_cover),
                                            leadingIcon = {
                                                Icon(Icons.Outlined.Restore, null, tint = colors.ink, modifier = Modifier.size(17.dp))
                                            },
                                            onClick = {
                                                coverMenuExpanded = false
                                                coverChange = BookCoverChange.Unchanged
                                            },
                                        )
                                    } else if (hasExistingCover) {
                                        BookdockMenuItem(
                                            text = stringResource(R.string.metadata_remove_cover),
                                            destructive = true,
                                            leadingIcon = {
                                                Icon(Icons.Outlined.Delete, null, tint = colors.destructive, modifier = Modifier.size(17.dp))
                                            },
                                            onClick = {
                                                coverMenuExpanded = false
                                                coverChange = BookCoverChange.Remove
                                            },
                                        )
                                    }
                                }
                            }

                            LookupSourceMenu(providers, icons, initialLookupProvider, !saving, compact = false) { openLookup(it) }
                        }

                        if (showPalettePicker && !hasActiveImageCover && !isSharedWork) {
                            val activePaletteId = selectedPaletteId
                                ?: MorandiPalette.palette(item.paletteSeed, null).id
                            FlowRow(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.surface)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                MorandiPalette.all.forEach { pal ->
                                    val isSelected = activePaletteId == pal.id
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(pal.background(colors.isDark))
                                            .border(
                                                width = if (isSelected) 2.dp else 0.75.dp,
                                                color = if (isSelected) colors.ink else colors.ink.copy(alpha = 0.16f),
                                                shape = CircleShape,
                                            )
                                            .clickable { selectedPaletteId = pal.id },
                                    )
                                }
                            }
                        }
                    }
                }

                // Basic info section
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(stringResource(R.string.metadata_section_basic))
                    BookdockGroupedCard {
                        EditTextRow(
                            label = stringResource(R.string.metadata_field_title),
                            value = title,
                            placeholder = stringResource(R.string.metadata_required),
                            onValueChange = { title = it },
                            restoreVisible = metadataSource?.takeIf {
                                BookMetadataSourceField.TITLE in allowedSourceFields &&
                                    it.canRestore(BookMetadataSourceField.TITLE, title)
                            } != null,
                            onRestore = {
                                metadataSource?.textValue(BookMetadataSourceField.TITLE)?.let { title = it }
                            },
                        )
                        if (isTitleEmpty) {
                            Text(
                                text = stringResource(R.string.metadata_title_required),
                                fontSize = 12.sp,
                                color = colors.destructive,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        EditTextRow(
                            label = stringResource(R.string.metadata_field_authors),
                            value = authorsText,
                            placeholder = stringResource(R.string.metadata_authors_hint),
                            onValueChange = { authorsText = it },
                            restoreVisible = metadataSource?.takeIf {
                                BookMetadataSourceField.AUTHORS in allowedSourceFields &&
                                    it.canRestore(BookMetadataSourceField.AUTHORS, authorsText)
                            } != null,
                            onRestore = {
                                metadataSource?.textValue(BookMetadataSourceField.AUTHORS)?.let { authorsText = it }
                            },
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.detail_description),
                                    fontSize = 13.5.sp,
                                    color = colors.inkSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isCollectedShared && descriptionOverridden && descriptionText.isNotBlank()) {
                                    Text(
                                        text = stringResource(R.string.metadata_restore_shared_description),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.ink,
                                        modifier = Modifier
                                            .clickable { descriptionText = "" }
                                            .padding(horizontal = 6.dp),
                                    )
                                }
                                if (metadataSource?.takeIf {
                                        BookMetadataSourceField.DESCRIPTION in allowedSourceFields &&
                                            it.canRestore(BookMetadataSourceField.DESCRIPTION, descriptionText)
                                    } != null
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Restore,
                                        contentDescription = stringResource(R.string.metadata_restore_field),
                                        tint = colors.inkSecondary,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clickable {
                                                metadataSource?.textValue(BookMetadataSourceField.DESCRIPTION)
                                                    ?.let { descriptionText = it }
                                            },
                                    )
                                }
                            }
                            BasicTextField(
                                value = descriptionText,
                                onValueChange = { descriptionText = it },
                                textStyle = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp, color = colors.ink),
                                cursorBrush = SolidColor(colors.ink),
                                decorationBox = { inner ->
                                    if (descriptionText.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.metadata_description_hint),
                                            fontSize = 14.5.sp,
                                            color = colors.inkTertiary,
                                        )
                                    }
                                    inner()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (isDescriptionOversized) {
                                Text(
                                    text = stringResource(
                                        R.string.metadata_description_too_long,
                                        METADATA_DESCRIPTION_MAX_LENGTH,
                                        descriptionText.length,
                                    ),
                                    fontSize = 12.sp,
                                    color = colors.destructive,
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel(stringResource(R.string.metadata_section_taxonomy))
                    BookdockGroupedCard {
                        ClassificationRow(stringResource(R.string.metadata_field_category),
                            categoryPath.joinToString(" / ").ifEmpty { stringResource(R.string.directory_uncategorized) }) {
                            focus.clearFocus()
                            activePage = MetadataEditPage.CATEGORY
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                        ClassificationRow(stringResource(R.string.metadata_field_tags),
                            tags.joinToString(" · ").ifEmpty { stringResource(R.string.metadata_no_tags) }) {
                            focus.clearFocus()
                            activePage = MetadataEditPage.TAGS
                        }
                    }
                }

                if (isCollectedShared) {
                    Text(
                        text = stringResource(R.string.metadata_collected_shared_notice),
                        fontSize = 12.5.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                } else {
                    // Publishing info
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel(stringResource(R.string.metadata_section_publishing))
                        BookdockGroupedCard {
                            EditTextRow(
                                label = stringResource(R.string.detail_info_publisher),
                                value = publisher,
                                placeholder = stringResource(R.string.metadata_optional),
                                onValueChange = { publisher = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.PUBLISHER, publisher) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.PUBLISHER)?.let { publisher = it } },
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            EditTextRow(
                                label = stringResource(R.string.detail_metric_published),
                                value = published,
                                placeholder = stringResource(R.string.metadata_published_hint),
                                onValueChange = { published = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.PUBLISHED, published) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.PUBLISHED)?.let { published = it } },
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            EditTextRow(
                                label = stringResource(R.string.detail_metric_language),
                                value = language,
                                placeholder = stringResource(R.string.metadata_language_hint),
                                onValueChange = { language = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.LANGUAGE, language) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.LANGUAGE)?.let { language = it } },
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            EditTextRow(
                                label = "ISBN",
                                value = isbn,
                                placeholder = stringResource(R.string.metadata_optional),
                                onValueChange = { isbn = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.ISBN, isbn) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.ISBN)?.let { isbn = it } },
                            )
                        }
                    }

                    // Series & subjects
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionLabel(stringResource(R.string.metadata_section_series))
                        BookdockGroupedCard {
                            EditTextRow(
                                label = stringResource(R.string.metadata_field_series),
                                value = series,
                                placeholder = stringResource(R.string.metadata_optional),
                                onValueChange = { series = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.SERIES, series) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.SERIES)?.let { series = it } },
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            EditTextRow(
                                label = stringResource(R.string.metadata_field_series_index),
                                value = seriesIndexText,
                                placeholder = stringResource(R.string.metadata_series_index_hint),
                                keyboardType = KeyboardType.Decimal,
                                onValueChange = { seriesIndexText = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.SERIES_INDEX, seriesIndexText) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.SERIES_INDEX)?.let { seriesIndexText = it } },
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = colors.hairline)
                            EditTextRow(
                                label = stringResource(R.string.detail_subjects),
                                value = subjectsText,
                                placeholder = stringResource(R.string.metadata_subjects_hint),
                                onValueChange = { subjectsText = it },
                                restoreVisible = metadataSource?.canRestore(BookMetadataSourceField.SUBJECTS, subjectsText) == true,
                                onRestore = { metadataSource?.textValue(BookMetadataSourceField.SUBJECTS)?.let { subjectsText = it } },
                            )
                        }
                    }
                }

                // Restore all from source
                if (canRestoreAll) {
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !saving) {
                                    val src = metadataSource ?: return@clickable
                                    allowedSourceFields.forEach { f -> setDraftValue(f, src.textValue(f)) }
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Restore,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (metadataSource?.isShared == true) R.string.metadata_restore_all_shared
                                    else R.string.metadata_restore_all_file,
                                ),
                                fontSize = 15.sp,
                                color = colors.ink,
                            )
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage.orEmpty(),
                        fontSize = 13.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    lookupProvider?.let { provider ->
        BookMetadataLookupSheet(
            initialQuery = title.ifBlank { item.title },
            initialProvider = provider,
            initialWeReadScope = initialLookupWeReadScope,
            initialReplaceExisting = initialLookupReplaceExisting,
            initialApplyCover = initialLookupApplyCover,
            currentDraft = MetadataLookupDraft(
                title = title,
                authors = splitList(authorsText),
                description = descriptionText,
                categoryPath = categoryPath,
                tags = tags,
                publisher = publisher,
                published = published,
                language = language,
                isbn = isbn,
                series = series,
                seriesIndex = seriesIndexText,
                subjects = splitList(subjectsText),
                hasCover = hasActiveImageCover,
            ),
            limited = isCollectedShared,
            providers = providers,
            icons = icons,
            onSearch = onSearchMetadata,
            formatLookupError = formatLookupError,
            onFetchDetail = onFetchMetadataDetail,
            onFetchCover = onFetchMetadataCover,
            onPrefsChanged = onLookupPrefsChanged,
            onApply = ::applyLookup,
            onDismiss = { lookupProvider = null },
        )
    }

    if (confirmingDiscard) {
        BookdockDialog(
            onDismissRequest = { confirmingDiscard = false },
            title = stringResource(R.string.metadata_discard_title),
            message = stringResource(R.string.metadata_discard_message),
        ) {
            BookdockDialogAction(
                text = stringResource(R.string.metadata_discard_action),
                destructive = true,
                onClick = {
                    confirmingDiscard = false
                    onDismiss()
                },
            )
            BookdockMenuDivider()
            BookdockDialogAction(
                text = stringResource(R.string.metadata_keep_editing),
                onClick = { confirmingDiscard = false },
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = BookdockTheme.colors.inkSecondary,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun EditTextRow(
    label: String,
    value: String,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    restoreVisible: Boolean = false,
    onRestore: () -> Unit = {},
    onValueChange: (String) -> Unit,
) {
    val colors = BookdockTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            color = colors.ink,
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                textStyle = TextStyle(
                    fontSize = 15.sp,
                    color = colors.ink,
                    textAlign = TextAlign.End,
                ),
                cursorBrush = SolidColor(colors.ink),
                decorationBox = { inner ->
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 14.5.sp,
                            color = colors.inkTertiary,
                            textAlign = TextAlign.End,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    inner()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (restoreVisible) {
            Icon(
                imageVector = Icons.Outlined.Restore,
                contentDescription = stringResource(R.string.metadata_restore_field),
                tint = colors.inkSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(onClick = onRestore),
            )
        }
    }
}

@Composable
private fun ClassificationRow(label: String, value: String, select: () -> Unit) {
    val colors = BookdockTheme.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = select)
        .padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 15.sp, color = colors.ink)
        Text(value, Modifier.weight(1f).padding(horizontal = 10.dp), fontSize = 15.sp, textAlign = TextAlign.End,
            color = colors.inkSecondary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(16.dp), tint = colors.inkTertiary)
    }
}

@Composable
private fun LookupSourceMenu(
    providers: List<MetadataLookupProvider>,
    icons: Map<String, ByteArray>,
    previous: String?,
    enabled: Boolean,
    compact: Boolean,
    select: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = BookdockTheme.colors
    val label = stringResource(R.string.metadata_lookup_title)
    Box {
        Row(
            Modifier.clip(CircleShape).background(if (compact) Color.Transparent else colors.ink.copy(alpha = 0.08f))
                .clickable(enabled = enabled, role = Role.Button) { expanded = true }
                .padding(if (compact) 12.dp else 9.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.AutoAwesome, if (compact) label else null, Modifier.size(if (compact) 19.dp else 15.dp), tint = colors.ink)
            if (!compact) {
                Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(14.dp), tint = colors.inkSecondary)
            }
        }
        BookdockPopupMenu(expanded, { expanded = false }) {
            if (providers.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
            providers.forEach { option ->
                BookdockMenuItem(text = option.label, selected = previous == option.id,
                    leadingIcon = { ProviderIcon(option.id, icons[option.id], Modifier.size(18.dp)) },
                    onClick = { expanded = false; select(option.id) })
            }
        }
    }
}

@Composable
internal fun ProviderIcon(id: String, bytes: ByteArray?, modifier: Modifier) {
    val drawable = when (id) {
        "douban" -> R.drawable.metadata_douban
        "weread" -> R.drawable.metadata_weread
        "qidian" -> R.drawable.metadata_qidian
        "googlebooks" -> R.drawable.metadata_googlebooks
        "openlibrary" -> R.drawable.metadata_openlibrary
        "bangumi" -> R.drawable.metadata_bangumi
        else -> null
    }
    val clipped = modifier.clip(RoundedCornerShape(3.dp))
    when {
        drawable != null -> Image(androidx.compose.ui.res.painterResource(drawable), null, clipped)
        bytes != null -> coil3.compose.AsyncImage(bytes, null, clipped)
        else -> Icon(Icons.Outlined.AutoAwesome, null, clipped)
    }
}
