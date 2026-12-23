package com.starucation.app

import com.starucation.app.screenshots.ShotExpenses
import com.starucation.app.screenshots.ShotFees
import com.starucation.core.api.ApiResult
import com.starucation.core.format.Digits
import com.starucation.core.format.NumberSymbols
import com.starucation.core.format.formatMoney
import com.starucation.core.model.Money
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.Currency
import kotlin.test.assertTrue

/**
 * The money-in-context check of RealScreensTalkBackOrderTest (D-192) knows every amount the app can write: its pattern
 * matches what `formatMoney` writes for every ISO 4217 currency, in Latin and Arabic-Indic digits, with the code before
 * or after, and matches each amount in the fixtures the real-mode screens are drawn from (the liaison, review of PR 165).
 */
class RealScreensAmountTest {
    private val amount = RealScreensTalkBackOrderTest.AMOUNT

    private val symbols = listOf(
        NumberSymbols(),
        NumberSymbols(decimal = ',', grouping = '.', codeAfter = true),
        NumberSymbols(decimal = '٫', grouping = '٬', digits = Digits.ARABIC_INDIC, codeAfter = true),
        NumberSymbols(digits = Digits.ARABIC_INDIC),
    )

    @Test
    fun everyCurrencyTheFormatterCanWriteIsSeen() {
        val missed = Currency.getAvailableCurrencies().map { it.currencyCode }.filter { Regex("^[A-Z]{3}$").matches(it) }.flatMap { code ->
            listOf(0L, 5L, 1299L, 123_456_789L, -2500L).flatMap { minor -> symbols.map { formatMoney(Money(minor, code), it) } }
        }.filterNot { amount.containsMatchIn(it) }
        assertTrue(missed.isEmpty(), "amounts the check would not see: ${missed.take(20)}")
    }

    @Test
    fun everyFixtureAmountIsSeen() {
        val expenses = runBlocking { ShotExpenses().expenses() }
        val fees = runBlocking { ShotFees().feeReviews() }
        check(expenses is ApiResult.Ok && fees is ApiResult.Ok) { "the fixtures answer" }
        val money = expenses.value.claims.flatMap { c -> listOf(c.amount) + c.receipts.mapNotNull { it.amount } } +
            fees.value.events.flatMap { e -> listOfNotNull(e.fee.amountMinor, e.fee.proposedMinor).map { Money(it, checkNotNull(e.fee.currency)) } }
        assertTrue(money.size >= 3, "the fixtures hold amounts: $money")
        val missed = money.flatMap { m -> symbols.map { formatMoney(m, it) } }.filterNot { amount.containsMatchIn(it) }
        assertTrue(missed.isEmpty(), "fixture amounts the check would not see: $missed")
    }
}
