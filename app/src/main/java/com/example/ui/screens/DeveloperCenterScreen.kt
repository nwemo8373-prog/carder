package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.network.BackendApiClient
import com.example.ui.AsyncUiState
import com.example.ui.NegmViewModel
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
    val tabs = listOf("API Explorer", "Keys & HTML", "OpenAPI Docs")

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apiKeys by viewModel.apiKeys.collectAsStateWithLifecycle()
    val testState by viewModel.apiTestState.collectAsStateWithLifecycle()
    val isLocalServerRunning by viewModel.isLocalServerRunning.collectAsStateWithLifecycle()
    val localServerUrl by viewModel.localServerUrl.collectAsStateWithLifecycle()
    val localServerError by viewModel.localServerError.collectAsStateWithLifecycle()

    var selectedEndpointIdx by remember { mutableIntStateOf(0) }
    val activeEndpoint = BackendApiClient.endpoints[selectedEndpointIdx]
    var requestPayload by remember(selectedEndpointIdx) { mutableStateOf(activeEndpoint.samplePayloadJson) }
    var snippetLang by remember { mutableStateOf("HTML") }
    var showNewKeyDialog by remember { mutableStateOf(false) }

    val activeKeyString = apiKeys.firstOrNull { it.isActive }?.apiKey ?: "ngm_live_demo"
    val activeEmbedUrl = localServerUrl.ifBlank { settings.customBackendUrl.ifBlank { "http://127.0.0.1:8088" } }
    val clipboard = LocalClipboardManager.current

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
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                        Text("NEGM AI Developer Endpoints", style = MaterialTheme.typography.titleLarge)
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BackendApiClient.endpoints.forEachIndexed { idx, ep ->
                                FilterChip(
                                    selected = selectedEndpointIdx == idx,
                                    onClick = { selectedEndpointIdx = idx },
                                    label = {
                                        Text(
                                            "${ep.method} ${ep.path.removePrefix("/api/v1")}",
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
                                fontWeight = FontWeight.SemiBold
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
                                if (settings.customBackendUrl.isNotBlank()) {
                                    "Execute Against Remote FastAPI"
                                } else {
                                    "Execute Live Local Engine"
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
                                    "${res.latencyMs}ms · ${if (res.isRemoteServer) "Remote FastAPI" else "Local Engine"}",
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Embed & SDK Code", style = MaterialTheme.typography.titleMedium)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("HTML", "Python", "JavaScript").forEach { lang ->
                                    FilterChip(
                                        selected = snippetLang == lang,
                                        onClick = { snippetLang = lang },
                                        label = { Text(lang) }
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        val snippet = when (snippetLang) {
                            "HTML" -> BackendApiClient.htmlEmbedSnippet(activeEmbedUrl, activeKeyString)
                            "Python" -> BackendApiClient.pythonSnippet(activeEmbedUrl, activeKeyString, activeEndpoint)
                            else -> BackendApiClient.javascriptSnippet(activeEmbedUrl, activeKeyString, activeEndpoint)
                        }
                        CodeOrJsonBlock(
                            title = if (snippetLang == "HTML") "index.html (Auto-recognized NEGM API)" else "$snippetLang · ${activeEndpoint.path}",
                            code = snippet
                        )
                    }
                }
            }

            1 -> {
                var backendUrl by remember(settings.customBackendUrl) { mutableStateOf(settings.customBackendUrl) }
                var backendToken by remember(settings.customBackendToken) { mutableStateOf(settings.customBackendToken) }
                val context = androidx.compose.ui.platform.LocalContext.current

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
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
                                Text("Live NEGM API & Web Server", style = MaterialTheme.typography.titleLarge)
                                NegmStatusPill(
                                    label = if (isLocalServerRunning) "RUNNING" else "OFFLINE",
                                    color = if (isLocalServerRunning) NegmEmerald else NegmWarning
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "Start the embedded NEGM HTTP/CORS API server on this device so any HTML page or browser app using your ngm_live_* key connects directly to NEGM AI.",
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
                                    Text(if (isLocalServerRunning) "Stop API Server" else "Start Live API Server")
                                }
                                if (isLocalServerRunning && localServerUrl.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            val intent = android.content.Intent(
                                                android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse(localServerUrl)
                                            )
                                            runCatching { context.startActivity(intent) }
                                        }
                                    ) {
                                        Text("Open Web")
                                    }
                                }
                            }
                        }
                    }

                    item {
                        NegmGlassCard {
                            Text("HTML API Integration (Drop-in)", style = MaterialTheme.typography.titleMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            CodeOrJsonBlock(
                                title = "negm-ai-widget.html",
                                code = BackendApiClient.htmlEmbedSnippet(activeEmbedUrl, activeKeyString)
                            )
                        }
                    }

                    item {
                        NegmGlassCard {
                            Text("External FastAPI Server (Optional)", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Connect to your deployed Python FastAPI + PostgreSQL/pgvector server, or leave blank to use the built-in NEGM engine.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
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
                                "Complete REST contract for NEGM AI services with Authentication, Rate Limiting & JSON responses.",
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
