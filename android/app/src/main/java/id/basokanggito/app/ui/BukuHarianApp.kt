package id.basokanggito.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import id.basokanggito.app.R
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID
import id.basokanggito.app.data.BookRecord
import id.basokanggito.app.data.BookTotals
import id.basokanggito.app.data.totals

@Composable
internal fun Journal(
    entries: List<JournalEntry>,
    date: LocalDate,
    onDate: (LocalDate) -> Unit,
    onSale: () -> Unit,
    onExpense: () -> Unit,
    onEntry: (JournalEntry) -> Unit,
    realTotals: BookTotals? = null,
    onShoppingRecap: (() -> Unit)? = null,
    scrollState: ScrollState = key(date) { rememberScrollState() },
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val split = maxWidth >= 840.dp
        Column(Modifier.widthIn(max = 1200.dp).fillMaxSize().verticalScroll(scrollState).padding(horizontal = Space.medium, vertical = Space.small), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            if (realTotals == null) DateSelector(date, onDate) else BusinessDateControl(date, onDate)
            if (split) {
                Row(Modifier.fillMaxWidth().testTag("journal-expanded"), horizontalArrangement = Arrangement.spacedBy(Space.section), verticalAlignment = Alignment.Top) {
                    Column(Modifier.width(320.dp), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                        Summary(entries, realTotals)
                        EntryActions(onSale, onExpense, onShoppingRecap)
                        if (realTotals != null) ChannelSummary(entries)
                    }
                    History(entries, Modifier.weight(1f), onEntry, real = realTotals != null)
                }
            } else {
                Column(Modifier.testTag("journal-compact"), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                    Summary(entries, realTotals)
                    EntryActions(onSale, onExpense, onShoppingRecap)
                    if (realTotals != null) ChannelSummary(entries)
                    History(entries, onEntry = onEntry, real = realTotals != null)
                }
            }
            if (realTotals == null) Text(stringResource(R.string.sample_only), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun DateSelector(date: LocalDate, onDate: (LocalDate) -> Unit, onPick: (() -> Unit)? = null) {
    LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.tiny, vertical = Space.tiny), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onDate(date.minusDays(1)) }, modifier = Modifier.size(48.dp)) { AppIcon(R.drawable.ic_back, description = stringResource(R.string.previous_date)) }
            Box(Modifier.weight(1f).padding(horizontal = Space.tiny), contentAlignment = Alignment.Center) {
                if (onPick != null) {
                    Surface(
                        onClick = onPick,
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Box(Modifier.padding(horizontal = Space.medium, vertical = Space.small), contentAlignment = Alignment.Center) {
                            Text(dateLabel(date), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                } else {
                    Text(dateLabel(date), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = Space.small))
                }
            }
            IconButton(onClick = { onDate(date.plusDays(1)) }, modifier = Modifier.size(48.dp)) { AppIcon(R.drawable.ic_next, description = stringResource(R.string.next_date)) }
        }
    }
}

@Composable
internal fun Summary(entries: List<JournalEntry>, realTotals: BookTotals? = null) {
    LedgerSurface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.medium)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                    Text(stringResource(R.string.net_sales), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AmountText(realTotals?.sales ?: entries.filter { !it.isExpense && !it.isReceipt && !it.voided }.sumOf { it.amount }, style = MaterialTheme.typography.headlineLarge,
                        modifier = Modifier.testTag("sales-total"))
                }
                if (LocalDensity.current.fontScale <= 1.3f) IconBadge(R.drawable.ic_chart, accent = true)
            }
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                if (LocalDensity.current.fontScale > 1.3f) {
                    Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        MoneyRow(stringResource(R.string.received), realTotals?.received ?: entries.sumOf { it.received })
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        MoneyRow(stringResource(R.string.shopping), realTotals?.expenses ?: entries.filter { it.isExpense }.sumOf { it.amount })
                    }
                } else Row(Modifier.fillMaxWidth().padding(horizontal = Space.medium, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(Space.medium)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.received), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AmountText(realTotals?.received ?: entries.sumOf { it.received }, style = MaterialTheme.typography.titleMedium)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.shopping), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AmountText(realTotals?.expenses ?: entries.filter { it.isExpense }.sumOf { it.amount }, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            if (realTotals != null) {
                MoneyRow(stringResource(R.string.cash_difference), realTotals.cashDifference)
            }
        }
    }
}

