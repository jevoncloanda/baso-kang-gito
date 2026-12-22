package id.basokanggito.app

import android.content.res.Configuration
import android.os.Build
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import id.basokanggito.app.data.*
import id.basokanggito.app.ui.BasoTheme
import id.basokanggito.app.ui.FunctionalNotebook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.math.BigInteger
import java.util.Locale

class PosUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as IsolatedNotebookApplication

    @Before
    fun isolate() {
        app.resetRepository()
        compose.activityRule.scenario.onActivity {
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // This activity belongs to the validation APK and displays synthetic fixtures only.
            if (Build.VERSION.SDK_INT >= 27) {
                it.setShowWhenLocked(true)
                it.setTurnScreenOn(true)
            }
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun expandedIndonesianCheckoutKeepsStockAndPaymentControlsReachableAtLargeText() {
        runBlocking {
            val menuItem = app.repository.savePosMenuItem(name = "Mi Ayam", price = 15_000L, category = "Mie")
            app.repository.savePosMenuItem(name = "Es Teh", price = 5_000L, category = "Minuman", isAvailable = false)
            val order = app.repository.createPosOrder()
            app.repository.addPosOrderLine(order.id, menuItem.id, quantity = 2)
        }
        compose.setContent {
            val context = LocalContext.current
            val config = Configuration(LocalConfiguration.current).apply { setLocale(Locale.forLanguageTag("id")) }
            // Simulate expanded width on the test phone while increasing the font scale.
            CompositionLocalProvider(
                LocalContext provides context.createConfigurationContext(config),
                LocalConfiguration provides config,
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
            ) {
                BasoTheme(darkTheme = true) { FunctionalNotebook() }
            }
        }
        awaitText("Kasir")
        compose.onNodeWithText("Kasir").performClick()
        awaitTag("pos-split")
        awaitText("Habis")
        compose.onNodeWithTag("pos-pay").performClick()
        awaitTag("pos-checkout-total")
        compose.onNodeWithTag("pos-money-received").performScrollTo().assertIsOn()
        compose.onNodeWithTag("pos-money-received").performClick().assertIsOff()
        compose.onNodeWithTag("pos-bon-customer").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun menuCreationParallelOrdersCashChangeAndBonCheckout() {
        runBlocking {
            app.repository.submitCustomer(
                newId(),
                0,
                JSONObject().put("name", "Pak Budi").put("phone", "081234567890"),
            )
        }

        compose.setContent { BasoTheme { FunctionalNotebook() } }
        awaitText("Add sale")

        // 1. Create menu items via Tools -> Menu list
        compose.onNodeWithText("Tools").performClick()
        awaitText("Menu list")
        compose.onNodeWithText("Menu list").performScrollTo().performClick()
        awaitTag("pos-menu-add")

        fun addMenuItem(name: String, price: String) {
            compose.onNodeWithTag("pos-menu-add").performClick()
            awaitText("Menu name")
            compose.onNodeWithText("Menu name").performTextInput(name)
            compose.onNodeWithText("Price").performTextInput(price)
            compose.onNodeWithText("Save").performClick()
            awaitText(name)
        }

        addMenuItem("Bakso Jumbo", "25000")
        addMenuItem("Es Teh", "5000")

        // Return to main tabs and open POS tab
        compose.onNodeWithContentDescription("Back").performClick()
        awaitText("Menu list")
        compose.onNodeWithContentDescription("Back").performClick()
        awaitText("POS")
        compose.onNodeWithText("POS").performClick()
        awaitTag("pos-new-order")

        // 2. Open Order #1, add 2x Bakso Jumbo + 1x Es Teh, tap Save for later
        compose.onNodeWithTag("pos-new-order").performClick()
        awaitText("Order #1")
        compose.onAllNodesWithText("Bakso Jumbo").onFirst().performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Add Bakso Jumbo").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Bakso Jumbo").onFirst().performScrollTo().performClick()
        compose.onAllNodesWithText("Es Teh").onFirst().performScrollTo().performClick()
        awaitText("Rp 55.000")
        compose.onNodeWithTag("pos-save-later").performClick()
        awaitTag("pos-new-order")
        awaitText("Order #1")

        // Open parallel Order #2 (Takeaway), add 1x Bakso Jumbo, tap Save for later
        compose.onNodeWithTag("pos-new-order").performClick()
        awaitText("Order #2")
        compose.onNode(hasText("Takeaway") and isSelectable()).performScrollTo().performClick()
        compose.onAllNodesWithText("Bakso Jumbo").onFirst().performScrollTo().performClick()
        awaitText("Rp 25.000")
        compose.onNodeWithTag("pos-save-later").performClick()
        awaitTag("pos-new-order")
        awaitText("Order #1")
        awaitText("Order #2")

        // Reopen Order #1, add one more Es Teh (total Rp 60.000), checkout via Cash with Rp 100.000
        compose.onNodeWithText("Order #1").performClick()
        awaitTag("pos-pay")
        compose.onNodeWithContentDescription("Add Es Teh").performScrollTo().performClick()
        awaitText("Rp 60.000")
        compose.onNodeWithTag("pos-pay").performClick()
        awaitTag("pos-confirm-pay")

        compose.onNodeWithTag("pos-money-received").performScrollTo().assertIsOn()
        compose.onNodeWithText("Rp 100.000").performScrollTo().performClick()
        awaitText("Rp 40.000")
        compose.onNodeWithTag("pos-confirm-pay").performClick()
        awaitText("Sale recorded in the Daily Notebook.")

        // Verify one Direct sale in Daily Book + Room
        compose.onNodeWithText("Daily Book").performClick()
        awaitText("Rp 60.000")
        val afterCashSales = runBlocking {
            app.repository.state.first().records.filter { it.kind == "sale" && !it.voided }
        }
        Assert.assertEquals(1, afterCashSales.size)
        Assert.assertEquals("langsung", afterCashSales.single().channel)
        Assert.assertEquals(60_000L, afterCashSales.single().amount)
        Assert.assertEquals("Pesanan #1: 2x Bakso Jumbo, 2x Es Teh", afterCashSales.single().note)

        // 3. Reopen Order #2 and checkout via Bon for Pak Budi
        compose.onNodeWithText("POS").performClick()
        awaitText("Order #2")
        compose.onNodeWithText("Order #2").performClick()
        awaitTag("pos-pay")
        compose.onNodeWithTag("pos-pay").performClick()
        awaitTag("pos-confirm-pay")

        compose.onNodeWithTag("pos-money-received").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithTag("pos-money-received").assertIsOff()
        compose.onNodeWithTag("pos-bon-customer").performScrollTo().performClick()
        awaitText("Pak Budi")
        compose.onNodeWithText("Pak Budi").performClick()
        awaitTag("pos-confirm-pay")
        compose.onNodeWithTag("pos-confirm-pay").performClick()
        awaitText("Sale recorded in the Daily Notebook.")

        // Verify Pak Budi's Bon balance updates in Customers & Bon and Room
        compose.onNodeWithText("Customers").performClick()
        awaitText("Pak Budi")
        awaitText("Rp 25.000")

        val finalState = runBlocking { app.repository.state.first() }
        val pakBudi = finalState.customers.single { it.name == "Pak Budi" }
        Assert.assertEquals(BigInteger.valueOf(25_000L), customerOutstanding(pakBudi.id, finalState.records))
        Assert.assertTrue(runBlocking { app.repository.posOpenOrders.first() }.isEmpty())
    }
}
