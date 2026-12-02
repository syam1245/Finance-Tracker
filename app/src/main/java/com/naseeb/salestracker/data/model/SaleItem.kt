package com.naseeb.salestracker.data.model

import kotlinx.serialization.Serializable

/** One line of sales for identical products with the same price and payment method. */
@Serializable
data class SaleItem(
    val id: String,
    val category: String,
    val modelName: String,
    val quantity: Int = 1,
    val unitSaleValue: Long,
    val paymentMethod: String,
    val financeProvider: String? = null
) {
    val lineTotal: Long
        get() = quantity.toLong() * unitSaleValue

    companion object {
        const val CATEGORY_CD = "CD"
        const val CATEGORY_MOBILE = "Mobile"
        const val PAYMENT_READY_CASH = "Ready Cash"
        const val PAYMENT_FINANCE = "Finance"
    }
}
