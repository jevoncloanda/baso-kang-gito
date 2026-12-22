package id.basokanggito.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import id.basokanggito.app.R
import id.basokanggito.app.data.PosMenuItem

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PosMenuScreen(
    items: List<PosMenuItem>,
    error: String,
    saving: Boolean,
    onBack: () -> Unit,
    onSaveItem: (id: String?, name: String, price: Long, category: String, isAvailable: Boolean, active: Boolean, expectedVersion: Int, onDone: () -> Unit) -> Unit,
    onToggleAvailability: (String, Boolean) -> Unit,
    onReorder: (List<String>) -> Unit,
    onClearError: () -> Unit,
    conflicts: Set<String> = emptySet(),
    onReview: (String) -> Unit = {},
) {
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingVersion by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var priceText by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var isAvailable by rememberSaveable { mutableStateOf(true) }
    var archived by rememberSaveable { mutableStateOf(false) }
    var attempted by rememberSaveable { mutableStateOf(false) }

    fun openEditor(item: PosMenuItem?) {
        onClearError()
        editingId = item?.id
        editingVersion = item?.version ?: 0
        name = item?.name.orEmpty()
        priceText = item?.price?.toString().orEmpty()
        category = item?.category.orEmpty()
        isAvailable = item?.isAvailable ?: true
        archived = item?.let { !it.active } ?: false
        attempted = false
        editorOpen = true
    }

    val existingCategories = remember(items) {
        items.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    val activeItems = remember(items) { items.filter { it.active } }
    val visibleItems = remember(items, showArchived) {
        if (showArchived) items else items.filter { it.active }
    }

    BackHandler(enabled = !saving) {
        if (editorOpen) {
            editorOpen = false
            onClearError()
        } else {
            onBack()
        }
    }

    UtilityPage(R.string.pos_menu_title, onBack = onBack, backEnabled = !saving) {
        Button(
            onClick = { openEditor(null) },
            enabled = !saving,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pos-menu-add"),
        ) {
            AppIcon(R.drawable.ic_add)
            Spacer(Modifier.width(Space.small))
            Text(stringResource(R.string.pos_menu_add))
        }

        if (items.any { !it.active }) {
            FilterChip(
                selected = showArchived,
                onClick = { showArchived = !showArchived },
                label = { Text(stringResource(R.string.pos_menu_show_archived)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }

        if (error.isNotEmpty() && !editorOpen) {
            Text(
                error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        items.filter { it.id in conflicts }.forEach { item ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.conflict_hint), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { onReview(item.id) }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.use_server))
                }
            }
        }
        if (visibleItems.isEmpty()) {
            LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(Space.large), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                    IconBadge(R.drawable.ic_pos)
                    Text(stringResource(R.string.pos_menu_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.small)) {
                visibleItems.forEach { item ->
                    val activeIndex = activeItems.indexOfFirst { it.id == item.id }
                    LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Space.small),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (!item.active || !item.isAvailable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(Space.tiny),
                                        verticalArrangement = Arrangement.spacedBy(Space.tiny),
                                    ) {
                                        val (badgeLabel, badgeTone) = when {
                                            !item.active -> R.string.pos_menu_archived to StatusTone.Voided
                                            item.isAvailable -> R.string.pos_menu_available to StatusTone.Paid
                                            else -> R.string.pos_menu_unavailable to StatusTone.Unpaid
                                        }
                                        StatusBadge(stringResource(badgeLabel), badgeTone)
                                        if (item.category.isNotBlank()) {
                                            StatusBadge(item.category, StatusTone.Voided)
                                        }
                                    }
                                }
                                AmountText(
                                    amount = item.price,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (!item.active || !item.isAvailable) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Space.small),
                                verticalArrangement = Arrangement.spacedBy(Space.tiny),
                            ) {
                                if (item.active) {
                                    TextButton(
                                        onClick = { onToggleAvailability(item.id, !item.isAvailable) },
                                        enabled = !saving,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(stringResource(if (item.isAvailable) R.string.pos_menu_unavailable else R.string.pos_menu_available))
                                    }
                                    if (activeIndex > 0) {
                                        TextButton(
                                            onClick = {
                                                val reordered = activeItems.map { it.id }.toMutableList()
                                                val moved = reordered.removeAt(activeIndex)
                                                reordered.add(activeIndex - 1, moved)
                                                onReorder(reordered)
                                            },
                                            enabled = !saving,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text(stringResource(R.string.pos_menu_move_up)) }
                                    }
                                    if (activeIndex in 0 until activeItems.lastIndex) {
                                        TextButton(
                                            onClick = {
                                                val reordered = activeItems.map { it.id }.toMutableList()
                                                val moved = reordered.removeAt(activeIndex)
                                                reordered.add(activeIndex + 1, moved)
                                                onReorder(reordered)
                                            },
                                            enabled = !saving,
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) { Text(stringResource(R.string.pos_menu_move_down)) }
                                    }
                                }
                                TextButton(
                                    onClick = { openEditor(item) },
                                    enabled = !saving,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.edit_short)) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editorOpen) {
        val parsedPrice = positiveAmount(priceText)
        val validName = name.trim().length in 1..100
        AlertDialog(
            onDismissRequest = { if (!saving) { editorOpen = false; onClearError() } },
            shape = MaterialTheme.shapes.large,
            title = { Text(stringResource(if (editingId == null) R.string.pos_menu_add else R.string.pos_menu_edit)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Space.small),
                ) {
                    EntryInput(
                        label = stringResource(R.string.pos_menu_name),
                        value = name,
                        onChange = { name = it },
                        error = if (attempted && !validName) stringResource(R.string.pos_menu_name_error) else null,
                    )
                    EntryInput(
                        label = stringResource(R.string.pos_menu_price),
                        value = priceText,
                        onChange = { priceText = it },
                        money = true,
                        error = if (attempted && parsedPrice == null) stringResource(R.string.amount_error) else null,
                    )
                    if (existingCategories.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(Space.small),
                            verticalArrangement = Arrangement.spacedBy(Space.tiny),
                        ) {
                            existingCategories.forEach { cat ->
                                val selected = category.trim().equals(cat, ignoreCase = true)
                                FilterChip(
                                    selected = selected,
                                    onClick = { category = if (selected) "" else cat },
                                    enabled = !saving,
                                    label = { Text(cat) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                    }
                    EntryInput(
                        label = stringResource(R.string.pos_menu_category),
                        value = category,
                        onChange = { category = it.take(50) },
                        imeAction = ImeAction.Done,
                    )
                    FilterChip(
                        selected = isAvailable,
                        onClick = { isAvailable = !isAvailable },
                        enabled = !saving,
                        label = { Text(stringResource(R.string.pos_menu_toggle_available)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    if (editingId != null) {
                        FilterChip(
                            selected = archived,
                            onClick = { archived = !archived },
                            enabled = !saving,
                            label = { Text(stringResource(R.string.pos_menu_archive)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                    if (error.isNotEmpty()) {
                        Text(
                            error,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        attempted = true
                        if (validName && parsedPrice != null) {
                            onSaveItem(editingId, name.trim(), parsedPrice, category.trim(), isAvailable, !archived, editingVersion) {
                                editorOpen = false
                            }
                        }
                    },
                    enabled = !saving,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.save_record)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { editorOpen = false; onClearError() },
                    enabled = !saving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
