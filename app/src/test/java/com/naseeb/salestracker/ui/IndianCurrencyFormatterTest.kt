package com.naseeb.salestracker.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class IndianCurrencyFormatterTest {

    @Test
    fun `when formatting zero and small numbers, returns plain digits`() {
        // Given & When / Then
        assertEquals("0", IndianCurrencyFormatter.format(0))
        assertEquals("0", IndianCurrencyFormatter.format(0L))
        assertEquals("999", IndianCurrencyFormatter.format(999))
    }

    @Test
    fun `when formatting thousands lakhs and crores, applies Indian grouping`() {
        // Given & When / Then
        assertEquals("1,000", IndianCurrencyFormatter.format(1_000))
        assertEquals("25,000", IndianCurrencyFormatter.format(25_000))
        assertEquals("1,00,000", IndianCurrencyFormatter.format(100_000L))
        assertEquals("12,34,56,789", IndianCurrencyFormatter.format(123_456_789L))
    }

    @Test
    fun `when formatting negative and large long values, formats accurately`() {
        // Given & When / Then
        assertEquals("-1,50,000", IndianCurrencyFormatter.format(-150_000L))
        assertEquals("99,99,99,999", IndianCurrencyFormatter.format(999_999_999L))
    }
}