@Composable
internal fun MoneyRow(label: String, amount: Number) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    if (largeText) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { Text(label); AmountText(amount) }
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.small), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        AmountText(amount, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun EntryActions(onSale: () -> Unit, onExpense: () -> Unit, onShoppingRecap: (() -> Unit)? = null) {
    val sale: @Composable (Modifier) -> Unit = { modifier ->
        Button(onClick = onSale, shape = MaterialTheme.shapes.medium, modifier = modifier.heightIn(min = 56.dp)) {
            AppIcon(R.drawable.ic_add); Spacer(Modifier.width(Space.small)); Text(stringResource(R.string.add_sale))
        }
    }
    val shopping: @Composable (Modifier) -> Unit = { modifier ->
        FilledTonalButton(onClick = onExpense, shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer),
            modifier = modifier.heightIn(min = 56.dp)) {
            AppIcon(R.drawable.ic_shopping); Spacer(Modifier.width(Space.small)); Text(stringResource(R.string.add_shopping))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.small)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 340.dp && LocalDensity.current.fontScale <= 1.3f) Row(horizontalArrangement = Arrangement.spacedBy(Space.small)) { sale(Modifier.weight(1f)); shopping(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(Space.small)) { sale(Modifier.fillMaxWidth()); shopping(Modifier.fillMaxWidth()) }
        }
        if (onShoppingRecap != null) {
            Surface(
                onClick = onShoppingRecap,
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.medium, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.small),
                ) {
                    AppIcon(R.drawable.ic_chart)
                    Text(stringResource(R.string.shopping_recap_title), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    AppIcon(R.drawable.ic_next)
                }
            }
        }
    }
}

@Composable
internal fun History(entries: List<JournalEntry>, modifier: Modifier = Modifier, onEntry: (JournalEntry) -> Unit, real: Boolean = false) {
    LedgerSurface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column {
            SectionTitle(stringResource(R.string.history), Modifier.padding(horizontal = Space.medium, vertical = 12.dp))
            if (entries.isEmpty()) {
                if (real) Column(Modifier.padding(16.dp)) { Text(stringResource(R.string.empty_records)); Text(stringResource(R.string.empty_records_body), style = MaterialTheme.typography.bodyMedium) }
                else ContentState(ContentStatus.Empty)
            }
            entries.forEachIndexed { index, entry ->
                TransactionRow(entry, showPending = !real, onClick = { onEntry(entry) })
                if (index != entries.lastIndex) HorizontalDivider(Modifier.padding(horizontal = Space.medium), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionRow(entry: JournalEntry, showPending: Boolean = true, onClick: () -> Unit) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    val amountColor = if (entry.voided) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.view_details, entryTitle(entry)), onClick = onClick)
        .semantics(mergeDescendants = true) {}.padding(horizontal = Space.medium, vertical = 12.dp).heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        IconBadge(if (entry.isExpense) R.drawable.ic_shopping else R.drawable.ic_sale, accent = entry.isExpense)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entryTitle(entry), style = MaterialTheme.typography.labelLarge, color = if (entry.voided) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified)
            if (entry.isExpense || entry.customer.isNotBlank() || entry.channel != "Langsung") {
                Text(if (entry.isExpense) pluralStringResource(R.plurals.item_count, entry.lines.size, entry.lines.size) else entry.customer.ifEmpty { stringResource(R.string.daily_total) },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val showSaleStatus = !entry.voided && !entry.isExpense && !entry.isReceipt
            val showSyncStatus = entry.syncState == "failed" || (showPending && entry.syncState.isNotEmpty())
            if (entry.voided || showSaleStatus || showSyncStatus) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.tiny), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                    if (entry.voided) {
                        StatusBadge(stringResource(R.string.voided), StatusTone.Voided)
                    } else if (showSaleStatus) {
                        val settled = entry.immediatePayment || entry.received == entry.amount
                        StatusBadge(
                            text = stringResource(if (entry.immediatePayment) R.string.paid_payment_received else if (entry.received == entry.amount) R.string.paid else R.string.unpaid),
                            tone = if (settled) StatusTone.Paid else StatusTone.Unpaid,
                        )
                    }
                    if (showSyncStatus) {
                        StatusBadge(
                            text = stringResource(if (entry.syncState == "failed") R.string.sync_review else R.string.sync_pending),
                            tone = if (entry.syncState == "failed") StatusTone.Review else StatusTone.Voided,
                        )
                    }
                }
            }
            if (largeText) AmountText(entry.amount, style = MaterialTheme.typography.titleMedium, color = amountColor)
        }
        if (!largeText) AmountText(entry.amount, style = MaterialTheme.typography.titleMedium, color = amountColor)
        if (!largeText) AppIcon(R.drawable.ic_next, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
internal fun Detail(entry: JournalEntry, notice: String, onEdit: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (notice.isNotEmpty()) Text(notice, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary)
        SectionTitle(entryTitle(entry))
        Text(dateLabel(LocalDate.parse(entry.date)), color = MaterialTheme.colorScheme.onSurfaceVariant)
        AmountText(entry.amount, style = MaterialTheme.typography.headlineLarge)
        Surface(shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(Space.large), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                if (entry.isExpense) entry.lines.forEach { MoneyRow(lineLabel(it), it.amount) }
                else {
                    Text(stringResource(R.string.channel_value, channelLabel(entry.channel)))
                    if (entry.customer.isNotEmpty()) Text(stringResource(R.string.customer_value, entry.customer))
                    MoneyRow(stringResource(R.string.received), entry.received)
                    MoneyRow(stringResource(R.string.unpaid), entry.amount - entry.received)
                    Text(stringResource(R.string.receipt_date, if (entry.received > 0) dateLabel(LocalDate.parse(entry.date)) else stringResource(R.string.none_yet)), style = MaterialTheme.typography.bodyMedium)
                    if (entry.channel != "Langsung") Text(stringResource(R.string.sales_after_fees), style = MaterialTheme.typography.bodyMedium)
                }
                if (entry.note.isNotEmpty()) Text(entry.note)
            }
        }
        Button(onClick = onEdit, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.medium) { Text(stringResource(R.string.edit_sample)) }
        Text(stringResource(R.string.sample_edit_note), style = MaterialTheme.typography.bodyMedium)
    }
    }
}

