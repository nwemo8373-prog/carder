package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.FirebaseAvailability
import com.example.data.ai.RagEngine
import com.example.data.ai.configureAppCheck
import com.example.data.local.KnowledgeChunkEntity
import com.example.data.network.BackendApiClient
import com.example.data.network.LinkFetcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches NEGM AI and configureAppCheck is crash safe`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("NEGM AI", appName)

        // Must never throw even if google-services.json is absent or in unit tests
        configureAppCheck(context, null)
        assertNotNull(FirebaseAvailability.status.statusDetail)
    }

    @Test
    fun `rag engine chunks and retrieves arabic and english knowledge`() {
        val chunks = listOf(
            KnowledgeChunkEntity(
                id = 1L,
                sourceUrl = "https://docs.negm.ai/rag",
                sourceTitle = "دليل محرك المعرفة RAG",
                sourceType = "DOCS",
                chunkIndex = 0,
                content = "يعتمد محرك نجم للذكاء الاصطناعي على استرجاع المعرفة المتجهي RAG دون تعديل أوزان النموذج.",
                keywords = "نجم, المعرفة, RAG",
                tokenCount = 14
            ),
            KnowledgeChunkEntity(
                id = 2L,
                sourceUrl = "https://docs.negm.ai/vision",
                sourceTitle = "Vision OCR Guide",
                sourceType = "DOCS",
                chunkIndex = 0,
                content = "Image intelligence extracts OCR text and detects scenes cleanly.",
                keywords = "vision, ocr, scenes",
                tokenCount = 9
            )
        )

        val arMatches = RagEngine.searchTopK("كيف يعمل محرك المعرفة RAG في نجم؟", chunks, topK = 2)
        assertTrue(arMatches.isNotEmpty())
        assertEquals(1L, arMatches.first().chunk.id)

        val enMatches = RagEngine.searchTopK("extract OCR text", chunks, topK = 2)
        assertTrue(enMatches.isNotEmpty())
        assertEquals(2L, enMatches.first().chunk.id)
    }

    @Test
    fun `link fetcher and developer api client generate valid classifications, ssrf guards, and openapi spec`() {
        assertEquals("YOUTUBE", LinkFetcher.detectSourceType("https://www.youtube.com/watch?v=abc123"))
        assertEquals("TIKTOK", LinkFetcher.detectSourceType("https://www.tiktok.com/@negm/video/123"))
        assertEquals("DOCS", LinkFetcher.detectSourceType("https://developer.android.com/jetpack/compose"))

        // SSRF Guard assertions
        assertTrue(LinkFetcher.validateSafePublicUrl("http://127.0.0.1:8080/admin", resolveDns = false).isFailure)
        assertTrue(LinkFetcher.validateSafePublicUrl("http://169.254.169.254/latest/meta-data/", resolveDns = false).isFailure)
        assertTrue(LinkFetcher.validateSafePublicUrl("http://localhost/internal", resolveDns = false).isFailure)
        assertTrue(LinkFetcher.validateSafePublicUrl("http://192.168.1.10/", resolveDns = false).isFailure)
        assertTrue(LinkFetcher.validateSafePublicUrl("file:///etc/passwd", resolveDns = false).isFailure)
        assertTrue(LinkFetcher.validateSafePublicUrl("https://developer.android.com/jetpack/compose", resolveDns = false).isSuccess)

        val spec = BackendApiClient.openApiSpecJson("")
        assertTrue(spec.contains("/api/v1/chat/completions"))
        assertTrue(spec.contains("/api/v1/analyze/link"))
        assertTrue(spec.contains("/api/v1/analyze/document"))
        assertTrue(spec.contains("/api/v1/models/negm-1"))

        val htmlEmbed = BackendApiClient.htmlEmbedSnippet("http://127.0.0.1:8088", "ngm_live_test123")
        assertTrue(htmlEmbed.contains("X-API-Key"))
        assertTrue(htmlEmbed.contains("ngm_live_test123"))
        assertTrue(htmlEmbed.contains("/api/v1/chat"))

        val openAiSnippet = BackendApiClient.openAiSdkSnippet("http://127.0.0.1:8088", "ngm_live_test123", "negm-1")
        assertTrue(openAiSnippet.contains("OpenAI("))
        assertTrue(openAiSnippet.contains("negm-1"))

        val geminiSnippet = BackendApiClient.geminiRestSnippet("http://127.0.0.1:8088", "ngm_live_test123", "negm-1")
        assertTrue(geminiSnippet.contains(":generateContent?key=ngm_live_test123"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val authState = com.example.data.auth.NegmGoogleAuthHelper.currentOwnerState(context)
        assertNotNull(authState)
    }
}
