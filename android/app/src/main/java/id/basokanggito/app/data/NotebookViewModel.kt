package id.basokanggito.app.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

class NotebookViewModel(val repository: NotebookRepository) : ViewModel() {
    val state = repository.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotebookState())
    val posMenu = repository.posMenu.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val posOpenOrders = repository.posOpenOrders.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val draftLock = Mutex()
    suspend fun <T> withDrafts(block: suspend () -> T): T = draftLock.withLock { block() }
    val saving = MutableStateFlow(false)
    val saved = MutableStateFlow<BookRecord?>(null)
    val savedCustomer = MutableStateFlow<Customer?>(null)
    val savedCatalog = MutableStateFlow<CatalogItem?>(null)
    val error = MutableStateFlow("")
    fun draft(payload: String) { viewModelScope.launch { draftLock.withLock { repository.saveDraft(payload) } } }
    fun customerDraft(payload: String) { viewModelScope.launch { draftLock.withLock { repository.saveCustomerDraft(payload) } } }
    val checkingCompatibility = MutableStateFlow(false)
    fun checkCompatibility() {
        if (!syncConfigured() || checkingCompatibility.value) return
        checkingCompatibility.value = true
        viewModelScope.launch {
            try { repository.checkCompatibility(NotebookHttpClient(id.basokanggito.app.BuildConfig.SYNC_URL, "")) }
            finally { checkingCompatibility.value = false }
        }
    }
    fun submitCatalog(id: String, version: Int, data: JSONObject) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try { savedCatalog.value = repository.submitCatalog(id, version, data); error.value = "" }
            catch (failure: Exception) { error.value = failure.message?.takeIf { it in setOf("version_conflict", "review_required", "reason_required", "catalog_name_exists") } ?: "invalid_operation" }
            finally { saving.value = false }
        }
    }
    fun submitCustomer(id: String, version: Int, data: JSONObject) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try { savedCustomer.value = draftLock.withLock { repository.submitCustomer(id, version, data) }; error.value = "" }
            catch (failure: Exception) { error.value = failure.message?.takeIf { it in listOf("version_conflict", "reason_required", "review_required") } ?: "invalid_operation" }
            finally { saving.value = false }
        }
    }
    fun reopenCustomer(id: String, complete: (Customer) -> Unit) { viewModelScope.launch {
        runCatching { draftLock.withLock { repository.reopenCustomer(id) } }.onSuccess(complete).onFailure { error.value = "review_required" }
    } }
    fun reopenPayment(id: String, complete: (JSONObject) -> Unit) { viewModelScope.launch {
        runCatching { draftLock.withLock { repository.reopenPayment(id) } }.onSuccess(complete).onFailure { error.value = "linked_receipts" }
    } }
    fun discardPaymentDraft(complete: () -> Unit) { viewModelScope.launch { draftLock.withLock { repository.discardPaymentDraft() }; complete() } }
    fun submit(action: String, id: String, version: Int, data: JSONObject) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try { saved.value = draftLock.withLock { repository.submit(action, id, version, data) }; error.value = "" }
            catch (failure: Exception) { error.value = failure.message?.takeIf { it in listOf("version_conflict", "reason_required", "below_received", "linked_receipts", "overpayment", "daily_aggregate_exists", "review_required", "customer_required", "customer_unavailable", "catalog_item_unavailable") } ?: "invalid_operation" }
            finally { saving.value = false }
        }
    }
    fun review(id: String, complete: (Boolean) -> Unit) { viewModelScope.launch { complete(runCatching { repository.useServerVersion(id) }.isSuccess) } }
    fun retry() { viewModelScope.launch { repository.retryFailed() } }
    fun reopen(id: String, complete: (RecoveredEdit) -> Unit) { viewModelScope.launch {
        runCatching { draftLock.withLock { repository.reopenFailed(id) } }.onSuccess(complete).onFailure { error.value = if (it.message == "linked_receipts") "linked_receipts" else "review_required" }
    } }

    fun savePosMenuItem(
        id: String? = null,
        name: String,
        price: Long,
        category: String = "",
        isAvailable: Boolean = true,
        active: Boolean = true,
        expectedVersion: Int? = null,
        onComplete: (PosMenuItem) -> Unit = {},
    ) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                val savedItem = repository.savePosMenuItem(
                    id = id,
                    name = name,
                    price = price,
                    category = category,
                    isAvailable = isAvailable,
                    active = active,
                    expectedVersion = expectedVersion,
                )
                error.value = ""
                onComplete(savedItem)
            } catch (failure: Exception) {
                error.value = failure.message ?: "invalid_operation"
            } finally {
                saving.value = false
            }
        }
    }

    fun setPosMenuAvailability(id: String, isAvailable: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setPosMenuAvailability(id, isAvailable) }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun setPosMenuActive(id: String, active: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setPosMenuActive(id, active) }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun reorderPosMenuItems(orderedIds: List<String>) {
        viewModelScope.launch {
            runCatching { repository.reorderPosMenuItems(orderedIds) }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun createPosOrder(
        label: String = "",
        serviceType: PosServiceType = PosServiceType.DINE_IN,
        note: String = "",
        onCreated: (PosOrder) -> Unit,
    ) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                val order = repository.createPosOrder(label = label, serviceType = serviceType, note = note)
                error.value = ""
                onCreated(order)
            } catch (failure: Exception) {
                error.value = failure.message ?: "invalid_operation"
            } finally {
                saving.value = false
            }
        }
    }

    fun updatePosOrderDetails(orderId: String, label: String, serviceType: PosServiceType, note: String) {
        viewModelScope.launch {
            runCatching { repository.updatePosOrderDetails(orderId, label, serviceType, note) }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun addPosOrderLine(orderId: String, menuItemId: String, quantity: Int = 1, lineNote: String = "") {
        viewModelScope.launch {
            runCatching { repository.addPosOrderLine(orderId, menuItemId, quantity, lineNote) }
                .onSuccess { error.value = "" }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun setPosOrderLineQuantity(orderId: String, lineId: String, quantity: Int, lineNote: String? = null) {
        viewModelScope.launch {
            runCatching { repository.setPosOrderLineQuantity(orderId, lineId, quantity, lineNote) }
                .onSuccess { error.value = "" }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun updatePosOrderLineNote(orderId: String, lineId: String, lineNote: String, splitSingle: Boolean) {
        viewModelScope.launch {
            runCatching { repository.updatePosOrderLineNote(orderId, lineId, lineNote, splitSingle) }
                .onSuccess { error.value = "" }
                .onFailure { error.value = it.message ?: "invalid_operation" }
        }
    }

    fun cancelPosOrder(orderId: String, onCancelled: () -> Unit = {}) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                repository.cancelPosOrder(orderId)
                error.value = ""
                onCancelled()
            } catch (failure: Exception) {
                error.value = failure.message ?: "invalid_operation"
            } finally {
                saving.value = false
            }
        }
    }

    fun posOrderForSale(id: String) = repository.posOrderForSale(id)

    fun reopenPosCheckout(id: String, complete: () -> Unit) {
        viewModelScope.launch {
            runCatching { repository.reopenPosCheckout(id) }.onSuccess { complete() }
                .onFailure { error.value = it.message ?: "review_required" }
        }
    }

    fun checkoutPosOrder(
        orderId: String,
        paymentMode: PosPaymentMode,
        customerId: String? = null,
        cashTendered: Long? = null,
        onCheckedOut: (BookRecord) -> Unit,
    ) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                val record = repository.checkoutPosOrder(
                    orderId = orderId,
                    paymentMode = paymentMode,
                    customerId = customerId,
                    cashTendered = cashTendered,
                )
                error.value = ""
                onCheckedOut(record)
            } catch (failure: Exception) {
                error.value = failure.message ?: "invalid_operation"
            } finally {
                saving.value = false
            }
        }
    }
}