@Composable
internal fun MonthlyRecap(entries: List<JournalEntry>, month: YearMonth, onMonth: (YearMonth) -> Unit, realRecords: List<BookRecord>? = null, onDay: (String) -> Unit) {
    val monthly = entries.filter { YearMonth.from(LocalDate.parse(it.date)) == month }
    val days = recapDays(entries, month, realRecords)
    val figures = BookTotals(days.fold(java.math.BigInteger.ZERO) { sum, day -> sum + day.figures.sales },
        days.fold(java.math.BigInteger.ZERO) { sum, day -> sum + day.figures.received },
        days.fold(java.math.BigInteger.ZERO) { sum, day -> sum + day.figures.expenses })
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 1200.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onMonth(month.minusMonths(1)) }, modifier = Modifier.size(48.dp)) { AppIcon(R.drawable.ic_back, description = stringResource(R.string.previous_month)) }
            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", LocalConfiguration.current.locales[0])), style = MaterialTheme.typography.titleLarge,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f).padding(horizontal = Space.small))
            IconButton(onClick = { onMonth(month.plusMonths(1)) }, modifier = Modifier.size(48.dp)) { AppIcon(R.drawable.ic_next, description = stringResource(R.string.next_month)) }
        }
        BoxWithConstraints {
            if (maxWidth >= 840.dp) Row(horizontalArrangement = Arrangement.spacedBy(Space.section), verticalAlignment = Alignment.Top) {
                Column(Modifier.width(360.dp)) { MonthlySummary(figures) }
                MonthlyChart(days, month, Modifier.weight(1f))
            } else Column(verticalArrangement = Arrangement.spacedBy(Space.large)) { MonthlySummary(figures); MonthlyChart(days, month) }
        }
        ChannelSummary(monthly)
        SectionTitle(stringResource(R.string.by_day))
        if (monthly.isEmpty()) Text(stringResource(if (realRecords == null) R.string.month_empty else R.string.month_empty_records))
        days.filter { it.hasRecords }.asReversed().forEach { day ->
            LedgerSurface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().testTag("recap-day-${day.date}").clickable(role = Role.Button) { onDay(day.date.toString()) }) {
                Column(Modifier.padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(dateLabel(day.date), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        AppIcon(R.drawable.ic_next)
                    }
                    MoneyRow(stringResource(R.string.net_sales), day.figures.sales)
                    MoneyRow(stringResource(R.string.shopping), day.figures.expenses)
                    MoneyRow(stringResource(R.string.received), day.figures.received)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    MoneyRow(stringResource(R.string.sales_shopping_difference), day.figures.sales - day.figures.expenses)
                }
            }
        }
    }
    }
}

@Composable
internal fun ChannelSummary(entries: List<JournalEntry>, modifier: Modifier = Modifier) {
    val channels = channelSales(entries)
    LedgerSurface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.small)) {
            SectionTitle(stringResource(R.string.by_channel))
            Column {
                channels.forEachIndexed { index, (channel, amount) ->
                    Row(Modifier.padding(vertical = Space.tiny), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.small)) {
                        IconBadge(channelIcon(channel), accent = channel == "Langsung")
                        Column(Modifier.weight(1f)) {
                            MoneyRow(channelLabel(channel), amount)
                        }
                    }
                    if (index != channels.lastIndex) HorizontalDivider(Modifier.padding(start = 48.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
                val gofood = channels.filter { it.first in listOf("GoFood", "GoFood - Mamat", "GoFood - Gito") }
                    .fold(java.math.BigInteger.ZERO) { sum, channel -> sum + channel.second }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MoneyRow(stringResource(R.string.gofood_combined), gofood)
            }
        }
    }
}
