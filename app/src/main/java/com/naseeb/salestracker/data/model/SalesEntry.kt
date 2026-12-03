package com.naseeb.salestracker.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class SalesEntry(
    val id: String = UUID.randomUUID().toString(),
    val date: String,
    val shop: String,
    val cd: Int = 0,
    val mobile: Int = 0,
    val cdCost: Long = 0L,
    val mobileCost: Long = 0L,
    val readyCash: Int = 0,
    val financeValues: Map<String, Int> = emptyMap(),
    val items: List<SaleItem> = emptyList(),
    val isDeleted: Boolean = false,
    // Legacy fields for backward compatibility when reading existing json:
    val bajaj: Int? = null,
    val idfc: Int? = null,
    val hdb: Int? = null,
    val tvs: Int? = null,
    val poonwala: Int? = null,
    val others: Int? = null
) {
    val totalCount: Int
        get() = if (items.isNotEmpty()) items.sumOf { it.quantity } else cd + mobile

    val hasKnownSalesValue: Boolean
        get() = items.isNotEmpty() || cdCost > 0L || mobileCost > 0L

    val totalSalesValue: Long
        get() = if (items.isNotEmpty()) items.sumOf { it.lineTotal } else cdCost + mobileCost

    val readyCashCount: Int
        get() = if (items.isNotEmpty()) {
            items.filter { it.paymentMethod == SaleItem.PAYMENT_READY_CASH }.sumOf { it.quantity }
        } else {
            readyCash
        }

    fun getCategoryCost(category: String): Long = if (items.isEmpty()) {
        when (category) {
            SaleItem.CATEGORY_CD -> cdCost
            SaleItem.CATEGORY_MOBILE -> mobileCost
            else -> 0L
        }
    } else {
        items.filter { it.category.equals(category, ignoreCase = true) }.sumOf { it.lineTotal }
    }

    fun getCategoryCount(category: String): Int = if (items.isEmpty()) {
        when (category) {
            SaleItem.CATEGORY_CD -> cd
            SaleItem.CATEGORY_MOBILE -> mobile
            else -> 0
        }
    } else {
        items.filter { it.category.equals(category, ignoreCase = true) }.sumOf { it.quantity }
    }

    private val cachedResolvedFinances: Map<String, Int> by lazy(LazyThreadSafetyMode.NONE) {
        if (items.isNotEmpty()) {
            return@lazy items
                .filter { it.paymentMethod == SaleItem.PAYMENT_FINANCE && !it.financeProvider.isNullOrBlank() }
                .groupBy { it.financeProvider!!.trim() }
                .mapValues { (_, sales) -> sales.sumOf { it.quantity } }
        }
        if (bajaj == null && idfc == null && hdb == null && tvs == null && poonwala == null && others == null) {
            financeValues
        } else {
            val map = financeValues.toMutableMap()
            if (bajaj != null && !map.containsKey("Bajaj")) map["Bajaj"] = bajaj
            if (idfc != null && !map.containsKey("IDFC")) map["IDFC"] = idfc
            if (hdb != null && !map.containsKey("HDB")) map["HDB"] = hdb
            if (tvs != null && !map.containsKey("TVS")) map["TVS"] = tvs
            if (poonwala != null && !map.containsKey("Poonwala")) map["Poonwala"] = poonwala
            if (others != null && !map.containsKey("Others")) map["Others"] = others
            map
        }
    }

    private val cachedTotalFinance: Int by lazy(LazyThreadSafetyMode.NONE) {
        cachedResolvedFinances.values.sum()
    }

    /**
     * Resolves all finance values by combining dynamic [financeValues]
     * with any legacy fields (bajaj, idfc, etc.) if they were deserialized from older records.
     * Cached lazily to prevent heap allocation churn.
     */
    fun getResolvedFinances(): Map<String, Int> = cachedResolvedFinances

    fun getFinanceValue(optionName: String): Int {
        val resolved = cachedResolvedFinances
        return resolved[optionName]
            ?: resolved.entries.firstOrNull { it.key.equals(optionName, ignoreCase = true) }?.value
            ?: 0
    }

    val totalFinance: Int
        get() = cachedTotalFinance
}
