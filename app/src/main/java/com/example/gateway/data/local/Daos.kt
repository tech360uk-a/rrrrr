package com.example.gateway.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsJobDao {
    @Query("SELECT * FROM sms_jobs ORDER BY acceptedAt DESC LIMIT 200")
    fun observeRecentJobs(): Flow<List<SmsJobEntity>>

    @Query("SELECT * FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED') AND (scheduledAt IS NULL OR scheduledAt <= :now) OR (status = 'RATE_LIMITED' AND nextRetryAt IS NOT NULL AND nextRetryAt <= :now) ORDER BY priority ASC, acceptedAt ASC")
    suspend fun getPendingDispatchJobs(now: Long): List<SmsJobEntity>

    @Query("SELECT * FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED') ORDER BY priority ASC, acceptedAt ASC")
    fun observePendingDispatchJobs(): Flow<List<SmsJobEntity>>

    @Query("SELECT MIN(nextRetryAt) FROM sms_jobs WHERE nextRetryAt IS NOT NULL AND " +
        "(status = 'RATE_LIMITED' OR (status = 'FAILED' AND submittedAt IS NULL AND retryCount < maxRetries))")
    suspend fun nextDeferredAt(): Long?

    @Query("SELECT * FROM sms_jobs WHERE status = 'FAILED' AND submittedAt IS NULL AND retryCount < maxRetries AND (nextRetryAt IS NULL OR nextRetryAt <= :now) ORDER BY priority ASC, acceptedAt ASC")
    suspend fun getRetryableFailedJobs(now: Long): List<SmsJobEntity>

    /** Bulk retries are restricted to failures occurring before any modem submission. */
    @Query("SELECT * FROM sms_jobs WHERE status = 'FAILED' AND submittedAt IS NULL ORDER BY acceptedAt DESC")
    suspend fun getManualRetryablePreSubmissionFailures(): List<SmsJobEntity>

    @Query("UPDATE sms_jobs SET status = 'QUEUED', maxRetries = :newMaxRetries, " +
        "errorCode = NULL, errorMessage = NULL, nextRetryAt = NULL, syncedToServer = 0 " +
        "WHERE id = :id AND status = 'FAILED' AND submittedAt IS NULL")
    suspend fun requeueJobForManualRetry(id: String, newMaxRetries: Int): Int

    @Query("UPDATE sms_jobs SET priority = :priority WHERE id = :id AND status IN ('QUEUED', 'ACCEPTED')")
    suspend fun updatePriority(id: String, priority: Int): Int

    @Query("DELETE FROM sms_jobs WHERE id = :id AND status = 'QUEUED'")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM sms_jobs WHERE status = 'QUEUED'")
    suspend fun clearPendingQueuedJobs(): Int

    @Query("SELECT * FROM sms_jobs WHERE syncedToServer = 0 AND remoteJobId IS NOT NULL")
    suspend fun getUnsyncedRemoteJobs(): List<SmsJobEntity>

    @Query("SELECT * FROM sms_jobs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): SmsJobEntity?

    @Query("SELECT * FROM sms_jobs WHERE idempotencyScope = :scope AND idempotencyKey = :key LIMIT 1")
    suspend fun getByScopedIdempotencyKey(scope: String, key: String): SmsJobEntity?

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE status IN ('QUEUED', 'ACCEPTED', 'SUBMITTED', 'RATE_LIMITED')")
    fun observeQueueDepth(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE submittedAt >= :since OR sentAt >= :since OR deliveredAt >= :since")
    suspend fun countDispatchedSince(since: Long): Int

    @Query("SELECT COUNT(*) FROM sms_jobs WHERE simSubscriptionId = :subId AND submittedAt >= :since")
    suspend fun countSimSubmissionsSince(subId: Int, since: Long): Int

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

    @Query("UPDATE sms_jobs SET status = 'IN_FLIGHT', submittedAt = :now, " +
        "simSubscriptionId = COALESCE(:resolvedSubId, simSubscriptionId), syncedToServer = 0 " +
        "WHERE id = :id AND ((status IN ('QUEUED', 'ACCEPTED') AND (scheduledAt IS NULL OR scheduledAt <= :now)) " +
        "OR (status = 'RATE_LIMITED' AND nextRetryAt IS NOT NULL AND nextRetryAt <= :now) " +
        "OR (status = 'FAILED' AND submittedAt IS NULL AND retryCount < maxRetries AND (nextRetryAt IS NULL OR nextRetryAt <= :now)))")
    suspend fun claimForDispatch(id: String, now: Long, resolvedSubId: Int? = null): Int

    @Query("UPDATE sms_jobs SET status = 'SUBMITTED', nextRetryAt = NULL, errorCode = NULL, errorMessage = NULL " +
        "WHERE id = :id AND status = 'IN_FLIGHT'")
    suspend fun markSubmittedIfInFlight(id: String): Int

    @Query("UPDATE sms_jobs SET status = 'UNKNOWN', errorCode = 'SUBMISSION_UNCERTAIN', " +
        "errorMessage = :reason, retryCount = maxRetries, nextRetryAt = NULL, syncedToServer = 0 " +
        "WHERE id = :id AND status = 'IN_FLIGHT'")
    suspend fun markSubmissionUncertainIfInFlight(id: String, reason: String): Int

    @Query("UPDATE sms_jobs SET status = 'UNKNOWN', errorCode = 'INTERRUPTED_SUBMISSION', " +
        "errorMessage = 'Submission interrupted; radio outcome unknown; manual review required', nextRetryAt = NULL " +
        "WHERE status = 'IN_FLIGHT'")
    suspend fun markInterruptedSubmissionsUnknown(): Int

    @Query("SELECT id FROM sms_jobs WHERE (status = 'SUBMITTED' AND submittedAt < :radioCutoff) OR " +
        "(status = 'SENT' AND COALESCE(sentAt, submittedAt) < :deliveryCutoff)")
    suspend fun getStaleOutcomeJobIds(radioCutoff: Long, deliveryCutoff: Long): List<String>

    @Query("UPDATE sms_jobs SET status = 'UNKNOWN', errorCode = 'CALLBACK_TIMEOUT', " +
        "errorMessage = 'SMS callback timed out; check carrier and device before resending', " +
        "nextRetryAt = NULL, syncedToServer = 0 " +
        "WHERE (status = 'SUBMITTED' AND submittedAt < :radioCutoff) OR " +
        "(status = 'SENT' AND COALESCE(sentAt, submittedAt) < :deliveryCutoff)")
    suspend fun markStaleOutcomesUnknown(radioCutoff: Long, deliveryCutoff: Long): Int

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

    @Query("UPDATE webhook_endpoints SET encryptedSigningSecret = '', isEnabled = 0 " +
        "WHERE encryptedSigningSecret LIKE 'RAW:%'")
    suspend fun purgeLegacyPlaintextKeys()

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

    @Query("UPDATE sender_channels SET encryptedSmtpSecret = '', isActive = 0 " +
        "WHERE encryptedSmtpSecret LIKE 'RAW:%'")
    suspend fun purgeLegacyPlaintextKeys()

    @Query("DELETE FROM sender_channels WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface OtpRecordDao {
    @Query("SELECT * FROM otp_records ORDER BY createdAt DESC LIMIT 80")
    fun observeRecent(): Flow<List<OtpRecordEntity>>

    @Query("SELECT * FROM otp_records WHERE (recipientPhone = :recipient OR recipientEmail = :recipient) " +
        "AND status = 'DISPATCHED' AND companyCode = :company AND projectId = :projectId " +
        "AND organizationId = :organizationId ORDER BY createdAt DESC LIMIT 1")
    suspend fun findScopedActive(recipient: String, company: String, projectId: String,
        organizationId: String): OtpRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: OtpRecordEntity)

    /** OTP issuance count for abuse limiting: records for a recipient+company since [since]. */
    @Query("SELECT COUNT(*) FROM otp_records WHERE companyCode = :company " +
        "AND (recipientPhone = :recipient OR recipientEmail = :recipient) AND createdAt >= :since")
    suspend fun countIssuedSince(recipient: String, company: String, since: Long): Int

    /** OTP issuance count for a whole company since [since] (company-level cap). */
    @Query("SELECT COUNT(*) FROM otp_records WHERE companyCode = :company AND createdAt >= :since")
    suspend fun countIssuedForCompanySince(company: String, since: Long): Int

    /** Latest issuance time for a recipient+company, or null if none (cooldown checks). */
    @Query("SELECT MAX(createdAt) FROM otp_records WHERE companyCode = :company " +
        "AND (recipientPhone = :recipient OR recipientEmail = :recipient)")
    suspend fun lastIssuedAt(recipient: String, company: String): Long?

    @Query("UPDATE otp_records SET status = :status, attempts = :attempts, verifiedAt = :verifiedAt " +
        "WHERE id = :id AND status = 'DISPATCHED' AND attempts = :expectedAttempts")
    suspend fun updateVerificationIfActive(id: String, expectedAttempts: Int, status: String,
        attempts: Int, verifiedAt: Long?): Int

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

    @Query("UPDATE ai_gateways SET encryptedApiKey = '', isActive = 0 " +
        "WHERE encryptedApiKey LIKE 'RAW:%'")
    suspend fun purgeLegacyPlaintextKeys()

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



@Dao
interface SmsSegmentDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(segments: List<SmsSegmentEntity>)

    @Query("SELECT * FROM sms_segments WHERE jobId = :jobId ORDER BY partIndex")
    suspend fun getForJob(jobId: String): List<SmsSegmentEntity>

    @Query("UPDATE sms_segments SET sentResult = :result, errorReason = COALESCE(:reason, errorReason), updatedAt = :now " +
        "WHERE jobId = :jobId AND partIndex = :partIndex AND sentResult IS NULL")
    suspend fun markSent(jobId: String, partIndex: Int, result: String, reason: String?, now: Long): Int

    @Query("UPDATE sms_segments SET deliveryResult = :result, errorReason = COALESCE(:reason, errorReason), updatedAt = :now " +
        "WHERE jobId = :jobId AND partIndex = :partIndex AND deliveryResult IS NULL")
    suspend fun markDelivery(jobId: String, partIndex: Int, result: String, reason: String?, now: Long): Int

    @Query("SELECT status FROM sms_jobs WHERE id = :jobId")
    suspend fun getJobStatus(jobId: String): String?

    @Query("UPDATE sms_jobs SET status = :status, sentAt = COALESCE(:sentAt, sentAt), " +
        "deliveredAt = COALESCE(:deliveredAt, deliveredAt), errorCode = :errorCode, " +
        "errorMessage = :errorMessage, nextRetryAt = NULL, syncedToServer = 0, " +
        "retryCount = CASE WHEN :status = 'FAILED' THEN maxRetries ELSE retryCount END " +
        "WHERE id = :jobId AND status NOT IN ('FAILED', 'DELIVERED')")
    suspend fun updateAggregate(jobId: String, status: String, sentAt: Long?, deliveredAt: Long?,
        errorCode: String?, errorMessage: String?): Int

    @Transaction
    suspend fun recordResult(jobId: String, partIndex: Int, delivered: Boolean, success: Boolean,
        reason: String?, now: Long): String? {
        val changed = if (delivered) markDelivery(jobId, partIndex,
            if (success) "DELIVERED" else "UNKNOWN", reason, now)
        else markSent(jobId, partIndex, if (success) "SENT" else "FAILED", reason, now)
        if (changed != 1) return null
        val parts = getForJob(jobId)
        val aggregate = com.example.gateway.sms.SmsSegmentAggregate.status(parts)
        val previous = getJobStatus(jobId) ?: return null
        if (aggregate.name == previous || (previous == "UNKNOWN" && aggregate.name == "SUBMITTED")) return null
        val err = parts.firstOrNull { it.sentResult == "FAILED" || it.deliveryResult == "UNKNOWN" }?.errorReason
        val allSent = parts.isNotEmpty() && parts.size == parts.first().totalParts &&
            parts.all { it.sentResult == "SENT" || it.deliveryResult == "DELIVERED" }
        val applied = updateAggregate(jobId, aggregate.name, if (allSent) now else null,
            if (aggregate == SmsJobStatus.DELIVERED) now else null,
            if (aggregate == SmsJobStatus.FAILED || aggregate == SmsJobStatus.UNKNOWN) "PART_FAILURE" else null, err)
        return if (applied == 1) aggregate.name else null
    }
}
