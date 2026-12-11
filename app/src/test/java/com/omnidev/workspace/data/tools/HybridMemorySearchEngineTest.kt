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
        val corpus = fixedRetrievalCorpus()
        data class Query(val text: String, val expectedId: Long?)
        val queries = listOf(
            Query("shipment delivery status AX19-7721", 1),
            Query("where is order BK42-6108 shipment", 2),
            Query("return order delivery status CF83-2914", 3),
            Query("warehouse shipment tracking DM56-8213", 4),
            Query("crash during background sync com.acme.syncadapter", 5),
            Query("token refresh failure com.acme.fieldclock", 6),
            Query("android sync crash com.acme.stockscan", 7),
            Query("background sync review com.acme.routepad", 8),
            Query("production health check endpoint /v2/ledger-ready", 9),
            Query("server status endpoint /v3/catalog-pulse", 10),
            Query("health check endpoint /internal/queue-watch", 11),
            Query("production server status /ops/archive-alive", 12),
            Query("حالة اتصال شبكة الضيوف CedarLoft", 13),
            Query("wifi SSID قاعة التدريب SaffronLab", 14),
            Query("مراجعة تحديث شبكة المكتب PearlAnnex", 15),
            Query("مشكلة اتصال wifi محطة الشحن HarborDesk", 16),
            Query("leave parcels with the night concierge", 17),
            Query("rotate the signing certificate after the beta", 18),
            Query("موعد اجتماع الفريق صباح الثلاثاء", 19),
            Query("شبكة الضيوف تتوقف عند منتصف الليل", 20),
            Query("warehouse shipment backup server audit", 21),
            Query("android inventory scanner office wifi pairing", 22),
            Query("origami", null),
            Query("زخرفة", null)
        )

        val legacy = queries.associateWith {
            HybridMemorySearchEngine.rank(it.text, corpus, topK = 5, weights = HybridMemorySearchEngine.Weights.LEGACY)
                .map { match -> match.snippet.id }
        }
        val bm25 = queries.associateWith {
            HybridMemorySearchEngine.rank(it.text, corpus, topK = 5, weights = HybridMemorySearchEngine.Weights.DEFAULT)
                .map { match -> match.snippet.id }
        }

        fun evaluate(results: Map<Query, List<Long>>): Triple<Double, Double, Double> {
            var recall1 = 0
            var recall3 = 0
            var mrrSum = 0.0
            for (q in queries) {
                val ids = results.getValue(q)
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

        val (oldR1, oldR3, oldMrr) = evaluate(legacy)
        val (newR1, newR3, newMrr) = evaluate(bm25)

        println("=== HybridMemorySearchEngine retrieval evaluation ===")
        println("Corpus: ${corpus.size} snippets, Queries: ${queries.size}")
        println("Metric\t\tLegacy(coverage)\tNew(BM25+rerank)")
        println("Recall@1\t${"%.4f".format(oldR1)}\t\t\t${"%.4f".format(newR1)}")
        println("Recall@3\t${"%.4f".format(oldR3)}\t\t\t${"%.4f".format(newR3)}")
        println("MRR\t\t${"%.4f".format(oldMrr)}\t\t\t${"%.4f".format(newMrr)}")
        println("Queries:")
        for (q in queries) {
            val oldIds = legacy.getValue(q).take(3)
            val newIds = bm25.getValue(q).take(3)
            println(" - ${q.text}: expected=${q.expectedId} legacyTop3=$oldIds newTop3=$newIds")
        }
        println("=== end ===")

        for (q in queries.filter { it.expectedId == null }) {
            assertTrue("Legacy must return empty for '${q.text}'", legacy.getValue(q).isEmpty())
            assertTrue("BM25 must return empty for '${q.text}'", bm25.getValue(q).isEmpty())
        }

        assertTrue("new recall@1 >= old recall@1 ($newR1 >= $oldR1)", newR1 >= oldR1)
        assertTrue("new recall@3 > old recall@3 ($newR3 > $oldR3)", newR3 > oldR3)
        assertTrue("new MRR >= old MRR ($newMrr >= $oldMrr)", newMrr >= oldMrr)
    }

    @Test
    fun arabicRetrievalBenchmark() {
        val corpus = fixedArabicCorpus()
        data class ArabicQuery(val text: String, val expectedId: Long)
        val queries = listOf(
            ArabicQuery("عيادة اسنان سلمى", 1),
            ArabicQuery("فاتورة الكهرباء 340 جنيه", 2),
            ArabicQuery("محمود نموذج الأجازة", 3),
            ArabicQuery("سيارة النقل AX19-7721", 4),
            ArabicQuery("ايه اللي نور بتحبه في القهوة", 5),
            ArabicQuery("موعد صيانة التكييف", 6),
            ArabicQuery("ايجار شقة الزمالك", 7),
            ArabicQuery("فاطمة والحساسية من المكسرات", 8),
            ArabicQuery("خالد ساكن فين", 9),
            ArabicQuery("تقرير المبيعات الشهري", 11),
            ArabicQuery("صيدلية في الهرم", 12),
            ArabicQuery("هدية عيد ميلاد هبة", 16),
            ArabicQuery("فاتورة النت", 17),
            ArabicQuery("سعر اللابتوب كام", 31),
            ArabicQuery("دكتورة منى طبيب الاطفال", 29),
            ArabicQuery("عيد ميلاد يوسف", 32),
            // Attached conjunctions and prepositions, which is how these words get typed.
            ArabicQuery("بالتكييف", 6),
            ArabicQuery("وللغسالة", 22),
            ArabicQuery("للمكتب", 33),
            ArabicQuery("كالصيدلية", 12),
            ArabicQuery("فالفاتورة", 17),
            ArabicQuery("والقرض", 39)
        )

        val legacy = queries.associateWith {
            HybridMemorySearchEngine.rank(it.text, corpus, topK = 5, weights = HybridMemorySearchEngine.Weights.LEGACY)
                .map { match -> match.snippet.id }
        }
        val withoutStems = queries.associateWith {
            HybridMemorySearchEngine.rank(
                it.text, corpus, topK = 5,
                weights = HybridMemorySearchEngine.Weights.DEFAULT.copy(useArabicStems = false)
            ).map { match -> match.snippet.id }
        }
        val bm25 = queries.associateWith {
            HybridMemorySearchEngine.rank(it.text, corpus, topK = 5, weights = HybridMemorySearchEngine.Weights.DEFAULT)
                .map { match -> match.snippet.id }
        }

        fun evaluate(results: Map<ArabicQuery, List<Long>>): Triple<Double, Double, Double> {
            var recall1 = 0
            var recall3 = 0
            var mrrSum = 0.0
            for (q in queries) {
                val ids = results.getValue(q)
                if (ids.firstOrNull() == q.expectedId) recall1++
                if (q.expectedId in ids.take(3)) recall3++
                val rankPos = ids.indexOf(q.expectedId)
                if (rankPos >= 0) mrrSum += 1.0 / (rankPos + 1)
            }
            val n = queries.size.toDouble()
            return Triple(recall1 / n, recall3 / n, mrrSum / n)
        }

        val (oldR1, oldR3, oldMrr) = evaluate(legacy)
        val (plainR1, plainR3, plainMrr) = evaluate(withoutStems)
        val (newR1, newR3, newMrr) = evaluate(bm25)

        println("=== Arabic retrieval evaluation ===")
        println("Corpus: ${corpus.size} snippets, Queries: ${queries.size}")
        println("Metric\t\tLegacy(coverage)\tBM25\t\tBM25+arStems")
        println("Recall@1\t${"%.4f".format(oldR1)}\t\t\t${"%.4f".format(plainR1)}\t${"%.4f".format(newR1)}")
        println("Recall@3\t${"%.4f".format(oldR3)}\t\t\t${"%.4f".format(plainR3)}\t${"%.4f".format(newR3)}")
        println("MRR\t\t${"%.4f".format(oldMrr)}\t\t\t${"%.4f".format(plainMrr)}\t${"%.4f".format(newMrr)}")
        for (q in queries) {
            println(" - ${q.text}: expected=${q.expectedId} legacy=${legacy.getValue(q).take(3)}" +
                " plain=${withoutStems.getValue(q).take(3)} stems=${bm25.getValue(q).take(3)}")
        }
        println("=== end arabic ===")

        assertTrue("Arabic recall@1 ($newR1) must reach 0.70", newR1 >= 0.70)
        assertTrue("Arabic recall@3 ($newR3) must reach 0.85", newR3 >= 0.85)
        assertTrue("Arabic stems must not lose recall@1 ($newR1 >= $plainR1)", newR1 >= plainR1)
    }

    @Test
    fun arabicIndicDigitsMatchAsciiDigits() {
        val target = KnowledgeSnippet(
            id = 1,
            category = "bills",
            content = "فاتورة الكهرباء ٣٤٠ جنيه ومستحقة قبل يوم ٢٧",
            tags = ""
        )
        val other = KnowledgeSnippet(
            id = 2,
            category = "general",
            content = "فاتورة النت ٢٨٠ جنيه يوم ١٥",
            tags = ""
        )

        val matches = HybridMemorySearchEngine.rank("فاتورة الكهرباء 340 جنيه", listOf(other, target), topK = 2)

        assertTrue(matches.isNotEmpty())
        assertEquals(target.id, matches.first().snippet.id)
    }

    private fun fixedArabicCorpus(): List<KnowledgeSnippet> {
        return buildList {
            fun addArabic(category: String, content: String) {
                add(KnowledgeSnippet(id = size + 1L, category = category, content = content, tags = ""))
            }

            addArabic("appointments", "عيادة اسنان سلمى يوم الخميس الساعة 11 في المعادي")
            addArabic("bills", "فاتورة الكهرباء ٣٤٠ جنيه ومستحقة قبل يوم ٢٧")
            addArabic("work", "محمود طلب نموذج الاجازة قبل نهاية الاسبوع")
            addArabic("receiving", "سيارة النقل رقم AX19-7721 وصلت مخزن الجيزة يوم الثلاثاء")
            addArabic("preferences", "نور بتحب القهوة سادة بدون سكر")
            addArabic("home", "موعد صيانة التكييف يوم ٢٨ الساعة ٤ العصر")
            addArabic("places", "شقة الزمالك الايجار ٩٥٠٠ جنيه شهريا")
            addArabic("health", "فاطمة عندها حساسية من المكسرات")
            addArabic("places", "خالد ساكن في 6 اكتوبر قريب من المحور")
            addArabic("security", "الباسورد بيتغير كل ٩٠ يوم")
            addArabic("work", "تقرير المبيعات الشهري بيتسلم يوم ٥")
            addArabic("places", "محل الصيدلية في الهرم بيفتح ٩ الصبح")
            addArabic("reminders", "تذكير رخصة العربية بتنتهي في مارس")
            addArabic("contacts", "مصطفى بيشتغل مهندس في شركة NileSoft")
            addArabic("work", "اجتماع الفريق كل يوم احد الساعة ١٠")
            addArabic("gifts", "هدية عيد ميلاد هبة كتاب عن التاريخ")
            addArabic("bills", "فاتورة النت ٢٨٠ جنيه يوم ١٥")
            addArabic("travel", "تكلفة رحلة الاسكندرية ١٢٠٠ جنيه")
            addArabic("places", "ورشة النجارة في شارع الجيش")
            addArabic("preferences", "سلمى بتحب الزهور البيضاء")
            addArabic("appointments", "محمود عنده موعد مع الدكتور شريف الثلاثاء")
            addArabic("home", "صيانة الغسالة يوم ١٩ الصبح")
            addArabic("food", "مطعم سمك في المكس بسعر معقول")
            addArabic("money", "كريم بيدفع ٤٠٠ جنيه اشتراك الجيم")
            addArabic("study", "زينة عندها امتحان يوم ٢٢")
            addArabic("study", "الكورس الجديد بيبدا يوم ٣ فبراير")
            addArabic("car", "قطع غيار عربية تويوتا من التوفيقية")
            addArabic("contacts", "رقم صباح الخير للشحن ١٩٤٤٨")
            addArabic("health", "طبيب الاطفال دكتورة منى في الدقي")
            addArabic("home", "الاسانسير محتاج صيانة في العمارة ٧")
            addArabic("money", "سعر اللابتوب ٣٢ الف جنيه")
            addArabic("gifts", "عيد ميلاد يوسف يوم ٣٠ اغسطس")
            addArabic("office", "ورق التصوير خلص من المكتب")
            addArabic("health", "موعد تحليل الدم يوم ١٤ الصبح")
            addArabic("home", "سرير الاطفال في غرفة النوم التانية")
            addArabic("work", "عقد الشغل بيخلص في ديسمبر")
            addArabic("car", "سعر البنزين 95 بقى 15 جنيه")
            addArabic("travel", "هدى سافرت اسوان الاسبوع اللي فات")
            addArabic("money", "مكالمة مع البنك بخصوص القرض يوم ١٢")
            addArabic("places", "صيدلية العزبي في المهندسين")

            addArabic("general", "تذكير عام كل المواعيد بتتسجل في التقويم وبتتراجع كل اسبوع عشان مفيش حاجة تتنسى")
            addArabic("general", "ملاحظة عن الفواتير الفواتير القديمة بتتحفظ في ملف منفصل والمراجعة بتحصل في نهاية الشهر")
            addArabic("general", "اجتماع الفريق الاسبوعي بيناقش التقدم والمشاكل والحلول المقترحة للمرحلة الجاية")
            addArabic("general", "قائمة مشتريات لبن وعيش وجبنة وبيض وزيت ورز وسكر وشاي")
            addArabic("general", "ملاحظة عن تنظيم اليوم الصبح للشغل وبعد الضهر للمهام الشخصية وبالليل للراحة")
            addArabic("general", "تذكير بمراجعة الميزانية الشهرية وتقليل المصاريف غير الضرورية")
            addArabic("general", "ملاحظات عن القراءة كتابين في الشهر هدف واقعي")
            addArabic("general", "مهام البيت غسيل ومكوى وتنظيف المطبخ وترتيب الدولاب")
            addArabic("general", "ملاحظة عن التمارين المشي نصف ساعة يوميا افضل من تمرين عنيف مرة في الاسبوع")
            addArabic("general", "تنظيم الملفات كل مشروع في فولدر باسمه والتعديلات بتتسجل في ملف نصي")
            addArabic("general", "تذكير بمتابعة الكورسات الاونلاين وانهاء الدروس المتاخرة")
            addArabic("general", "ملاحظات اجتماع مع الفريق التقني عن الاداء والاستقرار وخطة الاصدار القادم")
            addArabic("general", "خطة السفر تحديد الميزانية وحجز التذاكر والفندق قبل الموعد بشهر")
            addArabic("general", "ملاحظة عن الصحة شرب مية كفاية والنوم سبع ساعات")
            addArabic("general", "تذكير بمراجعة الاهداف الشهرية وتحديث قائمة المهام")
            addArabic("general", "ملاحظة عن الشبكة الراوتر محتاج اعادة تشغيل كل فترة لو النت بطيء")
            addArabic("general", "مهام العمل مراجعة الكود والرد على الايميلات وتحديث التقارير")
            addArabic("general", "ملاحظة عن الطبخ تحضير الوجبات لاسبوع كامل يوفر وقت وفلوس")
            addArabic("general", "تذكير بمراجعة الاشتراكات الشهرية والغاء غير المستخدم")
            addArabic("general", "ملاحظة عن المواعيد تاكيد الموعد قبلها بيوم بيقلل الغياب")
        }
    }

    @Test
    fun stemsNeverCrowdOutLaterWords() {
        val query = (1..40).joinToString(" ") { "scheduled" } + " zebra"
        val tokens = HybridMemorySearchEngine.tokens(query, arabicStems = true, englishStems = true)
        assertTrue("the last word must survive the token budget", "zebra" in tokens)
        assertTrue("the words must stay inside the budget (${tokens.size})", tokens.size <= 64)
    }

    @Test
    fun englishMorphologyBenchmark() {
        val corpus = fixedMorphologyCorpus()
        data class MorphQuery(val text: String, val expectedId: Long)
        val queries = listOf(
            MorphQuery("retries budget", 1),
            MorphQuery("policies retention", 2),
            MorphQuery("deliveries concierge", 3),
            MorphQuery("scheduling nightly", 4),
            MorphQuery("rotating certificate", 5),
            MorphQuery("archived retention", 6)
        )

        val legacy = queries.associateWith {
            HybridMemorySearchEngine.rank(
                it.text, corpus, topK = 5,
                weights = HybridMemorySearchEngine.Weights.LEGACY.copy(useEnglishStems = false)
            ).map { match -> match.snippet.id }
        }
        val plain = queries.associateWith {
            HybridMemorySearchEngine.rank(
                it.text, corpus, topK = 5,
                weights = HybridMemorySearchEngine.Weights.DEFAULT.copy(useEnglishStems = false)
            ).map { match -> match.snippet.id }
        }
        val stems = queries.associateWith {
            HybridMemorySearchEngine.rank(it.text, corpus, topK = 5)
                .map { match -> match.snippet.id }
        }

        fun recallAt1(results: Map<MorphQuery, List<Long>>): Double =
            queries.count { results.getValue(it).firstOrNull() == it.expectedId }.toDouble() / queries.size

        fun recallAt3(results: Map<MorphQuery, List<Long>>): Double =
            queries.count { it.expectedId in results.getValue(it).take(3) }.toDouble() / queries.size

        fun mrr(results: Map<MorphQuery, List<Long>>): Double {
            var sum = 0.0
            for (q in queries) {
                val position = results.getValue(q).indexOf(q.expectedId)
                if (position >= 0) sum += 1.0 / (position + 1)
            }
            return sum / queries.size
        }

        println("=== English morphology evaluation ===")
        println("Corpus: ${corpus.size} snippets, Queries: ${queries.size}")
        println("Metric\t\tLegacy\t\tBM25(no stems)\tBM25+enStems")
        println("Recall@1\t${"%.4f".format(recallAt1(legacy))}\t\t${"%.4f".format(recallAt1(plain))}\t\t${"%.4f".format(recallAt1(stems))}")
        println("Recall@3\t${"%.4f".format(recallAt3(legacy))}\t\t${"%.4f".format(recallAt3(plain))}\t\t${"%.4f".format(recallAt3(stems))}")
        println("MRR\t\t${"%.4f".format(mrr(legacy))}\t\t${"%.4f".format(mrr(plain))}\t\t${"%.4f".format(mrr(stems))}")
        for (q in queries) {
            println(" - ${q.text}: expected=${q.expectedId} legacy=${legacy.getValue(q).take(3)} " +
                "plain=${plain.getValue(q).take(3)} stems=${stems.getValue(q).take(3)}")
        }
        println("=== end english morphology ===")

        assertTrue(
            "stems recall@1 >= plain recall@1 (${recallAt1(stems)} >= ${recallAt1(plain)})",
            recallAt1(stems) >= recallAt1(plain)
        )
        assertTrue(
            "stems recall@1 beats plain recall@1 (${recallAt1(stems)} > ${recallAt1(plain)})",
            recallAt1(stems) > recallAt1(plain)
        )
        assertTrue(
            "stems MRR >= plain MRR (${mrr(stems)} >= ${mrr(plain)})",
            mrr(stems) >= mrr(plain)
        )
    }

    private fun fixedMorphologyCorpus(): List<KnowledgeSnippet> {
        val random = kotlin.random.Random(20261211)
        return buildList {
            fun addSnippet(content: String) {
                val id = size + 1L
                val timestamp = 1_792_512_000_000L + random.nextInt(30) * 86_400_000L
                add(KnowledgeSnippet(
                    id = id,
                    category = "general",
                    content = content,
                    createdAt = timestamp,
                    validFrom = timestamp,
                    recordedAt = timestamp
                ))
            }

            addSnippet("Set the retry limit to three per upload.")
            addSnippet("The chat log policy keeps ninety days.")
            addSnippet("Late delivery goes to the night desk.")
            addSnippet("Schedule the backup at two.")
            addSnippet("Rotate the signing key every March.")
            addSnippet("Archive the old exports each quarter.")
            addSnippet("The monthly budget covers the Cairo office rent.")
            addSnippet("Sara keeps the travel budget on a shared sheet.")
            addSnippet("The hardware budget was approved in June.")
            addSnippet("Retention of the audit trail follows the legal review.")
            addSnippet("Data retention was raised at the quarterly review.")
            addSnippet("Retention for voice notes is still undecided.")
            addSnippet("The night concierge signs for the courier boxes.")
            addSnippet("Ask the concierge for the spare gate key.")
            addSnippet("The concierge desk closes at eleven.")
            addSnippet("The nightly audit reads from the standby server.")
            addSnippet("A nightly sweep removes empty drafts.")
            addSnippet("The nightly report lands in the shared folder.")
            addSnippet("The certificate renewal is handled by finance.")
            addSnippet("Nobody could find the old certificate file.")
            addSnippet("The certificate expiry warning fires a month early.")
            addSnippet("Each snapshot is kept for seven days.")
            addSnippet("The snapshot restore took forty minutes.")
            addSnippet("A snapshot of the ledger is copied to Giza.")
            addSnippet("Nadia prefers voice notes over long replies.")
            addSnippet("The kitchen order arrives before noon.")
            addSnippet("Parking at the Giza office fills by eight.")
            addSnippet("The printer on the third floor jams often.")
            addSnippet("Youssef handles the supplier contracts.")
            addSnippet("The gym membership renews in April.")
        }
    }

    private fun fixedRetrievalCorpus(): List<KnowledgeSnippet> {
        val random = kotlin.random.Random(20261001)
        return buildList {
            fun addSnippet(category: String, content: String) {
                val id = size + 1L
                val timestamp = 1_790_812_800_000L + random.nextInt(30) * 86_400_000L
                add(KnowledgeSnippet(
                    id = id,
                    category = category,
                    content = content,
                    createdAt = timestamp,
                    validFrom = timestamp,
                    recordedAt = timestamp
                ))
            }

            addSnippet("receiving", "AX19-7721 reached the Cairo depot on Tuesday.")
            addSnippet("receiving", "BK42-6108 is waiting at the Alexandria pickup counter.")
            addSnippet("receiving", "CF83-2914 return accepted at the Giza depot.")
            addSnippet("receiving", "DM56-8213 tracking shows a customs hold.")
            addSnippet("mobile", "com.acme.syncadapter crashes when the device wakes from sleep.")
            addSnippet("mobile", "Expired credentials cause refresh failures in com.acme.fieldclock.")
            addSnippet("mobile", "com.acme.stockscan sync crashes on devices with low storage.")
            addSnippet("mobile", "Background retries are disabled in com.acme.routepad.")
            addSnippet("operations", "Ledger readiness probe is /v2/ledger-ready.")
            addSnippet("operations", "Catalog responds at /v3/catalog-pulse.")
            addSnippet("operations", "Queue depth probe moved to /internal/queue-watch.")
            addSnippet("operations", "Archive liveness route is /ops/archive-alive.")
            addSnippet("connectivity", "شبكة CedarLoft متاحة للزوار في الطابق الثاني.")
            addSnippet("connectivity", "قاعة التدريب تستخدم SaffronLab.")
            addSnippet("connectivity", "انتقلت شبكة المكتب إلى PearlAnnex يوم الخميس.")
            addSnippet("connectivity", "محطة الشحن تستخدم HarborDesk.")
            addSnippet("receiving", "For late deliveries, leave parcels with the night concierge.")
            addSnippet("mobile", "Rotate the signing certificate after the beta closes.")
            addSnippet("operations", "موعد اجتماع الفريق صباح الثلاثاء لمراجعة التنبيهات.")
            addSnippet("connectivity", "شبكة الضيوف تتوقف عند منتصف الليل وتعود عند السادسة.")
            addSnippet("operations", "The warehouse shipment reconciliation audit reads from the backup server.")
            addSnippet("mobile", "Pair the Android inventory scanner using office wifi before enrolling it.")

            val locations = listOf("Cairo", "Giza", "Alexandria", "Mansoura", "Aswan", "Suez")
            val rooms = listOf("الاستقبال", "المكتب", "المخزن", "قاعة التدريب", "الطابق الثاني")
            val shifts = listOf("morning", "afternoon", "evening")
            repeat(36) { index ->
                val site = locations.random(random)
                val room = rooms.random(random)
                val shift = shifts.random(random)
                val batch = 3100 + index
                addSnippet("receiving", "$site $shift shift checked shipment delivery status for batch $batch at the warehouse.")
                addSnippet("mobile", "$site $shift shift reproduced an Android background sync crash during token refresh on build $batch.")
                addSnippet("operations", "$site $shift shift recorded production server health check status for deployment $batch.")
                addSnippet("connectivity", "مراجعة حالة اتصال شبكة الضيوف في $room بعد تحديث جهاز التوزيع رقم $batch.")
            }

            repeat(5) {
                val site = locations.random(random)
                val room = rooms.random(random)
                addSnippet("receiving", "$site warehouse handover. Shipment delivery status is pending for the afternoon route. " +
                    "The order tracking sheet lists each shipment and delivery status. Review shipment tracking with the warehouse " +
                    "before the next pickup. The return order delivery status stays pending until the dock confirms receipt.")
                addSnippet("mobile", "$site Android triage notes. A background sync crash was reported during token refresh. " +
                    "The background sync review covers reports of a token refresh failure and an Android sync crash. " +
                    "Compare crash reports with the previous token refresh review before assigning the background sync issue.")
                addSnippet("operations", "$site production server handover. Review health check endpoint status before deploying. " +
                    "The production server status board records how each health check endpoint responded. Use the production " +
                    "health check endpoint status during handover and record any server timeout on the same board.")
                addSnippet("connectivity", "سجل متابعة شبكة المكتب في $room. تمت مراجعة حالة اتصال شبكة الضيوف بعد تحديث جهاز التوزيع. " +
                    "سجل الفريق مشكلة اتصال wifi قرب محطة الشحن وراجع حالة اتصال شبكة الضيوف مرة أخرى. " +
                    "تتضمن مراجعة تحديث شبكة المكتب فحص wifi SSID في قاعة التدريب وقياس الإشارة.")
            }
        }.shuffled(random)
    }
}
