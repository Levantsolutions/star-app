package com.starucation.core.forms

import com.starucation.core.data.AnswerKind
import com.starucation.core.data.FormDetail
import com.starucation.core.data.FormField
import com.starucation.core.data.SlipValue

/**
 * The answers on a permission slip (D-120), with the platform's own rules (its answer check, read by the liaison at
 * platform main dc88edc1): what the page starts from, what is wrong with an answer, and the whole set to send.
 */
object SlipAnswers {
    /**
     * The whole set of answers to send, in the form's order, or null while any answer has a problem ([check]).
     * The platform replaces the guardian's earlier response with this set while the slip is open (D-120), so an
     * earlier answer to a question the app does not answer (`FILE`, `SIGNATURE`) is sent back unchanged, and
     * an answer the person cleared is left out.
     */
    fun toSend(detail: FormDetail, inputs: Map<String, AnswerInput>): Map<String, SlipValue>? {
        if (check(detail, inputs).isNotEmpty()) return null
        val out = LinkedHashMap<String, SlipValue>()
        for (q in detail.fields) {
            val kind = q.answer
            val value = if (kind == null) detail.earlier.values[q.id] else valueOf(q, kind, inputs[q.id])
            if (value != null) out[q.id] = value
        }
        return out
    }

    /** What is wrong with each answer the app asks for, by field id; empty when every answer can be sent. */
    fun check(detail: FormDetail, inputs: Map<String, AnswerInput>): Map<String, AnswerProblem> {
        if (detail.slip?.withdrawOnly == true) return emptyMap()
        val out = LinkedHashMap<String, AnswerProblem>()
        for (q in detail.answerable) {
            val kind = q.answer ?: continue
            problemOf(q, kind, inputs[q.id])?.let { out[q.id] = it }
        }
        return out
    }

    /** The required questions the app answers that are still empty (none on a withdrawal): the page marks them. */
    fun unanswered(detail: FormDetail, inputs: Map<String, AnswerInput>): List<String> =
        check(detail, inputs).filterValues { it == AnswerProblem.MISSING }.keys.toList()

    /**
     * The page's starting answers: the guardian's earlier answers to the questions the app asks, when they still
     * fit the question (an option no longer offered is dropped). Never anything the person did not give.
     */
    fun prefill(detail: FormDetail): Map<String, AnswerInput> {
        val out = LinkedHashMap<String, AnswerInput>()
        for (q in detail.answerable) {
            val kind = q.answer ?: continue
            val v = detail.earlier.values[q.id] ?: continue
            val input: AnswerInput? = when (kind) {
                AnswerKind.SHORT, AnswerKind.LONG, AnswerKind.NUMBER -> when (v) {
                    is SlipValue.Text -> AnswerInput.Typed(v.text)
                    is SlipValue.Number -> AnswerInput.Typed(numberText(v.value))
                    is SlipValue.Texts -> null
                }
                AnswerKind.DATE -> (v as? SlipValue.Text)?.text?.take(AnswerKind.DATE.maxLength)?.takeIf(::isDay)?.let { AnswerInput.Typed(it) }
                AnswerKind.ONE -> (v as? SlipValue.Text)?.text?.takeIf { it in q.options }?.let { AnswerInput.Typed(it) }
                AnswerKind.MANY -> (v as? SlipValue.Texts)?.texts?.filter { it in q.options }?.takeIf { it.isNotEmpty() }
                    ?.let { AnswerInput.Picked(it.toSet()) }
            }
            if (input != null) out[q.id] = input
        }
        return out
    }

    private fun problemOf(q: FormField, kind: AnswerKind, input: AnswerInput?): AnswerProblem? {
        val empty = when (input) {
            null -> true
            is AnswerInput.Typed -> input.text.isBlank()
            is AnswerInput.Picked -> input.options.none { it in q.options }
        }
        if (empty || input == null) return if (q.required) AnswerProblem.MISSING else null
        return when (kind) {
            AnswerKind.SHORT, AnswerKind.LONG -> if (text(input).length > kind.maxLength) AnswerProblem.TOO_LONG else null
            AnswerKind.NUMBER -> if (number(text(input)) == null) AnswerProblem.NOT_A_NUMBER else null
            AnswerKind.DATE -> if (!isDay(text(input))) AnswerProblem.NOT_A_DATE else null
            AnswerKind.ONE -> if ((input as? AnswerInput.Typed)?.text !in q.options) AnswerProblem.NOT_AN_OPTION else null
            AnswerKind.MANY -> if (input is AnswerInput.Picked) null else AnswerProblem.NOT_AN_OPTION
        }
    }

