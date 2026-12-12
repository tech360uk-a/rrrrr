package com.example.gateway.telemetry

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.example.gateway.sms.PermissionManager

data class SimCardInfo(
    val subscriptionId: Int,
    val slotIndex: Int,
    val slotNumber: Int,
    val displayName: String,
    val operatorName: String,
    val carrierName: String,
    val countryIso: String,
    val mcc: String,
    val mnc: String,
    val mccMnc: String,
    val isRoaming: Boolean,
    val isEmbedded: Boolean,
    val networkType: String,
    val simStateLabel: String,
    val signalLevel: Int,
    val signalDbm: Int?,
    val signalQualityLabel: String
)

/**
 * SimInfoManager — Dedicated Kotlin telemetry utility for inspecting active SIM cards,
 * slot indices, mobile operator names, MCC/MNC codes, radio network type, and cellular signal strength.
 */
class SimInfoManager(
    private val context: Context,
    private val permissionManager: PermissionManager = PermissionManager(context)
) {
    companion object {
        fun classifySignalQuality(signalLevel: Int, signalDbm: Int?): String {
            return when {
                signalDbm != null && signalDbm >= -85 -> "EXCELLENT"
                signalDbm != null && signalDbm >= -100 -> "GOOD"
                signalDbm != null && signalDbm >= -112 -> "FAIR"
                signalDbm != null -> "POOR"
                signalLevel >= 4 -> "EXCELLENT"
                signalLevel == 3 -> "GOOD"
                signalLevel == 2 -> "FAIR"
                signalLevel == 1 -> "WEAK"
                else -> "NO_SIGNAL"
            }
        }

        fun resolveOperatorName(
            carrierName: CharSequence?,
            networkOperatorName: String?,
            simOperatorName: String?
        ): String {
            return carrierName?.toString()?.trim()?.takeIf { it.isNotBlank() }
                ?: networkOperatorName?.trim()?.takeIf { it.isNotBlank() }
                ?: simOperatorName?.trim()?.takeIf { it.isNotBlank() }
                ?: "Unknown Operator"
        }

        fun formatMccMnc(mcc: String?, mnc: String?): String {
            val cleanMcc = mcc.orEmpty().trim()
            val cleanMnc = mnc.orEmpty().trim()
            return "$cleanMcc$cleanMnc"
        }

        @Suppress("DEPRECATION")
        fun mapDataNetworkType(networkType: Int): String = when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_UMTS -> "3G UMTS"
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G GSM"
            else -> "CELLULAR"
        }

        fun mapSimStateLabel(simState: Int): String = when (simState) {
            TelephonyManager.SIM_STATE_READY -> "READY"
            TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
            TelephonyManager.SIM_STATE_PIN_REQUIRED,
            TelephonyManager.SIM_STATE_PUK_REQUIRED,
            TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "LOCKED"
            TelephonyManager.SIM_STATE_NOT_READY -> "NOT_READY"
            else -> "UNKNOWN"
        }
    }

    @SuppressLint("MissingPermission")
    fun readActiveSims(): List<SimCardInfo> {
        if (!permissionManager.hasReadPhoneStateAccess()) return emptyList()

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
            val (mcc, mnc) = extractMccMnc(info)
            val mccMnc = formatMccMnc(mcc, mnc)
            val operatorName = resolveOperatorName(
                carrierName = info.carrierName,
                networkOperatorName = tm?.networkOperatorName,
                simOperatorName = tm?.simOperatorName
            )
            val networkType = readNetworkType(tm)
            val simStateLabel = tm?.let { mapSimStateLabel(it.simState) } ?: "READY"
            val isEmbedded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.isEmbedded else false
            val isRoaming = runCatching { subManager.isNetworkRoaming(info.subscriptionId) }.getOrDefault(false)

            SimCardInfo(
                subscriptionId = info.subscriptionId,
                slotIndex = info.simSlotIndex,
                slotNumber = info.simSlotIndex + 1,
                displayName = info.displayName?.toString()?.takeIf { it.isNotBlank() }
                    ?: "SIM ${info.simSlotIndex + 1}",
                operatorName = operatorName,
                carrierName = operatorName,
                countryIso = info.countryIso?.uppercase().orEmpty(),
                mcc = mcc,
                mnc = mnc,
                mccMnc = mccMnc,
                isRoaming = isRoaming,
                isEmbedded = isEmbedded,
                networkType = networkType,
                simStateLabel = simStateLabel,
                signalLevel = level,
                signalDbm = dbm,
                signalQualityLabel = classifySignalQuality(level, dbm)
            )
        }.sortedBy { it.slotIndex }
    }

    fun getSimBySubscriptionId(subscriptionId: Int): SimCardInfo? {
        return readActiveSims().firstOrNull { it.subscriptionId == subscriptionId }
    }

    fun getActiveSimCount(): Int = readActiveSims().size

    @Suppress("DEPRECATION")
    private fun extractMccMnc(info: SubscriptionInfo): Pair<String, String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.mccString.orEmpty() to info.mncString.orEmpty()
        } else {
            info.mcc.toString() to info.mnc.toString()
        }
    }

    @SuppressLint("MissingPermission")
    private fun readNetworkType(tm: TelephonyManager?): String {
        if (tm == null) return "UNKNOWN"
        val rawType = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) tm.dataNetworkType else @Suppress("DEPRECATION") tm.networkType
        }.getOrDefault(TelephonyManager.NETWORK_TYPE_UNKNOWN)
        return mapDataNetworkType(rawType)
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
