package id.basokanggito.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.basokanggito.app.R
import id.basokanggito.app.data.*

@Composable
internal fun PosHomeScreen(
    menu: List<PosMenuItem>,
    openOrders: List<PosOrder>,
    selectedOrderId: String,
    checkoutNotice: Boolean,
    error: String,
    saving: Boolean,
    onNewOrder: (Boolean) -> Unit,
    onSelectOrder: (String, Boolean) -> Unit,
    onOpenMenu: () -> Unit,
    onUpdateOrderDetails: (String, String, PosServiceType, String) -> Unit,
    onAddMenuItem: (String, String) -> Unit,
    onSetLineQuantity: (String, String, Int) -> Unit,
    onUpdateLineNote: (String, String, String, Boolean) -> Unit,
    onCancelOrder: (String) -> Unit,
    onStartCheckout: (String) -> Unit,
    onViewCheckout: () -> Unit = {},
) {
    val activeMenu = remember(menu) { menu.filter { it.active } }
    val categories = remember(activeMenu) {
        activeMenu.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    var selectedCategory by rememberSaveable { mutableStateOf("") }
    if (selectedCategory.isNotEmpty() && selectedCategory !in categories) {
        selectedCategory = ""
    }
    val visibleMenu = remember(activeMenu, selectedCategory) {
        if (selectedCategory.isEmpty()) activeMenu else activeMenu.filter { it.category.trim() == selectedCategory }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableWidth = maxWidth
        val split = availableWidth >= 840.dp
        if (split) {
            val selectedOrder = openOrders.find { it.id == selectedOrderId } ?: openOrders.firstOrNull()
            Row(Modifier.fillMaxSize().testTag("pos-split")) {
                Column(Modifier.weight(0.58f).fillMaxHeight()) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        if (checkoutNotice) {
                            Text(
                                stringResource(R.string.pos_checkout_done),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            TextButton(onClick = onViewCheckout, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.details))
                            }
                        }
                        if (error.isNotEmpty()) {
                            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.small),
                        ) {
                            SectionTitle(stringResource(R.string.pos_open_orders), Modifier.weight(1f))
                            Button(
                                onClick = { onNewOrder(false) },
                                enabled = !saving,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("pos-new-order"),
                            ) {
                                AppIcon(R.drawable.ic_add)
                                Spacer(Modifier.width(Space.tiny))
                                Text(stringResource(R.string.pos_new_order))
                            }
                        }
                        if (openOrders.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                                items(openOrders, key = { it.id }) { order ->
                                    val active = order.id == selectedOrder?.id
                                    FilterChip(
                                        selected = active,
                                        onClick = { onSelectOrder(order.id, false) },
                                        label = {
                                            val title = orderDisplayTitle(order)
                                            Text("$title · ${rupiah(order.total)}")
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.medium),
                        verticalArrangement = Arrangement.spacedBy(Space.small),
                    ) {
                        if (activeMenu.isEmpty()) {
                            PosEmptyMenuCard(onOpenMenu)
                        } else {
                            if (categories.isNotEmpty()) {
                                PosCategoryFilterRow(
                                    categories = categories,
                                    selectedCategory = selectedCategory,
                                    onSelect = { selectedCategory = it },
                                )
                            }
                            PosMenuGrid(
                                items = visibleMenu,
                                order = selectedOrder,
                                enabled = !saving && selectedOrder != null,
                                columns = if (availableWidth >= 1100.dp) 3 else 2,
                                onTapItem = { item -> selectedOrder?.let { onAddMenuItem(it.id, item.id) } },
                            )
                        }
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(0.42f).fillMaxHeight()) {
                    if (selectedOrder != null) {
                        PosOrderTicketColumn(
                            order = selectedOrder,
                            saving = saving,
                            error = "",
                            onUpdateDetails = { label, serviceType, note ->
                                onUpdateOrderDetails(selectedOrder.id, label, serviceType, note)
                            },
                            onSetLineQuantity = { lineId, qty -> onSetLineQuantity(selectedOrder.id, lineId, qty) },
                            onUpdateLineNote = { lineId, note, splitSingle ->
                                onUpdateLineNote(selectedOrder.id, lineId, note, splitSingle)
                            },
                            onCancelOrder = { onCancelOrder(selectedOrder.id) },
                            onSaveForLater = { /* Order is already persisted OPEN in Room. */ },
                            onPay = { onStartCheckout(selectedOrder.id) },
                            showSaveForLater = false,
                        )
                    } else {
                        Box(Modifier.fillMaxSize().padding(Space.large), contentAlignment = Alignment.Center) {
                            Text(
                                stringResource(R.string.pos_order_select_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().testTag("pos-home"),
                contentPadding = PaddingValues(Space.medium),
                verticalArrangement = Arrangement.spacedBy(Space.medium),
            ) {
                if (checkoutNotice) {
                    item {
                        LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = Space.medium), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(R.string.pos_checkout_done),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                TextButton(onClick = onViewCheckout, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(R.string.details))
                                }
                            }
                        }
                    }
                }
                if (error.isNotEmpty()) {
                    item {
                        Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                item {
                    Button(
                        onClick = { onNewOrder(true) },
                        enabled = !saving,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pos-new-order"),
                    ) {
                        AppIcon(R.drawable.ic_add)
                        Spacer(Modifier.width(Space.small))
                        Text(stringResource(R.string.pos_new_order))
                    }
                }
                if (activeMenu.isEmpty()) {
                    item { PosEmptyMenuCard(onOpenMenu) }
                }
                item { SectionTitle(stringResource(R.string.pos_open_orders)) }
                if (openOrders.isEmpty()) {
                    item {
                        LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                            Column(Modifier.fillMaxWidth().padding(Space.large), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                                IconBadge(R.drawable.ic_pos)
                                Text(stringResource(R.string.pos_order_empty_list), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    items(openOrders, key = { it.id }) { order ->
                        PosOpenOrderCard(order = order, onClick = { onSelectOrder(order.id, true) })
                    }
                }
            }
        }
    }
}

@Composable
internal fun PosOrderScreen(
    order: PosOrder,
    menu: List<PosMenuItem>,
    error: String,
    saving: Boolean,
    onOpenMenu: () -> Unit,
    onUpdateDetails: (String, PosServiceType, String) -> Unit,
    onAddMenuItem: (String) -> Unit,
    onSetLineQuantity: (String, Int) -> Unit,
    onUpdateLineNote: (String, String, Boolean) -> Unit,
    onCancelOrder: () -> Unit,
    onSaveForLater: () -> Unit,
    onPay: () -> Unit,
) {
    val activeMenu = remember(menu) { menu.filter { it.active } }
    val categories = remember(activeMenu) {
        activeMenu.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    var selectedCategory by rememberSaveable(order.id) { mutableStateOf("") }
    if (selectedCategory.isNotEmpty() && selectedCategory !in categories) {
        selectedCategory = ""
    }
    val visibleMenu = remember(activeMenu, selectedCategory) {
        if (selectedCategory.isEmpty()) activeMenu else activeMenu.filter { it.category.trim() == selectedCategory }
    }
    var label by rememberSaveable(order.id) { mutableStateOf(order.label) }
    var serviceType by rememberSaveable(order.id) { mutableStateOf(order.serviceType.name) }
    var note by rememberSaveable(order.id) { mutableStateOf(order.note) }
    var confirmCancel by rememberSaveable(order.id) { mutableStateOf(false) }
    var editingNoteLineId by rememberSaveable(order.id) { mutableStateOf("") }
    val editingNoteLine = order.lines.find { it.id == editingNoteLineId }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.medium),
                verticalArrangement = Arrangement.spacedBy(Space.medium),
            ) {
                LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                            SectionTitle(stringResource(R.string.pos_order_number, order.orderNumber), Modifier.weight(1f))
                            ServiceTypeBadge(PosServiceType.parse(serviceType))
                        }
                        PosServiceTypeSelector(
                            selectedType = PosServiceType.parse(serviceType),
                            onSelect = { next ->
                                serviceType = next.name
                                onUpdateDetails(label, next, note)
                            },
                        )
                        EntryInput(
                            label = stringResource(R.string.pos_order_label),
                            value = label,
                            onChange = {
                                label = it.take(80)
                                onUpdateDetails(label, PosServiceType.parse(serviceType), note)
                            },
                        )
                        EntryInput(
                            label = stringResource(R.string.pos_order_note),
                            value = note,
                            onChange = {
                                note = it.take(500)
                                onUpdateDetails(label, PosServiceType.parse(serviceType), note)
                            },
                            imeAction = ImeAction.Done,
                        )
                    }
                }

                LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        SectionTitle(stringResource(R.string.pos_menu_title))
                        if (activeMenu.isEmpty()) {
                            Text(stringResource(R.string.pos_menu_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedButton(
                                onClick = onOpenMenu,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.pos_menu_open_setup)) }
                        } else {
                            if (categories.isNotEmpty()) {
                                PosCategoryFilterRow(
                                    categories = categories,
                                    selectedCategory = selectedCategory,
                                    onSelect = { selectedCategory = it },
                                )
                            }
                            val columns = if (LocalDensity.current.fontScale <= 1.3f) 2 else 1
                            PosMenuGrid(
                                items = visibleMenu,
                                order = order,
                                enabled = !saving,
                                columns = columns,
                                onTapItem = { onAddMenuItem(it.id) },
                            )
                        }
                    }
                }

                LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                            SectionTitle(stringResource(R.string.pos_order_items), Modifier.weight(1f))
                            if (order.itemCount > 0) {
                                StatusBadge(pluralStringResource(R.plurals.item_count, order.itemCount, order.itemCount), StatusTone.Voided)
                            }
                        }
                        if (order.lines.isEmpty()) {
                            Text(stringResource(R.string.pos_order_add_items_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            order.lines.forEachIndexed { idx, line ->
                                PosOrderLineRow(
                                    line = line,
                                    enabled = !saving,
                                    onEditNote = { editingNoteLineId = line.id },
                                    onDecrease = { onSetLineQuantity(line.id, line.quantity - 1) },
                                    onIncrease = { onSetLineQuantity(line.id, line.quantity + 1) },
                                )
                                if (idx != order.lines.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }

                TextButton(
                    onClick = { confirmCancel = true },
                    enabled = !saving,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.pos_cancel_order)) }
            }

            PosOrderFooter(
                total = order.total,
                itemCount = order.itemCount,
                error = error,
                saving = saving,
                canPay = order.lines.isNotEmpty(),
                showSaveForLater = true,
                onSaveForLater = onSaveForLater,
                onPay = onPay,
            )
        }
    }

    if (editingNoteLine != null) {
        PosLineNoteSheet(
            line = editingNoteLine,
            saving = saving,
            onDismiss = { editingNoteLineId = "" },
            onSave = { lineNote, splitSingle ->
                onUpdateLineNote(editingNoteLine.id, lineNote, splitSingle)
                editingNoteLineId = ""
            },
        )
    }

    if (confirmCancel) {
        val title = orderDisplayTitle(order)
        AlertDialog(
            onDismissRequest = { if (!saving) confirmCancel = false },
            shape = MaterialTheme.shapes.large,
            title = { Text(stringResource(R.string.pos_cancel_order)) },
            text = { Text(stringResource(R.string.pos_cancel_order_confirm, title)) },
            confirmButton = {
                Button(
                    onClick = { confirmCancel = false; onCancelOrder() },
                    enabled = !saving,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.pos_cancel_order)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PosCheckoutScreen(
    order: PosOrder,
    paymentMode: PosPaymentMode,
    cashTenderedText: String,
    selectedCustomer: Customer?,
    error: String,
    saving: Boolean,
    onPaymentMode: (PosPaymentMode) -> Unit,
    onMoneyReceived: (Boolean) -> Unit,
    onCashTenderedChange: (String) -> Unit,
    onChooseCustomer: () -> Unit,
    onConfirm: (Long?) -> Unit,
) {
    var attempted by rememberSaveable(order.id) { mutableStateOf(false) }
    val total = order.total
    val quickAmounts = remember(total) { posQuickCashAmounts(total) }
    val tendered = if (cashTenderedText.isEmpty()) total else positiveAmount(cashTenderedText)
    val change = if (paymentMode == PosPaymentMode.CASH) posCashChange(total, tendered) else null
    val paidLabel = stringResource(R.string.money_received)
    val cashInvalid = paymentMode == PosPaymentMode.CASH && (tendered == null || change == null)
    val bonMissingCustomer = paymentMode == PosPaymentMode.BON && selectedCustomer == null

    val cashInlineError = when {
        paymentMode != PosPaymentMode.CASH -> null
        cashTenderedText.isNotEmpty() && !cashTenderedText.all(Char::isDigit) -> null // handled by EntryInput formatError
        cashTenderedText.isNotEmpty() && tendered != null && tendered < total -> stringResource(R.string.pos_cash_insufficient)
        attempted && cashInvalid -> stringResource(R.string.pos_cash_insufficient)
        else -> null
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.medium),
                verticalArrangement = Arrangement.spacedBy(Space.medium),
            ) {
                LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                            SectionTitle(orderDisplayTitle(order), Modifier.weight(1f))
                            ServiceTypeBadge(order.serviceType)
                        }
                        AmountText(total, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.testTag("pos-checkout-total"))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        order.lines.forEach { line ->
                            val lineLabel = if (line.lineNote.isBlank()) {
                                "${line.quantity}x ${line.nameSnapshot}"
                            } else {
                                "${line.quantity}x ${line.nameSnapshot} (${line.lineNote})"
                            }
                            MoneyRow(lineLabel, line.subtotal)
                        }
                    }
                }

                LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        Text(stringResource(R.string.channel_direct), style = MaterialTheme.typography.labelLarge)
                        val paid = paymentMode != PosPaymentMode.BON
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pos-money-received")
                                .toggleable(value = paid, enabled = !saving, role = Role.Checkbox, onValueChange = onMoneyReceived),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.small),
                        ) {
                            Checkbox(checked = paid, onCheckedChange = null, enabled = !saving)
                            Text(paidLabel)
                        }
                        if (paymentMode != PosPaymentMode.BON) {
                            SectionTitle(stringResource(R.string.payment_method))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                                listOf(
                                    PosPaymentMode.CASH to R.string.cash,
                                    PosPaymentMode.TRANSFER to R.string.transfer,
                                ).forEach { (mode, labelRes) ->
                                    val selected = paymentMode == mode
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onPaymentMode(mode) },
                                        label = { Text(stringResource(labelRes), style = MaterialTheme.typography.labelLarge) },
                                        shape = MaterialTheme.shapes.medium,
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = selected,
                                            borderColor = MaterialTheme.colorScheme.outline,
                                            selectedBorderColor = MaterialTheme.colorScheme.primary,
                                            selectedBorderWidth = 1.5.dp,
                                        ),
                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    )
                                }
                            }
                        } else {
                            SectionTitle(stringResource(R.string.pos_payment_bon))
                        }
                        when (paymentMode) {
                            PosPaymentMode.CASH -> {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(Space.small),
                                    verticalArrangement = Arrangement.spacedBy(Space.tiny),
                                ) {
                                    quickAmounts.forEach { amount ->
                                        val isExact = amount == total
                                        val chipSelected = tendered == amount
                                        FilterChip(
                                            selected = chipSelected,
                                            onClick = { onCashTenderedChange(amount.toString()) },
                                            label = {
                                                Text(if (isExact) stringResource(R.string.pos_exact_cash) else rupiah(amount))
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            ),
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        )
                                    }
                                }
                                EntryInput(
                                    label = stringResource(R.string.pos_cash_tendered),
                                    value = cashTenderedText,
                                    onChange = onCashTenderedChange,
                                    money = true,
                                    prominent = true,
                                    error = cashInlineError,
                                    imeAction = ImeAction.Done,
                                )
                            }
                            PosPaymentMode.TRANSFER -> {
                                Text(
                                    stringResource(R.string.transfer),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            PosPaymentMode.BON -> {
                                OutlinedButton(
                                    onClick = onChooseCustomer,
                                    shape = MaterialTheme.shapes.medium,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pos-bon-customer"),
                                ) {
                                    AppIcon(R.drawable.ic_customers)
                                    Spacer(Modifier.width(Space.small))
                                    Text(
                                        selectedCustomer?.name ?: stringResource(R.string.pos_bon_select_customer),
                                        Modifier.weight(1f),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Start,
                                    )
                                    AppIcon(R.drawable.ic_next)
                                }
                                if (attempted && bonMissingCustomer) {
                                    Text(
                                        stringResource(R.string.bon_customer_hint),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.fillMaxWidth().padding(horizontal = Space.large, vertical = Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        if (error.isNotEmpty()) {
                            Text(
                                error,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        MoneyRow(stringResource(R.string.total_record), total)
                        if (paymentMode == PosPaymentMode.CASH && change != null) {
                            MoneyRow(stringResource(R.string.pos_cash_change), change)
                        }
                        Button(
                            onClick = {
                                attempted = true
                                if (!cashInvalid && !bonMissingCustomer) {
                                    onConfirm(if (paymentMode == PosPaymentMode.CASH) tendered else null)
                                }
                            },
                            enabled = !saving,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("pos-confirm-pay"),
                        ) { Text(stringResource(R.string.pos_confirm_pay)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosOrderTicketColumn(
    order: PosOrder,
    saving: Boolean,
    error: String,
    onUpdateDetails: (String, PosServiceType, String) -> Unit,
    onSetLineQuantity: (String, Int) -> Unit,
    onUpdateLineNote: (String, String, Boolean) -> Unit,
    onCancelOrder: () -> Unit,
    onSaveForLater: () -> Unit,
    onPay: () -> Unit,
    showSaveForLater: Boolean,
) {
    var label by rememberSaveable(order.id) { mutableStateOf(order.label) }
    var serviceType by rememberSaveable(order.id) { mutableStateOf(order.serviceType.name) }
    var note by rememberSaveable(order.id) { mutableStateOf(order.note) }
    var confirmCancel by rememberSaveable(order.id) { mutableStateOf(false) }
    var editingNoteLineId by rememberSaveable(order.id) { mutableStateOf("") }
    val editingNoteLine = order.lines.find { it.id == editingNoteLineId }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.medium),
            verticalArrangement = Arrangement.spacedBy(Space.small),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                SectionTitle(stringResource(R.string.pos_order_number, order.orderNumber), Modifier.weight(1f))
                ServiceTypeBadge(PosServiceType.parse(serviceType))
            }
            PosServiceTypeSelector(
                selectedType = PosServiceType.parse(serviceType),
                onSelect = { next ->
                    serviceType = next.name
                    onUpdateDetails(label, next, note)
                },
            )
            EntryInput(
                label = stringResource(R.string.pos_order_label),
                value = label,
                onChange = {
                    label = it.take(80)
                    onUpdateDetails(label, PosServiceType.parse(serviceType), note)
                },
            )
            EntryInput(
                label = stringResource(R.string.pos_order_note),
                value = note,
                onChange = {
                    note = it.take(500)
                    onUpdateDetails(label, PosServiceType.parse(serviceType), note)
                },
                imeAction = ImeAction.Done,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (order.lines.isEmpty()) {
                Text(stringResource(R.string.pos_order_add_items_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                order.lines.forEachIndexed { idx, line ->
                    PosOrderLineRow(
                        line = line,
                        enabled = !saving,
                        onEditNote = { editingNoteLineId = line.id },
                        onDecrease = { onSetLineQuantity(line.id, line.quantity - 1) },
                        onIncrease = { onSetLineQuantity(line.id, line.quantity + 1) },
                    )
                    if (idx != order.lines.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            TextButton(
                onClick = { confirmCancel = true },
                enabled = !saving,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.pos_cancel_order)) }
        }
        PosOrderFooter(
            total = order.total,
            itemCount = order.itemCount,
            error = error,
            saving = saving,
            canPay = order.lines.isNotEmpty(),
            showSaveForLater = showSaveForLater,
            onSaveForLater = onSaveForLater,
            onPay = onPay,
        )
    }

    if (editingNoteLine != null) {
        PosLineNoteSheet(
            line = editingNoteLine,
            saving = saving,
            onDismiss = { editingNoteLineId = "" },
            onSave = { lineNote, splitSingle ->
                onUpdateLineNote(editingNoteLine.id, lineNote, splitSingle)
                editingNoteLineId = ""
            },
        )
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { if (!saving) confirmCancel = false },
            shape = MaterialTheme.shapes.large,
            title = { Text(stringResource(R.string.pos_cancel_order)) },
            text = { Text(stringResource(R.string.pos_cancel_order_confirm, orderDisplayTitle(order))) },
            confirmButton = {
                Button(
                    onClick = { confirmCancel = false; onCancelOrder() },
                    enabled = !saving,
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.pos_cancel_order)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun PosOrderFooter(
    total: Long,
    itemCount: Int,
    error: String,
    saving: Boolean,
    canPay: Boolean,
    showSaveForLater: Boolean,
    onSaveForLater: () -> Unit,
    onPay: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.medium, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                if (error.isNotEmpty()) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                MoneyRow(
                    label = if (itemCount > 0) "${stringResource(R.string.total_record)} · ${pluralStringResource(R.plurals.item_count, itemCount, itemCount)}" else stringResource(R.string.total_record),
                    amount = total,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                    if (showSaveForLater) {
                        FilledTonalButton(
                            onClick = onSaveForLater,
                            enabled = !saving,
                            shape = MaterialTheme.shapes.medium,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("pos-save-later"),
                        ) { Text(stringResource(R.string.pos_save_for_later)) }
                    }
                    Button(
                        onClick = onPay,
                        enabled = !saving && canPay,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag("pos-pay"),
                    ) { Text(stringResource(R.string.pos_pay)) }
                }
            }
        }
    }
}

@Composable
private fun PosOpenOrderCard(order: PosOrder, onClick: () -> Unit) {
    val summary = remember(order.lines) {
        order.lines.joinToString(", ") { line ->
            if (line.lineNote.isBlank()) "${line.quantity}x ${line.nameSnapshot}"
            else "${line.quantity}x ${line.nameSnapshot} (${line.lineNote})"
        }
    }
    LedgerSurface(
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(Space.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.small),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                    Text(orderDisplayTitle(order), style = MaterialTheme.typography.titleMedium)
                    ServiceTypeBadge(order.serviceType)
                }
                Text(
                    text = summary.ifEmpty { stringResource(R.string.pos_order_add_items_hint) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AmountText(order.total, style = MaterialTheme.typography.titleMedium)
            AppIcon(R.drawable.ic_next)
        }
    }
}

@Composable
private fun PosMenuGrid(
    items: List<PosMenuItem>,
    order: PosOrder?,
    enabled: Boolean,
    columns: Int,
    onTapItem: (PosMenuItem) -> Unit,
) {
    val qtyByMenu = remember(order?.lines) {
        order?.lines.orEmpty().filter { it.menuItemId != null }.groupingBy { it.menuItemId!! }.fold(0) { acc, line -> acc + line.quantity }
    }
    val otherLabel = stringResource(R.string.pos_category_other)
    val sections = remember(items, otherLabel) {
        val hasCategories = items.any { it.category.trim().isNotEmpty() }
        if (!hasCategories) {
            listOf("" to items)
        } else {
            val grouped = linkedMapOf<String, MutableList<PosMenuItem>>()
            val uncategorized = mutableListOf<PosMenuItem>()
            items.forEach { item ->
                val cat = item.category.trim()
                if (cat.isEmpty()) {
                    uncategorized.add(item)
                } else {
                    grouped.getOrPut(cat) { mutableListOf() }.add(item)
                }
            }
            buildList {
                grouped.forEach { (cat, list) -> add(cat to list) }
                if (uncategorized.isNotEmpty()) add(otherLabel to uncategorized)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.medium)) {
        sections.forEachIndexed { sectionIndex, (sectionTitle, sectionItems) ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.small)) {
                if (sectionIndex > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (sectionTitle.isNotEmpty()) {
                    Text(
                        text = sectionTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                sectionItems.chunked(columns).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                        rowItems.forEach { item ->
                            val qty = qtyByMenu[item.id] ?: 0
                            val available = item.isAvailable && item.active
                            val canTap = enabled && available
                            Surface(
                                onClick = { if (canTap) onTapItem(item) },
                                enabled = canTap,
                                shape = MaterialTheme.shapes.medium,
                                color = when {
                                    !available -> MaterialTheme.colorScheme.surfaceVariant
                                    qty > 0 -> MaterialTheme.colorScheme.primaryContainer
                                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                border = BorderStroke(
                                    width = if (qty > 0 && available) 1.5.dp else 1.dp,
                                    color = if (qty > 0 && available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier.weight(1f).heightIn(min = 76.dp).semantics { selected = qty > 0 },
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(Space.tiny),
                                ) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.tiny), verticalAlignment = Alignment.Top) {
                                        Text(
                                            text = item.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (available) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (qty > 0) {
                                            StatusBadge("${qty}x", StatusTone.Paid)
                                        }
                                    }
                                    if (!available) {
                                        StatusBadge(stringResource(R.string.pos_menu_unavailable), StatusTone.Voided)
                                    }
                                    AmountText(
                                        amount = item.price,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        repeat(columns - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosOrderLineRow(
    line: PosOrderLine,
    enabled: Boolean,
    onEditNote: () -> Unit,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    val decLabel = stringResource(R.string.pos_qty_decrease, line.nameSnapshot)
    val incLabel = stringResource(R.string.pos_qty_increase, line.nameSnapshot)
    val editNoteLabel = stringResource(R.string.pos_line_note_edit, line.nameSnapshot)
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.tiny),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.small),
    ) {
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onEditNote)
                .semantics { contentDescription = editNoteLabel }
                .padding(vertical = Space.tiny),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(line.nameSnapshot, style = MaterialTheme.typography.titleSmall)
            if (line.lineNote.isNotBlank()) {
                Text(
                    text = line.lineNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = stringResource(R.string.pos_line_note_add),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AmountText(line.subtotal, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.tiny)) {
            OutlinedButton(
                onClick = onDecrease,
                enabled = enabled,
                shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(48.dp).semantics { contentDescription = decLabel },
            ) { Text("−", style = MaterialTheme.typography.titleMedium) }
            Text(
                text = line.quantity.toString(),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.widthIn(min = 28.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            OutlinedButton(
                onClick = onIncrease,
                enabled = enabled,
                shape = MaterialTheme.shapes.small,
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(48.dp).semantics { contentDescription = incLabel },
            ) { Text("+", style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun PosCategoryFilterRow(
    categories: List<String>,
    selectedCategory: String,
    onSelect: (String) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.small)) {
        item(key = "__all__") {
            FilterChip(
                selected = selectedCategory.isEmpty(),
                onClick = { onSelect("") },
                label = { Text(stringResource(R.string.pos_category_all)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
        items(categories, key = { it }) { cat ->
            FilterChip(
                selected = selectedCategory == cat,
                onClick = { onSelect(cat) },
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PosLineNoteSheet(
    line: PosOrderLine,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (lineNote: String, splitSingle: Boolean) -> Unit,
) {
    var noteText by rememberSaveable(line.id) { mutableStateOf(line.lineNote) }
    var splitSingle by rememberSaveable(line.id) { mutableStateOf(line.quantity > 1) }
    val presets = listOf(
        stringResource(R.string.pos_note_preset_no_celery),
        stringResource(R.string.pos_note_preset_no_shallots),
        stringResource(R.string.pos_note_preset_no_veggies),
        stringResource(R.string.pos_note_preset_spicy),
        stringResource(R.string.pos_note_preset_not_spicy),
        stringResource(R.string.pos_note_preset_broth_separate),
        stringResource(R.string.pos_note_preset_pack_separate),
    )

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.large)
                .padding(bottom = Space.large),
            verticalArrangement = Arrangement.spacedBy(Space.medium),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                Text(stringResource(R.string.pos_line_note_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    "${line.quantity}x ${line.nameSnapshot}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (line.quantity > 1) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                    FilterChip(
                        selected = splitSingle,
                        onClick = { splitSingle = true },
                        enabled = !saving,
                        label = { Text(stringResource(R.string.pos_line_split_one)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("pos-note-split-one"),
                    )
                    FilterChip(
                        selected = !splitSingle,
                        onClick = { splitSingle = false },
                        enabled = !saving,
                        label = { Text(stringResource(R.string.pos_line_split_all, line.quantity)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("pos-note-split-all"),
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.small),
                verticalArrangement = Arrangement.spacedBy(Space.tiny),
            ) {
                presets.forEach { preset ->
                    val active = posNoteHasChip(noteText, preset)
                    FilterChip(
                        selected = active,
                        onClick = { noteText = togglePosNoteChip(noteText, preset) },
                        enabled = !saving,
                        label = { Text(preset) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            EntryInput(
                label = stringResource(R.string.pos_line_note_input),
                value = noteText,
                onChange = { noteText = it.take(200) },
                imeAction = ImeAction.Done,
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (noteText.isNotBlank()) {
                    TextButton(
                        onClick = { noteText = "" },
                        enabled = !saving,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.pos_line_note_clear)) }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onDismiss,
                    enabled = !saving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.cancel)) }
                Button(
                    onClick = { onSave(noteText.trim(), splitSingle && line.quantity > 1) },
                    enabled = !saving,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = 56.dp).testTag("pos-note-save"),
                ) { Text(stringResource(R.string.save_record)) }
            }
        }
    }
}

@Composable
private fun PosServiceTypeSelector(selectedType: PosServiceType, onSelect: (PosServiceType) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.small)) {
        listOf(
            PosServiceType.DINE_IN to R.string.pos_service_dine_in,
            PosServiceType.TAKEAWAY to R.string.pos_service_takeaway,
        ).forEach { (type, labelRes) ->
            val active = selectedType == type
            FilterChip(
                selected = active,
                onClick = { onSelect(type) },
                label = { Text(stringResource(labelRes), style = MaterialTheme.typography.labelLarge) },
                shape = MaterialTheme.shapes.medium,
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = active,
                    borderColor = MaterialTheme.colorScheme.outlineVariant,
                    selectedBorderColor = MaterialTheme.colorScheme.primary,
                    selectedBorderWidth = 1.5.dp,
                ),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
private fun ServiceTypeBadge(serviceType: PosServiceType) {
    val (labelRes, tone) = when (serviceType) {
        PosServiceType.DINE_IN -> R.string.pos_service_dine_in to StatusTone.Paid
        PosServiceType.TAKEAWAY -> R.string.pos_service_takeaway to StatusTone.Unpaid
    }
    StatusBadge(stringResource(labelRes), tone)
}

@Composable
private fun PosEmptyMenuCard(onOpenMenu: () -> Unit) {
    LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(Space.large), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            IconBadge(R.drawable.ic_pos)
            Text(stringResource(R.string.pos_menu_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(
                onClick = onOpenMenu,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.pos_menu_open_setup)) }
        }
    }
}

@Composable
private fun orderDisplayTitle(order: PosOrder): String {
    val base = stringResource(R.string.pos_order_number, order.orderNumber)
    val custom = order.label.trim()
    return if (custom.isEmpty()) base else "$base · $custom"
}
