package com.omnidev.workspace.domain.engine

/**
 * The words a run ends with, in the language of the conversation it belongs to.
 *
 * These sentences are what a person reads to decide whether to trust the next run, so they follow the
 * conversation rather than the device locale - the same rule [RuntimeCopy] follows for notices. The
 * vocabulary lives here in one table instead of one string per call site: a half-English ending tells
 * him less than the Arabic he asked for, and one table is what makes it reviewable once.
 *
 * The Arabic is Egyptian, the register he writes in, not a literal translation of the English.
 */
internal object EndingVocabulary {
    /** The run-status label the conversation shows for a run that has stopped. */
    fun label(kind: Kind, language: ConversationLanguage): String = when (language) {
        ConversationLanguage.ENGLISH -> when (kind) {
            Kind.COMPLETED -> "Completed"
            Kind.FAILED -> "Failed"
            Kind.INTERRUPTED -> "Stopped by guard/timeout"
            Kind.STOPPED_BY_USER -> "Stopped by user"
            Kind.CEILING_REACHED -> "Stopped at the call ceiling"
        }
        ConversationLanguage.ARABIC -> when (kind) {
            Kind.COMPLETED -> "خلصت"
            Kind.FAILED -> "فشلت"
            Kind.INTERRUPTED -> "وقفت بسبب حد أمان أو مهلة"
            Kind.STOPPED_BY_USER -> "وقفتها بنفسك"
            Kind.CEILING_REACHED -> "وقفت عند حد الطلبات"
        }
    }

    enum class Kind { COMPLETED, FAILED, INTERRUPTED, STOPPED_BY_USER, CEILING_REACHED }

    /** What a run stopped at the ceiling says, naming the refused request and the reason it had. */
    fun ceilingReport(used: Int, phase: String?, reason: String?, language: ConversationLanguage): String {
        val forWhat = phase?.trim()?.takeIf { it.isNotEmpty() }
        val known = reason?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        return when (language) {
            ConversationLanguage.ENGLISH -> buildString {
                append("Stopped at the call ceiling: this run used all $used provider requests it was allowed.")
                if (forWhat != null) append(" The request it could not make was the one for $forWhat.")
                if (known != null) append(" The last thing it knew: $known.")
                append(" What is above is what it finished; nothing after this point was attempted.")
            }
            ConversationLanguage.ARABIC -> buildString {
                append("وقفت عند حد الطلبات: الرن ده استخدم كل الـ $used طلبات المسموح بيها.")
                if (forWhat != null) append(" الطلب اللي ما قدرش يبعته كان بتاع ${phaseWord(forWhat)}.")
                if (known != null) append(" آخر حاجة كان عارفها: $known.")
                append(" اللي فوق هو اللي خلصه، ومفيش حاجة بعد كده اتجربت.")
            }
        }
    }

    /** The phase words a run asks in, so the Arabic sentence does not carry an English word. */
    fun phaseWord(phase: String, language: ConversationLanguage): String =
        if (language == ConversationLanguage.ENGLISH) phase else when (phase.trim().lowercase()) {
            "planning" -> "التخطيط"
            "the turn" -> "الدور"
            "context compaction" -> "ضغط السياق"
            "the critic" -> "المراجعة"
            "the team" -> "الفريق"
            else -> phase
        }

    /** What a run says when planning produced no plan it could use. */
    fun planningReport(reason: String, detail: String?, language: ConversationLanguage): String {
        val known = detail?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        val cause = when (language) {
            ConversationLanguage.ENGLISH -> {
                val why = when (reason) {
                    "PLAN_GENERATION_INVALID" ->
                        "the model answered the planning request twice with something that is not a usable plan"
                    "PLANNING_PROVIDER_UNAVAILABLE" -> "the request that builds the plan failed"
                    "PLANNING_CONTEXT_LIMIT" -> "the planning request does not fit this model's context window"
                    "PLANNING_TOKEN_BUDGET" -> "there was not enough token budget left to plan"
                    "PLAN_COMMIT_REJECTED" -> "the plan could not be saved"
                    "UNRESOLVED_SIDE_EFFECT" ->
                        "an earlier action's outcome is still unknown, so the plan cannot be rebuilt"
                    else -> "planning ended with $reason"
                }
                if (known != null) "$why ($known)" else why
            }
            ConversationLanguage.ARABIC -> {
                val why = when (reason) {
                    "PLAN_GENERATION_INVALID" -> "الموديل رد على طلب التخطيط مرتين بحاجة مش خطة تتنفذ"
                    "PLANNING_PROVIDER_UNAVAILABLE" -> "الطلب اللي بيبني الخطة فشل"
                    "PLANNING_CONTEXT_LIMIT" -> "طلب التخطيط أكبر من نافذة السياق بتاعة الموديل ده"
                    "PLANNING_TOKEN_BUDGET" -> "مفيش رصيد توكنز كفاية إنه يخطط"
                    "PLAN_COMMIT_REJECTED" -> "الخطة ما اتحفظتش"
                    "UNRESOLVED_SIDE_EFFECT" -> "نتيجة خطوة سابقة لسه مش معروفة، فالخطة ما تتبنيش"
                    else -> "التخطيط وقف بـ $reason"
                }
                if (known != null) "$why ($known)" else why
            }
        }
        return when (language) {
            ConversationLanguage.ENGLISH ->
                "Stopped before this run could plan: $cause. Nothing after this point was attempted."
            ConversationLanguage.ARABIC ->
                "وقفت قبل ما الرن ده يعرف يخطط: $cause. ومفيش حاجة بعد كده اتجربت."
        }
    }
}
