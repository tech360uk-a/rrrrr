package com.example.gateway.telemetry

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.gateway.data.local.SimConfigDao
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.data.remote.SimTelemetryDto
import com.example.gateway.sms.SmsPermissionsManager

data class LiveSimInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val countryIso: String,
    val mccMnc: String,
    val isRoaming: Boolean,
    val signalLevel: Int,
    val signalDbm: Int?
)

data class DeviceTelemetrySnapshot(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val networkType: String,
    val isOnline: Boolean,
    val hasSendSmsPermission: Boolean,
    val hasReceiveSmsPermission: Boolean,
    val hasReadPhoneStatePermission: Boolean,
    val hasNotificationsPermission: Boolean,
    val sims: List<LiveSimInfo>,
    val primarySignalDbm: Int?,
    val capturedAt: Long = System.currentTimeMillis()
)

class DeviceTelemetryCollector(
    private val context: Context,
    private val simConfigDao: SimConfigDao,
    private val permissionsManager: SmsPermissionsManager = SmsPermissionsManager(context)
) {
    fun hasPermission(permission: String): Boolean = permissionsManager.hasPermission(permission)

    fun hasRequiredGatewayPermissions(): Boolean = permissionsManager.canAccessCellularMessagingStack()

    suspend fun captureAndSyncSimConfigs(): DeviceTelemetrySnapshot {
        val battery = readBatteryState()
        val (networkType, isOnline) = readNetworkState()
        val permState = permissionsManager.getPermissionState()
        val hasSendSms = permState.hasSendSms
        val hasReceiveSms = permState.hasReceiveSms
        val hasPhoneState = permState.hasReadPhoneState
        val hasNotif = permState.hasPostNotifications

        val sims = if (hasPhoneState) readActiveSims() else emptyList()
        if (sims.isNotEmpty()) {
            val existing = simConfigDao.getAllSync().associateBy { it.subscriptionId }
            val merged = sims.map { sim ->
                val prev = existing[sim.subscriptionId]
                SimConfigEntity(
                    subscriptionId = sim.subscriptionId,
                    slotIndex = sim.slotIndex,
                    displayName = sim.displayName,
                    carrierName = sim.carrierName,
                    countryIso = sim.countryIso,
                    mccMnc = sim.mccMnc,
                    isEnabled = prev?.isEnabled ?: true,
                    perMinuteLimit = prev?.perMinuteLimit ?: 15,
                    sentToday = prev?.sentToday ?: 0,
                    failedToday = prev?.failedToday ?: 0,
                    lastUsedAt = prev?.lastUsedAt
                )
            }
            simConfigDao.upsertAll(merged)
        }

        return DeviceTelemetrySnapshot(
            batteryPercent = battery.first,
            isCharging = battery.second,
            networkType = networkType,
            isOnline = isOnline,
            hasSendSmsPermission = hasSendSms,
            hasReceiveSmsPermission = hasReceiveSms,
            hasReadPhoneStatePermission = hasPhoneState,
            hasNotificationsPermission = hasNotif,
            sims = sims,
            primarySignalDbm = sims.firstOrNull()?.signalDbm
        )
    }

    fun toDtoList(snapshot: DeviceTelemetrySnapshot, simConfigs: List<SimConfigEntity>): List<SimTelemetryDto> {
        val configMap = simConfigs.associateBy { it.subscriptionId }
        return snapshot.sims.map { sim ->
            SimTelemetryDto(
                subscriptionId = sim.subscriptionId,
                slotIndex = sim.slotIndex,
                carrierName = sim.carrierName,
                countryIso = sim.countryIso,
                mccMnc = sim.mccMnc,
                isRoaming = sim.isRoaming,
                isEnabled = configMap[sim.subscriptionId]?.isEnabled ?: true,
                signalLevel = sim.signalLevel,
                signalDbm = sim.signalDbm
            )
        }
    }

    private fun readBatteryState(): Pair<Int, Boolean> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return 100 to false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return percent to charging
    }

    private fun readNetworkState(): Pair<String, Boolean> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "UNKNOWN" to false
        val network = cm.activeNetwork ?: return "OFFLINE" to false
        val caps = cm.getNetworkCapabilities(network) ?: return "OFFLINE" to false
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "OTHER"
        }
        return type to isValidated
    }

    @SuppressLint("MissingPermission")
    private fun readActiveSims(): List<LiveSimInfo> {
        val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            ?: return emptyList()
        val baseTelephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val list: List<SubscriptionInfo> = runCatching {
            subManager.activeSubscriptionInfoList.orEmpty()
        }.getOrDefault(emptyList())

        return list.map { info ->
            val tm = runCatching {
                baseTelephony?.createForSubscriptionId(info.subscriptionId)
            }.getOrNull() ?: baseTelephony

            val (level, dbm) = readSignalInfo(tm)
            val mccMnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${info.mccString.orEmpty()}${info.mncString.orEmpty()}"
            } else {
                @Suppress("DEPRECATION")
                "${info.mcc}${info.mnc}"
            }
            LiveSimInfo(
                subscriptionId = info.subscriptionId,
                slotIndex = info.simSlotIndex,
                displayName = info.displayName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "SIM ${info.simSlotIndex + 1}",
                carrierName = info.carrierName?.toString()?.takeIf { it.isNotBlank() }
                    ?: tm?.networkOperatorName?.takeIf { it.isNotBlank() }
                    ?: "Unknown Carrier",
                countryIso = info.countryIso?.uppercase().orEmpty(),
                mccMnc = mccMnc,
                isRoaming = subManager.isNetworkRoaming(info.subscriptionId),
                signalLevel = level,
                signalDbm = dbm
            )
        }
    }

    private fun readSignalInfo(tm: TelephonyManager?): Pair<Int, Int?> {
        if (tm == null) return 0 to null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val strength = runCatching { tm.signalStrength }.getOrNull()
            if (strength != null) {
                val level = strength.level.coerceIn(0, 4)
                val dbm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    strength.cellSignalStrengths.firstOrNull()?.dbm
                } else {
                    null
                }
                return level to dbm
            }
        }
        return 0 to null
    }
}
