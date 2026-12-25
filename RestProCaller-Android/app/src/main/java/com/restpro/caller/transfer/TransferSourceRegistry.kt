package com.restpro.caller.transfer

/**
 * سجل قابل للتوسيع لمصادر إشعارات التحويلات المالية المدعومة.
 * يمكن إضافة أي تطبيق أو محفظة أخرى مستقبلًا دون إعادة كتابة NotificationListenerService.
 */
enum class TransferSource(val apiCode: String, val displayNameAr: String) {
    VODAFONE_CASH("VODAFONE_CASH", "فودافون كاش"),
    INSTAPAY("INSTAPAY", "إنستاباي"),
    OTHER("OTHER", "مصدر تحويل آخر")
}

object TransferSourceRegistry {

    private val vodafonePackages = setOf(
        "com.emeint.android.myservices",
        "com.vodafone.egypt.myvodafone"
    )

    private val instaPayPackages = setOf(
        "com.egyptianbanks.instapay"
    )

    private val vodafoneKeywords = listOf(
        "vodafone cash",
        "vf-cash",
        "vf cash",
        "فودافون كاش",
        "فودافونكاش"
    )

    private val instaPayKeywords = listOf(
        "instapay",
        "انستاباي",
        "إنستاباي",
        "انستا باي",
        "إنستا باي",
        "alexbank",
        "alex bank"
    )

    private val transferIntentKeywords = listOf(
        "تم استلام",
        "استلمت",
        "لقد استقبلت تحويل",
        "استقبلت تحويل",
        "تم تحويل",
        "تحويل مبلغ",
        "تحويل وارد",
        "رصيدك",
        "مبلغ",
        "received",
        "transferred",
        "transfer",
        "credited",
        "egp",
        "جنيه",
        "ج.م"
    )

    /**
     * يحدد مصدر التحويل بدقة من اسم الحزمة أو الكلمات المفتاحية داخل عنوان/نص الإشعار.
     * يعيد null لأي إشعار لا يخص التحويلات المالية المدعومة.
     */
    fun classify(
        packageName: String,
        title: String?,
        text: String,
        extraAllowedPackages: List<String> = emptyList()
    ): TransferSource? {
        val pkg = packageName.lowercase()
        val combined = "${title.orEmpty()} $text".lowercase()

        if (vodafonePackages.contains(pkg)) return TransferSource.VODAFONE_CASH
        if (instaPayPackages.contains(pkg)) return TransferSource.INSTAPAY
        if (extraAllowedPackages.any { it.equals(packageName, ignoreCase = true) }) {
            return TransferSource.OTHER
        }

        // دعم حالات إشعارات الرسائل القصيرة (SMS) التي تحمل اسم Vodafone Cash أو InstaPay
        val looksLikeTransfer = transferIntentKeywords.any { combined.contains(it) }
        if (!looksLikeTransfer) return null

        if (vodafoneKeywords.any { combined.contains(it) }) return TransferSource.VODAFONE_CASH
        if (instaPayKeywords.any { combined.contains(it) } || (combined.contains("alexbank") && (combined.contains("تحويل لحظي") || combined.contains("استقبلت تحويل")))) return TransferSource.INSTAPAY
        return null
    }
}
