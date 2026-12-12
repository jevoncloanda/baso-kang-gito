package id.basokanggito.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotebookUxGuardsTest {
    @Test
    fun normalizesValidIndonesianRupiahFormattingToExactIntegerDigits() {
        val validCases = mapOf(
            "" to "",
            "   " to "",
            "25000" to "25000",
            " 25000 " to "25000",
            "25.000" to "25000",
            "Rp 25.000" to "25000",
            "Rp25.000" to "25000",
            "Rp. 25.000" to "25000",
            "rp\u00A01.250.000" to "1250000",
            "IDR 50.000" to "50000",
            "Rp 25.000,00" to "25000",
            "Rp 25.000,-" to "25000",
            "25000,00" to "25000",
            "25000,-" to "25000",
        )
        for ((input, expected) in validCases) {
            val normalized = normalizeRupiahInput(input)
            assertEquals("input=$input", expected, normalized)
            if (expected.isNotEmpty()) {
                assertEquals("amount=$input", expected.toLong(), positiveAmount(normalized))
            }
        }
    }

    @Test
    fun leavesAmbiguousOrInvalidRupiahInputUnnormalizedForInlineValidation() {
        val invalidCases = listOf(
            "25,000",
            "25.5",
            "25.50",
            "25.000,50",
            "0.500",
            "-25.000",
            "Rp -25.000",
            "25rb",
            "25k",
            "abc",
            "Rp ",
            "1.23.456",
        )
        for (input in invalidCases) {
            val normalized = normalizeRupiahInput(input)
            assertEquals("input=$input", input, normalized)
            assertFalse("input=$input should not be pure digits", normalized.all(Char::isDigit))
            assertNull("input=$input should not parse as positive amount", positiveAmount(normalized))
        }
    }

    @Test
    fun parkedCustomerDraftDoesNotHijackActiveFormsOnRestoration() {
        for (active in listOf("sale", "expense", "receipt", "catalog_picker", "detail", "shopping_recap")) {
            assertFalse("saved=$active restored=$active", shouldRestoreCustomerForm(active, active))
            assertFalse("saved=journal restored=$active", shouldRestoreCustomerForm("journal", active))
            assertFalse("saved=$active restored=journal", shouldRestoreCustomerForm(active, "journal"))
        }
        for (screen in listOf("customers", "customer_picker", "recap")) {
            assertFalse("saved=$screen", shouldRestoreCustomerForm(screen, "journal"))
        }
        assertTrue("rotating on customer_form preserves it over parked sale", shouldRestoreCustomerForm("customer_form", "sale"))
        assertTrue("rotating on customer_form preserves it on journal", shouldRestoreCustomerForm("customer_form", "journal"))
        assertTrue("cold start with only customer draft opens customer_form", shouldRestoreCustomerForm("journal", "journal"))
    }
}
