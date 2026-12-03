package com.naseeb.salestracker.data.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/**
 * Shared date formatting and parsing helpers.
 * Internal persistence uses ISO-8601 (yyyy-MM-dd) for chronological sorting and backwards compatibility,
 * while user-facing displays and exports format dates as DD-MM-YYYY.
 */
object DateFormats {
    val DISPLAY_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-uuuu")
        .withResolverStyle(ResolverStyle.STRICT)

    private val DISPLAY_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-uuuu HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT)

    private val ISO_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private val SLASH_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/uuuu")
        .withResolverStyle(ResolverStyle.STRICT)

    /** Formats an ISO yyyy-MM-dd date string as dd-MM-yyyy for display, falling back to input if unparseable. */
    fun formatForDisplay(isoDate: String): String {
        val trimmed = isoDate.trim()
        return try {
            LocalDate.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE).format(DISPLAY_DATE)
        } catch (_: DateTimeParseException) {
            isoDate
        }
    }

    /** Formats a [LocalDate] as dd-MM-yyyy. */
    fun formatForDisplay(date: LocalDate): String = date.format(DISPLAY_DATE)

    /**
     * Parses a date or datetime string in ISO (yyyy-MM-dd) or display (dd-MM-yyyy, dd/MM/yyyy)
     * format and normalizes it to ISO yyyy-MM-dd, or returns null if invalid.
     */
    fun parseToIsoDateOrNull(rawDate: String): String? {
        val trimmed = rawDate.trim()
        if (trimmed.isEmpty()) return null
        val dateFormatters = listOf(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DISPLAY_DATE,
            SLASH_DATE
        )
        for (formatter in dateFormatters) {
            try {
                return LocalDate.parse(trimmed, formatter).format(DateTimeFormatter.ISO_LOCAL_DATE)
            } catch (_: DateTimeParseException) {
            }
        }
        val dateTimeFormatters = listOf(ISO_DATE_TIME, DISPLAY_DATE_TIME)
        for (formatter in dateTimeFormatters) {
            try {
                return LocalDateTime.parse(trimmed, formatter).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            } catch (_: DateTimeParseException) {
            }
        }
        return null
    }
}
