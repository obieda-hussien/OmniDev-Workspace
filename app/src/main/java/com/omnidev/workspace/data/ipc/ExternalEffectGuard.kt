package com.omnidev.workspace.data.ipc

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.GateRefusal
import com.omnidev.workspace.data.autopilot.WakeScope
import com.omnidev.workspace.data.autopilot.capabilityFor
import com.omnidev.workspace.data.autopilot.isDestructiveCommand
import com.omnidev.workspace.data.autopilot.isDestructiveTool
import com.omnidev.workspace.data.autopilot.toolCapabilityFor
import com.omnidev.workspace.data.tools.ToolExecutionResult
import org.json.JSONObject

/**
 * One thing the owner has allowed one connected app to do, to one thing he named.
 *
 * A grant is not a permission level and not a trust score: it names the app, the kind of step and
 * the exact target, because the only authority a connected app has is what he gave it for that
 * target. Anything the grant does not name is refused.
 */
internal data class ExternalEffectGrant(
    val callerPackage: String,
    val capability: WakeScope.Capability,
    val target: String,
) {
    companion object {
        fun decode(json: JSONObject): ExternalEffectGrant? {
            val caller = json.optString("callerPackage").trim()
            val target = json.optString("target").trim()
            val capability = runCatching {
                WakeScope.Capability.valueOf(json.optString("capability"))
            }.getOrNull()
            if (caller.isEmpty() || target.isEmpty() || capability == null) return null
            return ExternalEffectGrant(caller, capability, target)
        }

        fun encode(grant: ExternalEffectGrant): JSONObject = JSONObject()
            .put("callerPackage", grant.callerPackage)
            .put("capability", grant.capability.name)
            .put("target", grant.target)
    }
}

/**
 * The owner's grants for connected apps, read from storage.
 *
 * Nothing writes this file yet: the approval surface that creates a grant is a separate change.
 * Until it exists the list is empty, and an empty list is the point - every connected-app run is
 * read-only, and a step that changes something is refused and reported instead of happening.
 */
internal class ExternalEffectGrants(private val grants: List<ExternalEffectGrant>) {

    /** The grant that covers this app, this kind of step and this target, if the owner made one. */
    fun grantFor(
        callerPackage: String,
        capability: WakeScope.Capability,
        step: String,
    ): ExternalEffectGrant? = grants.firstOrNull { grant ->
        grant.callerPackage == callerPackage &&
            grant.capability == capability &&
            matchesTarget(grant.target, step)
    }

    /**
     * A grant names a path or a name. It covers that path and what is under it, never a
     * neighbouring path that shares a word.
     */
    private fun matchesTarget(target: String, step: String): Boolean =
        WakeScope.matches(WakeScope.Target(target, WakeScope.Target.Kind.PATH), step) ||
            WakeScope.matches(WakeScope.Target(target, WakeScope.Target.Kind.PHRASE), step)

    companion object {
        val none = ExternalEffectGrants(emptyList())

        /** The owner's grants as they are stored today; see ExternalApprovals. */
        fun read(context: android.content.Context): ExternalEffectGrants = ExternalApprovals.effects(context)
    }
}

/**
 * The effect boundary for a run a connected app started.
 *
 * A connected app is not the owner. It holds a signature-level permission and it passed the
 * gateway's identity check, and neither of those says he authorised this step on this target. So
 * the run starts read-only: every step that changes something, runs something, sends something or
 * spends something is refused unless a grant he made covers this app and this target, and every
 * decision is written down where he can read it.
 */
internal class ExternalEffectGuard(
    private val callerPackage: String,
    private val callerAppName: String,
    private val grants: ExternalEffectGrants,
    private val record: (String) -> Unit,
    /** Called for every refused step, so the owner can see the question and answer it. */
    private val onRefusal: (ExternalRefusal) -> Unit = {},
) : ConfirmationGate, GateRefusal {

    private var lastReason: String? = null

    override suspend fun request(
        kind: ConfirmationKind,
        preview: String,
        diffContent: String?,
    ): Boolean {
        val capability = capabilityFor(kind) ?: return refuse(preview, "this run may not do that")
        val destructive = kind != ConfirmationKind.SHIZUKU_COMMAND || isDestructiveCommand(preview)
        return decide(capability, preview, destructive)
    }

    /** The one decision point, used by the gate and by the tools that never reach one. */
    fun decide(capability: WakeScope.Capability, step: String, destructive: Boolean): Boolean {
        if (!destructive) {
            // Reading changes nothing, and a connected app has always been able to read.
            return true
        }
        val grant = grants.grantFor(callerPackage, capability, step)
        if (grant == null) {
            lastReason = "no owner grant covers this app on this target"
            record("Refused: " + oneLine(step) + " - " + callerPackage + " has no owner grant for it")
            onRefusal(
                ExternalRefusal(
                    atMs = System.currentTimeMillis(),
                    callerPackage = callerPackage,
                    callerAppName = callerAppName,
                    capability = capability.name,
                    step = oneLine(step),
                    target = targetOf(step),
                )
            )
            return false
        }
        record("Took: " + oneLine(step) + " - granted by the owner for \"" + oneLine(grant.target) + "\"")
        return true
    }

    /** The tools that never see a gate, answered by the same rule. */
    fun checkTool(name: String, arguments: Map<String, String>): ToolExecutionResult? {
        val capability = toolCapabilityFor(name) ?: return null
        val target = arguments["path"] ?: arguments["file_path"] ?: arguments["source"]
            ?: arguments["command"] ?: arguments["script"] ?: ""
        val preview = if (target.isBlank()) name else name + " " + target
        val destructive = capability != WakeScope.Capability.SHELL || isDestructiveTool(name, target)
        if (decide(capability, preview, destructive)) return null
        return ToolExecutionResult(refusal(preview), isError = true,
            classification = "OWNER_GRANT_REQUIRED", retryable = false)
    }

    override fun refusal(preview: String): String =
        "Not permitted for this connected app: " + oneLine(preview) + " needs the owner's grant " +
            "for " + callerPackage + " on that target" +
            (lastReason?.let { " (" + it + ")" } ?: "") +
            ". Nothing was dispatched. Report it instead of doing it."

    private fun refuse(preview: String, reason: String): Boolean {
        lastReason = reason
        record("Refused: " + oneLine(preview) + " - " + reason)
        return false
    }

    /** The thing the step was aimed at, which is what a grant has to name. */
    private fun targetOf(step: String): String {
        val flat = oneLine(step)
        val rest = flat.split(' ', limit = 2).getOrNull(1)?.trim().orEmpty()
        return (rest.ifEmpty { flat }).take(MAX_TARGET_CHARS)
    }

    private fun oneLine(text: String): String {
        val flat = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString(" ").replace(Regex("\\s+"), " ")
        return if (flat.length <= MAX_PREVIEW_CHARS) flat else flat.take(MAX_PREVIEW_CHARS - 1) + "…"
    }

    private companion object {
        const val MAX_PREVIEW_CHARS = 90
        const val MAX_TARGET_CHARS = 120
    }
}
