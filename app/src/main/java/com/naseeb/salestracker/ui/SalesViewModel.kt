package com.naseeb.salestracker.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.naseeb.salestracker.data.csv.CsvCodec
import com.naseeb.salestracker.data.csv.WhatsAppReportFormatter
import com.naseeb.salestracker.data.model.AppSettings
import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.data.model.SalesEntryValidator
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.repo.DeleteResult
import com.naseeb.salestracker.data.repo.ImportResult
import com.naseeb.salestracker.data.repo.SalesRepository
import com.naseeb.salestracker.data.repo.SaveResult
import com.naseeb.salestracker.data.repo.SettingsRepository
import com.naseeb.salestracker.data.repo.WipeResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named

enum class ToastType { SUCCESS, WARNING, DANGER }

sealed interface UiEvent {
    data class ShowToast(val message: String, val type: ToastType = ToastType.SUCCESS) : UiEvent
    data class SwitchTab(val tabIndex: Int) : UiEvent
    data class ExportCsv(
        val entries: List<SalesEntry>,
        val financeOptions: List<String>,
        val filename: String
    ) : UiEvent
    data class ShareWhatsApp(val reportText: String) : UiEvent
    data object EntrySaved : UiEvent
    data object ScrollToTop : UiEvent
}

@Serializable
data class SaleRowDraft(
    val editingItemId: String? = null,
    val quantity: String = DEFAULT_QUANTITY,
    val cost: String = "",
    val financeProvider: String = "",
    val modelName: String = ""
) {
    val hasAnyInput: Boolean
        get() = cost.isNotBlank() ||
            financeProvider.isNotBlank() ||
            modelName.isNotBlank() ||
            (quantity.isNotBlank() && quantity != DEFAULT_QUANTITY)

    companion object {
        const val DEFAULT_QUANTITY = "1"
    }

    fun toSaleItemOrNull(category: String): SaleItem? {
        if (!hasAnyInput && editingItemId == null) return null
        val qty = quantity.trim().toIntOrNull() ?: return null
        val trimmedCost = cost.trim()
        val unitValue = if (trimmedCost.isEmpty()) 0L else (trimmedCost.toLongOrNull() ?: return null)
        if (qty <= 0 || qty > 999_999 || unitValue < 0L || unitValue > 999_999_999L) return null
        val provider = financeProvider.trim().ifBlank { null }
        return SaleItem(
            id = editingItemId ?: UUID.randomUUID().toString(),
            category = category,
            modelName = modelName.trim(),
            quantity = qty,
            unitSaleValue = unitValue,
            paymentMethod = if (provider != null) SaleItem.PAYMENT_FINANCE else SaleItem.PAYMENT_READY_CASH,
            financeProvider = provider
        )
    }
}

@Serializable
data class FormState(
    val id: String? = null,
    val date: String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE),
    val shop: String = "",
    val cd: String = "",
    val mobile: String = "",
    val cdCost: Long = 0L,
    val mobileCost: Long = 0L,
    val readyCash: Int = 0,
    val financeMap: Map<String, String> = emptyMap(),
    val items: List<SaleItem> = emptyList(),
    val focusedItemId: String? = null,
    val mobileDraft: SaleRowDraft = SaleRowDraft(),
    val cdDraft: SaleRowDraft = SaleRowDraft()
) {
    val effectiveItems: List<SaleItem>
        get() {
            val mobileItem = mobileDraft.toSaleItemOrNull(SaleItem.CATEGORY_MOBILE)
            val cdItem = cdDraft.toSaleItemOrNull(SaleItem.CATEGORY_CD)
            val replacements = buildMap {
                if (mobileDraft.editingItemId != null && mobileItem != null) put(mobileDraft.editingItemId, mobileItem)
                if (cdDraft.editingItemId != null && cdItem != null) put(cdDraft.editingItemId, cdItem)
            }
            val editingIds = setOfNotNull(mobileDraft.editingItemId, cdDraft.editingItemId)
            val updatedBase = items.mapNotNull { item ->
                when {
                    item.id in replacements -> replacements[item.id]
                    item.id in editingIds -> null
                    else -> item
                }
            }
            val newDrafts = buildList {
                if (mobileDraft.editingItemId == null && mobileItem != null) add(mobileItem)
                if (cdDraft.editingItemId == null && cdItem != null) add(cdItem)
            }
            return updatedBase + newDrafts
        }

    val totalCount: Int
        get() = if (effectiveItems.isNotEmpty()) effectiveItems.sumOf { it.quantity }
        else (cd.toIntOrNull() ?: 0) + (mobile.toIntOrNull() ?: 0)

    val totalFinance: Int
        get() = if (effectiveItems.isNotEmpty()) effectiveItems
            .filter { it.paymentMethod == SaleItem.PAYMENT_FINANCE }
            .sumOf { it.quantity }
        else financeMap.values.sumOf { it.toIntOrNull() ?: 0 }

    val totalSalesValue: Long
        get() = effectiveItems.sumOf { it.lineTotal }

    val readyCashCount: Int
        get() = effectiveItems.filter { it.paymentMethod == SaleItem.PAYMENT_READY_CASH }.sumOf { it.quantity }

    fun financeCount(provider: String): Int = effectiveItems
        .filter { it.paymentMethod == SaleItem.PAYMENT_FINANCE && it.financeProvider.equals(provider, ignoreCase = true) }
        .sumOf { it.quantity }

    val isEditing: Boolean
        get() = id != null
}

