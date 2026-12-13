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
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import com.example.ui.AsyncUiState
import com.example.ui.NegmViewModel
import com.example.ui.components.CodeOrJsonBlock
import com.example.ui.components.NegmErrorBanner
import com.example.ui.components.NegmGlassCard
import com.example.ui.components.NegmStatusPill
import com.example.ui.theme.NegmEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KnowledgeHubScreen(
    viewModel: NegmViewModel,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Link Intelligence", "Knowledge RAG")

    val linkState by viewModel.linkState.collectAsStateWithLifecycle()
    val ingestState by viewModel.ingestState.collectAsStateWithLifecycle()
    val learningLinks by viewModel.learningLinks.collectAsStateWithLifecycle()
    val chunks by viewModel.knowledgeChunks.collectAsStateWithLifecycle()
    val ragResults by viewModel.ragResults.collectAsStateWithLifecycle()

    var urlInput by remember { mutableStateOf("") }
    var questionInput by remember { mutableStateOf("") }
    var ragSearchQuery by remember { mutableStateOf("") }
    var showAddAdminDialog by remember { mutableStateOf(false) }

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
                    modifier = Modifier.testTag("knowledge_tab_$idx")
                ) {
                    Text(label)
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))

        if (selectedTab == 0) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    NegmGlassCard {
                        Text("Link Intelligence API", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Inspect YouTube, TikTok, websites, articles & technical docs. Outputs structured JSON.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            label = { Text("Target URL (https://...)") },
                            leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("link_url_input")
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = questionInput,
                            onValueChange = { questionInput = it },
                            label = { Text("Optional Question About Link") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("link_question_input")
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.analyzeLink(urlInput, questionInput) },
                                enabled = urlInput.isNotBlank() && linkState !is AsyncUiState.Loading,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("analyze_link_button")
                            ) {
                                Text("Analyze Link")
                            }
                            OutlinedButton(
                                onClick = { viewModel.ingestUrlToKnowledge(urlInput) },
                                enabled = urlInput.isNotBlank() && ingestState !is AsyncUiState.Loading,
                                modifier = Modifier.testTag("index_link_button")
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Index RAG")
                            }
                        }
                    }
                }

                when (val state = ingestState) {
                    is AsyncUiState.Success -> item {
                        NegmStatusPill(label = state.data, color = NegmEmerald)
                    }
                    is AsyncUiState.Error -> item {
                        NegmErrorBanner(message = state.message)
                    }
                    else -> Unit
                }

                when (val state = linkState) {
                    is AsyncUiState.Loading -> item {
                        NegmGlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Fetching URL & extracting structured Link Intelligence...")
                            }
                        }
                    }
                    is AsyncUiState.Error -> item {
                        NegmErrorBanner(message = state.message)
                    }
                    is AsyncUiState.Success -> {
                        val out = state.data
                        item {
                            NegmGlassCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    NegmStatusPill(label = out.contentType.uppercase(), color = MaterialTheme.colorScheme.primary)
                                    Text("${out.latencyMs}ms · HTTP ${out.extracted.httpStatus}", style = MaterialTheme.typography.labelSmall)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(out.title, style = MaterialTheme.typography.titleLarge)
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(out.summary, style = MaterialTheme.typography.bodyLarge)
                                if (out.answerToQuestion.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Answer:", style = MaterialTheme.typography.labelLarge, color = NegmEmerald)
                                    Text(out.answerToQuestion, style = MaterialTheme.typography.bodyMedium)
                                }
                                if (out.keyPoints.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Key Points", style = MaterialTheme.typography.labelLarge)
                                    out.keyPoints.forEach { pt ->
                                        Text("• $pt", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (out.keywords.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        out.keywords.forEach { kw ->
                                            AssistChip(onClick = {}, label = { Text(kw) })
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                CodeOrJsonBlock(title = "JSON RESPONSE (/api/v1/analyze-link)", code = out.rawJson)
                            }
                        }
                    }
                    AsyncUiState.Idle -> Unit
                }
            }
        } else {
            // Internet Knowledge Engine (RAG)
            val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    NegmGlassCard(borderColor = NegmEmerald.copy(alpha = 0.45f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Info, contentDescription = null, tint = NegmEmerald, modifier = Modifier.size(18.dp))
                            Text("RAG vs Model Fine-Tuning Separation", style = MaterialTheme.typography.titleMedium, color = NegmEmerald)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "Indexed URLs and admin documents are chunked into the local vector/TF-IDF store (${chunks.size} chunks) for Retrieval-Augmented Generation. Reading links never mutates model weights.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = ragSearchQuery,
                                onValueChange = { ragSearchQuery = it },
                                label = { Text("Search Knowledge Vector Store") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("rag_search_input")
                            )
                            Button(
                                onClick = { viewModel.searchRag(ragSearchQuery) },
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("rag_search_button")
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = "Search RAG")
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showAddAdminDialog = true },
                            modifier = Modifier.testTag("add_admin_knowledge_button")
                        ) {
                            Icon(Icons.Rounded.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Add Verified Admin Source")
                        }
                    }
                }

                if (ragResults.isNotEmpty()) {
                    item {
                        Text("Top RAG Matches", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    items(ragResults, key = { it.chunk.id }) { match ->
                        NegmGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(match.chunk.sourceTitle, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                NegmStatusPill(
                                    label = "Score ${String.format(Locale.US, "%.2f", match.score)}",
                                    color = NegmEmerald
                                )
                            }
                            Text(match.chunk.sourceUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(match.chunk.content, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                item {
                    Text("Indexed Sources (${learningLinks.size} links · ${chunks.size} chunks)", style = MaterialTheme.typography.titleMedium)
                }

                if (learningLinks.isEmpty() && chunks.isEmpty()) {
                    item {
                        NegmGlassCard {
                            Text(
                                "No sources indexed yet. Use Link Intelligence or 'Add Verified Admin Source' to populate the RAG store.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(learningLinks, key = { it.id }) { link ->
                        NegmGlassCard {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(link.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${link.sourceType} · ${link.chunkCount} chunks · ${dateFmt.format(Date(link.lastSyncedAt))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(link.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Row {
                                    IconButton(onClick = { viewModel.ingestUrlToKnowledge(link.url) }) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Source")
                                    }
                                    IconButton(onClick = { viewModel.deleteKnowledgeSource(link.url, link.id) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete Source")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddAdminDialog) {
        var title by remember { mutableStateOf("") }
        var sourceUrl by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddAdminDialog = false },
            title = { Text("Add Verified Admin Knowledge") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Source Title") }, singleLine = true)
                    OutlinedTextField(value = sourceUrl, onValueChange = { sourceUrl = it }, label = { Text("Source URL (optional)") }, singleLine = true)
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Verified Content / Documentation") }, minLines = 4)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.addManualKnowledge(title, sourceUrl, body)
                    showAddAdminDialog = false
                }) { Text("Index Chunks") }
            },
            dismissButton = {
                TextButton(onClick = { showAddAdminDialog = false }) { Text("Cancel") }
            }
        )
    }
}
