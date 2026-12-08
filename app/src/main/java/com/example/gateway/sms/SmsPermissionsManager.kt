package com.example.gateway.sms

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

data class SmsPermissionState(
    val hasSendSms: Boolean,
    val hasReceiveSms: Boolean,
    val hasReadPhoneState: Boolean,
    val hasPostNotifications: Boolean,
    val missingPermissions: List<String>
) {
    val canSendSms: Boolean get() = hasSendSms
    val canReceiveSms: Boolean get() = hasReceiveSms
    val canAccessCellularMessagingStack: Boolean
        get() = hasSendSms && hasReceiveSms && hasReadPhoneState
    val allGatewayPermissionsGranted: Boolean
        get() = canAccessCellularMessagingStack && hasPostNotifications
}

/**
 * Runtime permission manager utility for Android cellular SMS sending, receiving,
 * and SIM/Telephony access across Compose and Activity callers.
 */
class SmsPermissionsManager(
    private val context: Context
) {
    companion object {
        const val REQUEST_CODE_SMS_PERMISSIONS = 4102

        val CORE_SMS_PERMISSIONS: List<String> = listOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS
        )

        val CELLULAR_MESSAGING_PERMISSIONS: List<String> = listOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_PHONE_STATE
        )

        fun requiredGatewayPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> {
            return buildList {
                addAll(CELLULAR_MESSAGING_PERMISSIONS)
                if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
        }

        fun evaluatePermissionState(
            sendSmsGranted: Boolean,
            receiveSmsGranted: Boolean,
            readPhoneStateGranted: Boolean,
            notificationsGranted: Boolean,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): SmsPermissionState {
            val effectiveNotifGranted = if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                notificationsGranted
            } else {
                true
            }
            val missing = buildList {
                if (!sendSmsGranted) add(Manifest.permission.SEND_SMS)
                if (!receiveSmsGranted) add(Manifest.permission.RECEIVE_SMS)
                if (!readPhoneStateGranted) add(Manifest.permission.READ_PHONE_STATE)
                if (!effectiveNotifGranted && sdkInt >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            return SmsPermissionState(
                hasSendSms = sendSmsGranted,
                hasReceiveSms = receiveSmsGranted,
                hasReadPhoneState = readPhoneStateGranted,
                hasPostNotifications = effectiveNotifGranted,
                missingPermissions = missing
            )
        }

        fun formatMissingSummary(state: SmsPermissionState): String {
            if (state.missingPermissions.isEmpty()) return "All cellular SMS permissions granted"
            return "Missing permissions: " + state.missingPermissions.joinToString(", ") {
                it.substringAfterLast('.')
            }
        }
    }

    fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun hasSendSmsPermission(): Boolean = hasPermission(Manifest.permission.SEND_SMS)

    fun hasReceiveSmsPermission(): Boolean = hasPermission(Manifest.permission.RECEIVE_SMS)

    fun hasReadPhoneStatePermission(): Boolean = hasPermission(Manifest.permission.READ_PHONE_STATE)

    fun canAccessCellularMessagingStack(): Boolean {
        return hasSendSmsPermission() && hasReceiveSmsPermission() && hasReadPhoneStatePermission()
    }

    fun getPermissionState(): SmsPermissionState {
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        return evaluatePermissionState(
            sendSmsGranted = hasSendSmsPermission(),
            receiveSmsGranted = hasReceiveSmsPermission(),
            readPhoneStateGranted = hasReadPhoneStatePermission(),
            notificationsGranted = hasNotif
        )
    }

    fun getMissingPermissions(includeNotifications: Boolean = true): Array<String> {
        val state = getPermissionState()
        return state.missingPermissions
            .filter { includeNotifications || it != Manifest.permission.POST_NOTIFICATIONS }
            .toTypedArray()
    }

    fun shouldShowSmsRationale(activity: Activity): Boolean {
        return CELLULAR_MESSAGING_PERMISSIONS.any { permission ->
            !hasPermission(permission) &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        }
    }

    fun requestMissingPermissions(
        activity: Activity,
        requestCode: Int = REQUEST_CODE_SMS_PERMISSIONS,
        includeNotifications: Boolean = true
    ): Boolean {
        val missing = getMissingPermissions(includeNotifications = includeNotifications)
        if (missing.isEmpty()) return false
        ActivityCompat.requestPermissions(activity, missing, requestCode)
        return true
    }

    fun isRequestGranted(grantResults: IntArray): Boolean {
        return grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
    }

    fun buildAppSettingsIntent(): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
