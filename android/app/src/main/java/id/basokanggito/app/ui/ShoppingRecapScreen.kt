package id.basokanggito.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import id.basokanggito.app.R
import id.basokanggito.app.data.BookRecord
import id.basokanggito.app.data.CatalogItem
import id.basokanggito.app.data.shoppingRecap
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

@Composable
internal fun ShoppingRecapScreen(
    records: List<BookRecord>,
    catalog: List<CatalogItem>,
    month: YearMonth,
    onMonth: (YearMonth) -> Unit,
    selectedKey: String,
    onSelectItem: (String) -> Unit,
) {
    val recap = remember(records, catalog, month) { shoppingRecap(records, catalog, month) }
    val listState = key(month) { rememberLazyListState() }
    val selected = recap.items.firstOrNull { it.key == selectedKey }
    val locale = LocalConfiguration.current.locales[0]
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val content = Modifier.widthIn(max = 640.dp).fillMaxSize()
        if (selectedKey.isNotEmpty()) {
            LazyColumn(content, contentPadding = PaddingValues(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                item {
                    LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (selected != null) {
                                SectionTitle(selected.name ?: stringResource(R.string.shopping_recap_unattributed))
                                AmountText(selected.total, style = MaterialTheme.typography.headlineMedium)
                            }
                        }
                    }
                }
                item { SectionTitle(stringResource(R.string.shopping_recap_purchases)) }
                if (selected == null) {
                    item { Text(stringResource(R.string.shopping_recap_no_purchases)) }
                } else {
                    item {
                        LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth()) {
                                selected.purchases.forEachIndexed { index, purchase ->
                                    Box(Modifier.fillMaxWidth().padding(horizontal = Space.medium, vertical = 12.dp)) {
                                        MoneyRow(dateLabel(LocalDate.parse(purchase.date)), purchase.amount)
                                    }
                                    if (index != selected.purchases.lastIndex) HorizontalDivider(Modifier.padding(horizontal = Space.medium), color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(content, state = listState, contentPadding = PaddingValues(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.medium)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.small)) {
                        ShoppingPeriodSelector(month, onMonth)
                        LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                            Column(Modifier.padding(Space.medium), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
                                Text(
                                    stringResource(R.string.shopping_total),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AmountText(recap.total, style = MaterialTheme.typography.headlineLarge)
                            }
                        }
                        if (recap.items.isEmpty()) {
                            Text(stringResource(R.string.shopping_recap_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (recap.items.isNotEmpty()) {
                    item {
                        LedgerSurface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth()) {
                                recap.items.forEachIndexed { index, spend ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable(role = Role.Button) { onSelectItem(spend.key) }
                                            .heightIn(min = 56.dp)
                                            .padding(horizontal = Space.medium, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Space.small),
                                    ) {
                                        Text(
                                            text = spend.name ?: stringResource(R.string.shopping_recap_unattributed),
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                        AmountText(spend.total, style = MaterialTheme.typography.titleMedium)
                                        AppIcon(R.drawable.ic_next)
                                    }
                                    if (index != recap.items.lastIndex) HorizontalDivider(Modifier.padding(horizontal = Space.medium), color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShoppingPeriodSelector(month: YearMonth, onMonth: (YearMonth) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val months = Month.entries.map { it.getDisplayName(TextStyle.FULL_STANDALONE, locale) }
    val years = 2000..2099
    var picker by rememberSaveable { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.small), verticalArrangement = Arrangement.spacedBy(Space.tiny)) {
        listOf(
            "month" to months[month.monthValue - 1],
            "year" to month.year.toString(),
        ).forEach { (kind, label) ->
            Row(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .clickable(role = Role.Button) { picker = kind }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = Space.small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.tiny),
            ) {
                Text(label, style = MaterialTheme.typography.titleLarge)
                Icon(
                    painter = painterResource(R.drawable.ic_next),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).rotate(90f),
                )
            }
        }
    }
    if (picker.isNotEmpty()) {
        val pickingMonth = picker == "month"
        val choices = if (pickingMonth) months else years.map(Int::toString)
        val selectedIndex = if (pickingMonth) month.monthValue - 1 else month.year - years.first
        val firstVisibleIndex = (selectedIndex - 2).coerceAtLeast(0)
        val title = if (pickingMonth) R.string.shopping_recap_choose_month else R.string.shopping_recap_choose_year
        AlertDialog(
            onDismissRequest = { picker = "" },
            shape = MaterialTheme.shapes.large,
            title = { Text(stringResource(title)) },
            text = {
                LazyColumn(
                    Modifier.heightIn(max = 300.dp),
                    state = rememberLazyListState(initialFirstVisibleItemIndex = firstVisibleIndex),
                ) {
                    items(choices.size) { index ->
                        val isSelected = index == selectedIndex
                        val onPickChoice = {
                            val selection =
                                if (pickingMonth) month.withMonth(index + 1)
                                else month.withYear(years.first + index)
                            onMonth(selection)
                            picker = ""
                        }
                        if (isSelected) {
                            FilledTonalButton(
                                onClick = onPickChoice,
                                shape = MaterialTheme.shapes.small,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(choices[index]) }
                        } else {
                            TextButton(
                                onClick = onPickChoice,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) { Text(choices[index]) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { picker = "" }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
