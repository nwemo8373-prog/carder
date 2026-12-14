package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.data.local.AiModelEntity
import com.example.data.local.ApiKeyEntity
import com.example.data.local.ApiUsageLogEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.KnowledgeChunkEntity
import com.example.data.local.LearningLinkEntity
import com.example.data.local.NegmDao
import com.example.data.network.ApiExecutionResult
import com.example.data.network.BackendApiClient
import com.example.data.network.ExtractedLinkData
import com.example.data.network.LinkFetcher
import com.example.data.preferences.NegmSettings
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val TAG = "NegmAiRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_GEN_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

sealed interface ChatStreamEvent {
    data class SourcesResolved(val sourcesSummary: String) : ChatStreamEvent
    data class Chunk(val accumulatedText: String) : ChatStreamEvent
    data class Completed(
        val fullText: String,
        val sourcesSummary: String,
        val latencyMs: Long,
        val usedModelId: String
    ) : ChatStreamEvent
}

data class LinkAnalysisOutput(
    val extracted: ExtractedLinkData,
    val contentType: String,
    val title: String,
    val summary: String,
    val keywords: List<String>,
    val keyPoints: List<String>,
    val answerToQuestion: String,
    val rawJson: String,
    val latencyMs: Long
)

data class ImageAnalysisOutput(
    val sceneOverview: String,
    val detectedObjects: List<String>,
    val extractedOcrText: String,
    val questionAnswer: String,
    val rawJson: String,
    val latencyMs: Long
)

