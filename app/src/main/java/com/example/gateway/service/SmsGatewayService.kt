package com.example.gateway.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.AloGatewayApp
import com.example.MainActivity
import com.example.R
import com.example.gateway.data.local.AuditSeverity
import com.example.gateway.security.EnrollmentStatus
import com.example.gateway.sms.SmsAccessCheckResult
import com.example.gateway.sms.SmsDispatcher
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
 * Foreground dataSync service keeping the ALO Labs SMS Gateway heartbeat,
 * reactive Room DB watcher, BroadcastReceiver dispatch/delivery handler, and
 * network recovery callback resilient while operating as a gateway node.
 */
class SmsGatewayService : Service() {

    companion object {
        const val ACTION_START = "com.example.gateway.service.START"
        const val ACTION_STOP = "com.example.gateway.service.STOP"
        const val ACTION_DISPATCH_SMS = "com.example.gateway.service.DISPATCH_SMS"
        const val EXTRA_RECIPIENT = "extra_recipient"
        const val EXTRA_BODY = "extra_body"
        const val EXTRA_SIM_SUB_ID = "extra_sim_sub_id"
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

        fun requestDispatchBroadcast(
            context: Context,
            recipient: String,
            body: String,
            simSubscriptionId: Int? = null
        ) {
            val intent = Intent(ACTION_DISPATCH_SMS).apply {
                setPackage(context.packageName)
                putExtra(EXTRA_RECIPIENT, recipient)
                putExtra(EXTRA_BODY, body)
                if (simSubscriptionId != null) {
                    putExtra(EXTRA_SIM_SUB_ID, simSubscriptionId)
                }
            }
            context.sendBroadcast(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var workerJob: Job? = null
    private var dbWatcherJob: Job? = null
    private var isReceiverRegistered = false
    private var isNetworkCallbackRegistered = false
    @Volatile
    private var lastDeliveryBanner: String? = null

    /**
     * Equipped BroadcastReceiver capturing both explicit SMS dispatch requests
     * and live SENT / DELIVERED / FAILED status intents from SmsDispatcher & SmsStatusReceiver.
     */
    internal val smsControlReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = applicationContext as? AloGatewayApp ?: return
            val repo = app.container.repository
            val permissionChecker = app.container.smsPermissionChecker

            when (intent.action) {
                ACTION_DISPATCH_SMS -> {
                    val recipient = intent.getStringExtra(EXTRA_RECIPIENT)
                    val body = intent.getStringExtra(EXTRA_BODY)
                    val simSubId = intent.getIntExtra(EXTRA_SIM_SUB_ID, -1).takeIf { it > 0 }
                    serviceScope.launch {
                        if (!recipient.isNullOrBlank() && !body.isNullOrBlank()) {
                            repo.enqueuePendingSmsTask(recipient, body, simSubId)
                        }
                        if (permissionChecker.verifyAccessBeforeSend() is SmsAccessCheckResult.Granted) {
                            repo.dispatchPendingFromDatabaseLocked()
                        }
                    }
                }

                SmsDispatcher.ACTION_SMS_STATUS_UPDATED -> {
                    val jobId = intent.getStringExtra(SmsDispatcher.EXTRA_JOB_ID).orEmpty()
                    val status = intent.getStringExtra(SmsDispatcher.EXTRA_STATUS).orEmpty()
                    val detail = intent.getStringExtra(SmsDispatcher.EXTRA_DETAIL).orEmpty()
                    lastDeliveryBanner = "Job ${jobId.take(8)}: $status"
                    updateNotification(
                        title = "ALO Gateway • $status",
                        text = if (detail.isNotBlank()) detail else "Updated job ${jobId.take(8)}"
                    )
                    serviceScope.launch {
                        if (jobId.isNotBlank()) {
                            repo.syncJobStatusIfRemote(jobId)
                        }
                    }
                }
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val app = applicationContext as? AloGatewayApp ?: return
            serviceScope.launch {
                val repo = app.container.repository
                repo.sendHeartbeat()
                if (app.container.smsPermissionChecker.verifyAccessBeforeSend() is SmsAccessCheckResult.Granted) {
                    repo.pollAndProcessJobs()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        registerInternalReceiver()
        registerNetworkMonitor()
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

    private fun registerInternalReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_DISPATCH_SMS)
            addAction(SmsDispatcher.ACTION_SMS_STATUS_UPDATED)
        }
        ContextCompat.registerReceiver(
            this,
            smsControlReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isReceiverRegistered = true
    }

    private fun registerNetworkMonitor() {
        if (isNetworkCallbackRegistered) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            isNetworkCallbackRegistered = true
        }
    }

    private fun startLoopsIfNeeded() {
        val app = applicationContext as? AloGatewayApp ?: return
        val repo = app.container.repository
        val localServer = app.container.localHttpServer
        val permissionChecker = app.container.smsPermissionChecker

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
                        when (val access = permissionChecker.verifyAccessBeforeSend()) {
                            is SmsAccessCheckResult.Granted -> repo.dispatchPendingFromDatabaseLocked()
                            is SmsAccessCheckResult.Denied -> {
                                updateNotification("SMS Permission Required", access.reason)
                            }
                        }
                    }
                }
            }
        }

