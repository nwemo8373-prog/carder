package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

@Database(
    entities = [
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        KnowledgeChunkEntity::class,
        LearningLinkEntity::class,
        AiModelEntity::class,
        ApiKeyEntity::class,
        ApiUsageLogEntity::class,
        FeedbackEntryEntity::class,
        ServiceToggleEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class NegmDatabase : RoomDatabase() {
    abstract fun negmDao(): NegmDao

    companion object {
        @Volatile
        private var INSTANCE: NegmDatabase? = null

        fun getInstance(context: Context): NegmDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context): NegmDatabase {
            lateinit var db: NegmDatabase
            db = Room.databaseBuilder(
                context,
                NegmDatabase::class.java,
                "negm_ai_platform.db"
            ).addCallback(object : Callback() {
                override fun onCreate(sqlDb: SupportSQLiteDatabase) {
                    super.onCreate(sqlDb)
                    CoroutineScope(Dispatchers.IO).launch {
                        seedInitialConfiguration(db.negmDao())
                    }
                }
            }).build()
            return db
        }

        private suspend fun seedInitialConfiguration(dao: NegmDao) {
            val defaultModels = listOf(
                AiModelEntity(
                    id = "negm-1",
                    displayName = "NEGM-1 (Open-Weights + LoRA + RAG)",
                    provider = "NEGM_CORE",
                    modelId = "negm-1",
                    version = "1.0.0",
                    status = "ACTIVE",
                    thinkingLevel = "LOW",
                    supportsVision = false,
                    supportsImageGen = false
                ),
                AiModelEntity(
                    id = "gemini-4-hydrogen",
                    displayName = "NEGM Core v4 (Flagship)",
                    provider = "NEGM_CORE",
                    modelId = "gemini-4-hydrogen",
                    version = "2026.12-prod",
                    status = "ACTIVE",
                    thinkingLevel = "LOW",
                    supportsVision = true,
                    supportsImageGen = false
                ),
                AiModelEntity(
                    id = "gemini-3.5-flash-lite",
                    displayName = "NEGM Flash Lite (Ultra-Fast)",
                    provider = "NEGM_CORE",
                    modelId = "gemini-3.5-flash-lite",
                    version = "2026.12-prod",
                    status = "ACTIVE",
                    thinkingLevel = "MINIMAL",
                    supportsVision = true,
                    supportsImageGen = false
                ),
                AiModelEntity(
                    id = "gemini-3.8-flash",
                    displayName = "NEGM Balanced v3.8",
                    provider = "NEGM_CORE",
                    modelId = "gemini-3.8-flash",
                    version = "2026.12-prod",
                    status = "STANDBY",
                    thinkingLevel = "LOW",
                    supportsVision = true,
                    supportsImageGen = false
                ),
                AiModelEntity(
                    id = "gemini-4-argon",
                    displayName = "NEGM Reasoning Pro",
                    provider = "NEGM_CORE",
                    modelId = "gemini-4-argon",
                    version = "2026.12-prod",
                    status = "STANDBY",
                    thinkingLevel = "LOW",
                    supportsVision = true,
                    supportsImageGen = false
                ),
                AiModelEntity(
                    id = "gemini-nano-banana-2.1",
                    displayName = "NEGM Image Studio v2.1",
                    provider = "NEGM_VISION",
                    modelId = "gemini-nano-banana-2.1",
                    version = "2026.12-prod",
                    status = "ACTIVE",
                    thinkingLevel = "MINIMAL",
                    supportsVision = true,
                    supportsImageGen = true
                )
            )
            defaultModels.forEach { dao.upsertModel(it) }

            val defaultServices = listOf(
                ServiceToggleEntity(
                    serviceKey = "ai_core",
                    displayName = "AI Core Engine",
                    description = "Bilingual Arabic/English chat, code generation & file analysis",
                    enabled = true
                ),
                ServiceToggleEntity(
                    serviceKey = "rag_engine",
                    displayName = "Internet Knowledge RAG",
                    description = "Retrieve grounded chunks from indexed websites, YouTube, TikTok & docs",
                    enabled = true
                ),
                ServiceToggleEntity(
                    serviceKey = "link_intel",
                    displayName = "Link Intelligence API",
                    description = "Live URL fetching, content extraction, keywords & JSON output",
                    enabled = true
                ),
                ServiceToggleEntity(
                    serviceKey = "image_intel",
                    displayName = "Image Analysis & OCR",
                    description = "Vision scene/object detection, OCR text extraction & Q&A",
                    enabled = true
                ),
                ServiceToggleEntity(
                    serviceKey = "image_gen",
                    displayName = "Image Studio Generation",
                    description = "Text-to-image synthesis via Nano Banana 2.1",
                    enabled = true
                ),
                ServiceToggleEntity(
                    serviceKey = "rate_limiter",
                    displayName = "API Rate Limiter",
                    description = "Enforce per-key request/minute quotas in Developer Center",
                    enabled = true
                )
            )
            defaultServices.forEach { dao.upsertServiceToggle(it) }

            val tokenSuffix = UUID.randomUUID().toString().replace("-", "").take(24)
            dao.insertApiKey(
                ApiKeyEntity(
                    label = "Default Developer Key",
                    apiKey = "ngm_live_$tokenSuffix",
                    rateLimitPerMin = 60,
                    requestsCount = 0,
                    isActive = true
                )
            )

            dao.insertSession(
                ChatSessionEntity(
                    title = "NEGM AI Core Session",
                    modelId = "gemini-4-hydrogen"
                )
            )
        }
    }
}
