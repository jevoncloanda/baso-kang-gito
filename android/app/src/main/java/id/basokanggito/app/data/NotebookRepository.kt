package id.basokanggito.app.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONArray
import java.io.IOException
import kotlinx.coroutines.CancellationException

private class NotebookAccessDenied(code: String) : IOException(code)

data class NotebookState(val records: List<BookRecord> = emptyList(), val pending: List<PendingOperation> = emptyList(), val meta: Map<String, String> = emptyMap(), val loaded: Boolean = false, val unreadable: Boolean = false, val serverRecords: Map<String, BookRecord> = emptyMap(), val customers: List<Customer> = emptyList(), val serverCustomers: Map<String, Customer> = emptyMap(), val catalog: List<CatalogItem> = emptyList())

data class RecoveredEdit(val local: BookRecord, val server: BookRecord?, val reason: String) {
    fun json() = JSONObject().put("local", local.json()).put("server", server?.json()).put("reason", reason)
    companion object {
        fun parse(value: String): RecoveredEdit = JSONObject(value).let {
            RecoveredEdit(BookRecord.parse(it.getJSONObject("local")), it.optJSONObject("server")?.let(BookRecord::parse), it.optString("reason"))
        }
    }
}

class NotebookRepository(val database: NotebookDatabase, private val requestSync: () -> Unit = {}) {
    val dao = database.notebook()
    val posDao = database.pos()
    private val syncLock = Mutex()
    private val compatibilityLock = Mutex()
    private var coveredSyncRequests = 0L
    private val running = MutableStateFlow(false)
    val syncing = running.asStateFlow()
    internal val writeLock = Mutex()
    internal suspend fun <T> restoring(block: suspend () -> T): T = syncLock.withLock { writeLock.withLock { block() } }
    val posMenu: Flow<List<PosMenuItem>> = posDao.observeMenuItems().map { rows -> rows.map { it.toDomain() } }
    val posOpenOrders: Flow<List<PosOrder>> = combine(posDao.observeOpenOrders(), posDao.observeOpenOrderLines()) { orders, lines ->
        val byOrder = lines.groupBy { it.orderId }
        orders.map { it.toDomain(byOrder[it.id].orEmpty()) }
    }
    fun posOrderForSale(saleId: String): Flow<PosOrder?> =
        combine(posDao.observeOrderForSale(saleId), posDao.observeLinesForSale(saleId)) { order, lines ->
            order?.toDomain(lines.filter { it.orderId == order.id })
        }

    val state = combine(dao.observeRecords(), dao.observeQueue(), dao.observeMeta(), dao.observeCustomers(), dao.observeCatalog()) { _, _, _, _, _ -> database.withTransaction {
        val rows = dao.records(); val queue = dao.activeOperations(); val meta = dao.metadata()
        try { NotebookState(rows.map { BookRecord.parse(JSONObject(it.payload)) }, queue, meta.associate { it.key to it.value }, loaded = true,
            serverRecords = rows.mapNotNull { row -> row.serverPayload?.let { row.id to BookRecord.parse(JSONObject(it)) } }.toMap(),
            customers = dao.customers().map { Customer.parse(JSONObject(it.payload)) },
            serverCustomers = dao.customers().mapNotNull { row -> row.serverPayload?.let { row.id to Customer.parse(JSONObject(it)) } }.toMap(),
            catalog = dao.catalog().map { CatalogItem.parse(JSONObject(it.payload)) }) }
        catch (_: Exception) { NotebookState(pending = queue, loaded = true, unreadable = true) }
    } }
    suspend fun submitCatalog(id: String, version: Int, data: JSONObject): CatalogItem = withContext(Dispatchers.IO) {
        val result = writeLock.withLock { database.withTransaction {
            require(dao.record(id) == null && dao.customer(id) == null)
            require(dao.activeFor(id).none { it.state == "failed" }) { "review_required" }
            val stored = dao.catalogItem(id)
            val op = JSONObject().put("id", newId()).put("recordId", id).put("expectedVersion", version).put("action", "save_shopping_item").put("data", JSONObject(data.toString()))
            val after = applyCatalogLocally(op, stored?.let { CatalogItem.parse(JSONObject(it.payload)) })
            require(dao.catalog().map { CatalogItem.parse(JSONObject(it.payload)) }.none { it.id != id && after.name in it.aliases }) { "catalog_name_exists" }
            dao.putCatalogItem(StoredCatalogItem(id, after.json().toString(), stored?.serverPayload))
            dao.queue(PendingOperation(operationId = op.getString("id"), recordId = id, payload = op.toString(), beforePayload = stored?.payload))
            after
        } }
        requestSync(); result
    }
    suspend fun saveCustomerDraft(value: String) = writeLock.withLock { dao.putMeta(NotebookMeta("customerDraft", value)) }
    suspend fun submitCustomer(id: String, version: Int, data: JSONObject): Customer = withContext(Dispatchers.IO) {
        val result = writeLock.withLock { database.withTransaction {
            require(dao.record(id) == null && dao.catalogItem(id) == null)
            require(dao.activeFor(id).none { it.state == "failed" }) { "review_required" }
            val stored = dao.customer(id)
            val op = JSONObject().put("id", newId()).put("recordId", id).put("expectedVersion", version).put("action", "save_customer").put("data", JSONObject(data.toString()))
            val after = applyCustomerLocally(op, stored?.let { Customer.parse(JSONObject(it.payload)) })
            dao.putCustomer(StoredCustomer(id, after.json().toString(), stored?.serverPayload))
            dao.queue(PendingOperation(operationId = op.getString("id"), recordId = id, payload = op.toString(), beforePayload = stored?.payload))
            dao.putMeta(NotebookMeta("customerDraft", ""))
            after
        }
        }
        requestSync(); result
    }
    suspend fun saveDraft(value: String) = writeLock.withLock { database.withTransaction {
        dao.putMeta(NotebookMeta("draft", value))
        val recovery = dao.meta("recoveredEdit")?.takeIf { it.isNotEmpty() }
        // Only a durable replacement for this edit (or explicit discard) retires recovery.
        if (value.isEmpty() || (recovery != null && JSONObject(value).optString("id") == RecoveredEdit.parse(recovery).local.id)) {
            dao.putMeta(NotebookMeta("recoveredEdit", ""))
        }
        val payment = dao.meta("paymentRecovery")?.takeIf { it.isNotEmpty() }?.let(::JSONObject)
        if (payment != null && value.isNotEmpty()) {
            val draft = JSONObject(value)
            if (draft.optString("route") == "receipt" && draft.optString("id") == payment.getString("recordId") &&
                draft.optString("receiptId") == payment.getJSONObject("data").getString("id")) {
                payment.getJSONObject("data").put("amount", draft.getString("receiptAmount")).put("date", draft.getString("receiptDate")).put("method", draft.getString("receiptMethod"))
                payment.put("expectedVersion", draft.getInt("version"))
                dao.putMeta(NotebookMeta("paymentRecovery", payment.toString()))
            }
        }
    }

    }
    suspend fun submit(action: String, recordId: String, expectedVersion: Int, data: JSONObject): BookRecord = withContext(Dispatchers.IO) {
        val result = writeLock.withLock {
            database.withTransaction {
                submitInTransaction(action, recordId, expectedVersion, data, clearDrafts = true)
            }
        }
        requestSync()
        result
    }

