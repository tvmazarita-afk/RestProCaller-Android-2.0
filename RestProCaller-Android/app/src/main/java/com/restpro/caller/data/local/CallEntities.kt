package com.restpro.caller.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

enum class DeliveryState {
    PENDING,
    SENDING,
    FAILED_RETRYABLE,
    FAILED_AUTH_REVOKED
}

/**
 * طابور المكالمات غير المؤكدة محليًا (منفصل تمامًا عن طابور التحويلات).
 * لا يوجد أي حد ثابت لعدد المكالمات؛ تبقى المكالمة محفوظة حتى يؤكد الكمبيوتر استلامها بنفس callId.
 */
@Entity(tableName = "pending_call_queue")
data class PendingCallEntity(
    @PrimaryKey
    val callId: String,
    val phoneNumber: String,
    val receivedAtEpochMs: Long,
    val deviceId: String,
    @ColumnInfo(defaultValue = "''")
    val serverId: String = "",
    val deliveryState: DeliveryState = DeliveryState.PENDING,
    val attemptCount: Int = 0,
    val lastAttemptAtEpochMs: Long? = null,
    val lastError: String? = null
)

/**
 * ملخص حالة تسليم المكالمات للتشخيص الداخلي فقط.
 */
@Entity(tableName = "delivery_summary_log")
data class DeliverySummaryEntity(
    @PrimaryKey
    val callId: String,
    val maskedOrDisplayNumber: String,
    val receivedAtEpochMs: Long,
    val status: String, // "PENDING" | "DELIVERED" | "DUPLICATE_CONFIRMED" | "REVOKED"
    val attemptCount: Int,
    val serverAckId: String? = null,
    val deliveredAtEpochMs: Long? = null,
    val lastError: String? = null
)

/**
 * طابور إشعارات التحويلات المالية غير المؤكدة محليًا (منفصل تمامًا عن طابور المكالمات).
 * لا يحاول التطبيق مطابقة التحويلات مع الأوردرات؛ يرسل البيانات كما استُخرجت فقط.
 */
@Entity(tableName = "pending_transfer_queue")
data class PendingTransferEntity(
    @PrimaryKey
    val transferId: String,
    val sourceApp: String, // "VODAFONE_CASH" | "INSTAPAY" | "OTHER"
    val packageName: String,
    val amount: Double?,
    val currency: String?,
    val senderName: String?,
    val senderPhone: String?,
    val referenceNumber: String?,
    val occurredAtEpochMs: Long,
    val rawTitle: String?,
    val rawText: String,
    val deviceId: String,
    @ColumnInfo(defaultValue = "''")
    val serverId: String = "",
    val deliveryState: DeliveryState = DeliveryState.PENDING,
    val attemptCount: Int = 0,
    val lastAttemptAtEpochMs: Long? = null,
    val lastError: String? = null
)

/**
 * ملخص حالة تسليم التحويلات المالية للتشخيص الداخلي فقط.
 */
@Entity(tableName = "transfer_summary_log")
data class TransferSummaryEntity(
    @PrimaryKey
    val transferId: String,
    val sourceApp: String,
    val amount: Double?,
    val currency: String?,
    val occurredAtEpochMs: Long,
    val status: String, // "PENDING" | "DELIVERED" | "DUPLICATE_CONFIRMED" | "REVOKED"
    val attemptCount: Int,
    val serverAckId: String? = null,
    val deliveredAtEpochMs: Long? = null,
    val lastError: String? = null
)

/**
 * سجل تشخيص محلي لأسباب فشل الالتقاط أو الإرسال أو أخطاء TLS/HTTP.
 */
@Entity(tableName = "diagnostic_events")
data class DiagnosticEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestampEpochMs: Long,
    val category: String, // "CALL" | "TRANSFER" | "SYNC" | "CONFIG" | "UNPAIR"
    val level: String, // "INFO" | "WARN" | "ERROR"
    val message: String
)
