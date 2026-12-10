package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridMemorySearchEngineTest {

    @Test
    fun arabicQueryRetrievesArabicPreference() {
        val target = KnowledgeSnippet(
            id = 1,
            category = "user_preference",
            content = "المستخدم يفضل تطوير تطبيقات اندرويد باستخدام كوتلن و Jetpack Compose",
            tags = "android,kotlin,compose"
        )
        val noise = KnowledgeSnippet(
            id = 2,
            category = "general",
            content = "المستخدم يحب لعب الدومينو في وقت الفراغ",
            tags = "games"
        )

        val matches = HybridMemorySearchEngine.rank(
            query = "ايه تفضيلات المستخدم في برمجة اندرويد بكوتلن؟",
            corpus = listOf(noise, target),
            topK = 2
        )

        assertTrue(matches.isNotEmpty())
        assertEquals(target.id, matches.first().snippet.id)
    }

    @Test
    fun englishQueryCanRetrieveMixedLanguageMemory() {
        val target = KnowledgeSnippet(
            id = 10,
            category = "architecture",
            content = "OmniDev يستخدم Jetpack Compose للواجهات و Kotlin في Android",
            tags = "android,architecture,compose,kotlin"
        )
        val other = KnowledgeSnippet(
            id = 11,
            category = "general",
            content = "Coffee preference is black coffee",
            tags = "coffee"
        )

        val matches = HybridMemorySearchEngine.rank(
            query = "Android UI architecture with Jetpack Compose and Kotlin",
            corpus = listOf(other, target),
            topK = 2
        )

        assertTrue(matches.isNotEmpty())
        assertEquals(target.id, matches.first().snippet.id)
    }

    @Test
    fun tagsBoostRelevantMemory() {
        val tagged = KnowledgeSnippet(
            id = 20,
            category = "general",
            content = "Use the preferred mobile UI stack",
            tags = "jetpack compose,kotlin,android"
        )
        val untagged = KnowledgeSnippet(
            id = 21,
            category = "general",
            content = "Use the preferred mobile UI stack",
            tags = ""
        )

        val matches = HybridMemorySearchEngine.rank(
            query = "jetpack compose android",
            corpus = listOf(untagged, tagged),
            topK = 2
        )

        assertEquals(tagged.id, matches.first().snippet.id)
        assertTrue(matches.first().score >= matches.last().score)
    }

    @Test
    fun bm25RerankImprovesOverLegacyOnFixedCorpus() {
        val corpus = listOf(
            KnowledgeSnippet(id = 1, category = "user_preference", content = "المستخدم يفضل تطوير تطبيقات اندرويد باستخدام كوتلن و Jetpack Compose", tags = "android,kotlin,compose", createdAt = 1001),
            KnowledgeSnippet(id = 2, category = "general", content = "المستخدم يحب لعب الدومينو في وقت الفراغ مع الاصدقاء", tags = "games,domino", createdAt = 1002),
            KnowledgeSnippet(id = 3, category = "architecture", content = "OmniDev uses Jetpack Compose for UI and Kotlin on Android", tags = "android,architecture,compose,kotlin", createdAt = 1003),
            KnowledgeSnippet(id = 4, category = "general", content = "Coffee preference is black coffee without sugar", tags = "coffee", createdAt = 1004),
            KnowledgeSnippet(id = 5, category = "orders", content = "Shipment order AX19-7721 delivered to Cairo warehouse on Tuesday", tags = "shipping,order", createdAt = 1005),
            KnowledgeSnippet(id = 6, category = "notes", content = "Meeting notes general discussion about project status update timeline budget review planning next steps action items follow up team sync", tags = "meeting,notes", createdAt = 1006),
            KnowledgeSnippet(id = 7, category = "bugfix", content = "Fixed crash in com.acme.syncadapter when token refresh fails during background sync", tags = "android,bug,sync", createdAt = 1007),
            KnowledgeSnippet(id = 8, category = "bugfix", content = "Crash in com.acme.syncadapter during background sync after token refresh failure was fixed", tags = "android,sync", createdAt = 1008),
            KnowledgeSnippet(id = 9, category = "network", content = "Office wifi password is RiverStone42 and the SSID is OmniGuest", tags = "wifi,network", createdAt = 1009),
            KnowledgeSnippet(id = 10, category = "security", content = "PaymentVault stores card secrets encrypted with AES GCM and never logs keys", tags = "security,paymentvault", createdAt = 1010),
            KnowledgeSnippet(id = 11, category = "meeting", content = "موعد اجتماع الفريق يوم الاثنين الساعة التاسعة صباحا لمراجعة خطة الاصدار", tags = "meeting,plan", createdAt = 1011),
            KnowledgeSnippet(id = 12, category = "travel", content = "سافر المستخدم الى دبي لحضور مؤتمر technology الاسبوع الماضي", tags = "travel,dubai", createdAt = 1012),
            KnowledgeSnippet(id = 13, category = "recipe", content = "Pasta recipe uses tomato basil garlic olive oil and simmer for twenty minutes", tags = "food,recipe", createdAt = 1013),
            KnowledgeSnippet(id = 14, category = "devops", content = "Git workflow requires feature branch pull request and green CI before merge", tags = "git,workflow", createdAt = 1014),
            KnowledgeSnippet(id = 15, category = "finance", content = "Invoice INV-2048-Q was paid by bank transfer on March third", tags = "invoice,finance", createdAt = 1015),
            KnowledgeSnippet(id = 16, category = "user_preference", content = "The user prefers dark theme at night to reduce eye strain", tags = "ui,theme,preference", createdAt = 1016),
            KnowledgeSnippet(id = 17, category = "user_preference", content = "User likes dark mode during nighttime because it is easier on the eyes", tags = "ui,theme", createdAt = 1017),
            KnowledgeSnippet(id = 18, category = "health", content = "تذكير صحي شرب الماء كل ساعتين والمشي لمدة عشر دقائق", tags = "health,reminder", createdAt = 1018),
            KnowledgeSnippet(id = 19, category = "api", content = "Production server endpoint is https://api.omnidev.local/v2/status for health checks", tags = "server,api", createdAt = 1019),
            KnowledgeSnippet(id = 20, category = "music", content = "Favorite music while coding is ambient electronic lo fi", tags = "music", createdAt = 1020),
            KnowledgeSnippet(id = 21, category = "project", content = "مشروع OmniDev Workspace يدعم multilingual memory search داخل التطبيق", tags = "omnidev,memory,search", createdAt = 1021),
            KnowledgeSnippet(id = 22, category = "ops", content = "Database backup runs every night at two AM and keeps seven daily snapshots", tags = "backup,database", createdAt = 1022),
            KnowledgeSnippet(id = 23, category = "noise", content = "General note update status info item detail thing stuff misc shipping delivered order project meeting team review planning timeline budget action items follow up sync general note update status info item detail thing stuff misc repeated text for padding long noisy document", tags = "misc,notes", createdAt = 1023),
            KnowledgeSnippet(id = 24, category = "contact", content = "Support contact email is support+bridge@omnidev.example for urgent incidents", tags = "contact,support", createdAt = 1024)
        )

        data class Q(val name: String, val query: String, val expectedId: Long?)
        val queries = listOf(
            Q("exact-phrase", "dark theme at night", 16L),
            Q("rare-token-order", "AX19-7721", 5L),
            Q("rare-token-invoice", "INV-2048-Q bank transfer", 15L),
            Q("rare-token-package", "com.acme.syncadapter token refresh crash", 7L),
            Q("paraphrase-no-shared-words", "nighttime interface color preference", 16L),
            Q("arabic", "موعد اجتماع الفريق يوم الاثنين", 11L),
            Q("mixed-arabic-english", "مشروع OmniDev Workspace multilingual memory search", 21L),
            Q("english-architecture", "Jetpack Compose UI Kotlin Android architecture", 3L),
            Q("wifi-rare", "RiverStone42 OmniGuest wifi", 9L),
            Q("endpoint", "api.omnidev.local health checks endpoint", 19L),
            Q("backup-schedule", "nightly database backup snapshots two AM", 22L),
            Q("must-miss", "quantum tractor banana orbit 9917", null)
        )

        fun evaluate(weights: HybridMemorySearchEngine.Weights): Triple<Double, Double, Double> {
            var recall1 = 0
            var recall3 = 0
            var mrrSum = 0.0
            for (q in queries) {
                val matches = HybridMemorySearchEngine.rank(q.query, corpus, topK = 5, weights = weights)
                val ids = matches.map { it.snippet.id }
                val expected = q.expectedId
                if (expected == null) {
                    if (ids.isEmpty()) {
                        recall1++; recall3++; mrrSum += 1.0
                    } else {
                        // miss: returned something for must-miss
                        mrrSum += 0.0
                    }
                    continue
                }
                if (ids.firstOrNull() == expected) recall1++
                if (expected in ids.take(3)) recall3++
                val rankPos = ids.indexOf(expected)
                if (rankPos >= 0) mrrSum += 1.0 / (rankPos + 1)
            }
            val n = queries.size.toDouble()
            return Triple(recall1 / n, recall3 / n, mrrSum / n)
        }

        val (oldR1, oldR3, oldMrr) = evaluate(HybridMemorySearchEngine.Weights.LEGACY)
        val (newR1, newR3, newMrr) = evaluate(HybridMemorySearchEngine.Weights.DEFAULT)

        println("=== HybridMemorySearchEngine retrieval evaluation ===")
        println("Corpus: ${corpus.size} snippets, Queries: ${queries.size}")
        println("Metric\t\tLegacy(coverage)\tNew(BM25+rerank)")
        println("Recall@1\t${"%.4f".format(oldR1)}\t\t\t${"%.4f".format(newR1)}")
        println("Recall@3\t${"%.4f".format(oldR3)}\t\t\t${"%.4f".format(newR3)}")
        println("MRR\t\t${"%.4f".format(oldMrr)}\t\t\t${"%.4f".format(newMrr)}")
        println("Queries:")
        for (q in queries) {
            val oldIds = HybridMemorySearchEngine.rank(q.query, corpus, topK = 3, weights = HybridMemorySearchEngine.Weights.LEGACY).map { it.snippet.id }
            val newIds = HybridMemorySearchEngine.rank(q.query, corpus, topK = 3, weights = HybridMemorySearchEngine.Weights.DEFAULT).map { it.snippet.id }
            println(" - ${q.name}: expected=${q.expectedId} legacyTop3=$oldIds newTop3=$newIds")
        }
        println("=== end ===")

        val mustMiss = queries.first { it.expectedId == null }
        val oldMustMiss = HybridMemorySearchEngine.rank(mustMiss.query, corpus, topK = 5, weights = HybridMemorySearchEngine.Weights.LEGACY)
        val newMustMiss = HybridMemorySearchEngine.rank(mustMiss.query, corpus, topK = 5, weights = HybridMemorySearchEngine.Weights.DEFAULT)
        assertTrue("must-miss query must return empty for legacy", oldMustMiss.isEmpty())
        assertTrue("must-miss query must return empty for new", newMustMiss.isEmpty())

        assertTrue("new recall@1 >= old recall@1 ($newR1 >= $oldR1)", newR1 >= oldR1)
        assertTrue("new recall@3 > old recall@3 ($newR3 > $oldR3)", newR3 > oldR3)
        assertTrue("new MRR >= old MRR ($newMrr >= $oldMrr)", newMrr >= oldMrr)
    }
}
