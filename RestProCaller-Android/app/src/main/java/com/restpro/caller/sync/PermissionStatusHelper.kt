package com.restpro.caller.sync

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import com.restpro.caller.service.RestProTransferNotificationService

data class PermissionHealth(
    val hasCallScreeningRole: Boolean,
    val hasNotificationAccess: Boolean,
    val isBatteryUnrestricted: Boolean
) {
    fun missingForConfig(callsEnabled: Boolean, transfersEnabled: Boolean): List<String> {
        val missing = mutableListOf<String>()
        if (callsEnabled && !hasCallScreeningRole) {
            missing.add("دور تصفية المكالمات (Call Screening Role)")
        }
        if (transfersEnabled && !hasNotificationAccess) {
            missing.add("صلاحية الوصول للإشعارات (Notification Access)")
        }
        return missing
    }
}

object PermissionStatusHelper {

    fun check(context: Context): PermissionHealth {
        val roleManager = context.getSystemService(RoleManager::class.java)
        val hasScreening = roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val expectedComponent = ComponentName(context, RestProTransferNotificationService::class.java)
        val hasNotifAccess = enabledListeners.contains(expectedComponent.flattenToString()) ||
            enabledListeners.contains(expectedComponent.flattenToShortString())

        val powerManager = context.getSystemService(PowerManager::class.java)
        val unrestricted = powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true

        return PermissionHealth(
            hasCallScreeningRole = hasScreening,
            hasNotificationAccess = hasNotifAccess,
            isBatteryUnrestricted = unrestricted
        )
    }
}
