package com.example.gateway.telemetry

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import java.io.File
import kotlin.math.roundToInt

enum class WatchdogStatus(val label: String) {
    HEALTHY("HEALTHY"),
    WARNING("WARNING"),
    CRITICAL("CRITICAL")
}

data class SystemHealthSnapshot(
    val cpuLoadPercent: Int,
    val cpuSampleSource: String,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Float,
    val batteryVoltageMv: Int,
    val batteryHealthLabel: String,
    val memoryUsedMb: Long,
    val memoryTotalMb: Long,
    val memoryPercent: Int,
    val jvmHeapUsedMb: Long,
    val jvmHeapMaxMb: Long,
    val isLowMemory: Boolean,
    val uptimeMillis: Long,
    val activeThreadCount: Int,
    val networkType: String,
    val isOnline: Boolean,
    val watchdogStatus: WatchdogStatus,
    val watchdogNote: String,
    val capturedAt: Long = System.currentTimeMillis()
)

private data class CpuSample(val idle: Long, val total: Long)

class SystemHealthMonitor(private val context: Context) {

    @Volatile
    private var previousCpuSample: CpuSample? = null

    @Volatile
    private var previousProcessCpuMs: Long = -1L

    @Volatile
    private var previousWallMs: Long = -1L

    fun captureSnapshot(
        isGatewayRunning: Boolean,
        lastHeartbeatAt: Long,
        heartbeatIntervalSeconds: Int
    ): SystemHealthSnapshot {
        val (cpuPercent, cpuSource) = readCpuLoad()
        val battery = readBatteryMetrics()
        val memory = readMemoryMetrics()
        val (networkType, isOnline) = readNetworkState()
        val uptimeMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L)
        val threads = Thread.activeCount().coerceAtLeast(1)
        val now = System.currentTimeMillis()

        val (watchdogStatus, watchdogNote) = classifyWatchdogStatus(
            isGatewayRunning = isGatewayRunning,
            lastHeartbeatAt = lastHeartbeatAt,
            nowMillis = now,
            heartbeatIntervalSeconds = heartbeatIntervalSeconds,
            batteryPercent = battery.percent,
            isCharging = battery.isCharging,
            memoryPercent = memory.percent,
            isLowMemory = memory.isLowMemory,
            isOnline = isOnline
        )

