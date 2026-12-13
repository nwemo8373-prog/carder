package com.example.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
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
        .followRedirects(true)
        .build()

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
        val normalizedUrl = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl.trim()
        } else {
            "https://${rawUrl.trim()}"
        }

        val sourceType = detectSourceType(normalizedUrl)
        val oembedMeta = when (sourceType) {
            "YOUTUBE" -> fetchOEmbed("https://www.youtube.com/oembed?url=${URLEncoder.encode(normalizedUrl, "UTF-8")}&format=json")
            "TIKTOK" -> fetchOEmbed("https://www.tiktok.com/oembed?url=${URLEncoder.encode(normalizedUrl, "UTF-8")}")
            else -> null
        }

        try {
            val request = Request.Builder()
                .url(normalizedUrl)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15) NEGM-AI-LinkIntel/1.0"
                )
                .header("Accept", "text/html,application/xhtml+xml,application/json,text/plain")
                .build()

            client.newCall(request).execute().use { response ->
                val statusCode = response.code
                val bodyString = response.body?.string().orEmpty()
                if (!response.isSuccessful && oembedMeta == null) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP $statusCode fetching $normalizedUrl")
                    )
                }

                val parsedTitle = oembedMeta?.optString("title")?.takeIf { it.isNotBlank() }
                    ?: extractTitle(bodyString)
                    ?: normalizedUrl
                val author = oembedMeta?.optString("author_name").orEmpty()
                val description = extractMetaDescription(bodyString)
                val bodyText = stripHtmlToText(bodyString)

                val combinedText = buildString {
                    if (author.isNotBlank()) appendLine("Creator / Author: $author")
                    if (description.isNotBlank()) appendLine("Meta Description: $description")
                    if (bodyText.isNotBlank()) appendLine(bodyText.take(10_000))
                }.trim()

                Result.success(
                    ExtractedLinkData(
                        url = normalizedUrl,
                        sourceType = sourceType,
                        title = parsedTitle,
                        description = description,
                        extractedText = combinedText.ifBlank { parsedTitle },
                        httpStatus = statusCode
                    )
                )
            }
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
