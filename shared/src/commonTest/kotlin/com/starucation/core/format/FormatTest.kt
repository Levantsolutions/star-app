package com.starucation.core.format

import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FormatTest {
    private val en = MonthNames(listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"))

    @Test
    fun moneyUsesCurrencyDecimals() {
        assertEquals("GBP 1,234.50", formatMoney(Money(123450, "GBP")))
        assertEquals("JOD 12.500", formatMoney(Money(12500, "JOD")))
        assertEquals("JPY 1,200", formatMoney(Money(1200, "JPY")))
        assertEquals("GBP 0.05", formatMoney(Money(5, "GBP")))
        assertEquals("GBP -0.05", formatMoney(Money(-5, "GBP")))
        assertEquals("12 345,00 EUR", formatMoney(Money(1234500, "EUR"), NumberSymbols(decimal = ',', grouping = ' ', codeAfter = true)))
        assertEquals("١٢٫٥٠٠ JOD", formatMoney(Money(12500, "JOD"), NumberSymbols(decimal = '٫', grouping = '٬', digits = Digits.ARABIC_INDIC, codeAfter = true)))
        assertEquals("GBP -92,233,720,368,547,758.08", formatMoney(Money(Long.MIN_VALUE, "GBP")))
    }

    @Test
    fun moneyRejectsBadCurrency() {
        assertFailsWith<IllegalArgumentException> { formatMoney(Money(1, "gbp")) }
    }

    @Test
    fun calendarDatesNeverShift() {
        assertEquals("2 Sep 2026", formatCalendarDate(CalendarDate.parse("2026-09-02"), en))
        assertFailsWith<IllegalArgumentException> { CalendarDate.parse("2026-09-02T23:30:00-07:00") }
        assertFailsWith<IllegalArgumentException> { CalendarDate.parse("2026-02-30") }
        assertEquals(CalendarDate(2028, 2, 29), CalendarDate.parse("2028-02-29"))
    }

    @Test
    fun datesFollowTheLanguagesPattern() {
        val fr = MonthNames(listOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc."))
        val de = MonthNames(listOf("Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sept.", "Okt.", "Nov.", "Dez."), "{d}. {m} {y}")
        assertEquals("7 déc. 2026", formatCalendarDate(CalendarDate(2026, 12, 7), fr))
        assertEquals("7. Dez. 2026", formatCalendarDate(CalendarDate(2026, 12, 7), de))
        assertEquals("2. März 2026", formatCalendarDate(CalendarDate(2026, 3, 2), de))
        assertFailsWith<IllegalArgumentException> { MonthNames(en.short, "{d} {m}") }
        assertFailsWith<IllegalArgumentException> { MonthNames(en.short, "{d} {m} {y} {d}") }
    }

    @Test
    fun dateArithmetic() {
        assertEquals(0L, CalendarDate(1970, 1, 1).toEpochDay())
        assertEquals(CalendarDate(2027, 1, 1), CalendarDate(2026, 12, 31).plusDays(1))
        assertEquals(CalendarDate(2024, 2, 29), CalendarDate(2024, 3, 1).plusDays(-1))
        assertEquals(4, CalendarDate(2026, 12, 3).isoDayOfWeek()) // Thursday
        for (d in -1000L..1000L step 37) assertEquals(d, epochDayToDate(d).toEpochDay())
    }

    @Test
    fun directionByFirstStrongCharacter() {
        assertEquals(TextDir.RTL, firstStrongDirection("  ١٢ مرحبا hello", TextDir.LTR))
        assertEquals(TextDir.LTR, firstStrongDirection("123 Hello مرحبا", TextDir.RTL))
        assertEquals(TextDir.RTL, firstStrongDirection("123 !?", TextDir.RTL))
        assertEquals(TextDir.LTR, firstStrongDirection("Élève", TextDir.RTL))
        assertEquals("abc", stripBidiControls("a\u202Eb\u2066c"))
    }

    @Test
    fun arabicDigits() {
        assertEquals("٢ سبتمبر ٢٠٢٦", formatCalendarDate(CalendarDate(2026, 9, 2),
            MonthNames(listOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")),
            Digits.ARABIC_INDIC))
    }
}