private data class FilterResult(
    val entries: List<SalesEntry>,
    val allEntries: List<SalesEntry>,
    val shopFilter: String,
    val startFilter: String?,
    val endFilter: String?
)

data class SalesUiState(
    val entries: List<SalesEntry> = emptyList(),
    val deletedEntries: List<SalesEntry> = emptyList(),
    val allEntries: List<SalesEntry> = emptyList(),
    val selectedShopFilter: String = "ALL",
    val startDateFilter: String? = null,
    val endDateFilter: String? = null,
    val formState: FormState = FormState(),
    val activeTab: Int = 0, // 0 = Add Entry, 1 = View Data, 2 = Settings
    val shopList: List<String> = AppSettings.DEFAULT_SHOPS,
    val financeOptions: List<String> = AppSettings.DEFAULT_FINANCE_OPTIONS,
    val showCalculatedSummary: Boolean = true
) {
    val dateRangeDisplayText: String
        get() {
            if (startDateFilter != null && endDateFilter != null) {
                return "${formatDateForDisplay(startDateFilter)} - ${formatDateForDisplay(endDateFilter)}"
            } else if (startDateFilter != null) {
                return "From ${formatDateForDisplay(startDateFilter)}"
            } else if (endDateFilter != null) {
                return "Until ${formatDateForDisplay(endDateFilter)}"
            }
            return ""
        }

    val matchingExistingEntry: SalesEntry?
        get() {
            if (formState.isEditing || formState.shop.isBlank() || formState.date.isBlank()) return null
            val targetDate = formState.date.trim()
            val targetShop = formState.shop.trim()
            return allEntries.firstOrNull {
                it.date == targetDate && it.shop.equals(targetShop, ignoreCase = true)
            }
        }

    private fun formatDateForDisplay(isoDate: String): String = DateFormats.formatForDisplay(isoDate)
}