    private suspend fun submitInTransaction(
        action: String,
        recordId: String,
        expectedVersion: Int,
        data: JSONObject,
        clearDrafts: Boolean,
    ): BookRecord {
        require(dao.activeFor(recordId).none { it.state == "failed" }) { "review_required" }
        val stored = dao.record(recordId); val before = stored?.let { BookRecord.parse(JSONObject(it.payload)) }
        require(dao.customer(recordId) == null && dao.catalogItem(recordId) == null && posDao.menuItem(recordId) == null)
        val operationData = JSONObject(data.toString())
        if (action in listOf("save_sale", "checkout_pos")) {
            val linkedId = if (operationData.has("customerId")) operationData.optString("customerId").takeUnless { it.isEmpty() || it == "null" } else before?.customerId
            if (linkedId != null) {
                val linked = dao.customer(validId(linkedId))?.let { Customer.parse(JSONObject(it.payload)) }
                require(linked != null && (!linked.archived || before?.customerId == linkedId)) { "customer_unavailable" }
                require(operationData.getString("channel") == "langsung") { "customer_unavailable" }
                operationData.put("customer", if (before?.customerId == linkedId) before.customer else linked.name)
            }
        }
        val recovery = dao.meta("recoveredEdit")?.takeIf { it.isNotEmpty() }?.let(RecoveredEdit::parse)
        val recoveredDraft = dao.meta("draft")?.takeIf { it.isNotEmpty() }?.let { runCatching { JSONObject(it).optJSONObject("recoveredEdit") }.getOrNull() }?.let { RecoveredEdit.parse(it.toString()) }
        val edit = (recovery ?: recoveredDraft)?.takeIf { it.local.id == recordId && it.server == null }
        if (edit != null && action == "save_sale" && edit.local.receipts.isNotEmpty()) {
            val receipt = edit.local.receipts.single()
            require(operationData.getBoolean("paid") && operationData.optString("paymentAmount", operationData.getString("amount")) == receipt.amount.toString() &&
                operationData.getString("date") == receipt.date && operationData.getString("method") == receipt.method) { "linked_receipts" }
            operationData.put("receiptId", receipt.id)
        }
        val op = JSONObject().put("id", newId()).put("recordId", recordId).put("expectedVersion", expectedVersion).put("action", action).put("data", operationData)
        val after = applyLocally(op, before)
        if (action == "save_expense" && operationData.optInt("catalogVersion") == 1) after.items.forEach { item ->
            val master = item.masterId?.let { dao.catalogItem(it) }?.let { CatalogItem.parse(JSONObject(it.payload)) }
            require(master != null && (!master.archived || before?.items?.any { it.id == item.id && it.masterId == master.id } == true)) { "catalog_item_unavailable" }
        }
        if (action == "save_sale" && after.channel == "langsung" && after.customerId == null && after.received < after.amount) {
            require(!((operationData.has("customerId") && (before == null || before.received == before.amount)) || before?.customerId != null)) { "customer_required" }
        }
        if (after.kind == "sale" && after.channel != "langsung" && !after.voided) {
            val others = dao.records().filter { it.id != recordId }.map { BookRecord.parse(JSONObject(it.payload)) }
            require(others.none { !it.voided && it.kind == "sale" && it.date == after.date && it.channel == after.channel }) { "daily_aggregate_exists" }
        }
        dao.putRecord(StoredRecord(after.id, after.date, after.json().toString(), stored?.serverPayload))
        updateLinkedPosOrder(after)
        dao.queue(PendingOperation(operationId = op.getString("id"), recordId = recordId, payload = op.toString(), beforePayload = stored?.payload))
        if (clearDrafts) {
            dao.putMeta(NotebookMeta("draft", ""))
            dao.putMeta(NotebookMeta("recoveredEdit", ""))
        }
        if (action == "add_receipt") dao.meta("paymentRecovery")?.takeIf { it.isNotEmpty() }?.let { raw ->
            val recovery = JSONObject(raw)
            if (recovery.getString("recordId") == recordId && recovery.getJSONObject("data").getString("id") == operationData.getString("id")) {
                val remaining = recovery.optJSONArray("remaining").objects()
                val next = remaining.firstOrNull()?.apply {
                    put("expectedVersion", after.version); put("remaining", JSONArray(remaining.drop(1)))
                }
                dao.putMeta(NotebookMeta("paymentRecovery", next?.toString().orEmpty()))
            }
        }
        return after
    }

