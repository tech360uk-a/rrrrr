package com.example.gateway.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

import com.example.gateway.calling.data.BoundProjectDao
import com.example.gateway.calling.data.BoundProjectEntity
import com.example.gateway.calling.data.CallCallbackEntity
import com.example.gateway.calling.data.CallDao
import com.example.gateway.calling.data.CallRecordEntity
import com.example.gateway.calling.data.CallTimelineEventEntity

@Database(
    entities = [
        SmsJobEntity::class,
        InboundSmsEntity::class,
        SimConfigEntity::class,
        AuditLogEntity::class,
        WebhookEndpointEntity::class,
        WebhookDeliveryEntity::class,
        BoundProjectEntity::class,
        CallRecordEntity::class,
        CallCallbackEntity::class,
        CallTimelineEventEntity::class,
        SenderChannelEntity::class,
        OtpRecordEntity::class,
        AiGatewayEntity::class,
        BlueprintAnalysisEntity::class,
        SmsLogEntity::class,
        SmsSegmentEntity::class
    ],
    version = 8,
    // Schema JSON is exported to app/schemas (see room.schemaLocation in
    // app/build.gradle.kts) and committed, so migration diffs are reviewable.
    exportSchema = true
)
abstract class AloGatewayDatabase : RoomDatabase() {
    abstract fun smsJobDao(): SmsJobDao
    abstract fun inboundSmsDao(): InboundSmsDao
    abstract fun simConfigDao(): SimConfigDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun webhookDao(): WebhookDao
    abstract fun boundProjectDao(): BoundProjectDao
    abstract fun callDao(): CallDao
    abstract fun senderChannelDao(): SenderChannelDao
    abstract fun otpRecordDao(): OtpRecordDao
    abstract fun aiGatewayDao(): AiGatewayDao
    abstract fun blueprintAnalysisDao(): BlueprintAnalysisDao
    abstract fun smsLogDao(): SmsLogDao
    abstract fun smsSegmentDao(): SmsSegmentDao

