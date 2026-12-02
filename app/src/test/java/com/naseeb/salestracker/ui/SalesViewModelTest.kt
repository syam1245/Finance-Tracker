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
        val emptyEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport()
        advanceUntilIdle()
        val warning = emptyEvent.await() as UiEvent.ShowToast
        assertEquals("No data available to share.", warning.message)

        repository.add(SalesEntry(
            id = "share-1", date = "2026-12-02", shop = Shops.ALL[0],
            items = listOf(com.naseeb.salestracker.data.model.SaleItem(
                "sale-1", com.naseeb.salestracker.data.model.SaleItem.CATEGORY_MOBILE,
                "Samsung phone", 1, 30_000, com.naseeb.salestracker.data.model.SaleItem.PAYMENT_READY_CASH
            ))
        ))
        advanceUntilIdle()
        val shareEvent = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.first() }
        viewModel.shareWhatsAppReport()
        advanceUntilIdle()
        val shared = shareEvent.await() as UiEvent.ShareWhatsApp
        assertTrue(shared.reportText.contains("Samsung phone"))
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
        assertEquals("01/07/2026 - 30/07/2026", state.dateRangeDisplayText)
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
}
