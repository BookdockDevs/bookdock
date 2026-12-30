package app.bookdock.android.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.bookdock.android.R
import app.bookdock.android.model.ServerCategory
import app.bookdock.android.model.ServerShelf
import app.bookdock.android.model.ServerTag
import app.bookdock.android.ui.components.BookdockGroupedCard
import app.bookdock.android.ui.components.BookdockInsetDivider
import app.bookdock.android.ui.components.BookdockMenuItem
import app.bookdock.android.ui.components.BookdockPickerChevron
import app.bookdock.android.ui.components.BookdockPopupMenu
import app.bookdock.android.ui.components.BookdockSheet
import app.bookdock.android.ui.theme.BookdockTheme
import kotlinx.coroutines.launch

sealed interface BatchShelfOption {
    data object Unchanged : BatchShelfOption
    data object Clear : BatchShelfOption
    data class Id(val id: String, val name: String) : BatchShelfOption
}

sealed interface BatchCategoryOption {
    data object Unchanged : BatchCategoryOption
    data object Clear : BatchCategoryOption
    data class Existing(val path: List<String>) : BatchCategoryOption
    data object Custom : BatchCategoryOption
}

/**
 * Mirrors iOS `BatchOrganizeBooksSheet` for applying shelf, category, and tag edits across selected books.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatchOrganizeBooksSheet(
    shelves: List<ServerShelf>,
    categories: List<ServerCategory>,
    tags: List<ServerTag>,
    onApply: suspend (
        shelfChanged: Boolean,
        shelfId: String?,
        categoryChanged: Boolean,
        categoryPath: List<String>?,
        addTags: List<String>,
        removeTags: List<String>,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BookdockTheme.colors
    val scope = rememberCoroutineScope()

    var shelfOption by remember { mutableStateOf<BatchShelfOption>(BatchShelfOption.Unchanged) }
    var categoryOption by remember { mutableStateOf<BatchCategoryOption>(BatchCategoryOption.Unchanged) }
    var customCategoryText by remember { mutableStateOf("") }
    var newTagText by remember { mutableStateOf("") }
    val addTags = remember { mutableStateListOf<String>() }
    val removeTags = remember { mutableStateListOf<String>() }
    var shelfMenuExpanded by remember { mutableStateOf(false) }
    var categoryMenuExpanded by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    val parsedCustomCategory = customCategoryText
        .split("/")
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    val hasAnyChange = shelfOption != BatchShelfOption.Unchanged ||
        (categoryOption != BatchCategoryOption.Unchanged && (categoryOption != BatchCategoryOption.Custom || parsedCustomCategory.isNotEmpty())) ||
        addTags.isNotEmpty() ||
        removeTags.isNotEmpty()

    fun addTag(tag: String) {
        val t = tag.trim()
        if (t.isEmpty()) return
        if (t !in addTags) addTags.add(t)
        removeTags.remove(t)
    }

    BookdockSheet(
        onDismissRequest = { if (!saving) onDismiss() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    fontSize = 15.sp,
                    color = if (saving) colors.inkTertiary else colors.inkSecondary,
                    modifier = Modifier.clickable(enabled = !saving, onClick = onDismiss),
                )
                Text(
                    text = stringResource(R.string.batch_organize_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Text(
                    text = stringResource(R.string.batch_organize_apply),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hasAnyChange && !saving) colors.ink else colors.inkTertiary,
                    modifier = Modifier.clickable(enabled = hasAnyChange && !saving) {
                        saving = true
                        scope.launch {
                            val shelfChanged = shelfOption != BatchShelfOption.Unchanged
                            val shelfId = (shelfOption as? BatchShelfOption.Id)?.id
                            val categoryChanged = when (categoryOption) {
                                BatchCategoryOption.Unchanged -> false
                                BatchCategoryOption.Clear -> true
                                is BatchCategoryOption.Existing -> true
                                BatchCategoryOption.Custom -> parsedCustomCategory.isNotEmpty()
                            }
                            val categoryPath = when (val c = categoryOption) {
                                BatchCategoryOption.Clear -> null
                                is BatchCategoryOption.Existing -> c.path
                                BatchCategoryOption.Custom -> parsedCustomCategory.takeIf { it.isNotEmpty() }
                                BatchCategoryOption.Unchanged -> null
                            }
                            onApply(
                                shelfChanged,
                                shelfId,
                                categoryChanged,
                                categoryPath,
                                addTags.toList(),
                                removeTags.toList(),
                            )
                            saving = false
                            onDismiss()
                        }
                    },
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BookdockGroupedCard {
                    // Shelf picker row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { shelfMenuExpanded = true }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.directory_kind_shelf), fontSize = 14.5.sp, color = colors.ink)
                        Box {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = when (val s = shelfOption) {
                                        BatchShelfOption.Unchanged -> stringResource(R.string.batch_organize_unchanged)
                                        BatchShelfOption.Clear -> stringResource(R.string.batch_organize_clear_shelf)
                                        is BatchShelfOption.Id -> s.name
                                    },
                                    fontSize = 13.5.sp,
                                    color = colors.inkSecondary,
                                )
                                BookdockPickerChevron()
                            }
                            BookdockPopupMenu(expanded = shelfMenuExpanded, onDismissRequest = { shelfMenuExpanded = false }) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.batch_organize_unchanged),
                                    selected = shelfOption == BatchShelfOption.Unchanged,
                                    onClick = { shelfOption = BatchShelfOption.Unchanged; shelfMenuExpanded = false },
                                )
                                BookdockMenuItem(
                                    text = stringResource(R.string.batch_organize_clear_shelf),
                                    selected = shelfOption == BatchShelfOption.Clear,
                                    onClick = { shelfOption = BatchShelfOption.Clear; shelfMenuExpanded = false },
                                )
                                shelves.forEach { shelf ->
                                    BookdockMenuItem(
                                        text = shelf.name,
                                        selected = (shelfOption as? BatchShelfOption.Id)?.id == shelf.id,
                                        onClick = { shelfOption = BatchShelfOption.Id(shelf.id, shelf.name); shelfMenuExpanded = false },
                                    )
                                }
                            }
                        }
                    }

                    BookdockInsetDivider(startIndent = 14.dp)

                    // Category picker row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { categoryMenuExpanded = true }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(R.string.directory_kind_category), fontSize = 14.5.sp, color = colors.ink)
                        Box {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = when (val c = categoryOption) {
                                        BatchCategoryOption.Unchanged -> stringResource(R.string.batch_organize_unchanged)
                                        BatchCategoryOption.Clear -> stringResource(R.string.batch_organize_clear_category)
                                        is BatchCategoryOption.Existing -> c.path.joinToString(" / ")
                                        BatchCategoryOption.Custom -> stringResource(R.string.batch_organize_custom_category)
                                    },
                                    fontSize = 13.5.sp,
                                    color = colors.inkSecondary,
                                )
                                BookdockPickerChevron()
                            }
                            BookdockPopupMenu(expanded = categoryMenuExpanded, onDismissRequest = { categoryMenuExpanded = false }) {
                                BookdockMenuItem(
                                    text = stringResource(R.string.batch_organize_unchanged),
                                    selected = categoryOption == BatchCategoryOption.Unchanged,
                                    onClick = { categoryOption = BatchCategoryOption.Unchanged; categoryMenuExpanded = false },
                                )
                                BookdockMenuItem(
                                    text = stringResource(R.string.batch_organize_clear_category),
                                    selected = categoryOption == BatchCategoryOption.Clear,
                                    onClick = { categoryOption = BatchCategoryOption.Clear; categoryMenuExpanded = false },
                                )
                                categories.forEach { cat ->
                                    BookdockMenuItem(
                                        text = cat.path.joinToString(" / "),
                                        selected = (categoryOption as? BatchCategoryOption.Existing)?.path == cat.path,
                                        onClick = { categoryOption = BatchCategoryOption.Existing(cat.path); categoryMenuExpanded = false },
                                    )
                                }
                                BookdockMenuItem(
                                    text = stringResource(R.string.batch_organize_custom_category),
                                    selected = categoryOption == BatchCategoryOption.Custom,
                                    onClick = { categoryOption = BatchCategoryOption.Custom; categoryMenuExpanded = false },
                                )
                            }
                        }
                    }

                    if (categoryOption == BatchCategoryOption.Custom) {
                        BookdockInsetDivider(startIndent = 14.dp)
                        OutlinedTextField(
                            value = customCategoryText,
                            onValueChange = { customCategoryText = it },
                            placeholder = { Text(stringResource(R.string.batch_organize_custom_category_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }

                // Add tags
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.batch_organize_add_tags),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.inkSecondary,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                    BookdockGroupedCard {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = newTagText,
                                    onValueChange = { newTagText = it },
                                    placeholder = { Text(stringResource(R.string.batch_organize_tag_hint)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = stringResource(R.string.directory_add),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (newTagText.trim().isNotEmpty()) colors.ink else colors.inkTertiary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceMuted)
                                        .clickable(enabled = newTagText.trim().isNotEmpty()) {
                                            addTag(newTagText)
                                            newTagText = ""
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                            }
                            if (addTags.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    addTags.forEach { tag ->
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(colors.ink)
                                                .clickable { addTags.remove(tag) }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(tag, fontSize = 12.sp, color = colors.canvas)
                                            Icon(Icons.Outlined.Close, null, tint = colors.canvas, modifier = Modifier.size(12.dp))
                                        }
                                    }
                                }
                            }
                            val suggestions = tags.map { it.name }.filter { it !in addTags }
                            if (suggestions.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    suggestions.forEach { tag ->
                                        Text(
                                            text = tag,
                                            fontSize = 12.sp,
                                            color = colors.ink,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(colors.surfaceMuted)
                                                .clickable { addTag(tag) }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Remove tags
                val removable = tags.map { it.name }.filter { it !in addTags }
                if (removable.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.batch_organize_remove_tags),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.inkSecondary,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                        BookdockGroupedCard {
                            FlowRow(
                                modifier = Modifier.padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                removable.forEach { tag ->
                                    val selected = tag in removeTags
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (selected) colors.destructive.copy(alpha = 0.14f) else colors.surfaceMuted)
                                            .clickable {
                                                if (selected) removeTags.remove(tag) else removeTags.add(tag)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = tag,
                                            fontSize = 12.sp,
                                            color = if (selected) colors.destructive else colors.ink,
                                        )
                                        if (selected) {
                                            Icon(Icons.Outlined.Check, null, tint = colors.destructive, modifier = Modifier.size(12.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }
}
