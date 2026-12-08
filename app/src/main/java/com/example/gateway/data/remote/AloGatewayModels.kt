package com.example.gateway.data.remote

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class SimTelemetryDto(
    val subscriptionId: Int,
    val slotIndex: Int,
    val carrierName: String,
    val countryIso: String,
    val mccMnc: String,
    val isRoaming: Boolean,
    val isEnabled: Boolean,
    val signalLevel: Int,
    val signalDbm: Int?
)

@JsonClass(generateAdapter = true)
data class EnrollDeviceRequest(
    val enrollmentToken: String,
    val deviceId: String,
    val deviceName: String,
    val model: String,
    val manufacturer: String,
    val androidVersion: String,
    val appVersion: String,
    val sims: List<SimTelemetryDto>
)

@JsonClass(generateAdapter = true)
data class DevicePolicyDto(
    val pollingIntervalSeconds: Int? = null,
    val heartbeatIntervalSeconds: Int? = null,
    val maxMessagesPerMinute: Int? = null,
    val maxMessagesPerHour: Int? = null
)

@JsonClass(generateAdapter = true)
data class EnrollDeviceResponse(
    val ok: Boolean = false,
    val deviceId: String? = null,
    val organizationId: String? = null,
    val deviceToken: String? = null,
    val deviceSecret: String? = null,
    val tokenExpiresAt: Long? = null,
    val status: String? = null,
    val policy: DevicePolicyDto? = null,
    val message: String? = null,
    val error: String? = null
)

@JsonClass(generateAdapter = true)
data class HeartbeatRequest(
    val deviceId: String,
    val status: String,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val networkType: String,
    val signalDbm: Int?,
    val queueDepth: Int,
    val activeSimCount: Int,
    val rateLimitPerMinute: Int,
    val sims: List<SimTelemetryDto>,
    val timestamp: Long
)

@JsonClass(generateAdapter = true)
data class HeartbeatResponse(
    val ok: Boolean = false,
    val status: String? = null,
    val pendingJobsCount: Int? = null,
    val policy: DevicePolicyDto? = null,
    val serverTime: Long? = null,
    val message: String? = null
)

@JsonClass(generateAdapter = true)
data class RotateTokenRequest(
    val deviceId: String,
    val reason: String = "scheduled_or_manual_rotation"
)

@JsonClass(generateAdapter = true)
data class RotateTokenResponse(
    val ok: Boolean = false,
    val deviceToken: String? = null,
    val deviceSecret: String? = null,
    val tokenExpiresAt: Long? = null,
    val message: String? = null
)

@JsonClass(generateAdapter = true)
data class RevokeDeviceRequest(
    val deviceId: String,
    val reason: String = "operator_revoked"
)

@JsonClass(generateAdapter = true)
data class ApiAckResponse(
    val ok: Boolean = false,
    val status: String? = null,
    val message: String? = null
)

@JsonClass(generateAdapter = true)
data class RemoteSmsJobDto(
    val jobId: String,
    val idempotencyKey: String? = null,
    val to: String,
    val message: String,
    val simSlot: Int? = null,
    val subscriptionId: Int? = null,
    val priority: Int? = 5,
    val scheduledAt: Long? = null,
    val maxRetries: Int? = 3,
    val campaignId: String? = null
)

@JsonClass(generateAdapter = true)
data class PollJobsResponse(
    val ok: Boolean = false,
    val jobs: List<RemoteSmsJobDto> = emptyList(),
    val serverTime: Long? = null,
    val message: String? = null
)

@JsonClass(generateAdapter = true)
data class ReportJobStatusRequest(
    val deviceId: String,
    val jobId: String,
    val status: String,
    val segmentCount: Int,
    val simSubscriptionId: Int?,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val timestamp: Long,
    val requestId: String
)

@JsonClass(generateAdapter = true)
data class InboundSmsPayload(
    val deviceId: String,
    val messageId: String,
    val from: String,
    val body: String,
    val subscriptionId: Int?,
    val slotIndex: Int?,
    val receivedAt: Long
)

// Public API v1 DTOs (/api/communication/v1)

@JsonClass(generateAdapter = true)
data class PublicHealthResponse(
    val ok: Boolean = false,
    val status: String? = null,
    val version: String? = null,
    val services: Map<String, Any?>? = null,
    val timestamp: String? = null
)

@JsonClass(generateAdapter = true)
data class SendSmsApiRequest(
    val to: String,
    val message: String,
    val idempotencyKey: String,
    val preferredDeviceId: String? = null
)

@JsonClass(generateAdapter = true)
data class SendEmailApiRequest(
    val to: String,
    val subject: String,
    val text: String,
    val html: String? = null
)

@JsonClass(generateAdapter = true)
data class SendOtpApiRequest(
    val recipient: String,
    val channel: String = "sms",
    val length: Int = 6
)

@JsonClass(generateAdapter = true)
data class VerifyOtpApiRequest(
    val recipient: String,
    val code: String
)

@JsonClass(generateAdapter = true)
data class PublicApiResponse(
    val ok: Boolean = false,
    val requestId: String? = null,
    val messageId: String? = null,
    val status: String? = null,
    val verified: Boolean? = null,
    val message: String? = null,
    val error: String? = null
)

@JsonClass(generateAdapter = true)
data class UsageSummaryResponse(
    val ok: Boolean = false,
    val smsCount: Long? = null,
    val emailCount: Long? = null,
    val whatsappCount: Long? = null,
    val otpCount: Long? = null,
    val apiRequests: Long? = null,
    val monthlyQuotaRemaining: Long? = null,
    val error: String? = null
)
