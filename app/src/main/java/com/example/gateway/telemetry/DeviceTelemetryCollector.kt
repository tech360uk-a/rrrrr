package com.example.gateway.telemetry

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.example.gateway.data.local.SimConfigDao
import com.example.gateway.data.local.SimConfigEntity
import com.example.gateway.data.remote.SimTelemetryDto
import com.example.gateway.sms.PermissionManager

data class LiveSimInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val countryIso: String,
    val mccMnc: String,
    val isRoaming: Boolean,
    val signalLevel: Int,
    val signalDbm: Int?,
    val operatorName: String = carrierName,
    val isEmbedded: Boolean = false,
    val networkType: String = "CELLULAR",
    val simStateLabel: String = "READY",
    val signalQualityLabel: String = SimInfoManager.classifySignalQuality(signalLevel, signalDbm)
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
    private val permissionManager: PermissionManager = PermissionManager(context),
    private val simInfoManager: SimInfoManager = SimInfoManager(context, permissionManager)
) {
    fun hasPermission(permission: String): Boolean = permissionManager.hasPermission(permission)

    fun hasRequiredGatewayPermissions(): Boolean = permissionManager.canAccessCellularMessagingStack()

    suspend fun captureAndSyncSimConfigs(): DeviceTelemetrySnapshot {
        val battery = readBatteryState()
        val (networkType, isOnline) = readNetworkState()
        val permState = permissionManager.getPermissionState()
        val hasSendSms = permState.hasSendSms
        val hasReceiveSms = permState.hasReceiveSms
        val hasPhoneState = permState.hasReadPhoneState
        val hasNotif = permState.hasPostNotifications

        val sims = if (hasPhoneState) {
            simInfoManager.readActiveSims().map { sim ->
                LiveSimInfo(
                    subscriptionId = sim.subscriptionId,
                    slotIndex = sim.slotIndex,
                    displayName = sim.displayName,
                    carrierName = sim.carrierName,
                    countryIso = sim.countryIso,
                    mccMnc = sim.mccMnc,
                    isRoaming = sim.isRoaming,
                    signalLevel = sim.signalLevel,
                    signalDbm = sim.signalDbm,
                    operatorName = sim.operatorName,
                    isEmbedded = sim.isEmbedded,
                    networkType = sim.networkType,
                    simStateLabel = sim.simStateLabel,
                    signalQualityLabel = sim.signalQualityLabel
                )
            }
        } else {
            emptyList()
        }
        if (sims.isNotEmpty()) {
            val existing = simConfigDao.getAllSync().associateBy { it.subscriptionId }
            val merged = sims.map { sim ->
                val prev = existing[sim.subscriptionId]
                SimConfigEntity(
                    subscriptionId = sim.subscriptionId,
                    slotIndex = sim.slotIndex,
                    displayName = sim.displayName,
                    carrierName = sim.operatorName,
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
                carrierName = sim.operatorName,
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
}
