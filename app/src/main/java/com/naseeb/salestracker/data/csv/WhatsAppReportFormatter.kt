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

            val cdCount = entry.getCategoryCount(SaleItem.CATEGORY_CD)
            val mobileCount = entry.getCategoryCount(SaleItem.CATEGORY_MOBILE)
            val knownValue = entry.hasKnownSalesValue
            val cdCostText = if (knownValue) "₹${IndianNumberFormat.format(entry.getCategoryCost(SaleItem.CATEGORY_CD))}" else "—"
            val mobileCostText = if (knownValue) "₹${IndianNumberFormat.format(entry.getCategoryCost(SaleItem.CATEGORY_MOBILE))}" else "—"
            val totalValueText = if (knownValue) "*₹${IndianNumberFormat.format(entry.totalSalesValue)}*" else "—"

            builder.appendLine("  • *CD:* ${unitLabel(cdCount)} · $cdCostText")
            builder.appendLine("  • *Mobile:* ${unitLabel(mobileCount)} · $mobileCostText")
            builder.appendLine("  ▸ *Total:* ${unitLabel(entry.totalCount)} · $totalValueText")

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
            val knownEntries = sortedEntries.filter { it.hasKnownSalesValue }
            val totalCdCost = knownEntries.sumOf { it.getCategoryCost(SaleItem.CATEGORY_CD) }
            val totalMobileCost = knownEntries.sumOf { it.getCategoryCost(SaleItem.CATEGORY_MOBILE) }
            val knownValue = knownEntries.sumOf { it.totalSalesValue }
            val hasLegacy = sortedEntries.any { !it.hasKnownSalesValue }
            val valueSuffix = if (hasLegacy && knownEntries.isNotEmpty()) " _(records with cost)_" else ""
            val grandCdCostText = if (knownEntries.isEmpty()) "—" else "₹${IndianNumberFormat.format(totalCdCost)}"
            val grandMobileCostText = if (knownEntries.isEmpty()) "—" else "₹${IndianNumberFormat.format(totalMobileCost)}"
            val grandValueText = if (knownEntries.isEmpty()) "—" else "*₹${IndianNumberFormat.format(knownValue)}*"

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
            builder.appendLine("• *CD:* ${unitLabel(totalCd)} · $grandCdCostText")
            builder.appendLine("• *Mobile:* ${unitLabel(totalMobile)} · $grandMobileCostText")
            builder.appendLine("• *Total:* ${unitLabel(units)} · $grandValueText$valueSuffix")
            builder.appendLine("• *Payments:* Ready Cash: $cash · $financeText")
        }

        return builder.toString().trimEnd()
    }

    private fun unitLabel(count: Int): String = if (count == 1) "1 unit" else "$count units"

    private fun safe(value: String): String = value.replace(Regex("[\\r\\n\\u0000-\\u001F]+"), " ").trim()
}