@HiltViewModel
class SalesViewModel @Inject constructor(
    private val repository: SalesRepository,
    private val settingsRepository: SettingsRepository,
    @Named("cpu") private val cpuDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle()
) : ViewModel() {

    private companion object {
        const val KEY_FORM_STATE = "form_state"
        const val KEY_EDIT_BASELINE = "edit_baseline"
        const val KEY_ACTIVE_TAB = "active_tab"
        const val KEY_SHOP_FILTER = "shop_filter"
        const val KEY_START_DATE = "start_date_filter"
        const val KEY_END_DATE = "end_date_filter"
        val stateJson = Json { ignoreUnknownKeys = true }
    }

    private fun restoreFormState(key: String): FormState? {
        val raw = savedStateHandle.get<String>(key) ?: return null
        return try {
            stateJson.decodeFromString<FormState>(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun persistFormState(form: FormState) {
        savedStateHandle[KEY_FORM_STATE] = stateJson.encodeToString(form)
    }

    private fun updateFormState(transform: (FormState) -> FormState) {
        _formState.update { current ->
            transform(current).also(::persistFormState)
        }
    }

    private fun setFormState(form: FormState) {
        _formState.value = form
        persistFormState(form)
    }

    private fun setEditBaseline(form: FormState?) {
        editBaselineForm = form
        savedStateHandle[KEY_EDIT_BASELINE] = form?.let { stateJson.encodeToString(it) }
    }

    private fun setActiveTabInternal(index: Int) {
        _activeTab.value = index
        savedStateHandle[KEY_ACTIVE_TAB] = index
    }

    private val _selectedShopFilter = MutableStateFlow(savedStateHandle.get<String>(KEY_SHOP_FILTER) ?: "ALL")
    private val _dateRangeFilter = MutableStateFlow<Pair<String?, String?>>(
        savedStateHandle.get<String>(KEY_START_DATE) to savedStateHandle.get<String>(KEY_END_DATE)
    )
    private val _formState = MutableStateFlow(restoreFormState(KEY_FORM_STATE) ?: FormState())
    private val _activeTab = MutableStateFlow(savedStateHandle.get<Int>(KEY_ACTIVE_TAB) ?: 0)
    private var editBaselineForm: FormState? = restoreFormState(KEY_EDIT_BASELINE)

    private val _uiState = MutableStateFlow(SalesUiState())
    val uiState: StateFlow<SalesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>()
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsRepository.load()
            repository.load()
        }

        val filteredDataFlow = combine(
            repository.entries,
            _selectedShopFilter,
            _dateRangeFilter
        ) { allEntries, shopFilter, dateRange ->
            val (startFilter, endFilter) = dateRange

            val shopFiltered = if (shopFilter == "ALL" || shopFilter.isBlank()) {
                allEntries
            } else {
                allEntries.filter { it.shop.equals(shopFilter, ignoreCase = true) }
            }

            val startDate = startFilter?.let {
                try { LocalDate.parse(it, DateTimeFormatter.ISO_LOCAL_DATE) } catch (_: Exception) { null }
            }
            val endDate = endFilter?.let {
                try { LocalDate.parse(it, DateTimeFormatter.ISO_LOCAL_DATE) } catch (_: Exception) { null }
            }

            val dateFiltered = if (startDate == null && endDate == null) {
                shopFiltered
            } else {
                shopFiltered.filter { entry ->
                    val entryDate = try {
                        LocalDate.parse(entry.date, DateTimeFormatter.ISO_LOCAL_DATE)
                    } catch (_: Exception) {
                        null
                    }
                    if (entryDate == null) {
                        false
                    } else {
                        (startDate == null || !entryDate.isBefore(startDate)) &&
                                (endDate == null || !entryDate.isAfter(endDate))
                    }
                }
            }

            FilterResult(dateFiltered, allEntries, shopFilter, startFilter, endFilter)
        }

        viewModelScope.launch {
            combine(
                filteredDataFlow,
                repository.deletedEntries,
                _formState,
                _activeTab,
                settingsRepository.settings
            ) { filterRes, deletedEntries, form, tab, currentSettings ->
                SalesUiState(
                    entries = filterRes.entries,
                    deletedEntries = deletedEntries,
                    allEntries = filterRes.allEntries,
                    selectedShopFilter = filterRes.shopFilter,
                    startDateFilter = filterRes.startFilter,
                    endDateFilter = filterRes.endFilter,
                    formState = form,
                    activeTab = tab,
                    shopList = currentSettings.shopList,
                    financeOptions = currentSettings.financeOptions,
                    showCalculatedSummary = currentSettings.showCalculatedSummary
                )
            }.collect { newState ->
                _uiState.value = newState
            }
        }
    }

    fun hasUnsavedChanges(): Boolean {
        val form = _formState.value
        return if (form.isEditing) {
            editBaselineForm == null || form != editBaselineForm
        } else {
            form.items.isNotEmpty() || form.mobileDraft.hasAnyInput || form.cdDraft.hasAnyInput
        }
    }

    fun selectTab(index: Int) {
        setActiveTabInternal(index)
        viewModelScope.launch {
            _events.emit(UiEvent.SwitchTab(index))
        }
    }

    fun updateDate(date: String) {
        updateFormState { it.copy(date = date) }
    }

    fun updateShop(shop: String) {
        updateFormState { it.copy(shop = shop) }
    }

    fun updateCd(value: String) {
        updateFormState { it.copy(cd = value) }
    }

    fun updateMobile(value: String) {
        updateFormState { it.copy(mobile = value) }
    }

    fun updateFinance(option: String, value: String) {
        updateFormState { current ->
            val updatedMap = current.financeMap.toMutableMap()
            updatedMap[option] = value
            current.copy(financeMap = updatedMap)
        }
    }

    fun addSaleItem(item: SaleItem) {
        updateFormState { it.copy(items = it.items + item) }
    }

    fun updateSaleItem(item: SaleItem) {
        updateFormState { current ->
            current.copy(
                items = current.items.map { existing -> if (existing.id == item.id) item else existing },
                mobileDraft = if (current.mobileDraft.editingItemId == item.id) SaleRowDraft() else current.mobileDraft,
                cdDraft = if (current.cdDraft.editingItemId == item.id) SaleRowDraft() else current.cdDraft
            )
        }
    }

    fun removeSaleItem(itemId: String) {
        updateFormState { current ->
            current.copy(
                items = current.items.filterNot { it.id == itemId },
                mobileDraft = if (current.mobileDraft.editingItemId == itemId) SaleRowDraft() else current.mobileDraft,
                cdDraft = if (current.cdDraft.editingItemId == itemId) SaleRowDraft() else current.cdDraft
            )
        }
    }

    fun updateRowDraft(
        category: String,
        quantity: String? = null,
        cost: String? = null,
        financeProvider: String? = null,
        modelName: String? = null
    ) {
        updateFormState { current ->
            fun transformDraft(draft: SaleRowDraft) = draft.copy(
                quantity = quantity ?: draft.quantity,
                cost = cost ?: draft.cost,
                financeProvider = financeProvider ?: draft.financeProvider,
                modelName = modelName ?: draft.modelName
            )
            when (category) {
                SaleItem.CATEGORY_MOBILE -> current.copy(mobileDraft = transformDraft(current.mobileDraft))
                SaleItem.CATEGORY_CD -> current.copy(cdDraft = transformDraft(current.cdDraft))
                else -> current
            }
        }
    }

    fun clearRowDraft(category: String) {
        updateFormState { current ->
            when (category) {
                SaleItem.CATEGORY_MOBILE -> current.copy(mobileDraft = SaleRowDraft())
                SaleItem.CATEGORY_CD -> current.copy(cdDraft = SaleRowDraft())
                else -> current
            }
        }
    }

    fun commitRowDraft(category: String): Boolean {
        val current = _formState.value
        val draft = when (category) {
            SaleItem.CATEGORY_MOBILE -> current.mobileDraft
            SaleItem.CATEGORY_CD -> current.cdDraft
            else -> return false
        }
        val item = draft.toSaleItemOrNull(category) ?: return false
        updateFormState { state ->
            val updatedItems = if (draft.editingItemId != null) {
                state.items.map { existing -> if (existing.id == draft.editingItemId) item else existing }
            } else {
                state.items + item
            }
            when (category) {
                SaleItem.CATEGORY_MOBILE -> state.copy(items = updatedItems, mobileDraft = SaleRowDraft())
                SaleItem.CATEGORY_CD -> state.copy(items = updatedItems, cdDraft = SaleRowDraft())
                else -> state
            }
        }
        return true
    }

    fun startEditingRowItem(item: SaleItem) {
        updateFormState { current ->
            val previousDraft = when (item.category) {
                SaleItem.CATEGORY_MOBILE -> current.mobileDraft
                SaleItem.CATEGORY_CD -> current.cdDraft
                else -> null
            }
            val committedItems = if (previousDraft != null && previousDraft.editingItemId != item.id) {
                val validPrev = previousDraft.toSaleItemOrNull(item.category)
                if (validPrev != null) {
                    if (previousDraft.editingItemId != null) {
                        current.items.map { if (it.id == previousDraft.editingItemId) validPrev else it }
                    } else {
                        current.items + validPrev
                    }
                } else {
                    current.items
                }
            } else {
                current.items
            }
            val targetDraft = SaleRowDraft(
                editingItemId = item.id,
                quantity = item.quantity.toString(),
                cost = if (item.unitSaleValue == 0L) "" else item.unitSaleValue.toString(),
                financeProvider = item.financeProvider.orEmpty(),
                modelName = item.modelName
            )
            when (item.category) {
                SaleItem.CATEGORY_MOBILE -> current.copy(items = committedItems, mobileDraft = targetDraft)
                SaleItem.CATEGORY_CD -> current.copy(items = committedItems, cdDraft = targetDraft)
                else -> current
            }
        }
    }

    fun notifyWarning(message: String) {
        viewModelScope.launch {
            _events.emit(UiEvent.ShowToast(message, ToastType.WARNING))
        }
    }

    fun updateBajaj(value: String) = updateFinance("Bajaj", value)
    fun updateIdfc(value: String) = updateFinance("IDFC", value)
    fun updateHdb(value: String) = updateFinance("HDB", value)
    fun updateTvs(value: String) = updateFinance("TVS", value)
    fun updatePoonwala(value: String) = updateFinance("Poonwala", value)
    fun updateOthers(value: String) = updateFinance("Others", value)

    fun setShopFilter(filter: String) {
        _selectedShopFilter.value = filter
        savedStateHandle[KEY_SHOP_FILTER] = filter
    }

    fun setDateRangeFilter(startDate: String?, endDate: String?) {
        _dateRangeFilter.value = startDate to endDate
        savedStateHandle[KEY_START_DATE] = startDate
        savedStateHandle[KEY_END_DATE] = endDate
    }

    fun clearDateRangeFilter() {
        setDateRangeFilter(null, null)
    }

    private fun getCleanInt(valStr: String?): Int {
        if (valStr.isNullOrBlank()) return 0
        val parsed = valStr.toIntOrNull()
        return if (parsed == null || parsed < 0) 0 else parsed
    }

    fun submitEntry() {
        viewModelScope.launch {
            val form = _formState.value
            if (form.date.isBlank() || form.shop.isBlank()) {
                _events.emit(UiEvent.ShowToast("Date and Shop are required fields.", ToastType.WARNING))
                return@launch
            }

            if (form.mobileDraft.hasAnyInput && form.mobileDraft.toSaleItemOrNull(SaleItem.CATEGORY_MOBILE) == null) {
                _events.emit(UiEvent.ShowToast("Complete or clear the Mobile row details.", ToastType.WARNING))
                return@launch
            }
            if (form.cdDraft.hasAnyInput && form.cdDraft.toSaleItemOrNull(SaleItem.CATEGORY_CD) == null) {
                _events.emit(UiEvent.ShowToast("Complete or clear the CD row details.", ToastType.WARNING))
                return@launch
            }

            val resolvedItems = form.effectiveItems

            val currentFinances = _uiState.value.financeOptions
            val financeIntMap = mutableMapOf<String, Int>()
            for (opt in currentFinances) {
                val strVal = form.financeMap[opt]
                financeIntMap[opt] = getCleanInt(strVal)
            }

            val entry = SalesEntry(
                id = form.id ?: UUID.randomUUID().toString(),
                date = form.date.trim(),
                shop = form.shop.trim(),
                cd = if (resolvedItems.isEmpty()) getCleanInt(form.cd) else 0,
                mobile = if (resolvedItems.isEmpty()) getCleanInt(form.mobile) else 0,
                cdCost = if (resolvedItems.isEmpty()) form.cdCost else 0L,
                mobileCost = if (resolvedItems.isEmpty()) form.mobileCost else 0L,
                readyCash = if (resolvedItems.isEmpty()) form.readyCash else 0,
                financeValues = if (resolvedItems.isEmpty()) financeIntMap else emptyMap(),
                items = resolvedItems
            )

            val allowedShops = (_uiState.value.shopList + repository.entries.value.map { it.shop })
                .filter { it.isNotBlank() }
                .distinct()
            val validationErrors = SalesEntryValidator.validate(
                entry,
                if (allowedShops.isNotEmpty()) allowedShops else AppSettings.DEFAULT_SHOPS
            )
            if (validationErrors.isNotEmpty()) {
                _events.emit(UiEvent.ShowToast("Invalid entry data.", ToastType.WARNING))
                return@launch
            }

            if (form.isEditing) {
                when (withContext(cpuDispatcher) { repository.update(entry) }) {
                    is SaveResult.Saved -> {
                        cancelEditInternal()
                        _events.emit(UiEvent.ShowToast("Record updated successfully!", ToastType.SUCCESS))
                        _events.emit(UiEvent.EntrySaved)
                        _events.emit(UiEvent.ScrollToTop)
                    }
                    is SaveResult.Duplicate -> {
                        _events.emit(UiEvent.ShowToast("An entry for ${entry.shop} on this date already exists. Edit the existing record instead.", ToastType.DANGER))
                    }
                    is SaveResult.Invalid -> {
                        _events.emit(UiEvent.ShowToast("Invalid entry data.", ToastType.WARNING))
                    }
                    else -> {
                        _events.emit(UiEvent.ShowToast("Failed to update record.", ToastType.DANGER))
                    }
                }
            } else {
                val existing = repository.entries.value.firstOrNull {
                    it.date == entry.date && it.shop.equals(entry.shop, ignoreCase = true)
                }
                if (existing != null && existing.items.isNotEmpty() && resolvedItems.isNotEmpty()) {
                    val mergedEntry = existing.copy(items = existing.items + resolvedItems)
                    when (withContext(cpuDispatcher) { repository.update(mergedEntry) }) {
                        is SaveResult.Saved -> {
                            val addedCount = resolvedItems.size
                            val totalItems = mergedEntry.items.size
                            resetFormFieldsInternal()
                            _events.emit(
                                UiEvent.ShowToast(
                                    "Added $addedCount item(s) to ${existing.shop} ($totalItems total).",
                                    ToastType.SUCCESS
                                )
                            )
                            _events.emit(UiEvent.EntrySaved)
                            _events.emit(UiEvent.ScrollToTop)
                        }
                        is SaveResult.Invalid -> {
                            _events.emit(UiEvent.ShowToast("Invalid entry data.", ToastType.WARNING))
                        }
                        else -> {
                            _events.emit(UiEvent.ShowToast("Failed to append to existing record.", ToastType.DANGER))
                        }
                    }
                    return@launch
                }

                when (withContext(cpuDispatcher) { repository.add(entry) }) {
                    is SaveResult.Saved -> {
                        resetFormFieldsInternal()
                        _events.emit(UiEvent.ShowToast("Data Saved Successfully", ToastType.SUCCESS))
                        _events.emit(UiEvent.EntrySaved)
                        _events.emit(UiEvent.ScrollToTop)
                    }
                    is SaveResult.Duplicate -> {
                        val msg = if (existing != null && existing.items.isEmpty()) {
                            "A count-only record for ${entry.shop} on this date already exists. Edit it from the Data tab."
                        } else {
                            "An entry for ${entry.shop} on this date already exists. Edit the existing record instead."
                        }
                        _events.emit(UiEvent.ShowToast(msg, ToastType.DANGER))
                    }
                    is SaveResult.Invalid -> {
                        _events.emit(UiEvent.ShowToast("Invalid entry data.", ToastType.WARNING))
                    }
                    else -> {
                        _events.emit(UiEvent.ShowToast("Failed to commit record.", ToastType.DANGER))
                    }
                }
            }
        }
    }

    fun editEntry(entry: SalesEntry) {
        editEntryInternal(entry, focusedItemId = null, toastMessage = "Record loaded into editor.")
    }

    fun editEntryItem(entry: SalesEntry, item: SaleItem) {
        val itemLabel = item.modelName.ifBlank { item.category }
        editEntryInternal(entry, focusedItemId = item.id, toastMessage = "Editing $itemLabel.")
    }

    private fun editEntryInternal(entry: SalesEntry, focusedItemId: String?, toastMessage: String) {
        val resolvedFinances = entry.getResolvedFinances()
        val formFinances = resolvedFinances.mapValues {
            if (it.value != 0) it.value.toString() else ""
        }
        val focusedItem = focusedItemId?.let { targetId -> entry.items.firstOrNull { it.id == targetId } }
        fun SaleItem.toDraft() = SaleRowDraft(
            editingItemId = id,
            quantity = quantity.toString(),
            cost = if (unitSaleValue == 0L) "" else unitSaleValue.toString(),
            financeProvider = financeProvider.orEmpty(),
            modelName = modelName
        )
        val autoMobileDraft = if (focusedItemId == null) {
            entry.items.filter { it.category == SaleItem.CATEGORY_MOBILE }.singleOrNull()?.toDraft()
        } else {
            focusedItem?.takeIf { it.category == SaleItem.CATEGORY_MOBILE }?.toDraft()
        }
        val autoCdDraft = if (focusedItemId == null) {
            entry.items.filter { it.category == SaleItem.CATEGORY_CD }.singleOrNull()?.toDraft()
        } else {
            focusedItem?.takeIf { it.category == SaleItem.CATEGORY_CD }?.toDraft()
        }

        val loadedForm = FormState(
            id = entry.id,
            date = entry.date,
            shop = entry.shop,
            cd = if (entry.cd != 0) entry.cd.toString() else "",
            mobile = if (entry.mobile != 0) entry.mobile.toString() else "",
            cdCost = entry.cdCost,
            mobileCost = entry.mobileCost,
            readyCash = entry.readyCash,
            financeMap = formFinances,
            items = entry.items,
            focusedItemId = focusedItemId,
            mobileDraft = autoMobileDraft ?: SaleRowDraft(),
            cdDraft = autoCdDraft ?: SaleRowDraft()
        )
        setEditBaseline(loadedForm)
        setFormState(loadedForm)
        setActiveTabInternal(0)
        viewModelScope.launch {
            _events.emit(UiEvent.ShowToast(toastMessage, ToastType.SUCCESS))
        }
    }

    fun cancelEdit() {
        cancelEditInternal()
    }

    private fun cancelEditInternal() {
        resetFormFieldsInternal(preserveShop = true)
    }

    private fun resetFormFieldsInternal(preserveShop: Boolean = true) {
        val retainedShop = if (preserveShop) _formState.value.shop else ""
        setEditBaseline(null)
        setFormState(
            FormState(
                date = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE),
                shop = retainedShop
            )
        )
    }

    fun deleteEntryItem(entry: SalesEntry, itemId: String) {
        viewModelScope.launch {
            when (withContext(cpuDispatcher) { repository.deleteItem(entry.id, itemId) }) {
                is DeleteResult.Deleted -> {
                    if (_formState.value.id == entry.id) {
                        cancelEditInternal()
                    }
                    _events.emit(UiEvent.ShowToast("Moved item to Recycle Bin.", ToastType.SUCCESS))
                }
                else -> {
                    _events.emit(UiEvent.ShowToast("Storage Error.", ToastType.DANGER))
                }
            }
        }
    }

    fun deleteEntry(id: String) {
        viewModelScope.launch {
            when (withContext(cpuDispatcher) { repository.delete(id) }) {
                is DeleteResult.Deleted -> {
                    if (_formState.value.id == id) {
                        cancelEditInternal()
                    }
                    _events.emit(UiEvent.ShowToast("Record deleted.", ToastType.SUCCESS))
                }
                else -> {
                    _events.emit(UiEvent.ShowToast("Storage Error.", ToastType.DANGER))
                }
            }
        }
    }

    fun restoreEntry(id: String) {
        viewModelScope.launch {
            when (val result = withContext(cpuDispatcher) { repository.restore(id) }) {
                is SaveResult.Saved -> _events.emit(UiEvent.ShowToast("Record restored.", ToastType.SUCCESS))
                is SaveResult.Duplicate -> _events.emit(UiEvent.ShowToast("A record for this shop and date already exists. Remove or edit it before restoring.", ToastType.WARNING))
                SaveResult.NotFound -> _events.emit(UiEvent.ShowToast("Deleted record was not found.", ToastType.WARNING))
                is SaveResult.Invalid -> _events.emit(UiEvent.ShowToast("This record cannot be restored because its data is invalid.", ToastType.WARNING))
                is SaveResult.IoFailure -> _events.emit(UiEvent.ShowToast("Could not restore record.", ToastType.DANGER))
            }
        }
    }

    fun permanentlyDeleteEntry(id: String) {
        viewModelScope.launch {
            when (withContext(cpuDispatcher) { repository.permanentlyDelete(id) }) {
                DeleteResult.Deleted -> _events.emit(UiEvent.ShowToast("Record permanently deleted.", ToastType.SUCCESS))
                DeleteResult.NotFound -> _events.emit(UiEvent.ShowToast("Deleted record was not found.", ToastType.WARNING))
                is DeleteResult.IoFailure -> _events.emit(UiEvent.ShowToast("Could not permanently delete record.", ToastType.DANGER))
            }
        }
    }

    fun emptyRecycleBin() {
        viewModelScope.launch {
            when (val result = withContext(cpuDispatcher) { repository.emptyRecycleBin() }) {
                is WipeResult.Wiped -> _events.emit(UiEvent.ShowToast("Recycle Bin emptied (${result.count} records).", ToastType.SUCCESS))
                is WipeResult.IoFailure -> _events.emit(UiEvent.ShowToast("Could not empty Recycle Bin.", ToastType.DANGER))
            }
        }
    }

    fun exportCsv() {
        viewModelScope.launch {
            val currentEntries = _uiState.value.entries
            if (currentEntries.isEmpty()) {
                _events.emit(UiEvent.ShowToast("No data available to export.", ToastType.DANGER))
                return@launch
            }
            val shopFilter = _selectedShopFilter.value
            val financeOptions = _uiState.value.financeOptions
            val dateStr = DateFormats.formatForDisplay(LocalDate.now())
            val shopPart = if (shopFilter == "ALL") "ALL_SHOPS" else shopFilter.replace("\\s+".toRegex(), "_")
            val filename = "DAILY_SALE_DATA_${shopPart}_$dateStr.csv"
            _events.emit(UiEvent.ExportCsv(currentEntries, financeOptions, filename))
        }
    }

    fun exportAllCsv() {
        viewModelScope.launch {
            val allActive = _uiState.value.allEntries
            if (allActive.isEmpty()) {
                _events.emit(UiEvent.ShowToast("No data available to export.", ToastType.DANGER))
                return@launch
            }
            val financeOptions = _uiState.value.financeOptions
            val dateStr = DateFormats.formatForDisplay(LocalDate.now())
            val filename = "DAILY_SALE_DATA_ALL_SHOPS_$dateStr.csv"
            _events.emit(UiEvent.ExportCsv(allActive, financeOptions, filename))
        }
    }

    fun shareWhatsAppReport() {
        shareWhatsAppReport(today = LocalDate.now())
    }

    internal fun shareWhatsAppReport(today: LocalDate) {
        val state = _uiState.value
        val hasDateFilter = state.startDateFilter != null || state.endDateFilter != null
        val todayIso = today.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val reportEntries = if (hasDateFilter) {
            state.entries
        } else {
            state.entries.filter { it.date == todayIso }
        }

        if (reportEntries.isEmpty()) {
            val message = if (hasDateFilter) {
                "No data available to share."
            } else {
                "No data available for today (${DateFormats.formatForDisplay(today)})."
            }
            viewModelScope.launch {
                _events.emit(UiEvent.ShowToast(message, ToastType.WARNING))
            }
            return
        }

        val reportDateText = if (hasDateFilter) {
            state.dateRangeDisplayText
        } else {
            DateFormats.formatForDisplay(today)
        }

        val report = WhatsAppReportFormatter.format(
            entries = reportEntries,
            shopFilter = state.selectedShopFilter,
            dateRangeText = reportDateText,
            financeOptions = state.financeOptions
        )
        viewModelScope.launch { _events.emit(UiEvent.ShareWhatsApp(report)) }
    }

    fun importCsvText(csvText: String) {
        viewModelScope.launch {
            val knownShops = (_uiState.value.shopList + repository.entries.value.map { it.shop }).filter { it.isNotBlank() }.distinct()
            val decodeResult = withContext(cpuDispatcher) {
                CsvCodec.decode(csvText, knownShops, _uiState.value.financeOptions)
            }
            handleCsvDecodeResult(decodeResult)
        }
    }

    fun importCsvResult(decodeResult: CsvCodec.CsvDecodeResult) {
        viewModelScope.launch { handleCsvDecodeResult(decodeResult) }
    }

    fun reportCsvImportReadError() {
        viewModelScope.launch {
            _events.emit(UiEvent.ShowToast("Failed to read CSV file.", ToastType.DANGER))
        }
    }

    private suspend fun handleCsvDecodeResult(decodeResult: CsvCodec.CsvDecodeResult) {
        when (decodeResult) {
                is CsvCodec.CsvDecodeResult.InvalidHeader -> {
                    _events.emit(UiEvent.ShowToast("Invalid CSV format or headers.", ToastType.DANGER))
                }
                is CsvCodec.CsvDecodeResult.Success -> {
                    val entriesToImport = decodeResult.entries
                    if (entriesToImport.isEmpty()) {
                        _events.emit(UiEvent.ShowToast("No valid records found in CSV.", ToastType.WARNING))
                        return
                    }
            when (val importRes = withContext(cpuDispatcher) { repository.import(entriesToImport) }) {
                        is ImportResult.Imported -> {
                            val msg = "Imported ${importRes.imported} records (${importRes.skippedDuplicates} duplicates, ${importRes.skippedInvalid} invalid skipped)."
                            _events.emit(UiEvent.ShowToast(msg, ToastType.SUCCESS))
                        }
                        is ImportResult.IoFailure -> {
                            _events.emit(UiEvent.ShowToast("Failed to save imported records.", ToastType.DANGER))
                        }
                    }
                }
            }
    }

    fun wipeRecords() {
        viewModelScope.launch {
            when (withContext(cpuDispatcher) { repository.wipe() }) {
                is WipeResult.Wiped -> {
                    resetFormFieldsInternal(preserveShop = false)
                    _events.emit(UiEvent.ShowToast("All records have been completely wiped.", ToastType.DANGER))
                }
                is WipeResult.IoFailure -> {
                    _events.emit(UiEvent.ShowToast("Failed to wipe records.", ToastType.DANGER))
                }
            }
        }
    }

    // --- Customization Settings Actions ---

    fun addShop(shopName: String) {
        viewModelScope.launch {
            val trimmed = shopName.trim().uppercase()
            if (trimmed.isBlank()) return@launch
            if (settingsRepository.addShop(trimmed)) {
                _events.emit(UiEvent.ShowToast("Shop added successfully!", ToastType.SUCCESS))
            } else {
                _events.emit(UiEvent.ShowToast("Shop name already exists or is invalid.", ToastType.WARNING))
            }
        }
    }

    fun removeShop(shopName: String) {
        viewModelScope.launch {
            if (_uiState.value.shopList.size <= 1) {
                _events.emit(UiEvent.ShowToast("At least one shop must remain.", ToastType.WARNING))
                return@launch
            }
            if (settingsRepository.removeShop(shopName)) {
                if (_selectedShopFilter.value.equals(shopName, ignoreCase = true)) {
                    setShopFilter("ALL")
                }
                if (_formState.value.shop.equals(shopName, ignoreCase = true)) {
                    updateFormState { it.copy(shop = "") }
                }
                _events.emit(UiEvent.ShowToast("Shop removed from list.", ToastType.SUCCESS))
            }
        }
    }

    fun renameShop(oldName: String, newName: String) {
        viewModelScope.launch {
            val trimmedNew = newName.trim().uppercase()
            if (trimmedNew.isBlank() || trimmedNew.equals(oldName, ignoreCase = true)) return@launch
            val originalSettings = settingsRepository.settings.value
            if (settingsRepository.renameShop(oldName, trimmedNew)) {
                val salesOk = withContext(cpuDispatcher) { repository.renameShop(oldName, trimmedNew) }
                if (!salesOk) {
                    val rollbackOk = settingsRepository.save(originalSettings)
                    val message = if (rollbackOk) {
                        "Failed to update sales records for renamed shop. Settings were restored."
                    } else {
                        "Shop rename failed and settings could not be restored. Reopen settings and verify the shop list."
                    }
                    _events.emit(UiEvent.ShowToast(message, ToastType.DANGER))
                    return@launch
                }
                if (_selectedShopFilter.value.equals(oldName, ignoreCase = true)) {
                    setShopFilter(trimmedNew)
                }
                if (_formState.value.shop.equals(oldName, ignoreCase = true)) {
                    updateFormState { it.copy(shop = trimmedNew) }
                }
                _events.emit(UiEvent.ShowToast("Shop renamed successfully!", ToastType.SUCCESS))
            } else {
                _events.emit(UiEvent.ShowToast("Shop name already exists or failed to save.", ToastType.WARNING))
            }
        }
    }

    fun addFinanceOption(optionName: String) {
        viewModelScope.launch {
            val trimmed = optionName.trim()
            if (trimmed.isBlank()) return@launch
            if (settingsRepository.addFinanceOption(trimmed)) {
                _events.emit(UiEvent.ShowToast("Finance option added!", ToastType.SUCCESS))
            } else {
                _events.emit(UiEvent.ShowToast("Finance option already exists or failed to save.", ToastType.WARNING))
            }
        }
    }

    fun removeFinanceOption(optionName: String) {
        viewModelScope.launch {
            if (_uiState.value.financeOptions.size <= 1) {
                _events.emit(UiEvent.ShowToast("At least one finance option must remain.", ToastType.WARNING))
                return@launch
            }
            val originalSettings = settingsRepository.settings.value
            if (settingsRepository.removeFinanceOption(optionName)) {
                val salesOk = withContext(cpuDispatcher) { repository.deleteFinanceKey(optionName) }
                if (!salesOk) {
                    val rollbackOk = settingsRepository.save(originalSettings)
                    val message = if (rollbackOk) {
                        "Failed to delete finance key from sales records. Settings were restored."
                    } else {
                        "Finance removal failed and settings could not be restored. Reopen settings and verify the finance options."
                    }
                    _events.emit(UiEvent.ShowToast(message, ToastType.DANGER))
                    return@launch
                }
                updateFormState { form ->
                    val updatedMap = form.financeMap.toMutableMap()
                    updatedMap.remove(optionName)
                    form.copy(financeMap = updatedMap)
                }
                _events.emit(UiEvent.ShowToast("Finance option removed.", ToastType.SUCCESS))
            } else {
                _events.emit(UiEvent.ShowToast("Failed to remove finance option.", ToastType.DANGER))
            }
        }
    }

    fun renameFinanceOption(oldName: String, newName: String) {
        viewModelScope.launch {
            val trimmedNew = newName.trim()
            if (trimmedNew.isBlank() || trimmedNew == oldName) return@launch
            val originalSettings = settingsRepository.settings.value
            if (settingsRepository.renameFinanceOption(oldName, trimmedNew)) {
                val salesOk = withContext(cpuDispatcher) { repository.renameFinanceKey(oldName, trimmedNew) }
                if (!salesOk) {
                    val rollbackOk = settingsRepository.save(originalSettings)
                    val message = if (rollbackOk) {
                        "Failed to update sales records for renamed finance key. Settings were restored."
                    } else {
                        "Finance rename failed and settings could not be restored. Reopen settings and verify the finance options."
                    }
                    _events.emit(UiEvent.ShowToast(message, ToastType.DANGER))
                    return@launch
                }
                updateFormState { form ->
                    val updatedMap = form.financeMap.toMutableMap()
                    val existingVal = updatedMap.remove(oldName)
                    if (existingVal != null) {
                        updatedMap[trimmedNew] = existingVal
                    }
                    form.copy(financeMap = updatedMap)
                }
                _events.emit(UiEvent.ShowToast("Finance option renamed successfully!", ToastType.SUCCESS))
            } else {
                _events.emit(UiEvent.ShowToast("Finance option already exists or failed to save.", ToastType.WARNING))
            }
        }
    }

    fun setShowCalculatedSummary(enabled: Boolean) {
        viewModelScope.launch {
            if (!settingsRepository.setShowCalculatedSummary(enabled)) {
                _events.emit(UiEvent.ShowToast("Failed to save display preference.", ToastType.DANGER))
            }
        }
    }

    fun resetSettingsToDefaults() {
        viewModelScope.launch {
            if (settingsRepository.resetToDefaults()) {
                _events.emit(UiEvent.ShowToast("Settings restored to defaults.", ToastType.SUCCESS))
            } else {
                _events.emit(UiEvent.ShowToast("Failed to reset settings.", ToastType.DANGER))
            }
        }
    }
}
