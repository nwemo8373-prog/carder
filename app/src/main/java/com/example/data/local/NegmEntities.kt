package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val modelId: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val role: String, // "user" or "model"
    val text: String,
    val modelId: String,
    val sourcesSummary: String = "",
    val attachmentName: String = "",
    val latencyMs: Long = 0L,
    val rating: Int = 0, // 0 = unrated, 1 = helpful, -1 = unhelpful
    val correctionNote: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "knowledge_chunks")
data class KnowledgeChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sourceUrl: String,
    val sourceTitle: String,
    val sourceType: String, // WEB, YOUTUBE, TIKTOK, DOCS, ADMIN
    val chunkIndex: Int,
    val content: String,
    val keywords: String,
    val tokenCount: Int,
    val addedAt: Long = System.currentTimeMillis(),
    val lastRefreshedAt: Long = System.currentTimeMillis(),
    val isVerified: Boolean = true
)

@Entity(tableName = "learning_links")
data class LearningLinkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val title: String,
    val sourceType: String, // YOUTUBE, TIKTOK, WEBSITE, ARTICLE, DOCS
    val status: String, // INDEXED, ANALYZED, FAILED
    val chunkCount: Int = 0,
    val autoRefreshHours: Int = 24,
    val lastSyncedAt: Long = System.currentTimeMillis(),
    val analysisJson: String = ""
)

@Entity(tableName = "ai_models")
data class AiModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val provider: String, // FIREBASE_AI, EXTERNAL_API, LOCAL_RAG
    val modelId: String,
    val version: String,
    val status: String, // ACTIVE, STANDBY, DISABLED
    val thinkingLevel: String,
    val supportsVision: Boolean,
    val supportsImageGen: Boolean,
    val endpointUrl: String = "",
    val totalCalls: Int = 0,
    val avgLatencyMs: Long = 0L
)

@Entity(tableName = "api_keys")
data class ApiKeyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val label: String,
    val apiKey: String,
    val rateLimitPerMin: Int = 60,
    val requestsCount: Int = 0,
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "api_usage_logs")
data class ApiUsageLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val endpoint: String,
    val method: String,
    val statusCode: Int,
    val latencyMs: Long,
    val modelId: String,
    val apiKeyLabel: String,
    val errorMessage: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "feedback_entries")
data class FeedbackEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val messageId: Long,
    val prompt: String,
    val originalResponse: String,
    val correctedResponse: String,
    val rating: Int, // 1 = positive, -1 = negative
    val reviewStatus: String = "PENDING", // PENDING, APPROVED, REJECTED
    val datasetVersion: String = "v1.0.0",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "service_toggles")
data class ServiceToggleEntity(
    @PrimaryKey val serviceKey: String,
    val displayName: String,
    val description: String,
    val enabled: Boolean = true
)
