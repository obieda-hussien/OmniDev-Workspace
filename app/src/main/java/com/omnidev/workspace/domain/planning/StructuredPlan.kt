package com.omnidev.workspace.domain.planning

import com.omnidev.workspace.domain.engine.SensitiveObservationRedactor
import com.omnidev.workspace.domain.taskstate.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class ProofKind { READ_RESULT, READ_BACK, INDEPENDENT_CHECK }

/** A checkable output predicate, not a model's declaration that an action worked. */
@Serializable
data class StepPolicy(
    val domains: List<String> = emptyList(),
    val proof: ProofKind = ProofKind.READ_RESULT,
    val checkTool: String = "",
    val contains: String = "",
    val approvalKind: String? = null
)

@Serializable
data class PlannedStep(
    val key: String,
    val description: String,
    val dependsOnKeys: List<String> = emptyList(),
    val expectedOutput: String,
    val completionCondition: String,
    val policy: StepPolicy = StepPolicy()
) {
    fun newStep() = NewStep(key, description, dependsOnKeys, expectedOutput, completionCondition)
}

@Serializable
data class StructuredPlan(
    val objective: String,
    val summary: String,
    val constraints: List<String> = emptyList(),
    val steps: List<PlannedStep>
)

/** Only metadata absent from P1's existing step rows. No second copy of the execution plan. */
@Serializable
data class PlanMetadata(
    val version: Int = 1,
    val objective: String,
    val summary: String,
    val constraints: List<String>,
    val policies: Map<String, StepPolicy>,
    /** Runtime-owned identity of the user objective, never supplied by a model. */
    val sourceObjectiveDigest: String
)

object PlanCodec {
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = false; isLenient = false }
    const val MAX_JSON = 40_000
    fun metadata(raw: String): PlanMetadata? = if (raw.isBlank() || raw.length > MAX_JSON) null else
        runCatching { json.decodeFromString<PlanMetadata>(raw) }.getOrNull()?.takeIf { it.version == 1 }
    fun metadata(plan: StructuredPlan, source: String) = json.encodeToString(PlanMetadata(
        objective = plan.objective, summary = plan.summary, constraints = plan.constraints,
        policies = plan.steps.associate { it.key to it.policy }, sourceObjectiveDigest = TaskRunRecorder.sha(source)
    ))
    /**
     * Whether [text] is a JSON value at all, regardless of whether it is a plan.
     *
     * The difference matters for what the run says: a model that returns an object which is not the plan
     * answered, it just did not answer this one, and calling that "no object was returned" hides the
     * schema problem behind a parser problem.
     */
    fun parses(text: String): Boolean =
        text.isNotBlank() && text.length <= MAX_JSON && runCatching { json.parseToJsonElement(text) }.isSuccess

    /**
     * Whether the answer contains a JSON value anywhere, not only as the whole answer: prose in front of an
     * object still means the model returned an object, which is a shape problem rather than no answer.
     */
    fun parsesAny(answer: String): Boolean {
        val text = com.omnidev.workspace.domain.engine.WholeResponseEnvelope.normalize(answer)
        if (parses(text)) return true
        val embedded = objectIn(text) ?: return false
        return parses(embedded)
    }

    fun restore(metadata: PlanMetadata, steps: List<StepRecord>) = StructuredPlan(
        metadata.objective, metadata.summary, metadata.constraints,
        steps.map { PlannedStep(it.key, it.description, it.dependsOnKeys, it.expectedOutput, it.completionCondition,
            metadata.policies[it.key] ?: StepPolicy()) }
    )

    /**
     * A model's plan is decoded with unknown fields ignored: a model that adds a field is being helpful,
     * not wrong, and the plan's content is still checked by [PlanValidator] afterwards. The strict [json]
     * stays strict for this runtime's own metadata, which is written and read by us and should not drift.
     */
    private val modelJson = Json(from = json) { ignoreUnknownKeys = true }

    /**
     * The plan in a model's answer, or null when the answer does not contain one.
     *
     * A chat model wraps JSON in a fence, or writes a sentence and then the object. Both are the same
     * plan in a different envelope, so the object is found and decoded. Prose that contains no object is
     * not a plan and returns null - nothing is invented from it, and the run still ends with the reason
     * planning gave.
     */
    fun decode(answer: String): StructuredPlan? {
        val text = com.omnidev.workspace.domain.engine.WholeResponseEnvelope.normalize(answer)
        parse(text)?.let { return it }
        val embedded = objectIn(text) ?: return null
        return parse(embedded)
    }

    private fun parse(text: String): StructuredPlan? =
        if (text.isBlank() || text.length > MAX_JSON) null
        else runCatching { modelJson.decodeFromString<StructuredPlan>(text) }.getOrNull()

    /** The first balanced JSON object in [text], braces inside strings ignored, bounded by [MAX_JSON]. */
    private fun objectIn(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                inString && c == '\\' -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth == 0) return (i + 1 - start).takeIf { it <= MAX_JSON }?.let { text.substring(start, i + 1) }
                }
            }
        }
        return null
    }
}

/** Plan context and diagnostics never contain raw observations, credentials or command payloads. */
object PlanningPrivacy {
    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val number = Regex("(?<![A-Za-z0-9])(?:\\+[1-9][0-9]{9,14}|0[0-9]{10})(?![A-Za-z0-9])")
    private val opaqueSecret = Regex("(?:gh[pousr]_[A-Za-z0-9]+|sk-[A-Za-z0-9_-]{12,}|-----BEGIN [A-Z ]*PRIVATE KEY)")
    private val payload = Regex("(?im)(?:\\$\\(|&&|```|^\\s*(?:curl|wget|bash|powershell|rm|python[0-9]?)\\s+|https?://[^/\\s]+@)")
    fun safe(text: String) = SensitiveObservationRedactor.redact(text).replace(email, "[private address]")
        .replace(number, "[private number]").replace(opaqueSecret, "[private credential]")
    fun allowed(text: String) = safe(text) == text && !payload.containsMatchIn(text) &&
        !text.contains("<think", true) && !text.contains("<analysis", true)
}

object PlanningTrigger {
    /** One atomic edit with read-back need not pay for another model call. */
    fun complex(objective: String, acceptance: List<String> = emptyList()): Boolean = acceptance.size >= 3 ||
        com.omnidev.workspace.domain.engine.DeviceWorkflow.orderedParts(objective).isNotEmpty() ||
        objective.lineSequence().count { it.trimStart().let { line ->
            line.startsWith("- ") || line.startsWith("* ") || Regex("^[0-9]+[.)] ").containsMatchIn(line)
        } } >= 3 || (objective.length >= 280 &&
            com.omnidev.workspace.domain.engine.IntentClassifier.analyze(objective).complexity >= .45f)

    fun constraints(objective: String, acceptance: List<String>): List<String> {
        val explicit = objective.lineSequence().map(String::trim).filter {
            Regex("(?i)\\b(must|never|without|preserve|keep|only|do not|don't)\\b|بدون|ممنوع|لا تحذف").containsMatchIn(it)
        }.map(PlanningPrivacy::safe).toList()
        return (acceptance.map(PlanningPrivacy::safe) + explicit + com.omnidev.workspace.domain.engine.DeviceWorkflow.orderedParts(objective).map(PlanningPrivacy::safe)).distinct()
    }
}
