package id.basokanggito.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import id.basokanggito.app.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PosDataTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun migrationFromV3ToV5PreservesExistingLedgerAndEnablesPosSync() = runBlocking {
        val dbName = "test-pos-migration-${newId()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val recordId = newId()
        val customerId = newId()
        val catalogId = newId()
        val opId = newId()
        val sampleRecord = BookRecord(
            id = recordId,
            kind = "sale",
            date = "2026-12-12",
            version = 1,
            amount = 45_000L,
            channel = "langsung",
            customer = "Bu Ani",
            receipts = listOf(Payment(newId(), "2026-12-12", 45_000L, "cash")),
        ).json().toString()
        val sampleCustomer = Customer(id = customerId, version = 1, name = "Bu Ani", phone = "08123456").json().toString()
        val sampleCatalog = CatalogItem(id = catalogId, version = 1, name = "Daging", unit = "kg").json().toString()
        val sampleOp = JSONObject()
            .put("id", opId)
            .put("recordId", recordId)
            .put("expectedVersion", 0)
            .put("action", "save_sale")
            .put("data", JSONObject().put("date", "2026-12-12").put("amount", "45000").put("channel", "langsung").put("paid", false))
            .toString()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS `book_records` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `payload` TEXT NOT NULL, `serverPayload` TEXT, PRIMARY KEY(`id`))")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS `customers` (`id` TEXT NOT NULL, `payload` TEXT NOT NULL, `serverPayload` TEXT, PRIMARY KEY(`id`))")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS `shopping_catalog` (`id` TEXT NOT NULL, `payload` TEXT NOT NULL, `serverPayload` TEXT, PRIMARY KEY(`id`))")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS `pending_operations` (`sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `operationId` TEXT NOT NULL, `recordId` TEXT NOT NULL, `payload` TEXT NOT NULL, `beforePayload` TEXT, `state` TEXT NOT NULL, `error` TEXT NOT NULL)")
            sqlite.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_operations_recordId` ON `pending_operations` (`recordId`)")
            sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_pending_operations_operationId` ON `pending_operations` (`operationId`)")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS `notebook_meta` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))")
            sqlite.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            sqlite.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '9c0cc8f98100ba055daf0bad89e41719')")

            sqlite.execSQL("INSERT INTO book_records (id, date, payload, serverPayload) VALUES (?, ?, ?, NULL)", arrayOf(recordId, "2026-12-12", sampleRecord))
            sqlite.execSQL("INSERT INTO customers (id, payload, serverPayload) VALUES (?, ?, NULL)", arrayOf(customerId, sampleCustomer))
            sqlite.execSQL("INSERT INTO shopping_catalog (id, payload, serverPayload) VALUES (?, ?, NULL)", arrayOf(catalogId, sampleCatalog))
            sqlite.execSQL("INSERT INTO pending_operations (operationId, recordId, payload, beforePayload, state, error) VALUES (?, ?, ?, NULL, 'pending', '')", arrayOf(opId, recordId, sampleOp))
            sqlite.execSQL("INSERT INTO notebook_meta (`key`, `value`) VALUES ('cursor', '7')")
            sqlite.version = 3
        }

        val migrated = Room.databaseBuilder(context, NotebookDatabase::class.java, dbName)
            .addMigrations(CustomerMigration, ShoppingCatalogMigration, PosMigration, PosSyncMigration)
            .build()
        try {
            val repo = NotebookRepository(migrated)
            assertEquals(listOf(recordId), repo.dao.records().map { it.id })
            assertEquals(listOf(customerId), repo.dao.customers().map { it.id })
            assertEquals(listOf(catalogId), repo.dao.catalog().map { it.id })
            assertEquals(listOf(opId), repo.dao.allOperations().map { it.operationId })
            assertEquals("7", repo.dao.meta("cursor"))

            val item = repo.savePosMenuItem(name = "Bakso Biasa", price = 15_000L, category = "Makanan")
            assertEquals("Makanan", repo.posDao.menuItem(item.id)!!.category)
            val order = repo.createPosOrder(label = "Meja 1", businessDate = "2026-12-13")
            val updated = repo.addPosOrderLine(order.id, item.id, quantity = 2)
            assertEquals(30_000L, updated.total)
            assertEquals(PosSourceCounter, updated.source)
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun atomicPosCheckoutPostsDirectSaleIsIdempotentAndPreservesDrafts() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, NotebookDatabase::class.java).build()
        var syncRequests = 0
        try {
            val repo = NotebookRepository(db) { syncRequests++ }
            val bakso = repo.savePosMenuItem(name = "Bakso Jumbo", price = 25_000L)
            val esTeh = repo.savePosMenuItem(name = "Es Teh", price = 5_000L)

            // Park an active Buku Harian draft + recovered edit to prove POS checkout never clears them.
            val parkedDraft = JSONObject().put("route", "sale").put("kind", "sale").put("id", newId()).toString()
            val parkedRecovery = RecoveredEdit(
                local = BookRecord(
                    id = newId(),
                    kind = "sale",
                    date = "2026-12-13",
                    version = 1,
                    amount = 20_000L,
                    channel = "langsung",
                ),
                server = null,
                reason = "Parked edit",
            ).json().toString()
            repo.saveDraft(parkedDraft)
            repo.dao.putMeta(NotebookMeta("recoveredEdit", parkedRecovery))

            val day1 = "2026-12-13"
            val day2 = "2026-12-14"
            val order1 = repo.createPosOrder(label = "Meja 3", serviceType = PosServiceType.DINE_IN, businessDate = day1)
            val order2 = repo.createPosOrder(label = "", serviceType = PosServiceType.TAKEAWAY, businessDate = day1)
            val cancelled = repo.createPosOrder(label = "Batal", businessDate = day1)
            assertEquals(1, order1.orderNumber)
            assertEquals(2, order2.orderNumber)
            assertEquals(3, cancelled.orderNumber)
            repo.cancelPosOrder(cancelled.id)
            val order4 = repo.createPosOrder(label = "Meja 5", businessDate = day1)
            assertEquals(4, order4.orderNumber)
            val nextDayOrder = repo.createPosOrder(label = "Pagi", businessDate = day2)
            assertEquals(1, nextDayOrder.orderNumber)

            // Add lines, then mutate menu price: open order snapshot must stay frozen at 25_000L.
            repo.addPosOrderLine(order1.id, bakso.id, quantity = 2, lineNote = "tanpa mie")
            repo.addPosOrderLine(order1.id, esTeh.id, quantity = 3)
            repo.savePosMenuItem(id = bakso.id, name = "Bakso Jumbo", price = 30_000L)
            val open1 = repo.posDao.orderLines(order1.id)
            assertEquals(25_000L, open1.first { it.menuItemId == bakso.id }.unitPriceSnapshot)

            // Insufficient cash rolls back cleanly and keeps order OPEN.
            val insufficient = runCatching {
                repo.checkoutPosOrder(order1.id, PosPaymentMode.CASH, cashTendered = 50_000L, businessDate = day1)
            }.exceptionOrNull()
            assertEquals("cash_insufficient", insufficient?.message)
            assertEquals("OPEN", repo.posDao.order(order1.id)!!.status)
            assertTrue(repo.dao.records().isEmpty())
            assertEquals(3, repo.dao.allOperations().size)

            // Cash checkout atomically closes order and creates one Direct sale + outbox op.
            val cashSale = repo.checkoutPosOrder(order1.id, PosPaymentMode.CASH, cashTendered = 100_000L, businessDate = day1)
            assertEquals("sale", cashSale.kind)
            assertEquals("pos", cashSale.origin)
            assertEquals(order1.id, cashSale.id)
            val checkout = JSONObject(repo.dao.allOperations().last().payload)
            assertEquals("checkout_pos", checkout.getString("action"))
            assertEquals("25000", checkout.getJSONObject("data").getJSONObject("order")
                .getJSONArray("lines").getJSONObject(0).getString("price"))
            assertEquals("langsung", cashSale.channel)
            assertEquals(65_000L, cashSale.amount)
            assertEquals(65_000L, cashSale.received)
            assertEquals("cash", cashSale.receipts.single().method)
            assertEquals("Pesanan #1 (Meja 3): 2x Bakso Jumbo (tanpa mie), 3x Es Teh", cashSale.note)
            assertEquals("CLOSED", repo.posDao.order(order1.id)!!.status)
            assertEquals(cashSale.id, repo.posDao.order(order1.id)!!.linkedSaleId)
            assertEquals(1, repo.dao.records().size)
            assertEquals(4, repo.dao.allOperations().size)
            assertEquals(4, syncRequests)
            // Parked Buku Harian drafts remain intact.
            assertEquals(parkedDraft, repo.dao.meta("draft"))
            assertEquals(parkedRecovery, repo.dao.meta("recoveredEdit"))

            // Idempotent retry / double-submit returns exact same BookRecord without duplicating ops.
            val retried = repo.checkoutPosOrder(order1.id, PosPaymentMode.CASH, cashTendered = 100_000L, businessDate = day1)
            assertEquals(cashSale.id, retried.id)
            assertEquals(1, repo.dao.records().size)
            assertEquals(4, repo.dao.allOperations().size)
            assertEquals(4, syncRequests)

            // Transfer checkout on order2.
            repo.addPosOrderLine(order2.id, esTeh.id, quantity = 2)
            val transferSale = repo.checkoutPosOrder(order2.id, PosPaymentMode.TRANSFER, businessDate = day1)
            assertEquals(10_000L, transferSale.amount)
            assertEquals(10_000L, transferSale.received)
            assertEquals("transfer", transferSale.receipts.single().method)
            assertEquals("Pesanan #2 (Bungkus): 2x Es Teh", transferSale.note)
            assertEquals(5, syncRequests)

            // Bon checkout requires an active customer; missing customer rolls back cleanly.
            repo.addPosOrderLine(order4.id, bakso.id, quantity = 1)
            val missingCustomer = runCatching {
                repo.checkoutPosOrder(order4.id, PosPaymentMode.BON, customerId = null, businessDate = day1)
            }.exceptionOrNull()
            assertEquals("customer_required", missingCustomer?.message)
            assertEquals("OPEN", repo.posDao.order(order4.id)!!.status)
            assertEquals(2, repo.dao.records().size)

            val bonCustomer = repo.submitCustomer(newId(), 0, JSONObject().put("name", "Pak Budi"))
            val bonSale = repo.checkoutPosOrder(order4.id, PosPaymentMode.BON, customerId = bonCustomer.id, businessDate = day1)
            assertEquals(30_000L, bonSale.amount)
            assertEquals(0L, bonSale.received)
            assertTrue(bonSale.receipts.isEmpty())
            assertEquals(bonCustomer.id, bonSale.customerId)
            assertEquals("Pak Budi", bonSale.customer)
            assertEquals("CLOSED", repo.posDao.order(order4.id)!!.status)
            assertEquals(bonSale.id, repo.posDao.order(order4.id)!!.linkedSaleId)

            val voided = repo.submit("void", cashSale.id, cashSale.version,
                JSONObject().put("reason", "Order cancelled").put("includeReceipts", true))
            assertTrue(voided.voided)
            assertTrue(voided.receipts.single().voided)
            assertEquals("VOIDED", repo.posDao.order(order1.id)!!.status)
            assertEquals(25_000L, repo.posDao.orderLines(order1.id).first().unitPriceSnapshot)
            assertEquals("40000", totals(repo.dao.records().map { BookRecord.parse(JSONObject(it.payload)) }, day1, day2).sales.toString())
        } finally {
            db.close()
        }
    }

    @Test
    fun twoOfflineClientsSyncMenuCheckoutAndVoidsWithoutDuplicateSales() = runBlocking {
        val firstDb = Room.inMemoryDatabaseBuilder(context, NotebookDatabase::class.java).build()
        val secondDb = Room.inMemoryDatabaseBuilder(context, NotebookDatabase::class.java).build()
        try {
            val first = NotebookRepository(firstDb)
            val second = NotebookRepository(secondDb)
            val firstClient = enrolledTestClient()
            val secondClient = enrolledTestClient()
            val menu = first.savePosMenuItem(name = "Bakso for sync test", price = 15_000L)
            val customer = first.submitCustomer(newId(), 0, JSONObject().put("name", "POS Sync Customer"))
            val order = first.createPosOrder(businessDate = "2026-12-09")
            first.addPosOrderLine(order.id, menu.id, quantity = 2)
            first.savePosMenuItem(id = menu.id, name = "Bakso special", price = 20_000L)
            val sale = first.checkoutPosOrder(order.id, PosPaymentMode.BON, customerId = customer.id, businessDate = order.businessDate)
            assertEquals(4, first.dao.activeOperations().size)
            assertTrue(first.synchronize(firstClient))
            assertTrue(second.synchronize(secondClient))
            assertEquals(20_000L, second.posDao.menuItem(menu.id)!!.price)
            assertEquals(15_000L, second.posDao.orderLines(order.id).single().unitPriceSnapshot)
            assertEquals(30_000L, second.dao.record(sale.id)!!.let { BookRecord.parse(JSONObject(it.payload)) }.amount)
            assertEquals(customer.id, second.dao.record(sale.id)!!.let { BookRecord.parse(JSONObject(it.payload)) }.customerId)

            first.setPosMenuAvailability(menu.id, false)
            second.setPosMenuActive(menu.id, false)
            assertTrue(first.synchronize(firstClient))
            assertTrue(second.synchronize(secondClient))
            assertEquals("version_conflict", second.dao.activeFor(menu.id).single().error)
            second.useServerVersion(menu.id)
            assertFalse(second.posDao.menuItem(menu.id)!!.isAvailable)
            assertTrue(second.posDao.menuItem(menu.id)!!.active)

            second.submit("void", sale.id, sale.version, JSONObject().put("reason", "POS sync test cancellation"))
            assertTrue(second.synchronize(secondClient))
            assertTrue(first.synchronize(firstClient))
            assertEquals("VOIDED", first.posDao.order(order.id)!!.status)
            assertTrue(BookRecord.parse(JSONObject(first.dao.record(sale.id)!!.payload)).voided)
            assertEquals(1, first.dao.records().count { it.id == sale.id })
            assertTrue(first.dao.activeOperations().isEmpty())
        } finally {
            firstDb.close()
            secondDb.close()
        }
    }

    @Test
    fun backupRetainsOfflineMenuCheckoutOutboxAndOpenCart() = runBlocking {
        val sourceDb = Room.inMemoryDatabaseBuilder(context, NotebookDatabase::class.java).build()
        val targetDb = Room.inMemoryDatabaseBuilder(context, NotebookDatabase::class.java).build()
        val source = NotebookRepository(sourceDb)
        val target = NotebookRepository(targetDb)
        val password = "Synthetic backup passphrase"
        try {
            val item = source.savePosMenuItem(name = "Bakso", price = 15_000L)
            val customer = source.submitCustomer(newId(), 0, JSONObject().put("name", "Pak Budi"))
            val draft = source.createPosOrder(label = "Meja 1")
            source.addPosOrderLine(draft.id, item.id)
            val order = source.createPosOrder(label = "Meja 2")
            source.addPosOrderLine(order.id, item.id, quantity = 2, lineNote = "tanpa mie")
            val sale = source.checkoutPosOrder(order.id, PosPaymentMode.BON, customerId = customer.id)
            source.setPosMenuAvailability(item.id, false)
            val artifact = NotebookBackup(context, source).create(password.toCharArray())
            try {
                val backup = NotebookBackup(context, target)
                artifact.inputStream().use { backup.inspect(it, password.toCharArray()) }.use { prepared ->
                    assertTrue(prepared.summary.hasDrafts)
                    backup.restore(prepared)
                }
                assertEquals(source.dao.activeOperations(), target.dao.activeOperations())
                assertEquals(customer.id, BookRecord.parse(JSONObject(target.dao.record(sale.id)!!.payload)).customerId)
                assertEquals("OPEN", target.posDao.order(draft.id)!!.status)
                assertEquals("CLOSED", target.posDao.order(order.id)!!.status)
                assertEquals("tanpa mie", target.posDao.orderLines(order.id).single().lineNote)
                assertFalse(target.posDao.menuItem(item.id)!!.isAvailable)
            } finally {
                artifact.delete()
            }
        } finally {
            sourceDb.close()
            targetDb.close()
        }
    }

    @Test
    fun splitOnNoteCreatesSeparateLineAndPlainTapIncrementsPlainLine() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, NotebookDatabase::class.java).build()
        try {
            val repo = NotebookRepository(db)
            val mieAyam = repo.savePosMenuItem(name = "Mie Ayam", price = 14_000L, category = "Makanan")
            assertEquals("Makanan", mieAyam.category)

            val order = repo.createPosOrder(businessDate = "2026-12-13")
            val added = repo.addPosOrderLine(order.id, mieAyam.id, quantity = 3)
            val plainLine = added.lines.single()

            // Smart split for 1 portion: decrements plain line to 2 and creates 1x noted line.
            val afterSplit = repo.updatePosOrderLineNote(order.id, plainLine.id, "Tanpa seledri", splitSingle = true)
            assertEquals(2, afterSplit.lines.size)
            val plainAfterSplit = afterSplit.lines.single { it.lineNote.isEmpty() }
            val notedAfterSplit = afterSplit.lines.single { it.lineNote == "Tanpa seledri" }
            assertEquals(2, plainAfterSplit.quantity)
            assertEquals(1, notedAfterSplit.quantity)
            assertEquals("Mie Ayam", notedAfterSplit.nameSnapshot)
            assertEquals(14_000L, notedAfterSplit.unitPriceSnapshot)
            assertEquals(42_000L, afterSplit.total)

            // Normal 1-tap add increments ONLY the plain line.
            val afterPlainTap = repo.addPosOrderLine(order.id, mieAyam.id, quantity = 1)
            assertEquals(2, afterPlainTap.lines.size)
            assertEquals(3, afterPlainTap.lines.single { it.lineNote.isEmpty() }.quantity)
            assertEquals(1, afterPlainTap.lines.single { it.lineNote == "Tanpa seledri" }.quantity)

            // Splitting another portion with the same note merges into the existing noted line.
            val afterMergeSplit = repo.updatePosOrderLineNote(order.id, plainAfterSplit.id, "Tanpa seledri", splitSingle = true)
            assertEquals(2, afterMergeSplit.lines.size)
            assertEquals(2, afterMergeSplit.lines.single { it.lineNote.isEmpty() }.quantity)
            assertEquals(2, afterMergeSplit.lines.single { it.lineNote == "Tanpa seledri" }.quantity)

            // Applying note to all portions of the noted line updates it in place.
            val notedId = afterMergeSplit.lines.single { it.lineNote == "Tanpa seledri" }.id
            val afterUpdateAll = repo.updatePosOrderLineNote(order.id, notedId, "Tanpa seledri, Pedas", splitSingle = false)
            assertEquals(2, afterUpdateAll.lines.size)
            assertEquals(
                "Pesanan #1: 2x Mie Ayam, 2x Mie Ayam (Tanpa seledri, Pedas)",
                formatPosSaleNote(afterUpdateAll),
            )
        } finally {
            db.close()
        }
    }
}
