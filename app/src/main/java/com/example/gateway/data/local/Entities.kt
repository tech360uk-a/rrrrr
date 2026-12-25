package com.example.gateway.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sms_jobs",
    indices = [
        Index(value = ["idempotencyScope", "idempotencyKey"], unique = true),
        Index(value = ["status"]),
        Index(value = ["acceptedAt"])
    ]
)
data class SmsJobEntity(
    @PrimaryKey val id: String,
    val remoteJobId: String?,
    val idempotencyKey: String,
    val idempotencyScope: String = "LEGACY",
    val payloadFingerprint: String = "",
    val recipient: String,
    val body: String,
    val simSubscriptionId: Int?,
    val simSlotIndex: Int?,
    val segmentCount: Int,
    val isUnicode: Boolean,
    val priority: Int = 5,
    val status: String = SmsJobStatus.ACCEPTED.name,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val maxRetries: Int = 3,
    val nextRetryAt: Long? = null,
    val scheduledAt: Long? = null,
    val acceptedAt: Long = System.currentTimeMillis(),
    val submittedAt: Long? = null,
    val sentAt: Long? = null,
    val deliveredAt: Long? = null,
    val syncedToServer: Boolean = false,
    val direction: String = "OUTBOUND",
    val campaignId: String? = null
)

@Entity(
    tableName = "inbound_sms",
    indices = [Index(value = ["receivedAt"]), Index(value = ["syncedToServer"])]
)
data class InboundSmsEntity(
    @PrimaryKey val id: String,
    val sender: String,
    val body: String,
    val simSubscriptionId: Int?,
    val simSlotIndex: Int?,
    val receivedAt: Long = System.currentTimeMillis(),
    val syncedToServer: Boolean = false,
    val syncError: String? = null
)

@Entity(tableName = "sim_configs")
data class SimConfigEntity(
    @PrimaryKey val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val carrierName: String,
    val countryIso: String,
    val mccMnc: String,
    val isEnabled: Boolean = true,
    val perMinuteLimit: Int = 15,
    val sentToday: Int = 0,
    val failedToday: Int = 0,
    val lastUsedAt: Long? = null
)

@Entity(
    tableName = "audit_logs",
    indices = [Index(value = ["timestamp"])]
)
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val category: String,
    val severity: String,
    val title: String,
    val detail: String
)

@Entity(tableName = "webhook_endpoints")
data class WebhookEndpointEntity(
    @PrimaryKey val id: String,
    val label: String,
    val url: String,
    val encryptedSigningSecret: String,
    val isEnabled: Boolean = true,
    val eventsCsv: String = "message.phone.received,message.phone.sent,message.phone.delivered,message.send.failed,phone.heartbeat.online",
    val createdAt: Long = System.currentTimeMillis(),
    val lastStatusCode: Int? = null,
    val lastError: String? = null,
    val lastTriggeredAt: Long? = null
)

@Entity(
    tableName = "webhook_deliveries",
    indices = [Index(value = ["attemptedAt"])]
)
data class WebhookDeliveryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val webhookId: String,
    val eventType: String,
    val targetUrl: String,
    val httpStatus: Int?,
    val success: Boolean,
    val responseNote: String?,
    val attemptedAt: Long = System.currentTimeMillis()
)

/**
 * Multi-company / multi-project sender line (WhatsApp session, Android SIM slot, or Gmail/SMTP).
 * Strictly private & free for internal ALO Labs products and companies.
 */
@Entity(
    tableName = "sender_channels",
    indices = [
        Index(value = ["companyCode"]),
        Index(value = ["channelType"]),
        Index(value = ["isActive"])
    ]
)
data class SenderChannelEntity(
    @PrimaryKey val id: String,
    val companyCode: String,
    val label: String,
    val channelType: String, // WHATSAPP, ANDROID_SIM, GMAIL_SMTP
    val addressOrPhone: String,
    val simSubscriptionId: Int? = null,
    val whatsappBridgeUrl: String = "",
    val smtpHost: String = "",
    val smtpPort: Int = 587,
    val smtpUsername: String = "",
    val encryptedSmtpSecret: String = "",
    val priorityOrder: Int = 1,
    val isActive: Boolean = true,
    val supportsOtp: Boolean = true,
    val isPrivateLocked: Boolean = true,
    val sentCount: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long? = null
)

