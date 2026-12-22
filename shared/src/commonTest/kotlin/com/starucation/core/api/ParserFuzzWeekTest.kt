package com.starucation.core.api

import kotlin.test.Test

class ParserFuzzWeekTest {
    private val week = """{"window":{"from":"2026-12-07","to":"2026-12-13"},"children":[
        {"id":"c1","homework":[{"id":"h1","title":"Fractions","type":"ASSIGNMENT","classId":"k1","className":"5A","subjectName":"Maths",
        "dueAt":"2026-12-09T23:00:00Z","state":"todo","late":false}],"payments":[{"id":"i1","invoiceNumber":"INV-7","description":"Term 2","currency":"CAD","status":"OVERDUE",
        "openMinor":125050,"dueDate":"2026-12-01T12:00:00Z","daysOverdue":6,"canPay":true}]}],"generatedAt":"2026-12-07T09:00:00Z"}"""

    @Test fun week() = ParserFuzz.check("family/week", week) { WeekApi(it).week("tok") }
}