    suspend fun savePosMenuItem(
        id: String? = null,
        name: String,
        price: Long,
        category: String = "",
        sortOrder: Int? = null,
        isAvailable: Boolean = true,
        active: Boolean = true,
        expectedVersion: Int? = null,
    ): PosMenuItem = withContext(Dispatchers.IO) {
        val trimmedName = name.trim()
        val trimmedCategory = category.trim()
        require(trimmedName.length in 1..100) { "invalid_menu_name" }
        require(trimmedCategory.length <= 50) { "invalid_menu_category" }
        require(price in 1..MaxAmount) { "invalid_amount" }
        require(sortOrder == null || sortOrder >= 0)
        val saved = writeLock.withLock {
            database.withTransaction {
                val itemId = id?.let(::validId) ?: newId()
                val existing = posDao.menuItem(itemId)
                require(expectedVersion == null || (existing?.version ?: 0) == expectedVersion) { "version_conflict" }
                val resolvedSort = sortOrder ?: existing?.sortOrder ?: ((posDao.maxMenuSortOrder() ?: -1) + 1)
                val entity = PosMenuItemEntity(
                    id = itemId,
                    name = trimmedName,
                    price = price,
                    category = trimmedCategory,
                    sortOrder = resolvedSort,
                    isAvailable = isAvailable,
                    active = active,
                    updatedAt = existing?.updatedAt ?: java.time.Instant.now().toString(),
                    createdAt = existing?.createdAt ?: java.time.Instant.now().toString(),
                )
                queuePosMenu(entity, existing).toDomain()
            }
        }
        requestSync()
        saved
    }

    private suspend fun queuePosMenu(item: PosMenuItemEntity, before: PosMenuItemEntity?): PosMenuItemEntity {
        require(dao.activeFor(item.id).none { it.state == "failed" }) { "review_required" }
        val version = before?.version ?: 0
        val after = item.copy(version = version + 1, updatedAt = java.time.Instant.now().toString(), serverPayload = before?.serverPayload)
        val operation = JSONObject().put("id", newId()).put("recordId", item.id).put("expectedVersion", version)
            .put("action", "save_pos_menu_item").put("data", after.snapshot().put("reason", "Menu updated"))
        posDao.putMenuItem(after)
        dao.queue(PendingOperation(operationId = operation.getString("id"), recordId = item.id,
            payload = operation.toString(), beforePayload = before?.takeIf { version > 0 }?.snapshot()?.toString()))
        return after
    }

    suspend fun setPosMenuAvailability(id: String, isAvailable: Boolean): PosMenuItem =
        updatePosMenu(id) { it.copy(isAvailable = isAvailable) }

    suspend fun setPosMenuActive(id: String, active: Boolean): PosMenuItem =
        updatePosMenu(id) { it.copy(active = active) }

    private suspend fun updatePosMenu(id: String, update: (PosMenuItemEntity) -> PosMenuItemEntity): PosMenuItem =
        withContext(Dispatchers.IO) {
            val saved = writeLock.withLock { database.withTransaction {
                val before = requireNotNull(posDao.menuItem(validId(id))) { "menu_item_unavailable" }
                val after = update(before)
                if (before == after) before else queuePosMenu(after, before)
            } }
            requestSync()
            saved.toDomain()
        }

    suspend fun reorderPosMenuItems(orderedIds: List<String>) = withContext(Dispatchers.IO) {
        writeLock.withLock {
            database.withTransaction {
                orderedIds.forEachIndexed { index, rawId ->
                    val existing = posDao.menuItem(validId(rawId)) ?: return@forEachIndexed
                    if (existing.sortOrder != index) queuePosMenu(existing.copy(sortOrder = index), existing)
                }
            }
        }
        requestSync()
    }

    suspend fun createPosOrder(
        label: String = "",
        serviceType: PosServiceType = PosServiceType.DINE_IN,
        note: String = "",
        businessDate: String = businessToday().toString(),
        source: String = PosSourceCounter,
    ): PosOrder = withContext(Dispatchers.IO) {
        val date = validDate(businessDate)
        val trimmedLabel = label.trim()
        val trimmedNote = note.trim()
        require(trimmedLabel.length <= 80) { "invalid_order_label" }
        require(trimmedNote.length <= 500) { "invalid_order_note" }
        writeLock.withLock {
            database.withTransaction {
                val now = java.time.Instant.now().toString()
                val nextNumber = (posDao.maxOrderNumberForDate(date) ?: 0) + 1
                val entity = PosOrderEntity(
                    id = newId(),
                    businessDate = date,
                    orderNumber = nextNumber,
                    label = trimmedLabel,
                    serviceType = serviceType.name,
                    source = source.ifBlank { PosSourceCounter },
                    status = PosOrderStatus.OPEN.name,
                    note = trimmedNote,
                    linkedSaleId = null,
                    createdAt = now,
                    updatedAt = now,
                    closedAt = null,
                )
                posDao.putOrder(entity)
                entity.toDomain(emptyList())
            }
        }
    }

    suspend fun updatePosOrderDetails(
        orderId: String,
        label: String,
        serviceType: PosServiceType,
        note: String,
    ): PosOrder = withContext(Dispatchers.IO) {
        val trimmedLabel = label.trim()
        val trimmedNote = note.trim()
        require(trimmedLabel.length <= 80) { "invalid_order_label" }
        require(trimmedNote.length <= 500) { "invalid_order_note" }
        writeLock.withLock {
            database.withTransaction {
                val existing = requireNotNull(posDao.order(validId(orderId))) { "pos_order_not_found" }
                require(existing.status == PosOrderStatus.OPEN.name) { "pos_order_not_open" }
                val updated = existing.copy(
                    label = trimmedLabel,
                    serviceType = serviceType.name,
                    note = trimmedNote,
                    updatedAt = java.time.Instant.now().toString(),
                )
                posDao.putOrder(updated)
                updated.toDomain(posDao.orderLines(updated.id))
            }
        }
    }

