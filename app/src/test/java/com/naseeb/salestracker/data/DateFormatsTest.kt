package com.naseeb.salestracker.data

import com.naseeb.salestracker.data.model.DateFormats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DateFormatsTest {

    @Test
    fun `formatForDisplay converts ISO date to DD-MM-YYYY`() {
        assertEquals("03-12-2026", DateFormats.formatForDisplay("2026-12-03"))
        assertEquals("06-10-2026", DateFormats.formatForDisplay(" 2026-10-06 "))
        assertEquals("03-12-2026", DateFormats.formatForDisplay(LocalDate.of(2026, 12, 3)))
    }

    @Test
    fun `formatForDisplay returns input unchanged when not valid ISO date`() {
        assertEquals("03-12-2026", DateFormats.formatForDisplay("03-12-2026"))
        assertEquals("invalid", DateFormats.formatForDisplay("invalid"))
    }

    @Test
    fun `parseToIsoDateOrNull normalizes supported formats and rejects invalid dates`() {
        assertEquals("2026-12-03", DateFormats.parseToIsoDateOrNull("03-12-2026"))
        assertEquals("2026-12-03", DateFormats.parseToIsoDateOrNull("2026-12-03"))
        assertEquals("2026-12-03", DateFormats.parseToIsoDateOrNull("03/12/2026"))
        assertEquals("2026-10-06", DateFormats.parseToIsoDateOrNull("2026-10-06 00:00:00"))
        assertEquals("2026-10-06", DateFormats.parseToIsoDateOrNull("06-10-2026 14:30:00"))
        assertEquals("2024-02-29", DateFormats.parseToIsoDateOrNull("29-02-2024"))
        assertNull(DateFormats.parseToIsoDateOrNull("29-02-2026"))
        assertNull(DateFormats.parseToIsoDateOrNull("31-02-2026"))
        assertNull(DateFormats.parseToIsoDateOrNull(""))
    }
}
