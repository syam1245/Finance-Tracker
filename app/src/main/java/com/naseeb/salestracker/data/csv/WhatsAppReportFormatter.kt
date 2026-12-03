package com.naseeb.salestracker.data.csv

import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.IndianNumberFormat
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry

object WhatsAppReportFormatter {

    private const val DIVIDER = "────────────────────"

    fun format(
        entries: List<SalesEntry>,
        shopFilter: String,
        dateRangeText: String,
        financeOptions: List<String>
    ): String {
        val sortedEntries = entries.sortedWith(compareBy<SalesEntry> { it.date }.thenBy { it.shop })
        val providers = (financeOptions + entries.flatMap { it.getResolvedFinances().keys })
            .distinctBy { it.lowercase() }

        val builder = StringBuilder()
        val shopLabel = if (shopFilter == "ALL" || shopFilter.isBlank()) "All Shops" else shopFilter
        val cleanedDateText = safe(dateRangeText.ifBlank { "All dates" })
        val dateHeaderLabel = if (
            cleanedDateText.contains(" - ") ||
            cleanedDateText.startsWith("From ") ||
            cleanedDateText.startsWith("Until ")
        ) "Date Range" else "Date"

        builder.appendLine("📊 *SALES REPORT*")
        builder.appendLine("🏪 *Shop:* ${safe(shopLabel)}")
        builder.appendLine("📅 *$dateHeaderLabel:* $cleanedDateText")

        for (entry in sortedEntries) {
            builder.appendLine(DIVIDER)
            builder.appendLine()
            builder.appendLine("📍 *${safe(entry.shop)}* · _${safe(DateFormats.formatForDisplay(entry.date))}_")

            if (entry.items.isEmpty()) {
                builder.appendLine("  • _Legacy count-only record (item details not recorded)_")
            } else {
                entry.items.forEachIndexed { index, item ->
                    val paymentLabel = if (item.paymentMethod == SaleItem.PAYMENT_FINANCE) {
                        item.financeProvider?.let(::safe) ?: "Finance"
                    } else {
                        item.paymentMethod
                    }
                    val lineValue = IndianNumberFormat.format(item.lineTotal)
                    val valueText = if (item.quantity > 1) {
                        "₹$lineValue (₹${IndianNumberFormat.format(item.unitSaleValue)} ea)"
                    } else {
                        "₹$lineValue"
                    }
                    builder.appendLine("  ${index + 1}. *${safe(item.modelName)}* (${safe(item.category)} × ${item.quantity})")
                    builder.appendLine("      $valueText · ${safe(paymentLabel)}")
                }
                builder.appendLine()
            }

            val cdCount = entry.getCategoryCount(SaleItem.CATEGORY_CD)
            val mobileCount = entry.getCategoryCount(SaleItem.CATEGORY_MOBILE)
            val categoryText = formatCategoryBreakdown(cdCount, mobileCount)
            val totalValueText = if (entry.items.isEmpty()) "—" else "*₹${IndianNumberFormat.format(entry.totalSalesValue)}*"
            builder.appendLine("  ▸ *Subtotal:* ${unitLabel(entry.totalCount)}$categoryText · $totalValueText")

            val payments = buildList {
                if (entry.readyCashCount > 0) add("Ready Cash: ${entry.readyCashCount}")
                for (provider in providers) {
                    val count = entry.getFinanceValue(provider)
                    if (count > 0) add("${safe(provider)}: $count")
                }
            }
            builder.appendLine("  ▸ *Payments:* ${payments.joinToString(" · ").ifBlank { "—" }}")
            builder.appendLine()
        }

        if (sortedEntries.size > 1) {
            val units = sortedEntries.sumOf { it.totalCount }
            val totalCd = sortedEntries.sumOf { it.getCategoryCount(SaleItem.CATEGORY_CD) }
            val totalMobile = sortedEntries.sumOf { it.getCategoryCount(SaleItem.CATEGORY_MOBILE) }
            val cash = sortedEntries.sumOf { it.readyCashCount }
            val finance = sortedEntries.sumOf { it.totalFinance }
            val knownValue = sortedEntries.filter { it.items.isNotEmpty() }.sumOf { it.totalSalesValue }
            val hasLegacy = sortedEntries.any { it.items.isEmpty() }
            val valueSuffix = if (hasLegacy && sortedEntries.any { it.items.isNotEmpty() }) " _(itemized records)_" else ""
            val grandValueText = if (sortedEntries.none { it.items.isNotEmpty() }) {
                "—"
            } else {
                "*₹${IndianNumberFormat.format(knownValue)}*"
            }

            val providerTotals = providers.mapNotNull { provider ->
                val sum = sortedEntries.sumOf { it.getFinanceValue(provider) }
                if (sum > 0) "${safe(provider)}: $sum" else null
            }
            val financeText = if (providerTotals.isNotEmpty()) {
                "Finance: $finance (${providerTotals.joinToString(", ")})"
            } else {
                "Finance: $finance"
            }

            builder.appendLine(DIVIDER)
            builder.appendLine("💰 *GRAND TOTAL*")
            builder.appendLine("• *Units:* ${unitLabel(units)}${formatCategoryBreakdown(totalCd, totalMobile)}")
            builder.appendLine("• *Sales Value:* $grandValueText$valueSuffix")
            builder.appendLine("• *Payments:* Ready Cash: $cash · $financeText")
        }

        return builder.toString().trimEnd()
    }

    private fun unitLabel(count: Int): String = if (count == 1) "1 unit" else "$count units"

    private fun formatCategoryBreakdown(cdCount: Int, mobileCount: Int): String {
        val parts = buildList {
            if (cdCount > 0) add("CD: $cdCount")
            if (mobileCount > 0) add("Mobile: $mobileCount")
        }
        return if (parts.isEmpty()) "" else " (${parts.joinToString(", ")})"
    }

    private fun safe(value: String): String = value.replace(Regex("[\\r\\n\\u0000-\\u001F]+"), " ").trim()
}
