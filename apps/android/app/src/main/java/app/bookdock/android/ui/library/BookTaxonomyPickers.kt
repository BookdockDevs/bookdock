package app.bookdock.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerTag
import app.bookdock.android.ui.components.BookdockDialog
import app.bookdock.android.ui.components.BookdockDialogAction
import app.bookdock.android.ui.components.BookdockDialogTextField
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockMenuDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockShapeTokens
import app.bookdock.android.ui.theme.BookdockTheme

internal const val TAXONOMY_MAX_NAME_LENGTH = 100
internal const val TAXONOMY_MAX_CATEGORY_DEPTH = 2
private val TAG_SEPARATOR_REGEX = Regex("[,，、;；]")

/**
 * Parses a user-typed category path separated by "/".
 * Returns null if blank, exceeds two levels, or any segment exceeds 100 characters.
 */
internal fun parseCustomCategoryPath(query: String): List<String>? {
    val parts = query
        .split('/')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    if (parts.isEmpty() || parts.size > TAXONOMY_MAX_CATEGORY_DEPTH) return null
    if (parts.any { it.length > TAXONOMY_MAX_NAME_LENGTH }) return null
    return parts
}

/**
 * Returns true when the user entered non-blank text in the category search bar
 * that cannot be used as a valid 1- or 2-level category path.
 */
internal fun isInvalidCustomCategoryPath(query: String): Boolean {
    val parts = query.split('/').map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return false
    return parts.size > TAXONOMY_MAX_CATEGORY_DEPTH || parts.any { it.length > TAXONOMY_MAX_NAME_LENGTH }
}

internal fun isCategoryPathExactMatch(
    categories: List<ServerCategory>,
    path: List<String>,
): Boolean = categories.any { it.path == path }

/**
 * Orders categories with every level-1 parent immediately followed by its level-2 children,
 * preserving the caller's relative sort order within each group.
 */
internal fun orderCategoryTree(categories: List<ServerCategory>): List<ServerCategory> {
    val childrenByParent = categories
        .filter { it.path.size == 2 }
        .groupBy { it.path[0] }
    val roots = categories.filter { it.path.size == 1 }
    val ordered = mutableListOf<ServerCategory>()
    val visited = mutableSetOf<List<String>>()
    for (root in roots) {
        if (visited.add(root.path)) ordered.add(root)
        for (child in childrenByParent[root.path[0]].orEmpty()) {
            if (visited.add(child.path)) ordered.add(child)
        }
    }
    for (item in categories) {
        if (visited.add(item.path)) ordered.add(item)
    }
    return ordered
}

internal fun filterDraftCategories(
    categories: List<ServerCategory>,
    query: String,
): List<ServerCategory> {
    val trimmed = query.trim().lowercase()
    if (trimmed.isEmpty()) return categories
    return categories.filter {
        it.name.lowercase().contains(trimmed) ||
            it.path.joinToString(" / ").lowercase().contains(trimmed)
    }
}

internal fun validateCategoryName(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > TAXONOMY_MAX_NAME_LENGTH) return null
    return trimmed
}

/**
 * Splits a tag input string on Chinese/English commas, enumeration commas, and semicolons.
 */
internal fun splitDraftTags(raw: String): List<String> = raw
    .split(TAG_SEPARATOR_REGEX)
    .map { it.trim() }
    .filter { it.isNotEmpty() }

internal fun hasOversizedTag(parts: List<String>): Boolean =
    parts.any { it.length > TAXONOMY_MAX_NAME_LENGTH }

/**
 * Appends new non-blank, valid tags not already present, preserving existing order.
 */
internal fun mergeDraftTags(
    existing: List<String>,
    additions: List<String>,
): List<String> {
    val result = existing.toMutableList()
    val seen = existing.toMutableSet()
    for (raw in additions) {
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length > TAXONOMY_MAX_NAME_LENGTH) continue
        if (seen.add(clean)) result.add(clean)
    }
    return result
}

/**
 * Selected tags come first, followed by deduplicated available directory tags.
 */
