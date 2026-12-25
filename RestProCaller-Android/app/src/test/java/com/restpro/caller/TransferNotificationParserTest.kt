package com.restpro.caller

import com.restpro.caller.transfer.TransferNotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * اختبارات وحدة فعلية (JVM) لتحليل إشعارات Vodafone Cash وInstaPay ومنع التكرار.
 */
class TransferNotificationParserTest {

    @Test
    fun parsesArabicVodafoneCashNotification() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.emeint.android.myservices",
            title = "فودافون كاش",
            text = "تم استلام مبلغ ١٬٢٥٠٫٥٠ جنيه من رقم 01012345678 رقم العملية 99887766",
            occurredAtEpochMs = 1_766_500_000_000L
        )
        assertNotNull(parsed)
        assertEquals("VODAFONE_CASH", parsed?.sourceApp)
        assertEquals(1250.5, parsed?.amount ?: 0.0, 0.001)
        assertEquals("EGP", parsed?.currency)
        assertEquals("01012345678", parsed?.senderPhone)
        assertEquals("99887766", parsed?.referenceNumber)
    }

    @Test
    fun parsesEnglishInstaPayNotification() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "You received EGP 450.00 from Ahmed Hassan. Ref: IP2026122399",
            occurredAtEpochMs = 1_766_500_005_000L
        )
        assertNotNull(parsed)
        assertEquals("INSTAPAY", parsed?.sourceApp)
        assertEquals(450.0, parsed?.amount ?: 0.0, 0.001)
        assertEquals("EGP", parsed?.currency)
        assertEquals("Ahmed Hassan", parsed?.senderName)
        assertEquals("IP2026122399", parsed?.referenceNumber)
    }

    @Test
    fun parsesSmsFallbackForVodafoneCash() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "VF-Cash",
            text = "تم استلام مبلغ 300 جنيه من 01099887766",
            occurredAtEpochMs = 1_766_500_010_000L
        )
        assertNotNull(parsed)
        assertEquals("VODAFONE_CASH", parsed?.sourceApp)
        assertEquals(300.0, parsed?.amount ?: 0.0, 0.001)
        assertEquals("01099887766", parsed?.senderPhone)
    }

    @Test
    fun ignoresUnrelatedChatNotification() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.whatsapp",
            title = "أحمد",
            text = "السلام عليكم، عامل إيه؟",
            occurredAtEpochMs = 1_766_500_020_000L
        )
        assertNull(parsed)
    }

    @Test
    fun ignoresVodafonePromotionalNotification() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.emeint.android.myservices",
            title = "عرض خاص من فودافون كاش",
            text = "احصل على خصم 50 جنيه عند استخدام الخدمة اليوم",
            occurredAtEpochMs = 1_766_500_070_000L
        )
        assertNull(parsed)
    }

    @Test
    fun ignoresInstaPayAccountStatementNotification() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "Your account statement is ready. Current balance EGP 450.00",
            occurredAtEpochMs = 1_766_500_080_000L
        )
        assertNull(parsed)
    }

    @Test
    fun ignoresPromotionalNotificationFromExtraAllowedPackage() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.example.newwallet",
            title = "محفظة جديدة",
            text = "عرض ترويجي: احصل على 250 جنيه خصم اليوم",
            occurredAtEpochMs = 1_766_500_090_000L,
            extraAllowedPackages = listOf("com.example.newwallet")
        )
        assertNull(parsed)
    }

    @Test
    fun ignoresOutgoingTransferNotification() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "You transferred EGP 450.00 to Ahmed Hassan",
            occurredAtEpochMs = 1_766_500_100_000L
        )
        assertNull(parsed)
    }

    @Test
    fun generatesSameDeterministicIdForDuplicatePosting() {
        val a = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "You received EGP 100.00 from Ali. Ref: IP99999",
            occurredAtEpochMs = 1_766_500_050_100L
        )
        val b = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "You received EGP 100.00 from Ali. Ref: IP99999",
            occurredAtEpochMs = 1_766_500_050_800L
        )
        assertNotNull(a)
        assertNotNull(b)
        assertEquals(a?.transferId, b?.transferId)
    }

    @Test
    fun sameBankReferenceDeduplicatesAcrossDifferentTimeBuckets() {
        val a = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "You received EGP 100.00 from Ali. Ref: IP-777888",
            occurredAtEpochMs = 1_766_500_000_000L
        )
        val b = TransferNotificationParser.parse(
            packageName = "com.egyptianbanks.instapay",
            title = "InstaPay",
            text = "You received EGP 100.00 from Ali. Ref: IP-777888",
            occurredAtEpochMs = 1_766_501_000_000L
        )
        assertNotNull(a)
        assertNotNull(b)
        assertEquals(a?.transferId, b?.transferId)
    }

    @Test
    fun supportsFutureExtraAllowedPackage() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.example.newwallet",
            title = "محفظة جديدة",
            text = "تم استلام مبلغ 250 جنيه رقم العملية NW12345",
            occurredAtEpochMs = 1_766_500_060_000L,
            extraAllowedPackages = listOf("com.example.newwallet")
        )
        assertNotNull(parsed)
        assertEquals("OTHER", parsed?.sourceApp)
        assertEquals(250.0, parsed?.amount ?: 0.0, 0.001)
    }

    @Test
    fun parsesExactVodafoneCashIncomingTemplateAndKeepsReferenceZeros() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "VF-Cash",
            text = "تم استلام مبلغ 700 جنيه من رقم 01095776780 المسجل بإسم Ahmed A Abdelfatah على رقم محفظتك 01000121139. رصيدك الحالي: 1435.23 جنيه تاريخ العملية: 00:42 26-12-24 رقم العملية: 027194489939 تابع كل مصروفاتك من تاريخ المعاملات على أبلكيشن أنا فودافون",
            occurredAtEpochMs = 1766709720000L
        )
        assertNotNull(parsed)
        assertEquals("VODAFONE_CASH", parsed?.sourceApp)
        assertEquals(700.0, parsed?.amount ?: 0.0, 0.001)
        assertEquals("01095776780", parsed?.senderPhone)
        assertEquals("Ahmed A Abdelfatah", parsed?.senderName)
        assertEquals("027194489939", parsed?.referenceNumber)
    }

    @Test
    fun rejectsVodafoneOutgoingTransfer() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "VF-Cash",
            text = "تم تحويل 1614 جنيه لرقم 01011779932 رسوم الخدمة 1 جنيه رصيدك الحالي 369.23 جنيه تاريخ العملية 25-12-26 رقم العملية 027237703850",
            occurredAtEpochMs = 1766709720000L
        )
        assertNull(parsed)
    }

    @Test
    fun recognizesAlexbankInstantIncomingTransferSms() {
        val parsed = TransferNotificationParser.parse(
            packageName = "com.google.android.apps.messaging",
            title = "ALEXBANK",
            text = "لقد استقبلت تحويل لحظي بمبلغ 425 جنيه من أماني محمد عبدالمقصود الخولي رقم العملية 12e18201",
            occurredAtEpochMs = 1766709720000L
        )
        assertNotNull(parsed)
        assertEquals("INSTAPAY", parsed?.sourceApp)
        assertEquals(425.0, parsed?.amount ?: 0.0, 0.001)
        assertEquals("12e18201", parsed?.referenceNumber)
    }

}
