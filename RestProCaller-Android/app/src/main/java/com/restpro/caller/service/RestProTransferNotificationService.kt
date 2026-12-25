package com.restpro.caller.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.restpro.caller.RestProCallerApp
import com.restpro.caller.data.local.DiagnosticEventEntity
import com.restpro.caller.data.local.PendingTransferEntity
import com.restpro.caller.data.local.TransferSummaryEntity
import com.restpro.caller.sync.CallSyncWorker
import com.restpro.caller.transfer.TransferNotificationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * خدمة Notification Listener الرسمية لالتقاط إشعارات التحويلات المالية
 * (Vodafone Cash وInstaPay وأي تطبيقات تُضاف لاحقًا عبر السجل أو إعدادات الكمبيوتر).
 *
 * الضمانات:
 * - تحترم إعداد transfersEnabled القادم من RestPro Desktop.
 * - لا تقرأ أو تحفظ الإشعارات العادية خارج مصادر التحويلات المحددة.
 * - لا تحاول مطابقة التحويلات مع الأوردرات؛ ترسل البيانات كما استُخرجت فقط.
 */
class RestProTransferNotificationService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        val app = applicationContext as? RestProCallerApp ?: return

        val pairing = app.keystoreManager.loadPairing() ?: return
        val config = app.keystoreManager.loadDeviceConfig()
        if (!config.transfersEnabled) return

        val packageName = sbn.packageName ?: return
        val extras = sbn.notification?.extras ?: return

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val standardText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val fullText = listOfNotNull(bigText?.takeIf { it.isNotBlank() }, standardText?.takeIf { it.isNotBlank() })
            .distinct()
            .joinToString("\n")
            .trim()

        val notificationText = fullText.ifBlank { title.orEmpty() }
        if (notificationText.isBlank()) return

        val parsed = TransferNotificationParser.parse(
            packageName = packageName,
            title = title,
            text = notificationText,
            occurredAtEpochMs = sbn.postTime,
            extraAllowedPackages = config.extraTransferPackages
        ) ?: return

        val deviceId = app.keystoreManager.getOrCreateDeviceId()

        scope.launch {
            val insertedRow = app.database.callDao().insertPendingTransfer(
                PendingTransferEntity(
                    transferId = parsed.transferId,
                    sourceApp = parsed.sourceApp,
                    packageName = parsed.packageName,
                    amount = parsed.amount,
                    currency = parsed.currency,
                    senderName = parsed.senderName,
                    senderPhone = parsed.senderPhone,
                    referenceNumber = parsed.referenceNumber,
                    occurredAtEpochMs = parsed.occurredAtEpochMs,
                    rawTitle = parsed.rawTitle,
                    rawText = parsed.rawText,
                    deviceId = deviceId,
                    serverId = pairing.serverId
                )
            )
            if (insertedRow == -1L) {
                // إشعار مكرر حُفظ سابقًا بنفس transferId الحتمي
                return@launch
            }

            app.database.callDao().upsertTransferSummary(
                TransferSummaryEntity(
                    transferId = parsed.transferId,
                    sourceApp = parsed.sourceApp,
                    amount = parsed.amount,
                    currency = parsed.currency,
                    occurredAtEpochMs = parsed.occurredAtEpochMs,
                    status = "PENDING",
                    attemptCount = 0
                )
            )

            app.database.callDao().insertDiagnostic(
                DiagnosticEventEntity(
                    timestampEpochMs = System.currentTimeMillis(),
                    category = "TRANSFER",
                    level = "INFO",
                    message = "تم التقاط إشعار تحويل من ${parsed.sourceApp} وحفظه محليًا (${parsed.transferId})"
                )
            )

            CallSyncWorker.enqueueImmediate(applicationContext)
        }
    }
}
