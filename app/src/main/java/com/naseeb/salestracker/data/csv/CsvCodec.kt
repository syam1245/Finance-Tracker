package com.naseeb.salestracker.data.csv

import com.naseeb.salestracker.data.model.AppSettings
import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.data.model.SaleItem
import java.io.PushbackReader
import java.io.Reader
import java.io.StringReader
import java.io.StringWriter
import java.io.Writer
import java.util.UUID

object CsvCodec {

    data class SkippedRow(val lineNumber: Int, val reason: String)

    sealed interface CsvDecodeResult {
        data class Success(val entries: List<SalesEntry>, val skippedRows: List<SkippedRow>) : CsvDecodeResult
        data object InvalidHeader : CsvDecodeResult
    }

    fun encode(
        entries: List<SalesEntry>,
        financeOptions: List<String> = AppSettings.DEFAULT_FINANCE_OPTIONS
    ): String = StringWriter().also { encode(entries, financeOptions, it) }.toString()

    fun encode(
        entries: List<SalesEntry>,
        financeOptions: List<String>,
        writer: Writer
    ) {
        // Collect distinct finance options from settings and any historical entry records
        val allFinanceOptions = mutableListOf<String>()
        val seenUpper = mutableSetOf<String>()
        for (opt in financeOptions) {
            if (seenUpper.add(opt.uppercase())) {
                allFinanceOptions.add(opt)
            }
        }
        for (entry in entries) {
            for (key in entry.getResolvedFinances().keys) {
                if (seenUpper.add(key.uppercase())) {
                    allFinanceOptions.add(key)
                }
            }
        }

        val headers = mutableListOf(
            "DATE", "SHOP NAME",
            "CD", "CD COST",
            "MOBILE", "MOBILE COST",
            "TOTAL COUNT", "TOTAL AMOUNT"
        )
        headers.addAll(allFinanceOptions.map { sanitizeForCsv(it.uppercase()) })
        headers.addAll(listOf("TOTAL FINANCE", "READY CASH"))

        writer.append(headers.joinToString(",") { escapeHeader(it) }).append('\n')
        for (entry in entries) {
            val cols = mutableListOf(
                sanitizeForCsv(DateFormats.formatForDisplay(entry.date)),
                sanitizeForCsv(entry.shop),
                entry.getCategoryCount(SaleItem.CATEGORY_CD).toString(),
                entry.getCategoryCost(SaleItem.CATEGORY_CD).toString(),
                entry.getCategoryCount(SaleItem.CATEGORY_MOBILE).toString(),
                entry.getCategoryCost(SaleItem.CATEGORY_MOBILE).toString(),
                entry.totalCount.toString(),
                entry.totalSalesValue.toString()
            )
            for (opt in allFinanceOptions) cols.add(entry.getFinanceValue(opt).toString())
            cols.add(entry.totalFinance.toString())
            cols.add(entry.readyCashCount.toString())
            writer.append(cols.joinToString(",") { escapeField(it) }).append('\n')
        }
        writer.flush()
    }

    private fun sanitizeForCsv(value: String): String {
        val trimmed = value.trim()
        if (trimmed.startsWith("=") || trimmed.startsWith("+") || trimmed.startsWith("-") || trimmed.startsWith("@")) {
            return "'$trimmed"
        }
        return value
    }

    private fun desanitizeFromCsv(value: String): String {
        val trimmed = value.trim()
        if (trimmed.startsWith("'") && trimmed.length > 1 &&
            (trimmed[1] == '=' || trimmed[1] == '+' || trimmed[1] == '-' || trimmed[1] == '@')
        ) {
            return trimmed.substring(1)
        }
        return value
    }

