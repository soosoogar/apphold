package com.example.moneybook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptExtractionTest {
    @Test
    fun combinesPrintedBranchWithBrandAndReadsTheSeparateOrderTime() {
        val fields = extractReceipt(
            """
            [영수증]
            매장명 : 청양
            사업자명 : 테스트
            주문일시 :
            2026.12.08 16:27
            주문금액 : 18,100 카드 : 18,100
            결제금액 : 18,100
            받을금액 : 0
            롯데리아를 이용해주셔서 감사합니다.
            """.trimIndent(),
        )
        assertEquals("롯데리아 청양점", fields.merchant)
        assertEquals("2026-12-08 16:27", fields.date)
        assertEquals("18100", fields.amount)
    }

    @Test
    fun skipsOrderMetadataAndPrefersLabelledMerchantOverTheHeader() {
        assertEquals("동대문마트", extractReceipt("테스트 헤더\n상호 : 동대문마트").merchant)
        assertEquals("", extractReceipt("주문서\n주문일시 2026-12-08 16:27\n전화 1234\n주소 테스트").merchant)
        assertEquals("", extractReceipt("SUCH\n작문서\n주문일시 2026-12-08 16:27").merchant)
        assertEquals("", extractReceipt("상호 : 첫 매장\n가맹점명 : 다른 매장").merchant)
    }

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

    @Test
    fun readsPrintedWeekdayAndOrderTotal() {
        val receipt = extractReceipt(
            "테스트 매장\n2026-12-04 (금) 12:00:31\n합 계 3,091\n총 결제금액 : 3.400 원\n출력일시 2026-12-04 12:01",
        )
        assertEquals("2026-12-04 12:00", receipt.date)
        assertEquals("3400", receipt.amount)
    }

    @Test
    fun correctsCommonCharacterErrorsInPrintedOrderTotal() {
        val receipt = extractReceipt("종주분금액 :\n15.500 1\n2026/12/O3 19:01:52")
        assertEquals("2026-12-03 19:01", receipt.date)
        assertEquals("15500", receipt.amount)
    }

    @Test
    fun readsSkewCorrectedTotalWithoutInferringMissingYear() {
        val fields = extractReceipt("주문금액 19,900\n할인금액 -2,000\n배달팁 4,000\n총 결제금역 21,900\n12-03 21:34:33")
        assertEquals("21900", fields.amount)
        assertEquals("", fields.date)
    }

    @Test
    fun usesAmountDueOnTheSameLineAndIgnoresCashReceived() {
        assertEquals("3400", extractReceipt("보을금액: 3,400\n받은금액 5,000\n거스름돈 1,600").amount)
        assertEquals("", extractReceipt("보을금액:\n5,000\n받은금액 5,000").amount)
    }

    @Test
    fun prefersOrderDetailsToHeaderAndRejectsTheWrongWeekday() {
        val fields = extractReceipt(
            "주문일시 2026.12,05 (토) 11:59:05\n주무일시 : 2006-12-05 (토) 1:58:54\n" +
                "추무일시 : 2026-12-05 (토) 11:58:54\n출력일시 2026.12.05 11:59:04\n수량 1",
        )
        assertEquals("2026-12-05 11:58", fields.date)
        assertEquals("", fields.amount)
    }

    @Test
    fun readsInlineCardApprovalWithoutCumulativeAmount() {
        val postedAt = java.time.Instant.parse("2026-12-07T03:30:00Z").toEpochMilli()
        val cardText = "KB국민카드1234승인 홍*동님 5,500원 일시불 12/07 10:48 테스트 매장 누적 99,000원"
        val row = requireNotNull(parseCardNotification("test", cardText, postedAt))
        assertEquals("테스트 매장", row.merchant)
        assertEquals("2026-12-07 10:48", row.date)
        assertEquals(5500L, row.amount)
        assertNull(parseCardNotification("test", cardText.replace("승인", "승인취소"), postedAt))
    }

    @Test
    fun readsShinhanApprovalWithParenthesizedInstallment() {
        val postedAt = java.time.Instant.parse("2026-12-07T03:30:00Z").toEpochMilli()
        val cardText = "[Web발신] 신한카드(1234)승인 홍*동님 7,100원(일시불)12/07 11:02 테스트 카페 누적105,100원"
        val row = requireNotNull(parseCardNotification("test", cardText, postedAt))
        assertEquals("테스트 카페", row.merchant)
        assertEquals("2026-12-07 11:02", row.date)
        assertEquals(7100L, row.amount)
    }
}
