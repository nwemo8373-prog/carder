package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.NegmViewModel
import com.example.ui.components.CodeOrJsonBlock
import com.example.ui.components.NegmGlassCard
import com.example.ui.components.NegmStatusPill
import com.example.ui.theme.NegmEmerald
import com.example.ui.theme.NegmWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminDashboardScreen(
    viewModel: NegmViewModel,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("System & Logs", "Model Explorer", "Feedback Learning")

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val models by viewModel.models.collectAsStateWithLifecycle()
    val toggles by viewModel.serviceToggles.collectAsStateWithLifecycle()
    val usageLogs by viewModel.usageLogs.collectAsStateWithLifecycle()
    val errorLogs by viewModel.errorLogs.collectAsStateWithLifecycle()
    val chunks by viewModel.knowledgeChunks.collectAsStateWithLifecycle()
    val feedbackEntries by viewModel.feedbackEntries.collectAsStateWithLifecycle()
    val exportedDataset by viewModel.exportedDataset.collectAsStateWithLifecycle()

    var showAddModelDialog by remember { mutableStateOf(false) }

    val fbStatus = remember { viewModel.getFirebaseStatus() }
    val dateFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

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
                    modifier = Modifier.testTag("admin_tab_$idx")
                ) {
                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        when (selectedTab) {
            0 -> {
                val avgLatency = if (usageLogs.isEmpty()) 0L else usageLogs.map { it.latencyMs }.average().toLong()
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        NegmGlassCard {
                            Text("Live Platform Telemetry (Zero Mock Stats)", style = MaterialTheme.typography.titleLarge)
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatTile("Requests", "${usageLogs.size}")
                                StatTile("Avg Latency", "${avgLatency}ms")
                                StatTile("Errors", "${errorLogs.size}")
                                StatTile("RAG Chunks", "${chunks.size}")
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                "Runtime: ${fbStatus.statusDetail}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (fbStatus.isFirebaseConfigured) NegmEmerald else NegmWarning
                            )
                        }
                    }

                    item {
                        NegmGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("Dark Obsidian Mode", style = MaterialTheme.typography.titleMedium)
                                }
                                Switch(
                                    checked = settings.darkTheme,
                                    onCheckedChange = { viewModel.setDarkTheme(it) }
                                )
                            }
                        }
                    }

                    item {
                        Text("Service Controls", style = MaterialTheme.typography.titleMedium)
                    }

                    items(toggles, key = { it.serviceKey }) { service ->
                        NegmGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(service.displayName, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        service.description,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = service.enabled,
                                    onCheckedChange = { viewModel.toggleService(service) }
                                )
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Recent Logs & Errors (${usageLogs.size})", style = MaterialTheme.typography.titleMedium)
                            if (usageLogs.isNotEmpty()) {
                                TextButton(onClick = { viewModel.clearLogs() }) { Text("Clear") }
                            }
                        }
                    }

                    if (usageLogs.isEmpty()) {
                        item {
                            NegmGlassCard {
                                Text(
                                    "No API or inference logs recorded yet. Usage logs appear here automatically when you invoke AI Core, Links, Vision, or Developer API.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        items(usageLogs.take(25), key = { it.id }) { log ->
                            NegmGlassCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${log.method} ${log.endpoint}", fontWeight = FontWeight.SemiBold)
                                    NegmStatusPill(
                                        label = "${log.statusCode} · ${log.latencyMs}ms",
                                        color = if (log.statusCode in 200..299) NegmEmerald else MaterialTheme.colorScheme.error
                                    )
                                }
                                Text(
                                    "${dateFmt.format(Date(log.timestamp))} · ${log.modelId} · ${log.apiKeyLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (log.errorMessage.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(log.errorMessage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }

            1 -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    NegmGlassCard {
                        Text("Active Release & Rollback Control", style = MaterialTheme.typography.titleMedium)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text("Active Model Release: ${settings.activeModelVersion}", style = MaterialTheme.typography.bodyMedium)
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("2026.12-prod", "2026.11-lts", "2026.10-stable").forEach { ver ->
                                FilterChip(
                                    selected = settings.activeModelVersion == ver,
                                    onClick = { viewModel.rollbackModelVersion(ver) },
                                    label = { Text(ver) },
                                    leadingIcon = { Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { showAddModelDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("add_custom_model_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Register External / Local Model")
                        }
                    }
                }

                items(models, key = { it.id }) { model ->
                    NegmGlassCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(model.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${model.provider} · ${model.modelId} · Thinking: ${model.thinkingLevel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    "Calls: ${model.totalCalls} · Avg: ${model.avgLatencyMs}ms",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            OutlinedButton(onClick = { viewModel.toggleModelStatus(model) }) {
                                Text(model.status)
                            }
                        }
                    }
                }
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    NegmGlassCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)) {
                        Text("Feedback Learning System (Human-Reviewed)", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "User ratings and corrections require Admin approval before inclusion in curated training datasets. Direct weight modification by end-users is blocked.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { viewModel.exportApprovedDatasetJsonl() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("export_dataset_button")
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            Text("Export Approved Dataset (JSONL)")
                        }
                    }
                }

                if (feedbackEntries.isEmpty()) {
                    item {
                        NegmGlassCard {
                            Text(
                                "No feedback items yet. Rate responses with 👍/👎 or submit corrections in AI Core Chat to populate the review queue.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(feedbackEntries, key = { it.id }) { entry ->
                        NegmGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                NegmStatusPill(
                                    label = entry.reviewStatus,
                                    color = when (entry.reviewStatus) {
                                        "APPROVED" -> NegmEmerald
                                        "REJECTED" -> MaterialTheme.colorScheme.error
                                        else -> NegmWarning
                                    }
                                )
                                Text(
                                    if (entry.rating > 0) "Helpful (+1)" else "Correction / Unhelpful (-1)",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("Prompt: ${entry.prompt}", fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (entry.correctedResponse.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Candidate Completion: ${entry.correctedResponse}", style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            }
                            if (entry.reviewStatus == "PENDING") {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { viewModel.reviewFeedback(entry, approved = true) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Approve")
                                    }
                                    OutlinedButton(
                                        onClick = { viewModel.reviewFeedback(entry, approved = false) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Reject")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddModelDialog) {
        var name by remember { mutableStateOf("") }
        var modelId by remember { mutableStateOf("") }
        var endpoint by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddModelDialog = false },
            title = { Text("Register External / Local Model") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Display Name (e.g. Llama 3.3 Local)") }, singleLine = true)
                    OutlinedTextField(value = modelId, onValueChange = { modelId = it }, label = { Text("Model ID (e.g. llama3.3:70b)") }, singleLine = true)
                    OutlinedTextField(value = endpoint, onValueChange = { endpoint = it }, label = { Text("Custom Endpoint URL (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.addCustomModel(name, modelId, endpoint)
                    showAddModelDialog = false
                }) { Text("Register") }
            },
            dismissButton = {
                TextButton(onClick = { showAddModelDialog = false }) { Text("Cancel") }
            }
        )
    }

    exportedDataset?.let { jsonl ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissExportedDataset() },
            title = { Text("Reviewed Training Dataset (JSONL)") },
            text = { CodeOrJsonBlock(title = "negm_curated_${settings.datasetVersion}.jsonl", code = jsonl) },
            confirmButton = {
                Button(onClick = { viewModel.dismissExportedDataset() }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun StatTile(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
