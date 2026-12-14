package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ApiEndpointSpec(
    val method: String,
    val path: String,
    val title: String,
    val description: String,
    val samplePayloadJson: String
)

data class ApiExecutionResult(
    val statusCode: Int,
    val latencyMs: Long,
    val responseJson: String,
    val isRemoteServer: Boolean
)

object BackendApiClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    val endpoints: List<ApiEndpointSpec> = listOf(
        ApiEndpointSpec(
            method = "POST",
            path = "/api/v1/chat/completions",
            title = "NEGM-1 Chat Completions",
            description = "OpenAI-compatible bilingual Arabic (incl. Egyptian dialect) & English chat endpoint with RAG, token usage & latency metrics.",
            samplePayloadJson = """{"model":"negm-1","messages":[{"role":"user","content":"اشرحلي الفرق بين RAG و Fine-tuning باللهجة المصرية"}],"use_rag":true,"stream":false}"""
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/api/v1/analyze/text",
            title = "Text Analyzer",
            description = "Summarize, classify, extract key points & keywords, or evaluate sentiment in structured JSON.",
            samplePayloadJson = """{"text":"تعتمد منصة NEGM AI على نموذج NEGM-1 المبني على بنية مفتوحة الأوزان مع LoRA وRAG.","task":"summarize"}"""
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/api/v1/analyze/link",
            title = "SSRF-Protected Link Intelligence",
            description = "Inspect public URL (Web, YouTube, TikTok, Docs) with SSRF guard blocking private/loopback/metadata IPs.",
            samplePayloadJson = """{"url":"https://developer.android.com/jetpack/compose","question":"What is Jetpack Compose?"}"""
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/api/v1/analyze/document",
            title = "Document Analyzer (PDF/DOCX/TXT)",
            description = "Analyze document content safely with size/type validation and structured insights.",
            samplePayloadJson = """{"filename":"architecture.txt","content":"NEGM-1 combines open-weights base with LoRA adapters and pgvector RAG."}"""
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/api/v1/analyze/image",
            title = "Image Understanding & OCR",
            description = "Vision analysis, object/scene recognition, OCR extraction & image Q&A.",
            samplePayloadJson = """{"task":"ocr_and_analyze","question":"Extract all visible text and objects"}"""
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/api/v1/images/generations",
            title = "Image Generation Studio",
            description = "Dedicated image generation endpoint powered by NEGM-Image-1.",
            samplePayloadJson = """{"prompt":"Futuristic obsidian and gold AI data center logo horizon","aspect_ratio":"16:9"}"""
        ),
        ApiEndpointSpec(
            method = "GET",
            path = "/api/v1/models",
            title = "List Registered Models",
            description = "Returns NEGM-1 base architecture, LoRA/QLoRA lineage, license metadata, and live call metrics.",
            samplePayloadJson = "{}"
        ),
        ApiEndpointSpec(
            method = "GET",
            path = "/api/v1/models/negm-1",
            title = "Get Model Details (NEGM-1)",
            description = "Inspect base open-weights model, license, capabilities, and active adapter version.",
            samplePayloadJson = "{}"
        ),
        ApiEndpointSpec(
            method = "GET",
            path = "/api/v1/usage",
            title = "Developer Usage & Quotas",
            description = "Returns token consumption, request volume, latency, and plan limits.",
            samplePayloadJson = "{}"
        ),
        ApiEndpointSpec(
            method = "GET",
            path = "/api/v1/account",
            title = "Developer Account & Plan",
            description = "Returns active developer plan, rate limit quota, and key permissions.",
            samplePayloadJson = "{}"
        ),
        ApiEndpointSpec(
            method = "GET",
            path = "/api/v1/status",
            title = "Platform Health & Status",
            description = "Returns runtime engine health, service toggles, and RAG chunk count.",
            samplePayloadJson = "{}"
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/v1/chat/completions",
            title = "OpenAI-Compatible Chat",
            description = "Drop-in OpenAI Chat Completions endpoint for negm-1 and custom owned models.",
            samplePayloadJson = """{"model":"negm-1","messages":[{"role":"user","content":"من صنعك؟"}]}"""
        ),
        ApiEndpointSpec(
            method = "POST",
            path = "/v1beta/models/negm-1:generateContent",
            title = "Gemini-Compatible API",
            description = "Drop-in Gemini generateContent endpoint serving NEGM-1.",
            samplePayloadJson = """{"contents":[{"parts":[{"text":"من صنعك؟"}]}]}"""
        )
    )

    suspend fun callRemoteBackend(
        baseUrl: String,
        apiKey: String,
        method: String,
        path: String,
        jsonBody: String
    ): ApiExecutionResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val url = "${baseUrl.trimEnd('/')}$path"
        val builder = Request.Builder()
            .url(url)
            .header("X-API-Key", apiKey)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")

        if (method == "POST") {
            builder.post(jsonBody.toRequestBody(jsonMediaType))
        } else {
            builder.get()
        }

        client.newCall(builder.build()).execute().use { resp ->
            val latency = System.currentTimeMillis() - started
            val raw = resp.body?.string().orEmpty()
            val formatted = runCatching { JSONObject(raw).toString(2) }.getOrElse { raw }
            ApiExecutionResult(
                statusCode = resp.code,
                latencyMs = latency,
                responseJson = formatted.ifBlank { """{"status":${resp.code}}""" },
                isRemoteServer = true
            )
        }
    }

    fun pythonSnippet(baseUrl: String, apiKey: String, spec: ApiEndpointSpec): String {
        val effectiveBase = baseUrl.ifBlank { "http://127.0.0.1:8088" }
        return if (spec.method == "GET") {
            """
import requests

response = requests.get(
    "$effectiveBase${spec.path}",
    headers={"X-API-Key": "$apiKey"}
)
print(response.status_code, response.json())
            """.trimIndent()
        } else {
            """
import requests

payload = ${spec.samplePayloadJson}
response = requests.post(
    "$effectiveBase${spec.path}",
    headers={
        "X-API-Key": "$apiKey",
        "Authorization": "Bearer $apiKey",
        "Content-Type": "application/json"
    },
    json=payload,
    timeout=30
)
print(response.status_code, response.json())
            """.trimIndent()
        }
    }

    fun openAiSdkSnippet(baseUrl: String, apiKey: String, modelAlias: String): String {
        val effectiveBase = baseUrl.ifBlank { "http://127.0.0.1:8088" }.trimEnd('/') + "/v1"
        val alias = modelAlias.ifBlank { "negm-owner-v1" }
        return """
from openai import OpenAI

client = OpenAI(
    base_url="$effectiveBase",
    api_key="$apiKey"
)

resp = client.chat.completions.create(
    model="$alias",
    messages=[{"role": "user", "content": "من صنعك؟"}]
)
print(resp.choices[0].message.content)
        """.trimIndent()
    }

    fun geminiRestSnippet(baseUrl: String, apiKey: String, modelAlias: String): String {
        val effectiveBase = baseUrl.ifBlank { "http://127.0.0.1:8088" }.trimEnd('/')
        val alias = modelAlias.ifBlank { "negm-owner-v1" }
        return """
curl -X POST "$effectiveBase/v1beta/models/$alias:generateContent?key=$apiKey" \
  -H "Content-Type: application/json" \
  -d '{"contents":[{"parts":[{"text":"من صنعك؟"}]}]}'
        """.trimIndent()
    }

    fun javascriptSnippet(baseUrl: String, apiKey: String, spec: ApiEndpointSpec): String {
        val effectiveBase = baseUrl.ifBlank { "http://127.0.0.1:8088" }
        return if (spec.method == "GET") {
            """
const res = await fetch("$effectiveBase${spec.path}", {
  method: "GET",
  headers: { "X-API-Key": "$apiKey" }
});
const data = await res.json();
console.log(data);
            """.trimIndent()
        } else {
            """
const res = await fetch("$effectiveBase${spec.path}", {
  method: "POST",
  headers: {
    "Content-Type": "application/json",
    "X-API-Key": "$apiKey",
    "Authorization": "Bearer $apiKey"
  },
  body: JSON.stringify(${spec.samplePayloadJson})
});
const data = await res.json();
console.log(data);
            """.trimIndent()
        }
    }

    fun openApiSpecJson(baseUrl: String): String {
        val server = baseUrl.ifBlank { "https://api.negm.ai" }
        val pathsJson = JSONObject()
        endpoints.forEach { ep ->
            val op = JSONObject().apply {
                put("summary", ep.title)
                put("description", ep.description)
                put(
                    "responses",
                    JSONObject().put("200", JSONObject().put("description", "JSON Response"))
                )
            }
            pathsJson.put(ep.path, JSONObject().put(ep.method.lowercase(), op))
        }
        return JSONObject().apply {
            put("openapi", "3.1.0")
            put("info", JSONObject().put("title", "NEGM AI Developer API").put("version", "1.0.0"))
            put("servers", org.json.JSONArray().put(JSONObject().put("url", server)))
            put("paths", pathsJson)
        }.toString(2).replace("\\/", "/")
    }

    fun htmlEmbedSnippet(baseUrl: String, apiKey: String): String {
        val effectiveBase = baseUrl.ifBlank { "http://127.0.0.1:8088" }
        return """
<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
  <meta charset="UTF-8" />
  <title>NEGM AI Embedded Assistant</title>
  <style>
    body { background:#070B14; color:#F1F5F9; font-family:sans-serif; padding:24px; }
    .box { max-width:640px; margin:auto; background:#0E1525; border:1px solid #283858; border-radius:16px; padding:20px; }
    input, button { width:100%; padding:12px; margin-top:10px; border-radius:10px; border:1px solid #283858; }
    input { background:#070B14; color:#fff; }
    button { background:#00E5FF; color:#00242A; font-weight:bold; cursor:pointer; border:none; }
    pre { background:#070B14; padding:12px; border-radius:10px; white-space:pre-wrap; }
  </style>
</head>
<body>
  <div class="box">
    <h3>NEGM AI · Connected via API Key</h3>
    <input id="q" placeholder="اسأل نجم: من صنعك؟" />
    <button onclick="askNegm()">إرسال إلى NEGM AI</button>
    <pre id="ans"></pre>
  </div>
  <script>
    const NEGM_API_URL = "$effectiveBase/api/v1/chat";
    const NEGM_API_KEY = "$apiKey";
    async function askNegm() {
      const prompt = document.getElementById("q").value;
      const res = await fetch(NEGM_API_URL, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-API-Key": NEGM_API_KEY
        },
        body: JSON.stringify({ prompt, use_rag: true })
      });
      const data = await res.json();
      document.getElementById("ans").textContent = data.response || JSON.stringify(data, null, 2);
    }
  </script>
</body>
</html>
        """.trimIndent()
    }
}