    /** The value of an answer that passed [check]; null for an empty optional one. */
    private fun valueOf(q: FormField, kind: AnswerKind, input: AnswerInput?): SlipValue? {
        if (problemOf(q, kind, input) != null || input == null) return null
        return when (kind) {
            AnswerKind.SHORT, AnswerKind.LONG, AnswerKind.DATE -> text(input).takeIf { it.isNotEmpty() }?.let { SlipValue.Text(it) }
            // An option is sent exactly as the form lists it, spaces and all.
            AnswerKind.ONE -> (input as? AnswerInput.Typed)?.text?.let { SlipValue.Text(it) }
            AnswerKind.NUMBER -> number(text(input))?.let { SlipValue.Number(it) }
            AnswerKind.MANY -> (input as AnswerInput.Picked).options.let { chosen -> q.options.filter { it in chosen }.distinct() }
                .takeIf { it.isNotEmpty() }?.let { SlipValue.Texts(it) }
        }
    }

    private fun text(input: AnswerInput): String = (input as? AnswerInput.Typed)?.text?.trim().orEmpty()

    /**
     * A plain decimal number, with a point or a comma before the fraction; finite. No grouping, no exponent, and no
     * point or comma before exactly three digits.
     */
    fun number(text: String): Double? {
        val t = text.trim()
        if (t.length > AnswerKind.NUMBER.maxLength || !NUMBER.matches(t)) return null
        // "1,000" and "1.000" could be a thousand or one, by language: either mark before exactly three digits is
        // refused rather than guessed.
        if (THOUSANDS.containsMatchIn(t)) return null
        return t.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** A number as a person would write it: never in exponent form, so it passes [number] again. */
    fun numberText(d: Double): String {
        if (d == kotlin.math.floor(d) && kotlin.math.abs(d) < 1e15) return d.toLong().toString()
        val raw = d.toString()
        val e = raw.indexOfAny(charArrayOf('E', 'e'))
        if (e < 0) return raw
        val sign = if (raw.startsWith("-")) "-" else ""
        val mantissa = raw.substring(sign.length, e)
        val exp = raw.substring(e + 1).toInt()
        val digits = mantissa.replace(".", "")
        val point = mantissa.indexOf('.').let { if (it < 0) mantissa.length else it } + exp
        val plain = when {
            point <= 0 -> "0." + "0".repeat(-point) + digits
            point >= digits.length -> digits + "0".repeat(point - digits.length)
            else -> digits.substring(0, point) + "." + digits.substring(point)
        }
        return sign + plain.trimStart('0').let { if (it.startsWith(".") || it.isEmpty()) "0$it" else it }
    }

    /** A real calendar day written `yyyy-MM-dd`. */
    fun isDay(text: String): Boolean {
        val m = DAY.matchEntire(text) ?: return false
        val (y, mo, d) = m.destructured.toList().map { it.toInt() }
        if (mo !in 1..12 || d < 1) return false
        val leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
        val days = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)[mo - 1]
        return d <= days
    }

    private val NUMBER = Regex("^[+-]?[0-9]+([.,][0-9]+)?$")
    private val THOUSANDS = Regex("[.,][0-9]{3}$")
    private val DAY = Regex("^([0-9]{4})-([0-9]{2})-([0-9]{2})$")
}

/** What the person has given for one question on the page. Personal, so never printed. */
sealed interface AnswerInput {
    /** Typed text, a number as typed, a day as `yyyy-MM-dd`, or the one option chosen. */
    data class Typed(val text: String) : AnswerInput { override fun toString() = "Typed(<redacted>)" }

    /** The options ticked on a `CHECKBOX` question. */
    data class Picked(val options: Set<String>) : AnswerInput { override fun toString() = "Picked(${options.size})" }
}

/** Why an answer cannot be sent yet; the page shows it under the question. */
enum class AnswerProblem { MISSING, TOO_LONG, NOT_A_NUMBER, NOT_A_DATE, NOT_AN_OPTION }