    suspend fun addPosOrderLine(
        orderId: String,
        menuItemId: String,
        quantity: Int = 1,
        lineNote: String = "",
    ): PosOrder = withContext(Dispatchers.IO) {
        require(quantity in 1..PosMaxQuantity) { "invalid_quantity" }
        val trimmedNote = lineNote.trim()
        require(trimmedNote.length <= 200) { "invalid_line_note" }
        writeLock.withLock {
            database.withTransaction {
                val order = requireNotNull(posDao.order(validId(orderId))) { "pos_order_not_found" }
                require(order.status == PosOrderStatus.OPEN.name) { "pos_order_not_open" }
                val menuItem = requireNotNull(posDao.menuItem(validId(menuItemId))) { "menu_item_unavailable" }
                require(menuItem.active && menuItem.isAvailable) { "menu_item_unavailable" }
                val currentLines = posDao.orderLines(order.id)
                val matching = currentLines.firstOrNull {
                    it.menuItemId == menuItem.id &&
                        it.nameSnapshot == menuItem.name &&
                        it.unitPriceSnapshot == menuItem.price &&
                        it.lineNote == trimmedNote
                }
                val nextLine = if (matching != null) {
                    val mergedQuantity = matching.quantity + quantity
                    require(mergedQuantity in 1..PosMaxQuantity) { "invalid_quantity" }
                    matching.copy(quantity = mergedQuantity)
                } else {
                    require(currentLines.size < PosMaxLines) { "pos_too_many_lines" }
                    val nextSort = (currentLines.maxOfOrNull { it.sortOrder } ?: -1) + 1
                    PosOrderLineEntity(
                        id = newId(),
                        orderId = order.id,
                        menuItemId = menuItem.id,
                        nameSnapshot = menuItem.name,
                        unitPriceSnapshot = menuItem.price,
                        quantity = quantity,
                        lineNote = trimmedNote,
                        sortOrder = nextSort,
                    )
                }
                val candidateLines = if (matching != null) {
                    currentLines.map { if (it.id == matching.id) nextLine else it }
                } else {
                    currentLines + nextLine
                }
                require(posOrderTotal(candidateLines.map { it.toDomain() }) != null) { "amount_overflow" }
                posDao.putOrderLine(nextLine)
                val updatedOrder = order.copy(updatedAt = java.time.Instant.now().toString())
                posDao.putOrder(updatedOrder)
                updatedOrder.toDomain(candidateLines)
            }
        }
    }

    suspend fun setPosOrderLineQuantity(
        orderId: String,
        lineId: String,
        quantity: Int,
        lineNote: String? = null,
    ): PosOrder = withContext(Dispatchers.IO) {
        val trimmedNote = lineNote?.trim()
        require(trimmedNote == null || trimmedNote.length <= 200) { "invalid_line_note" }
        writeLock.withLock {
            database.withTransaction {
                val order = requireNotNull(posDao.order(validId(orderId))) { "pos_order_not_found" }
                require(order.status == PosOrderStatus.OPEN.name) { "pos_order_not_open" }
                val currentLines = posDao.orderLines(order.id)
                val target = requireNotNull(currentLines.firstOrNull { it.id == validId(lineId) }) { "pos_line_not_found" }
                val updatedLines = if (quantity <= 0) {
                    posDao.deleteOrderLine(target.id)
                    currentLines.filterNot { it.id == target.id }
                } else {
                    require(quantity in 1..PosMaxQuantity) { "invalid_quantity" }
                    val updatedLine = target.copy(quantity = quantity, lineNote = trimmedNote ?: target.lineNote)
                    val candidate = currentLines.map { if (it.id == target.id) updatedLine else it }
                    require(posOrderTotal(candidate.map { it.toDomain() }) != null) { "amount_overflow" }
                    posDao.putOrderLine(updatedLine)
                    candidate
                }
                val updatedOrder = order.copy(updatedAt = java.time.Instant.now().toString())
                posDao.putOrder(updatedOrder)
                updatedOrder.toDomain(updatedLines)
            }
        }
    }

    suspend fun updatePosOrderLineNote(
        orderId: String,
        lineId: String,
        lineNote: String,
        splitSingle: Boolean,
    ): PosOrder = withContext(Dispatchers.IO) {
        val trimmedNote = lineNote.trim()
        require(trimmedNote.length <= 200) { "invalid_line_note" }
        writeLock.withLock {
            database.withTransaction {
                val order = requireNotNull(posDao.order(validId(orderId))) { "pos_order_not_found" }
                require(order.status == PosOrderStatus.OPEN.name) { "pos_order_not_open" }
                val currentLines = posDao.orderLines(order.id)
                val target = requireNotNull(currentLines.firstOrNull { it.id == validId(lineId) }) { "pos_line_not_found" }
                if (target.lineNote == trimmedNote) {
                    return@withTransaction order.toDomain(currentLines)
                }
                val matching = currentLines.firstOrNull {
                    it.id != target.id &&
                        it.menuItemId == target.menuItemId &&
                        it.nameSnapshot == target.nameSnapshot &&
                        it.unitPriceSnapshot == target.unitPriceSnapshot &&
                        it.lineNote == trimmedNote
                }
                if (splitSingle && target.quantity > 1) {
                    posDao.putOrderLine(target.copy(quantity = target.quantity - 1))
                    if (matching != null) {
                        val mergedQty = matching.quantity + 1
                        require(mergedQty in 1..PosMaxQuantity) { "invalid_quantity" }
                        posDao.putOrderLine(matching.copy(quantity = mergedQty))
                    } else {
                        require(currentLines.size < PosMaxLines) { "pos_too_many_lines" }
                        val nextSort = (currentLines.maxOfOrNull { it.sortOrder } ?: -1) + 1
                        posDao.putOrderLine(
                            PosOrderLineEntity(
                                id = newId(),
                                orderId = order.id,
                                menuItemId = target.menuItemId,
                                nameSnapshot = target.nameSnapshot,
                                unitPriceSnapshot = target.unitPriceSnapshot,
                                quantity = 1,
                                lineNote = trimmedNote,
                                sortOrder = nextSort,
                            ),
                        )
                    }
                } else {
                    if (matching != null) {
                        val mergedQty = matching.quantity + target.quantity
                        require(mergedQty in 1..PosMaxQuantity) { "invalid_quantity" }
                        posDao.putOrderLine(matching.copy(quantity = mergedQty))
                        posDao.deleteOrderLine(target.id)
                    } else {
                        posDao.putOrderLine(target.copy(lineNote = trimmedNote))
                    }
                }
                val updatedOrder = order.copy(updatedAt = java.time.Instant.now().toString())
                posDao.putOrder(updatedOrder)
                updatedOrder.toDomain(posDao.orderLines(order.id))
            }
        }
    }

    suspend fun cancelPosOrder(orderId: String): PosOrder = withContext(Dispatchers.IO) {
        writeLock.withLock {
            database.withTransaction {
                val existing = requireNotNull(posDao.order(validId(orderId))) { "pos_order_not_found" }
                require(existing.status == PosOrderStatus.OPEN.name) { "pos_order_not_open" }
                val now = java.time.Instant.now().toString()
                val cancelled = existing.copy(status = PosOrderStatus.CANCELLED.name, updatedAt = now, closedAt = now)
                posDao.putOrder(cancelled)
                cancelled.toDomain(posDao.orderLines(cancelled.id))
            }
        }
    }

