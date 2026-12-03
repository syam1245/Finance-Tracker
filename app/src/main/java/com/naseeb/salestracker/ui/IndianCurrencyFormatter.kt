package com.naseeb.salestracker.ui

import com.naseeb.salestracker.data.model.IndianNumberFormat

/** Formats numbers using Indian numbering grouping (e.g. 1,00,000; 12,34,56,789) consistently across JVM and Android devices. */
internal object IndianCurrencyFormatter {
    fun format(value: Long): String = IndianNumberFormat.format(value)
    fun format(value: Int): String = IndianNumberFormat.format(value)
}
