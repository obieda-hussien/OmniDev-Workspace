package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import com.omnidev.workspace.domain.engine.LocalSpecialistAdvice
import kotlin.math.ln

/**
 * Shared retrieval engine for Omni Memory.
 *
 * Combines multilingual local semantic similarity, exact phrase matching, token overlap,
 * tag/category boosts, and a small in-memory embedding cache. Both the classic knowledge tools
 * and the legacy vector tools use this same engine and the same [KnowledgeSnippet] corpus.
 */
object HybridMemorySearchEngine {

    data class Match(
        val snippet: KnowledgeSnippet,
        val score: Double,
        val semanticScore: Double,
        val lexicalScore: Double,
        val reason: String
    )

    data class Weights(
        val semanticWeight: Double = 0.45,
        val bm25Weight: Double = 0.35,
        val exactPhraseBonus: Double = 0.12,
        val tagCategoryBoost: Double = 0.05,
        val recencyWeight: Double = 0.03,
        val neuralWeight: Double = 0.04,
        val contentFieldWeight: Double = 1.0,
        val tagFieldWeight: Double = 1.6,
        val categoryFieldWeight: Double = 1.2,
        val k1: Double = 1.2,
        val b: Double = 0.75,
        val prefixCredit: Double = 0.35,
        val minSemanticScore: Double = 0.15,
        val minCombinedScore: Double = 0.10,
        val useBm25: Boolean = true,
        // Arabic attaches conjunctions and prepositions to the word itself.
        // Indexing the bare stem beside the word keeps exact matches and adds those.
        val useArabicStems: Boolean = true,
        // English writes the same word as retry/retries and rotate/rotating/rotated.
        // Prefix credit cannot bridge those, so index the base form beside the word too.
        val useEnglishStems: Boolean = true,
        // legacy knobs (used only when useBm25 == false)
        val legacyOverlapWeight: Double = 0.58,
        val legacyPrefixWeight: Double = 0.16,
        val legacyTagCoverageWeight: Double = 0.18,
        val legacyCategoryCoverageWeight: Double = 0.08,
        val legacySemanticWeight: Double = 0.52,
        val legacyLexicalWeight: Double = 0.34,
        val legacyExactPhraseBonus: Double = 0.14,
        val legacyTagBoost: Double = 0.04
    ) {
        companion object {
            val DEFAULT = Weights()
            val LEGACY = Weights(
                semanticWeight = 0.52,
                bm25Weight = 0.34,
                exactPhraseBonus = 0.14,
                tagCategoryBoost = 0.04,
                recencyWeight = 0.0,
                neuralWeight = 0.04,
                minSemanticScore = 0.15,
                minCombinedScore = 0.08,
                useBm25 = false
            )
        }
    }

    private data class CacheKey(val id: Long, val fingerprint: Int)

    private data class DocStats(
        val snippet: KnowledgeSnippet,
        val normalizedContent: String,
        val normalizedTags: String,
        val normalizedCategory: String,
        val document: String,
        val contentTokens: List<String>,
        val tagTokens: List<String>,
        val categoryTokens: List<String>,
        val docTokens: List<String>,
        val contentTf: Map<String, Int>,
        val tagTf: Map<String, Int>,
        val categoryTf: Map<String, Int>,
        val docTokenSet: Set<String>,
        val contentTokenSet: Set<String>,
        val contentWords: Int,
        val tagWords: Int,
        val categoryWords: Int,
        val tagTokenSet: Set<String>,
        val categoryTokenSet: Set<String>,
        val length: Int
    )

