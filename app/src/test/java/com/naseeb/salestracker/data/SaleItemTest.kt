package com.naseeb.salestracker.data

import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.data.model.SalesEntryValidator
import com.naseeb.salestracker.data.model.SalesEntryValidator.Code.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SaleItemTest {
    @Test
    fun `itemized sales derive units value cash and finance counts`() {
        val entry = SalesEntry(
            date = "2026-12-02",
            shop = "ADMIN INFO SOLUTIONS",
            items = listOf(
                SaleItem("1", SaleItem.CATEGORY_MOBILE, "Samsung phone", 1, 30_000, SaleItem.PAYMENT_READY_CASH),
                SaleItem("2", SaleItem.CATEGORY_MOBILE, "Vivo phone", 2, 25_000, SaleItem.PAYMENT_FINANCE, "Bajaj"),
                SaleItem("3", SaleItem.CATEGORY_MOBILE, "iPhone", 1, 125_000, SaleItem.PAYMENT_FINANCE, "TVS")
            )
        )

        assertEquals(4, entry.totalCount)
        assertEquals(0, entry.getCategoryCount(SaleItem.CATEGORY_CD))
        assertEquals(4, entry.getCategoryCount(SaleItem.CATEGORY_MOBILE))
        assertEquals(0L, entry.getCategoryCost(SaleItem.CATEGORY_CD))
        assertEquals(205_000L, entry.getCategoryCost(SaleItem.CATEGORY_MOBILE))
        assertEquals(205_000L, entry.totalSalesValue)
        assertTrue(entry.hasKnownSalesValue)
        assertEquals(1, entry.readyCashCount)
        assertEquals(3, entry.totalFinance)
        assertEquals(2, entry.getFinanceValue("Bajaj"))
        assertEquals(1, entry.getFinanceValue("TVS"))
        assertTrue(SalesEntryValidator.validate(entry).isEmpty())
    }

    @Test
    fun `legacy records keep stored counts and have no fabricated sale value`() {
        val entry = SalesEntry(date = "2026-12-02", shop = "ADMIN INFO SOLUTIONS", cd = 2, mobile = 3, financeValues = mapOf("Bajaj" to 1))

        assertEquals(5, entry.totalCount)
        assertEquals(2, entry.getCategoryCount(SaleItem.CATEGORY_CD))
        assertEquals(3, entry.getCategoryCount(SaleItem.CATEGORY_MOBILE))
        assertEquals(1, entry.totalFinance)
        assertEquals(0L, entry.totalSalesValue)
    }

    @Test
    fun `sale item validation requires valid category quantity cost and consistent payment while model is optional`() {
        val optionalModel = SalesEntry(
            date = "2026-12-02",
            shop = "ADMIN INFO SOLUTIONS",
            items = listOf(SaleItem("1", SaleItem.CATEGORY_MOBILE, "", 2, 15_000, SaleItem.PAYMENT_READY_CASH))
        )
        assertTrue(SalesEntryValidator.validate(optionalModel).isEmpty())

        val entry = SalesEntry(
            date = "2026-12-02",
            shop = "ADMIN INFO SOLUTIONS",
            items = listOf(SaleItem("1", "Unknown", " ", 0, -1, SaleItem.PAYMENT_FINANCE))
        )

        val codes = SalesEntryValidator.validate(entry).map { it.code }
        assertTrue(codes.contains(INVALID_ITEM_CATEGORY))
        assertFalse(codes.contains(EMPTY_MODEL_NAME))
        assertTrue(codes.contains(INVALID_QUANTITY))
        assertTrue(codes.contains(INVALID_UNIT_SALE_VALUE))
        assertTrue(codes.contains(FINANCE_PROVIDER_REQUIRED))
    }

    @Test
    fun `item list serializes and reads as optional data`() {
        val entry = SalesEntry(
            date = "2026-12-02",
            shop = "ADMIN INFO SOLUTIONS",
            items = listOf(SaleItem("1", SaleItem.CATEGORY_CD, "Television", 1, 42_000, SaleItem.PAYMENT_READY_CASH))
        )
        val json = Json { ignoreUnknownKeys = true }

        val restored = json.decodeFromString<SalesEntry>(json.encodeToString(entry))
        assertEquals(entry, restored)
        assertEquals(42_000L, restored.totalSalesValue)
    }
}