/**
 * Local zero-cost OTP challenge store (hashed SHA-256 verification, zero paid SaaS dependency).
 */
@Entity(
    tableName = "otp_records",
    indices = [
        Index(value = ["recipientPhone"]),
        Index(value = ["recipientEmail"]),
        Index(value = ["createdAt"])
    ]
)
data class OtpRecordEntity(
    @PrimaryKey val id: String,
    val companyCode: String,
    val projectId: String = "",
    val organizationId: String = "",
    val recipientPhone: String,
    val recipientEmail: String,
    val codeHash: String,
    val channelUsed: String, // WHATSAPP, ANDROID_SIM, GMAIL_SMTP, FALLBACK_SIM
    val senderChannelId: String? = null,
    val senderAddress: String = "",
    val deliveryNote: String = "",
    val status: String = "DISPATCHED", // DISPATCHED, VERIFIED, EXPIRED, FAILED
    val attempts: Int = 0,
    val maxAttempts: Int = 5,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long,
    val verifiedAt: Long? = null
)

/**
 * Connected free AI model gateway or coding agent endpoint (Ollama, Groq, OpenRouter free, etc.)
 * scoped to internal ALO companies.
 */
@Entity(
    tableName = "ai_gateways",
    indices = [Index(value = ["companyCode"]), Index(value = ["isActive"])]
)
data class AiGatewayEntity(
    @PrimaryKey val id: String,
    val companyCode: String,
    val name: String,
    val gatewayType: String, // AI_MODEL_GATEWAY, CODING_AGENT
    val endpointUrl: String,
    val modelId: String,
    val encryptedApiKey: String = "",
    val keyPrefix: String = "Keyless / Local",
    val isActive: Boolean = true,
    val isPrivateLocked: Boolean = true,
    val lastLatencyMs: Long? = null,
    val lastStatusNote: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * AloRE Engine open-source protocol & API contract blueprint record.
 */
@Entity(
    tableName = "alore_blueprints",
    indices = [Index(value = ["companyCode"]), Index(value = ["createdAt"])]
)
data class BlueprintAnalysisEntity(
    @PrimaryKey val id: String,
    val companyCode: String,
    val sourceRepoUrl: String,
    val engineBrand: String = "AloRE Engine",
    val detectedProtocol: String,
    val rebrandedEndpointPath: String,
    val generatedContractSummary: String,
    val aiAnalysisNote: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Offline SMS log record capturing message body, timestamp, recipient, and current
 * cellular delivery status for disconnected/offline tracking.
 */
@Entity(
    tableName = "sms_logs",
    indices = [
        Index(value = ["timestamp"]),
        Index(value = ["recipient"]),
        Index(value = ["deliveryStatus"])
    ]
)
data class SmsLogEntity(
    @PrimaryKey val id: String,
    val messageBody: String,
    val timestamp: Long = System.currentTimeMillis(),
    val recipient: String,
    val deliveryStatus: String, // PENDING, SUBMITTED, SENT, DELIVERED, FAILED, RECEIVED, UNKNOWN
    val direction: String = "OUTBOUND", // OUTBOUND, INBOUND
    val simSubscriptionId: Int? = null,
    val errorReason: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)




/** Durable per-part outcomes. Null means no callback received, not success. */
@Entity(tableName = "sms_segments", primaryKeys = ["jobId", "partIndex"],
    indices = [Index(value = ["jobId"])])
data class SmsSegmentEntity(
    val jobId: String,
    val partIndex: Int,
    val totalParts: Int,
    val simSubscriptionId: Int?,
    val submittedAt: Long,
    val sentResult: String? = null,
    val deliveryResult: String? = null,
    val errorReason: String? = null,
    val updatedAt: Long = submittedAt
)
