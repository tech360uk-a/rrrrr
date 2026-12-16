package com.example.gateway.calling.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BoundProjectDao {
    @Query("SELECT * FROM bound_projects ORDER BY createdAt ASC")
    fun observeProjects(): Flow<List<BoundProjectEntity>>

    @Query("SELECT * FROM bound_projects WHERE isActive = 1")
    suspend fun getActiveProjects(): List<BoundProjectEntity>

    @Query("SELECT * FROM bound_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): BoundProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: BoundProjectEntity)

    @Query("UPDATE bound_projects SET isActive = :active WHERE id = :id")
    suspend fun setActive(id: String, active: Boolean)

    @Query("UPDATE bound_projects SET lastUsedAt = :usedAt WHERE id = :id")
    suspend fun markUsed(id: String, usedAt: Long)

    @Query("UPDATE bound_projects SET encryptedApiKey = '', encryptedWebhookSecret = '', isActive = 0 " +
        "WHERE encryptedApiKey LIKE 'RAW:%' OR encryptedWebhookSecret LIKE 'RAW:%'")
    suspend fun purgeLegacyPlaintextKeys()

    @Query("DELETE FROM bound_projects WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface CallDao {
    @Query("SELECT * FROM call_records ORDER BY startedAt DESC LIMIT 100")
    fun observeRecentCalls(): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_records WHERE branchId = :branchId ORDER BY startedAt DESC LIMIT 100")
    fun observeCallsByBranch(branchId: String): Flow<List<CallRecordEntity>>

    @Query("SELECT * FROM call_records WHERE callId = :callId LIMIT 1")
    suspend fun getCallById(callId: String): CallRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCall(record: CallRecordEntity)

    @Query("UPDATE call_records SET rating = :rating, studentFeedback = :feedback WHERE callId = :callId")
    suspend fun updateStudentFeedback(callId: String, rating: Int, feedback: String?)

    @Query(
        "UPDATE call_records SET counselorNotes = :notes, followUpTaskTitle = :taskTitle, " +
            "followUpDayOffset = :dayOffset WHERE callId = :callId"
    )
    suspend fun updateCounselorNotes(
        callId: String,
        notes: String,
        taskTitle: String?,
        dayOffset: Int?
    )

    @Query("SELECT * FROM call_callbacks ORDER BY createdAt DESC LIMIT 50")
    fun observeCallbacks(): Flow<List<CallCallbackEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCallback(callback: CallCallbackEntity)

    @Query("UPDATE call_callbacks SET status = :status WHERE id = :id")
    suspend fun updateCallbackStatus(id: String, status: String)

    @Query("SELECT * FROM call_timeline_events ORDER BY createdAt DESC LIMIT 100")
    fun observeTimelineEvents(): Flow<List<CallTimelineEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTimelineEvent(event: CallTimelineEventEntity)
}
