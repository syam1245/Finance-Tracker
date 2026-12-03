package com.naseeb.salestracker.data

import com.naseeb.salestracker.data.csv.WhatsAppReportFormatter
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppReportFormatterTest {
    @Test
    fun `itemized report formats quantities prices and finance cleanly`() {
        val entry = SalesEntry(
            date = "2026-12-02",
            shop = "ADMIN INFO SOLUTIONS",
            items = listOf(
                SaleItem("1", SaleItem.CATEGORY_MOBILE, "Samsung phone", 1, 30_000, SaleItem.PAYMENT_READY_CASH),
                SaleItem("2", SaleItem.CATEGORY_MOBILE, "Vivo phone", 2, 125_000, SaleItem.PAYMENT_FINANCE, "Bajaj")
            )
        )

        val report = WhatsAppReportFormatter.format(listOf(entry), entry.shop, "02-12-2026", listOf("Bajaj"))

        assertTrue(report.contains("*SALES REPORT*"))
        assertTrue(report.contains("*Shop:* ADMIN INFO SOLUTIONS"))
        assertTrue(report.contains("*Date:* 02-12-2026"))
        assertTrue(report.contains("📍 *ADMIN INFO SOLUTIONS* · _02-12-2026_"))
        assertTrue(report.contains("1. *Samsung phone* (Mobile × 1)"))
        assertTrue(report.contains("₹30,000 · Ready Cash"))
        assertTrue(report.contains("2. *Vivo phone* (Mobile × 2)"))
        assertTrue(report.contains("₹2,50,000 (₹1,25,000 ea) · Bajaj"))
        assertTrue(report.contains("*Subtotal:* 3 units (Mobile: 3) · *₹2,80,000*"))
        assertTrue(report.contains("*Payments:* Ready Cash: 1 · Bajaj: 2"))
    }

    @Test
    fun `legacy record clearly identifies missing item details and value`() {
        val entry = SalesEntry(date = "2026-12-02", shop = "D WEB", cd = 2, mobile = 1, financeValues = mapOf("TVS" to 1))

        val report = WhatsAppReportFormatter.format(listOf(entry), "ALL", "", listOf("TVS"))

        assertTrue(report.contains("_Legacy count-only record (item details not recorded)_"))
        assertTrue(report.contains("*Subtotal:* 3 units (CD: 2, Mobile: 1) · —"))
        assertTrue(report.contains("*Payments:* TVS: 1"))
    }

    @Test
    fun `multiple entries include grand totals with provider breakdown and label partial value`() {
        val itemized = SalesEntry(
            date = "2026-12-02", shop = "D WEB",
            items = listOf(SaleItem("1", SaleItem.CATEGORY_CD, "TV", 1, 142_000, SaleItem.PAYMENT_FINANCE, "TVS"))
        )
        val legacy = SalesEntry(id = "2", date = "2026-12-02", shop = "AEON DIGITAL", cd = 2, mobile = 1)

        val report = WhatsAppReportFormatter.format(listOf(itemized, legacy), "ALL", "", listOf("TVS"))

        assertTrue(report.contains("*GRAND TOTAL*"))
        assertTrue(report.contains("*Units:* 4 units (CD: 3, Mobile: 1)"))
        assertTrue(report.contains("*Sales Value:* *₹1,42,000* _(itemized records)_"))
        assertTrue(report.contains("*Payments:* Ready Cash: 0 · Finance: 1 (TVS: 1)"))
    }

    @Test
    fun `when formatting with specific shop, date range, and control characters, sanitizes and sorts chronologically`() {
        // Given
        val later = SalesEntry(
            id = "2",
            date = "2026-12-05",
            shop = "D WEB\nInjected",
            items = listOf(SaleItem("a", SaleItem.CATEGORY_MOBILE, "Pixel\r\n9", 1, 60_000, SaleItem.PAYMENT_FINANCE, "Bajaj\u0007"))
        )
        val earlier = SalesEntry(
            id = "1",
            date = "2026-12-01",
            shop = "AEON DIGITAL",
            cd = 1,
            mobile = 2
        )

        // When
        val report = WhatsAppReportFormatter.format(
            entries = listOf(later, earlier),
            shopFilter = "D WEB",
            dateRangeText = "01-12-2026 - 05-12-2026\nExtra",
            financeOptions = listOf("Bajaj")
        )

        // Then
        assertTrue(report.contains("*Shop:* D WEB"))
        assertTrue(report.contains("*Date Range:* 01-12-2026 - 05-12-2026 Extra"))
        assertTrue(report.contains("📍 *AEON DIGITAL* · _01-12-2026_"))
        assertTrue(report.contains("📍 *D WEB Injected* · _05-12-2026_"))
        assertTrue(report.contains("1. *Pixel 9* (Mobile × 1)"))
        assertTrue(report.contains("₹60,000 · Bajaj"))
        assertTrue(report.indexOf("_01-12-2026_") < report.indexOf("_05-12-2026_"))
    }

    @Test
    fun `when multiple legacy entries have no itemized sales, grand total shows dash for sales value`() {
        // Given
        val e1 = SalesEntry(id = "1", date = "2026-12-01", shop = "D WEB", cd = 1)
        val e2 = SalesEntry(id = "2", date = "2026-12-02", shop = "AEON DIGITAL", mobile = 2)

        // When
        val report = WhatsAppReportFormatter.format(listOf(e1, e2), "", "", emptyList())

        // Then
        assertTrue(report.contains("*Shop:* All Shops"))
        assertTrue(report.contains("*Date:* All dates"))
        assertTrue(report.contains("*Units:* 3 units (CD: 1, Mobile: 2)"))
        assertTrue(report.contains("*Sales Value:* —"))
    }
}
