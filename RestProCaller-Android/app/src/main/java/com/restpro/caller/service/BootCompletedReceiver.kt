package com.restpro.caller.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.restpro.caller.sync.CallSyncWorker

/**
 * يستأنف إرسال جميع المكالمات المعلقة في Room فور إعادة تشغيل الهاتف أو تحديث التطبيق.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            CallSyncWorker.ensurePeriodicScheduled(context)
            CallSyncWorker.enqueueImmediate(context)
        }
    }
}