        return SystemHealthSnapshot(
            cpuLoadPercent = cpuPercent,
            cpuSampleSource = cpuSource,
            batteryPercent = battery.percent,
            isCharging = battery.isCharging,
            batteryTempC = battery.temperatureC,
            batteryVoltageMv = battery.voltageMv,
            batteryHealthLabel = battery.healthLabel,
            memoryUsedMb = memory.usedMb,
            memoryTotalMb = memory.totalMb,
            memoryPercent = memory.percent,
            jvmHeapUsedMb = memory.jvmUsedMb,
            jvmHeapMaxMb = memory.jvmMaxMb,
            isLowMemory = memory.isLowMemory,
            uptimeMillis = uptimeMs,
            activeThreadCount = threads,
            networkType = networkType,
            isOnline = isOnline,
            watchdogStatus = watchdogStatus,
            watchdogNote = watchdogNote,
            capturedAt = now
        )
    }

    private fun readCpuLoad(): Pair<Int, String> {
        val procSample = readProcStatCpu()
        if (procSample != null) {
            val prev = previousCpuSample
            previousCpuSample = procSample
            if (prev != null && procSample.total > prev.total) {
                val pct = computeCpuPercent(prev.idle, prev.total, procSample.idle, procSample.total)
                return pct to "/proc/stat"
            }
        }

        val nowWall = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(System.currentTimeMillis())
        val nowCpu = runCatching { Process.getElapsedCpuTime() }.getOrDefault(0L)
        val prevWall = previousWallMs
        val prevCpu = previousProcessCpuMs
        previousWallMs = nowWall
        previousProcessCpuMs = nowCpu

        if (prevWall > 0L && prevCpu >= 0L && nowWall > prevWall) {
            val wallDelta = (nowWall - prevWall).toDouble()
            val cpuDelta = (nowCpu - prevCpu).coerceAtLeast(0L).toDouble()
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            val pct = ((cpuDelta / (wallDelta * cores)) * 100.0).roundToInt().coerceIn(1, 100)
            return pct to "process-cpu"
        }

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val estimate = ((Thread.activeCount().toDouble() / (cores * 4.0)) * 35.0).roundToInt().coerceIn(2, 48)
        return estimate to "thread-est"
    }

    private fun readProcStatCpu(): CpuSample? {
        return runCatching {
            val firstLine = File("/proc/stat").bufferedReader().use { it.readLine() } ?: return null
            if (!firstLine.startsWith("cpu ")) return null
            val parts = firstLine.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
            if (parts.size < 4) return null
            val idle = parts[3] + (parts.getOrNull(4) ?: 0L)
            val total = parts.sum()
            CpuSample(idle = idle, total = total)
        }.getOrNull()
    }

    private data class BatteryMetrics(
        val percent: Int,
        val isCharging: Boolean,
        val temperatureC: Float,
        val voltageMv: Int,
        val healthLabel: String
    )

    private fun readBatteryMetrics(): BatteryMetrics {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return BatteryMetrics(100, false, 30.0f, 3900, "GOOD")

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val percent = if (level >= 0) ((level * 100f) / scale).roundToInt().coerceIn(0, 100) else 100
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) / 10f
        val voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 3900)
        val healthLabel = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_GOOD)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "GOOD"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "OVERHEAT"
            BatteryManager.BATTERY_HEALTH_DEAD -> "DEAD"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "OVER_VOLT"
            BatteryManager.BATTERY_HEALTH_COLD -> "COLD"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "FAILURE"
            else -> "UNKNOWN"
        }
        return BatteryMetrics(percent, charging, tempC, voltageMv, healthLabel)
    }

    private data class MemoryMetrics(
        val usedMb: Long,
        val totalMb: Long,
        val percent: Int,
        val jvmUsedMb: Long,
        val jvmMaxMb: Long,
        val isLowMemory: Boolean
    )

    private fun readMemoryMetrics(): MemoryMetrics {
        val runtime = Runtime.getRuntime()
        val jvmUsedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        val jvmMaxBytes = runtime.maxMemory().coerceAtLeast(1L)
        val jvmUsedMb = jvmUsedBytes / (1024L * 1024L)
        val jvmMaxMb = jvmMaxBytes / (1024L * 1024L)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am != null) {
            val info = ActivityManager.MemoryInfo()
            runCatching { am.getMemoryInfo(info) }
            if (info.totalMem > 0L) {
                val totalMb = info.totalMem / (1024L * 1024L)
                val usedMb = (info.totalMem - info.availMem).coerceAtLeast(0L) / (1024L * 1024L)
                return MemoryMetrics(
                    usedMb = usedMb,
                    totalMb = totalMb,
                    percent = computeMemoryPercent(usedMb, totalMb),
                    jvmUsedMb = jvmUsedMb,
                    jvmMaxMb = jvmMaxMb,
                    isLowMemory = info.lowMemory
                )
            }
        }
        return MemoryMetrics(
            usedMb = jvmUsedMb,
            totalMb = jvmMaxMb,
            percent = computeMemoryPercent(jvmUsedMb, jvmMaxMb),
            jvmUsedMb = jvmUsedMb,
            jvmMaxMb = jvmMaxMb,
            isLowMemory = false
        )
    }

    private fun readNetworkState(): Pair<String, Boolean> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "UNKNOWN" to false
        val network = cm.activeNetwork ?: return "OFFLINE" to false
        val caps = cm.getNetworkCapabilities(network) ?: return "OFFLINE" to false
        val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val type = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "OTHER"
        }
        return type to online
    }

    companion object {
        fun computeCpuPercent(idle1: Long, total1: Long, idle2: Long, total2: Long): Int {
            val totalDelta = (total2 - total1).coerceAtLeast(1L)
            val idleDelta = (idle2 - idle1).coerceIn(0L, totalDelta)
            val busyDelta = totalDelta - idleDelta
            return ((busyDelta.toDouble() / totalDelta.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        }

        fun computeMemoryPercent(usedMb: Long, totalMb: Long): Int {
            if (totalMb <= 0L) return 0
            return ((usedMb.toDouble() / totalMb.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
        }

        fun classifyWatchdogStatus(
            isGatewayRunning: Boolean,
            lastHeartbeatAt: Long,
            nowMillis: Long,
            heartbeatIntervalSeconds: Int,
            batteryPercent: Int,
            isCharging: Boolean,
            memoryPercent: Int,
            isLowMemory: Boolean,
            isOnline: Boolean
        ): Pair<WatchdogStatus, String> {
            val staleThresholdMs = (heartbeatIntervalSeconds.coerceAtLeast(10) * 3L) * 1000L
            val heartbeatAgeMs = if (lastHeartbeatAt > 0L) (nowMillis - lastHeartbeatAt).coerceAtLeast(0L) else Long.MAX_VALUE

            return when {
                isLowMemory -> WatchdogStatus.CRITICAL to "Android reports LOW_MEMORY pressure; trim logs or restart service."
                batteryPercent <= 10 && !isCharging -> WatchdogStatus.CRITICAL to "Battery critically low ($batteryPercent%); connect power immediately."
                memoryPercent >= 92 -> WatchdogStatus.CRITICAL to "Memory utilization critical ($memoryPercent%)."
                !isOnline && isGatewayRunning -> WatchdogStatus.WARNING to "Gateway running without internet uplink."
                isGatewayRunning && lastHeartbeatAt > 0L && heartbeatAgeMs > staleThresholdMs ->
                    WatchdogStatus.WARNING to "Heartbeat overdue (${heartbeatAgeMs / 1000}s ago vs ${heartbeatIntervalSeconds}s cadence)."
                batteryPercent <= 20 && !isCharging -> WatchdogStatus.WARNING to "Battery below 20% ($batteryPercent%) on discharge."
                memoryPercent >= 80 -> WatchdogStatus.WARNING to "Elevated memory utilization ($memoryPercent%)."
                isGatewayRunning -> WatchdogStatus.HEALTHY to "Foreground relay service & watchdog checks nominal."
                else -> WatchdogStatus.WARNING to "Gateway relay service is currently stopped."
            }
        }

        fun formatUptime(uptimeMillis: Long): String {
            val totalSeconds = (uptimeMillis / 1000L).coerceAtLeast(0L)
            val days = totalSeconds / 86_400L
            val hours = (totalSeconds % 86_400L) / 3_600L
            val minutes = (totalSeconds % 3_600L) / 60L
            val seconds = totalSeconds % 60L
            return when {
                days > 0 -> "${days}d ${hours}h ${minutes}m"
                hours > 0 -> "${hours}h ${minutes}m ${seconds}s"
                else -> "${minutes}m ${seconds}s"
            }
        }
    }
}
