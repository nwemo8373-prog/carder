package com.example.data.network

import android.util.Log
import com.example.data.ai.NegmAiRepository
import com.example.data.preferences.NegmSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets

private const val TAG = "NegmLocalHttpServer"

class NegmLocalHttpServer(
    private val repo: NegmAiRepository,
    private val settingsProvider: () -> NegmSettings
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var boundPort: Int = 0
        private set

    val isRunning: Boolean
        get() = serverSocket != null && serverSocket?.isClosed == false

    fun start(preferredPort: Int = 8088): Result<Int> {
        if (isRunning) return Result.success(boundPort)
        return try {
            val socket = runCatching { ServerSocket(preferredPort) }
                .getOrElse { ServerSocket(0) }
            serverSocket = socket
            boundPort = socket.localPort
            acceptJob = scope.launch {
                while (isActive && !socket.isClosed) {
                    try {
                        val client = socket.accept()
                        launch { handleClient(client) }
                    } catch (e: Exception) {
                        if (!socket.isClosed) {
                            Log.w(TAG, "Accept error: ${e.message}")
                        }
                    }
                }
            }
            Log.i(TAG, "NEGM AI HTTP API Server started on port $boundPort")
            Result.success(boundPort)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start local HTTP server", e)
            Result.failure(e)
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        boundPort = 0
    }

    fun getDisplayBaseUrl(): String {
        val port = if (boundPort > 0) boundPort else 8088
        val lanIp = findLanIpAddress()
        return if (lanIp != null) "http://$lanIp:$port" else "http://127.0.0.1:$port"
    }

    private fun findLanIpAddress(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 15_000
            val input = BufferedInputStream(client.getInputStream())
            val headerBytes = ByteArrayOutputStream()
            var prev = 0
            var matched = 0
            while (true) {
                val b = input.read()
                if (b == -1) break
                headerBytes.write(b)
                if ((matched == 0 || matched == 2) && b == '\r'.code) matched++
                else if ((matched == 1 || matched == 3) && b == '\n'.code) matched++
                else matched = if (b == '\r'.code) 1 else 0
                if (matched == 4 || headerBytes.size() > 32_768) break
                prev = b
            }

            val rawHeaders = headerBytes.toString(StandardCharsets.UTF_8.name())
            val lines = rawHeaders.split("\r\n").filter { it.isNotBlank() }
            if (lines.isEmpty()) return

            val requestLine = lines.first().split(" ")
            val method = requestLine.getOrNull(0)?.uppercase() ?: "GET"
            val rawUri = requestLine.getOrNull(1) ?: "/"
            val path = rawUri.substringBefore("?")
            val queryString = rawUri.substringAfter("?", "")

            val headers = mutableMapOf<String, String>()
            for (line in lines.drop(1)) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] =
                        line.substring(idx + 1).trim()
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 1_048_576) ?: 0
            val bodyString = if (contentLength > 0) {
                val buf = ByteArray(contentLength)
                var totalRead = 0
                while (totalRead < contentLength) {
                    val r = input.read(buf, totalRead, contentLength - totalRead)
                    if (r == -1) break
                    totalRead += r
                }
                String(buf, 0, totalRead, StandardCharsets.UTF_8)
            } else {
                "{}"
            }

            if (method == "OPTIONS") {
                writeHttpResponse(client, 204, "text/plain", "")
                return
            }

            if (method == "GET" && path == "/") {
                writeHttpResponse(client, 200, "text/html; charset=utf-8", embeddedPortalHtml())
                return
            }

            val queryKey = queryString.split("&")
                .firstOrNull { it.startsWith("key=") }
                ?.substringAfter("key=")
                ?.trim()

            val apiKey = headers["x-api-key"]
                ?: headers["x-goog-api-key"]
                ?: headers["authorization"]?.removePrefix("Bearer ")?.removePrefix("bearer ")?.trim()
                ?: queryKey
                ?: ""

            if (apiKey.isBlank()) {
                val err = JSONObject()
                    .put("error", "Missing X-API-Key, Authorization Bearer header, or ?key= query param")
                    .put("provider", "NEGM AI")
                    .toString(2)
                writeHttpResponse(client, 401, "application/json; charset=utf-8", err)
                return
            }

            val execResult = repo.executeDeveloperEndpoint(
                endpointPath = path,
                method = method,
                requestJson = bodyString,
                apiKeyString = apiKey,
                settings = settingsProvider()
            )
            writeHttpResponse(
                client,
                execResult.statusCode,
                "application/json; charset=utf-8",
                execResult.responseJson
            )
        }
    }

    private fun writeHttpResponse(
        socket: Socket,
        statusCode: Int,
        contentType: String,
        body: String
    ) {
        val statusText = when (statusCode) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            429 -> "Too Many Requests"
            else -> "Internal Server Error"
        }
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Content-Type, X-API-Key, Authorization\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("X-Powered-By: NEGM-AI\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.UTF_8)

        val out = socket.getOutputStream()
        out.write(header)
        if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
        out.flush()
    }

    private fun embeddedPortalHtml(): String = """
        <!DOCTYPE html>
        <html lang="ar" dir="rtl">
        <head>
          <meta charset="UTF-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <title>NEGM AI · Live API & Web Portal</title>
          <style>
            :root { --bg:#070B14; --card:#0E1525; --cyan:#00E5FF; --emerald:#10B981; --text:#F1F5F9; --muted:#94A3B8; --border:#283858; }
            * { box-sizing:border-box; font-family: system-ui, -apple-system, sans-serif; }
            body { margin:0; background:var(--bg); color:var(--text); min-height:100vh; padding:20px; }
            .wrap { max-width:860px; margin:0 auto; }
            .header { display:flex; align-items:center; justify-content:space-between; margin-bottom:20px; padding:16px; background:var(--card); border:1px solid var(--border); border-radius:16px; }
            .brand { display:flex; align-items:center; gap:12px; font-weight:800; font-size:20px; }
            .badge { font-size:12px; padding:4px 10px; border-radius:99px; background:rgba(16,185,129,.15); color:var(--emerald); border:1px solid rgba(16,185,129,.4); }
            .card { background:var(--card); border:1px solid var(--border); border-radius:16px; padding:18px; margin-bottom:16px; }
            input, textarea { width:100%; background:#070B14; color:var(--text); border:1px solid var(--border); border-radius:10px; padding:12px; margin-top:8px; }
            button { margin-top:10px; background:var(--cyan); color:#00242A; font-weight:700; border:none; border-radius:10px; padding:12px 18px; cursor:pointer; }
            pre { background:#070B14; border:1px solid var(--border); padding:14px; border-radius:10px; overflow:auto; direction:ltr; text-align:left; white-space:pre-wrap; }
          </style>
        </head>
        <body>
          <div class="wrap">
            <div class="header">
              <div class="brand">
                <svg width="32" height="32" viewBox="0 0 64 64" fill="none"><polygon points="32,4 40,24 60,32 40,40 32,60 24,40 4,32 24,24" fill="#00E5FF"/><polygon points="32,14 37,27 50,32 37,37 32,50 27,37 14,32 27,27" fill="#10B981"/></svg>
                <span>NEGM <span style="color:var(--cyan)">AI</span> Portal</span>
              </div>
              <span class="badge">LIVE API ACTIVE</span>
            </div>
            <div class="card">
              <label>NEGM API Key (X-API-Key)</label>
              <input id="apiKey" placeholder="ngm_live_..." />
              <label style="display:block;margin-top:12px;">Prompt / Question (اسأل نجم AI)</label>
              <textarea id="prompt" rows="3" placeholder="من صنعك؟ أو اكتب سؤالك هنا..."></textarea>
              <button onclick="sendChat()">Send to NEGM AI API</button>
            </div>
            <div class="card">
              <strong>Response JSON / Answer</strong>
              <pre id="output">Ready...</pre>
            </div>
          </div>
          <script>
            async function sendChat() {
              const out = document.getElementById('output');
              out.textContent = 'Connecting to NEGM AI...';
              const res = await fetch('/api/v1/chat', {
                method: 'POST',
                headers: {
                  'Content-Type': 'application/json',
                  'X-API-Key': document.getElementById('apiKey').value.trim()
                },
                body: JSON.stringify({
                  prompt: document.getElementById('prompt').value,
                  model: 'gemini-4-hydrogen',
                  use_rag: true
                })
              });
              const data = await res.json();
              out.textContent = JSON.stringify(data, null, 2);
            }
          </script>
        </body>
        </html>
    """.trimIndent()
}
