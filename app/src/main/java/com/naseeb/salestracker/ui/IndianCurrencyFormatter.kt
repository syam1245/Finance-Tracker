package com.naseeb.salestracker.ui

/** Formats numbers using Indian numbering grouping (e.g. 1,00,000; 12,34,56,789) consistently across JVM and Android devices. */
internal object IndianCurrencyFormatter {
    fun format(value: Long): String {
        val raw = value.toString()
        val negative = raw.startsWith('-')
        val digits = if (negative) raw.substring(1) else raw
        if (digits.length <= 3) return raw

        val prefix = digits.substring(0, digits.length - 3)
        val suffix = digits.substring(digits.length - 3)
        val groupedPrefix = buildString {
            var count = 0
            for (i in prefix.length - 1 downTo 0) {
                if (count > 0 && count % 2 == 0) append(',')
                append(prefix[i])
                count++
            }
        }.reversed()

        return buildString {
            if (negative) append('-')
            append(groupedPrefix)
            append(',')
            append(suffix)
        }
    }

    fun format(value: Int): String = format(value.toLong())
}