        if (workerJob?.isActive == true) return

        workerJob = serviceScope.launch {
            repo.prefsStore.updateGatewayRunning(true)
            repo.logAudit("SERVICE", AuditSeverity.INFO, "Gateway relay service started", "Reactive local DB watcher & BroadcastReceiver relay active.")

            var lastHeartbeatAt = 0L
            var permissionWarningLogged = false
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
                    if (config.hasDeviceToken) {
                        repo.sendHeartbeat()
                    }
                    repo.recordWatchdogHeartbeat("Foreground service tick")
                    lastHeartbeatAt = now
                }

                val radioCutoff = System.currentTimeMillis() - 30 * 60_000L
                val deliveryCutoff = System.currentTimeMillis() - 24 * 60 * 60_000L
                val staleIds = repo.database.smsJobDao().getStaleOutcomeJobIds(radioCutoff, deliveryCutoff)
                if (staleIds.isNotEmpty()) {
                    repo.database.smsJobDao().markStaleOutcomesUnknown(radioCutoff, deliveryCutoff)
                    for (id in staleIds) {
                        repo.syncJobStatusIfRemote(id)
                        repo.emitJobWebhookEvent(id)
                    }
                }
                val access = permissionChecker.verifyAccessBeforeSend()
                if (access is SmsAccessCheckResult.Denied) {
                    if (!permissionWarningLogged) {
                        repo.logAudit("SERVICE", AuditSeverity.WARN, "SMS dispatch paused: permission missing", access.reason)
                        permissionWarningLogged = true
                    }
                    updateNotification("SMS Permission Required", access.reason)
                } else {
                    permissionWarningLogged = false
                    repo.pollAndProcessJobs()
                    val queueDepth = repo.queueDepthFlow.first()
                    val localTag = if (config.localServerEnabled) "HTTP:${config.localServerPort} • " else ""
                    val deliverySuffix = lastDeliveryBanner?.let { " • $it" }.orEmpty()
                    val statusSummary = if (config.hasDeviceToken) {
                        "${localTag}Queue: $queueDepth$deliverySuffix"
                    } else {
                        "${localTag}DB Watcher • Queue: $queueDepth$deliverySuffix"
                    }
                    updateNotification("ALO Gateway Online", statusSummary)
                }

                val normalWait = config.pollingIntervalSeconds * 1000L
                val nextDue = repo.database.smsJobDao().nextDeferredAt()
                val dueWait = nextDue?.let { (it - System.currentTimeMillis()).coerceAtLeast(1000L) }
                delay(minOf(normalWait, dueWait ?: normalWait))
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
        if (isReceiverRegistered) {
            runCatching { unregisterReceiver(smsControlReceiver) }
            isReceiverRegistered = false
        }
        if (isNetworkCallbackRegistered) {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(networkCallback) }
            isNetworkCallbackRegistered = false
        }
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
