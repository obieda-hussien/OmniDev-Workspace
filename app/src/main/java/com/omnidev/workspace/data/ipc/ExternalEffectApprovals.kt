package com.omnidev.workspace.data.ipc

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONArray
import org.json.JSONObject

/** A step a connected app asked for and did not get, kept so the owner can allow it in one tap. */
internal data class ExternalRefusal(
    val atMs: Long,
    val callerPackage: String,
    val callerAppName: String,
    val capability: String,
    val step: String,
    val target: String,
)

/**
 * The owner's decisions about connected apps, in one place: the grants he has made and the steps he
 * has not allowed yet.
 *
 * A refusal is not only a line in a log. It is the question he is being asked - this app wanted to
 * do this to that - and it is stored with the app, the kind of step and the target so he can answer
 * it from the panel without reading code.
 */
internal class ExternalApprovalStore(
    private val readSnapshot: () -> String?,
    private val writeSnapshot: (String) -> Unit,
) {
    fun grants(): List<ExternalEffectGrant> = decodeGrants(readSnapshot())

    fun refusals(): List<ExternalRefusal> = decodeRefusals(readSnapshot())

    fun addGrant(grant: ExternalEffectGrant): List<ExternalEffectGrant> {
        val next = (grants().filterNot { it == grant } + grant).takeLast(MAX_GRANTS)
        write(next, refusals())
        return next
    }

    fun removeGrant(grant: ExternalEffectGrant): List<ExternalEffectGrant> {
        val next = grants().filterNot { it == grant }
        write(next, refusals())
        return next
    }

    fun addRefusal(refusal: ExternalRefusal): List<ExternalRefusal> {
        val current = refusals()
        // The same app asking for the same thing is one question, not a growing list.
        val next = (listOf(refusal) + current.filterNot {
            it.callerPackage == refusal.callerPackage &&
                it.capability == refusal.capability &&
                it.target == refusal.target
        }).take(MAX_REFUSALS)
        write(grants(), next)
        return next
    }

    fun clearRefusals() {
        write(grants(), emptyList())
    }

    private fun write(grants: List<ExternalEffectGrant>, refusals: List<ExternalRefusal>) {
        val grantArray = JSONArray()
        grants.forEach { grantArray.put(ExternalEffectGrant.encode(it)) }
        val refusalArray = JSONArray()
        refusals.forEach { refusal ->
            refusalArray.put(
                JSONObject()
                    .put("at", refusal.atMs)
                    .put("package", refusal.callerPackage)
                    .put("app", refusal.callerAppName)
                    .put("capability", refusal.capability)
                    .put("step", refusal.step)
                    .put("target", refusal.target)
            )
        }
        writeSnapshot(
            JSONObject().put("grants", grantArray).put("refusals", refusalArray).toString()
        )
    }

    private fun decodeGrants(raw: String?): List<ExternalEffectGrant> {
        val root = parse(raw) ?: return emptyList()
        val array = root.optJSONArray("grants") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let(ExternalEffectGrant::decode)
        }
    }

    private fun decodeRefusals(raw: String?): List<ExternalRefusal> {
        val root = parse(raw) ?: return emptyList()
        val array = root.optJSONArray("refusals") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val caller = item.optString("package").trim()
            val capability = item.optString("capability").trim()
            val target = item.optString("target").trim()
            if (caller.isEmpty() || capability.isEmpty()) return@mapNotNull null
            ExternalRefusal(
                atMs = item.optLong("at"),
                callerPackage = caller,
                callerAppName = item.optString("app").trim(),
                capability = capability,
                step = item.optString("step").take(MAX_STEP_CHARS),
                target = target,
            )
        }
    }

    private fun parse(raw: String?): JSONObject? {
        if (raw.isNullOrBlank()) return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    companion object {
        const val MAX_REFUSALS = 10
        const val MAX_GRANTS = 50
        private const val MAX_STEP_CHARS = 160
    }
}

/** The connected-app approvals on this device, and the only place they are written. */
internal object ExternalApprovals {
    private const val FILE_NAME = "omni-external-effect-approvals-v1.json"
    private var instance: ExternalApprovalStore? = null

    fun grants(context: Context): List<ExternalEffectGrant> =
        runCatching { store(context).grants() }.getOrDefault(emptyList())

    fun grant(context: Context, grant: ExternalEffectGrant): List<ExternalEffectGrant> =
        runCatching { store(context).addGrant(grant) }.getOrDefault(grants(context))

    fun revoke(context: Context, grant: ExternalEffectGrant): List<ExternalEffectGrant> =
        runCatching { store(context).removeGrant(grant) }.getOrDefault(grants(context))

    fun refusals(context: Context): List<ExternalRefusal> =
        runCatching { store(context).refusals() }.getOrDefault(emptyList())

    fun recordRefusal(context: Context, refusal: ExternalRefusal) {
        runCatching { store(context).addRefusal(refusal) }
    }

    fun clearRefusals(context: Context) {
        runCatching { store(context).clearRefusals() }
    }

    /** The grants as the guard reads them. */
    fun effects(context: Context): ExternalEffectGrants = ExternalEffectGrants(grants(context))

    @Synchronized
    private fun store(context: Context): ExternalApprovalStore {
        check(!context.isDeviceProtectedStorage) { "Connected-app approvals need credential-protected storage" }
        return instance ?: run {
            val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE_NAME))
            ExternalApprovalStore(
                readSnapshot = {
                    try {
                        file.readFully().toString(Charsets.UTF_8)
                    } catch (_: FileNotFoundException) {
                        null
                    }
                },
                writeSnapshot = { record ->
                    val bytes = record.toByteArray(Charsets.UTF_8)
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        stream.fd.sync()
                        file.finishWrite(stream)
                    } catch (failure: Exception) {
                        file.failWrite(stream)
                        throw failure
                    }
                },
            ).also { instance = it }
        }
    }
}
