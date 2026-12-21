package com.omnidev.workspace.domain.measurement

/**
 * One tool call as the scorecard counts it. No Android and no database, so a replay and a phone reading
 * the same numbers use the same type.
 */
data class InvocationSample(
    val tool: String,
    val isError: Boolean,
    val classification: String? = null,
    /** True when the call declared a goal and the phone waited on it. */
    val goalBearing: Boolean = false,
    val durationMs: Long = 0
) {
    /**
     * A goal-bearing call held when it finished without a failed postcondition. A call that declared no
     * goal is never counted as held, because there was nothing to hold.
     */
    val held: Boolean get() = goalBearing && !isError && classification != POSTCONDITION_FAILED

    companion object {
        const val POSTCONDITION_FAILED = "POSTCONDITION_FAILED"
    }
}

/**
 * One task run as the scorecard counts it.
 *
 * [claimsRejected] is null when the run's refused finish claims were not observable. A phone reading the
 * persisted store cannot see a claim the gate refused, because a refused claim is never finalized, so the
 * rejected-claim rate is reported only for a sample where every run observed its rejections. Everything
 * else is measured identically from a replay and from the store, which is what makes the two numbers
 * comparable.
 */
data class RunSample(
    val taskId: String,
    val status: String,
    val verified: Boolean,
    val claimsAccepted: Int = 0,
    val claimsRejected: Int? = null,
    val toolCalls: Int = 0,
    val cycles: Int = 0,
    val retries: Int = 0,
    val stagnationStops: Int = 0,
    val infrastructureStops: Int = 0,
    val costUsd: Double = 0.0,
    val wallMs: Long = 0,
    val invocations: List<InvocationSample> = emptyList()
)

/**
 * The numbers item 4 exists to produce: whether a change moved something, and by how much.
 *
 * Every rate is null rather than zero when its denominator is empty, so a number that was never measured
 * cannot be mistaken for a number that measured zero.
 */
data class Scorecard(
    val tasks: Int,
    val verifiedCompletions: Int,
    val verifiedCompletionRate: Double?,
    val acceptedClaims: Int,
    val falseAcceptanceRate: Double?,
    val rejectedClaimRate: Double?,
    val medianToolCalls: Double?,
    val medianCycles: Double?,
    val retriesPerTask: Double?,
    val goalBearingCalls: Int,
    val goalHoldRate: Double?,
    val medianGoalHoldMs: Double?,
    val refusals: Map<String, Int>,
    val stagnationStops: Int,
    val infrastructureStops: Int,
    val costPerVerifiedTask: Double?,
    val medianWallMs: Double?
) {
    companion object {
        /** The classifications a run can carry that are refusals rather than failures. */
        val REFUSAL_CODES = listOf(
            "DEVICE_LOCKED",
            "SCREEN_OFF",
            "ACTIONS_DISABLED",
            "ACCESSIBILITY_OFF",
            InvocationSample.POSTCONDITION_FAILED
        )

        fun of(runs: List<RunSample>): Scorecard {
            if (runs.isEmpty()) {
                return Scorecard(
                    tasks = 0,
                    verifiedCompletions = 0,
                    verifiedCompletionRate = null,
                    acceptedClaims = 0,
                    falseAcceptanceRate = null,
                    rejectedClaimRate = null,
                    medianToolCalls = null,
                    medianCycles = null,
                    retriesPerTask = null,
                    goalBearingCalls = 0,
                    goalHoldRate = null,
                    medianGoalHoldMs = null,
                    refusals = emptyMap(),
                    stagnationStops = 0,
                    infrastructureStops = 0,
                    costPerVerifiedTask = null,
                    medianWallMs = null
                )
            }

            val verified = runs.count { it.verified }
            val accepted = runs.sumOf { it.claimsAccepted }
            val unverifiedAccepted = runs.filter { !it.verified }.sumOf { it.claimsAccepted }
            val rejectionsObserved = runs.all { it.claimsRejected != null }
            val rejected = if (rejectionsObserved) runs.sumOf { it.claimsRejected ?: 0 } else null
            val claims = rejected?.let { it + accepted }

            val goalCalls = runs.flatMap { it.invocations }.filter { it.goalBearing }
            val held = goalCalls.filter { it.held }

            val refusals = runs.asSequence()
                .flatMap { it.invocations }
                .mapNotNull { it.classification?.takeIf { code -> code in REFUSAL_CODES } }
                .groupingBy { it }
                .eachCount()

            val cost = runs.sumOf { it.costUsd }
            val walls = runs.map { it.wallMs }.filter { it > 0 }.map { it.toDouble() }

            return Scorecard(
                tasks = runs.size,
                verifiedCompletions = verified,
                verifiedCompletionRate = verified.toDouble() / runs.size,
                acceptedClaims = accepted,
                falseAcceptanceRate = if (accepted == 0) null else unverifiedAccepted.toDouble() / accepted,
                rejectedClaimRate = if (claims == null || claims == 0) null else rejected!!.toDouble() / claims,
                medianToolCalls = median(runs.map { it.toolCalls.toDouble() }),
                medianCycles = median(runs.map { it.cycles.toDouble() }),
                retriesPerTask = runs.sumOf { it.retries }.toDouble() / runs.size,
                goalBearingCalls = goalCalls.size,
                goalHoldRate = if (goalCalls.isEmpty()) null else held.size.toDouble() / goalCalls.size,
                medianGoalHoldMs = median(held.map { it.durationMs.toDouble() }),
                refusals = refusals,
                stagnationStops = runs.sumOf { it.stagnationStops },
                infrastructureStops = runs.sumOf { it.infrastructureStops },
                costPerVerifiedTask = if (verified == 0) null else cost / verified,
                medianWallMs = median(walls)
            )
        }

        private fun median(values: List<Double>): Double? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }
}
