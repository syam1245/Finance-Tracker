package com.naseeb.salestracker.data

import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.data.model.SalesEntryValidator
import com.naseeb.salestracker.data.model.SalesEntryValidator.Code.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SalesEntryValidatorTest {

    @Test
    fun `when entry has blank shop or unknown shop, returns UNKNOWN_SHOP`() {
        // Given
        val blankShop = SalesEntry(date = "2026-10-06", shop = "   ")
        val unknownShop = SalesEntry(date = "2026-10-06", shop = "UNKNOWN STORE")

        // When
        val blankErrors = SalesEntryValidator.validate(blankShop)
        val unknownErrors = SalesEntryValidator.validate(unknownShop)

        // Then
        assertEquals(listOf(SalesEntryValidator.ValidationError("shop", UNKNOWN_SHOP)), blankErrors)
        assertEquals(listOf(SalesEntryValidator.ValidationError("shop", UNKNOWN_SHOP)), unknownErrors)
    }

    @Test
    fun `when shop matches case-insensitively or knownShops is empty, non-blank shop passes`() {
        // Given
        val caseInsensitive = SalesEntry(date = "2026-10-06", shop = "d web")
        val customShopWithOpenList = SalesEntry(date = "2026-10-06", shop = "ANY SHOP")

        // When & Then
        assertTrue(SalesEntryValidator.validate(caseInsensitive).isEmpty())
        assertTrue(SalesEntryValidator.validate(customShopWithOpenList, knownShops = emptyList()).isEmpty())
    }

    @Test
    fun `when counts are at boundary 999999 vs 1000000 or negative, validates accurately`() {
        // Given
        val maxBoundary = SalesEntry(
            date = "2026-10-06",
            shop = "D WEB",
            cd = 999_999,
            mobile = 999_999,
            financeValues = mapOf("Bajaj" to 999_999)
        )
        val negativeFinance = SalesEntry(
            date = "2026-10-06",
            shop = "D WEB",
            financeValues = mapOf("Bajaj" to -1)
        )
        val overLimitFinance = SalesEntry(
            date = "2026-10-06",
            shop = "D WEB",
            financeValues = mapOf("Bajaj" to 1_000_000)
        )

        // When & Then
        assertTrue(SalesEntryValidator.validate(maxBoundary).isEmpty())
        assertEquals(
            listOf(SalesEntryValidator.ValidationError("Bajaj", NEGATIVE_COUNT)),
            SalesEntryValidator.validate(negativeFinance)
        )
        assertEquals(
            listOf(SalesEntryValidator.ValidationError("Bajaj", COUNT_TOO_LARGE)),
            SalesEntryValidator.validate(overLimitFinance)
        )
    }

    @Test
    fun `when sale items have boundary values or inconsistent payment fields, validates each item`() {
        // Given
        val validZeroPriceMaxQty = SalesEntry(
            date = "2026-10-06",
            shop = "D WEB",
            items = listOf(
                SaleItem("i1", SaleItem.CATEGORY_CD, "Speaker", 999_999, 0L, SaleItem.PAYMENT_READY_CASH),
                SaleItem("i2", SaleItem.CATEGORY_MOBILE, "Flagship", 1, 999_999_999L, SaleItem.PAYMENT_FINANCE, "Bajaj")
            )
        )
        val invalidItems = SalesEntry(
            date = "2026-10-06",
            shop = "D WEB",
            items = listOf(
                SaleItem("b1", SaleItem.CATEGORY_MOBILE, "Phone", 1_000_000, 1_000_000_000L, SaleItem.PAYMENT_READY_CASH, "Bajaj"),
                SaleItem("b2", SaleItem.CATEGORY_CD, "TV", 1, 10_000L, "UPI")
            )
        )

        // When
        val validErrors = SalesEntryValidator.validate(validZeroPriceMaxQty)
        val errors = SalesEntryValidator.validate(invalidItems)

        // Then
        assertTrue(validErrors.isEmpty())
        assertTrue(errors.contains(SalesEntryValidator.ValidationError("items[0].quantity", COUNT_TOO_LARGE)))
        assertTrue(errors.contains(SalesEntryValidator.ValidationError("items[0].unitSaleValue", INVALID_UNIT_SALE_VALUE)))
        assertTrue(errors.contains(SalesEntryValidator.ValidationError("items[0].financeProvider", INVALID_PAYMENT_METHOD)))
        assertTrue(errors.contains(SalesEntryValidator.ValidationError("items[1].paymentMethod", INVALID_PAYMENT_METHOD)))
    }

    @Test
    fun `when resolving finance values and line totals on SalesEntry, handles case and precedence`() {
        // Given
        val legacyWithOverride = SalesEntry(
            date = "2026-10-06",
            shop = "D WEB",
            financeValues = mapOf("Bajaj" to 5),
            bajaj = 2,
            idfc = 3
        )
        val highValueItem = SaleItem(
            id = "hv",
            category = SaleItem.CATEGORY_MOBILE,
            modelName = "Pro Max",
            quantity = 30_000,
            unitSaleValue = 100_000L,
            paymentMethod = SaleItem.PAYMENT_READY_CASH
        )

        // When & Then
        assertEquals(5, legacyWithOverride.getFinanceValue("bajaj"))
        assertEquals(3, legacyWithOverride.getFinanceValue("IDFC"))
        assertEquals(0, legacyWithOverride.getFinanceValue("NonExistent"))
        assertEquals(0, legacyWithOverride.getCategoryCount("Other"))
        assertEquals(3_000_000_000L, highValueItem.lineTotal)
    }
}
