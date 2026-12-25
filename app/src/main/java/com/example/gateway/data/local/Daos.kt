package com.example.gateway.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsJobDao {
    @Query("SELECT * FROM sms_jobs ORDER BY acceptedAt DESC LIMIT 200")
    fun observeRecentJobs(): Flow<List<SmsJobEntity>>

    @Query("SELECT * FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED', 'RATE_LIMITED') ORDER BY priority ASC, acceptedAt ASC")
    suspend fun getPendingDispatchJobs(): List<SmsJobEntity>

    @Query("SELECT * FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED') ORDER BY priority ASC, acceptedAt ASC")
    fun observePendingDispatchJobs(): Flow<List<SmsJobEntity>>

    @Query("SELECT * FROM sms_jobs WHERE status = 'FAILED' AND retryCount < maxRetries AND (nextRetryAt IS NULL OR nextRetryAt <= :now) ORDER BY priority ASC, acceptedAt ASC")
    suspend fun getRetryableFailedJobs(now: Long): List<SmsJobEntity>

    @Query("SELECT * FROM sms_jobs WHERE syncedToServer = 0 AND remoteJobId IS NOT NULL")
    suspend fun getUnsyncedRemoteJobs(): List<SmsJobEntity>

    @Query("SELECT * FROM sms_jobs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SmsJobEntity?

    @Query("SELECT * FROM sms_jobs WHERE idempotencyKey = :key LIMIT 1")
    suspend fun getByIdempotencyKey(key: String): SmsJobEntity?

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED', 'SUBMITTED', 'RATE_LIMITED')")
    fun observeQueueDepth(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE sentAt >= :since OR deliveredAt >= :since")
    suspend fun countDispatchedSince(since: Long): Int

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE status IN ('SENT', 'DELIVERED') AND acceptedAt >= :since")
    fun observeSuccessCountSince(since: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE status = 'DELIVERED' AND acceptedAt >= :since")
    fun observeDeliveredCountSince(since: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE status = 'FAILED' AND acceptedAt >= :since")
    fun observeFailedCountSince(since: Long): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(job: SmsJobEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(job: SmsJobEntity)

    @Query(
        "UPDATE sms_jobs SET status = :status, submittedAt = COALESCE(:submittedAt, submittedAt), " +
            "sentAt = COALESCE(:sentAt, sentAt), deliveredAt = COALESCE(:deliveredAt, deliveredAt), " +
            "errorCode = :errorCode, errorMessage = :errorMessage, retryCount = :retryCount, " +
            "nextRetryAt = :nextRetryAt, syncedToServer = :syncedToServer WHERE id = :id"
    )
    suspend fun updateLifecycleStatus(
        id: String,
        status: String,
        submittedAt: Long? = null,
        sentAt: Long? = null,
        deliveredAt: Long? = null,
        errorCode: String? = null,
        errorMessage: String? = null,
        retryCount: Int,
        nextRetryAt: Long? = null,
        syncedToServer: Boolean = false
    )

    @Query("SELECT * FROM sms_jobs WHERE status IN ('FAILED', 'UNKNOWN') ORDER BY acceptedAt DESC")
    suspend fun getAllFailedOrUnknownJobs(): List<SmsJobEntity>

    @Query(
        "UPDATE sms_jobs SET status = 'QUEUED', errorCode = NULL, errorMessage = NULL, " +
            "nextRetryAt = NULL, maxRetries = :newMaxRetries, syncedToServer = 0 WHERE id = :id"
    )
    suspend fun requeueJobForManualRetry(id: String, newMaxRetries: Int)

    @Query("UPDATE sms_jobs SET priority = :priority WHERE id = :id")
    suspend fun updatePriority(id: String, priority: Int)

    @Query("DELETE FROM sms_jobs WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED', 'RATE_LIMITED')")
    suspend fun clearPendingQueuedJobs(): Int

    @Query("UPDATE sms_jobs SET syncedToServer = :synced WHERE id = :id")
    suspend fun markSynced(id: String, synced: Boolean)

    @Query("DELETE FROM sms_jobs WHERE acceptedAt < :cutoff")
    suspend fun pruneOlderThan(cutoff: Long)
}

@Dao
interface InboundSmsDao {
    @Query("SELECT * FROM inbound_sms ORDER BY receivedAt DESC LIMIT 100")
    fun observeRecentInbound(): Flow<List<InboundSmsEntity>>

    @Query("SELECT * FROM inbound_sms WHERE syncedToServer = 0 ORDER BY receivedAt ASC")
    suspend fun getUnsyncedInbound(): List<InboundSmsEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(sms: InboundSmsEntity): Long

    @Query("UPDATE inbound_sms SET syncedToServer = :synced, syncError = :error WHERE id = :id")
    suspend fun updateSyncState(id: String, synced: Boolean, error: String?)
}

@Dao
interface SimConfigDao {
    @Query("SELECT * FROM sim_configs ORDER BY slotIndex ASC")
    fun observeSimConfigs(): Flow<List<SimConfigEntity>>

    @Query("SELECT * FROM sim_configs ORDER BY slotIndex ASC")
    suspend fun getAllSync(): List<SimConfigEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(sims: List<SimConfigEntity>)

    @Query("UPDATE sim_configs SET isEnabled = :enabled WHERE subscriptionId = :subId")
    suspend fun setSimEnabled(subId: Int, enabled: Boolean)

    @Query("UPDATE sim_configs SET perMinuteLimit = :limit WHERE subscriptionId = :subId")
    suspend fun setSimLimit(subId: Int, limit: Int)

    @Query("UPDATE sim_configs SET sentToday = sentToday + 1, lastUsedAt = :usedAt WHERE subscriptionId = :subId")
    suspend fun incrementSent(subId: Int, usedAt: Long)

    @Query("UPDATE sim_configs SET failedToday = failedToday + 1, lastUsedAt = :usedAt WHERE subscriptionId = :subId")
    suspend fun incrementFailed(subId: Int, usedAt: Long)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 150")
    fun observeRecentLogs(): Flow<List<AuditLogEntity>>

    @Insert
    suspend fun insert(log: AuditLogEntity)

    @Query("DELETE FROM audit_logs WHERE id NOT IN (SELECT id FROM audit_logs ORDER BY timestamp DESC LIMIT 500)")
    suspend fun trimOldLogs()
}

@Dao
interface WebhookDao {
    @Query("SELECT * FROM webhook_endpoints ORDER BY createdAt DESC")
    fun observeEndpoints(): Flow<List<WebhookEndpointEntity>>

    @Query("SELECT * FROM webhook_endpoints WHERE isEnabled = 1")
    suspend fun getEnabledEndpoints(): List<WebhookEndpointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEndpoint(endpoint: WebhookEndpointEntity)

    @Query("UPDATE webhook_endpoints SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEndpointEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM webhook_endpoints WHERE id = :id")
    suspend fun deleteEndpoint(id: String)

    @Query("UPDATE webhook_endpoints SET lastStatusCode = :statusCode, lastError = :error, lastTriggeredAt = :triggeredAt WHERE id = :id")
    suspend fun updateDeliveryOutcome(id: String, statusCode: Int?, error: String?, triggeredAt: Long)

    @Query("SELECT * FROM webhook_deliveries ORDER BY attemptedAt DESC LIMIT 100")
    fun observeRecentDeliveries(): Flow<List<WebhookDeliveryEntity>>

    @Insert
    suspend fun insertDelivery(delivery: WebhookDeliveryEntity)

    @Query("DELETE FROM webhook_deliveries WHERE id NOT IN (SELECT id FROM webhook_deliveries ORDER BY attemptedAt DESC LIMIT 200)")
    suspend fun trimOldDeliveries()
}

@Dao
interface SenderChannelDao {
    @Query("SELECT * FROM sender_channels ORDER BY priorityOrder ASC, createdAt ASC")
    fun observeAll(): Flow<List<SenderChannelEntity>>

    @Query("SELECT * FROM sender_channels WHERE isActive = 1 ORDER BY priorityOrder ASC, sentCount ASC, createdAt ASC")
    suspend fun getActiveOrdered(): List<SenderChannelEntity>

    @Query("SELECT * FROM sender_channels WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SenderChannelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(channel: SenderChannelEntity)

    @Query("UPDATE sender_channels SET isActive = :active WHERE id = :id")
    suspend fun setActive(id: String, active: Boolean)

    @Query("UPDATE sender_channels SET sentCount = sentCount + 1, lastUsedAt = :usedAt WHERE id = :id")
    suspend fun markUsed(id: String, usedAt: Long)

    @Query("DELETE FROM sender_channels WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface OtpRecordDao {
    @Query("SELECT * FROM otp_records ORDER BY createdAt DESC LIMIT 80")
    fun observeRecent(): Flow<List<OtpRecordEntity>>

    @Query(
        "SELECT * FROM otp_records WHERE (recipientPhone = :recipient OR recipientEmail = :recipient) " +
            "AND status = 'DISPATCHED' ORDER BY createdAt DESC LIMIT 1"
    )
    suspend fun findLatestActiveForRecipient(recipient: String): OtpRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: OtpRecordEntity)

    @Query("UPDATE otp_records SET status = :status, attempts = :attempts, verifiedAt = :verifiedAt WHERE id = :id")
    suspend fun updateVerification(id: String, status: String, attempts: Int, verifiedAt: Long?)
}

@Dao
interface AiGatewayDao {
    @Query("SELECT * FROM ai_gateways ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<AiGatewayEntity>>

    @Query("SELECT * FROM ai_gateways WHERE isActive = 1 ORDER BY createdAt ASC")
    suspend fun getActive(): List<AiGatewayEntity>

    @Query("SELECT * FROM ai_gateways WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AiGatewayEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(gateway: AiGatewayEntity)

    @Query("UPDATE ai_gateways SET isActive = :active WHERE id = :id")
    suspend fun setActive(id: String, active: Boolean)

    @Query("UPDATE ai_gateways SET lastLatencyMs = :latencyMs, lastStatusNote = :note WHERE id = :id")
    suspend fun updateProbeResult(id: String, latencyMs: Long?, note: String)

    @Query("DELETE FROM ai_gateways WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface BlueprintAnalysisDao {
    @Query("SELECT * FROM alore_blueprints ORDER BY createdAt DESC LIMIT 50")
    fun observeAll(): Flow<List<BlueprintAnalysisEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(blueprint: BlueprintAnalysisEntity)

    @Query("DELETE FROM alore_blueprints WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface SmsLogDao {
    @Query("SELECT * FROM sms_logs ORDER BY timestamp DESC LIMIT 500")
    fun observeAllLogs(): Flow<List<SmsLogEntity>>

    @Query("SELECT * FROM sms_logs WHERE deliveryStatus = :status ORDER BY timestamp DESC")
    fun observeLogsByStatus(status: String): Flow<List<SmsLogEntity>>

    @Query("SELECT COUNT(*) FROM sms_logs WHERE deliveryStatus IN ('PENDING', 'SUBMITTED')")
    fun observePendingDeliveryCount(): Flow<Int>

    @Query("SELECT * FROM sms_logs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SmsLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: SmsLogEntity)

    @Query(
        "UPDATE sms_logs SET deliveryStatus = :deliveryStatus, errorReason = :errorReason, " +
            "updatedAt = :updatedAt WHERE id = :id"
    )
    suspend fun updateDeliveryStatus(
        id: String,
        deliveryStatus: String,
        errorReason: String? = null,
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM sms_logs WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM sms_logs")
    suspend fun clearAll()
}


