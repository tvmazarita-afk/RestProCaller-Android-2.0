package com.restpro.caller.service

import android.net.Uri
import android.telecom.Call
import android.telecom.CallScreeningService
import com.restpro.caller.RestProCallerApp
import com.restpro.caller.data.local.DeliverySummaryEntity
import com.restpro.caller.data.local.DiagnosticEventEntity
import com.restpro.caller.data.local.PendingCallEntity
import com.restpro.caller.sync.CallSyncWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * خدمة التقاط أرقام المكالمات الواردة الرسمية من Android.
 *
 * الضمانات الإلزامية:
 * 1. التطبيق لا يصبح تطبيق الهاتف الافتراضي (لا ROLE_DIALER ولا InCallService).
 * 2. لا يرد على المكالمات ولا يرفضها ولا ينهيها ولا يكتمها.
 * 3. يحترم إعداد callsEnabled المرسل من RestPro Desktop.
 * 4. يحفظ المكالمة محليًا أولًا بمعرّف فريد UUID داخل مهلة قصيرة آمنة قبل respondToCall.
 * 5. يسجل أي مشكلة في استخراج الرقم داخل جدول التشخيص لمعرفة السبب الفعلي.
 */
class RestProCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        try {
            if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
                return
            }

            val app = applicationContext as RestProCallerApp
            val pairing = app.keystoreManager.loadPairing() ?: return
            val config = app.keystoreManager.loadDeviceConfig()
            if (!config.callsEnabled) {
                return
            }

            val rawNumber = extractPhoneNumber(callDetails)
            if (rawNumber.isBlank()) {
                runBlocking(Dispatchers.IO) {
                    withTimeoutOrNull(800L) {
                        app.database.callDao().insertDiagnostic(
                            DiagnosticEventEntity(
                                timestampEpochMs = System.currentTimeMillis(),
                                category = "CALL",
                                level = "WARN",
                                message = "تم رصد مكالمة واردة لكن رقم المتصل غير متاح (مخفي أو خاص)."
                            )
                        )
                    }
                }
                return
            }

            val callId = UUID.randomUUID().toString()
            val nowMs = System.currentTimeMillis()
            val deviceId = app.keystoreManager.getOrCreateDeviceId()

            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(1500L) {
                    app.database.callDao().insertPending(
                        PendingCallEntity(
                            callId = callId,
                            phoneNumber = rawNumber,
                            receivedAtEpochMs = nowMs,
                            deviceId = deviceId,
                            serverId = pairing.serverId
                        )
                    )
                    app.database.callDao().upsertSummary(
                        DeliverySummaryEntity(
                            callId = callId,
                            maskedOrDisplayNumber = rawNumber,
                            receivedAtEpochMs = nowMs,
                            status = "PENDING",
                            attemptCount = 0
                        )
                    )
                    app.database.callDao().insertDiagnostic(
                        DiagnosticEventEntity(
                            timestampEpochMs = nowMs,
                            category = "CALL",
                            level = "INFO",
                            message = "تم التقاط مكالمة واردة وحفظها محليًا ($callId)"
                        )
                    )
                }
            }

            CallSyncWorker.enqueueImmediate(applicationContext)
        } finally {
            // عدم التدخل في المكالمة في جميع الحالات
            respondToCall(callDetails, CallResponse.Builder().build())
        }
    }

    private fun extractPhoneNumber(callDetails: Call.Details): String {
        val handlePart = callDetails.handle?.schemeSpecificPart?.let { Uri.decode(it) }?.trim().orEmpty()
        if (handlePart.isNotBlank()) return handlePart

        val gatewayPart = callDetails.gatewayInfo?.originalAddress?.schemeSpecificPart
            ?.let { Uri.decode(it) }?.trim().orEmpty()
        if (gatewayPart.isNotBlank()) return gatewayPart

        return ""
    }
}