    suspend fun checkoutPosOrder(
        orderId: String,
        paymentMode: PosPaymentMode,
        customerId: String? = null,
        cashTendered: Long? = null,
        businessDate: String = businessToday().toString(),
    ): BookRecord = withContext(Dispatchers.IO) {
        val (record, created) = writeLock.withLock {
            database.withTransaction {
                val orderEntity = requireNotNull(posDao.order(validId(orderId))) { "pos_order_not_found" }
                if (orderEntity.status == PosOrderStatus.CLOSED.name && orderEntity.linkedSaleId != null) {
                    val existing = requireNotNull(dao.record(orderEntity.linkedSaleId)) { "pos_sale_missing" }
                    return@withTransaction BookRecord.parse(JSONObject(existing.payload)) to false
                }
                require(orderEntity.status == PosOrderStatus.OPEN.name) { "pos_order_not_open" }
                val lineEntities = posDao.orderLines(orderEntity.id)
                val order = orderEntity.toDomain(lineEntities)
                require(lineEntities.size <= PosMaxLines) { "pos_too_many_lines" }
                require(order.source == PosSourceCounter)
                lineEntities.forEach { line ->
                    val menu = line.menuItemId?.let { posDao.menuItem(it) }
                    require(menu != null && menu.active && menu.isAvailable) { "menu_item_unavailable" }
                    if (menu.version == 0) queuePosMenu(menu, menu)
                }
                val total = requireNotNull(posOrderTotal(order.lines)) { "pos_order_empty" }
                val resolvedCustomerId = validatePosPayment(paymentMode, customerId, total, cashTendered)
                val paid = paymentMode != PosPaymentMode.BON
                val saleDate = validDate(businessDate)
                val saleId = orderEntity.id
                val data = JSONObject()
                    .put("date", saleDate)
                    .put("amount", total.toString())
                    .put("channel", "langsung")
                    .put("customer", "")
                    .put("customerId", resolvedCustomerId ?: JSONObject.NULL)
                    .put("note", formatPosSaleNote(order))
                    .put("paid", paid)
                    .put("order", orderEntity.snapshot(lineEntities))
                if (paid) {
                    data.put("receiptId", newId())
                        .put("method", if (paymentMode == PosPaymentMode.TRANSFER) "transfer" else "cash")
                }
                val saved = submitInTransaction(
                    action = "checkout_pos",
                    recordId = saleId,
                    expectedVersion = 0,
                    data = data,
                    clearDrafts = false,
                )
                val now = java.time.Instant.now().toString()
                posDao.putOrder(
                    orderEntity.copy(
                        status = PosOrderStatus.CLOSED.name,
                        businessDate = saleDate,
                        linkedSaleId = saved.id,
                        updatedAt = now,
                        closedAt = now,
                    ),
                )
                saved to true
            }
        }
        if (created) requestSync()
        record
    }

    private suspend fun updateLinkedPosOrder(record: BookRecord) {
        val order = posDao.orderForSale(record.id) ?: return
        val status = if (record.voided) PosOrderStatus.VOIDED else PosOrderStatus.CLOSED
        if (order.status != status.name || order.businessDate != record.date) {
            posDao.putOrder(order.copy(status = status.name, businessDate = record.date, updatedAt = java.time.Instant.now().toString()))
        }
    }

    private suspend fun reconcile(record: BookRecord, posOrder: JSONObject? = null) {
        val current = dao.record(record.id)
        val previousServer = current?.serverPayload?.let { BookRecord.parse(JSONObject(it)) }
        if (previousServer != null && previousServer.version > record.version) return
        val server = record.withKnownChronology(previousServer)
            .withKnownChronology(current?.let { BookRecord.parse(JSONObject(it.payload)) }).json().apply {
                val order = posOrder ?: current?.serverPayload?.let { JSONObject(it).optJSONObject("posOrder") }
                if (order != null) put("posOrder", order)
            }.toString()
        val preserveLocal = dao.activeFor(record.id).isNotEmpty() && current != null
        dao.putRecord(if (preserveLocal) current!!.copy(serverPayload = server)
            else StoredRecord(record.id, record.date, server, server))
        if (preserveLocal) return
        if (posOrder != null) {
            require(record.origin == "pos")
            val order = parsePosOrder(posOrder, record.date, if (record.voided) PosOrderStatus.VOIDED else PosOrderStatus.CLOSED,
                record.id, record.createdAt)
            require(order.id == record.id)
            val lines = parsePosLines(order.id, posOrder.getJSONArray("lines"))
            require(posOrderTotal(lines) == record.amount && lines.all { it.menuItemId != null })
            posDao.putOrder(order)
            posDao.deleteOrderLinesForOrder(order.id)
            posDao.putOrderLines(lines.map { it.toEntity() })
        }
        updateLinkedPosOrder(record)
    }

    private suspend fun reconcileSnapshot(json: JSONObject) {
        if (json.getString("kind") == "pos_menu_item") {
            val remote = parsePosMenu(json)
            val current = posDao.menuItem(remote.id)
            val previous = current?.serverPayload?.let { parsePosMenu(JSONObject(it)) }
            if (previous != null && previous.version > remote.version) return
            val server = remote.snapshot().toString()
            posDao.putMenuItem(if (current != null && dao.activeFor(remote.id).isNotEmpty()) current.copy(serverPayload = server)
                else remote.copy(serverPayload = server))
            return
        }
        if (json.getString("kind") == "shopping_item") {
            val remote = CatalogItem.parse(json); val current = dao.catalogItem(remote.id)
            val previous = current?.serverPayload?.let { CatalogItem.parse(JSONObject(it)) }
            if (previous != null && previous.version > remote.version) return
            val server = remote.json().toString()
            dao.putCatalogItem(if (current != null && dao.activeFor(remote.id).isNotEmpty()) current.copy(serverPayload = server)
                else StoredCatalogItem(remote.id, server, server))
            return
        }
        if (json.getString("kind") != "customer") { reconcile(BookRecord.parse(json), json.optJSONObject("posOrder")); return }
        val remote = Customer.parse(json)
        val current = dao.customer(remote.id)
        val previous = current?.serverPayload?.let { Customer.parse(JSONObject(it)) }
        if (previous != null && previous.version > remote.version) return
        val server = remote.json().toString()
        dao.putCustomer(if (dao.activeFor(remote.id).isNotEmpty() && current != null) current.copy(serverPayload = server)
            else StoredCustomer(remote.id, server, server))
    }

