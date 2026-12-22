package id.basokanggito.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PosModelsTest {
    private fun line(name: String, price: Long, qty: Int, note: String = "", sort: Int = 0) = PosOrderLine(
        id = "line-$sort-$name",
        orderId = "order-1",
        menuItemId = "menu-$sort",
        nameSnapshot = name,
        unitPriceSnapshot = price,
        quantity = qty,
        lineNote = note,
        sortOrder = sort,
    )

    @Test
    fun bonRequiresAnExplicitCustomerAndPaidCheckoutValidatesTender() {
        val customerId = "12cefd9e-34ae-4c13-a9eb-bce589ad431c"
        assertEquals(customerId, validatePosPayment(PosPaymentMode.BON, customerId, 30_000L, null))
        assertEquals("customer_required", runCatching {
            validatePosPayment(PosPaymentMode.BON, null, 30_000L, null)
        }.exceptionOrNull()?.message)
        assertTrue(runCatching {
            validatePosPayment(PosPaymentMode.BON, "Pak Budi", 30_000L, null)
        }.isFailure)
        assertNull(validatePosPayment(PosPaymentMode.TRANSFER, null, 30_000L, null))
        assertEquals("cash_insufficient", runCatching {
            validatePosPayment(PosPaymentMode.CASH, null, 30_000L, 25_000L)
        }.exceptionOrNull()?.message)
    }

    @Test
    fun calculatesExactIntegerRupiahTotalsAndGuardsOverflow() {
        val lines = listOf(
            line("Bakso Jumbo", 25_000L, 2, sort = 0),
            line("Es Teh", 5_000L, 3, sort = 1),
        )
        assertEquals(50_000L, lines[0].subtotal)
        assertEquals(15_000L, lines[1].subtotal)
        assertEquals(65_000L, posOrderTotal(lines))
        assertNull(posOrderTotal(emptyList()))
        assertNull(posOrderTotal(listOf(line("Zero", 0L, 1))))
        assertNull(posOrderTotal(listOf(line("Neg", -5_000L, 1))))
        assertNull(posOrderTotal(listOf(line("ZeroQty", 10_000L, 0))))
        assertNull(posOrderTotal(listOf(line("HugeQty", 10_000L, PosMaxQuantity + 1))))
        assertNull(posOrderTotal(listOf(line("Overflow", MaxAmount, 2))))
        assertNull(
            posOrderTotal(
                listOf(
                    line("Half1", MaxAmount, 1, sort = 0),
                    line("Half2", 1L, 1, sort = 1),
                ),
            ),
        )
    }

    @Test
    fun formatsDeterministicSaleNoteAndTruncatesWithinBookRecordLimit() {
        val dineIn = PosOrder(
            id = "o1",
            businessDate = "2026-12-13",
            orderNumber = 2,
            label = "Meja 3",
            serviceType = PosServiceType.DINE_IN,
            note = "Sambal pisah",
            lines = listOf(
                line("Es Teh", 5_000L, 1, sort = 1),
                line("Bakso Jumbo", 25_000L, 2, note = "tanpa mie", sort = 0),
            ),
        )
        assertEquals(
            "Pesanan #2 (Meja 3): 2x Bakso Jumbo (tanpa mie), 1x Es Teh · Sambal pisah",
            formatPosSaleNote(dineIn),
        )

        val takeaway = dineIn.copy(orderNumber = 5, label = "", serviceType = PosServiceType.TAKEAWAY, note = "")
        assertEquals(
            "Pesanan #5 (Bungkus): 2x Bakso Jumbo (tanpa mie), 1x Es Teh",
            formatPosSaleNote(takeaway),
        )

        val hugeLines = (1..80).map { idx ->
            line("Bakso Spesial Paket Keluarga Nomor $idx", 20_000L, 1, sort = idx)
        }
        val hugeOrder = dineIn.copy(lines = hugeLines)
        val truncated = formatPosSaleNote(hugeOrder)
        assertTrue("Note length ${truncated.length} exceeded $PosMaxNoteLength", truncated.length <= PosMaxNoteLength)
        assertTrue(truncated.endsWith("…"))
        assertEquals(truncated, formatPosSaleNote(hugeOrder))
    }

    @Test
    fun suggestsPracticalQuickCashAmountsAndComputesExactChange() {
        assertEquals(listOf(17_000L, 20_000L, 50_000L, 100_000L), posQuickCashAmounts(17_000L))
        assertEquals(listOf(25_000L, 30_000L, 50_000L, 100_000L), posQuickCashAmounts(25_000L))
        assertEquals(listOf(50_000L, 55_000L, 60_000L, 70_000L).size, posQuickCashAmounts(50_000L).size)
        val forFifty = posQuickCashAmounts(50_000L)
        assertEquals(50_000L, forFifty.first())
        assertTrue(forFifty.zipWithNext().all { (a, b) -> a < b })
        assertTrue(forFifty.all { it <= MaxAmount })
        assertEquals(emptyList<Long>(), posQuickCashAmounts(0L))

        assertEquals(0L, posCashChange(35_000L, 35_000L))
        assertEquals(15_000L, posCashChange(35_000L, 50_000L))
        assertNull(posCashChange(35_000L, 30_000L))
        assertNull(posCashChange(35_000L, null))
        assertNull(posCashChange(0L, 10_000L))
    }

    @Test
    fun togglesQuickNotePresetsAndFormatsSplitLinesCleanly() {
        var note = togglePosNoteChip("", "Tanpa seledri")
        assertEquals("Tanpa seledri", note)
        assertTrue(posNoteHasChip(note, "tanpa seledri"))

        note = togglePosNoteChip(note, "Pedas")
        assertEquals("Tanpa seledri, Pedas", note)
        note = togglePosNoteChip(note, "Tanpa seledri")
        assertEquals("Pedas", note)

        val splitOrder = PosOrder(
            id = "o-split",
            businessDate = "2026-12-13",
            orderNumber = 1,
            lines = listOf(
                line("Mie Ayam", 14_000L, 2, note = "", sort = 0),
                line("Mie Ayam", 14_000L, 1, note = "Tanpa seledri, Pedas", sort = 1),
            ),
        )
        assertEquals(
            "Pesanan #1: 2x Mie Ayam, 1x Mie Ayam (Tanpa seledri, Pedas)",
            formatPosSaleNote(splitOrder),
        )
    }
}
