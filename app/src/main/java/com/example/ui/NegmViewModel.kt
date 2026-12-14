package com.example.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.ChatStreamEvent
import com.example.data.ai.FirebaseAvailability
import com.example.data.ai.FirebaseRuntimeStatus
import com.example.data.ai.ImageAnalysisOutput
import com.example.data.ai.LinkAnalysisOutput
import com.example.data.ai.NegmAiRepository
import com.example.data.ai.RagMatch
import com.example.data.auth.NegmGoogleAuthHelper
import com.example.data.auth.OwnerAuthState
import com.example.data.local.AiModelEntity
import com.example.data.local.ApiKeyEntity
import com.example.data.local.ApiUsageLogEntity
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.FeedbackEntryEntity
import com.example.data.local.KnowledgeChunkEntity
import com.example.data.local.LearningLinkEntity
import com.example.data.local.NegmDatabase
import com.example.data.local.ServiceToggleEntity
import com.example.data.network.ApiExecutionResult
import com.example.data.network.NegmLocalHttpServer
import com.example.data.preferences.ApiEngineMode
import com.example.data.preferences.NegmPreferences
import com.example.data.preferences.NegmSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

private const val TAG = "NegmViewModel"

sealed interface AsyncUiState<out T> {
    data object Idle : AsyncUiState<Nothing>
    data object Loading : AsyncUiState<Nothing>
    data class Success<T>(val data: T) : AsyncUiState<T>
    data class Error(val message: String) : AsyncUiState<Nothing>
}

