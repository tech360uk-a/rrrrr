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
    val canSendAndReceiveSms: Boolean get() = hasSendSms && hasReceiveSms
    val canAccessCellularMessagingStack: Boolean
        get() = hasSendSms && hasReceiveSms && hasReadPhoneState
    val allGatewayPermissionsGranted: Boolean
        get() = canAccessCellularMessagingStack && hasPostNotifications
}

sealed class SmsAccessCheckResult {
    data object Granted : SmsAccessCheckResult()
    data class Denied(
        val missingPermissions: List<String>,
        val reason: String
    ) : SmsAccessCheckResult()
}

/**
 * Clean verification interface for background services and dispatchers to confirm
 * cellular SMS permissions before attempting to send or process messages.
 */
interface SmsPermissionChecker {
    fun hasSendSmsAccess(): Boolean
    fun hasReceiveSmsAccess(): Boolean
    fun canSendAndReceiveSms(): Boolean
    fun verifyAccessBeforeSend(): SmsAccessCheckResult
    fun verifyFullSmsAccess(): SmsAccessCheckResult
    fun getPermissionState(): SmsPermissionState
}

/**
 * Utility class handling runtime permission checks and requests for SEND_SMS and RECEIVE_SMS
 * (plus SIM/Telephony and notification permissions for the background SMS gateway service).
 */
class PermissionManager(
    private val context: Context
) : SmsPermissionChecker {

    companion object {
        const val REQUEST_CODE_SMS_PERMISSIONS = 4102

        val CORE_SMS_PERMISSIONS: Array<String> = arrayOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS
        )

        val CELLULAR_MESSAGING_PERMISSIONS: List<String> = listOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_PHONE_STATE
        )

        fun requiredSmsSendReceivePermissions(): Array<String> = CORE_SMS_PERMISSIONS.copyOf()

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

        fun verifyBeforeSendFromState(state: SmsPermissionState): SmsAccessCheckResult {
            return if (state.hasSendSms) {
                SmsAccessCheckResult.Granted
            } else {
                SmsAccessCheckResult.Denied(
                    missingPermissions = listOf(Manifest.permission.SEND_SMS),
                    reason = "SEND_SMS permission is required before dispatching cellular SMS."
                )
            }
        }

        fun verifyFullSmsFromState(state: SmsPermissionState): SmsAccessCheckResult {
            val missingCore = buildList {
                if (!state.hasSendSms) add(Manifest.permission.SEND_SMS)
                if (!state.hasReceiveSms) add(Manifest.permission.RECEIVE_SMS)
            }
            return if (missingCore.isEmpty()) {
                SmsAccessCheckResult.Granted
            } else {
                SmsAccessCheckResult.Denied(
                    missingPermissions = missingCore,
                    reason = "Missing runtime SMS permission(s): ${missingCore.joinToString { it.substringAfterLast('.') }}"
                )
            }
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

    override fun hasSendSmsAccess(): Boolean = hasPermission(Manifest.permission.SEND_SMS)

    override fun hasReceiveSmsAccess(): Boolean = hasPermission(Manifest.permission.RECEIVE_SMS)

    fun hasReadPhoneStateAccess(): Boolean = hasPermission(Manifest.permission.READ_PHONE_STATE)

    override fun canSendAndReceiveSms(): Boolean = hasSendSmsAccess() && hasReceiveSmsAccess()

    fun canAccessCellularMessagingStack(): Boolean {
        return hasSendSmsAccess() && hasReceiveSmsAccess() && hasReadPhoneStateAccess()
    }

    override fun verifyAccessBeforeSend(): SmsAccessCheckResult {
        return verifyBeforeSendFromState(getPermissionState())
    }

    override fun verifyFullSmsAccess(): SmsAccessCheckResult {
        return verifyFullSmsFromState(getPermissionState())
    }

    override fun getPermissionState(): SmsPermissionState {
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        return evaluatePermissionState(
            sendSmsGranted = hasSendSmsAccess(),
            receiveSmsGranted = hasReceiveSmsAccess(),
            readPhoneStateGranted = hasReadPhoneStateAccess(),
            notificationsGranted = hasNotif
        )
    }

    fun getMissingSmsPermissions(
        includePhoneState: Boolean = true,
        includeNotifications: Boolean = true
    ): Array<String> {
        val state = getPermissionState()
        return state.missingPermissions
            .filter { perm ->
                when (perm) {
                    Manifest.permission.READ_PHONE_STATE -> includePhoneState
                    Manifest.permission.POST_NOTIFICATIONS -> includeNotifications
                    else -> true
                }
            }
            .toTypedArray()
    }

    fun shouldShowSmsRationale(activity: Activity): Boolean {
        return CORE_SMS_PERMISSIONS.any { permission ->
            !hasPermission(permission) &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        }
    }

    fun requestCoreSmsPermissions(
        activity: Activity,
        requestCode: Int = REQUEST_CODE_SMS_PERMISSIONS
    ): Boolean {
        return requestSmsPermissions(
            activity = activity,
            requestCode = requestCode,
            includePhoneState = false,
            includeNotifications = false
        )
    }

    fun requestSmsPermissions(
        activity: Activity,
        requestCode: Int = REQUEST_CODE_SMS_PERMISSIONS,
        includePhoneState: Boolean = true,
        includeNotifications: Boolean = true
    ): Boolean {
        val missing = getMissingSmsPermissions(
            includePhoneState = includePhoneState,
            includeNotifications = includeNotifications
        )
        if (missing.isEmpty()) return false
        ActivityCompat.requestPermissions(activity, missing, requestCode)
        return true
    }

    fun handlePermissionResult(grantMap: Map<String, Boolean>): SmsAccessCheckResult {
        val deniedCore = CORE_SMS_PERMISSIONS.filter { perm ->
            val granted = grantMap[perm] ?: hasPermission(perm)
            !granted
        }
        return if (deniedCore.isEmpty()) {
            SmsAccessCheckResult.Granted
        } else {
            SmsAccessCheckResult.Denied(
                missingPermissions = deniedCore,
                reason = "Denied SMS permission(s): ${deniedCore.joinToString { it.substringAfterLast('.') }}"
            )
        }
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
