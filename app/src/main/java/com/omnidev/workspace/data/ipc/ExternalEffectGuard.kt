package com.omnidev.workspace.data.ipc

import com.omnidev.workspace.core.policy.ConfirmationGate
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.GateRefusal
import com.omnidev.workspace.data.tools.DeleteFileEffect
import com.omnidev.workspace.data.tools.RestrictedEffects
import com.omnidev.workspace.data.tools.ToolExecutionResult
import org.json.JSONObject

/** Connected-app grants bind the caller to a specific operation and its typed target. */
internal data class ExternalEffectGrant(val callerPackage: String, val effect: DeleteFileEffect) {
    companion object {
        fun decode(json: JSONObject): ExternalEffectGrant? {
            // Old preview grants lack this discriminator; never upgrade them to typed grants.
            if (json.optString("operation") != "delete_file") return null
            val caller = json.optString("callerPackage").takeIf(String::isNotBlank) ?: return null
            val effect = DeleteFileEffect.named(json.optString("path")) ?: return null
            return ExternalEffectGrant(caller, effect)
        }

        fun encode(grant: ExternalEffectGrant): JSONObject = JSONObject()
            .put("operation", "delete_file")
            .put("callerPackage", grant.callerPackage)
            .put("path", grant.effect.path)
    }
}

internal class ExternalEffectGuard(
    private val callerPackage: String,
    private val callerAppName: String,
    private val liveGrants: () -> List<ExternalEffectGrant>,
    private val record: (String) -> Unit,
    private val onRefusal: (ExternalRefusal) -> Unit = {},
) : ConfirmationGate, GateRefusal {
    override suspend fun request(kind: ConfirmationKind, preview: String, diffContent: String?): Boolean {
        denied(kind.name, null)
        return false
    }

    fun checkTool(name: String, arguments: Map<String, String>): ToolExecutionResult? =
        if (RestrictedEffects.isReviewedRead(name) || RestrictedEffects.mayResolveDelete(name, arguments)) null
        else denied(name, null)

    /** Never check a snapshot taken when the run began. */
    fun authorizeDelete(effect: DeleteFileEffect): ToolExecutionResult? {
        if (ExternalEffectGrant(callerPackage, effect) !in liveGrants()) return denied("delete_file", effect)
        record("Authorized delete_file for $callerPackage on ${effect.path}: exact owner grant")
        return null
    }

    override fun refusal(preview: String): String =
        "Not permitted for this connected app. Nothing was dispatched."

    private fun denied(operation: String, effect: DeleteFileEffect?): ToolExecutionResult {
        val shownOperation = operation.take(80).map { if (it.isISOControl()) ' ' else it }.joinToString("")
        record("Refused $shownOperation for $callerPackage: " +
            if (effect == null) "no reviewed read or supported exact effect" else "no current exact owner grant")
        onRefusal(ExternalRefusal(System.currentTimeMillis(), callerPackage, callerAppName, shownOperation, effect))
        val message = if (effect == null) {
            "Not permitted for $callerPackage: $shownOperation is not a reviewed read or supported exact effect."
        } else {
            "Not permitted for $callerPackage: $shownOperation needs the owner's grant for ${effect.path}."
        }
        return ToolExecutionResult("$message Nothing was dispatched. Report it instead of doing it.", true,
            classification = "OWNER_GRANT_REQUIRED", retryable = false)
    }
}
