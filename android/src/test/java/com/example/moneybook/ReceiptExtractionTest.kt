package com.example.moneybook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptExtractionTest {
    @Test
    fun readsFinalTotalAndExplicitCashPayment() {
        val fields = extractReceipt(
            """
            모아상점
            2026-12-06 10:30
            소계 5,000원
            부가세 500원
            최종 결제금액 5,500원
            현금 결제
            거스름돈 4,500원
            """.trimIndent()
        )
        assertEquals(ReceiptFields("모아상점", "2026-12-06 10:30", "5500", "CASH"), fields)
    }

    @Test
    fun ambiguousFieldsRequireReview() {
        assertNull(extractReceipt("현금영수증 발급").hint)
        assertNull(extractReceipt("현금 결제\n카드 결제").hint)
        assertEquals("", extractReceipt("총액 5,000원\n합계 6,000원").amount)
        assertEquals("", extractReceipt("2026-02-30 10:30").date)
    }
}
