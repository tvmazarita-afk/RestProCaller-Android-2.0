package com.restpro.caller.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.restpro.caller.RestProCallerApp
import com.restpro.caller.data.local.DeliveryState
import com.restpro.caller.data.local.DiagnosticEventEntity
import com.restpro.caller.network.ApiResult
import com.restpro.caller.network.CallIngestRequest
import com.restpro.caller.network.RemoteDeviceConfigDto
import com.restpro.caller.network.TransferIngestRequest
import com.restpro.caller.security.DeviceRemoteConfig
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * محرك المزامنة الخلفية الموحّد:
 * - يعمل عبر الشبكة المحلية (LAN / Wi-Fi) دون اشتراط وجود إنترنت خارجي (بدون NetworkType.CONNECTED
 *   الذي يؤخر العمل على شبكات المطاعم غير المتصلة بالإنترنت).
 * - يزامن إعدادات الوظائف (المكالمات / التحويلات) وأمر إلغاء الاقتران من كمبيوتر RestPro المرتبط فقط.
 * - يفرغ طابور المكالمات وطابور التحويلات بشكل منفصل تمامًا.
 * - لا يحذف أي سجل محلي إلا بعد استلام رد تأكيد صحيح مطابق للمعرّف الفريد.
 */
class CallSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as RestProCallerApp
        val outcome = SyncEngine.runFullSync(app)
        return if (outcome.needsRetry) Result.retry() else Result.success()
    }

    companion object {
        private const val UNIQUE_IMMEDIATE_WORK = "restpro_sync_immediate"
        private const val UNIQUE_PERIODIC_WORK = "restpro_sync_periodic"

        fun enqueueImmediate(context: Context) {
            val request = OneTimeWorkRequestBuilder<CallSyncWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()

            // استخدام REPLACE بدل APPEND_OR_REPLACE حتى لا يعلق الطلب الجديد خلف backoff قديم
            WorkManager.getInstance(context)
                .enqueueUniqueWork(UNIQUE_IMMEDIATE_WORK, ExistingWorkPolicy.REPLACE, request)
        }

        fun ensurePeriodicScheduled(context: Context) {
            val request = PeriodicWorkRequestBuilder<CallSyncWorker>(15, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

data class SyncOutcome(
    val connected: Boolean,
    val revoked: Boolean,
    val needsRetry: Boolean,
    val callsDelivered: Int,
    val transfersDelivered: Int,
    val lastError: String?
)

object SyncEngine {

    private fun applyRemoteConfig(app: RestProCallerApp, dto: RemoteDeviceConfigDto) {
        val current = app.keystoreManager.loadDeviceConfig()
        if (dto.configVersion >= current.configVersion) {
            app.keystoreManager.saveDeviceConfig(
                DeviceRemoteConfig(
                    callsEnabled = dto.callsEnabled,
                    transfersEnabled = dto.transfersEnabled,
                    extraTransferPackages = dto.extraTransferPackages,
                    configVersion = dto.configVersion,
                    updatedAtEpochMs = System.currentTimeMillis()
                )
            )
        }
    }

    private suspend fun logDiagnostic(app: RestProCallerApp, category: String, level: String, message: String) {
        app.database.callDao().insertDiagnostic(
            DiagnosticEventEntity(
                timestampEpochMs = System.currentTimeMillis(),
                category = category,
                level = level,
                message = message.take(400)
            )
        )
        app.database.callDao().trimDiagnostics()
    }

    suspend fun runFullSync(app: RestProCallerApp): SyncOutcome {
        val dao = app.database.callDao()
        val keystore = app.keystoreManager
        val api = app.apiClient

        val pairing = keystore.loadPairing() ?: return SyncOutcome(
            connected = false, revoked = false, needsRetry = false,
            callsDelivered = 0, transfersDelivered = 0, lastError = null
        )

        var lastError: String? = null
        var connected = false
        var callsDelivered = 0
        var transfersDelivered = 0
        var needsRetry = false

        // 1. فحص حالة الجهاز ومزامنة إعدادات الوظائف وأمر إلغاء الاقتران من الكمبيوتر المرتبط فقط
        when (val statusRes = api.fetchDeviceStatus(
            baseUrl = pairing.serverBaseUrl,
            pinnedCertSha256 = pairing.serverCertSha256Pin,
            bearerToken = pairing.deviceToken
        )) {
            is ApiResult.Success -> {
                connected = true
                val data = statusRes.data
                if (data.deviceId != pairing.deviceId || data.serverId != pairing.serverId) {
                    lastError = "هوية الكمبيوتر أو الهاتف في استجابة الحالة لا تطابق بيانات الاقتران المحفوظة."
                    keystore.setLastSyncError(lastError)
                    logDiagnostic(app, "SYNC", "ERROR", lastError)
                    return SyncOutcome(false, false, true, 0, 0, lastError)
                }
                if (data.status.equals("REVOKED", ignoreCase = true) || data.unpairCommand) {
                    keystore.clearPairingFromAuthorizedServerRevocation()
                    logDiagnostic(app, "UNPAIR", "WARN", "تم استلام أمر إلغاء اقتران موثوق من ${pairing.serverName} ومسح الاعتماد المحلي.")
                    return SyncOutcome(
                        connected = true, revoked = true, needsRetry = false,
                        callsDelivered = 0, transfersDelivered = 0, lastError = "تم إلغاء الربط من كمبيوتر RestPro"
                    )
                }
                if (!data.status.equals("ACTIVE", ignoreCase = true)) {
                    lastError = "حالة الجهاز على الكمبيوتر ليست ACTIVE: ${data.status}"
                    keystore.setLastSyncError(lastError)
                    logDiagnostic(app, "SYNC", "WARN", lastError)
                    return SyncOutcome(false, false, true, 0, 0, lastError)
                }
                data.config?.let { applyRemoteConfig(app, it) }
                keystore.setLastSuccessfulSyncMs(System.currentTimeMillis())
                keystore.setLastSyncError(null)
            }
            is ApiResult.HttpError -> {
                if (statusRes.code == 401 && statusRes.errorCode == "DEVICE_REVOKED") {
                    keystore.clearPairingFromAuthorizedServerRevocation()
                    logDiagnostic(app, "UNPAIR", "WARN", "رفض الخادم الاعتماد (401 DEVICE_REVOKED) وتم مسح بيانات الاقتران.")
                    return SyncOutcome(
                        connected = true, revoked = true, needsRetry = false,
                        callsDelivered = 0, transfersDelivered = 0, lastError = statusRes.message
                    )
                }
                lastError = "خطأ فحص الحالة (${statusRes.code}): ${statusRes.message}"
                keystore.setLastSyncError(lastError)
                logDiagnostic(app, "SYNC", "ERROR", lastError)
                return SyncOutcome(false, false, true, 0, 0, lastError)
            }
            is ApiResult.NetworkError -> {
                lastError = "تعذر الوصول للكمبيوتر: ${statusRes.message}"
                keystore.setLastSyncError(lastError)
                logDiagnostic(app, "SYNC", "WARN", lastError)
                return SyncOutcome(false, false, true, 0, 0, lastError)
            }
        }

        // محاولة جلب مسار /api/v1/devices/config إن وُجد (متوافق إذا لم يُنفّذ بعد)
        if (connected) {
            when (val cfgRes = api.fetchDeviceConfig(
                baseUrl = pairing.serverBaseUrl,
                pinnedCertSha256 = pairing.serverCertSha256Pin,
                bearerToken = pairing.deviceToken
            )) {
                is ApiResult.Success -> {
                    if (cfgRes.data.deviceId != pairing.deviceId) {
                        lastError = "معرّف الهاتف في استجابة الإعدادات لا يطابق الجهاز المقترن."
                        keystore.setLastSyncError(lastError)
                        logDiagnostic(app, "CONFIG", "ERROR", lastError)
                        return SyncOutcome(false, false, true, 0, 0, lastError)
                    }
                    if (cfgRes.data.status.equals("REVOKED", ignoreCase = true) || cfgRes.data.unpairCommand) {
                        keystore.clearPairingFromAuthorizedServerRevocation()
                        logDiagnostic(app, "UNPAIR", "WARN", "أمر إلغاء اقتران موثوق عبر مسار الإعدادات.")
                        return SyncOutcome(
                            connected = true, revoked = true, needsRetry = false,
                            callsDelivered = 0, transfersDelivered = 0, lastError = "تم إلغاء الربط من كمبيوتر RestPro"
                        )
                    }
                    if (!cfgRes.data.status.equals("ACTIVE", ignoreCase = true)) {
                        lastError = "حالة إعدادات الجهاز ليست ACTIVE: ${cfgRes.data.status}"
                        keystore.setLastSyncError(lastError)
                        logDiagnostic(app, "CONFIG", "WARN", lastError)
                        return SyncOutcome(false, false, true, 0, 0, lastError)
                    }
                    applyRemoteConfig(app, cfgRes.data.config)
                }
                is ApiResult.HttpError -> {
                    if (cfgRes.code == 401 && cfgRes.errorCode == "DEVICE_REVOKED") {
                        keystore.clearPairingFromAuthorizedServerRevocation()
                        logDiagnostic(app, "UNPAIR", "WARN", "تم إلغاء الاقتران عبر مسار الإعدادات (401 DEVICE_REVOKED).")
                        return SyncOutcome(true, true, false, 0, 0, cfgRes.message)
                    }
                    if (cfgRes.code == 401) {
                        lastError = "فشل التحقق من صلاحية الجهاز عند جلب الإعدادات: ${cfgRes.message}"
                        keystore.setLastSyncError(lastError)
                        logDiagnostic(app, "CONFIG", "ERROR", lastError)
                        return SyncOutcome(false, false, true, 0, 0, lastError)
                    }
                    lastError = "تعذر جلب إعدادات الجهاز (${cfgRes.code}): ${cfgRes.message}"
                    keystore.setLastSyncError(lastError)
                    logDiagnostic(app, "CONFIG", "WARN", lastError)
                    return SyncOutcome(false, false, true, 0, 0, lastError)
                }
                is ApiResult.NetworkError -> {
                    lastError = "تعذر جلب إعدادات الجهاز: ${cfgRes.message}"
                    keystore.setLastSyncError(lastError)
                    logDiagnostic(app, "CONFIG", "WARN", lastError)
                    return SyncOutcome(false, false, true, 0, 0, lastError)
                }
            }
        }

        // 2. تفريغ طابور المكالمات فقط إذا سمح الكمبيوتر بذلك.
        // تعطيل الوظيفة لا يمسح السجلات؛ تبقى محليًا حتى إعادة التفعيل.
        val activeConfig = keystore.loadDeviceConfig()
        if (activeConfig.callsEnabled) {
        val pendingCalls = dao.getAllPendingOrdered(pairing.serverId)
        for (item in pendingCalls) {
            val attempt = item.attemptCount + 1
            val nowMs = System.currentTimeMillis()
            dao.markAttempt(item.callId, DeliveryState.SENDING, nowMs, null)

            val res = api.sendCall(
                baseUrl = pairing.serverBaseUrl,
                pinnedCertSha256 = pairing.serverCertSha256Pin,
                bearerToken = pairing.deviceToken,
                request = CallIngestRequest(
                    callId = item.callId,
                    phoneNumber = item.phoneNumber,
                    receivedAt = Instant.ofEpochMilli(item.receivedAtEpochMs).toString(),
                    deviceId = pairing.deviceId,
                    attempt = attempt
                )
            )
            when (res) {
                is ApiResult.Success -> {
                    val ack = res.data
                    val normalizedStatus = ack.status.uppercase()
                    if (ack.callId == item.callId && (normalizedStatus == "ACCEPTED" || normalizedStatus == "DUPLICATE")) {
                        dao.deletePendingById(item.callId)
                        dao.markSummaryDelivered(
                            callId = item.callId,
                            status = if (normalizedStatus == "DUPLICATE") "DUPLICATE_CONFIRMED" else "DELIVERED",
                            ackId = ack.ackId,
                            deliveredAt = System.currentTimeMillis(),
                            attempts = attempt
                        )
                        callsDelivered += 1
                        connected = true
                        keystore.setLastSuccessfulSyncMs(System.currentTimeMillis())
                    } else {
                        val msg = "رد تأكيد مكالمة غير متطابق: callId=${ack.callId}, status=${ack.status}"
                        dao.markAttempt(item.callId, DeliveryState.FAILED_RETRYABLE, nowMs, msg)
                        dao.markSummaryError(item.callId, "PENDING", attempt, msg)
                        logDiagnostic(app, "CALL", "ERROR", msg)
                        lastError = msg
                        needsRetry = true
                    }
                }
                is ApiResult.HttpError -> {
                    if (res.code == 401 && res.errorCode == "DEVICE_REVOKED") {
                        dao.markAttempt(item.callId, DeliveryState.FAILED_AUTH_REVOKED, nowMs, res.message)
                        dao.markSummaryError(item.callId, "REVOKED", attempt, res.message)
                        keystore.clearPairingFromAuthorizedServerRevocation()
                        logDiagnostic(app, "UNPAIR", "WARN", "تم إلغاء الربط أثناء إرسال مكالمة (401 DEVICE_REVOKED).")
                        return SyncOutcome(
                            connected = true, revoked = true, needsRetry = false,
                            callsDelivered = callsDelivered, transfersDelivered = transfersDelivered, lastError = res.message
                        )
                    }
                    val msg = "رفض إرسال المكالمة (${res.code}): ${res.message}"
                    dao.markAttempt(item.callId, DeliveryState.FAILED_RETRYABLE, nowMs, msg)
                    dao.markSummaryError(item.callId, "PENDING", attempt, msg)
                    logDiagnostic(app, "CALL", "ERROR", msg)
                    lastError = msg
                    needsRetry = true
                    if (res.code == 401) {
                        keystore.setLastSyncError(lastError)
                        return SyncOutcome(true, false, true, callsDelivered, transfersDelivered, lastError)
                    }
                }
                is ApiResult.NetworkError -> {
                    val msg = "خطأ شبكة أثناء إرسال المكالمة: ${res.message}"
                    dao.markAttempt(item.callId, DeliveryState.FAILED_RETRYABLE, nowMs, msg)
                    dao.markSummaryError(item.callId, "PENDING", attempt, msg)
                    logDiagnostic(app, "CALL", "WARN", msg)
                    lastError = msg
                    needsRetry = true
                }
            }
        }

        }

        // 3. تفريغ طابور التحويلات فقط إذا سمح الكمبيوتر بذلك.
        if (activeConfig.transfersEnabled) {
        val pendingTransfers = dao.getAllPendingTransfersOrdered(pairing.serverId)
        for (item in pendingTransfers) {
            val attempt = item.attemptCount + 1
            val nowMs = System.currentTimeMillis()
            dao.markTransferAttempt(item.transferId, DeliveryState.SENDING, nowMs, null)

            val res = api.sendTransfer(
                baseUrl = pairing.serverBaseUrl,
                pinnedCertSha256 = pairing.serverCertSha256Pin,
                bearerToken = pairing.deviceToken,
                request = TransferIngestRequest(
                    transferId = item.transferId,
                    sourceApp = item.sourceApp,
                    packageName = item.packageName,
                    amount = item.amount,
                    currency = item.currency,
                    senderName = item.senderName,
                    senderPhone = item.senderPhone,
                    referenceNumber = item.referenceNumber,
                    occurredAt = Instant.ofEpochMilli(item.occurredAtEpochMs).toString(),
                    rawTitle = item.rawTitle,
                    rawText = item.rawText,
                    deviceId = pairing.deviceId,
                    attempt = attempt
                )
            )
            when (res) {
                is ApiResult.Success -> {
                    val ack = res.data
                    val normalizedStatus = ack.status.uppercase()
                    if (ack.transferId == item.transferId && (normalizedStatus == "ACCEPTED" || normalizedStatus == "DUPLICATE")) {
                        dao.deletePendingTransferById(item.transferId)
                        dao.markTransferSummaryDelivered(
                            transferId = item.transferId,
                            status = if (normalizedStatus == "DUPLICATE") "DUPLICATE_CONFIRMED" else "DELIVERED",
                            ackId = ack.ackId,
                            deliveredAt = System.currentTimeMillis(),
                            attempts = attempt
                        )
                        transfersDelivered += 1
                        connected = true
                        keystore.setLastSuccessfulSyncMs(System.currentTimeMillis())
                    } else {
                        val msg = "رد تأكيد تحويل غير متطابق: transferId=${ack.transferId}, status=${ack.status}"
                        dao.markTransferAttempt(item.transferId, DeliveryState.FAILED_RETRYABLE, nowMs, msg)
                        dao.markTransferSummaryError(item.transferId, "PENDING", attempt, msg)
                        logDiagnostic(app, "TRANSFER", "ERROR", msg)
                        lastError = msg
                        needsRetry = true
                    }
                }
                is ApiResult.HttpError -> {
                    if (res.code == 401 && res.errorCode == "DEVICE_REVOKED") {
                        dao.markTransferAttempt(item.transferId, DeliveryState.FAILED_AUTH_REVOKED, nowMs, res.message)
                        dao.markTransferSummaryError(item.transferId, "REVOKED", attempt, res.message)
                        keystore.clearPairingFromAuthorizedServerRevocation()
                        logDiagnostic(app, "UNPAIR", "WARN", "تم إلغاء الربط أثناء إرسال تحويل (401 DEVICE_REVOKED).")
                        return SyncOutcome(
                            connected = true, revoked = true, needsRetry = false,
                            callsDelivered = callsDelivered, transfersDelivered = transfersDelivered, lastError = res.message
                        )
                    }
                    val msg = "رفض إرسال التحويل (${res.code}): ${res.message}"
                    dao.markTransferAttempt(item.transferId, DeliveryState.FAILED_RETRYABLE, nowMs, msg)
                    dao.markTransferSummaryError(item.transferId, "PENDING", attempt, msg)
                    logDiagnostic(app, "TRANSFER", "ERROR", msg)
                    lastError = msg
                    needsRetry = true
                    if (res.code == 401) {
                        keystore.setLastSyncError(lastError)
                        return SyncOutcome(true, false, true, callsDelivered, transfersDelivered, lastError)
                    }
                }
                is ApiResult.NetworkError -> {
                    val msg = "خطأ شبكة أثناء إرسال التحويل: ${res.message}"
                    dao.markTransferAttempt(item.transferId, DeliveryState.FAILED_RETRYABLE, nowMs, msg)
                    dao.markTransferSummaryError(item.transferId, "PENDING", attempt, msg)
                    logDiagnostic(app, "TRANSFER", "WARN", msg)
                    lastError = msg
                    needsRetry = true
                }
            }
        }

        }

        if (lastError == null && connected) {
            keystore.setLastSyncError(null)
        } else if (lastError != null) {
            keystore.setLastSyncError(lastError)
        }

        return SyncOutcome(
            connected = connected,
            revoked = false,
            needsRetry = needsRetry ||
                (activeConfig.callsEnabled && dao.countPendingNow(pairing.serverId) > 0) ||
                (activeConfig.transfersEnabled && dao.countPendingTransfersNow(pairing.serverId) > 0),
            callsDelivered = callsDelivered,
            transfersDelivered = transfersDelivered,
            lastError = lastError
        )
    }
}
