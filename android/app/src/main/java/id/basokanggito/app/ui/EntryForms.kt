package id.basokanggito.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import id.basokanggito.app.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable
fun SaleForm(date: LocalDate, draft: SaleDraft, onChange: (SaleDraft) -> Unit, saveError: String, real: Boolean = false, editing: Boolean = false, saving: Boolean = false, onDate: ((LocalDate) -> Unit)? = null, customerControl: (@Composable () -> Unit)? = null, extra: @Composable ColumnScope.() -> Unit = {}, onSave: () -> Unit) {
    var attempted by rememberSaveable { mutableStateOf(false) }
    val amount = positiveAmount(draft.amount)
    val initialPayment = positiveAmount(draft.paymentAmount)
    val initialPaymentInvalid = real && draft.paid && !editing && draft.paymentAmount.isNotEmpty() &&
        (initialPayment == null || (amount != null && initialPayment > amount))
    FormFrame(total = amount, error = saveError, real = real, saving = saving, onSave = { attempted = true; if (amount != null && !initialPaymentInvalid) onSave() }) {
        if (onDate == null) Text(dateLabel(date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else BusinessDateControl(date, onDate)
        LedgerSurface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                if (customerControl != null && draft.channel == "Langsung") customerControl()
                else EntryInput(stringResource(R.string.customer_optional), draft.customer, { onChange(draft.copy(customer = it)) })
                EntryInput(stringResource(R.string.amount_label), draft.amount, { onChange(draft.copy(amount = it)) }, money = true, prominent = true,
                    error = if (attempted && amount == null) stringResource(R.string.amount_error) else null)
            }
        }
        LedgerSurface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                Text(stringResource(R.string.channel_label), style = MaterialTheme.typography.titleMedium)
                if (draft.channel == "GoFood") Text(channelLabel(draft.channel), style = MaterialTheme.typography.bodyMedium)
                ChannelSelection(draft.channel) { channel ->
                    onChange(draft.withChannel(channel))
                }
                if (draft.channel != "Langsung") Text(stringResource(if (real) R.string.platform_real_hint else R.string.platform_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LedgerSurface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                if (!editing) Row(Modifier.fillMaxWidth().toggleable(value = draft.paid, role = Role.Checkbox, onValueChange = { onChange(draft.copy(paid = it)) }).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = draft.paid, onCheckedChange = null)
                    Spacer(Modifier.width(Space.small))
                    Text(stringResource(R.string.money_received), modifier = Modifier.weight(1f))
                }
                if (!editing && !draft.paid) Text(stringResource(if (real && draft.channel == "Langsung") R.string.bon_customer_hint else R.string.unpaid_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (real && draft.paid && !editing) {
                    val initialPaymentError = when {
                        amount != null && initialPayment != null && initialPayment > amount -> stringResource(R.string.payment_constraint)
                        attempted && draft.paymentAmount.isNotEmpty() && initialPayment == null -> stringResource(R.string.amount_error)
                        else -> null
                    }
                    EntryInput(stringResource(R.string.initial_payment), draft.paymentAmount, { onChange(draft.copy(paymentAmount = it)) }, money = true, error = initialPaymentError)
                    Text(stringResource(R.string.initial_payment_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val received = if (draft.paymentAmount.isEmpty()) amount else initialPayment
                    if (amount != null && received != null && received <= amount) MoneyRow(stringResource(R.string.unpaid), amount - received)
                }
                if (real && draft.paid && !editing) PaymentMethod(draft.method) { onChange(draft.copy(method = it)) }
                if (editing) Text(stringResource(R.string.edit_payment_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                EntryInput(stringResource(R.string.note_optional), draft.note, { onChange(draft.copy(note = it)) }, imeAction = ImeAction.Done)
            }
        }
        extra()
    }
}

@Composable
fun ExpenseForm(date: LocalDate, lines: List<ExpenseDraftLine>, onChange: (List<ExpenseDraftLine>) -> Unit, saveError: String, real: Boolean = false, saving: Boolean = false, onDate: ((LocalDate) -> Unit)? = null, onSelectItem: ((String) -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(), amountFocusLineId: String = "", onAmountFocusHandled: (String) -> Unit = {},
    extra: @Composable ColumnScope.() -> Unit = {}, onSave: () -> Unit) {
    var attempted by rememberSaveable { mutableStateOf(false) }
    var removed by rememberSaveable { mutableStateOf<ExpenseDraftLine?>(null) }
    var removedIndex by rememberSaveable { mutableIntStateOf(0) }
    var focusId by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val total = expenseTotal(lines)
    val stacked = LocalDensity.current.fontScale > 1.3f
    FormFrame(total, saveError.ifEmpty { if (attempted && total == null) stringResource(R.string.shopping_error) else "" },
        real = real, saving = saving, scrollState = scrollState,
        onSave = { attempted = true; if (total != null) onSave() }) {
        if (onDate == null) Text(dateLabel(date), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else BusinessDateControl(date, onDate)
        Column(verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                SectionTitle(stringResource(R.string.shopping_items), Modifier.weight(1f))
                StatusBadge(pluralStringResource(R.plurals.item_count, lines.size, lines.size), StatusTone.Voided)
            }
            Text(stringResource(R.string.shopping_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        lines.forEachIndexed { index, line ->
            key(line.id) {
                val nameFocus = remember { FocusRequester() }
                val amountFocus = remember { FocusRequester() }
                LaunchedEffect(focusId) {
                    if (focusId == line.id) { nameFocus.requestFocus(); if (onSelectItem == null) keyboard?.show(); focusId = "" }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wrap = stacked || maxWidth < 340.dp
                    val remove: @Composable () -> Unit = {
                        IconButton(onClick = {
                            removed = line; removedIndex = index
                            val remaining = lines.filterNot { it.id == line.id }.ifEmpty { listOf(ExpenseDraftLine(UUID.randomUUID().toString())) }
                            onChange(remaining); focusId = remaining[index.coerceAtMost(remaining.lastIndex)].id
                        }, modifier = Modifier.size(48.dp)) { AppIcon(R.drawable.ic_close, description = stringResource(R.string.remove_item, index + 1)) }
                    }
                    val filled = line.name.isNotBlank() || line.amount.isNotBlank()
                    val updateName: (String) -> Unit = { value -> onChange(lines.map { if (it.id == line.id) it.copy(name = value) else it }) }
                    val updateAmount: (String) -> Unit = { value -> onChange(lines.map { if (it.id == line.id) it.copy(amount = value) else it }) }
                    val nameError = if (attempted && filled && line.name.isBlank()) stringResource(R.string.name_error) else null
                    val amountError = if (attempted && filled && positiveAmount(line.amount) == null) stringResource(R.string.amount_error) else null
                    val nameField: @Composable (Modifier) -> Unit = { modifier ->
                        if (onSelectItem != null) OutlinedButton(onClick = { onSelectItem(line.id) }, modifier = modifier.focusRequester(nameFocus).heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium) {
                            Text(line.name.ifBlank { stringResource(R.string.catalog_select_item) })
                        } else EntryInput(stringResource(R.string.item_name), line.name, updateName, modifier.focusRequester(nameFocus), error = nameError,
                            description = stringResource(R.string.item_name_accessibility, (index + 1).toString()), onNext = { amountFocus.requestFocus() })
                    }
                    val amountField: @Composable (Modifier) -> Unit = { modifier ->
                        val bringAmountIntoView = remember { BringIntoViewRequester() }
                        var amountPlaced by remember { mutableStateOf(false) }
                        val focusFromPicker = amountFocusLineId == line.id
                        val onFocusHandled by rememberUpdatedState(onAmountFocusHandled)
                        LaunchedEffect(focusFromPicker, amountPlaced) {
                            if (focusFromPicker && amountPlaced) {
                                try {
                                    if (amountFocus.requestFocus()) {
                                        keyboard?.show()
                                        bringAmountIntoView.bringIntoView()
                                    }
                                } finally {
                                    onFocusHandled(line.id)
                                }
                            }
                        }
                        val amountModifier = modifier.focusRequester(amountFocus)
                            .bringIntoViewRequester(bringAmountIntoView)
                            .onGloballyPositioned { amountPlaced = true }
                        EntryInput(stringResource(R.string.item_amount), line.amount, updateAmount, amountModifier, money = true, error = amountError,
                            description = stringResource(R.string.item_amount_accessibility, (index + 1).toString()), onNext = {
                                if (index < lines.lastIndex) focusId = lines[index + 1].id
                                else { val next = ExpenseDraftLine(UUID.randomUUID().toString()); onChange(lines + next); focusId = next.id }
                            })
                    }
                    val rowNumber: @Composable () -> Unit = {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.widthIn(min = 20.dp),
                        )
                    }
                    if (wrap) Column(verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.tiny)) { rowNumber(); nameField(Modifier.weight(1f)); remove() }
                        amountField(Modifier.fillMaxWidth())
                    } else Row(horizontalArrangement = Arrangement.spacedBy(Space.small), verticalAlignment = Alignment.CenterVertically) {
                        rowNumber(); nameField(Modifier.weight(1.15f)); amountField(Modifier.weight(1f)); remove()
                    }
                }
            }
        }
        OutlinedButton(onClick = { val next = ExpenseDraftLine(UUID.randomUUID().toString()); onChange(lines + next); focusId = next.id }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            AppIcon(R.drawable.ic_add); Spacer(Modifier.width(Space.small)); Text(stringResource(R.string.add_item))
        }
        removed?.let { line ->
            TextButton(onClick = {
                val restored = lines.toMutableList()
                if (restored.size == 1 && restored[0].name.isEmpty() && restored[0].amount.isEmpty()) restored.clear()
                restored.add(removedIndex.coerceAtMost(restored.size), line)
                onChange(restored); focusId = line.id; removed = null
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.undo_remove)) }
        }
        extra()
    }
}

@Composable
internal fun FormFrame(total: Long?, error: String, real: Boolean = false, saving: Boolean = false, totalLabel: Int? = null, saveLabel: Int? = null, scrollState: ScrollState = rememberScrollState(), onSave: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(Space.medium), content = content)
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.fillMaxWidth().padding(horizontal = Space.large, vertical = Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        MoneyRow(stringResource(totalLabel ?: if (real) R.string.total_record else R.string.total_sample), total ?: 0)
                        Button(onClick = onSave, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium) { Text(stringResource(saveLabel ?: if (real) R.string.save_record else R.string.save_sample)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelSelection(value: String, onChange: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 320.dp && LocalDensity.current.fontScale <= 1.3f) 2 else 1
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            SelectableSalesChannels.chunked(columns).forEach { channels ->
                Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                    channels.forEach { channel ->
                        val active = channel == value
                        OutlinedButton(onClick = { if (!active) onChange(channel) },
                            shape = MaterialTheme.shapes.medium,
                            border = BorderStroke(if (active) 2.dp else 1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                                contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp).semantics { selected = active; role = Role.RadioButton }) {
                            AppIcon(channelIcon(channel)); Spacer(Modifier.width(Space.small))
                            Text(channelLabel(channel), modifier = Modifier.weight(1f), textAlign = TextAlign.Start)
                        }
                    }
                }
            }
        }
    }
}
