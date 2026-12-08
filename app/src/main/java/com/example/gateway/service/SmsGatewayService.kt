package com.example.gateway.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.AloGatewayApp
import com.example.MainActivity
import com.example.R
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.security.EnrollmentStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground dataSync service keeping the ALO Labs SMS Gateway heartbeat
 * and job polling loop resilient while the device operates as a gateway node.
 */
class SmsGatewayService : Service() {

    companion object {
        const val ACTION_START = "com.example.gateway.service.START"
        const val ACTION_STOP = "com.example.gateway.service.STOP"
        private const val NOTIFICATION_ID = 4102

        fun start(context: Context) {
            val intent = Intent(context, SmsGatewayService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SmsGatewayService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var workerJob: Job? = null
    private var dbWatcherJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopGatewayGracefully()
            return START_NOT_STICKY
        }

        val initialNotif = buildNotification("Gateway active", "Watching local DB queue & ALO CRM relay")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }

        startLoopsIfNeeded()
        return START_STICKY
    }

    private fun startLoopsIfNeeded() {
        val app = applicationContext as? AloGatewayApp ?: return
        val repo = app.container.repository
        val localServer = app.container.localHttpServer

        if (dbWatcherJob?.isActive != true) {
            dbWatcherJob = serviceScope.launch {
                repo.pendingDispatchJobsFlow.collect { pendingJobs ->
                    val config = repo.configFlow.first()
                    if (config.enrollmentStatus == EnrollmentStatus.SUSPENDED ||
                        config.enrollmentStatus == EnrollmentStatus.REVOKED
                    ) {
                        return@collect
                    }
                    if (pendingJobs.isNotEmpty()) {
                        repo.dispatchPendingFromDatabaseLocked()
                    }
                }
            }
        }

        if (workerJob?.isActive == true) return

        workerJob = serviceScope.launch {
            repo.prefsStore.updateGatewayRunning(true)
            repo.logAudit("SERVICE", AuditSeverity.INFO, "Gateway relay service started", "Reactive local DB watcher & central sync active.")

            var lastHeartbeatAt = 0L
            while (isActive) {
                val config = repo.configFlow.first()
                if (config.localServerEnabled) {
                    repo.prefsStore.ensureLocalServerApiKey()
                    localServer.start(config.localServerPort)
                } else {
                    localServer.stop()
                }

                if (config.enrollmentStatus == EnrollmentStatus.SUSPENDED ||
                    config.enrollmentStatus == EnrollmentStatus.REVOKED
                ) {
                    updateNotification("Gateway halted", "Status: ${config.enrollmentStatus.label}")
                    repo.prefsStore.updateGatewayRunning(false)
                    localServer.stop()
                    stopSelf()
                    break
                }

                val now = System.currentTimeMillis()
                if (now - lastHeartbeatAt >= config.heartbeatIntervalSeconds * 1000L) {
                    repo.sendHeartbeat()
                    lastHeartbeatAt = now
                }

                repo.pollAndProcessJobs()
                val queueDepth = repo.queueDepthFlow.first()
                val localTag = if (config.localServerEnabled) "HTTP:${config.localServerPort} • " else ""
                val statusSummary = if (config.hasDeviceToken) {
                    "${localTag}Watching DB • Queue: $queueDepth"
                } else {
                    "${localTag}Local DB Watcher • Queue: $queueDepth"
                }
                updateNotification("ALO Gateway Online", statusSummary)

                delay(config.pollingIntervalSeconds * 1000L)
            }
        }
    }

    private fun stopGatewayGracefully() {
        val app = applicationContext as? AloGatewayApp
        app?.container?.localHttpServer?.stop()
        dbWatcherJob?.cancel()
        workerJob?.cancel()
        serviceScope.launch {
            app?.container?.repository?.let { repo ->
                repo.prefsStore.updateGatewayRunning(false)
                repo.logAudit("SERVICE", AuditSeverity.INFO, "Gateway relay stopped", "Operator stopped foreground relay.")
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        (applicationContext as? AloGatewayApp)?.container?.localHttpServer?.stop()
        dbWatcherJob?.cancel()
        workerJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                getString(R.string.notif_channel_id),
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SmsGatewayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, getString(R.string.notif_channel_id))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_stop_gateway), stopIntent)
            .build()
    }
}