    private suspend fun nextUpload(): PendingOperation? {
        val active = dao.activeOperations()
        return active.firstOrNull { candidate ->
            candidate.state == "pending" && active.none { it.recordId == candidate.recordId && (it.state == "failed" || it.sequence < candidate.sequence) } &&
                JSONObject(candidate.payload).getJSONObject("data").optString("customerId").let { linked ->
                    linked.isEmpty() || linked == "null" ||
                        (dao.customer(linked)?.serverPayload != null && active.none { it.recordId == linked })
                } && JSONObject(candidate.payload).let { op ->
                    if (op.getString("action") == "checkout_pos") {
                        op.getJSONObject("data").getJSONObject("order").getJSONArray("lines").objects().all { line ->
                            posDao.menuItem(line.getString("menuItemId"))?.serverPayload != null
                        }
                    } else if (op.getString("action") != "save_expense") true else op.getJSONObject("data").optJSONArray("items").objects().all { item ->
                        val linked = item.optString("masterId")
                        linked.isEmpty() || (dao.catalogItem(linked)?.serverPayload != null && dao.activeFor(linked).isEmpty())
                    }
                }
        }
    }

    suspend fun saveCompatibilityPolicy(json: JSONObject) {
        dao.putMeta(NotebookMeta("appVersionPolicy", AppVersionPolicy.parse(json).json().toString()))
    }
    suspend fun updateRequired(): Boolean = dao.meta("appVersionPolicy")?.let { runCatching { AppVersionPolicy.parse(JSONObject(it)).required() }.getOrDefault(false) } ?: false
    suspend fun checkCompatibility(client: NotebookHttpClient): Boolean = compatibilityLock.withLock { withContext(Dispatchers.IO) {
        try {
            val response = client.get("/v1/app-version")
            if (response.status != 200) throw IOException("compatibility_unavailable")
            val policy = AppVersionPolicy.parse(response.body)
            saveCompatibilityPolicy(response.body)
            dao.putMeta(NotebookMeta("compatibilityError", ""))
            if (policy.required()) dao.putMeta(NotebookMeta("syncError", "app_update_required"))
            else if (dao.meta("syncError") == "app_update_required") dao.putMeta(NotebookMeta("syncError", ""))
            !policy.required()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { dao.putMeta(NotebookMeta("compatibilityError", "unknown")); false }
    } }
    suspend fun synchronize(client: NotebookHttpClient, requestedAt: String? = null, forceCompatibility: Boolean = false): Boolean = syncLock.withLock {
        withContext(Dispatchers.IO) {
            // Queued triggers covered by a later successful round need no second network round.
            if (!forceCompatibility && requestedAt != null && dao.meta("syncError").isNullOrEmpty() && SyncRequests.covered(requestedAt, coveredSyncRequests) &&
                dao.activeOperations().none { it.state == "pending" }) return@withContext true
            val startedRequests = SyncRequests.current()
            running.value = true
            try {
                dao.putMeta(NotebookMeta("syncError", ""))
                if (!checkCompatibility(client)) {
                    if (updateRequired()) throw AppUpdateRequired(JSONObject(dao.meta("appVersionPolicy")!!))
                    throw IOException("compatibility_unavailable")
                }
                // Only databases upgraded from the local-only POS build have unqueued version-zero menu rows.
                if (dao.meta("posLocalMenuVersion") != "1") writeLock.withLock { database.withTransaction {
                    posDao.menuItems().filter { it.version == 0 }.forEach { queuePosMenu(it, it) }
                    dao.putMeta(NotebookMeta("posLocalMenuVersion", "1"))
                } }
                while (true) {
                    val next = nextUpload() ?: break
                    val response = client.upload(JSONObject(next.payload))
                    if (response.status == 401 || response.status == 403) throw NotebookAccessDenied(response.body.optString("error", "unauthorized"))
                    if (response.status in 200..299) database.withTransaction {
                        val remote = response.body.getJSONObject("record")
                        require(remote.getString("id") == next.recordId)
                        dao.updateOperation(next.copy(state = "acknowledged"))
                        reconcileSnapshot(remote)
                        // Upload cursor must never skip downloads made by other devices.
                    } else if (response.status == 429 || response.status >= 500) throw IOException("retryable_server_error")
                    else database.withTransaction {
                        response.body.optJSONObject("current")?.let { remoteJson ->
                            if (remoteJson.getString("id") == next.recordId) reconcileSnapshot(remoteJson)
                            else dao.putMeta(NotebookMeta("conflict:${next.recordId}", remoteJson.toString()))
                        }
                        dao.updateOperation(next.copy(state = "failed", error = response.body.optString("error", "invalid_response")))
                    }
                }
                // One bounded replay upgrades legacy cached snapshots with creation metadata.
                // Keep the durable financial cursor monotonic even while replaying earlier pages.
                // A revision avoids downloading the unchanged catalog on each foreground refresh.
                var catalogAfter = "00000000-0000-0000-0000-000000000000"
                val knownRevision = dao.meta("catalogRevision").orEmpty()
                var catalogRevision: String? = null
                var stableCatalog = true
                do {
                    val response = client.get("/v1/shopping-items?after=$catalogAfter&limit=100" + if (catalogAfter == "00000000-0000-0000-0000-000000000000" && knownRevision.isNotEmpty()) "&revision=$knownRevision" else "")
                    if (response.status == 401 || response.status == 403) throw NotebookAccessDenied(response.body.optString("error", "unauthorized"))
                    if (response.status !in 200..299) throw IOException("catalog_download_failed")
                    val revision = response.body.getString("revision")
                    if (catalogRevision != null && catalogRevision != revision) stableCatalog = false
                    catalogRevision = revision
                    database.withTransaction { response.body.getJSONArray("items").objects().forEach { reconcileSnapshot(it) } }
                    catalogAfter = response.body.optString("next").takeUnless { it.isEmpty() || it == "null" }.orEmpty()
                } while (catalogAfter.isNotEmpty())
                if (stableCatalog) dao.putMeta(NotebookMeta("catalogRevision", catalogRevision!!))
                var pullCursor = if (dao.meta("posFeedVersion") == "1" && dao.meta("chronologyVersion") == "1" && dao.meta("catalogVersion") == "1" && dao.meta("activityVersion") == "1") dao.meta("cursor") ?: "0" else "0"
                do {
                    val response = client.download(pullCursor)
                    if (response.status == 401 || response.status == 403) throw NotebookAccessDenied(response.body.optString("error", "unauthorized"))
                    if (response.status !in 200..299) throw IOException("download_failed")
                    database.withTransaction {
                        response.body.getJSONArray("changes").objects().forEach { reconcileSnapshot(it.getJSONObject("record")) }
                        val old = (dao.meta("cursor") ?: "0").toBigInteger()
                        val next = response.body.getString("cursor").toBigInteger()
                        require(next >= pullCursor.toBigInteger())
                        dao.putMeta(NotebookMeta("cursor", maxOf(old, next).toString()))
                        pullCursor = next.toString()
                        if (!response.body.getBoolean("hasMore") && response.body.optInt("posVersion") == 1)
                            dao.putMeta(NotebookMeta("posFeedVersion", "1"))
                    }
                } while (response.body.getBoolean("hasMore"))
                dao.putMeta(NotebookMeta("chronologyVersion", "1"))
                dao.putMeta(NotebookMeta("catalogVersion", "1"))
                dao.putMeta(NotebookMeta("activityVersion", "1"))
                dao.putMeta(NotebookMeta("lastSync", java.time.Instant.now().toString()))
                coveredSyncRequests = startedRequests
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (update: AppUpdateRequired) {
                saveCompatibilityPolicy(update.policy)
                dao.putMeta(NotebookMeta("syncError", "app_update_required"))
                false
            } catch (denied: NotebookAccessDenied) {
                dao.putMeta(NotebookMeta("syncError", denied.message ?: "unauthorized"))
                false
            } catch (_: Exception) {
                dao.putMeta(NotebookMeta("syncError", "connection_failed"))
                false
            } finally {
                running.value = false
            }
        }
    }

    // Explicit review archives local operations; their bodies and prior snapshots are retained.
    suspend fun useServerVersion(id: String) {
        writeLock.withLock { database.withTransaction {
        val menu = posDao.menuItem(id)
        if (menu != null) {
            val server = requireNotNull(menu.serverPayload) { "server_version_unavailable" }
            dao.activeFor(id).forEach { dao.updateOperation(it.copy(state = "reviewed")) }
            reconcileSnapshot(JSONObject(server))
            return@withTransaction
        }
        val master = dao.catalogItem(id)
        if (master != null) {
            val conflict = dao.meta("conflict:$id")?.takeIf { it.isNotEmpty() }?.let { CatalogItem.parse(JSONObject(it)) }
            val server = conflict ?: master.serverPayload?.let { CatalogItem.parse(JSONObject(it)) }
            require(server != null) { "server_version_unavailable" }
            if (server.id != id) {
                require(!server.archived) { "catalog_item_unavailable" }
                reconcileSnapshot(server.json())
                dao.records().forEach { stored ->
                    val local = BookRecord.parse(JSONObject(stored.payload))
                    if (local.items.none { it.masterId == id }) return@forEach
                    val active = dao.activeFor(local.id)
                    val accepted = stored.serverPayload?.let { BookRecord.parse(JSONObject(it)) }
                    require(local.kind == "expense" && !local.voided && active.isNotEmpty() && active.all { it.state == "pending" }) { "review_required" }
                    require(accepted == null || (accepted.kind == "expense" && !accepted.voided && accepted.items.none { it.masterId == id })) { "review_required" }
                    val reason = active.asReversed().firstNotNullOfOrNull { attempt ->
                        JSONObject(attempt.payload).getJSONObject("data").optString("reason").takeIf { it.isNotBlank() }
                    } ?: "Catalog conflict reviewed"
                    val data = JSONObject().put("date", local.date).put("note", local.note).put("reason", reason).put("catalogVersion", 1)
                        .put("items", JSONArray(local.items.map { if (it.masterId == id) it.copy(masterId = server.id).json() else it.json() }))
                    val operation = JSONObject().put("id", newId()).put("recordId", local.id).put("expectedVersion", accepted?.version ?: 0)
                        .put("action", "save_expense").put("data", data)
                    val replacement = applyLocally(operation, accepted).copy(createdAt = local.createdAt)
                    active.forEach { dao.updateOperation(it.copy(state = "reviewed")) }
                    dao.putRecord(stored.copy(payload = replacement.json().toString()))
                    dao.queue(PendingOperation(operationId = operation.getString("id"), recordId = local.id,
                        payload = operation.toString(), beforePayload = stored.serverPayload))
                }
                dao.removeCatalogItem(id)
            }
            dao.activeFor(id).forEach { dao.updateOperation(it.copy(state = "reviewed")) }
            if (server.id == id) reconcileSnapshot(server.json())
            dao.putMeta(NotebookMeta("conflict:$id", ""))
            return@withTransaction
        }
        val customer = dao.customer(id)
        if (customer != null) {
            require(customer.serverPayload != null) { "server_version_unavailable" }
            dao.activeFor(id).forEach { dao.updateOperation(it.copy(state = "reviewed")) }
            reconcileSnapshot(JSONObject(customer.serverPayload))
            return@withTransaction
        }
        val stored = dao.record(id) ?: return@withTransaction
        val other = dao.meta("conflict:$id")?.takeIf { it.isNotEmpty() }
        require(stored.serverPayload != null || other != null) { "server_version_unavailable" }
        dao.activeFor(id).forEach { dao.updateOperation(it.copy(state = "reviewed")) }
        val json = JSONObject(other ?: stored.serverPayload!!)
        if (json.getString("id") != id) dao.removeRecord(id)
        reconcileSnapshot(json)
        dao.putMeta(NotebookMeta("conflict:$id", ""))
        } }
        requestSync()
    }
    suspend fun reopenPosCheckout(id: String) = writeLock.withLock { database.withTransaction {
        val stored = requireNotNull(dao.record(id))
        val pending = dao.activeFor(id)
        require(stored.serverPayload == null && pending.firstOrNull()?.let {
            it.state == "failed" && JSONObject(it.payload).getString("action") == "checkout_pos"
        } == true) { "review_required" }
        val order = requireNotNull(posDao.orderForSale(id))
        pending.forEach { dao.updateOperation(it.copy(state = "reviewed")) }
        dao.removeRecord(id)
        posDao.putOrder(order.copy(status = PosOrderStatus.OPEN.name, linkedSaleId = null, closedAt = null,
            updatedAt = java.time.Instant.now().toString()))
    } }

    suspend fun reopenCustomer(id: String): Customer = writeLock.withLock { database.withTransaction {
        val stored = requireNotNull(dao.customer(id))
        require(dao.activeFor(id).any { it.state == "failed" }) { "review_required" }
        val local = Customer.parse(JSONObject(stored.payload))
        val server = stored.serverPayload?.let { Customer.parse(JSONObject(it)) }
        val edit = local.copy(version = server?.version ?: 0)
        dao.putMeta(NotebookMeta("customerDraft", edit.json().toString()))
        dao.activeFor(id).forEach { dao.updateOperation(it.copy(state = "reviewed")) }
        if (server == null) dao.removeCustomer(id) else reconcileSnapshot(server.json())
        edit
    }
    }
    suspend fun reopenPayment(id: String): JSONObject = writeLock.withLock { database.withTransaction {
        val existing = dao.meta("paymentRecovery")?.takeIf { it.isNotEmpty() }
        require(existing == null || JSONObject(existing).getString("recordId") == id) { "review_required" }
        val pending = dao.activeFor(id)
        require(pending.isNotEmpty() && pending.first().state == "failed" && pending.all { JSONObject(it.payload).getString("action") == "add_receipt" }) { "linked_receipts" }
        val stored = requireNotNull(dao.record(id))
        val server = requireNotNull(stored.serverPayload) { "server_version_unavailable" }
        val retained = existing?.let(::JSONObject)?.let { listOf(it) + it.optJSONArray("remaining").objects() }.orEmpty()
        val attempts = (pending.map { JSONObject(it.payload) } + retained).distinctBy { it.getJSONObject("data").getString("id") }
        val op = attempts.first()
        op.put("expectedVersion", BookRecord.parse(JSONObject(server)).version)
        op.put("remaining", JSONArray(attempts.drop(1)))
        dao.putMeta(NotebookMeta("paymentRecovery", op.toString()))
        pending.forEach { dao.updateOperation(it.copy(state = "reviewed")) }
        reconcileSnapshot(JSONObject(server))
        op
    }
    }
    suspend fun discardPaymentDraft() = writeLock.withLock { database.withTransaction {
        dao.putMeta(NotebookMeta("paymentRecovery", "")); dao.putMeta(NotebookMeta("draft", ""))
    }
    }
    suspend fun retryFailed() = writeLock.withLock {
        // Same ID and body only; never silently rebase a stale financial mutation.
        dao.allOperations().filter { it.state == "failed" && it.error == "unauthorized" }.forEach { dao.updateOperation(it.copy(state = "pending")) }
        requestSync()
    }
    suspend fun reopenFailed(id: String): RecoveredEdit = writeLock.withLock { database.withTransaction {
        val stored = requireNotNull(dao.record(id))
        require(dao.activeFor(id).any { it.state == "failed" })
        require(dao.meta("conflict:$id").isNullOrEmpty()) { "Use the existing aggregate first" }
        val local = BookRecord.parse(JSONObject(stored.payload))
        require(!local.voided) { "review_required" }
        val server = stored.serverPayload?.let { BookRecord.parse(JSONObject(it)) }
        if (server != null && local.kind == "sale") {
            fun payments(record: BookRecord) = record.receipts.map { it.copy(createdAt = java.time.Instant.EPOCH.toString()) }.sortedBy { it.id }
            require(payments(local) == payments(server)) { "linked_receipts" }
        }
        // The create form can represent one same-date initial payment.
        // Keep complex offline payment chains intact for review rather than flattening them.
        if (server == null && local.kind == "sale" && local.receipts.isNotEmpty()) {
            require(local.receipts.size == 1 && local.receipts.single().let { !it.voided && it.amount <= local.amount && it.date == local.date }) { "linked_receipts" }
        }
        val reason = JSONObject(dao.activeFor(id).last().payload).getJSONObject("data").optString("reason")
        val recovery = RecoveredEdit(local, server, reason)
        // Commit the recoverable input before archiving its operations or restoring the server.
        dao.putMeta(NotebookMeta("recoveredEdit", recovery.json().toString()))
        dao.activeFor(id).forEach { dao.updateOperation(it.copy(state = "reviewed")) }
        if (server == null) dao.removeRecord(id) else reconcile(server)
        recovery
    }
    }
}

private fun PosMenuItemEntity.toDomain() = PosMenuItem(
    id = id,
    name = name,
    price = price,
    category = category,
    sortOrder = sortOrder,
    isAvailable = isAvailable,
    active = active,
    updatedAt = updatedAt,
    version = version,
)

private fun PosOrderLineEntity.toDomain() = PosOrderLine(
    id = id,
    orderId = orderId,
    menuItemId = menuItemId,
    nameSnapshot = nameSnapshot,
    unitPriceSnapshot = unitPriceSnapshot,
    quantity = quantity,
    lineNote = lineNote,
    sortOrder = sortOrder,
)

private fun PosOrderEntity.toDomain(lines: List<PosOrderLineEntity>) = PosOrder(
    id = id,
    businessDate = businessDate,
    orderNumber = orderNumber,
    label = label,
    serviceType = PosServiceType.parse(serviceType),
    source = source,
    status = PosOrderStatus.parse(status),
    note = note,
    linkedSaleId = linkedSaleId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    closedAt = closedAt,
    lines = lines.map { it.toDomain() },
)
