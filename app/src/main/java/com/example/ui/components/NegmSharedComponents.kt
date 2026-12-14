package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ApiKeyEntity
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.NegmCyan
import com.example.ui.theme.NegmEmerald
import com.example.ui.theme.NegmGold
import com.example.ui.theme.NegmWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NegmGlassCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), content = content)
    }
}

@Composable
fun NegmStatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun CodeOrJsonBlock(
    title: String,
    code: String,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                IconButton(
                    onClick = { clipboard.setText(AnnotatedString(code)) },
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("copy_code_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = stringResource(R.string.cd_copy_content),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Text(
                    text = code,
                    fontFamily = JetBrainsMonoFamily,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
fun NegmErrorBanner(
    message: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
fun RuntimeModeBanner(
    isFirebaseConfigured: Boolean,
    customBackendUrl: String,
    apiEngineMode: String = "AUTO_NEGM",
    upstreamApiKeyPresent: Boolean = false,
    customModelAlias: String = "negm-owner-v1",
    onConfigureClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val (text, color) = when {
        apiEngineMode == "OPENAI_COMPAT" && upstreamApiKeyPresent ->
            "Owner OpenAI API · $customModelAlias" to NegmEmerald
        apiEngineMode == "GEMINI_DIRECT" && upstreamApiKeyPresent ->
            "Owner Gemini API · $customModelAlias" to NegmEmerald
        customBackendUrl.isNotBlank() ->
            "Connected to Custom NEGM Server" to MaterialTheme.colorScheme.primary
        isFirebaseConfigured ->
            "Firebase AI Logic + App Check Ready" to NegmEmerald
        else ->
            "Tap to connect Gemini/OpenAI Key in API Center" to NegmWarning
    }
    NegmStatusPill(
        label = text,
        color = color,
        modifier = if (onConfigureClick != null) modifier.clickable { onConfigureClick() } else modifier
    )
}

@Composable
fun ApiKeyUsageChartCard(
    apiKeys: List<ApiKeyEntity>,
    modifier: Modifier = Modifier
) {
    val activeKeys = apiKeys.filter { it.isActive }
    val displayKeys = if (activeKeys.isNotEmpty()) activeKeys else apiKeys
    val maxVal = (displayKeys.maxOfOrNull { maxOf(it.requestsCount, it.rateLimitPerMin) } ?: 60)
        .coerceAtLeast(10)
        .toFloat()
    val totalRequests = displayKeys.sumOf { it.requestsCount }.coerceAtLeast(1)
    var inspectedKeyId by remember(displayKeys) { mutableStateOf(displayKeys.firstOrNull()?.id) }
    val inspectedItem = displayKeys.firstOrNull { it.id == inspectedKeyId } ?: displayKeys.firstOrNull()
    val formatter = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    NegmGlassCard(
        modifier = modifier,
        borderColor = NegmGold.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Active API Key Analytics", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tap any key row to inspect timestamp & percentage breakdown",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(NegmCyan))
                    Text("Requests", style = MaterialTheme.typography.labelSmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(NegmGold))
                    Text("Rate Limit", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (displayKeys.isEmpty()) {
            Text(
                "Create an active API key to monitor request counts vs rate limits.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val trackColor = MaterialTheme.colorScheme.surfaceVariant
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                displayKeys.take(6).forEach { item ->
                    val quotaPct = if (item.rateLimitPerMin > 0) {
                        (item.requestsCount * 100f / item.rateLimitPerMin)
                    } else 0f
                    val sharePct = (item.requestsCount * 100f / totalRequests)
                    val isSelected = inspectedItem?.id == item.id

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        else Color.Transparent,
                        border = if (isSelected) BorderStroke(1.dp, NegmGold.copy(alpha = 0.55f)) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { inspectedKeyId = item.id }
                            .testTag("analytics_key_row_${item.id}")
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    item.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    String.format(
                                        Locale.US,
                                        "%d req (%.1f%% limit · %.1f%% share) · %d/min",
                                        item.requestsCount,
                                        quotaPct,
                                        sharePct,
                                        item.rateLimitPerMin
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NegmGold
                                )
                            }
                            Spacer(modifier = Modifier.height(5.dp))
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(18.dp)
                            ) {
                                val w = size.width
                                val barH = 7.dp.toPx()
                                val gap = 4.dp.toPx()
                                drawRoundRect(
                                    color = trackColor,
                                    topLeft = Offset.Zero,
                                    size = Size(w, barH),
                                    cornerRadius = CornerRadius(4.dp.toPx())
                                )
                                val reqFraction = (item.requestsCount / maxVal).coerceIn(0.03f, 1f)
                                drawRoundRect(
                                    color = NegmCyan,
                                    topLeft = Offset.Zero,
                                    size = Size(w * reqFraction, barH),
                                    cornerRadius = CornerRadius(4.dp.toPx())
                                )
                                drawRoundRect(
                                    color = trackColor,
                                    topLeft = Offset(0f, barH + gap),
                                    size = Size(w, barH),
                                    cornerRadius = CornerRadius(4.dp.toPx())
                                )
                                val limitFraction = (item.rateLimitPerMin / maxVal).coerceIn(0.05f, 1f)
                                drawRoundRect(
                                    color = NegmGold,
                                    topLeft = Offset(0f, barH + gap),
                                    size = Size(w * limitFraction, barH),
                                    cornerRadius = CornerRadius(4.dp.toPx())
                                )
                            }
                        }
                    }
                }
            }

            if (inspectedItem != null) {
                val quotaPct = if (inspectedItem.rateLimitPerMin > 0) {
                    (inspectedItem.requestsCount * 100f / inspectedItem.rateLimitPerMin)
                } else 0f
                val sharePct = (inspectedItem.requestsCount * 100f / totalRequests)
                val tsLabel = formatter.format(Date(inspectedItem.createdAt))
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, NegmGold.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Breakdown · ${inspectedItem.label}",
                                style = MaterialTheme.typography.labelLarge,
                                color = NegmGold,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Timestamp: $tsLabel",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            String.format(
                                Locale.US,
                                "Requests: %d  |  Rate Limit: %d/min  |  Quota Utilization: %.1f%%  |  Traffic Share: %.1f%%",
                                inspectedItem.requestsCount,
                                inspectedItem.rateLimitPerMin,
                                quotaPct,
                                sharePct
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}
