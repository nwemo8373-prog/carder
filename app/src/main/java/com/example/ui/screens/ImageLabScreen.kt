package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AsyncUiState
import com.example.ui.NegmViewModel
import com.example.ui.components.CodeOrJsonBlock
import com.example.ui.components.NegmErrorBanner
import com.example.ui.components.NegmGlassCard
import com.example.ui.components.NegmStatusPill
import com.example.ui.theme.NegmEmerald

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageLabScreen(
    viewModel: NegmViewModel,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Vision & OCR", "Image Studio")

    val selectedBitmap by viewModel.selectedAnalysisBitmap.collectAsStateWithLifecycle()
    val analysisState by viewModel.imageAnalysisState.collectAsStateWithLifecycle()
    val genState by viewModel.imageGenState.collectAsStateWithLifecycle()

    var visionMode by remember { mutableStateOf("Full Scene + OCR") }
    var visionQuestion by remember { mutableStateOf("") }
    var genPrompt by remember { mutableStateOf("") }
    var aspectRatio by remember { mutableStateOf("1:1") }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.selectImageForAnalysis(uri)
    }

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
                    modifier = Modifier.testTag("imagelab_tab_$idx")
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
                        Text("Image Intelligence (Vision + OCR + Q&A)", style = MaterialTheme.typography.titleLarge)
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pick_analysis_image_button")
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text(if (selectedBitmap == null) "Select Image (Zero-Permission Photo Picker)" else "Change Image")
                        }

                        selectedBitmap?.let { bmp ->
                            Spacer(modifier = Modifier.height(10.dp))
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Selected image for analysis",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(MaterialTheme.shapes.medium),
                                contentScale = ContentScale.Fit
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Full Scene + OCR", "OCR Text Extraction", "Object Detection").forEach { mode ->
                                FilterChip(
                                    selected = visionMode == mode,
                                    onClick = { visionMode = mode },
                                    label = { Text(mode) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = visionQuestion,
                            onValueChange = { visionQuestion = it },
                            label = { Text("Ask a question about this image (Arabic/English)") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("vision_question_input")
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { viewModel.runImageAnalysis(visionQuestion, visionMode) },
                            enabled = selectedBitmap != null && analysisState !is AsyncUiState.Loading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_image_analysis_button")
                        ) {
                            Icon(Icons.Rounded.DocumentScanner, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Analyze Image")
                        }
                    }
                }

                when (val state = analysisState) {
                    is AsyncUiState.Loading -> item {
                        NegmGlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Running Multimodal Vision & OCR extraction...")
                            }
                        }
                    }
                    is AsyncUiState.Error -> item {
                        NegmErrorBanner(message = state.message)
                    }
                    is AsyncUiState.Success -> {
                        val res = state.data
                        item {
                            NegmGlassCard(borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) {
                                NegmStatusPill(label = "Completed in ${res.latencyMs}ms", color = NegmEmerald)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Scene Overview", style = MaterialTheme.typography.titleMedium)
                                Text(res.sceneOverview, style = MaterialTheme.typography.bodyMedium)
                                if (res.questionAnswer.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Q&A Insight", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                                    Text(res.questionAnswer, style = MaterialTheme.typography.bodyLarge)
                                }
                                if (res.detectedObjects.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Detected Objects", style = MaterialTheme.typography.titleMedium)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        res.detectedObjects.forEach { obj ->
                                            AssistChip(onClick = {}, label = { Text(obj) })
                                        }
                                    }
                                }
                                if (res.extractedOcrText.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    CodeOrJsonBlock(title = "EXTRACTED OCR TEXT", code = res.extractedOcrText)
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                CodeOrJsonBlock(title = "JSON RESPONSE (/api/v1/analyze-image)", code = res.rawJson)
                            }
                        }
                    }
                    AsyncUiState.Idle -> Unit
                }
            }
        } else {
            // Image Studio (Text-to-Image)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    NegmGlassCard {
                        Text("NEGM Image Studio · Nano Banana 2.1", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Text-to-image synthesis. Generation typically takes 30–60s.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = genPrompt,
                            onValueChange = { genPrompt = it },
                            label = { Text("Describe the image to generate...") },
                            minLines = 3,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("image_gen_prompt_input")
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("1:1", "16:9", "9:16", "4:3", "3:4").forEach { ratio ->
                                FilterChip(
                                    selected = aspectRatio == ratio,
                                    onClick = { aspectRatio = ratio },
                                    label = { Text(ratio) }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { viewModel.generateImage(genPrompt, aspectRatio) },
                            enabled = genPrompt.isNotBlank() && genState !is AsyncUiState.Loading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("generate_image_button")
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Generate Image")
                        }
                    }
                }

                when (val state = genState) {
                    is AsyncUiState.Loading -> item {
                        NegmGlassCard {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(220.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    CircularProgressIndicator()
                                    Text("Synthesizing image with Nano Banana 2.1 (30–60s)...", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    is AsyncUiState.Error -> item {
                        NegmErrorBanner(message = state.message)
                    }
                    is AsyncUiState.Success -> item {
                        NegmGlassCard(borderColor = NegmEmerald.copy(alpha = 0.5f)) {
                            Image(
                                bitmap = state.data.asImageBitmap(),
                                contentDescription = "Generated AI image",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium),
                                contentScale = ContentScale.Fit
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    viewModel.setBitmapForAnalysis(state.data)
                                    selectedTab = 0
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Send to Vision & OCR Analyzer")
                            }
                        }
                    }
                    AsyncUiState.Idle -> Unit
                }
            }
        }
    }
}
