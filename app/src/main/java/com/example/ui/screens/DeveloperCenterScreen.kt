package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.network.BackendApiClient
import com.example.data.preferences.ApiEngineMode
import com.example.ui.AsyncUiState
import com.example.ui.NegmViewModel
import com.example.ui.components.ApiKeyUsageChartCard
import com.example.ui.components.CodeOrJsonBlock
import com.example.ui.components.NegmErrorBanner
import com.example.ui.components.NegmGlassCard
import com.example.ui.components.NegmStatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NegmEmerald
import com.example.ui.theme.NegmWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeveloperCenterScreen(
    viewModel: NegmViewModel,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Explorer", "My API", "Docs")

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiKeys by viewModel.apiKeys.collectAsStateWithLifecycle()
    val testState by viewModel.apiTestState.collectAsStateWithLifecycle()
    val isLocalServerRunning by viewModel.isLocalServerRunning.collectAsStateWithLifecycle()
    val localServerUrl by viewModel.localServerUrl.collectAsStateWithLifecycle()
    val localServerError by viewModel.localServerError.collectAsStateWithLifecycle()
    val ownerAuth by viewModel.ownerAuthState.collectAsStateWithLifecycle()

    var selectedEndpointIdx by remember { mutableIntStateOf(0) }
    val activeEndpoint = BackendApiClient.endpoints[selectedEndpointIdx]
    var requestPayload by remember(selectedEndpointIdx) { mutableStateOf(activeEndpoint.samplePayloadJson) }
    var snippetLang by remember { mutableStateOf("HTML") }
    var showNewKeyDialog by remember { mutableStateOf(false) }

    val activeKeyString = apiKeys.firstOrNull { it.isActive }?.apiKey ?: "ngm_live_demo"
    val activeEmbedUrl = localServerUrl.ifBlank { settings.customBackendUrl.ifBlank { "http://127.0.0.1:8088" } }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            tabs.forEachIndexed { idx, label ->
                SegmentedButton(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                    modifier = Modifier.testTag("dev_tab_$idx")
                ) {
                    Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        when (selectedTab) {
            0 -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    NegmGlassCard {
                        Text("NEGM · OpenAI · Gemini API Explorer", style = MaterialTheme.typography.titleLarge)
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BackendApiClient.endpoints.forEachIndexed { idx, ep ->
                                val shortLabel = ep.path
                                    .removePrefix("/api/v1")
                                    .removePrefix("/v1beta/models/")
                                    .removeSuffix(":generateContent")
                                FilterChip(
                                    selected = selectedEndpointIdx == idx,
                                    onClick = { selectedEndpointIdx = idx },
                                    label = {
                                        Text(
                                            "${ep.method} $shortLabel",
                                            fontFamily = JetBrainsMonoFamily,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            NegmStatusPill(
                                label = activeEndpoint.method,
                                color = if (activeEndpoint.method == "POST") MaterialTheme.colorScheme.primary else NegmEmerald
                            )
                            Text(
                                activeEndpoint.path,
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            activeEndpoint.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (activeEndpoint.method == "POST") {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = requestPayload,
                                onValueChange = { requestPayload = it },
                                label = { Text("JSON Request Body") },
                                minLines = 3,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("api_payload_input")
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = {
                                viewModel.testEndpoint(
                                    path = activeEndpoint.path,
                                    method = activeEndpoint.method,
                                    bodyJson = requestPayload,
                                    apiKey = activeKeyString
                                )
                            },
                            enabled = testState !is AsyncUiState.Loading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("execute_api_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text(
                                if (settings.apiEngineMode == ApiEngineMode.NEGM_FASTAPI.name && settings.customBackendUrl.isNotBlank()) {
                                    "Execute Against FastAPI Server"
                                } else {
                                    "Execute Owned API (${settings.customModelAlias})"
                                }
                            )
                        }
                    }
                }

                when (val state = testState) {
                    is AsyncUiState.Loading -> item {
                        NegmGlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Dispatching ${activeEndpoint.method} ${activeEndpoint.path}...")
                            }
                        }
                    }
                    is AsyncUiState.Error -> item {
                        NegmErrorBanner(message = state.message)
                    }
                    is AsyncUiState.Success -> item {
                        val res = state.data
                        NegmGlassCard(borderColor = NegmEmerald.copy(alpha = 0.5f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                NegmStatusPill(
                                    label = "HTTP ${res.statusCode}",
                                    color = if (res.statusCode in 200..299) NegmEmerald else MaterialTheme.colorScheme.error
                                )
                                Text(
                                    "${res.latencyMs}ms · ${if (res.isRemoteServer) "Remote Server" else "NEGM Engine"}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            CodeOrJsonBlock(title = "JSON RESPONSE", code = res.responseJson)
                        }
                    }
                    AsyncUiState.Idle -> Unit
                }

                item {
                    NegmGlassCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Embed & Client SDKs", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("HTML", "OpenAI SDK", "Gemini REST", "Python", "JavaScript").forEach { lang ->
                                FilterChip(
                                    selected = snippetLang == lang,
                                    onClick = { snippetLang = lang },
                                    label = { Text(lang) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        val snippet = when (snippetLang) {
                            "HTML" -> BackendApiClient.htmlEmbedSnippet(activeEmbedUrl, activeKeyString)
                            "OpenAI SDK" -> BackendApiClient.openAiSdkSnippet(activeEmbedUrl, activeKeyString, settings.customModelAlias)
                            "Gemini REST" -> BackendApiClient.geminiRestSnippet(activeEmbedUrl, activeKeyString, settings.customModelAlias)
                            "Python" -> BackendApiClient.pythonSnippet(activeEmbedUrl, activeKeyString, activeEndpoint)
                            else -> BackendApiClient.javascriptSnippet(activeEmbedUrl, activeKeyString, activeEndpoint)
                        }
                        CodeOrJsonBlock(
                            title = "$snippetLang · ${settings.customModelAlias}",
                            code = snippet
                        )
                    }
                }
            }

            1 -> {
                var selectedMode by remember(settings.apiEngineMode) { mutableStateOf(settings.apiEngineMode) }
                var modelAlias by remember(settings.customModelAlias) { mutableStateOf(settings.customModelAlias) }
                var ownerName by remember(settings.ownerDisplayName) { mutableStateOf(settings.ownerDisplayName) }
                var upstreamBase by remember(settings.upstreamBaseUrl) { mutableStateOf(settings.upstreamBaseUrl) }
                var upstreamModel by remember(settings.upstreamModelId) { mutableStateOf(settings.upstreamModelId) }
                var upstreamKey by remember(settings.upstreamApiKey) { mutableStateOf(settings.upstreamApiKey) }
                var customSys by remember(settings.customSystemPrompt) { mutableStateOf(settings.customSystemPrompt) }
                var showSecretKey by remember { mutableStateOf(false) }
                var savedNotice by remember { mutableStateOf(false) }
                var backendUrl by remember(settings.customBackendUrl) { mutableStateOf(settings.customBackendUrl) }
                var backendToken by remember(settings.customBackendToken) { mutableStateOf(settings.customBackendToken) }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Google Sign-In & Owner Identity Card
                    item {
                        NegmGlassCard(
                            borderColor = if (ownerAuth.isSignedIn) NegmEmerald.copy(alpha = 0.6f)
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column {
                                        Text("Owner Account (Google Sign-In)", style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            if (ownerAuth.isSignedIn) "${ownerAuth.displayName} · ${ownerAuth.email}"
                                            else "Sign in with Google to claim ownership of your custom NEGM AI APIs",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                NegmStatusPill(
                                    label = if (ownerAuth.isSignedIn) "OWNER" else "GUEST",
                                    color = if (ownerAuth.isSignedIn) NegmEmerald else NegmWarning
                                )
                            }
                            if (!ownerAuth.errorMessage.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                NegmErrorBanner(message = ownerAuth.errorMessage.orEmpty())
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            if (ownerAuth.isSignedIn) {
                                OutlinedButton(
                                    onClick = { viewModel.signOutOwner(context) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("google_signout_button")
                                ) {
                                    Icon(Icons.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Sign Out (${ownerAuth.displayName})")
                                }
                            } else {
                                Button(
                                    onClick = { viewModel.signInWithGoogle(context) },
                                    enabled = !ownerAuth.isLoading,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("google_signin_button")
                                ) {
                                    if (ownerAuth.isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.size(8.dp))
                                    } else {
                                        Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(6.dp))
                                    }
                                    Text("Sign in with Google")
                                }
                            }
                        }
                    }

                    // 2. Custom Owned API Model Builder (OpenAI / Gemini compatible)
                    item {
                        NegmGlassCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Custom Owned Model & API Builder", style = MaterialTheme.typography.titleLarge)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Build your own OpenAI-style or Gemini-style API model under your ownership (NEGM AI).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ApiEngineMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = selectedMode == mode.name,
                                        onClick = {
                                            selectedMode = mode.name
                                            savedNotice = false
                                            if (mode == ApiEngineMode.GEMINI_DIRECT) {
                                                upstreamBase = "https://generativelanguage.googleapis.com/v1beta"
                                                if (upstreamModel.isBlank() || upstreamModel == "gpt-4o-mini") {
                                                    upstreamModel = "gemini-2.5-flash"
                                                }
                                            } else if (mode == ApiEngineMode.OPENAI_COMPAT) {
                                                upstreamBase = "https://api.openai.com/v1"
                                                if (upstreamModel.isBlank() || upstreamModel.startsWith("gemini-")) {
                                                    upstreamModel = "gpt-4o-mini"
                                                }
                                            }
                                        },
                                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = modelAlias,
                                onValueChange = { modelAlias = it; savedNotice = false },
                                label = { Text("Your Custom Model Alias (e.g. negm-owner-v1)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("custom_model_alias_input")
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = ownerName,
                                onValueChange = { ownerName = it; savedNotice = false },
                                label = { Text("Owner / Brand Identity") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (selectedMode == ApiEngineMode.OPENAI_COMPAT.name || selectedMode == ApiEngineMode.GEMINI_DIRECT.name) {
                                Spacer(modifier = Modifier.height(6.dp))
                                if (selectedMode == ApiEngineMode.OPENAI_COMPAT.name) {
                                    OutlinedTextField(
                                        value = upstreamBase,
                                        onValueChange = { upstreamBase = it; savedNotice = false },
                                        label = { Text("Upstream Base URL (e.g. https://api.openai.com/v1)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                                OutlinedTextField(
                                    value = upstreamModel,
                                    onValueChange = { upstreamModel = it; savedNotice = false },
                                    label = {
                                        Text(
                                            if (selectedMode == ApiEngineMode.GEMINI_DIRECT.name) "Gemini Model ID (e.g. gemini-2.5-flash)"
                                            else "Upstream Model ID (e.g. gpt-4o-mini)"
                                        )
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = upstreamKey,
                                    onValueChange = { upstreamKey = it; savedNotice = false },
                                    label = { Text("Provider API Key (stored locally in DataStore)") },
                                    singleLine = true,
                                    visualTransformation = if (showSecretKey) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showSecretKey = !showSecretKey }) {
                                            Icon(
                                                if (showSecretKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = "Toggle key visibility"
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().testTag("upstream_api_key_input")
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = customSys,
                                onValueChange = { customSys = it; savedNotice = false },
                                label = { Text("Custom System Identity Instructions") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    viewModel.saveCustomApiModelConfig(
                                        engineMode = selectedMode,
                                        modelAlias = modelAlias,
                                        upstreamBaseUrl = upstreamBase,
                                        upstreamModelId = upstreamModel,
                                        upstreamApiKey = upstreamKey,
                                        customSystemPrompt = customSys,
                                        ownerDisplayName = ownerName
                                    )
                                    savedNotice = true
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("save_custom_api_button")
                            ) {
                                Text("Save & Activate Owned API Model")
                            }
                            if (savedNotice) {
                                Spacer(modifier = Modifier.height(6.dp))
                                NegmStatusPill(label = "Saved! Serving $modelAlias as NEGM AI Owner", color = NegmEmerald)
                            }
                        }
                    }

                    // 3. Native Compose API Key Analytics Chart (Requests vs Rate Limits)
                    item {
                        ApiKeyUsageChartCard(apiKeys = apiKeys)
                    }

                    // 4. Live Embedded HTTP Server & HTML API Gateway
                    item {
                        NegmGlassCard(
                            borderColor = if (isLocalServerRunning) NegmEmerald.copy(alpha = 0.6f)
                            else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Live API Gateway Server", style = MaterialTheme.typography.titleLarge)
                                NegmStatusPill(
                                    label = if (isLocalServerRunning) "RUNNING" else "OFFLINE",
                                    color = if (isLocalServerRunning) NegmEmerald else NegmWarning
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "Serves /v1/chat/completions (OpenAI), /v1beta/models/...:generateContent (Gemini), /api/v1/chat, and an HTML web portal.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (isLocalServerRunning && localServerUrl.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                CodeOrJsonBlock(title = "LIVE API BASE URL & WEB PORTAL", code = localServerUrl)
                            }
                            if (!localServerError.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                NegmErrorBanner(message = localServerError.orEmpty())
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { viewModel.toggleLocalApiServer() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("toggle_local_api_server_button")
                                ) {
                                    Text(if (isLocalServerRunning) "Stop Server" else "Start Live Server")
                                }
                                if (isLocalServerRunning && localServerUrl.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(localServerUrl))
                                            runCatching { context.startActivity(intent) }
                                        }
                                    ) {
                                        Text("Open Web")
                                    }
                                }
                            }
                        }
                    }

                    // 5. External FastAPI Server (Optional)
                    item {
                        NegmGlassCard {
                            Text("External FastAPI Server (Optional)", style = MaterialTheme.typography.titleLarge)
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = backendUrl,
                                onValueChange = { backendUrl = it },
                                label = { Text("Server Base URL (e.g. https://api.yourdomain.com)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = backendToken,
                                onValueChange = { backendToken = it },
                                label = { Text("Server API Key / JWT (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { viewModel.saveCustomBackend(backendUrl, backendToken) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Save Backend Configuration")
                            }
                        }
                    }

                    // 6. Developer API Keys CRUD
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Developer API Keys", style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(
                                onClick = { showNewKeyDialog = true },
                                modifier = Modifier.testTag("create_api_key_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("New Key")
                            }
                        }
                    }

                    items(apiKeys, key = { it.id }) { keyItem ->
                        NegmGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column {
                                        Text(keyItem.label, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            "${keyItem.requestsCount} calls · Limit ${keyItem.rateLimitPerMin}/min",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Switch(
                                    checked = keyItem.isActive,
                                    onCheckedChange = { viewModel.toggleApiKey(keyItem) }
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        keyItem.apiKey,
                                        fontFamily = JetBrainsMonoFamily,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(
                                        onClick = { clipboard.setText(AnnotatedString(keyItem.apiKey)) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy API Key", modifier = Modifier.size(16.dp))
                                    }
                                    if (apiKeys.size > 1) {
                                        IconButton(
                                            onClick = { viewModel.deleteApiKey(keyItem.id) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete API Key", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                val specJson = remember(settings.customBackendUrl) {
                    BackendApiClient.openApiSpecJson(settings.customBackendUrl)
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        NegmGlassCard {
                            Text("OpenAPI 3.1 Specification", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Complete REST contract for NEGM AI, OpenAI (/v1/chat/completions), and Gemini (/v1beta/models/...:generateContent).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            CodeOrJsonBlock(title = "openapi.json", code = specJson)
                        }
                    }
                }
            }
        }
    }

    if (showNewKeyDialog) {
        var label by remember { mutableStateOf("") }
        var limit by remember { mutableStateOf("60") }
        AlertDialog(
            onDismissRequest = { showNewKeyDialog = false },
            title = { Text("Issue New Developer API Key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Key Label (e.g. Production Client)") }, singleLine = true)
                    OutlinedTextField(value = limit, onValueChange = { limit = it }, label = { Text("Rate Limit (requests / minute)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createApiKey(label, limit.toIntOrNull() ?: 60)
                    showNewKeyDialog = false
                }) { Text("Generate") }
            },
            dismissButton = {
                TextButton(onClick = { showNewKeyDialog = false }) { Text("Cancel") }
            }
        )
    }
}
