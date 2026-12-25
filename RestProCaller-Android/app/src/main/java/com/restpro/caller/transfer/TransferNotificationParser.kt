package com.restpro.caller.transfer

import java.security.MessageDigest

data class ParsedTransferNotification(
    val transferId: String,
    val sourceApp: String,
    val packageName: String,
    val amount: Double?,
    val currency: String?,
    val senderName: String?,
    val senderPhone: String?,
    val referenceNumber: String?,
    val occurredAtEpochMs: Long,
    val rawTitle: String?,
    val rawText: String
)

/**
 * محلل إشعارات التحويلات المالية (Vodafone Cash وInstaPay).
 * مهمته فقط استخراج البيانات المتاحة كما هي دون أي محاولة لمطابقة التحويلات مع الأوردرات.
 */
object TransferNotificationParser {

    private val arabicDigitsMap = mapOf(
        '٠' to '0', '١' to '1', '٢' to '2', '٣' to '3', '٤' to '4',
        '٥' to '5', '٦' to '6', '٧' to '7', '٨' to '8', '٩' to '9',
        '٫' to '.', '٬' to ','
    )

    private val amountPatterns = listOf(
        Regex("""(?:مبلغ|amount|received|credited|استلمت|تم استلام|تم ايداع|تم إيداع|وصلتك)\s*[:\-]?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(?:جنيه|ج\.?م|egp|le)?""", RegexOption.IGNORE_CASE),
        Regex("""([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(?:جنيه\s*مصري|جنيه|ج\.?م|egp|l\.e\.?|le)""", RegexOption.IGNORE_CASE),
        Regex("""(?:egp|le|l\.e\.?)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
    )

    private val phonePattern = Regex("""(?<!\d)((?:\+?20)?0?1[0125][0-9]{8})(?!\d)""")

    private val referencePatterns = listOf(
        Regex("""(?:رقم العملية|رقم المرجع|المرجع|مرجع|reference|ref\.?|txn|transaction\s*id|id)\s*[:#\-]?\s*([A-Z0-9\-]{5,32})""", RegexOption.IGNORE_CASE)
    )

    private val senderNamePatterns = listOf(
        Regex("""المسجل\s+بإسم\s+([^\n.،]+?)\s+على\s+رقم\s+محفظتك""", RegexOption.IGNORE_CASE),
        Regex("""(?:من\s+السيد/ة|من\s+السيد|من|from)\s+([^\d\n,;:.،]{3,50}?)(?=\s+(?:رقم\s+العملية|رقم\s+المرجع|مرجع|reference|ref\b)|$)""", RegexOption.IGNORE_CASE)
    )

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(arabicDigitsMap[ch] ?: ch)
        }
        return sb.toString()
    }

    /**
     * معرّف حتمي فريد لمنع تسجيل نفس الإشعار مرتين إذا أعاد Android نشره أو أُعيد إرساله.
     */
    fun computeDeterministicTransferId(
        packageName: String,
        occurredAtEpochMs: Long,
        rawTitle: String?,
        rawText: String,
        referenceNumber: String? = null
    ): String {
        // المرجع البنكي هو أفضل مفتاح لمنع التكرار حتى لو أعاد التطبيق نشر الإشعار بعد مدة.
        // عند غياب المرجع نستخدم نافذة خمس دقائق مع النص الأصلي.
        val stableReference = referenceNumber?.trim()?.takeIf { it.isNotBlank() }
        val bucketMs = (occurredAtEpochMs / 300_000L)
        val input = if (stableReference != null) {
            "$packageName|REF|${stableReference.uppercase()}"
        } else {
            "$packageName|$bucketMs|${rawTitle.orEmpty().trim()}|${rawText.trim()}"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return "trf-" + digest.take(16).joinToString("") { "%02x".format(it) }
    }

    fun parse(
        packageName: String,
        title: String?,
        text: String,
        occurredAtEpochMs: Long,
        extraAllowedPackages: List<String> = emptyList()
    ): ParsedTransferNotification? {
        val cleanedText = text.trim()
        if (cleanedText.isBlank()) return null

        val source = TransferSourceRegistry.classify(
            packageName = packageName,
            title = title,
            text = cleanedText,
            extraAllowedPackages = extraAllowedPackages
        ) ?: return null

        val combinedRaw = listOfNotNull(title?.takeIf { it.isNotBlank() }, cleanedText).joinToString(" ")
        val normalized = normalizeDigits(combinedRaw)

        val incomingTransferPattern = Regex(
            """(تم\s*استلام|استلمت|تم\s*ايداع|تم\s*إيداع|وصلتك|لقد\s*استقبلت\s*تحويل|استقبلت\s*تحويل|received|credited|money\s+received|incoming\s+transfer|transfer\s+received)""",
            RegexOption.IGNORE_CASE
        )
        if (!incomingTransferPattern.containsMatchIn(normalized)) return null
        val outgoingPattern = Regex("""(تم\s*تحويل|قمت\s*بالتحويل|حولت\s*مبلغ|you\s+transferred|sent\s+to)""", RegexOption.IGNORE_CASE)
        if (outgoingPattern.containsMatchIn(normalized)) return null

        val amount = extractAmount(normalized) ?: return null
        if (amount <= 0.0) return null
        val currency = if (
            normalized.contains("egp", ignoreCase = true) ||
            normalized.contains("جنيه") ||
            normalized.contains("ج.م") ||
            Regex("\\bLE\\b", RegexOption.IGNORE_CASE).containsMatchIn(normalized)
        ) "EGP" else null

        val senderPhone = phonePattern.find(normalized)?.groupValues?.getOrNull(1)
        val referenceNumber = referencePatterns.firstNotNullOfOrNull { pattern ->
            pattern.find(normalized)?.groupValues?.getOrNull(1)?.trim()
        }
        val senderName = extractSenderName(normalized)

        val transferId = computeDeterministicTransferId(
            packageName = packageName,
            occurredAtEpochMs = occurredAtEpochMs,
            rawTitle = title,
            rawText = cleanedText,
            referenceNumber = referenceNumber
        )

        return ParsedTransferNotification(
            transferId = transferId,
            sourceApp = source.apiCode,
            packageName = packageName,
            amount = amount,
            currency = currency,
            senderName = senderName,
            senderPhone = senderPhone,
            referenceNumber = referenceNumber,
            occurredAtEpochMs = occurredAtEpochMs,
            rawTitle = title?.trim()?.ifBlank { null },
            rawText = cleanedText
        )
    }

    private fun extractAmount(normalized: String): Double? {
        for (pattern in amountPatterns) {
            val raw = pattern.find(normalized)?.groupValues?.getOrNull(1) ?: continue
            val value = raw.replace(",", "").toDoubleOrNull()
            if (value != null && value > 0.0) return value
        }
        return null
    }

    private val ignoredSenderLabels = setOf(
        "رقم", "الرقم", "هاتف", "حساب", "محفظة", "فودافون كاش", "instapay", "انستاباي", "إنستاباي", "wallet", "account", "number"
    )

    private fun extractSenderName(normalized: String): String? {
        for (pattern in senderNamePatterns) {
            val candidate = pattern.find(normalized)?.groupValues?.getOrNull(1)?.trim() ?: continue
            val cleaned = candidate
                .removePrefix("حساب ")
                .removePrefix("محفظة ")
                .removePrefix("رقم ")
                .trim()
            if (cleaned.length in 2..45 && ignoredSenderLabels.none { it.equals(cleaned, ignoreCase = true) }) {
                return cleaned
            }
        }
        return null
    }
}