    companion object {
        @Volatile
        private var INSTANCE: AloGatewayDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `webhook_endpoints` (
                        `id` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `url` TEXT NOT NULL,
                        `encryptedSigningSecret` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `eventsCsv` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastStatusCode` INTEGER,
                        `lastError` TEXT,
                        `lastTriggeredAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `webhook_deliveries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `webhookId` TEXT NOT NULL,
                        `eventType` TEXT NOT NULL,
                        `targetUrl` TEXT NOT NULL,
                        `httpStatus` INTEGER,
                        `success` INTEGER NOT NULL,
                        `responseNote` TEXT,
                        `attemptedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_webhook_deliveries_attemptedAt` ON `webhook_deliveries` (`attemptedAt`)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bound_projects` (
                        `id` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `productCode` TEXT NOT NULL,
                        `baseUrl` TEXT NOT NULL,
                        `webhookUrl` TEXT NOT NULL,
                        `encryptedApiKey` TEXT NOT NULL,
                        `keyPrefix` TEXT NOT NULL,
                        `encryptedWebhookSecret` TEXT NOT NULL,
                        `assignedSimSubscriptionId` INTEGER,
                        `senderPhoneLabel` TEXT NOT NULL,
                        `senderEmailAddress` TEXT NOT NULL,
                        `smtpHostLabel` TEXT NOT NULL,
                        `allowedChannelsCsv` TEXT NOT NULL,
                        `branchScope` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `isPrivateLocked` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastUsedAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bound_projects_productCode` ON `bound_projects` (`productCode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bound_projects_isActive` ON `bound_projects` (`isActive`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `call_records` (
                        `callId` TEXT NOT NULL,
                        `studentId` TEXT NOT NULL,
                        `studentName` TEXT NOT NULL,
                        `counselorId` TEXT NOT NULL,
                        `counselorName` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `callType` TEXT NOT NULL,
                        `direction` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `startedAt` INTEGER NOT NULL,
                        `connectedAt` INTEGER,
                        `endedAt` INTEGER,
                        `durationSeconds` INTEGER NOT NULL,
                        `networkQuality` TEXT NOT NULL,
                        `endedReason` TEXT,
                        `rating` INTEGER,
                        `studentFeedback` TEXT,
                        `counselorNotes` TEXT,
                        `followUpTaskTitle` TEXT,
                        `followUpDayOffset` INTEGER,
                        `transferredToCounselorId` TEXT,
                        `escalatedToRole` TEXT,
                        `syncedToServer` INTEGER NOT NULL,
                        PRIMARY KEY(`callId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_records_startedAt` ON `call_records` (`startedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_records_branchId` ON `call_records` (`branchId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_records_studentId` ON `call_records` (`studentId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `call_callbacks` (
                        `id` TEXT NOT NULL,
                        `studentId` TEXT NOT NULL,
                        `studentName` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `preferredChannel` TEXT NOT NULL,
                        `preferredWindowDhaka` TEXT NOT NULL,
                        `note` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_callbacks_createdAt` ON `call_callbacks` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_callbacks_branchId` ON `call_callbacks` (`branchId`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `call_timeline_events` (
                        `id` TEXT NOT NULL,
                        `callId` TEXT NOT NULL,
                        `studentId` TEXT NOT NULL,
                        `branchId` TEXT NOT NULL,
                        `actorRole` TEXT NOT NULL,
                        `eventType` TEXT NOT NULL,
                        `summary` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_timeline_events_createdAt` ON `call_timeline_events` (`createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_call_timeline_events_branchId` ON `call_timeline_events` (`branchId`)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sender_channels` (
                        `id` TEXT NOT NULL,
                        `companyCode` TEXT NOT NULL,
                        `label` TEXT NOT NULL,
                        `channelType` TEXT NOT NULL,
                        `addressOrPhone` TEXT NOT NULL,
                        `simSubscriptionId` INTEGER,
                        `whatsappBridgeUrl` TEXT NOT NULL,
                        `smtpHost` TEXT NOT NULL,
                        `smtpPort` INTEGER NOT NULL,
                        `smtpUsername` TEXT NOT NULL,
                        `encryptedSmtpSecret` TEXT NOT NULL,
                        `priorityOrder` INTEGER NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `supportsOtp` INTEGER NOT NULL,
                        `isPrivateLocked` INTEGER NOT NULL,
                        `sentCount` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `lastUsedAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sender_channels_companyCode` ON `sender_channels` (`companyCode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sender_channels_channelType` ON `sender_channels` (`channelType`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sender_channels_isActive` ON `sender_channels` (`isActive`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `otp_records` (
                        `id` TEXT NOT NULL,
                        `companyCode` TEXT NOT NULL,
                        `recipientPhone` TEXT NOT NULL,
                        `recipientEmail` TEXT NOT NULL,
                        `codeHash` TEXT NOT NULL,
                        `channelUsed` TEXT NOT NULL,
                        `senderChannelId` TEXT,
                        `senderAddress` TEXT NOT NULL,
                        `deliveryNote` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `attempts` INTEGER NOT NULL,
                        `maxAttempts` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `expiresAt` INTEGER NOT NULL,
                        `verifiedAt` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_otp_records_recipientPhone` ON `otp_records` (`recipientPhone`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_otp_records_recipientEmail` ON `otp_records` (`recipientEmail`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_otp_records_createdAt` ON `otp_records` (`createdAt`)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `ai_gateways` (
                        `id` TEXT NOT NULL,
                        `companyCode` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `gatewayType` TEXT NOT NULL,
                        `endpointUrl` TEXT NOT NULL,
                        `modelId` TEXT NOT NULL,
                        `encryptedApiKey` TEXT NOT NULL,
                        `keyPrefix` TEXT NOT NULL,
                        `isActive` INTEGER NOT NULL,
                        `isPrivateLocked` INTEGER NOT NULL,
                        `lastLatencyMs` INTEGER,
                        `lastStatusNote` TEXT,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_gateways_companyCode` ON `ai_gateways` (`companyCode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_ai_gateways_isActive` ON `ai_gateways` (`isActive`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `alore_blueprints` (
                        `id` TEXT NOT NULL,
                        `companyCode` TEXT NOT NULL,
                        `sourceRepoUrl` TEXT NOT NULL,
                        `engineBrand` TEXT NOT NULL,
                        `detectedProtocol` TEXT NOT NULL,
                        `rebrandedEndpointPath` TEXT NOT NULL,
                        `generatedContractSummary` TEXT NOT NULL,
                        `aiAnalysisNote` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_alore_blueprints_companyCode` ON `alore_blueprints` (`companyCode`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_alore_blueprints_createdAt` ON `alore_blueprints` (`createdAt`)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sms_logs` (
                        `id` TEXT NOT NULL,
                        `messageBody` TEXT NOT NULL,
                        `timestamp` INTEGER NOT NULL,
                        `recipient` TEXT NOT NULL,
                        `deliveryStatus` TEXT NOT NULL,
                        `direction` TEXT NOT NULL,
                        `simSubscriptionId` INTEGER,
                        `errorReason` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_logs_timestamp` ON `sms_logs` (`timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_logs_recipient` ON `sms_logs` (`recipient`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_logs_deliveryStatus` ON `sms_logs` (`deliveryStatus`)")
            }
        }

        internal val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_jobs ADD COLUMN idempotencyScope TEXT NOT NULL DEFAULT 'LEGACY'")
                db.execSQL("ALTER TABLE sms_jobs ADD COLUMN payloadFingerprint TEXT NOT NULL DEFAULT ''")
                // Preserve all old rows even if older versions accidentally used the same key.
                db.execSQL("UPDATE sms_jobs SET idempotencyScope = 'LEGACY:' || id")
                db.execSQL("DROP INDEX IF EXISTS index_sms_jobs_idempotencyKey")
                db.execSQL("CREATE UNIQUE INDEX index_sms_jobs_idempotencyScope_idempotencyKey ON sms_jobs(idempotencyScope, idempotencyKey)")
                db.execSQL("ALTER TABLE otp_records ADD COLUMN projectId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE otp_records ADD COLUMN organizationId TEXT NOT NULL DEFAULT ''")
            }
        }

        internal val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS sms_segments (
                    jobId TEXT NOT NULL, partIndex INTEGER NOT NULL, totalParts INTEGER NOT NULL,
                    simSubscriptionId INTEGER, submittedAt INTEGER NOT NULL, sentResult TEXT,
                    deliveryResult TEXT, errorReason TEXT, updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(jobId, partIndex))""".trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sms_segments_jobId ON sms_segments(jobId)")
            }
        }

        fun getInstance(context: Context): AloGatewayDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AloGatewayDatabase::class.java,
                    "alo_gateway_db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
