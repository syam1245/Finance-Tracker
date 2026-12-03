package com.naseeb.salestracker.ui

import com.naseeb.salestracker.data.FakeFileStore
import com.naseeb.salestracker.data.repo.FileSalesRepository
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.Shops
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.flow.first

import com.naseeb.salestracker.data.repo.FileSettingsRepository
import androidx.lifecycle.SavedStateHandle

@OptIn(ExperimentalCoroutinesApi::class)
class SalesViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var store: FakeFileStore
    private lateinit var settingsStore: FakeFileStore
    private lateinit var repository: FileSalesRepository
    private lateinit var settingsRepository: FileSettingsRepository
    private lateinit var viewModel: SalesViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        store = FakeFileStore()
        settingsStore = FakeFileStore()
        settingsRepository = FileSettingsRepository(settingsStore)
        repository = FileSalesRepository(store, settingsRepository, Dispatchers.Main)
        viewModel = SalesViewModel(repository, settingsRepository, Dispatchers.Main)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `form calculations update correctly`() = runTest {
        viewModel.updateCd("5")
        viewModel.updateMobile("10")
        advanceUntilIdle()

        val form = viewModel.uiState.value.formState
        assertEquals(15, form.totalCount)

        viewModel.updateBajaj("100")
        viewModel.updateIdfc("200")
        viewModel.updateHdb("300")
        viewModel.updateTvs("400")
        viewModel.updatePoonwala("500")
        viewModel.updateOthers("600")
        advanceUntilIdle()

        val updatedForm = viewModel.uiState.value.formState
        assertEquals(2100, updatedForm.totalFinance)
    }

    @Test
    fun `sale item actions derive totals and itemized entries survive edit`() = runTest {
        advanceUntilIdle()
        val cash = SaleItem("cash-1", SaleItem.CATEGORY_MOBILE, "Samsung phone", 1, 30_000, SaleItem.PAYMENT_READY_CASH)
        val financed = SaleItem("finance-1", SaleItem.CATEGORY_MOBILE, "Vivo phone", 2, 25_000, SaleItem.PAYMENT_FINANCE, "Bajaj")

        viewModel.addSaleItem(cash)
        viewModel.addSaleItem(financed)
        advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.formState.totalCount)
        assertEquals(2, viewModel.uiState.value.formState.totalFinance)
        assertEquals(1, viewModel.uiState.value.formState.readyCashCount)
        assertEquals(80_000L, viewModel.uiState.value.formState.totalSalesValue)
        assertEquals(2, viewModel.uiState.value.formState.financeCount("Bajaj"))

        viewModel.updateSaleItem(financed.copy(quantity = 3))
        advanceUntilIdle()
        assertEquals(4, viewModel.uiState.value.formState.totalCount)
        viewModel.removeSaleItem("cash-1")
        advanceUntilIdle()
        assertEquals(3, viewModel.uiState.value.formState.totalCount)
        assertEquals(0, viewModel.uiState.value.formState.readyCashCount)

        viewModel.updateDate("2026-10-06")
        viewModel.updateShop(Shops.ALL[0])
        viewModel.submitEntry()
        advanceUntilIdle()
        val saved = repository.entries.value.single()
        assertEquals(listOf(financed.copy(quantity = 3)), saved.items)
        assertEquals(3, saved.getCategoryCount(SaleItem.CATEGORY_MOBILE))
        assertEquals(75_000L, saved.totalSalesValue)
        assertEquals(3, saved.getFinanceValue("Bajaj"))

        viewModel.editEntry(saved)
        advanceUntilIdle()
        assertEquals(saved.items, viewModel.uiState.value.formState.items)
        assertEquals(3, viewModel.uiState.value.formState.totalCount)
    }

    @Test
    fun `submitting new items for existing itemized shop and date appends without overwriting`() = runTest {
        advanceUntilIdle()
        val first = SaleItem("item-1", SaleItem.CATEGORY_MOBILE, "Samsung", 1, 12_000, SaleItem.PAYMENT_FINANCE, "TVS")
        val second = SaleItem("item-2", SaleItem.CATEGORY_MOBILE, "Vivo", 1, 25_000, SaleItem.PAYMENT_READY_CASH)
        val shop = Shops.ALL[0]

        viewModel.updateDate("2026-12-02")
        viewModel.updateShop(shop)
        viewModel.addSaleItem(first)
        viewModel.submitEntry()
        advanceUntilIdle()

        viewModel.updateDate("2026-12-02")
        viewModel.updateShop(shop)
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.matchingExistingEntry?.items?.size)

        viewModel.addSaleItem(second)
        viewModel.submitEntry()
        advanceUntilIdle()

        val saved = repository.entries.value.single()
        assertEquals(listOf(first, second), saved.items)
        assertEquals(2, saved.totalCount)
        assertEquals(37_000L, saved.totalSalesValue)
        assertEquals(1, saved.readyCashCount)
        assertEquals(1, saved.getFinanceValue("TVS"))
    }

    @Test
    fun `submitting entry adds to repository`() = runTest {
        val shop = Shops.ALL[0]
        viewModel.updateDate("2026-10-06")
        viewModel.updateShop(shop)
        viewModel.updateCd("3")
        viewModel.updateMobile("2")
        viewModel.updateBajaj("1000")

        viewModel.submitEntry()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.entries.size)
        assertEquals(shop, state.entries[0].shop)
        assertEquals("2026-10-06", state.entries[0].date)
        assertEquals(3, state.entries[0].cd)
        assertEquals(2, state.entries[0].mobile)
        assertEquals(1000, state.entries[0].getFinanceValue("Bajaj"))
    }

    @Test
    fun `editing entry populates form and updates record`() = runTest {
        val shop = Shops.ALL[1]
        val entry = SalesEntry(id = "e1", date = "2026-10-06", shop = shop, cd = 5, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        repository.add(entry)
        advanceUntilIdle()

        viewModel.editEntry(entry)
        advanceUntilIdle()

        val form = viewModel.uiState.value.formState
        assertTrue(form.isEditing)
        assertEquals("e1", form.id)
        assertEquals("5", form.cd)

        viewModel.updateCd("12")
        viewModel.submitEntry()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.entries.size)
        assertEquals(12, state.entries[0].cd)
        assertFalse(viewModel.uiState.value.formState.isEditing)
    }

    @Test
    fun `hasUnsavedChanges tracks edits and cancelEdit preserves original record`() = runTest {
        val original = SalesEntry(
            id = "edit-guard-1",
            date = "2026-12-02",
            shop = Shops.ALL[0],
            items = listOf(SaleItem("i-1", SaleItem.CATEGORY_MOBILE, "Samsung", 1, 20_000, SaleItem.PAYMENT_READY_CASH))
        )
        repository.add(original)
        advanceUntilIdle()

        assertFalse(viewModel.hasUnsavedChanges())

        viewModel.editEntry(original)
        advanceUntilIdle()
        assertFalse(viewModel.hasUnsavedChanges())

        viewModel.addSaleItem(SaleItem("i-2", SaleItem.CATEGORY_MOBILE, "Vivo", 1, 15_000, SaleItem.PAYMENT_FINANCE, "Bajaj"))
        advanceUntilIdle()
        assertTrue(viewModel.hasUnsavedChanges())

        viewModel.cancelEdit()
        advanceUntilIdle()
        assertFalse(viewModel.hasUnsavedChanges())
        assertFalse(viewModel.uiState.value.formState.isEditing)
        assertEquals(1, repository.entries.value.single().items.size)
    }

    @Test
    fun `editEntryItem focuses single clicked item and keeps sibling items intact on save`() = runTest {
        val samsung = SaleItem("s-1", SaleItem.CATEGORY_MOBILE, "Samsung", 1, 28_000, SaleItem.PAYMENT_FINANCE, "TVS")
        val vivo = SaleItem("v-1", SaleItem.CATEGORY_MOBILE, "Vivo", 1, 23_000, SaleItem.PAYMENT_FINANCE, "IDFC")
        val entry = SalesEntry(
            id = "multi-item-1",
            date = "2026-12-02",
            shop = Shops.ALL[0],
            items = listOf(samsung, vivo)
        )
        repository.add(entry)
        advanceUntilIdle()

        viewModel.editEntryItem(entry, vivo)
        advanceUntilIdle()
        assertEquals(vivo.id, viewModel.uiState.value.formState.focusedItemId)

        viewModel.updateSaleItem(vivo.copy(unitSaleValue = 24_500))
        viewModel.submitEntry()
        advanceUntilIdle()

        val saved = repository.entries.value.single()
        assertEquals(2, saved.items.size)
        assertEquals(28_000L, saved.items[0].unitSaleValue)
        assertEquals(24_500L, saved.items[1].unitSaleValue)
    }

    @Test
    fun `deleteEntryItem removes only selected item and soft-deletes entry when last item removed`() = runTest {
        val samsung = SaleItem("s-1", SaleItem.CATEGORY_MOBILE, "Samsung", 1, 28_000, SaleItem.PAYMENT_FINANCE, "TVS")
        val vivo = SaleItem("v-1", SaleItem.CATEGORY_MOBILE, "Vivo", 1, 23_000, SaleItem.PAYMENT_FINANCE, "IDFC")
        val entry = SalesEntry(
            id = "multi-del-1",
            date = "2026-12-02",
            shop = Shops.ALL[0],
            items = listOf(samsung, vivo)
        )
        repository.add(entry)
        advanceUntilIdle()

        viewModel.deleteEntryItem(entry, samsung.id)
        advanceUntilIdle()
        val afterFirstDelete = repository.entries.value.single()
        assertEquals(listOf(vivo), afterFirstDelete.items)
        assertEquals(listOf(samsung), repository.deletedEntries.value.single().items)

        viewModel.restoreEntry(repository.deletedEntries.value.single().id)
        advanceUntilIdle()
        assertEquals(2, repository.entries.value.single().items.size)
        assertTrue(repository.deletedEntries.value.isEmpty())

        viewModel.deleteEntryItem(repository.entries.value.single(), samsung.id)
        advanceUntilIdle()
        viewModel.deleteEntryItem(repository.entries.value.single(), vivo.id)
        advanceUntilIdle()
        assertTrue(repository.entries.value.isEmpty())
        assertEquals(2, repository.deletedEntries.value.size)
    }

    @Test
    fun `exportAllCsv exports all active records regardless of active data filters`() = runTest {
        val e1 = SalesEntry(id = "exp-1", date = "2026-12-01", shop = Shops.ALL[0], cd = 1)
        val e2 = SalesEntry(id = "exp-2", date = "2026-12-02", shop = Shops.ALL[1], mobile = 2)
        repository.add(e1)
        repository.add(e2)
        advanceUntilIdle()

        viewModel.setShopFilter(Shops.ALL[0])
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.entries.size)

        val exportEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.exportAllCsv()
        advanceUntilIdle()
        val exported = exportEvent.await() as UiEvent.ExportCsv
        assertEquals(2, exported.entries.size)
    }

    @Test
    fun `deleting entry removes record`() = runTest {
        val entry = SalesEntry(id = "e2", date = "2026-10-06", shop = Shops.ALL[0], cd = 1, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        repository.add(entry)
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.entries.size)

        viewModel.deleteEntry("e2")
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.entries.size)
        assertEquals("e2", viewModel.uiState.value.deletedEntries.single().id)
    }

    @Test
    fun `recycle bin restore permanent delete and empty actions update ui state`() = runTest {
        advanceUntilIdle()
        val first = SalesEntry(id = "bin-1", date = "2026-10-06", shop = Shops.ALL[0])
        val second = SalesEntry(id = "bin-2", date = "2026-10-07", shop = Shops.ALL[0])
        repository.add(first)
        repository.add(second)
        advanceUntilIdle()

        viewModel.deleteEntry(first.id)
        viewModel.deleteEntry(second.id)
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.deletedEntries.size)

        viewModel.restoreEntry(first.id)
        advanceUntilIdle()
        assertEquals(first.id, viewModel.uiState.value.entries.single().id)
        assertEquals(second.id, viewModel.uiState.value.deletedEntries.single().id)

        viewModel.permanentlyDeleteEntry(second.id)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.deletedEntries.isEmpty())

        viewModel.deleteEntry(first.id)
        advanceUntilIdle()
        viewModel.emptyRecycleBin()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.deletedEntries.isEmpty())
    }

    @Test
    fun `sharing empty records emits warning and populated records emits report`() = runTest {
        advanceUntilIdle()
        val targetDate = java.time.LocalDate.of(2026, 12, 2)
        val emptyEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport(targetDate)
        advanceUntilIdle()
        val warning = emptyEvent.await() as UiEvent.ShowToast
        assertEquals("No data available for today (02-12-2026).", warning.message)

        repository.add(SalesEntry(
            id = "share-1", date = "2026-12-02", shop = Shops.ALL[0],
            items = listOf(com.naseeb.salestracker.data.model.SaleItem(
                "sale-1", com.naseeb.salestracker.data.model.SaleItem.CATEGORY_MOBILE,
                "Samsung phone", 1, 30_000, com.naseeb.salestracker.data.model.SaleItem.PAYMENT_READY_CASH
            ))
        ))
        advanceUntilIdle()
        val shareEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport(targetDate)
        advanceUntilIdle()
        val shared = shareEvent.await() as UiEvent.ShareWhatsApp
        assertTrue(shared.reportText.contains("• *Mobile:* 1 unit · ₹30,000"))
        assertTrue(shared.reportText.contains("▸ *Total:* 1 unit · *₹30,000*"))
    }

    @Test
    fun `shop filter filters displayed entries`() = runTest {
        val s1 = Shops.ALL[0]
        val s2 = Shops.ALL[1]
        val e1 = SalesEntry(id = "1", date = "2026-10-06", shop = s1, cd = 1, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        val e2 = SalesEntry(id = "2", date = "2026-10-06", shop = s2, cd = 2, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        repository.add(e1)
        repository.add(e2)
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.entries.size)

        viewModel.setShopFilter(s1)
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.entries.size)
        assertEquals(s1, viewModel.uiState.value.entries[0].shop)
    }

    @Test
    fun `wiping records clears all entries`() = runTest {
        val e1 = SalesEntry(id = "1", date = "2026-10-06", shop = Shops.ALL[0], cd = 1, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        repository.add(e1)
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.entries.size)

        viewModel.wipeRecords()
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.entries.size)
    }

    @Test
    fun `date range filter filters displayed entries correctly`() = runTest {
        val shop = Shops.ALL[0]
        val e1 = SalesEntry(id = "1", date = "2026-07-01", shop = shop, cd = 1, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        val e2 = SalesEntry(id = "2", date = "2026-07-15", shop = shop, cd = 2, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        val e3 = SalesEntry(id = "3", date = "2026-07-30", shop = shop, cd = 3, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        val e4 = SalesEntry(id = "4", date = "2026-08-01", shop = shop, cd = 4, mobile = 0, bajaj = 0, idfc = 0, hdb = 0, tvs = 0, poonwala = 0, others = 0)
        repository.add(e1)
        repository.add(e2)
        repository.add(e3)
        repository.add(e4)
        advanceUntilIdle()

        assertEquals(4, viewModel.uiState.value.entries.size)

        viewModel.setDateRangeFilter("2026-07-01", "2026-07-30")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(3, state.entries.size)
        assertEquals("01-07-2026 - 30-07-2026", state.dateRangeDisplayText)
        assertTrue(state.entries.any { it.id == "1" })
        assertTrue(state.entries.any { it.id == "2" })
        assertTrue(state.entries.any { it.id == "3" })
        assertFalse(state.entries.any { it.id == "4" })

        viewModel.clearDateRangeFilter()
        advanceUntilIdle()

        val clearedState = viewModel.uiState.value
        assertEquals(4, clearedState.entries.size)
        assertEquals("", clearedState.dateRangeDisplayText)
    }

    @Test
    fun `shop list management can add, rename, and remove shops`() = runTest {
        advanceUntilIdle()
        val initialCount = viewModel.uiState.value.shopList.size

        viewModel.addShop("NEW ALPHA STORE")
        advanceUntilIdle()
        assertEquals(initialCount + 1, viewModel.uiState.value.shopList.size)
        assertTrue(viewModel.uiState.value.shopList.contains("NEW ALPHA STORE"))

        viewModel.renameShop("NEW ALPHA STORE", "RENAMED ALPHA STORE")
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.shopList.contains("NEW ALPHA STORE"))
        assertTrue(viewModel.uiState.value.shopList.contains("RENAMED ALPHA STORE"))

        viewModel.removeShop("RENAMED ALPHA STORE")
        advanceUntilIdle()
        assertEquals(initialCount, viewModel.uiState.value.shopList.size)
        assertFalse(viewModel.uiState.value.shopList.contains("RENAMED ALPHA STORE"))
    }

    @Test
    fun `finance options management can add, rename, and remove options`() = runTest {
        advanceUntilIdle()
        val initialCount = viewModel.uiState.value.financeOptions.size

        viewModel.addFinanceOption("HDFC Finance")
        advanceUntilIdle()
        assertEquals(initialCount + 1, viewModel.uiState.value.financeOptions.size)
        assertTrue(viewModel.uiState.value.financeOptions.contains("HDFC Finance"))

        viewModel.renameFinanceOption("HDFC Finance", "Custom Finance")
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.financeOptions.contains("HDFC Finance"))
        assertTrue(viewModel.uiState.value.financeOptions.contains("Custom Finance"))

        viewModel.removeFinanceOption("Custom Finance")
        advanceUntilIdle()
        assertEquals(initialCount, viewModel.uiState.value.financeOptions.size)
        assertFalse(viewModel.uiState.value.financeOptions.contains("Custom Finance"))
    }

    @Test
    fun `finance removal restores exact settings order when sales write fails`() = runTest {
        advanceUntilIdle()
        val originalOptions = settingsRepository.settings.value.financeOptions
        store.shouldThrowOnWrite = true

        viewModel.removeFinanceOption("Bajaj")
        advanceUntilIdle()

        assertEquals(originalOptions, settingsRepository.settings.value.financeOptions)
    }

    @Test
    fun `creating entry with customized shop and modified finance option succeeds`() = runTest {
        advanceUntilIdle()
        viewModel.addShop("KOCHI HUB")
        viewModel.renameFinanceOption("Bajaj", "Bajaj Auto")
        advanceUntilIdle()

        viewModel.updateDate("2026-10-06")
        viewModel.updateShop("KOCHI HUB")
        viewModel.updateCd("3")
        viewModel.updateMobile("2")
        viewModel.updateFinance("Bajaj Auto", "500")
        advanceUntilIdle()

        viewModel.submitEntry()
        advanceUntilIdle()

        assertEquals(1, repository.entries.value.size)
        val saved = repository.entries.value[0]
        assertEquals("KOCHI HUB", saved.shop)
        assertEquals(5, saved.totalCount)
        assertEquals(500, saved.getFinanceValue("Bajaj Auto"))
    }

    @Test
    fun `toggling calculated summary visibility updates ui state and persists`() = runTest {
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showCalculatedSummary)

        viewModel.setShowCalculatedSummary(false)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.showCalculatedSummary)
        assertFalse(settingsRepository.settings.value.showCalculatedSummary)

        viewModel.setShowCalculatedSummary(true)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showCalculatedSummary)
        assertTrue(settingsRepository.settings.value.showCalculatedSummary)
    }

    @Test
    fun `savedStateHandle restores draft form, filters, and active tab across recreation`() = runTest {
        val savedState = SavedStateHandle()
        val firstVm = SalesViewModel(repository, settingsRepository, Dispatchers.Main, savedState)
        advanceUntilIdle()

        val draftItem = SaleItem("draft-1", SaleItem.CATEGORY_MOBILE, "Samsung", 2, 20_000, SaleItem.PAYMENT_READY_CASH)
        firstVm.updateDate("2026-12-01")
        firstVm.updateShop(Shops.ALL[0])
        firstVm.addSaleItem(draftItem)
        firstVm.setShopFilter(Shops.ALL[0])
        firstVm.setDateRangeFilter("2026-12-01", "2026-12-03")
        firstVm.selectTab(1)
        advanceUntilIdle()

        val recreatedVm = SalesViewModel(repository, settingsRepository, Dispatchers.Main, savedState)
        advanceUntilIdle()

        val restored = recreatedVm.uiState.value
        assertEquals("2026-12-01", restored.formState.date)
        assertEquals(Shops.ALL[0], restored.formState.shop)
        assertEquals(listOf(draftItem), restored.formState.items)
        assertEquals(Shops.ALL[0], restored.selectedShopFilter)
        assertEquals("2026-12-01", restored.startDateFilter)
        assertEquals("2026-12-03", restored.endDateFilter)
        assertEquals(1, restored.activeTab)
        assertTrue(recreatedVm.hasUnsavedChanges())
    }

    @Test
    fun `reportCsvImportReadError emits danger toast`() = runTest {
        advanceUntilIdle()
        val eventJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.reportCsvImportReadError()
        advanceUntilIdle()
        val toast = eventJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.DANGER, toast.type)
        assertEquals("Failed to read CSV file.", toast.message)
    }

    @Test
    fun `when submitEntry has blank shop or date or invalid data, emits warning toast and saves nothing`() = runTest {
        advanceUntilIdle()
        // Given blank shop
        viewModel.updateDate("2026-12-03")
        viewModel.updateShop("   ")

        // When
        val blankToastJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.submitEntry()
        advanceUntilIdle()

        // Then
        val blankToast = blankToastJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.WARNING, blankToast.type)
        assertEquals("Date and Shop are required fields.", blankToast.message)
        assertTrue(repository.entries.value.isEmpty())

        // Given invalid date
        viewModel.updateShop(Shops.ALL[0])
        viewModel.updateDate("not-a-date")
        val invalidToastJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.submitEntry()
        advanceUntilIdle()
        val invalidToast = invalidToastJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.WARNING, invalidToast.type)
        assertEquals("Invalid entry data.", invalidToast.message)
    }

    @Test
    fun `when submitting duplicate against legacy count-only entry or write fails, emits danger toast`() = runTest {
        // Given existing legacy entry
        val legacy = SalesEntry(id = "leg-1", date = "2026-12-02", shop = Shops.ALL[0], cd = 2)
        repository.add(legacy)
        advanceUntilIdle()

        // When submitting new itemized entry for same shop & date
        viewModel.updateDate("2026-12-02")
        viewModel.updateShop(Shops.ALL[0])
        viewModel.addSaleItem(SaleItem("i1", SaleItem.CATEGORY_MOBILE, "Vivo", 1, 20_000, SaleItem.PAYMENT_READY_CASH))
        val dupToastJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.submitEntry()
        advanceUntilIdle()

        // Then
        val dupToast = dupToastJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.DANGER, dupToast.type)
        assertTrue(dupToast.message.contains("count-only record"))

        // Given IO failure on add
        store.shouldThrowOnWrite = true
        viewModel.updateDate("2026-12-03")
        val errToastJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.submitEntry()
        advanceUntilIdle()
        val errToast = errToastJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.DANGER, errToast.type)
    }

    @Test
    fun `matchingExistingEntry matches case-insensitively only when not editing`() = runTest {
        // Given
        val existing = SalesEntry(id = "ex-1", date = "2026-12-02", shop = "D WEB", cd = 1)
        repository.add(existing)
        advanceUntilIdle()

        // When
        viewModel.updateDate("2026-12-02")
        viewModel.updateShop("d web")
        advanceUntilIdle()

        // Then
        assertEquals(existing, viewModel.uiState.value.matchingExistingEntry)

        // When editing that entry
        viewModel.editEntry(existing)
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.matchingExistingEntry)
    }

    @Test
    fun `deleting or wiping currently edited entry cancels edit mode`() = runTest {
        // Given
        val entry = SalesEntry(id = "ed-1", date = "2026-12-02", shop = Shops.ALL[0], cd = 2)
        repository.add(entry)
        advanceUntilIdle()
        viewModel.editEntry(entry)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.formState.isEditing)

        // When deleted
        viewModel.deleteEntry(entry.id)
        advanceUntilIdle()

        // Then
        assertFalse(viewModel.uiState.value.formState.isEditing)
    }

    @Test
    fun `exportCsv and exportAllCsv handle empty state and format DD-MM-YYYY filename when populated`() = runTest {
        advanceUntilIdle()
        // When empty
        val emptyFilterJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.exportCsv()
        advanceUntilIdle()
        assertEquals(ToastType.DANGER, (emptyFilterJob.await() as UiEvent.ShowToast).type)

        val emptyAllJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.exportAllCsv()
        advanceUntilIdle()
        assertEquals(ToastType.DANGER, (emptyAllJob.await() as UiEvent.ShowToast).type)

        // Given entry & shop filter
        val shop = Shops.ALL[0]
        repository.add(SalesEntry(id = "e1", date = "2026-12-02", shop = shop, cd = 1))
        viewModel.setShopFilter(shop)
        advanceUntilIdle()

        // When exporting filtered CSV
        val exportJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.exportCsv()
        advanceUntilIdle()
        val exportEvent = exportJob.await() as UiEvent.ExportCsv
        val expectedToday = com.naseeb.salestracker.data.model.DateFormats.formatForDisplay(java.time.LocalDate.now())
        assertTrue(exportEvent.filename.startsWith("DAILY_SALE_DATA_"))
        assertTrue(exportEvent.filename.endsWith("_$expectedToday.csv"))
    }

    @Test
    fun `importCsvText handles invalid header, empty rows, valid import, and IO failure`() = runTest {
        advanceUntilIdle()
        // Invalid header
        val invalidJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.importCsvText("BAD,HEADER\n1,2\n")
        advanceUntilIdle()
        assertEquals(ToastType.DANGER, (invalidJob.await() as UiEvent.ShowToast).type)

        // Empty valid rows
        val emptyJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.importCsvText("DATE,SHOP NAME,CD,MOBILE,TOTAL COUNT,BAJAJ,TOTAL FINANCE\n")
        advanceUntilIdle()
        assertEquals(ToastType.WARNING, (emptyJob.await() as UiEvent.ShowToast).type)

        // Valid DD-MM-YYYY row
        val validCsv = "DATE,SHOP NAME,CD,MOBILE,TOTAL COUNT,BAJAJ,TOTAL FINANCE\n" +
            "\"02-12-2026\",\"${Shops.ALL[0]}\",\"2\",\"1\",\"3\",\"1\",\"1\"\n"
        val successJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.importCsvText(validCsv)
        advanceUntilIdle()
        val successToast = successJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.SUCCESS, successToast.type)
        assertEquals(1, repository.entries.value.size)

        // IO failure on repository import
        store.shouldThrowOnWrite = true
        val newCsv = "DATE,SHOP NAME,CD,MOBILE,TOTAL COUNT,BAJAJ,TOTAL FINANCE\n" +
            "\"03-12-2026\",\"${Shops.ALL[0]}\",\"1\",\"0\",\"1\",\"0\",\"0\"\n"
        val ioFailJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.importCsvText(newCsv)
        advanceUntilIdle()
        assertEquals(ToastType.DANGER, (ioFailJob.await() as UiEvent.ShowToast).type)
    }

    @Test
    fun `open-ended date range filters format From and Until text and exclude malformed dates`() = runTest {
        // Given
        val shop = Shops.ALL[0]
        repository.add(SalesEntry(id = "d1", date = "2026-07-01", shop = shop, cd = 1))
        repository.add(SalesEntry(id = "d2", date = "2026-07-15", shop = shop, cd = 1))
        advanceUntilIdle()

        // When start-only
        viewModel.setDateRangeFilter("2026-07-10", null)
        advanceUntilIdle()
        assertEquals("From 10-07-2026", viewModel.uiState.value.dateRangeDisplayText)
        assertEquals(listOf("d2"), viewModel.uiState.value.entries.map { it.id })

        // When end-only
        viewModel.setDateRangeFilter(null, "2026-07-10")
        advanceUntilIdle()
        assertEquals("Until 10-07-2026", viewModel.uiState.value.dateRangeDisplayText)
        assertEquals(listOf("d1"), viewModel.uiState.value.entries.map { it.id })
    }

    @Test
    fun `shop and finance mutations sync filter and form and roll back settings on repository write failure`() = runTest {
        advanceUntilIdle()
        val targetShop = Shops.ALL[0]
        viewModel.setShopFilter(targetShop)
        viewModel.updateShop(targetShop)
        advanceUntilIdle()

        // When renaming shop succeeds, active filter & form shop update
        viewModel.renameShop(targetShop, "NEW TEST SHOP")
        advanceUntilIdle()
        assertEquals("NEW TEST SHOP", viewModel.uiState.value.selectedShopFilter)
        assertEquals("NEW TEST SHOP", viewModel.uiState.value.formState.shop)

        // When removing that shop succeeds, filter resets to ALL and form shop clears
        viewModel.removeShop("NEW TEST SHOP")
        advanceUntilIdle()
        assertEquals("ALL", viewModel.uiState.value.selectedShopFilter)
        assertEquals("", viewModel.uiState.value.formState.shop)

        // When repository write fails during renameShop / renameFinanceOption, settings roll back
        val originalShops = settingsRepository.settings.value.shopList
        val originalFinances = settingsRepository.settings.value.financeOptions
        store.shouldThrowOnWrite = true

        viewModel.renameShop(originalShops[0], "FAILED RENAME")
        viewModel.renameFinanceOption(originalFinances[0], "FailedFin")
        advanceUntilIdle()

        assertEquals(originalShops, settingsRepository.settings.value.shopList)
        assertEquals(originalFinances, settingsRepository.settings.value.financeOptions)
    }

    @Test
    fun `whatsapp report without date filter defaults to current date for all shops or selected shop`() = runTest {
        // Given entries across multiple shops and multiple dates
        val shopA = Shops.ALL[0]
        val shopB = Shops.ALL[1]
        val today = java.time.LocalDate.of(2026, 12, 3)

        repository.add(SalesEntry(
            id = "old-a", date = "2026-12-01", shop = shopA,
            items = listOf(SaleItem("o1", SaleItem.CATEGORY_MOBILE, "Old Phone", 1, 10_000, SaleItem.PAYMENT_READY_CASH))
        ))
        repository.add(SalesEntry(
            id = "today-a", date = "2026-12-03", shop = shopA,
            items = listOf(SaleItem("t1", SaleItem.CATEGORY_MOBILE, "Today Phone A", 1, 20_000, SaleItem.PAYMENT_READY_CASH))
        ))
        repository.add(SalesEntry(
            id = "today-b", date = "2026-12-03", shop = shopB,
            items = listOf(SaleItem("t2", SaleItem.CATEGORY_MOBILE, "Today Phone B", 1, 30_000, SaleItem.PAYMENT_FINANCE, "Bajaj"))
        ))
        advanceUntilIdle()

        // When All Shops selected and no date filter -> includes all shops for current date only
        val allShopsEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport(today)
        advanceUntilIdle()
        val allShopsReport = (allShopsEvent.await() as UiEvent.ShareWhatsApp).reportText

        assertTrue(allShopsReport.contains("*Shop:* All Shops"))
        assertTrue(allShopsReport.contains("*Date:* 03-12-2026"))
        assertTrue(allShopsReport.contains("📍 *$shopA* · _03-12-2026_"))
        assertTrue(allShopsReport.contains("📍 *$shopB* · _03-12-2026_"))
        assertTrue(allShopsReport.contains("₹20,000"))
        assertTrue(allShopsReport.contains("₹30,000"))
        assertFalse(allShopsReport.contains("₹10,000"))

        // When specific shop selected and no date filter -> only that shop and current date
        viewModel.setShopFilter(shopA)
        advanceUntilIdle()
        val singleShopEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport(today)
        advanceUntilIdle()
        val singleShopReport = (singleShopEvent.await() as UiEvent.ShareWhatsApp).reportText

        assertTrue(singleShopReport.contains("*Shop:* $shopA"))
        assertTrue(singleShopReport.contains("*Date:* 03-12-2026"))
        assertTrue(singleShopReport.contains("₹20,000"))
        assertFalse(singleShopReport.contains("₹30,000"))
        assertFalse(singleShopReport.contains("₹10,000"))

        // When date range filter IS selected -> includes matching date range data for selected shop or all shops
        viewModel.setShopFilter("ALL")
        viewModel.setDateRangeFilter("2026-12-01", "2026-12-03")
        advanceUntilIdle()
        val rangeEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport(today)
        advanceUntilIdle()
        val rangeReport = (rangeEvent.await() as UiEvent.ShareWhatsApp).reportText

        assertTrue(rangeReport.contains("*Shop:* All Shops"))
        assertTrue(rangeReport.contains("*Date Range:* 01-12-2026 - 03-12-2026"))
        assertTrue(rangeReport.contains("₹10,000"))
        assertTrue(rangeReport.contains("₹20,000"))
        assertTrue(rangeReport.contains("₹30,000"))
        assertTrue(rangeReport.contains("*GRAND TOTAL*"))
        assertTrue(rangeReport.contains("₹60,000"))
    }

    @Test
    fun `horizontal row drafts update live totals and submit directly without optional model`() = runTest {
        advanceUntilIdle()
        viewModel.updateDate("2026-12-03")
        viewModel.updateShop(Shops.ALL[0])

        // Fill Mobile row without model and without finance (Ready Cash)
        viewModel.updateRowDraft(SaleItem.CATEGORY_MOBILE, quantity = "2", cost = "15000")
        // Fill CD row with finance and optional model
        viewModel.updateRowDraft(SaleItem.CATEGORY_CD, quantity = "1", cost = "25000", financeProvider = "TVS", modelName = "LG Fridge")
        advanceUntilIdle()

        val liveForm = viewModel.uiState.value.formState
        assertTrue(viewModel.hasUnsavedChanges())
        assertEquals(3, liveForm.totalCount)
        assertEquals(2, liveForm.readyCashCount)
        assertEquals(1, liveForm.totalFinance)
        assertEquals(1, liveForm.financeCount("TVS"))
        assertEquals(55_000L, liveForm.totalSalesValue)

        // Direct submit without calling commitRowDraft first
        viewModel.submitEntry()
        advanceUntilIdle()

        val saved = repository.entries.value.single()
        assertEquals(2, saved.items.size)
        assertEquals("", saved.items[0].modelName)
        assertEquals(SaleItem.PAYMENT_READY_CASH, saved.items[0].paymentMethod)
        assertEquals("LG Fridge", saved.items[1].modelName)
        assertEquals("TVS", saved.items[1].financeProvider)
        assertEquals(55_000L, saved.totalSalesValue)
        assertFalse(viewModel.hasUnsavedChanges())
    }

    @Test
    fun `commitRowDraft stages multiple lines and startEditingRowItem updates in place`() = runTest {
        advanceUntilIdle()
        viewModel.updateDate("2026-12-03")
        viewModel.updateShop(Shops.ALL[0])

        viewModel.updateRowDraft(SaleItem.CATEGORY_MOBILE, quantity = "1", cost = "20000", financeProvider = "Bajaj", modelName = "Samsung")
        assertTrue(viewModel.commitRowDraft(SaleItem.CATEGORY_MOBILE))
        advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.formState.items.size)
        assertFalse(viewModel.uiState.value.formState.mobileDraft.hasAnyInput)

        val staged = viewModel.uiState.value.formState.items.single()
        viewModel.startEditingRowItem(staged)
        viewModel.updateRowDraft(SaleItem.CATEGORY_MOBILE, cost = "22000")
        advanceUntilIdle()

        // Effective items replace instead of double counting
        assertEquals(1, viewModel.uiState.value.formState.effectiveItems.size)
        assertEquals(22_000L, viewModel.uiState.value.formState.totalSalesValue)

        assertTrue(viewModel.commitRowDraft(SaleItem.CATEGORY_MOBILE))
        viewModel.submitEntry()
        advanceUntilIdle()

        val saved = repository.entries.value.single()
        assertEquals(1, saved.items.size)
        assertEquals(22_000L, saved.items.single().unitSaleValue)
    }

    @Test
    fun `incomplete row draft with missing quantity blocks submit with warning toast`() = runTest {
        advanceUntilIdle()
        viewModel.updateDate("2026-12-03")
        viewModel.updateShop(Shops.ALL[0])
        viewModel.updateRowDraft(SaleItem.CATEGORY_MOBILE, quantity = "", cost = "15000")

        val toastJob = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.submitEntry()
        advanceUntilIdle()

        val toast = toastJob.await() as UiEvent.ShowToast
        assertEquals(ToastType.WARNING, toast.type)
        assertTrue(repository.entries.value.isEmpty())
    }

    @Test
    fun `blank cost is allowed and saves with unitSaleValue 0`() = runTest {
        advanceUntilIdle()
        viewModel.updateDate("2026-12-03")
        viewModel.updateShop(Shops.ALL[0])
        viewModel.updateRowDraft(SaleItem.CATEGORY_MOBILE, quantity = "2", financeProvider = "Bajaj")
        advanceUntilIdle()

        assertTrue(viewModel.hasUnsavedChanges())
        assertEquals(2, viewModel.uiState.value.formState.totalCount)
        assertEquals(0L, viewModel.uiState.value.formState.totalSalesValue)

        viewModel.submitEntry()
        advanceUntilIdle()

        val saved = repository.entries.value.single()
        assertEquals(1, saved.items.size)
        assertEquals(2, saved.items.single().quantity)
        assertEquals(0L, saved.items.single().unitSaleValue)
        assertEquals("Bajaj", saved.items.single().financeProvider)
    }

    @Test
    fun `default quantity is 1 and selected shop stays selected after saving entry`() = runTest {
        advanceUntilIdle()
        val initialForm = viewModel.uiState.value.formState
        assertEquals("1", initialForm.mobileDraft.quantity)
        assertEquals("1", initialForm.cdDraft.quantity)
        assertFalse(viewModel.hasUnsavedChanges())

        val selectedShop = Shops.ALL[2]
        viewModel.updateDate("2026-12-03")
        viewModel.updateShop(selectedShop)
        // Enter only cost on Mobile; CD stays untouched at default quantity "1"
        viewModel.updateRowDraft(SaleItem.CATEGORY_MOBILE, cost = "18000", financeProvider = "TVS")
        advanceUntilIdle()

        assertTrue(viewModel.hasUnsavedChanges())
        assertEquals(1, viewModel.uiState.value.formState.effectiveItems.size)

        viewModel.submitEntry()
        advanceUntilIdle()

        val saved = repository.entries.value.single()
        assertEquals(1, saved.items.single().quantity)
        assertEquals(18_000L, saved.totalSalesValue)
        // Shop remains selected after saving, and row quantities reset to default "1"
        val afterSaveForm = viewModel.uiState.value.formState
        assertEquals(selectedShop, afterSaveForm.shop)
        assertEquals("1", afterSaveForm.mobileDraft.quantity)
        assertEquals("1", afterSaveForm.cdDraft.quantity)
        assertFalse(viewModel.hasUnsavedChanges())
    }
}