data class ChatAttachment(
    val fileName: String? = null,
    val fileText: String? = null,
    val bitmap: Bitmap? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class NegmViewModel(application: Application) : AndroidViewModel(application) {
    private val db = NegmDatabase.getInstance(application)
    private val dao = db.negmDao()
    private val prefs = NegmPreferences(application)
    private val repo = NegmAiRepository(application, dao)

    val settings: StateFlow<NegmSettings> = prefs.settingsFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        NegmSettings()
    )

    val sessions: StateFlow<List<ChatSessionEntity>> = dao.observeSessions().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        emptyList()
    )

    private val _activeSessionId = MutableStateFlow<Long?>(null)
    val activeSessionId: StateFlow<Long?> = _activeSessionId.asStateFlow()

    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId.flatMapLatest { sid ->
        if (sid == null) flowOf(emptyList()) else dao.observeMessages(sid)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val knowledgeChunks: StateFlow<List<KnowledgeChunkEntity>> = dao.observeKnowledgeChunks().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val learningLinks: StateFlow<List<LearningLinkEntity>> = dao.observeLearningLinks().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val models: StateFlow<List<AiModelEntity>> = dao.observeModels().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val apiKeys: StateFlow<List<ApiKeyEntity>> = dao.observeApiKeys().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val usageLogs: StateFlow<List<ApiUsageLogEntity>> = dao.observeUsageLogs().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val errorLogs: StateFlow<List<ApiUsageLogEntity>> = dao.observeErrorLogs().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val feedbackEntries: StateFlow<List<FeedbackEntryEntity>> = dao.observeFeedbackEntries().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val serviceToggles: StateFlow<List<ServiceToggleEntity>> = dao.observeServiceToggles().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    // Owner Google Sign-In Auth State
    private val _ownerAuthState = MutableStateFlow(NegmGoogleAuthHelper.currentOwnerState(application))
    val ownerAuthState: StateFlow<OwnerAuthState> = _ownerAuthState.asStateFlow()

    // Chat Streaming State
    private val _isChatStreaming = MutableStateFlow(false)
    val isChatStreaming: StateFlow<Boolean> = _isChatStreaming.asStateFlow()

    private val _streamingText = MutableStateFlow("")
    val streamingText: StateFlow<String> = _streamingText.asStateFlow()

    private val _streamingSources = MutableStateFlow("")
    val streamingSources: StateFlow<String> = _streamingSources.asStateFlow()

    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    private val _attachment = MutableStateFlow<ChatAttachment?>(null)
    val attachment: StateFlow<ChatAttachment?> = _attachment.asStateFlow()

    // Link Intelligence & Knowledge Engine State
    private val _linkState = MutableStateFlow<AsyncUiState<LinkAnalysisOutput>>(AsyncUiState.Idle)
    val linkState: StateFlow<AsyncUiState<LinkAnalysisOutput>> = _linkState.asStateFlow()

    private val _ingestState = MutableStateFlow<AsyncUiState<String>>(AsyncUiState.Idle)
    val ingestState: StateFlow<AsyncUiState<String>> = _ingestState.asStateFlow()

    private val _ragResults = MutableStateFlow<List<RagMatch>>(emptyList())
    val ragResults: StateFlow<List<RagMatch>> = _ragResults.asStateFlow()

    // Image Lab State
    private val _selectedAnalysisBitmap = MutableStateFlow<Bitmap?>(null)
    val selectedAnalysisBitmap: StateFlow<Bitmap?> = _selectedAnalysisBitmap.asStateFlow()

    private val _imageAnalysisState = MutableStateFlow<AsyncUiState<ImageAnalysisOutput>>(AsyncUiState.Idle)
    val imageAnalysisState: StateFlow<AsyncUiState<ImageAnalysisOutput>> = _imageAnalysisState.asStateFlow()

    private val _imageGenState = MutableStateFlow<AsyncUiState<Bitmap>>(AsyncUiState.Idle)
    val imageGenState: StateFlow<AsyncUiState<Bitmap>> = _imageGenState.asStateFlow()

    // Developer Center State
    private val _apiTestState = MutableStateFlow<AsyncUiState<ApiExecutionResult>>(AsyncUiState.Idle)
    val apiTestState: StateFlow<AsyncUiState<ApiExecutionResult>> = _apiTestState.asStateFlow()

    // Dataset Export State
    private val _exportedDataset = MutableStateFlow<String?>(null)
    val exportedDataset: StateFlow<String?> = _exportedDataset.asStateFlow()

    // Embedded Local HTTP API + Web Portal Server
    private val localHttpServer = NegmLocalHttpServer(repo) { settings.value }
    private val _isLocalServerRunning = MutableStateFlow(false)
    val isLocalServerRunning: StateFlow<Boolean> = _isLocalServerRunning.asStateFlow()

    private val _localServerUrl = MutableStateFlow("")
    val localServerUrl: StateFlow<String> = _localServerUrl.asStateFlow()

    private val _localServerError = MutableStateFlow<String?>(null)
    val localServerError: StateFlow<String?> = _localServerError.asStateFlow()

    init {
        viewModelScope.launch {
            sessions.collect { list ->
                if (_activeSessionId.value == null && list.isNotEmpty()) {
                    _activeSessionId.value = list.first().id
                }
            }
        }
    }

    fun attemptSilentGoogleSignIn(context: Context) {
        NegmGoogleAuthHelper.attemptAutoSignIn(context, viewModelScope) { state ->
            _ownerAuthState.value = state
            if (state.isSignedIn && state.displayName.isNotBlank()) {
                val cur = settings.value
                viewModelScope.launch {
                    prefs.setCustomApiModelConfig(
                        engineMode = cur.apiEngineMode,
                        modelAlias = cur.customModelAlias,
                        upstreamBaseUrl = cur.upstreamBaseUrl,
                        upstreamModelId = cur.upstreamModelId,
                        upstreamApiKey = cur.upstreamApiKey,
                        customSystemPrompt = cur.customSystemPrompt,
                        ownerDisplayName = state.displayName
                    )
                }
            }
        }
    }

    fun signInWithGoogle(context: Context) {
        NegmGoogleAuthHelper.signInWithGoogle(
            context = context,
            scope = viewModelScope,
            onLoading = { loading ->
                _ownerAuthState.value = _ownerAuthState.value.copy(isLoading = loading, errorMessage = null)
            },
            onSuccess = { state ->
                _ownerAuthState.value = state
                val cur = settings.value
                viewModelScope.launch {
                    prefs.setCustomApiModelConfig(
                        engineMode = cur.apiEngineMode,
                        modelAlias = cur.customModelAlias,
                        upstreamBaseUrl = cur.upstreamBaseUrl,
                        upstreamModelId = cur.upstreamModelId,
                        upstreamApiKey = cur.upstreamApiKey,
                        customSystemPrompt = cur.customSystemPrompt,
                        ownerDisplayName = state.displayName.ifBlank { cur.ownerDisplayName }
                    )
                }
            },
            onError = { err ->
                _ownerAuthState.value = _ownerAuthState.value.copy(isLoading = false, errorMessage = err)
            }
        )
    }

    fun signOutOwner(context: Context) {
        NegmGoogleAuthHelper.signOut(context, viewModelScope) { state ->
            _ownerAuthState.value = state
        }
    }

    fun saveCustomApiModelConfig(
        engineMode: String,
        modelAlias: String,
        upstreamBaseUrl: String,
        upstreamModelId: String,
        upstreamApiKey: String,
        customSystemPrompt: String,
        ownerDisplayName: String
    ) {
        viewModelScope.launch {
            val cleanAlias = modelAlias.trim().ifBlank { "negm-owner-v1" }
            prefs.setCustomApiModelConfig(
                engineMode = engineMode,
                modelAlias = cleanAlias,
                upstreamBaseUrl = upstreamBaseUrl,
                upstreamModelId = upstreamModelId,
                upstreamApiKey = upstreamApiKey,
                customSystemPrompt = customSystemPrompt,
                ownerDisplayName = ownerDisplayName
            )
            val providerTag = when (engineMode) {
                ApiEngineMode.OPENAI_COMPAT.name -> "OWNER_OPENAI_API"
                ApiEngineMode.GEMINI_DIRECT.name -> "OWNER_GEMINI_API"
                ApiEngineMode.NEGM_FASTAPI.name -> "OWNER_FASTAPI"
                else -> "NEGM_CORE"
            }
            dao.upsertModel(
                AiModelEntity(
                    id = "owner_custom_api",
                    displayName = "$cleanAlias (Owner API)",
                    provider = providerTag,
                    modelId = upstreamModelId.trim().ifBlank { cleanAlias },
                    version = "owner-1.0",
                    status = "ACTIVE",
                    thinkingLevel = "LOW",
                    supportsVision = false,
                    supportsImageGen = false,
                    endpointUrl = upstreamBaseUrl.trim()
                )
            )
        }
    }

    fun toggleLocalApiServer() {
        if (localHttpServer.isRunning) {
            localHttpServer.stop()
            _isLocalServerRunning.value = false
            _localServerUrl.value = ""
            _localServerError.value = null
        } else {
            val res = localHttpServer.start(8088)
            res.onSuccess {
                _isLocalServerRunning.value = true
                _localServerUrl.value = localHttpServer.getDisplayBaseUrl()
                _localServerError.value = null
            }.onFailure { err ->
                _isLocalServerRunning.value = false
                _localServerError.value = err.localizedMessage ?: "Failed to start local API server"
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        localHttpServer.stop()
    }

    fun getFirebaseStatus(): FirebaseRuntimeStatus = FirebaseAvailability.status

    fun selectSession(sessionId: Long) {
        _activeSessionId.value = sessionId
        _chatError.value = null
    }

    fun createNewSession() {
        viewModelScope.launch {
            val id = dao.insertSession(
                ChatSessionEntity(
                    title = "Session ${sessions.value.size + 1}",
                    modelId = settings.value.selectedModelId
                )
            )
            _activeSessionId.value = id
            _chatError.value = null
        }
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            dao.deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                _activeSessionId.value = sessions.value.firstOrNull { it.id != sessionId }?.id
            }
        }
    }

    fun attachFile(uri: Uri) {
        viewModelScope.launch {
            try {
                val (name, content) = withContext(Dispatchers.IO) {
                    val cr = getApplication<Application>().contentResolver
                    var displayName = "attached_file"
                    cr.query(uri, null, null, null, null)?.use { cursor ->
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && cursor.moveToFirst()) {
                            displayName = cursor.getString(idx) ?: displayName
                        }
                    }
                    val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                    val lower = displayName.lowercase()
                    val extracted = when {
                        lower.endsWith(".docx") -> extractDocxText(bytes)
                        lower.endsWith(".pdf") -> extractPdfTextFallback(bytes)
                        else -> bytes.toString(Charsets.UTF_8)
                    }
                    displayName to extracted.take(15_000)
                }
                _attachment.value = (_attachment.value ?: ChatAttachment()).copy(
                    fileName = name,
                    fileText = content
                )
            } catch (e: Exception) {
                _chatError.value = "Failed to read file: ${e.localizedMessage}"
            }
        }
    }

    private fun extractDocxText(bytes: ByteArray): String {
        val sb = StringBuilder()
        runCatching {
            java.util.zip.ZipInputStream(bytes.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val xml = zis.readBytes().toString(Charsets.UTF_8)
                        val cleaned = xml
                            .replace(Regex("</w:p>"), "\n")
                            .replace(Regex("<[^>]+>"), " ")
                            .replace(Regex("[ \\t]+"), " ")
                            .trim()
                        sb.append(cleaned)
                        break
                    }
                    entry = zis.nextEntry
                }
            }
        }
        return sb.toString().ifBlank { "Unable to extract readable text from DOCX archive." }
    }

    private fun extractPdfTextFallback(bytes: ByteArray): String {
        val raw = bytes.toString(Charsets.ISO_8859_1)
        val parenMatches = Regex("\\(([^()]{2,200})\\)\\s*Tj").findAll(raw)
            .map { it.groupValues[1] }
            .joinToString(" ")
        if (parenMatches.isNotBlank()) return parenMatches
        val printable = raw.replace(Regex("[^\\x20-\\x7E\\n\\r\\t\\u0600-\\u06FF]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return printable.ifBlank { "PDF appears image-based or compressed; connect FastAPI Document Analyzer for full PDF parsing." }
    }

    fun attachChatImage(uri: Uri) {
        viewModelScope.launch {
            try {
                val bmp = decodeBitmapFromUri(uri)
                _attachment.value = (_attachment.value ?: ChatAttachment()).copy(bitmap = bmp)
            } catch (e: Exception) {
                _chatError.value = "Failed to load image: ${e.localizedMessage}"
            }
        }
    }

    fun clearAttachment() {
        _attachment.value = null
    }

    fun sendChatMessage(prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() || _isChatStreaming.value) return
        viewModelScope.launch {
            _chatError.value = null
            _streamingText.value = ""
            _streamingSources.value = ""
            _isChatStreaming.value = true

            try {
                val currentSettings = settings.value
                val sessionId = _activeSessionId.value ?: dao.insertSession(
                    ChatSessionEntity(title = cleanPrompt.take(36), modelId = currentSettings.selectedModelId)
                ).also { _activeSessionId.value = it }

                val history = dao.getMessagesOnce(sessionId)
                val currentAttachment = _attachment.value
                _attachment.value = null

                dao.insertMessage(
                    ChatMessageEntity(
                        sessionId = sessionId,
                        role = "user",
                        text = cleanPrompt,
                        modelId = currentSettings.selectedModelId,
                        attachmentName = currentAttachment?.fileName
                            ?: if (currentAttachment?.bitmap != null) "Image attached" else ""
                    )
                )
                if (history.isEmpty()) {
                    dao.updateSessionMeta(sessionId, cleanPrompt.take(40), System.currentTimeMillis())
                }

                repo.streamChat(
                    userPrompt = cleanPrompt,
                    historyMessages = history,
                    attachedFileName = currentAttachment?.fileName,
                    attachedFileText = currentAttachment?.fileText,
                    attachedBitmap = currentAttachment?.bitmap,
                    settings = currentSettings
                ).collect { event ->
                    when (event) {
                        is ChatStreamEvent.SourcesResolved -> _streamingSources.value = event.sourcesSummary
                        is ChatStreamEvent.Chunk -> _streamingText.value = event.accumulatedText
                        is ChatStreamEvent.Completed -> {
                            dao.insertMessage(
                                ChatMessageEntity(
                                    sessionId = sessionId,
                                    role = "model",
                                    text = event.fullText,
                                    modelId = event.usedModelId,
                                    sourcesSummary = event.sourcesSummary,
                                    latencyMs = event.latencyMs
                                )
                            )
                            dao.updateSessionMeta(
                                sessionId,
                                history.firstOrNull()?.text?.take(40) ?: cleanPrompt.take(40),
                                System.currentTimeMillis()
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat streaming failed", e)
                _chatError.value = e.localizedMessage ?: "Failed to generate response."
            } finally {
                _isChatStreaming.value = false
                _streamingText.value = ""
                _streamingSources.value = ""
            }
        }
    }

    fun rateMessage(message: ChatMessageEntity, rating: Int, correction: String = "") {
        viewModelScope.launch {
            dao.updateMessageFeedback(message.id, rating, correction)
            val allMsgs = dao.getMessagesOnce(message.sessionId)
            val idx = allMsgs.indexOfFirst { it.id == message.id }
            val promptText = if (idx > 0) allMsgs[idx - 1].text else "Context Prompt"
            dao.insertFeedbackEntry(
                FeedbackEntryEntity(
                    messageId = message.id,
                    prompt = promptText,
                    originalResponse = message.text,
                    correctedResponse = correction.ifBlank { if (rating > 0) message.text else "" },
                    rating = rating,
                    reviewStatus = "PENDING",
                    datasetVersion = settings.value.datasetVersion
                )
            )
        }
    }

    // Link Intelligence & Internet Knowledge Engine
    fun analyzeLink(url: String, question: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _linkState.value = AsyncUiState.Loading
            try {
                val res = repo.analyzeLink(url.trim(), question.trim(), settings.value)
                _linkState.value = AsyncUiState.Success(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Link analysis failed", e)
                _linkState.value = AsyncUiState.Error(e.localizedMessage ?: "Link analysis failed.")
            }
        }
    }

    fun ingestUrlToKnowledge(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _ingestState.value = AsyncUiState.Loading
            try {
                val link = repo.indexUrlIntoKnowledgeBase(url.trim())
                _ingestState.value = AsyncUiState.Success("Indexed '${link.title}' (${link.chunkCount} chunks)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "URL ingestion failed", e)
                _ingestState.value = AsyncUiState.Error(e.localizedMessage ?: "URL ingestion failed.")
            }
        }
    }

    fun addManualKnowledge(title: String, sourceUrl: String, content: String) {
        if (content.isBlank()) return
        viewModelScope.launch {
            _ingestState.value = AsyncUiState.Loading
            try {
                repo.addAdminKnowledge(title.trim(), sourceUrl.trim(), content.trim())
                _ingestState.value = AsyncUiState.Success("Added verified admin knowledge entry.")
            } catch (e: Exception) {
                _ingestState.value = AsyncUiState.Error(e.localizedMessage ?: "Failed to add knowledge.")
            }
        }
    }

    fun deleteKnowledgeSource(sourceUrl: String, linkId: Long?) {
        viewModelScope.launch {
            dao.deleteChunksByUrl(sourceUrl)
            if (linkId != null) dao.deleteLearningLink(linkId)
        }
    }

    fun searchRag(query: String) {
        viewModelScope.launch {
            _ragResults.value = repo.searchKnowledge(query)
        }
    }

    // Image Intelligence & Studio
    fun selectImageForAnalysis(uri: Uri) {
        viewModelScope.launch {
            try {
                _selectedAnalysisBitmap.value = decodeBitmapFromUri(uri)
                _imageAnalysisState.value = AsyncUiState.Idle
            } catch (e: Exception) {
                _imageAnalysisState.value = AsyncUiState.Error("Unable to decode image: ${e.localizedMessage}")
            }
        }
    }

    fun setBitmapForAnalysis(bitmap: Bitmap) {
        _selectedAnalysisBitmap.value = bitmap
        _imageAnalysisState.value = AsyncUiState.Idle
    }

    fun runImageAnalysis(question: String, mode: String) {
        val bmp = _selectedAnalysisBitmap.value ?: return
        viewModelScope.launch {
            _imageAnalysisState.value = AsyncUiState.Loading
            try {
                val res = repo.analyzeImage(bmp, question.trim(), mode, settings.value)
                _imageAnalysisState.value = AsyncUiState.Success(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image analysis failed", e)
                _imageAnalysisState.value = AsyncUiState.Error(e.localizedMessage ?: "Image analysis failed.")
            }
        }
    }

    fun generateImage(prompt: String, aspectRatio: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _imageGenState.value = AsyncUiState.Loading
            try {
                val bmp = repo.generateImage(prompt.trim(), aspectRatio, settings.value)
                _imageGenState.value = AsyncUiState.Success(bmp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed", e)
                _imageGenState.value = AsyncUiState.Error(e.localizedMessage ?: "Image generation failed.")
            }
        }
    }

    // Developer API Center
    fun createApiKey(label: String, rateLimit: Int) {
        viewModelScope.launch {
            val tokenSuffix = UUID.randomUUID().toString().replace("-", "").take(24)
            dao.insertApiKey(
                ApiKeyEntity(
                    label = label.ifBlank { "API Key" },
                    apiKey = "ngm_live_$tokenSuffix",
                    rateLimitPerMin = rateLimit.coerceIn(5, 1000),
                    isActive = true
                )
            )
        }
    }

    fun toggleApiKey(key: ApiKeyEntity) {
        viewModelScope.launch { dao.toggleApiKey(key.id, !key.isActive) }
    }

    fun deleteApiKey(id: Long) {
        viewModelScope.launch { dao.deleteApiKey(id) }
    }

    fun testEndpoint(path: String, method: String, bodyJson: String, apiKey: String) {
        viewModelScope.launch {
            _apiTestState.value = AsyncUiState.Loading
            try {
                val res = repo.executeDeveloperEndpoint(path, method, bodyJson, apiKey, settings.value)
                _apiTestState.value = AsyncUiState.Success(res)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _apiTestState.value = AsyncUiState.Error(e.localizedMessage ?: "Endpoint execution failed.")
            }
        }
    }

    // Settings, Models, Services, Feedback Learning
    fun selectModel(modelId: String) {
        viewModelScope.launch { prefs.setSelectedModel(modelId) }
    }

    fun setRagEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setRagEnabled(enabled) }
    }

    fun setDarkTheme(dark: Boolean) {
        viewModelScope.launch { prefs.setDarkTheme(dark) }
    }

    fun saveCustomBackend(url: String, token: String) {
        viewModelScope.launch { prefs.setCustomBackend(url, token) }
    }

    fun addCustomModel(name: String, modelId: String, endpointUrl: String) {
        if (name.isBlank() || modelId.isBlank()) return
        viewModelScope.launch {
            dao.upsertModel(
                AiModelEntity(
                    id = "ext_${modelId.trim()}_${System.currentTimeMillis() % 10000}",
                    displayName = name.trim(),
                    provider = "EXTERNAL_API",
                    modelId = modelId.trim(),
                    version = "custom-1.0",
                    status = "ACTIVE",
                    thinkingLevel = "LOW",
                    supportsVision = false,
                    supportsImageGen = false,
                    endpointUrl = endpointUrl.trim()
                )
            )
        }
    }

    fun toggleModelStatus(model: AiModelEntity) {
        val next = when (model.status) {
            "ACTIVE" -> "STANDBY"
            "STANDBY" -> "DISABLED"
            else -> "ACTIVE"
        }
        viewModelScope.launch { dao.updateModelStatus(model.id, next) }
    }

    fun toggleService(toggle: ServiceToggleEntity) {
        viewModelScope.launch { dao.updateServiceToggle(toggle.copy(enabled = !toggle.enabled)) }
    }

    fun rollbackModelVersion(version: String) {
        viewModelScope.launch { prefs.setActiveModelVersion(version) }
    }

    fun clearLogs() {
        viewModelScope.launch { dao.clearUsageLogs() }
    }

    fun reviewFeedback(entry: FeedbackEntryEntity, approved: Boolean) {
        viewModelScope.launch {
            val status = if (approved) "APPROVED" else "REJECTED"
            dao.updateFeedbackStatus(entry.id, status, settings.value.datasetVersion)
        }
    }

    fun exportApprovedDatasetJsonl() {
        viewModelScope.launch {
            val approved = dao.getApprovedFeedbackOnce()
            val jsonl = approved.joinToString("\n") { item ->
                JSONObject().apply {
                    put("prompt", item.prompt)
                    put("completion", item.correctedResponse.ifBlank { item.originalResponse })
                    put("rating", item.rating)
                    put("dataset_version", item.datasetVersion)
                }.toString()
            }
            _exportedDataset.value = jsonl.ifBlank { "// No approved training examples yet. Approve feedback entries first." }
        }
    }

    fun dismissExportedDataset() {
        _exportedDataset.value = null
    }

    private suspend fun decodeBitmapFromUri(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val cr = getApplication<Application>().contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val src = ImageDecoder.createSource(cr, uri)
            ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                decoder.isMutableRequired = true
            }
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(cr, uri)
        }
    }
}
