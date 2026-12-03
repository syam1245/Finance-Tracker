package com.naseeb.salestracker.data.csv

import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import java.text.NumberFormat
import java.util.Locale

object WhatsAppReportFormatter {
    fun format(
        entries: List<SalesEntry>,
        shopFilter: String,
        dateRangeText: String,
        financeOptions: List<String>
    ): String {
        val currency = NumberFormat.getNumberInstance(Locale("en", "IN"))
        val sortedEntries = entries.sortedWith(compareBy<SalesEntry> { it.date }.thenBy { it.shop })
        val providers = (financeOptions + entries.flatMap { it.getResolvedFinances().keys })
            .distinctBy { it.lowercase() }
        val builder = StringBuilder()
        builder.appendLine("*Sales Report*")
        val shopLabel = if (shopFilter == "ALL" || shopFilter.isBlank()) "All Shops" else shopFilter
        builder.appendLine("Shop: ${safe(shopLabel)}")
        builder.appendLine("Date range: ${safe(dateRangeText.ifBlank { "All dates" })}")

        for (entry in sortedEntries) {
            builder.appendLine()
            builder.appendLine("*${safe(entry.shop)}* (${safe(DateFormats.formatForDisplay(entry.date))})")
            if (entry.items.isEmpty()) {
                builder.appendLine("• Legacy count-only record (item details not recorded)")
            } else {
                entry.items.forEachIndexed { index, item ->
                    val label = if (item.paymentMethod == SaleItem.PAYMENT_FINANCE) {
                        item.financeProvider?.let(::safe) ?: "Finance"
                    } else item.paymentMethod
                    val lineValue = currency.format(item.lineTotal)
                    val valueText = if (item.quantity > 1) {
                        "₹$lineValue (₹${currency.format(item.unitSaleValue)} ea)"
                    } else "₹$lineValue"
                    builder.appendLine("${index + 1}. ${safe(item.category)} - ${safe(item.modelName)} (${item.quantity} No.s), Cost: $valueText | ${safe(label)}")
                }
            }

            val valueText = if (entry.items.isEmpty()) "—" else "₹${currency.format(entry.totalSalesValue)}"
            builder.appendLine("Units: ${entry.totalCount} (CD: ${entry.getCategoryCount(SaleItem.CATEGORY_CD)}, Mobile: ${entry.getCategoryCount(SaleItem.CATEGORY_MOBILE)}) | Total: $valueText")
            val payments = mutableListOf<String>()
            if (entry.readyCashCount > 0) payments.add("Ready Cash: ${entry.readyCashCount}")
            for (provider in providers) {
                val count = entry.getFinanceValue(provider)
                if (count > 0) payments.add("${safe(provider)}: $count")
            }
            builder.appendLine("Payments: ${payments.joinToString(" | ").ifBlank { "—" }}")
        }

        if (sortedEntries.size > 1) {
            val units = sortedEntries.sumOf { it.totalCount }
            val cash = sortedEntries.sumOf { it.readyCashCount }
            val finance = sortedEntries.sumOf { it.totalFinance }
            val knownValue = sortedEntries.filter { it.items.isNotEmpty() }.sumOf { it.totalSalesValue }
            val hasLegacy = sortedEntries.any { it.items.isEmpty() }
            builder.appendLine()
            builder.appendLine("*Grand Total*")
            builder.appendLine("Units: $units | Sales value${if (hasLegacy) " (itemized records)" else ""}: ${if (sortedEntries.none { it.items.isNotEmpty() }) "—" else "₹${currency.format(knownValue)}"}")
            builder.appendLine("Payments: Ready Cash: $cash | Finance: $finance")
        }
        return builder.toString().trimEnd()
    }

    private fun safe(value: String): String = value.replace(Regex("[\\r\\n\\u0000-\\u001F]+"), " ").trim()
}
