package com.example.gateway.calling.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "bound_projects",
    indices = [Index(value = ["productCode"]), Index(value = ["isActive"])]
)
data class BoundProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val productCode: String,
    val baseUrl: String,
    val webhookUrl: String = "",
    val encryptedApiKey: String,
    val keyPrefix: String,
    val encryptedWebhookSecret: String = "",
    val assignedSimSubscriptionId: Int? = null,
    val senderPhoneLabel: String = "",
    val senderEmailAddress: String = "",
    val smtpHostLabel: String = "",
    val allowedChannelsCsv: String = "SMS,EMAIL,OTP,CALLING,WEBHOOK",
    val branchScope: String = "ALL",
    val isActive: Boolean = true,
    val isPrivateLocked: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val lastUsedAt: Long? = null
)

@Entity(
    tableName = "call_records",
    indices = [
        Index(value = ["startedAt"]),
        Index(value = ["branchId"]),
        Index(value = ["studentId"])
    ]
)
data class CallRecordEntity(
    @PrimaryKey val callId: String,
    val studentId: String,
    val studentName: String,
    val counselorId: String,
    val counselorName: String,
    val branchId: String,
    val callType: String,
    val direction: String,
    val status: String,
    val startedAt: Long = System.currentTimeMillis(),
    val connectedAt: Long? = null,
    val endedAt: Long? = null,
    val durationSeconds: Int = 0,
    val networkQuality: String = "UNKNOWN",
    val endedReason: String? = null,
    val rating: Int? = null,
    val studentFeedback: String? = null,
    val counselorNotes: String? = null,
    val followUpTaskTitle: String? = null,
    val followUpDayOffset: Int? = null,
    val transferredToCounselorId: String? = null,
    val escalatedToRole: String? = null,
    val syncedToServer: Boolean = false
)

@Entity(
    tableName = "call_callbacks",
    indices = [Index(value = ["createdAt"]), Index(value = ["branchId"])]
)
data class CallCallbackEntity(
    @PrimaryKey val id: String,
    val studentId: String,
    val studentName: String,
    val branchId: String,
    val preferredChannel: String,
    val preferredWindowDhaka: String,
    val note: String,
    val status: String = "PENDING",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "call_timeline_events",
    indices = [Index(value = ["createdAt"]), Index(value = ["branchId"])]
)
data class CallTimelineEventEntity(
    @PrimaryKey val id: String,
    val callId: String,
    val studentId: String,
    val branchId: String,
    val actorRole: String,
    val eventType: String,
    val summary: String,
    val createdAt: Long = System.currentTimeMillis()
)
