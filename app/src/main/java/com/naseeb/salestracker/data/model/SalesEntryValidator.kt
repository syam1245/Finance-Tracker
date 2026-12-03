package com.naseeb.salestracker.data.model

import java.time.LocalDate
import java.time.format.DateTimeParseException

object SalesEntryValidator {
    enum class Code {
        INVALID_DATE, UNKNOWN_SHOP, NEGATIVE_COUNT, COUNT_TOO_LARGE,
        INVALID_ITEM_CATEGORY, EMPTY_MODEL_NAME, INVALID_QUANTITY,
        INVALID_UNIT_SALE_VALUE, INVALID_PAYMENT_METHOD, FINANCE_PROVIDER_REQUIRED
    }

    data class ValidationError(val field: String, val code: Code)

    fun validate(entry: SalesEntry, knownShops: List<String> = Shops.ALL): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()

        try {
            LocalDate.parse(entry.date)
        } catch (e: DateTimeParseException) {
            errors.add(ValidationError("date", Code.INVALID_DATE))
        }

        if (entry.shop.isBlank()) {
            errors.add(ValidationError("shop", Code.UNKNOWN_SHOP))
        } else if (knownShops.isNotEmpty() && !knownShops.any { it.equals(entry.shop, ignoreCase = true) }) {
            errors.add(ValidationError("shop", Code.UNKNOWN_SHOP))
        }

        val counts = mutableListOf(
            "cd" to entry.cd,
            "mobile" to entry.mobile,
            "readyCash" to entry.readyCash
        )

        for ((field, value) in entry.getResolvedFinances()) {
            counts.add(field to value)
        }

        for ((field, count) in counts) {
            if (count < 0) {
                errors.add(ValidationError(field, Code.NEGATIVE_COUNT))
            } else if (count > 999_999) {
                errors.add(ValidationError(field, Code.COUNT_TOO_LARGE))
            }
        }

        if (entry.cdCost < 0L) {
            errors.add(ValidationError("cdCost", Code.INVALID_UNIT_SALE_VALUE))
        }
        if (entry.mobileCost < 0L) {
            errors.add(ValidationError("mobileCost", Code.INVALID_UNIT_SALE_VALUE))
        }

        for ((index, item) in entry.items.withIndex()) {
            val prefix = "items[$index]"
            if (item.category != SaleItem.CATEGORY_CD && item.category != SaleItem.CATEGORY_MOBILE) {
                errors.add(ValidationError("$prefix.category", Code.INVALID_ITEM_CATEGORY))
            }
            if (item.quantity <= 0) {
                errors.add(ValidationError("$prefix.quantity", Code.INVALID_QUANTITY))
            } else if (item.quantity > 999_999) {
                errors.add(ValidationError("$prefix.quantity", Code.COUNT_TOO_LARGE))
            }
            if (item.unitSaleValue < 0L || item.unitSaleValue > 999_999_999L) {
                errors.add(ValidationError("$prefix.unitSaleValue", Code.INVALID_UNIT_SALE_VALUE))
            }
            when (item.paymentMethod) {
                SaleItem.PAYMENT_READY_CASH -> if (!item.financeProvider.isNullOrBlank()) {
                    errors.add(ValidationError("$prefix.financeProvider", Code.INVALID_PAYMENT_METHOD))
                }
                SaleItem.PAYMENT_FINANCE -> if (item.financeProvider.isNullOrBlank()) {
                    errors.add(ValidationError("$prefix.financeProvider", Code.FINANCE_PROVIDER_REQUIRED))
                }
                else -> errors.add(ValidationError("$prefix.paymentMethod", Code.INVALID_PAYMENT_METHOD))
            }
        }

        return errors
    }
}
