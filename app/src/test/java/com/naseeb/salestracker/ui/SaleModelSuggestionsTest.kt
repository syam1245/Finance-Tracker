package com.naseeb.salestracker.ui

import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SaleModelSuggestionsTest {

    @Test
    fun `CD category includes popular Indian and Kerala appliances plus CD history only`() {
        // Given
        val entry = SalesEntry(
            date = "2026-12-03",
            shop = "MANGALYA MOBILES",
            items = listOf(
                SaleItem("1", SaleItem.CATEGORY_CD, "Haier Washing Machine", 1, 25_000, SaleItem.PAYMENT_READY_CASH),
                SaleItem("2", SaleItem.CATEGORY_MOBILE, "iPhone 16", 1, 80_000, SaleItem.PAYMENT_FINANCE, "Bajaj")
            )
        )

        // When
        val cdSuggestions = SaleModelSuggestions.forCategory(SaleItem.CATEGORY_CD, listOf(entry))

        // Then
        assertTrue(cdSuggestions.contains("Washing Machine"))
        assertTrue(cdSuggestions.contains("Fridge"))
        assertTrue(cdSuggestions.contains("Smart TV"))
        assertTrue(cdSuggestions.contains("Mixie"))
        assertTrue(cdSuggestions.contains("V-Guard"))
        assertTrue(cdSuggestions.contains("Impex"))
        assertTrue(cdSuggestions.contains("Preethi"))
        assertTrue(cdSuggestions.contains("Haier Washing Machine"))
        assertFalse(cdSuggestions.contains("iPhone 16"))
    }

    @Test
    fun `Mobile category includes mobile defaults and deduplicates history case-insensitively`() {
        // Given
        val entry = SalesEntry(
            date = "2026-12-03",
            shop = "NAYANAM MOBILES",
            items = listOf(
                SaleItem("1", SaleItem.CATEGORY_MOBILE, "  samsung  ", 1, 20_000, SaleItem.PAYMENT_READY_CASH),
                SaleItem("2", SaleItem.CATEGORY_MOBILE, "OnePlus 13R", 1, 42_000, SaleItem.PAYMENT_READY_CASH),
                SaleItem("3", SaleItem.CATEGORY_CD, "Preethi Mixie", 1, 4_500, SaleItem.PAYMENT_READY_CASH)
            )
        )

        // When
        val mobileSuggestions = SaleModelSuggestions.forCategory(SaleItem.CATEGORY_MOBILE, listOf(entry))

        // Then
        assertTrue(mobileSuggestions.contains("Samsung"))
        assertEqualsOneCaseInsensitiveMatch(mobileSuggestions, "samsung")
        assertTrue(mobileSuggestions.contains("OnePlus 13R"))
        assertFalse(mobileSuggestions.contains("Preethi Mixie"))
        assertFalse(mobileSuggestions.contains("Washing Machine"))
    }

    @Test
    fun `unknown category returns empty suggestions`() {
        assertTrue(SaleModelSuggestions.forCategory("Unknown", emptyList()).isEmpty())
    }

    private fun assertEqualsOneCaseInsensitiveMatch(items: List<String>, target: String) {
        val count = items.count { it.equals(target, ignoreCase = true) }
        assertTrue("Expected single case-insensitive match for $target but found $count", count == 1)
    }
}
