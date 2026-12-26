package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.EvidenceKinds
import com.omnidev.workspace.domain.engine.completion.EvidenceRef
import com.omnidev.workspace.domain.engine.completion.FinishVerifier

/** Cheap request-time caps. These bound spend; they never grant tool or mode permissions. */
internal object AgentDecisionPolicy {
    fun outputCap(
        signals: IntentClassifier.TaskSignals,
        modelMaximum: Int,
        remaining: Int?
    ): Int {
        val taskCap = when {
            signals.structuralComplexity >= 0.65f || signals.breadth >= 0.62f -> 8_192
            signals.mutationIntent >= 0.16f || signals.verificationIntent >= 0.18f -> 4_096
            else -> 2_048
        }
        return minOf(modelMaximum, taskCap, remaining ?: taskCap).coerceAtLeast(1)
    }

    fun useModelCompaction(used: Int, total: Int?, remaining: Int?): Boolean {
        if (remaining != null && remaining < 2_500) return false
        return total == null || used < (total * 0.70f).toInt()
    }

    /**
     * Whether a finished answer needs the critic.
     *
     * The critic is one more model call on every answer today, and on a simple task that is a third of
     * the run. It earns that call where the draft could disagree with what the tools actually did, and
     * only there: a clean answer about a clean run does not need a second opinion.
     *
     * The trigger is read off the ledger, not off the draft. A failed or empty call and a successful
     * mutation are facts about the run in whatever language the ledger is written, so a claim written in
     * Arabic is judged by the same evidence as one written in English - there is no word list to keep in
     * step with the languages he actually answers in. The only check that has to read the draft is the
     * one for a run that made no tool call at all, where any claim that something happened is unsupported.
     */
    fun needsJudgement(
        draft: String,
        ledger: String,
        ledgerNeedsChecking: Boolean,
        unverified: Boolean
    ): Boolean {
        if (draft.isBlank()) return false
        if (unverified) return true
        // A clarifying question asserts nothing, so there is nothing for the critic to check.
        if (ledgerNeedsChecking && !isOnlyAQuestion(draft)) return true
        if (ledger.isBlank()) return claimsSomethingHappened(draft)
        return namesSomethingTheLedgerNeverShowed(draft, ledger)
    }

    /**
     * What the tools actually did, as facts a draft can be wrong about: a call that failed and was never
     * recovered, a call that came back EMPTY and was never repeated successfully, or a mutation that
     * succeeded. The draft is not read here, which is the point - this is the same answer for an Arabic
     * answer and an English one.
     */
    fun ledgerNeedsChecking(evidence: List<EvidenceRef>): Boolean {
        if (FinishVerifier.openErrors(evidence).isNotEmpty()) return true
        val emptyNeverResolved = evidence.any { entry ->
            entry.outcome == RunEvidenceLedger.Outcome.EMPTY && evidence.none { later ->
                later.seq > entry.seq && later.tool == entry.tool &&
                    later.outcome == RunEvidenceLedger.Outcome.OK
            }
        }
        if (emptyNeverResolved) return true
        return evidence.any {
            it.kind == EvidenceKinds.Kind.MUTATION && it.outcome == RunEvidenceLedger.Outcome.OK
        }
    }

    /**
     * An answer that asks and does not report. Every sentence in it has to end in a question mark: one
     * statement anywhere means the draft asserts something the ledger could contradict, and ending on a
     * question does not undo that. "I fixed it. Want me to push?" and its Arabic equivalent are both
     * statements with a question bolted on, and both go to the critic.
     */
    private fun isOnlyAQuestion(draft: String): Boolean {
        val trimmed = draft.trim()
        if (trimmed.isEmpty()) return false
        val ends = SENTENCE_END.findAll(trimmed).toList()
        if (ends.isEmpty()) return false
        if (ends.any { it.value.last() != '?' && it.value.last() != '\u061F' }) return false
        return trimmed.substring(ends.last().range.last + 1).isBlank()
    }

    /** No tool ran, so a claim that something happened or succeeded has nothing behind it. */
    private fun claimsSomethingHappened(draft: String): Boolean =
        CLAIM.containsMatchIn(draft) || STANDALONE_DONE.containsMatchIn(draft)

    /** A path or a named file in the draft that appears nowhere in what the tools actually returned. */
    private fun namesSomethingTheLedgerNeverShowed(draft: String, ledger: String): Boolean =
        REFERENCES.findAll(draft).map { it.value }.any { reference -> !ledger.contains(reference) }

    /**
     * His single-word completion. It is a whole line of its own, so it is matched as one rather than as a
     * substring: inside a sentence the same letters are part of other words.
     */
    private val STANDALONE_DONE = Regex("""(?m)^\s*تم\s*[.!]?\s*$""")

    /** Sentence terminators in the two languages he writes; a question mark is the only exempt ending. */
    private val SENTENCE_END = Regex("""[.!?\u061F]+""")

    private val REFERENCES = Regex(
        """(?<![\w/.-])(?:[\w.-]+/)+[\w.-]+""" +
            """|\b[\w-]+\.(?:kt|kts|java|xml|json|gradle|md|py|ts|js|txt|yaml|yml|toml|apk|aar|properties)\b"""
    )

    /**
     * Claim words in the two languages he writes, used only where no tool ran. The Arabic verbs are whole
     * words and the "done + noun" forms are compounds, so ordinary Arabic prose does not trigger the gate.
     *
     * Arabic attaches its conjunctions without a space, so a boundary in front of a claim has to accept
     * the two proclitics, waw and fa, written as the letters U+0648 and U+0641. Treating those as ordinary
     * letters makes every claim that follows an "and" invisible, and chaining claims with an "and" is how
     * he writes: the same verb prefixed by either letter is the same claim.
     */
    private val CLAIM = Regex(
        """(?i)(?<![^\s\p{P}\u0648\u0641])(?:fixed|changed|updated|created|deleted|wrote|written|edited|ran|executed|""" +
            """installed|deployed|pushed|committed|opened|sent|saved|built|moved|renamed|added|removed|""" +
            """pass(?:es|ed)?|succeed(?:s|ed)?|successful(?:ly)?|works?|working|done|complete(?:d)?|found|""" +
            """all\s+good|no\s+errors|""" +
            """نجح|نجحت|خلصت|عملت|عدلت|غيرت|صلحت|نفذت|أنشأت|انشأت|حفظت|بعت|رفعت|مسحت|حذفت|شغلت|""" +
            """تم(?:ت)?\s+(?:ال)?(?:حفظ|إنشاء|انشاء|تعديل|حذف|تحديث|تشغيل|إصلاح|اصلاح|تنفيذ|إنهاء|انهاء|""" +
            """رفع|إرسال|ارسال))(?![\p{L}])"""
    )
}
