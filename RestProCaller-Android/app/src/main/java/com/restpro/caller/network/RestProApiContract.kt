package com.restpro.caller.network

import kotlinx.serialization.Serializable

/**
 * عقود البيانات الرسمية للتكامل مع برنامج RestPro Desktop داخل الشبكة المحلية.
 * جميع المسارات تعمل حصريًا فوق HTTPS/TLS 1.2+ دون اشتراط إنترنت خارجي.
 */

@Serializable
data class HealthResponse(
    val status: String,
    val serverId: String,
    val serverName: String,
    val protocolVersion: String = "2.0",
    val certFingerprintSha256: String,
    val acceptsNewCalls: Boolean = true
)

@Serializable
data class PairingInitiateRequest(
    val pairingCode: String,
    val deviceId: String,
    val deviceName: String,
    val deviceModel: String,
    val appVersion: String
)

@Serializable
data class PairingInitiateResponse(
    val pairingSessionId: String,
    val verificationCode: String,
    val expiresAt: String,
    val serverId: String,
    val serverName: String,
    val certFingerprintSha256: String
)

@Serializable
data class PairingConfirmRequest(
    val pairingSessionId: String,
    val deviceId: String,
    val verificationCode: String,
    val approved: Boolean
)

@Serializable
data class PairingStatusResponse(
    val pairingSessionId: String,
    val status: String, // "AWAITING_CONFIRMATION" | "APPROVED" | "REJECTED" | "EXPIRED"
    val phoneConfirmed: Boolean,
    val pcConfirmed: Boolean,
    val deviceId: String? = null,
    val deviceToken: String? = null,
    val serverId: String? = null,
    val serverName: String? = null,
    val config: RemoteDeviceConfigDto? = null
)

@Serializable
data class CallIngestRequest(
    val callId: String,
    val phoneNumber: String,
    val receivedAt: String, // ISO-8601 UTC
    val deviceId: String,
    val attempt: Int
)

/**
 * استجابة تأكيد استلام المكالمة — جعلنا ackId و recordedAt اختياريين لمنع تعليق الطابور
 * بسبب اختلاف طفيف في الحقول الإضافية، مع التحقق الصارم من callId و status.
 */
@Serializable
data class CallIngestResponse(
    val callId: String,
    val status: String, // "ACCEPTED" | "DUPLICATE"
    val ackId: String? = null,
    val recordedAt: String? = null
)

@Serializable
data class TransferIngestRequest(
    val transferId: String,
    val sourceApp: String, // "VODAFONE_CASH" | "INSTAPAY" | "OTHER"
    val packageName: String,
    val amount: Double? = null,
    val currency: String? = null,
    val senderName: String? = null,
    val senderPhone: String? = null,
    val referenceNumber: String? = null,
    val occurredAt: String, // ISO-8601 UTC
    val rawTitle: String? = null,
    val rawText: String,
    val deviceId: String,
    val attempt: Int
)

@Serializable
data class TransferIngestResponse(
    val transferId: String,
    val status: String, // "ACCEPTED" | "DUPLICATE"
    val ackId: String? = null,
    val recordedAt: String? = null
)

/**
 * إعدادات الوظائف التي يرسلها RestPro Desktop للتحكم في عمل كل هاتف.
 * يدعم 4 أوضاع مستقلة:
 * 1) callsEnabled=true,  transfersEnabled=false  (المكالمات فقط)
 * 2) callsEnabled=false, transfersEnabled=true   (التحويلات فقط)
 * 3) callsEnabled=true,  transfersEnabled=true   (المكالمات والتحويلات معًا)
 * 4) callsEnabled=false, transfersEnabled=false  (إيقاف الوظيفتين)
 */
@Serializable
data class RemoteDeviceConfigDto(
    val callsEnabled: Boolean = false,
    val transfersEnabled: Boolean = false,
    val extraTransferPackages: List<String> = emptyList(),
    val configVersion: Long = 0L,
    val updatedAt: String? = null
)

@Serializable
data class DeviceMeResponse(
    val deviceId: String,
    val deviceName: String,
    val serverId: String,
    val serverName: String,
    val status: String, // "ACTIVE" | "REVOKED"
    val unpairCommand: Boolean = false,
    val config: RemoteDeviceConfigDto? = null
)

@Serializable
data class DeviceConfigResponse(
    val deviceId: String,
    val status: String = "ACTIVE", // "ACTIVE" | "REVOKED"
    val unpairCommand: Boolean = false,
    val config: RemoteDeviceConfigDto
)

@Serializable
data class ApiErrorResponse(
    val error: String = "UNKNOWN",
    val message: String = ""
)