internal fun buildAvailableDraftTags(
    selectedTags: List<String>,
    availableTags: List<ServerTag>,
): List<String> {
    val result = mutableListOf<String>()
    val seen = mutableSetOf<String>()
    for (name in selectedTags) {
        if (seen.add(name)) result.add(name)
    }
    for (tag in availableTags) {
        if (seen.add(tag.name)) result.add(tag.name)
    }
    return result
}

@Composable
internal fun TaxonomyPickerHeader(
    title: String,
    backLabel: String,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                contentDescription = backLabel,
                tint = colors.ink,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = backLabel,
                fontSize = 15.sp,
                color = colors.ink,
                maxLines = 1,
            )
        }
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 84.dp),
        )
    }
}

@Composable
internal fun BookCategoryDraftPickerPage(
    categoryPath: List<String>,
    categories: List<ServerCategory>,
    loading: Boolean,
    errorMessage: String?,
    onRetry: (() -> Unit)?,
    onSelectCategory: (List<String>) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var query by remember { mutableStateOf("") }
    var creatingCategory by remember { mutableStateOf(false) }

    val orderedCategories = remember(categories) { orderCategoryTree(categories) }
    val filteredCategories = remember(orderedCategories, query) {
        filterDraftCategories(orderedCategories, query)
    }
    val customPath = remember(query) { parseCustomCategoryPath(query) }
    val invalidCustomPath = remember(query) { isInvalidCustomCategoryPath(query) }
    val exactMatchExists = remember(orderedCategories, customPath) {
        customPath == null || isCategoryPathExactMatch(orderedCategories, customPath)
    }
    val parentOptions = remember(orderedCategories) {
        orderedCategories.filter { it.path.size == 1 }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TaxonomyPickerHeader(
            title = stringResource(R.string.directory_kind_category),
            backLabel = stringResource(R.string.action_back),
            onBack = onBack,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Search / custom path input bar matching iOS .searchable
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(BookdockShapeTokens.control)
                    .background(colors.ink.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (customPath != null && !exactMatchExists) {
                                    onSelectCategory(customPath)
                                }
                            },
                        ),
                        textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                        cursorBrush = SolidColor(colors.ink),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.directory_path_prompt),
                                    fontSize = 15.sp,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    val clearLabel = stringResource(R.string.action_clear)
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = clearLabel,
                        tint = colors.inkTertiary,
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { query = "" }
                            .semantics { contentDescription = clearLabel },
                    )
                }
            }

            if (loading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.inkSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.loading),
                        fontSize = 13.5.sp,
                        color = colors.inkSecondary,
                    )
                }
            } else if (!errorMessage.isNullOrBlank()) {
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = onRetry != null) { onRetry?.invoke() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = errorMessage,
                            fontSize = 13.5.sp,
                            color = colors.destructive,
                            modifier = Modifier.weight(1f),
                        )
                        if (onRetry != null) {
                            Text(
                                text = stringResource(R.string.action_retry),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                    }
                }
            }

            // Clear category section
            if (categoryPath.isNotEmpty()) {
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onSelectCategory(emptyList()) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Cancel,
                            contentDescription = null,
                            tint = colors.destructive,
                            modifier = Modifier.size(19.dp),
                        )
                        Text(
                            text = stringResource(R.string.directory_clear_category),
                            fontSize = 15.sp,
                            color = colors.destructive,
                        )
                    }
                }
            }

            // Custom path section
            if (customPath != null && !exactMatchExists) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BookdockGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { onSelectCategory(customPath) }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddCircleOutline,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(19.dp),
                            )
                            Text(
                                text = stringResource(R.string.directory_use_path, customPath.joinToString(" / ")),
                                fontSize = 15.sp,
                                color = colors.ink,
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.directory_use_path_footer),
                        fontSize = 12.sp,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            } else if (invalidCustomPath) {
                Text(
                    text = stringResource(R.string.metadata_invalid_classification),
                    fontSize = 12.sp,
                    color = colors.destructive,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            // Existing categories section
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.directory_existing_categories),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                BookdockGroupedCard {
                    if (filteredCategories.isEmpty()) {
                        Text(
                            text = stringResource(R.string.directory_category_empty_hint),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                        )
                    } else {
                        filteredCategories.forEachIndexed { index, category ->
                            val isSecondLevel = category.path.size > 1
                            val isSelected = categoryPath == category.path
                            if (index > 0) {
                                HorizontalDivider(
                                    color = colors.hairline,
                                    modifier = Modifier.padding(start = if (isSecondLevel) 58.dp else 42.dp),
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { onSelectCategory(category.path) }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = if (isSecondLevel) 16.dp else 0.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isSecondLevel) Icons.Outlined.Folder else Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = if (isSecondLevel) colors.inkSecondary else colors.ink,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    Text(
                                        text = category.name,
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isSelected) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // New category entry section
            BookdockGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { creatingCategory = true }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = colors.ink,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = stringResource(R.string.directory_new_category),
                        fontSize = 15.sp,
                        color = colors.ink,
                    )
                }
            }
        }
    }

    if (creatingCategory) {
        DirectoryValueEditorDialog(
            title = stringResource(R.string.directory_new_category),
            fieldLabel = stringResource(R.string.directory_category_name),
            parentOptions = parentOptions,
            indicatesSave = false,
            onDismiss = { creatingCategory = false },
            onConfirm = { name, parent ->
                creatingCategory = false
                val nextPath = parent.orEmpty() + name
                onSelectCategory(nextPath)
            },
        )
    }
}