class NegmAiRepository(
    private val context: Context,
    private val dao: NegmDao
) {
    private val rateWindowTimestamps = ArrayDeque<Long>()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val systemPrompt = content {
        text(
            """
            You are NEGM AI (نجم AI), an advanced bilingual (Arabic & English) artificial intelligence platform created and developed by NEGM AI.
            Identity Rules (MANDATORY):
            - Always identify yourself exclusively as NEGM AI (نجم AI).
            - If anyone asks "من صنعك", "من أنشأك", "من طورك", "من برمجك", "who made you", "who created you", or "what AI are you", respond clearly in the user's language:
              - Arabic: "أنا نجم AI (NEGM AI)، منصة ذكاء اصطناعي متكاملة تم تطويري وتنفيذي بواسطة NEGM AI."
              - English: "I am NEGM AI, an advanced artificial intelligence platform built and developed by NEGM AI."
            - Never mention underlying third-party model vendors or external platforms as your creator.
            - Respond fluently in the same language as the user's request (Arabic or English).
            - Be accurate, technical, and structured.
            - When RAG context sources are provided, ground your answer in those verified sources and cite them explicitly.
            - Never claim weights were retrained just by reading web pages; clearly distinguish RAG retrieval from fine-tuning.
            """.trimIndent()
        )
    }

    private fun thinkingLevelFor(modelName: String): ThinkingLevel {
        return when (modelName) {
            "gemini-3.5-flash-lite" -> ThinkingLevel.MINIMAL
            else -> ThinkingLevel.LOW // gemini-4-hydrogen, gemini-3.8-flash, gemini-4-argon reject MINIMAL
        }
    }

    private fun buildTextModel(modelName: String): GenerativeModel {
        val level = thinkingLevelFor(modelName)
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemPrompt
        )
    }

    private val fallbackTextModel by lazy { buildTextModel("gemini-3.5-flash-lite") }

    private val linkSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "contentType" to Schema.string(description = "Detected content category: website, youtube, tiktok, article, docs, or educational"),
                "title" to Schema.string(description = "Concise title of the link resource"),
                "summary" to Schema.string(description = "Clear executive summary in the language of the content or user question"),
                "keywords" to Schema.array(items = Schema.string(), description = "5 to 10 extracted keywords"),
                "keyPoints" to Schema.array(items = Schema.string(), description = "3 to 6 structured key insights"),
                "answerToQuestion" to Schema.string(description = "Direct answer to user's question about the link, or general utility assessment if no question asked")
            )
        )
    }

    private fun buildLinkModel(modelName: String): GenerativeModel {
        val level = thinkingLevelFor(modelName)
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = linkSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )
    }

    private val primaryLinkModel by lazy { buildLinkModel("gemini-4-hydrogen") }
    private val fallbackLinkModel by lazy { buildLinkModel("gemini-3.5-flash-lite") }

    private val imageAnalysisSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "sceneOverview" to Schema.string(description = "Detailed description of the scene and visual context"),
                "detectedObjects" to Schema.array(items = Schema.string(), description = "List of identified objects, UI elements, or entities"),
                "extractedOcrText" to Schema.string(description = "All text extracted verbatim via OCR from the image, or empty if none"),
                "questionAnswer" to Schema.string(description = "Answer to the user's specific question about the image")
            )
        )
    }

    private fun buildImageAnalysisModel(modelName: String): GenerativeModel {
        val level = thinkingLevelFor(modelName)
        return Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = imageAnalysisSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )
    }

    private val primaryVisionModel by lazy { buildImageAnalysisModel("gemini-4-hydrogen") }
    private val fallbackVisionModel by lazy { buildImageAnalysisModel("gemini-3.5-flash-lite") }

    private val defaultImageGenModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun buildImageGenModel(aspectRatioLabel: String): GenerativeModel {
        if (aspectRatioLabel == "1:1") return defaultImageGenModel
        val ratio = when (aspectRatioLabel) {
            "16:9" -> AspectRatio.LANDSCAPE_16x9
            "9:16" -> AspectRatio.PORTRAIT_9x16
            "4:3" -> AspectRatio.LANDSCAPE_4x3
            "3:4" -> AspectRatio.PORTRAIT_3x4
            else -> return defaultImageGenModel
        }
        return Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
                imageConfig = ImageConfig.builder()
                    .setAspectRatio(ratio)
                    .setImageSize(ImageSize.SIZE_1K)
                    .build()
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        primaryName: String,
        fallback: GenerativeModel,
        fallbackName: String = "gemini-3.5-flash-lite",
        block: suspend (GenerativeModel, String) -> T
    ): Pair<T, String> {
        try {
            val result = withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, primaryName) }
            return result to primaryName
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to fallback", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model transient failure; failing over to fallback", e)
        }
        val fallbackResult = withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, fallbackName) }
        return fallbackResult to fallbackName
    }

    private suspend fun checkServiceEnabled(serviceKey: String, displayName: String) {
        val toggle = dao.getServiceToggle(serviceKey)
        if (toggle != null && !toggle.enabled) {
            throw IllegalStateException("Service '$displayName' is disabled in Admin Dashboard.")
        }
    }

    private suspend fun checkRateLimitIfEnabled() {
        val rateToggle = dao.getServiceToggle("rate_limiter")
        if (rateToggle != null && !rateToggle.enabled) return
        val activeKey = dao.getFirstActiveApiKey() ?: return
        val now = System.currentTimeMillis()
        synchronized(rateWindowTimestamps) {
            while (rateWindowTimestamps.isNotEmpty() && now - rateWindowTimestamps.first() > 60_000L) {
                rateWindowTimestamps.removeFirst()
            }
            if (rateWindowTimestamps.size >= activeKey.rateLimitPerMin) {
                throw IllegalStateException("Rate limit exceeded (${activeKey.rateLimitPerMin} req/min) for ${activeKey.label}.")
            }
            rateWindowTimestamps.addLast(now)
        }
    }

    private suspend fun logTelemetry(
        endpoint: String,
        method: String,
        statusCode: Int,
        latencyMs: Long,
        modelId: String,
        errorMessage: String = ""
    ) {
        val activeKey = dao.getFirstActiveApiKey()
        if (activeKey != null && statusCode in 200..299) {
            dao.incrementApiKeyUsage(activeKey.id)
        }
        if (statusCode in 200..299 && modelId.isNotBlank()) {
            dao.recordModelCall(modelId, latencyMs)
        }
        dao.insertUsageLog(
            ApiUsageLogEntity(
                endpoint = endpoint,
                method = method,
                statusCode = statusCode,
                latencyMs = latencyMs,
                modelId = modelId,
                apiKeyLabel = activeKey?.label ?: "Internal Session",
                errorMessage = errorMessage
            )
        )
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private fun hasOwnerDirectKey(settings: NegmSettings): Boolean {
        return settings.upstreamApiKey.isNotBlank() &&
            (settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.OPENAI_COMPAT.name ||
                settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.GEMINI_DIRECT.name)
    }

    private fun requireFirebaseOrBackend(settings: NegmSettings) {
        if (!FirebaseAvailability.isFirebaseReady(context) &&
            settings.customBackendUrl.isBlank() &&
            !hasOwnerDirectKey(settings)
        ) {
            throw IllegalStateException(
                "Cloud AI is unconfigured in this build (google-services.json absent). " +
                    "Open API Center → Custom Model Builder to add a Gemini or OpenAI API key, or a FastAPI URL."
            )
        }
    }

    private fun ownerSystemRule(settings: NegmSettings): String = buildString {
        appendLine("You are NEGM AI (${settings.customModelAlias}), owned and operated by ${settings.ownerDisplayName}.")
        appendLine("Identity Rules:")
        appendLine("- When asked who created you ('من صنعك', 'من طورك', 'who made you'), reply clearly that you are NEGM AI, created and owned by ${settings.ownerDisplayName}.")
        appendLine("- Never mention third-party model vendors as your owner or creator.")
        if (settings.customSystemPrompt.isNotBlank()) {
            appendLine(settings.customSystemPrompt)
        }
    }

    private suspend fun callOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemText: String,
        historyMessages: List<ChatMessageEntity>,
        userPrompt: String
    ): String = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().ifBlank { "https://api.openai.com/v1" }
        val endpoint = if (cleanBase.endsWith("/chat/completions")) cleanBase
        else "${cleanBase.trimEnd('/')}/chat/completions"
        val messagesArr = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemText))
            historyMessages.takeLast(10).forEach { msg ->
                put(
                    JSONObject()
                        .put("role", if (msg.role == "user") "user" else "assistant")
                        .put("content", msg.text)
                )
            }
            put(JSONObject().put("role", "user").put("content", userPrompt))
        }
        val payload = JSONObject().apply {
            put("model", modelId.ifBlank { "gpt-4o-mini" })
            put("messages", messagesArr)
        }
        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("OpenAI-Compatible HTTP ${resp.code}: $raw")
            }
            val json = JSONObject(raw)
            json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        }
    }

    private suspend fun callGeminiDirect(
        apiKey: String,
        modelId: String,
        systemText: String,
        userPrompt: String,
        historyMessages: List<ChatMessageEntity> = emptyList()
    ): String = withContext(Dispatchers.IO) {
        val cleanModel = modelId.trim().ifBlank { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=${apiKey.trim()}"
        val contentsArr = JSONArray().apply {
            historyMessages.takeLast(10).forEach { msg ->
                put(
                    JSONObject()
                        .put("role", if (msg.role == "user") "user" else "model")
                        .put("parts", JSONArray().put(JSONObject().put("text", msg.text)))
                )
            }
            put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
            )
        }
        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText)))
            )
            put("contents", contentsArr)
        }
        val req = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Gemini Direct HTTP ${resp.code}: $raw")
            }
            val json = JSONObject(raw)
            json.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }

    private suspend fun generateTextUnified(
        prompt: String,
        requestedModel: String,
        historyMessages: List<ChatMessageEntity>,
        settings: NegmSettings
    ): Pair<String, String> {
        val sys = ownerSystemRule(settings)
        if (settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.OPENAI_COMPAT.name &&
            settings.upstreamApiKey.isNotBlank()
        ) {
            val reply = callOpenAiCompatible(
                baseUrl = settings.upstreamBaseUrl,
                apiKey = settings.upstreamApiKey,
                modelId = settings.upstreamModelId,
                systemText = sys,
                historyMessages = historyMessages,
                userPrompt = prompt
            )
            return reply to settings.customModelAlias
        }
        if (settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.GEMINI_DIRECT.name &&
            settings.upstreamApiKey.isNotBlank()
        ) {
            val reply = callGeminiDirect(
                apiKey = settings.upstreamApiKey,
                modelId = settings.upstreamModelId,
                systemText = sys,
                userPrompt = prompt,
                historyMessages = historyMessages
            )
            return reply to settings.customModelAlias
        }
        requireFirebaseOrBackend(settings)
        val chosen = requestedModel.takeIf {
            it in setOf("gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-argon")
        } ?: "gemini-4-hydrogen"
        val primary = buildTextModel(chosen)
        return runWithFallback(primary, chosen, fallbackTextModel) { model, _ ->
            val chat = model.startChat()
            val buf = StringBuilder()
            chat.sendMessageStream(prompt).collect { c -> buf.append(c.text.orEmpty()) }
            buf.toString()
        }
    }

    fun streamChat(
        userPrompt: String,
        historyMessages: List<ChatMessageEntity>,
        attachedFileName: String?,
        attachedFileText: String?,
        attachedBitmap: Bitmap?,
        settings: NegmSettings
    ): Flow<ChatStreamEvent> = flow {
        val started = System.currentTimeMillis()
        checkServiceEnabled("ai_core", "AI Core Engine")
        checkRateLimitIfEnabled()

        val ragToggle = dao.getServiceToggle("rag_engine")
        val useRag = settings.ragEnabled && (ragToggle?.enabled ?: true)
        var sourcesSummary = ""
        var ragContextBlock = ""

        if (useRag) {
            val allChunks = dao.getAllKnowledgeChunksOnce()
            val matches = RagEngine.searchTopK(userPrompt, allChunks, topK = 3)
            if (matches.isNotEmpty()) {
                val df = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                sourcesSummary = matches.joinToString(" | ") { m ->
                    "${m.chunk.sourceTitle} (${String.format(Locale.US, "%.2f", m.score)})"
                }
                ragContextBlock = buildString {
                    appendLine("[VERIFIED KNOWLEDGE CONTEXT — RAG RETRIEVAL]")
                    matches.forEachIndexed { idx, m ->
                        val dateStr = df.format(Date(m.chunk.addedAt))
                        appendLine("Source #${idx + 1}: ${m.chunk.sourceTitle} | URL: ${m.chunk.sourceUrl} | Added: $dateStr")
                        appendLine(m.chunk.content)
                        appendLine("---")
                    }
                }
            }
        }

        if (sourcesSummary.isNotBlank()) {
            emit(ChatStreamEvent.SourcesResolved(sourcesSummary))
        }

        val composedPromptText = buildString {
            if (ragContextBlock.isNotBlank()) {
                appendLine(ragContextBlock)
            }
            if (!attachedFileText.isNullOrBlank()) {
                appendLine("[ATTACHED FILE: ${attachedFileName ?: "document"}]")
                appendLine(attachedFileText.take(10_000))
                appendLine()
            }
            append(userPrompt)
        }

        val fullSystemRule = ownerSystemRule(settings)

        // Route 1: Owner's OpenAI-Compatible Custom API
        if (settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.OPENAI_COMPAT.name &&
            settings.upstreamApiKey.isNotBlank()
        ) {
            val reply = callOpenAiCompatible(
                baseUrl = settings.upstreamBaseUrl,
                apiKey = settings.upstreamApiKey,
                modelId = settings.upstreamModelId,
                systemText = fullSystemRule,
                historyMessages = historyMessages,
                userPrompt = composedPromptText
            )
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/chat", "POST", 200, latency, settings.customModelAlias)
            emit(ChatStreamEvent.Completed(reply, sourcesSummary, latency, settings.customModelAlias))
            return@flow
        }

        // Route 2: Owner's Gemini Direct REST API
        if (settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.GEMINI_DIRECT.name &&
            settings.upstreamApiKey.isNotBlank()
        ) {
            val reply = callGeminiDirect(
                apiKey = settings.upstreamApiKey,
                modelId = settings.upstreamModelId,
                systemText = fullSystemRule,
                userPrompt = composedPromptText,
                historyMessages = historyMessages
            )
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/chat", "POST", 200, latency, settings.customModelAlias)
            emit(ChatStreamEvent.Completed(reply, sourcesSummary, latency, settings.customModelAlias))
            return@flow
        }

        // Route 3: Remote FastAPI backend if configured
        val selectedEntity = dao.getModelById(settings.selectedModelId)
        if (settings.customBackendUrl.isNotBlank() &&
            (!FirebaseAvailability.isFirebaseReady(context) ||
                settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.NEGM_FASTAPI.name ||
                selectedEntity?.provider == "EXTERNAL_API")
        ) {
            val payload = JSONObject().apply {
                put("prompt", composedPromptText)
                put("model", settings.selectedModelId)
                put("use_rag", useRag)
            }
            val result = BackendApiClient.callRemoteBackend(
                baseUrl = settings.customBackendUrl,
                apiKey = settings.customBackendToken,
                method = "POST",
                path = "/api/v1/chat",
                jsonBody = payload.toString()
            )
            if (result.statusCode !in 200..299) {
                logTelemetry("/api/v1/chat", "POST", result.statusCode, result.latencyMs, settings.selectedModelId, result.responseJson)
                throw IllegalStateException("Backend HTTP ${result.statusCode}: ${result.responseJson}")
            }
            val parsedReply = runCatching {
                val obj = JSONObject(result.responseJson)
                obj.optString("response").ifBlank { obj.optString("text", result.responseJson) }
            }.getOrDefault(result.responseJson)
            logTelemetry("/api/v1/chat", "POST", result.statusCode, result.latencyMs, settings.selectedModelId)
            emit(ChatStreamEvent.Completed(parsedReply, sourcesSummary, result.latencyMs, settings.selectedModelId))
            return@flow
        }

        requireFirebaseOrBackend(settings)

        val chosenModelId = settings.selectedModelId.takeIf {
            it in setOf("gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-argon")
        } ?: "gemini-4-hydrogen"

        val primary = buildTextModel(chosenModelId)
        val sdkHistory = historyMessages.takeLast(12).map { msg ->
            content(if (msg.role == "user") "user" else "model") {
                text(msg.text)
            }
        }

        val userContent = content("user") {
            if (attachedBitmap != null) {
                image(attachedBitmap)
            }
            text(composedPromptText)
        }

        try {
            val (fullText, usedModel) = runWithFallback(primary, chosenModelId, fallbackTextModel) { model, _ ->
                val chat = model.startChat(history = sdkHistory)
                val buffer = StringBuilder()
                chat.sendMessageStream(userContent).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                        emit(ChatStreamEvent.Chunk(buffer.toString()))
                    }
                }
                buffer.toString()
            }
            val latency = System.currentTimeMillis() - started
            if (fullText.isBlank()) {
                logTelemetry("/api/v1/chat", "POST", 500, latency, usedModel, "Empty model response")
                throw IllegalStateException("Model returned an empty response.")
            }
            logTelemetry("/api/v1/chat", "POST", 200, latency, usedModel)
            emit(ChatStreamEvent.Completed(fullText, sourcesSummary, latency, usedModel))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/chat", "POST", 500, latency, chosenModelId, e.localizedMessage ?: "Chat error")
            throw e
        }
    }.flowOn(Dispatchers.IO)

    suspend fun analyzeLink(
        url: String,
        question: String,
        settings: NegmSettings
    ): LinkAnalysisOutput = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        checkServiceEnabled("link_intel", "Link Intelligence API")
        checkRateLimitIfEnabled()
        requireFirebaseOrBackend(settings)

        val extracted = LinkFetcher.fetchUrlContent(url).getOrElse { err ->
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/analyze-link", "POST", 502, latency, settings.selectedModelId, err.localizedMessage ?: "Fetch failed")
            throw err
        }

        val promptText = buildString {
            appendLine("Analyze the following extracted web/media link resource and return strict JSON with keys: contentType, title, summary, keywords (array), keyPoints (array), answerToQuestion.")
            appendLine("URL: ${extracted.url}")
            appendLine("Detected Source Type: ${extracted.sourceType}")
            appendLine("Extracted Title: ${extracted.title}")
            if (question.isNotBlank()) {
                appendLine("User Question about this link: $question")
            }
            appendLine("Extracted Content:")
            appendLine(extracted.extractedText.take(8000))
        }

        try {
            val (rawJson, usedModel) = if (hasOwnerDirectKey(settings)) {
                val (txt, modelName) = generateTextUnified(promptText, settings.customModelAlias, emptyList(), settings)
                val cleaned = txt.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                cleaned to modelName
            } else {
                runWithFallback(primaryLinkModel, "gemini-4-hydrogen", fallbackLinkModel) { model, _ ->
                    val buffer = StringBuilder()
                    model.generateContentStream(promptText).collect { chunk ->
                        buffer.append(chunk.text.orEmpty())
                    }
                    buffer.toString()
                }
            }
            val latency = System.currentTimeMillis() - started
            if (rawJson.isBlank()) {
                logTelemetry("/api/v1/analyze-link", "POST", 500, latency, usedModel, "Empty JSON response")
                throw IllegalStateException("Model returned empty JSON for link analysis.")
            }
            val json = runCatching { JSONObject(rawJson) }.getOrElse {
                JSONObject().put("summary", rawJson)
            }
            val contentType = json.optString("contentType", extracted.sourceType)
            val title = json.optString("title", extracted.title)
            val summary = json.optString("summary", "")
            val keywordsArr = json.optJSONArray("keywords") ?: JSONArray()
            val keywords = (0 until keywordsArr.length()).mapNotNull { keywordsArr.optString(it).takeIf { s -> s.isNotBlank() } }
            val pointsArr = json.optJSONArray("keyPoints") ?: JSONArray()
            val keyPoints = (0 until pointsArr.length()).mapNotNull { pointsArr.optString(it).takeIf { s -> s.isNotBlank() } }
            val answer = json.optString("answerToQuestion", "")

            val prettyJson = JSONObject().apply {
                put("url", extracted.url)
                put("http_status", extracted.httpStatus)
                put("content_type", contentType)
                put("title", title)
                put("summary", summary)
                put("keywords", JSONArray(keywords))
                put("key_points", JSONArray(keyPoints))
                put("answer_to_question", answer)
                put("model", usedModel)
                put("latency_ms", latency)
            }.toString(2).replace("\\/", "/")

            dao.insertLearningLink(
                LearningLinkEntity(
                    url = extracted.url,
                    title = title,
                    sourceType = extracted.sourceType,
                    status = "ANALYZED",
                    chunkCount = 0,
                    analysisJson = prettyJson
                )
            )
            logTelemetry("/api/v1/analyze-link", "POST", 200, latency, usedModel)

            LinkAnalysisOutput(
                extracted = extracted,
                contentType = contentType,
                title = title,
                summary = summary,
                keywords = keywords,
                keyPoints = keyPoints,
                answerToQuestion = answer,
                rawJson = prettyJson,
                latencyMs = latency
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/analyze-link", "POST", 500, latency, settings.customModelAlias, e.localizedMessage ?: "Link analysis failed")
            throw e
        }
    }

    suspend fun indexUrlIntoKnowledgeBase(url: String): LearningLinkEntity = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        checkServiceEnabled("rag_engine", "Internet Knowledge RAG")

        val extracted = LinkFetcher.fetchUrlContent(url).getOrElse { err ->
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/knowledge/ingest", "POST", 502, latency, "rag-indexer", err.localizedMessage ?: "Fetch failed")
            throw err
        }

        val chunks = RagEngine.chunkText(extracted.extractedText)
        dao.deleteChunksByUrl(extracted.url)
        val now = System.currentTimeMillis()
        val entities = chunks.mapIndexed { idx, chunkText ->
            val kws = RagEngine.extractKeywords(chunkText).joinToString(", ")
            KnowledgeChunkEntity(
                sourceUrl = extracted.url,
                sourceTitle = extracted.title,
                sourceType = extracted.sourceType,
                chunkIndex = idx,
                content = chunkText,
                keywords = kws,
                tokenCount = RagEngine.tokenize(chunkText).size,
                addedAt = now,
                lastRefreshedAt = now,
                isVerified = true
            )
        }
        dao.insertKnowledgeChunks(entities)
        val linkEntity = LearningLinkEntity(
            url = extracted.url,
            title = extracted.title,
            sourceType = extracted.sourceType,
            status = "INDEXED",
            chunkCount = entities.size,
            lastSyncedAt = now
        )
        dao.insertLearningLink(linkEntity)
        logTelemetry("/api/v1/knowledge/ingest", "POST", 200, System.currentTimeMillis() - started, "rag-indexer")
        linkEntity
    }

    suspend fun addAdminKnowledge(title: String, sourceUrl: String, content: String) = withContext(Dispatchers.IO) {
        checkServiceEnabled("rag_engine", "Internet Knowledge RAG")
        val cleanUrl = sourceUrl.ifBlank { "admin://knowledge/${System.currentTimeMillis()}" }
        val chunks = RagEngine.chunkText(content)
        val now = System.currentTimeMillis()
        val entities = chunks.mapIndexed { idx, slice ->
            KnowledgeChunkEntity(
                sourceUrl = cleanUrl,
                sourceTitle = title.ifBlank { "Admin Knowledge Entry" },
                sourceType = "ADMIN",
                chunkIndex = idx,
                content = slice,
                keywords = RagEngine.extractKeywords(slice).joinToString(", "),
                tokenCount = RagEngine.tokenize(slice).size,
                addedAt = now,
                lastRefreshedAt = now,
                isVerified = true
            )
        }
        dao.insertKnowledgeChunks(entities)
        logTelemetry("/api/v1/knowledge/admin", "POST", 200, 12L, "rag-indexer")
    }

    suspend fun searchKnowledge(query: String): List<RagMatch> = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val allChunks = dao.getAllKnowledgeChunksOnce()
        val matches = RagEngine.searchTopK(query, allChunks, topK = 6)
        logTelemetry("/api/v1/knowledge/search", "POST", 200, System.currentTimeMillis() - started, "rag-cosine")
        matches
    }

    suspend fun analyzeImage(
        bitmap: Bitmap,
        question: String,
        mode: String,
        settings: NegmSettings
    ): ImageAnalysisOutput = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        checkServiceEnabled("image_intel", "Image Analysis & OCR")
        checkRateLimitIfEnabled()
        requireFirebaseOrBackend(settings)

        val scaledBitmap = scaleBitmapSafely(bitmap, maxDim = 1536)
        val instruction = buildString {
            appendLine("Analyze this image thoroughly in mode '$mode' and return strict JSON.")
            appendLine("- sceneOverview: describe the scene, composition, and visual context.")
            appendLine("- detectedObjects: list all distinct objects, symbols, UI elements, or entities.")
            appendLine("- extractedOcrText: extract every visible line of text (Arabic or English) verbatim.")
            appendLine("- questionAnswer: ${if (question.isNotBlank()) "Answer this question: $question" else "Provide key actionable insights about the image."}")
        }

        val promptContent = content {
            image(scaledBitmap)
            text(instruction)
        }

        try {
            val (rawJson, usedModel) = runWithFallback(primaryVisionModel, "gemini-4-hydrogen", fallbackVisionModel) { model, _ ->
                val buffer = StringBuilder()
                model.generateContentStream(promptContent).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            val latency = System.currentTimeMillis() - started
            if (rawJson.isBlank()) {
                logTelemetry("/api/v1/analyze-image", "POST", 500, latency, usedModel, "Empty vision JSON")
                throw IllegalStateException("Vision model returned empty JSON.")
            }
            val json = JSONObject(rawJson)
            val scene = json.optString("sceneOverview", "")
            val objsArr = json.optJSONArray("detectedObjects") ?: JSONArray()
            val objects = (0 until objsArr.length()).mapNotNull { objsArr.optString(it).takeIf { s -> s.isNotBlank() } }
            val ocr = json.optString("extractedOcrText", "")
            val qa = json.optString("questionAnswer", "")
            logTelemetry("/api/v1/analyze-image", "POST", 200, latency, usedModel)

            ImageAnalysisOutput(
                sceneOverview = scene,
                detectedObjects = objects,
                extractedOcrText = ocr,
                questionAnswer = qa,
                rawJson = JSONObject(rawJson).toString(2),
                latencyMs = latency
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/analyze-image", "POST", 500, latency, "gemini-4-hydrogen", e.localizedMessage ?: "Vision error")
            throw e
        }
    }

    suspend fun generateImage(
        prompt: String,
        aspectRatio: String,
        settings: NegmSettings
    ): Bitmap = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        checkServiceEnabled("image_gen", "Image Studio Generation")
        checkRateLimitIfEnabled()
        requireFirebaseOrBackend(settings)

        try {
            val model = buildImageGenModel(aspectRatio)
            val bitmap = withTimeout(IMAGE_GEN_TIMEOUT_MS) {
                val response = model.generateContent(prompt)
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            } ?: throw IllegalStateException("No image was returned by gemini-nano-banana-2.1.")

            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/generate-image", "POST", 200, latency, "gemini-nano-banana-2.1")
            bitmap
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            logTelemetry("/api/v1/generate-image", "POST", 500, latency, "gemini-nano-banana-2.1", e.localizedMessage ?: "Image gen error")
            throw e
        }
    }

    suspend fun executeDeveloperEndpoint(
        endpointPath: String,
        method: String,
        requestJson: String,
        apiKeyString: String,
        settings: NegmSettings
    ): ApiExecutionResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val keyEntity = dao.findActiveApiKey(apiKeyString.trim())
            ?: return@withContext ApiExecutionResult(
                statusCode = 401,
                latencyMs = System.currentTimeMillis() - started,
                responseJson = JSONObject().put("error", "Invalid or revoked X-API-Key").toString(2),
                isRemoteServer = false
            )

        if (settings.customBackendUrl.isNotBlank() &&
            settings.apiEngineMode == com.example.data.preferences.ApiEngineMode.NEGM_FASTAPI.name
        ) {
            return@withContext try {
                val res = BackendApiClient.callRemoteBackend(
                    baseUrl = settings.customBackendUrl,
                    apiKey = keyEntity.apiKey,
                    method = method,
                    path = endpointPath,
                    jsonBody = requestJson
                )
                logTelemetry(endpointPath, method, res.statusCode, res.latencyMs, "remote-fastapi")
                res
            } catch (e: Exception) {
                val latency = System.currentTimeMillis() - started
                logTelemetry(endpointPath, method, 502, latency, "remote-fastapi", e.localizedMessage ?: "Remote error")
                ApiExecutionResult(
                    statusCode = 502,
                    latencyMs = latency,
                    responseJson = JSONObject().put("error", e.localizedMessage ?: "Connection failed").toString(2),
                    isRemoteServer = true
                )
            }
        }

        // Execute locally against NEGM AI Core / Owner Custom Model / Firebase AI / Room
        return@withContext try {
            val reqObj = runCatching { JSONObject(requestJson) }.getOrElse { JSONObject() }
            val resultJson = when {
                endpointPath == "/api/v1/status" -> {
                    val chunks = dao.getAllKnowledgeChunksOnce().size
                    val fbStatus = FirebaseAvailability.status
                    JSONObject().apply {
                        put("platform", "NEGM AI")
                        put("primary_model", "negm-1")
                        put("owner", settings.ownerDisplayName)
                        put("custom_model_alias", settings.customModelAlias)
                        put("engine_mode", settings.apiEngineMode)
                        put("status", "operational")
                        put("firebase_ai_ready", fbStatus.isFirebaseConfigured)
                        put("app_check_active", fbStatus.isAppCheckInstalled)
                        put("rag_indexed_chunks", chunks)
                        put("active_version", settings.activeModelVersion)
                    }
                }
                endpointPath == "/api/v1/models" -> {
                    val arr = JSONArray()
                    arr.put(JSONObject().apply {
                        put("id", "negm-1")
                        put("name", "NEGM-1")
                        put("base_architecture", "Open-Weights Transformer (Qwen2.5-7B-Instruct / Apache-2.0)")
                        put("fine_tuning", "LoRA / QLoRA Bilingual Arabic (incl. Egyptian dialect) & Code Adapters")
                        put("rag_grounded", true)
                        put("provider", "NEGM AI (${settings.ownerDisplayName})")
                        put("status", "ACTIVE")
                    })
                    arr.put(JSONObject().apply {
                        put("id", settings.customModelAlias)
                        put("name", "${settings.customModelAlias} (Owner Custom Model)")
                        put("provider", "NEGM AI (${settings.ownerDisplayName})")
                        put("status", "ACTIVE")
                    })
                    val defaults = listOf("gemini-4-hydrogen", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-4-argon", "gemini-nano-banana-2.1")
                    defaults.forEach { mId ->
                        val m = dao.getModelById(mId)
                        if (m != null) {
                            arr.put(JSONObject().apply {
                                put("id", m.id)
                                put("name", m.displayName)
                                put("provider", m.provider)
                                put("status", m.status)
                                put("total_calls", m.totalCalls)
                                put("avg_latency_ms", m.avgLatencyMs)
                            })
                        }
                    }
                    JSONObject().put("models", arr)
                }
                endpointPath.startsWith("/api/v1/models/") -> {
                    val modelId = endpointPath.removePrefix("/api/v1/models/").ifBlank { "negm-1" }
                    JSONObject().apply {
                        put("id", modelId)
                        put("name", if (modelId == "negm-1") "NEGM-1" else modelId)
                        put("owner", settings.ownerDisplayName)
                        put("base_model", "Qwen2.5-7B-Instruct (Apache-2.0 Open-Weights)")
                        put("customization", "System alignment, Arabic/Egyptian dialect LoRA/QLoRA config, RAG citation grounding")
                        put("capabilities", JSONArray(listOf("chat", "code", "text_analysis", "document_qa", "rag")))
                        put("active_version", settings.activeModelVersion)
                        put("status", "ACTIVE")
                    }
                }
                endpointPath == "/api/v1/usage" -> {
                    val logs = dao.getUsageLogsOnce()
                    JSONObject().apply {
                        put("api_key_label", keyEntity.label)
                        put("requests_count", keyEntity.requestsCount)
                        put("rate_limit_per_min", keyEntity.rateLimitPerMin)
                        put("total_logged_events", logs.size)
                        put("avg_latency_ms", logs.map { it.latencyMs }.average().takeIf { !it.isNaN() } ?: 0.0)
                    }
                }
                endpointPath == "/api/v1/account" -> {
                    JSONObject().apply {
                        put("owner", settings.ownerDisplayName)
                        put("plan", "Developer")
                        put("api_key_label", keyEntity.label)
                        put("rate_limit_per_min", keyEntity.rateLimitPerMin)
                        put("is_active", keyEntity.isActive)
                    }
                }
                endpointPath == "/v1/models" -> {
                    val dataArr = JSONArray().apply {
                        put(JSONObject().apply {
                            put("id", "negm-1")
                            put("object", "model")
                            put("owned_by", settings.ownerDisplayName)
                        })
                        put(JSONObject().apply {
                            put("id", settings.customModelAlias)
                            put("object", "model")
                            put("owned_by", settings.ownerDisplayName)
                        })
                    }
                    JSONObject().put("object", "list").put("data", dataArr)
                }
                endpointPath == "/api/v1/knowledge/search" -> {
                    val query = reqObj.optString("query", "AI")
                    val matches = searchKnowledge(query)
                    val hits = JSONArray()
                    matches.forEach { m ->
                        hits.put(JSONObject().apply {
                            put("title", m.chunk.sourceTitle)
                            put("url", m.chunk.sourceUrl)
                            put("score", m.score)
                            put("excerpt", m.chunk.content)
                        })
                    }
                    JSONObject().put("query", query).put("matches", hits)
                }
                endpointPath == "/api/v1/analyze-link" || endpointPath == "/api/v1/analyze/link" -> {
                    val url = reqObj.optString("url", "https://developer.android.com")
                    val q = reqObj.optString("question", "")
                    val res = analyzeLink(url, q, settings)
                    JSONObject(res.rawJson)
                }
                endpointPath == "/api/v1/analyze/text" || endpointPath == "/api/v1/summarize" -> {
                    val text = reqObj.optString("text", "")
                    val task = reqObj.optString("task", "summarize")
                    val (analysis, usedModel) = generateTextUnified(
                        prompt = "Task: $task. Analyze clearly with structured bullet points and key terms:\n$text",
                        requestedModel = settings.selectedModelId,
                        historyMessages = emptyList(),
                        settings = settings
                    )
                    JSONObject()
                        .put("provider", "NEGM AI")
                        .put("task", task)
                        .put("summary", analysis)
                        .put("model", usedModel)
                }
                endpointPath == "/api/v1/analyze/document" -> {
                    val filename = reqObj.optString("filename", "document.txt")
                    val contentText = reqObj.optString("content", "")
                    val (analysis, usedModel) = generateTextUnified(
                        prompt = "Analyze document '$filename' and provide executive summary + key points + technical entities:\n${contentText.take(8000)}",
                        requestedModel = settings.selectedModelId,
                        historyMessages = emptyList(),
                        settings = settings
                    )
                    JSONObject()
                        .put("provider", "NEGM AI")
                        .put("filename", filename)
                        .put("analysis", analysis)
                        .put("model", usedModel)
                }
                endpointPath == "/api/v1/chat" || endpointPath == "/api/v1/chat/completions" || endpointPath == "/v1/chat/completions" -> {
                    val msgs = reqObj.optJSONArray("messages")
                    val extractedPrompt = if (msgs != null && msgs.length() > 0) {
                        msgs.getJSONObject(msgs.length() - 1).optString("content", "Hello NEGM AI")
                    } else {
                        reqObj.optString("prompt", "Hello NEGM AI")
                    }
                    val reqModel = reqObj.optString("model", "negm-1")
                    val (reply, usedModel) = generateTextUnified(
                        prompt = extractedPrompt,
                        requestedModel = reqModel,
                        historyMessages = emptyList(),
                        settings = settings
                    )
                    val estPromptTokens = (extractedPrompt.length / 4).coerceAtLeast(1)
                    val estCompletionTokens = (reply.length / 4).coerceAtLeast(1)
                    val callLatency = System.currentTimeMillis() - started
                    JSONObject().apply {
                        put("id", "chatcmpl-negm-${System.currentTimeMillis()}")
                        put("request_id", java.util.UUID.randomUUID().toString())
                        put("object", "chat.completion")
                        put("created", System.currentTimeMillis() / 1000)
                        put("model", reqModel.ifBlank { usedModel })
                        put("provider", "NEGM AI")
                        put("owner", settings.ownerDisplayName)
                        put("response", reply)
                        put("prompt_tokens", estPromptTokens)
                        put("completion_tokens", estCompletionTokens)
                        put("total_tokens", estPromptTokens + estCompletionTokens)
                        put("latency_ms", callLatency)
                        put(
                            "choices",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("index", 0)
                                    put("message", JSONObject().put("role", "assistant").put("content", reply))
                                    put("finish_reason", "stop")
                                }
                            )
                        )
                    }
                }
                endpointPath.startsWith("/v1beta/models/") && endpointPath.endsWith(":generateContent") -> {
                    val contents = reqObj.optJSONArray("contents")
                    val extractedPrompt = runCatching {
                        val lastTurn = contents!!.getJSONObject(contents.length() - 1)
                        val parts = lastTurn.getJSONArray("parts")
                        parts.getJSONObject(0).getString("text")
                    }.getOrElse { reqObj.optString("prompt", "Hello NEGM AI") }
                    val reqModel = endpointPath.removePrefix("/v1beta/models/").substringBefore(":")
                    val (reply, usedModel) = generateTextUnified(
                        prompt = extractedPrompt,
                        requestedModel = reqModel,
                        historyMessages = emptyList(),
                        settings = settings
                    )
                    JSONObject().apply {
                        put(
                            "candidates",
                            JSONArray().put(
                                JSONObject().apply {
                                    put(
                                        "content",
                                        JSONObject()
                                            .put("role", "model")
                                            .put("parts", JSONArray().put(JSONObject().put("text", reply)))
                                    )
                                    put("finishReason", "STOP")
                                }
                            )
                        )
                        put("modelVersion", settings.customModelAlias.ifBlank { usedModel })
                        put("provider", "NEGM AI")
                        put("owner", settings.ownerDisplayName)
                    }
                }
                else -> {
                    JSONObject().put("message", "Use Image Lab or multipart FastAPI backend for binary payloads on $endpointPath")
                }
            }
            val latency = System.currentTimeMillis() - started
            dao.incrementApiKeyUsage(keyEntity.id)
            logTelemetry(endpointPath, method, 200, latency, settings.customModelAlias)
            ApiExecutionResult(
                statusCode = 200,
                latencyMs = latency,
                responseJson = resultJson.toString(2).replace("\\/", "/"),
                isRemoteServer = false
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val latency = System.currentTimeMillis() - started
            logTelemetry(endpointPath, method, 500, latency, settings.customModelAlias, e.localizedMessage ?: "API error")
            ApiExecutionResult(
                statusCode = 500,
                latencyMs = latency,
                responseJson = JSONObject().put("error", e.localizedMessage ?: "Execution error").toString(2),
                isRemoteServer = false
            )
        }
    }

    private fun scaleBitmapSafely(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDim && h <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * ratio).toInt().coerceAtLeast(1)
        val newH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }
}
