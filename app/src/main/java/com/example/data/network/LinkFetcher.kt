package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ExtractedLinkData(
    val url: String,
    val sourceType: String, // YOUTUBE, TIKTOK, WEBSITE, DOCS, ARTICLE
    val title: String,
    val description: String,
    val extractedText: String,
    val httpStatus: Int
)

object LinkFetcher {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val blockedHosts = setOf(
        "localhost",
        "localhost.localdomain",
        "metadata.google.internal",
        "metadata",
        "169.254.169.254",
        "0.0.0.0",
        "::1"
    )

    fun isForbiddenIpAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 10.0.0.0/8, 127.0.0.0/8, 0.0.0.0/8, 169.254.0.0/16, 172.16.0.0/12, 192.168.0.0/16, 100.64.0.0/10
            if (b0 == 0 || b0 == 10 || b0 == 127) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
            if (b0 == 100 && b1 in 64..127) return true
        } else if (address is Inet6Address && bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // Unique Local fc00::/7 or Link-local fe80::/10
            if ((b0 and 0xFE) == 0xFC) return true
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
        }
        return false
    }

    fun validateSafePublicUrl(
        rawUrl: String,
        resolveDns: Boolean = true
    ): Result<String> {
        val trimmed = rawUrl.trim()
        val hasExplicitScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(trimmed)
        val normalized = if (hasExplicitScheme) {
            trimmed
        } else {
            "https://$trimmed"
        }

        val parsed = runCatching { URL(normalized) }.getOrElse {
            return Result.failure(IllegalArgumentException("SSRF Blocked: Invalid URL syntax."))
        }
        val scheme = parsed.protocol.lowercase()
        if (scheme != "http" && scheme != "https") {
            return Result.failure(SecurityException("SSRF Blocked: Only http/https URLs are permitted."))
        }
        if (parsed.userInfo != null) {
            return Result.failure(SecurityException("SSRF Blocked: Embedded URL credentials are not permitted."))
        }
        val host = parsed.host.lowercase().trimEnd('.')
        if (host.isBlank() || host in blockedHosts || host.endsWith(".local") || host.endsWith(".internal")) {
            return Result.failure(SecurityException("SSRF Blocked: Private or internal host '$host' is forbidden."))
        }

        // Literal IP check works even offline
        if (host.matches(Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$")) || ":" in host) {
            val addr = runCatching { InetAddress.getByName(host.trim('[', ']')) }.getOrNull()
                ?: return Result.failure(SecurityException("SSRF Blocked: Unparseable IP literal."))
            if (isForbiddenIpAddress(addr)) {
                return Result.failure(SecurityException("SSRF Blocked: Target IP '${addr.hostAddress}' belongs to a restricted network range."))
            }
        } else if (resolveDns) {
            val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull()
            if (resolved != null && resolved.any { isForbiddenIpAddress(it) }) {
                return Result.failure(SecurityException("SSRF Blocked: Domain '$host' resolved to a restricted/private IP address."))
            }
        }
        return Result.success(parsed.toExternalForm())
    }

    fun detectSourceType(url: String): String {
        val lower = url.lowercase()
        return when {
            "youtube.com" in lower || "youtu.be" in lower -> "YOUTUBE"
            "tiktok.com" in lower -> "TIKTOK"
            "docs." in lower || "github.com" in lower || "developer." in lower || "arxiv.org" in lower || "readthedocs" in lower -> "DOCS"
            "medium.com" in lower || "dev.to" in lower || "blog" in lower || "news" in lower -> "ARTICLE"
            else -> "WEBSITE"
        }
    }

    suspend fun fetchUrlContent(rawUrl: String): Result<ExtractedLinkData> = withContext(Dispatchers.IO) {
        val validated = validateSafePublicUrl(rawUrl, resolveDns = true)
        val normalizedUrl = validated.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        val sourceType = detectSourceType(normalizedUrl)
        val oembedMeta = when (sourceType) {
            "YOUTUBE" -> fetchOEmbed("https://www.youtube.com/oembed?url=${URLEncoder.encode(normalizedUrl, "UTF-8")}&format=json")
            "TIKTOK" -> fetchOEmbed("https://www.tiktok.com/oembed?url=${URLEncoder.encode(normalizedUrl, "UTF-8")}")
            else -> null
        }

        try {
            var targetUrl = normalizedUrl
            var redirectCount = 0
            while (redirectCount <= 3) {
                val request = Request.Builder()
                    .url(targetUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) NEGM-AI-LinkIntel/1.0")
                    .header("Accept", "text/html,application/xhtml+xml,application/json,text/plain")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        val loc = response.header("Location").orEmpty()
                        if (loc.isBlank()) {
                            return@withContext Result.failure(IllegalStateException("Empty redirect location"))
                        }
                        val nextUrl = URL(URL(targetUrl), loc).toExternalForm()
                        val nextCheck = validateSafePublicUrl(nextUrl, resolveDns = true)
                        targetUrl = nextCheck.getOrElse { err ->
                            return@withContext Result.failure(err)
                        }
                        redirectCount++
                        return@use
                    }

                    val statusCode = response.code
                    val bodyString = response.body?.string().orEmpty()
                    if (!response.isSuccessful && oembedMeta == null) {
                        return@withContext Result.failure(
                            IllegalStateException("HTTP $statusCode fetching $targetUrl")
                        )
                    }

                    val parsedTitle = oembedMeta?.optString("title")?.takeIf { it.isNotBlank() }
                        ?: extractTitle(bodyString)
                        ?: targetUrl
                    val author = oembedMeta?.optString("author_name").orEmpty()
                    val description = extractMetaDescription(bodyString)
                    val bodyText = stripHtmlToText(bodyString)

                    val combinedText = buildString {
                        if (author.isNotBlank()) appendLine("Creator / Author: $author")
                        if (description.isNotBlank()) appendLine("Meta Description: $description")
                        if (bodyText.isNotBlank()) appendLine(bodyText.take(10_000))
                    }.trim()

                    return@withContext Result.success(
                        ExtractedLinkData(
                            url = targetUrl,
                            sourceType = sourceType,
                            title = parsedTitle,
                            description = description,
                            extractedText = combinedText.ifBlank { parsedTitle },
                            httpStatus = statusCode
                        )
                    )
                }
            }
            Result.failure(IllegalStateException("Too many redirects while fetching $normalizedUrl"))
        } catch (e: Exception) {
            if (oembedMeta != null) {
                val title = oembedMeta.optString("title", normalizedUrl)
                val author = oembedMeta.optString("author_name", "")
                Result.success(
                    ExtractedLinkData(
                        url = normalizedUrl,
                        sourceType = sourceType,
                        title = title,
                        description = "Metadata retrieved via oEmbed ($author)",
                        extractedText = "Title: $title\nAuthor: $author\nURL: $normalizedUrl",
                        httpStatus = 200
                    )
                )
            } else {
                Result.failure(e)
            }
        }
    }

    private fun fetchOEmbed(oembedUrl: String): JSONObject? {
        return runCatching {
            val req = Request.Builder().url(oembedUrl).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string() ?: return null
                JSONObject(raw)
            }
        }.getOrNull()
    }

    private fun extractTitle(html: String): String? {
        val ogRegex = Regex("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        ogRegex.find(html)?.groupValues?.getOrNull(1)?.let { return decodeEntities(it).trim() }
        val titleRegex = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return titleRegex.find(html)?.groupValues?.getOrNull(1)?.let { decodeEntities(it).trim() }
    }

    private fun extractMetaDescription(html: String): String {
        val metaRegex = Regex("<meta[^>]+name=[\"']description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val ogDescRegex = Regex("<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        val found = metaRegex.find(html)?.groupValues?.getOrNull(1)
            ?: ogDescRegex.find(html)?.groupValues?.getOrNull(1)
            ?: ""
        return decodeEntities(found).trim()
    }

    private fun stripHtmlToText(html: String): String {
        if (!html.contains("<")) return html.trim()
        return html
            .replace(Regex("<script[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<noscript[^>]*>.*?</noscript>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<[^>]+>"), " ")
            .let { decodeEntities(it) }
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun decodeEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
    }
}