    private fun escapeField(value: String): String {
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    private fun escapeHeader(value: String): String {
        return if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
    }

    fun decode(
        text: String,
        knownShops: List<String> = com.naseeb.salestracker.data.model.Shops.ALL,
        fallbackFinances: List<String> = AppSettings.DEFAULT_FINANCE_OPTIONS
    ): CsvDecodeResult = decode(StringReader(text), knownShops, fallbackFinances)

    fun decode(
        reader: Reader,
        knownShops: List<String> = com.naseeb.salestracker.data.model.Shops.ALL,
        fallbackFinances: List<String> = AppSettings.DEFAULT_FINANCE_OPTIONS
    ): CsvDecodeResult {
        val rows = try {
            parseCsvRows(reader).iterator()
        } catch (_: Exception) {
            return CsvDecodeResult.InvalidHeader
        }
        val header = try {
            if (rows.hasNext()) rows.next() else return CsvDecodeResult.Success(emptyList(), emptyList())
        } catch (_: Exception) {
            return CsvDecodeResult.InvalidHeader
        }

        val headerRow = header.map { desanitizeFromCsv(it.trim()).uppercase() }
        if (headerRow.size < 6) return CsvDecodeResult.InvalidHeader

        val cdColumn = headerRow.indexOf("CD")
        val mobileColumn = headerRow.indexOf("MOBILE")
        val totalCountColumn = headerRow.indexOf("TOTAL COUNT")
        if (headerRow[0] != "DATE" || headerRow[1] != "SHOP NAME" ||
            cdColumn < 2 || mobileColumn < 2 || totalCountColumn < 2
        ) {
            return CsvDecodeResult.InvalidHeader
        }

        val cdCostColumn = headerRow.indexOf("CD COST")
        val mobileCostColumn = headerRow.indexOf("MOBILE COST")
        val readyCashColumn = headerRow.indexOf("READY CASH")

        val reservedSummaryColumns = setOf(
            "CD", "CD COST", "MOBILE", "MOBILE COST", "TOTAL COUNT", "TOTAL AMOUNT",
            "TOTAL FINANCE", "READY CASH", "TOTAL SALES VALUE",
            "ITEM CATEGORY", "MODEL NAME", "QUANTITY", "UNIT SALE VALUE", "PAYMENT METHOD", "FINANCE PROVIDER"
        )

        // Identify finance columns
        val financeColumns = mutableListOf<Pair<Int, String>>()
        for (i in 2 until headerRow.size) {
            val col = headerRow[i]
            if (col in reservedSummaryColumns) continue
            // Find matched finance option name or use title-cased column name
            val matchedName = fallbackFinances.firstOrNull { it.equals(col, ignoreCase = true) }
                ?: col.lowercase().replaceFirstChar { it.uppercase() }
            financeColumns.add(i to matchedName)
        }

        val entries = mutableListOf<SalesEntry>()
        val itemizedEntries = linkedMapOf<String, SalesEntry>()
        val skipped = mutableListOf<SkippedRow>()
        val itemColumn = headerRow.indexOf("ITEM CATEGORY")
        val modelColumn = headerRow.indexOf("MODEL NAME")
        val quantityColumn = headerRow.indexOf("QUANTITY")
        val unitValueColumn = headerRow.indexOf("UNIT SALE VALUE")
        val paymentColumn = headerRow.indexOf("PAYMENT METHOD")
        val providerColumn = headerRow.indexOf("FINANCE PROVIDER")

        var lineNumber = 1
        try {
            while (rows.hasNext()) {
            val row = rows.next()
            lineNumber++
            if (row.isEmpty() || (row.size == 1 && row[0].isBlank())) continue // empty line

            if (row.size != headerRow.size) {
                skipped.add(SkippedRow(lineNumber, "wrong column count"))
                continue
            }

            val dateStr = desanitizeFromCsv(row[0].trim())
            val parsedDate = DateFormats.parseToIsoDateOrNull(dateStr)
            if (parsedDate == null) {
                skipped.add(SkippedRow(lineNumber, "bad date"))
                continue
            }

            val rawShop = desanitizeFromCsv(row[1].trim())
            val matchedShop = if (knownShops.isNotEmpty()) {
                knownShops.firstOrNull { it.equals(rawShop, ignoreCase = true) }
            } else {
                rawShop
            }
            if (knownShops.isNotEmpty() && matchedShop == null) {
                skipped.add(SkippedRow(lineNumber, "unknown shop"))
                continue
            }
            val shop = matchedShop ?: rawShop

            fun parseCount(s: String): Int? {
                val num = s.trim().toIntOrNull()
                if (num == null || num < 0 || num > 999_999) return null
                return num
            }

            fun parseCost(s: String): Long? {
                val trimmed = s.trim()
                if (trimmed.isEmpty()) return 0L
                val num = trimmed.toLongOrNull()
                if (num == null || num < 0L) return null
                return num
            }

            val cd = parseCount(row[cdColumn])
            val mobile = parseCount(row[mobileColumn])
            if (cd == null || mobile == null) {
                skipped.add(SkippedRow(lineNumber, "unparseable or negative count"))
                continue
            }

            val cdCost = if (cdCostColumn >= 0) parseCost(row[cdCostColumn]) else 0L
            val mobileCost = if (mobileCostColumn >= 0) parseCost(row[mobileCostColumn]) else 0L
            if (cdCost == null || mobileCost == null) {
                skipped.add(SkippedRow(lineNumber, "unparseable or negative cost"))
                continue
            }

            val readyCash = if (readyCashColumn >= 0 && row[readyCashColumn].isNotBlank()) {
                val parsedCash = parseCount(row[readyCashColumn])
                if (parsedCash == null) {
                    skipped.add(SkippedRow(lineNumber, "unparseable or negative ready cash"))
                    continue
                }
                parsedCash
            } else 0

            val financeValues = mutableMapOf<String, Int>()
            var parseError = false
            for ((colIndex, optName) in financeColumns) {
                val count = parseCount(row[colIndex])
                if (count == null) {
                    parseError = true
                    break
                }
                financeValues[optName] = count
            }

            if (parseError) {
                skipped.add(SkippedRow(lineNumber, "unparseable or negative count in finance"))
                continue
            }

            val itemColumnsPresent = listOf(itemColumn, modelColumn, quantityColumn, unitValueColumn, paymentColumn, providerColumn)
                .filter { it >= 0 }
                .any { row[it].isNotBlank() }
            val rowItem = if (itemColumnsPresent) {
                if (listOf(itemColumn, modelColumn, quantityColumn, unitValueColumn, paymentColumn).any { it < 0 }) {
                    skipped.add(SkippedRow(lineNumber, "incomplete item columns"))
                    continue
                }
                val category = desanitizeFromCsv(row[itemColumn].trim())
                val model = desanitizeFromCsv(row[modelColumn].trim())
                val quantity = parseCount(row[quantityColumn])
                val unitValue = row[unitValueColumn].trim().toLongOrNull()
                val payment = desanitizeFromCsv(row[paymentColumn].trim())
                val provider = if (providerColumn >= 0) desanitizeFromCsv(row[providerColumn].trim()).ifBlank { null } else null
                if (category !in setOf(SaleItem.CATEGORY_CD, SaleItem.CATEGORY_MOBILE) ||
                    quantity == null || quantity == 0 || unitValue == null || unitValue < 0 || unitValue > 999_999_999L ||
                    payment !in setOf(SaleItem.PAYMENT_READY_CASH, SaleItem.PAYMENT_FINANCE) ||
                    (payment == SaleItem.PAYMENT_FINANCE && provider.isNullOrBlank()) ||
                    (payment == SaleItem.PAYMENT_READY_CASH && !provider.isNullOrBlank())
                ) {
                    skipped.add(SkippedRow(lineNumber, "invalid item details"))
                    continue
                }
                SaleItem(UUID.randomUUID().toString(), category, model, quantity, unitValue, payment, provider)
            } else null

            val entry = SalesEntry(
                id = UUID.randomUUID().toString(),
                date = parsedDate,
                shop = shop,
                cd = if (rowItem == null) cd else 0,
                mobile = if (rowItem == null) mobile else 0,
                cdCost = if (rowItem == null) cdCost else 0L,
                mobileCost = if (rowItem == null) mobileCost else 0L,
                readyCash = if (rowItem == null) readyCash else 0,
                financeValues = if (rowItem == null) financeValues else emptyMap(),
                items = listOfNotNull(rowItem)
            )
            if (rowItem == null) {
                entries.add(entry)
            } else {
                val key = "${entry.date}|${entry.shop.trim().lowercase()}"
                val existing = itemizedEntries[key]
                itemizedEntries[key] = if (existing == null) entry else existing.copy(items = existing.items + rowItem)
            }
        }
        } catch (_: Exception) {
            return CsvDecodeResult.InvalidHeader
        }

        return CsvDecodeResult.Success(entries + itemizedEntries.values, skipped)
    }

    private fun parseCsvRows(source: Reader): Sequence<List<String>> = sequence {
        val reader = if (source is PushbackReader) source else PushbackReader(source, 1)
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var afterClosingQuote = false
        var fieldStarted = false
        var firstCharacter = true

        fun finishField() {
            row.add(field.toString())
            field.setLength(0)
            fieldStarted = false
            afterClosingQuote = false
        }

        fun finishRow(): List<String> {
            finishField()
            val complete = row
            row = mutableListOf()
            return complete
        }

        while (true) {
            val value = reader.read()
            if (value == -1) break
            val c = value.toChar()
            if (firstCharacter) {
                firstCharacter = false
                if (c == '\uFEFF') continue
            }

            if (inQuotes) {
                if (c == '"') {
                    val next = reader.read()
                    if (next == '"'.code) {
                        field.append('"')
                    } else {
                        inQuotes = false
                        afterClosingQuote = true
                        if (next != -1) reader.unread(next)
                    }
                } else {
                    field.append(c)
                }
                continue
            }

            when (c) {
                '"' -> {
                    if (fieldStarted || afterClosingQuote) throw IllegalArgumentException("Invalid quote placement")
                    inQuotes = true
                    fieldStarted = true
                }
                ',' -> {
                    finishField()
                }
                '\r', '\n' -> {
                    if (c == '\r') {
                        val next = reader.read()
                        if (next != '\n'.code && next != -1) reader.unread(next)
                    }
                    yield(finishRow())
                }
                else -> {
                    if (afterClosingQuote) throw IllegalArgumentException("Unexpected text after quoted field")
                    field.append(c)
                    fieldStarted = true
                }
            }
        }

        if (inQuotes) throw IllegalArgumentException("Unclosed quoted field")
        if (fieldStarted || row.isNotEmpty()) yield(finishRow())
    }
}
