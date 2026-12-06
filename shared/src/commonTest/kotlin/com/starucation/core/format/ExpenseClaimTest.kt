package com.starucation.core.format

import com.starucation.core.data.ExpenseCategory
import com.starucation.core.data.ExpenseStatus
import com.starucation.core.data.NewExpenseClaim
import com.starucation.core.data.NewExpenseClaim.Problem
import com.starucation.core.model.CalendarDate
import com.starucation.core.model.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExpenseClaimTest {
    @Test
    fun amountsAreReadIntoMinorUnits() {
        assertEquals(4250L, parseAmount("42.50", "CAD"))
        assertEquals(4250L, parseAmount("42,5", "EUR"))
        assertEquals(4200L, parseAmount("42", "CAD"))
        assertEquals(4200L, parseAmount("42.", "CAD"))
        assertEquals(35750L, parseAmount("٣٥٧٫٥", "QAR"))
        assertEquals(35750L, parseAmount("۳۵۷٫۵۰", "QAR"))
        assertEquals(12345L, parseAmount(" 12.345 ", "JOD"))
        assertEquals(500L, parseAmount("500", "JPY"))
        assertEquals(125000L, parseAmount("1 250", "CAD"))
    }

    @Test
    fun latinAndArabicDigitsAndEveryDecimalMarkGiveTheSameWholeNumber() {
        // One amount, typed four ways, is the same whole number of cents.
        val typed = listOf("12.99", "12,99", "١٢٫٩٩", "۱۲٫۹۹", "١٢.٩٩", "12٫99")
        typed.forEach { assertEquals(1299L, parseAmount(it, "CAD"), it) }
    }

    @Test
    fun anythingElseIsRefused() {
        listOf("", "  ", "-5", "+5", "1,250.00", "12.345", "1e3", "12..5", ".5", "abc", "12a", "1234567890123456")
            .forEach { assertNull(parseAmount(it, "CAD"), it) }
        assertNull(parseAmount("12.5", "JPY"))
        assertNull(parseAmount("1.2345", "JOD"))
    }

    private val today = CalendarDate(2026, 12, 7)
    private val categories = listOf(ExpenseCategory("river-MAT", "Classroom materials"), ExpenseCategory("river-TRV", "Travel"))
    private fun claim(
        title: String = "Science club materials", minor: Long = 4250, category: String? = "river-MAT", incurred: CalendarDate = today,
    ) = NewExpenseClaim(title, Money(minor, "CAD"), category, incurred)

    @Test
    fun aCompleteClaimPasses() {
        assertNull(claim().problem(today, categories))
        assertNull(claim(category = null).problem(today, emptyList()))
        assertNull(claim(incurred = today.plusDays(-365)).problem(today, categories))
    }

    @Test
    fun theFirstProblemIsNamed() {
        assertEquals(Problem.TITLE, claim(title = " a ").problem(today, categories))
        assertEquals(Problem.TITLE, claim(title = "x".repeat(121)).problem(today, categories))
        assertEquals(Problem.AMOUNT, claim(minor = 0).problem(today, categories))
        assertEquals(Problem.AMOUNT, claim(minor = NewExpenseClaim.MAX_AMOUNT_MINOR + 1).problem(today, categories))
        assertEquals(Problem.CATEGORY, claim(category = null).problem(today, categories))
        assertEquals(Problem.CATEGORY, claim(category = "lycee-MAT").problem(today, categories))
        assertEquals(Problem.DATE, claim(incurred = today.plusDays(1)).problem(today, categories))
        assertEquals(Problem.DATE, claim(incurred = today.plusDays(-366)).problem(today, categories))
    }

    @Test
    fun statusesReadThePlatformsWords() {
        assertEquals(ExpenseStatus.ADJUSTMENT_REQUESTED, ExpenseStatus.fromWire("ADJUSTMENT_REQUESTED"))
        assertEquals(ExpenseStatus.SUBMITTED, ExpenseStatus.fromWire("submitted"))
        assertNull(ExpenseStatus.fromWire("paid"))
    }
}