    private val embeddingCache = object : LinkedHashMap<CacheKey, FloatArray>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, FloatArray>?): Boolean =
            size > MAX_EMBEDDING_CACHE
    }

    fun rank(
        query: String,
        corpus: List<KnowledgeSnippet>,
        topK: Int
    ): List<Match> = rank(query, corpus, topK, Weights.DEFAULT)

    fun rank(
        query: String,
        corpus: List<KnowledgeSnippet>,
        topK: Int,
        weights: Weights
    ): List<Match> {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank() || corpus.isEmpty() || topK <= 0) return emptyList()

        val normalizedQuery = OmniMemoryEmbedder.normalizeText(cleanQuery).trim().replace(WHITESPACE, " ")
        val queryTokens = tokenize(normalizedQuery, weights.useArabicStems, weights.useEnglishStems)
        if (normalizedQuery.isBlank() || queryTokens.isEmpty()) return emptyList()

        val queryEmbedding = OmniMemoryEmbedder.embed(cleanQuery)
        val docs = corpus.mapNotNull { buildDoc(it, weights.useArabicStems, weights.useEnglishStems) }
        if (docs.isEmpty()) return emptyList()

        val maxCreated = docs.maxOfOrNull { it.snippet.createdAt } ?: 0L
        val minCreated = docs.minOfOrNull { it.snippet.createdAt } ?: 0L
        val createdRange = (maxCreated - minCreated).coerceAtLeast(1L)

        val bm25Scores = if (weights.useBm25) bm25Scores(queryTokens, docs, weights) else emptyMap()

        val order = compareByDescending<Match> { it.score }
            .thenByDescending { it.snippet.createdAt }
            .thenByDescending { it.snippet.id }
        val shortlist = docs.asSequence()
            .mapNotNull { doc -> score(doc, normalizedQuery, queryTokens, queryEmbedding, bm25Scores[doc.snippet.id] ?: 0.0, minCreated, createdRange, weights) }
            .sortedWith(order)
            .take(maxOf(topK, RERANK_SHORTLIST))
            .toList()
        if (shortlist.size <= 1) return shortlist.take(topK)

        val reranked = rerank(shortlist, cleanQuery, maxOf(topK, RERANK_SHORTLIST), weights)
        return reranked.sortedWith(order).take(topK)
    }

    private fun buildDoc(snippet: KnowledgeSnippet, arabicStems: Boolean, englishStems: Boolean): DocStats? {
        val normalizedContent = OmniMemoryEmbedder.normalizeText(snippet.content).trim().replace(WHITESPACE, " ")
        val normalizedTags = OmniMemoryEmbedder.normalizeText(snippet.tags).trim().replace(WHITESPACE, " ")
        val normalizedCategory = OmniMemoryEmbedder.normalizeText(snippet.category).trim().replace(WHITESPACE, " ")
        val document = listOf(normalizedContent, normalizedTags, normalizedCategory)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (document.isBlank()) return null
        val contentTokens = tokenizeList(normalizedContent, arabicStems, englishStems)
        val tagTokens = tokenizeList(normalizedTags, arabicStems, englishStems)
        val categoryTokens = tokenizeList(normalizedCategory, arabicStems, englishStems)
        val contentWords = wordCount(normalizedContent)
        val tagWords = wordCount(normalizedTags)
        val categoryWords = wordCount(normalizedCategory)
        val docTokens = contentTokens + tagTokens + categoryTokens
        return DocStats(
            snippet = snippet,
            normalizedContent = normalizedContent,
            normalizedTags = normalizedTags,
            normalizedCategory = normalizedCategory,
            document = document,
            contentTokens = contentTokens,
            tagTokens = tagTokens,
            categoryTokens = categoryTokens,
            docTokens = docTokens,
            contentTf = termFreq(contentTokens),
            tagTf = termFreq(tagTokens),
            categoryTf = termFreq(categoryTokens),
            docTokenSet = docTokens.toSet(),
            contentTokenSet = contentTokens.toSet(),
            contentWords = contentWords,
            tagWords = tagWords,
            categoryWords = categoryWords,
            tagTokenSet = tagTokens.toSet(),
            categoryTokenSet = categoryTokens.toSet(),
            length = (contentWords + tagWords + categoryWords).coerceAtLeast(1)
        )
    }

    private fun bm25Scores(queryTokens: Set<String>, docs: List<DocStats>, weights: Weights): Map<Long, Double> {
        val n = docs.size.toDouble()
        val avgdl = docs.map { it.length }.average().coerceAtLeast(1.0)
        val df = mutableMapOf<String, Int>()
        for (q in queryTokens) {
            var count = 0
            for (d in docs) {
                if (containsTokenOrPrefix(q, d.docTokenSet, weights.prefixCredit) > 0.0) count++
            }
            df[q] = count
        }
        val raw = docs.associate { doc ->
            var score = 0.0
            for (q in queryTokens) {
                val docFreq = df[q] ?: 0
                val idf = ln(1.0 + (n - docFreq + 0.5) / (docFreq + 0.5))
                score += weights.contentFieldWeight * bm25Field(q, doc.contentTf, doc.contentWords, doc.contentTokenSet, avgdl, weights, idf)
                score += weights.tagFieldWeight * bm25Field(q, doc.tagTf, doc.tagWords, doc.tagTokenSet, avgdl, weights, idf)
                score += weights.categoryFieldWeight * bm25Field(q, doc.categoryTf, doc.categoryWords, doc.categoryTokenSet, avgdl, weights, idf)
            }
            doc.snippet.id to score
        }
        val maxScore = raw.values.maxOrNull() ?: 0.0
        if (maxScore <= 0.0) return raw
        return raw.mapValues { (_, v) -> (v / maxScore).coerceIn(0.0, 1.0) }
    }

    private fun bm25Field(
        queryToken: String,
        tfMap: Map<String, Int>,
        fieldLength: Int,
        fieldTokenSet: Set<String>,
        avgdl: Double,
        weights: Weights,
        idf: Double
    ): Double {
        if (fieldLength <= 0) return 0.0
        val exactTf = tfMap[queryToken] ?: 0
        val credit = if (exactTf > 0) 1.0 else containsTokenOrPrefix(queryToken, fieldTokenSet, weights.prefixCredit)
        if (credit <= 0.0) return 0.0
        val tf = if (exactTf > 0) exactTf.toDouble() else credit
        val denom = tf + weights.k1 * (1.0 - weights.b + weights.b * (fieldLength.toDouble() / avgdl))
        if (denom <= 0.0) return 0.0
        return idf * ((tf * (weights.k1 + 1.0)) / denom) * credit
    }

    private fun containsTokenOrPrefix(queryToken: String, tokens: Set<String>, prefixCredit: Double): Double {
        if (tokens.contains(queryToken)) return 1.0
        // partial credit for prefix match inside BM25 rather than separate additive bucket
        var best = 0.0
        for (t in tokens) {
            if (t.startsWith(queryToken) || queryToken.startsWith(t)) {
                val minLen = minOf(t.length, queryToken.length).toDouble()
                val maxLen = maxOf(t.length, queryToken.length).toDouble()
                val ratio = (minLen / maxLen) * prefixCredit
                if (ratio > best) best = ratio
            }
        }
        return best
    }

    private fun score(
        doc: DocStats,
        normalizedQuery: String,
        queryTokens: Set<String>,
        queryEmbedding: FloatArray,
        bm25Normalized: Double,
        minCreated: Long,
        createdRange: Long,
        weights: Weights
    ): Match? {
        val exactPhrase = doc.normalizedContent.contains(normalizedQuery) || doc.normalizedTags.contains(normalizedQuery)
        val tagCoverage = coverage(queryTokens, doc.tagTokenSet)
        val categoryCoverage = coverage(queryTokens, doc.categoryTokenSet)
        val semantic = OmniMemoryEmbedder
            .cosine(queryEmbedding, embeddingFor(doc.snippet))
            .coerceAtLeast(0f)
            .toDouble()

        val lexical: Double
        var combined: Double
        if (weights.useBm25) {
            lexical = bm25Normalized.coerceIn(0.0, 1.0)
            val tagCat = ((tagCoverage * 0.7) + (categoryCoverage * 0.3)).coerceIn(0.0, 1.0)
            val recency = ((doc.snippet.createdAt - minCreated).toDouble() / createdRange.toDouble()).coerceIn(0.0, 1.0)
            combined = semantic * weights.semanticWeight + lexical * weights.bm25Weight + tagCat * weights.tagCategoryBoost + recency * weights.recencyWeight
            if (exactPhrase) combined += weights.exactPhraseBonus
        } else {
            val overlap = coverage(queryTokens, doc.docTokenSet)
            val prefixCoverage = prefixCoverage(queryTokens, doc.docTokenSet)
            lexical = (
                overlap * weights.legacyOverlapWeight +
                    prefixCoverage * weights.legacyPrefixWeight +
                    tagCoverage * weights.legacyTagCoverageWeight +
                    categoryCoverage * weights.legacyCategoryCoverageWeight
                ).coerceIn(0.0, 1.0)
            combined = semantic * weights.legacySemanticWeight + lexical * weights.legacyLexicalWeight
            if (exactPhrase) combined += weights.legacyExactPhraseBonus
            if (tagCoverage >= 0.5) combined += weights.legacyTagBoost
        }
        combined = combined.coerceIn(0.0, 1.0)

        // Hash embeddings can collide. Require either lexical evidence or a meaningful semantic
        // signal before a candidate can enter the result set.
        if (!exactPhrase && lexical <= 0.0 && semantic < weights.minSemanticScore) return null
        if (combined < weights.minCombinedScore) return null

        val reason = when {
            exactPhrase -> "exact phrase"
            tagCoverage >= 0.5 -> "tags + semantic"
            lexical >= 0.5 -> "keyword + semantic"
            semantic >= 0.45 -> "strong semantic"
            else -> "semantic"
        }

        return Match(
            snippet = doc.snippet,
            score = combined,
            semanticScore = semantic,
            lexicalScore = lexical,
            reason = reason
        )
    }

    private fun rerank(shortlist: List<Match>, query: String, limit: Int, weights: Weights): List<Match> {
        val top = shortlist.take(limit)
        val model = LocalSpecialistAdvice.models ?: return top
        val encodedQuery = model.embed(query)
        return shortlist.mapIndexed { index, match ->
            if (index >= limit) return@mapIndexed match
            // The learned vector only reorders matches admitted by the existing relevance checks.
            val snippet = match.snippet
            val vector = model.embed("${snippet.content} ${snippet.tags} ${snippet.category}")
            val similarity = OmniMemoryEmbedder.cosine(encodedQuery, vector).coerceIn(0f, 1f)
            match.copy(score = (match.score + weights.neuralWeight * similarity).coerceAtMost(1.0))
        }
    }

    private fun embeddingFor(snippet: KnowledgeSnippet): FloatArray {
        val fingerprint = 31 * snippet.content.hashCode() + 17 * snippet.tags.hashCode() + snippet.category.hashCode()
        val key = CacheKey(snippet.id, fingerprint)
        synchronized(embeddingCache) {
            embeddingCache[key]?.let { return it }
        }

        val generated = OmniMemoryEmbedder.embed("${snippet.content} ${snippet.tags} ${snippet.category}")
        synchronized(embeddingCache) {
            embeddingCache[key] = generated
        }
        return generated
    }

    private fun tokenize(normalized: String, arabicStems: Boolean, englishStems: Boolean): Set<String> =
        tokens(normalized, arabicStems, englishStems).toSet()

    private fun tokenizeList(normalized: String, arabicStems: Boolean, englishStems: Boolean): List<String> =
        tokens(normalized, arabicStems, englishStems)

    /**
     * Every word first, then the stems that prefix credit cannot reach while the budget allows.
     * A stem must never push a word out of the window: a long note would lose words it contains.
     */
    internal fun tokens(normalized: String, arabicStems: Boolean, englishStems: Boolean): List<String> {
        val words = normalized
            .split(WHITESPACE)
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .take(MAX_QUERY_TOKENS)
            .toList()
        if (!arabicStems && !englishStems) return words
        val out = ArrayList<String>(words.size * 2)
        out += words
        for (word in words) {
            if (out.size >= MAX_QUERY_TOKENS) break
            for (stem in stemsOf(word, arabicStems, englishStems)) {
                if (out.size >= MAX_QUERY_TOKENS) break
                if (stem !in out) out += stem
            }
        }
        return out
    }

    /** The bare stems of one word, in the order they should be indexed. */
    private fun stemsOf(token: String, arabicStems: Boolean, englishStems: Boolean): List<String> {
        val stems = ArrayList<String>(2)
        if (arabicStems) stems += arabicStems(token)
        if (englishStems) stems += englishStems(token)
        return stems
    }

    /**
     * Arabic attaches conjunctions and prepositions to the word, and notes are full of them.
     * Removing up to two leading clitics and one trailing pronoun yields the form the note
     * itself usually stores. The original token is always kept, so this can only add matches,
     * never remove one.
     */
    private fun arabicStems(token: String): List<String> {
        if (token.isEmpty() || token[0] !in ARABIC_LETTERS) return emptyList()
        val stems = LinkedHashSet<String>()
        var rest = token
        var stripped = 0
        while (stripped < 2) {
            val prefix = ARABIC_PREFIXES.firstOrNull { rest.length >= it.length + 3 && rest.startsWith(it) } ?: break
            rest = rest.substring(prefix.length)
            stems += rest
            stripped++
        }
        val suffix = ARABIC_SUFFIXES.firstOrNull { rest.length >= it.length + 3 && rest.endsWith(it) }
        if (suffix != null) stems += rest.dropLast(suffix.length)
        stems.remove(token)
        return stems.filter { it.length >= 3 }
    }

    /**
     * English inflections that prefix credit cannot bridge: retry/retries, rotate/rotating/rotated.
     * Only letters are folded, so codes and package names keep their exact token, and the original
     * word is always kept, so this can only add matches, never remove one.
     */
    private fun englishStems(token: String): List<String> {
        if (token.length < 5 || token.any { it !in 'a'..'z' }) return emptyList()
        val stems = LinkedHashSet<String>()
        if (token.endsWith("ies")) stems += token.dropLast(3) + "y"
        if (token.endsWith("ing")) {
            val base = token.dropLast(3)
            stems += base
            stems += base + "e"
        }
        if (token.endsWith("ed")) {
            val base = token.dropLast(2)
            stems += base
            stems += base + "e"
        }
        stems.remove(token)
        return stems.filter { it.length >= 4 }
    }

    /**
     * How many words a field holds, before any stem is indexed beside them. BM25 normalises by
     * document length, and a stem is not a word the note contains, so counting stems would make
     * an inflected note look longer than it is and dilute its score.
     */
    private fun wordCount(normalized: String): Int =
        normalized
            .split(WHITESPACE)
            .asSequence()
            .map { it.trim() }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .take(MAX_QUERY_TOKENS)
            .count()

    private fun termFreq(tokens: List<String>): Map<String, Int> {
        val m = LinkedHashMap<String, Int>()
        for (t in tokens) m[t] = (m[t] ?: 0) + 1
        return m
    }

    private fun coverage(query: Set<String>, candidate: Set<String>): Double {
        if (query.isEmpty() || candidate.isEmpty()) return 0.0
        return query.count { it in candidate }.toDouble() / query.size.toDouble()
    }

    private fun prefixCoverage(query: Set<String>, candidate: Set<String>): Double {
        if (query.isEmpty() || candidate.isEmpty()) return 0.0
        val hits = query.count { queryToken ->
            candidate.any { candidateToken ->
                candidateToken.startsWith(queryToken) || queryToken.startsWith(candidateToken)
            }
        }
        return hits.toDouble() / query.size.toDouble()
    }

    private val WHITESPACE = Regex("\\s+")
    private val ARABIC_LETTERS = '\u0621'..'\u064A'
    // Longest first: a two-letter clitic must be tried before its one-letter part.
    private val ARABIC_PREFIXES = listOf("وال", "بال", "كال", "فال", "لل", "ال", "و", "ف", "ب", "ك", "ل")
    private val ARABIC_SUFFIXES = listOf("ها", "هم", "هن", "كم", "نا", "ات", "ون", "ين", "ه", "ك", "ي")
    private const val RERANK_SHORTLIST = 30
    private const val MAX_QUERY_TOKENS = 64
    private const val MAX_EMBEDDING_CACHE = 4096

    private val STOP_WORDS = setOf(
        "the", "a", "an", "and", "or", "is", "are", "to", "of", "for", "in", "on",
        "with", "this", "that", "from", "by", "my", "your", "our", "their",
        "في", "من", "علي", "الى", "عن", "هذا", "هذه", "ذلك", "هو", "هي", "انا",
        "انت", "نحن", "مع", "او", "ثم", "كل", "اي", "ما", "لا", "لم", "لن"
    )
}