@Composable
internal fun DirectoryValueEditorDialog(
    title: String,
    fieldLabel: String,
    parentOptions: List<ServerCategory>?,
    indicatesSave: Boolean = true,
    initialName: String = "",
    initialParent: List<String>? = null,
    onDismiss: () -> Unit,
    onConfirm: (name: String, parent: List<String>?) -> Unit,
) {
    val colors = BookdockTheme.colors
    var name by remember { mutableStateOf(initialName) }
    var parent by remember { mutableStateOf(initialParent) }
    var showParentMenu by remember { mutableStateOf(false) }

    val trimmedName = name.trim()
    val isTooLong = trimmedName.length > TAXONOMY_MAX_NAME_LENGTH
    val canConfirm = trimmedName.isNotEmpty() && !isTooLong

    BookdockDialog(
        onDismissRequest = onDismiss,
        title = title,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            BookdockDialogTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = fieldLabel,
                autoFocus = true,
            )

            if (parentOptions != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(BookdockShapeTokens.control)
                        .background(colors.ink.copy(alpha = 0.05f))
                        .clickable(role = Role.Button) { showParentMenu = true }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.directory_parent_category),
                        fontSize = 14.5.sp,
                        color = colors.ink,
                    )
                    // Anchor popup menu directly to the right-side value trigger so it aligns cleanly underneath.
                    Box {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = parent?.lastOrNull() ?: stringResource(R.string.directory_parent_top_level),
                                fontSize = 14.5.sp,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.Outlined.UnfoldMore,
                                contentDescription = null,
                                tint = colors.inkTertiary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        BookdockPopupMenu(
                            expanded = showParentMenu,
                            onDismissRequest = { showParentMenu = false },
                        ) {
                            BookdockMenuItem(
                                text = stringResource(R.string.directory_parent_top_level),
                                selected = parent == null,
                                onClick = {
                                    parent = null
                                    showParentMenu = false
                                },
                            )
                            parentOptions.forEach { option ->
                                BookdockMenuItem(
                                    text = option.name,
                                    selected = parent == option.path,
                                    onClick = {
                                        parent = option.path
                                        showParentMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (isTooLong) {
                Text(
                    text = stringResource(R.string.directory_name_max_length),
                    fontSize = 12.sp,
                    color = colors.destructive,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                )
            }
        }
        BookdockMenuDivider()
        BookdockDialogAction(
            text = stringResource(if (indicatesSave) R.string.action_save else R.string.directory_select),
            enabled = canConfirm,
            emphasized = true,
            onClick = {
                val valid = validateCategoryName(name) ?: return@BookdockDialogAction
                onConfirm(valid, parent)
            },
        )
        BookdockMenuDivider()
        BookdockDialogAction(
            text = stringResource(R.string.action_cancel),
            onClick = onDismiss,
        )
    }
}

@Composable
internal fun BookTagDraftPickerPage(
    selectedTags: List<String>,
    availableTags: List<ServerTag>,
    loading: Boolean,
    errorMessage: String?,
    onRetry: (() -> Unit)?,
    pendingInput: String,
    onPendingInputChange: (String) -> Unit,
    onTagsChange: (List<String>) -> Unit,
    onBack: () -> Unit,
) {
    val colors = BookdockTheme.colors
    var inputError by remember { mutableStateOf<String?>(null) }
    val tooLongErrorText = stringResource(R.string.directory_name_max_length)

    val allAvailableTags = remember(selectedTags, availableTags) {
        buildAvailableDraftTags(selectedTags, availableTags)
    }

    fun addTagsFromInput() {
        val parts = splitDraftTags(pendingInput)
        if (parts.isEmpty()) {
            inputError = null
            onPendingInputChange("")
            return
        }
        if (hasOversizedTag(parts)) {
            inputError = tooLongErrorText
            return
        }
        inputError = null
        onTagsChange(mergeDraftTags(selectedTags, parts))
        onPendingInputChange("")
    }

    fun toggleTag(name: String) {
        val next = if (name in selectedTags) {
            selectedTags.filterNot { it == name }
        } else {
            selectedTags + name
        }
        onTagsChange(next)
    }

    val canAdd = pendingInput.trim().isNotEmpty()

    Column(modifier = Modifier.fillMaxSize()) {
        TaxonomyPickerHeader(
            title = stringResource(R.string.directory_kind_tag),
            backLabel = stringResource(R.string.action_back),
            onBack = {
                addTagsFromInput()
                onBack()
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Add tags section
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.directory_add_tags),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            BasicTextField(
                                value = pendingInput,
                                onValueChange = {
                                    onPendingInputChange(it)
                                    if (inputError != null) inputError = null
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { addTagsFromInput() }),
                                textStyle = TextStyle(fontSize = 15.sp, color = colors.ink),
                                cursorBrush = SolidColor(colors.ink),
                                decorationBox = { inner ->
                                    if (pendingInput.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.directory_tag_prompt),
                                            fontSize = 15.sp,
                                            color = colors.inkTertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    inner()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text(
                            text = stringResource(R.string.directory_add),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (canAdd) colors.ink else colors.inkTertiary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = canAdd, role = Role.Button) { addTagsFromInput() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (inputError != null) {
                    Text(
                        text = inputError.orEmpty(),
                        fontSize = 12.sp,
                        color = colors.destructive,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            if (loading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.inkSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.loading),
                        fontSize = 13.5.sp,
                        color = colors.inkSecondary,
                    )
                }
            } else if (!errorMessage.isNullOrBlank()) {
                BookdockGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = onRetry != null) { onRetry?.invoke() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = errorMessage,
                            fontSize = 13.5.sp,
                            color = colors.destructive,
                            modifier = Modifier.weight(1f),
                        )
                        if (onRetry != null) {
                            Text(
                                text = stringResource(R.string.action_retry),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                    }
                }
            }

            // All tags section
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.directory_all_tags),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                BookdockGroupedCard {
                    if (allAvailableTags.isEmpty()) {
                        Text(
                            text = stringResource(R.string.directory_tag_empty_hint),
                            fontSize = 14.sp,
                            color = colors.inkSecondary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                        )
                    } else {
                        allAvailableTags.forEachIndexed { index, tag ->
                            val isSelected = tag in selectedTags
                            if (index > 0) {
                                HorizontalDivider(
                                    color = colors.hairline,
                                    modifier = Modifier.padding(start = 42.dp),
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { toggleTag(tag) }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Label,
                                        contentDescription = null,
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    Text(
                                        text = tag,
                                        fontSize = 15.sp,
                                        color = colors.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (isSelected) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.Check,
                                        contentDescription = null,
                                        tint = colors.ink,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
