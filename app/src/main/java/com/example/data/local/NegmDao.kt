package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NegmDao {
    // Chat Sessions & Messages
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChatSessionEntity): Long

    @Query("UPDATE chat_sessions SET updatedAt = :updatedAt, title = :title WHERE id = :sessionId")
    suspend fun updateSessionMeta(sessionId: Long, title: String, updatedAt: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    suspend fun getMessagesOnce(sessionId: Long): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET rating = :rating, correctionNote = :correction WHERE id = :messageId")
    suspend fun updateMessageFeedback(messageId: Long, rating: Int, correction: String)

    // Knowledge Chunks (RAG)
    @Query("SELECT * FROM knowledge_chunks ORDER BY addedAt DESC")
    fun observeKnowledgeChunks(): Flow<List<KnowledgeChunkEntity>>

    @Query("SELECT * FROM knowledge_chunks")
    suspend fun getAllKnowledgeChunksOnce(): List<KnowledgeChunkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertKnowledgeChunks(chunks: List<KnowledgeChunkEntity>)

    @Query("DELETE FROM knowledge_chunks WHERE sourceUrl = :sourceUrl")
    suspend fun deleteChunksByUrl(sourceUrl: String)

    @Query("DELETE FROM knowledge_chunks WHERE id = :id")
    suspend fun deleteChunkById(id: Long)

    // Learning Links
    @Query("SELECT * FROM learning_links ORDER BY lastSyncedAt DESC")
    fun observeLearningLinks(): Flow<List<LearningLinkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLearningLink(link: LearningLinkEntity): Long

    @Query("DELETE FROM learning_links WHERE id = :id")
    suspend fun deleteLearningLink(id: Long)

    // Models
    @Query("SELECT * FROM ai_models ORDER BY totalCalls DESC, displayName ASC")
    fun observeModels(): Flow<List<AiModelEntity>>

    @Query("SELECT * FROM ai_models WHERE id = :id LIMIT 1")
    suspend fun getModelById(id: String): AiModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: AiModelEntity)

    @Query("UPDATE ai_models SET status = :status WHERE id = :id")
    suspend fun updateModelStatus(id: String, status: String)

    @Query("UPDATE ai_models SET totalCalls = totalCalls + 1, avgLatencyMs = CASE WHEN totalCalls = 0 THEN :latency ELSE ((avgLatencyMs * totalCalls) + :latency) / (totalCalls + 1) END WHERE modelId = :modelId")
    suspend fun recordModelCall(modelId: String, latency: Long)

    @Query("DELETE FROM ai_models WHERE id = :id AND provider NOT IN ('NEGM_CORE', 'NEGM_VISION', 'FIREBASE_AI')")
    suspend fun deleteCustomModel(id: String)

    // API Keys
    @Query("SELECT * FROM api_keys ORDER BY createdAt DESC")
    fun observeApiKeys(): Flow<List<ApiKeyEntity>>

    @Query("SELECT * FROM api_keys WHERE isActive = 1 LIMIT 1")
    suspend fun getFirstActiveApiKey(): ApiKeyEntity?

    @Query("SELECT * FROM api_keys WHERE apiKey = :key AND isActive = 1 LIMIT 1")
    suspend fun findActiveApiKey(key: String): ApiKeyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertApiKey(key: ApiKeyEntity): Long

    @Query("UPDATE api_keys SET isActive = :active WHERE id = :id")
    suspend fun toggleApiKey(id: Long, active: Boolean)

    @Query("UPDATE api_keys SET requestsCount = requestsCount + 1 WHERE id = :id")
    suspend fun incrementApiKeyUsage(id: Long)

    @Query("DELETE FROM api_keys WHERE id = :id")
    suspend fun deleteApiKey(id: Long)

    // Usage & Error Logs
    @Query("SELECT * FROM api_usage_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeUsageLogs(): Flow<List<ApiUsageLogEntity>>

    @Query("SELECT * FROM api_usage_logs ORDER BY timestamp DESC")
    suspend fun getUsageLogsOnce(): List<ApiUsageLogEntity>

    @Query("SELECT * FROM api_usage_logs WHERE errorMessage != '' ORDER BY timestamp DESC LIMIT 50")
    fun observeErrorLogs(): Flow<List<ApiUsageLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsageLog(log: ApiUsageLogEntity)

    @Query("DELETE FROM api_usage_logs")
    suspend fun clearUsageLogs()

    // Feedback Learning System
    @Query("SELECT * FROM feedback_entries ORDER BY createdAt DESC")
    fun observeFeedbackEntries(): Flow<List<FeedbackEntryEntity>>

    @Query("SELECT * FROM feedback_entries WHERE reviewStatus = 'APPROVED' ORDER BY createdAt DESC")
    suspend fun getApprovedFeedbackOnce(): List<FeedbackEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFeedbackEntry(entry: FeedbackEntryEntity): Long

    @Query("UPDATE feedback_entries SET reviewStatus = :status, datasetVersion = :version WHERE id = :id")
    suspend fun updateFeedbackStatus(id: Long, status: String, version: String)

    // Service Toggles
    @Query("SELECT * FROM service_toggles ORDER BY serviceKey ASC")
    fun observeServiceToggles(): Flow<List<ServiceToggleEntity>>

    @Query("SELECT * FROM service_toggles WHERE serviceKey = :key LIMIT 1")
    suspend fun getServiceToggle(key: String): ServiceToggleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertServiceToggle(toggle: ServiceToggleEntity)

    @Update
    suspend fun updateServiceToggle(toggle: ServiceToggleEntity)
}
