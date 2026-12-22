package id.basokanggito.app.data

const val PosSourceCounter = "direct"
const val PosMaxLines = 100
const val PosMaxQuantity = 999
const val PosMaxNoteLength = 1000

enum class PosServiceType {
    DINE_IN,
    TAKEAWAY;

    companion object {
        fun parse(value: String): PosServiceType = entries.firstOrNull { it.name == value } ?: DINE_IN
    }
}

enum class PosOrderStatus {
    OPEN,
    CLOSED,
    CANCELLED,
    VOIDED;

    companion object {
        fun parse(value: String): PosOrderStatus = entries.firstOrNull { it.name == value } ?: OPEN
    }
}

enum class PosPaymentMode {
    CASH,
    TRANSFER,
    BON,
}

internal fun validatePosPayment(mode: PosPaymentMode, customerId: String?, total: Long, cashTendered: Long?): String? {
    require(total in 1..MaxAmount) { "invalid_amount" }
    if (mode == PosPaymentMode.CASH && cashTendered != null) {
        require(posCashChange(total, cashTendered) != null) { "cash_insufficient" }
    }
    val resolvedCustomer = customerId?.takeIf { it.isNotBlank() }?.let(::validId)
    require(mode != PosPaymentMode.BON || resolvedCustomer != null) { "customer_required" }
    return resolvedCustomer
}

data class PosMenuItem(
    val id: String,
    val name: String,
    val price: Long,
    val category: String = "",
    val sortOrder: Int = 0,
    val isAvailable: Boolean = true,
    val active: Boolean = true,
    val updatedAt: String = "",
    val version: Int = 0,
)

data class PosOrderLine(
    val id: String,
    val orderId: String,
    val menuItemId: String?,
    val nameSnapshot: String,
    val unitPriceSnapshot: Long,
    val quantity: Int,
    val lineNote: String = "",
    val sortOrder: Int = 0,
) {
    val subtotal: Long get() = posLineSubtotal(unitPriceSnapshot, quantity)
}

data class PosOrder(
    val id: String,
    val businessDate: String,
    val orderNumber: Int,
    val label: String = "",
    val serviceType: PosServiceType = PosServiceType.DINE_IN,
    val source: String = PosSourceCounter,
    val status: PosOrderStatus = PosOrderStatus.OPEN,
    val note: String = "",
    val linkedSaleId: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
    val closedAt: String? = null,
    val lines: List<PosOrderLine> = emptyList(),
) {
    val itemCount: Int get() = lines.sumOf { it.quantity }
    val total: Long get() = posOrderTotal(lines) ?: 0L
}

fun posLineSubtotal(unitPrice: Long, quantity: Int): Long {
    require(unitPrice in 1..MaxAmount) { "invalid_amount" }
    require(quantity in 1..PosMaxQuantity) { "invalid_quantity" }
    val product = Math.multiplyExact(unitPrice, quantity.toLong())
    require(product in 1..MaxAmount) { "amount_overflow" }
    return product
}

fun posOrderTotal(lines: List<PosOrderLine>): Long? {
    if (lines.isEmpty()) return null
    return try {
        var sum = 0L
        for (line in lines) {
            val lineTotal = posLineSubtotal(line.unitPriceSnapshot, line.quantity)
            sum = Math.addExact(sum, lineTotal)
            if (sum > MaxAmount) return null
        }
        sum.takeIf { it in 1..MaxAmount }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

fun formatPosSaleNote(order: PosOrder, maxLength: Int = PosMaxNoteLength): String {
    require(maxLength >= 1) { "invalid_max_length" }
    val trimmedLabel = order.label.trim()
    val header = when {
        trimmedLabel.isNotEmpty() -> "Pesanan #${order.orderNumber} ($trimmedLabel)"
        order.serviceType == PosServiceType.TAKEAWAY -> "Pesanan #${order.orderNumber} (Bungkus)"
        else -> "Pesanan #${order.orderNumber}"
    }
    val itemSummary = order.lines
        .sortedWith(compareBy<PosOrderLine> { it.sortOrder }.thenBy { it.id })
        .joinToString(", ") { line ->
            val name = line.nameSnapshot.trim()
            val note = line.lineNote.trim()
            if (note.isEmpty()) "${line.quantity}x $name" else "${line.quantity}x $name ($note)"
        }
    val orderNote = order.note.trim()
    val raw = buildString {
        append(header)
        if (itemSummary.isNotEmpty()) {
            append(": ")
            append(itemSummary)
        }
        if (orderNote.isNotEmpty()) {
            append(" · ")
            append(orderNote)
        }
    }
    if (raw.length <= maxLength) return raw
    if (maxLength == 1) return "…"
    return raw.take(maxLength - 1).trimEnd() + "…"
}

fun posQuickCashAmounts(total: Long): List<Long> {
    if (total !in 1..MaxAmount) return emptyList()
    val candidates = linkedSetOf(total)
    val rounded = buildList {
        if (total % 5_000L != 0L) add(((total / 5_000L) + 1L) * 5_000L)
        if (total % 10_000L != 0L) add(((total / 10_000L) + 1L) * 10_000L)
        add(((total / 50_000L) + 1L) * 50_000L)
        add(((total / 100_000L) + 1L) * 100_000L)
    }.filter { it > total && it <= MaxAmount }
    val commonBills = listOf(10_000L, 20_000L, 50_000L, 100_000L, 150_000L, 200_000L, 500_000L)
        .filter { it > total && it <= MaxAmount }
    (rounded + commonBills).distinct().sorted().forEach { amount ->
        if (candidates.size < 4) candidates.add(amount)
    }
    return candidates.toList()
}

fun posCashChange(total: Long, tendered: Long?): Long? {
    if (total !in 1..MaxAmount || tendered == null) return null
    if (tendered < total || tendered > MaxAmount) return null
    return tendered - total
}

fun posNoteParts(note: String): List<String> =
    note.split(',').map { it.trim() }.filter { it.isNotEmpty() }

fun posNoteHasChip(note: String, chip: String): Boolean {
    val target = chip.trim()
    if (target.isEmpty()) return false
    return posNoteParts(note).any { it.equals(target, ignoreCase = true) }
}

fun togglePosNoteChip(note: String, chip: String): String {
    val target = chip.trim()
    if (target.isEmpty()) return note.trim()
    val parts = posNoteParts(note).toMutableList()
    val existingIndex = parts.indexOfFirst { it.equals(target, ignoreCase = true) }
    if (existingIndex >= 0) {
        parts.removeAt(existingIndex)
    } else {
        parts.add(target)
    }
    return parts.joinToString(", ").take(200)
}
