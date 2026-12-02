package com.naseeb.salestracker.data

import com.naseeb.salestracker.data.csv.WhatsAppReportFormatter
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppReportFormatterTest {
    @Test
    fun `itemized report formats quantities prices and finance`() {
        val entry = SalesEntry(
            date = "2026-12-02",
            shop = "ADMIN INFO SOLUTIONS",
            items = listOf(
                SaleItem("1", SaleItem.CATEGORY_MOBILE, "Samsung phone", 1, 30_000, SaleItem.PAYMENT_READY_CASH),
                SaleItem("2", SaleItem.CATEGORY_MOBILE, "Vivo phone", 2, 25_000, SaleItem.PAYMENT_FINANCE, "Bajaj")
            )
        )

        val report = WhatsAppReportFormatter.format(listOf(entry), entry.shop, "", listOf("Bajaj"))

        assertTrue(report.contains("*Sales Report*"))
        assertTrue(report.contains("1. Mobile - Samsung phone (1 No.s), Cost: ₹30,000 | Ready Cash"))
        assertTrue(report.contains("2. Mobile - Vivo phone (2 No.s), Cost: ₹50,000 (₹25,000 ea) | Bajaj"))
        assertTrue(report.contains("Units: 3 (CD: 0, Mobile: 3) | Total: ₹80,000"))
        assertTrue(report.contains("Payments: Ready Cash: 1 | Bajaj: 2"))
    }

    @Test
    fun `legacy record clearly identifies missing item details and value`() {
        val entry = SalesEntry(date = "2026-12-02", shop = "D WEB", cd = 2, mobile = 1, financeValues = mapOf("TVS" to 1))

        val report = WhatsAppReportFormatter.format(listOf(entry), "ALL", "", listOf("TVS"))

        assertTrue(report.contains("• Legacy count-only record (item details not recorded)"))
        assertTrue(report.contains("Units: 3 (CD: 2, Mobile: 1) | Total: —"))
        assertTrue(report.contains("Payments: TVS: 1"))
    }

    @Test
    fun `multiple entries include grand totals and label partial value`() {
        val itemized = SalesEntry(
            date = "2026-12-02", shop = "D WEB",
            items = listOf(SaleItem("1", SaleItem.CATEGORY_CD, "TV", 1, 42_000, SaleItem.PAYMENT_FINANCE, "TVS"))
        )
        val legacy = SalesEntry(id = "2", date = "2026-12-02", shop = "AEON DIGITAL", cd = 2, mobile = 1)

        val report = WhatsAppReportFormatter.format(listOf(itemized, legacy), "ALL", "", listOf("TVS"))

        assertTrue(report.contains("*Grand Total*"))
        assertTrue(report.contains("Units: 4 | Sales value (itemized records): ₹42,000"))
        assertTrue(report.contains("Payments: Ready Cash: 0 | Finance: 1"))
    }
}
