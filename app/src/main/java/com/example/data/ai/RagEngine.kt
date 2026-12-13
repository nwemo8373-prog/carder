package com.example.data.ai

import com.example.data.local.KnowledgeChunkEntity
import kotlin.math.ln
import kotlin.math.sqrt

data class RagMatch(
    val chunk: KnowledgeChunkEntity,
    val score: Double
)

object RagEngine {
    private val STOP_WORDS = setOf(
        "the", "is", "at", "which", "on", "and", "a", "an", "to", "in", "for", "of", "with", "that", "this",
        "من", "في", "على", "إلى", "عن", "مع", "هذا", "هذه", "التي", "الذي", "ما", "هو", "هي", "كان", "أن"
    )

    fun normalizeArabicAndLatin(text: String): String {
        return text
            .lowercase()
            .replace(Regex("[\\u064B-\\u065F\\u0670]"), "") // Strip Arabic tashkeel
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
    }

    fun tokenize(text: String): List<String> {
        val normalized = normalizeArabicAndLatin(text)
        return Regex("[\\p{L}\\p{N}_]{2,}")
            .findAll(normalized)
            .map { it.value }
            .filter { it !in STOP_WORDS }
            .toList()
    }

    fun extractKeywords(text: String, limit: Int = 8): List<String> {
        val freq = mutableMapOf<String, Int>()
        for (token in tokenize(text)) {
            freq[token] = (freq[token] ?: 0) + 1
        }
        return freq.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    fun chunkText(text: String, chunkSize: Int = 480, overlap: Int = 80): List<String> {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= chunkSize) return listOf(clean)

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < clean.length) {
            val end = (start + chunkSize).coerceAtMost(clean.length)
            val slice = clean.substring(start, end).trim()
            if (slice.isNotEmpty()) chunks.add(slice)
            if (end == clean.length) break
            start = (end - overlap).coerceAtLeast(start + 1)
        }
        return chunks
    }

    fun searchTopK(
        query: String,
        chunks: List<KnowledgeChunkEntity>,
        topK: Int = 4
    ): List<RagMatch> {
        if (query.isBlank() || chunks.isEmpty()) return emptyList()
        val queryTokens = tokenize(query)
        if (queryTokens.isEmpty()) return emptyList()

        val docTokensList = chunks.map { chunk ->
            tokenize("${chunk.sourceTitle} ${chunk.keywords} ${chunk.content}")
        }

        val docCount = chunks.size.toDouble()
        val idf = mutableMapOf<String, Double>()
        for (token in queryTokens.distinct()) {
            val df = docTokensList.count { token in it }
            idf[token] = ln((docCount + 1.0) / (df + 1.0)) + 1.0
        }

        val queryTf = queryTokens.groupingBy { it }.eachCount()
        val queryVec = queryTf.mapValues { (term, count) -> count.toDouble() * (idf[term] ?: 1.0) }
        val queryNorm = sqrt(queryVec.values.sumOf { it * it }).coerceAtLeast(1e-9)

        return chunks.mapIndexedNotNull { index, chunk ->
            val docTokens = docTokensList[index]
            if (docTokens.isEmpty()) return@mapIndexedNotNull null
            val docTf = docTokens.groupingBy { it }.eachCount()

            var dot = 0.0
            var docNormSq = 0.0
            for ((term, qWeight) in queryVec) {
                val dCount = docTf[term]?.toDouble() ?: 0.0
                if (dCount > 0.0) {
                    val dWeight = dCount * (idf[term] ?: 1.0)
                    dot += qWeight * dWeight
                }
            }
            for ((term, count) in docTf) {
                val w = count.toDouble() * (idf[term] ?: 1.0)
                docNormSq += w * w
            }
            val docNorm = sqrt(docNormSq).coerceAtLeast(1e-9)
            val cosine = dot / (queryNorm * docNorm)
            if (cosine > 0.01) RagMatch(chunk, cosine) else null
        }
            .sortedByDescending { it.score }
            .take(topK)
    }
}
