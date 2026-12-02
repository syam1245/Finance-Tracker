package com.naseeb.salestracker.ui

import java.text.NumberFormat
import java.util.Locale

/** Reuses a locale-aware formatter without sharing the non-thread-safe NumberFormat instance. */
internal object IndianCurrencyFormatter {
    private val formatter = ThreadLocal.withInitial { NumberFormat.getNumberInstance(Locale("en", "IN")) }

    fun format(value: Long): String = formatter.get()!!.format(value)
    fun format(value: Int): String = formatter.get()!!.format(value)
}
