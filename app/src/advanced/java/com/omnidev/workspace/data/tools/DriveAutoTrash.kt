package com.omnidev.workspace.data.tools

import android.content.Context
import com.omnidev.workspace.core.policy.ScopedAutoApproval
import com.omnidev.workspace.data.auth.DriveAccess
import com.omnidev.workspace.data.auth.DriveGrant
import com.omnidev.workspace.data.auth.DriveReadPolicy
import com.omnidev.workspace.ui.chat.ConsoleRedactor
import okhttp3.HttpUrl
import org.json.JSONObject
import java.security.MessageDigest

/** Shared source of truth for native review and authenticated tool admission. */
internal object DriveAutoTrash {
    const val FIELDS = "id,name,mimeType,trashed,version,ownedByMe,shared,driveId,capabilities(canTrash,canUntrash)"
    val operation = ScopedAutoApproval.Operation.DRIVE_TRASH_PRIVATE_FILE
    internal data class Preview(val target: ScopedAutoApproval.Target, val name: String)

    suspend fun prepare(context: Context, account: String, fileId: String): Preview {
        require(DriveReadPolicy.validEmail(account) && DriveReadPolicy.acceptId(fileId))
        val access = DriveAccess(context, DriveGrant.TRASH)
        val grant = access.mutationGrantVersion(account)
        val endpoint = HttpUrl.Builder().scheme("https").host("www.googleapis.com")
            .addPathSegments("drive/v3/files").addPathSegment(fileId).addQueryParameter("fields", FIELDS).build()
        return access.withMutationAccess(account, grant) { session ->
            val json = session.get(endpoint, 16_384).objectValue()
            val target = boundTarget(account, fileId, grant, json)
                ?: error("Only a private, owned file in My Drive can have a rule.")
            val name = json.optString("name")
            check(DriveMutationPolicy.title(name) && ConsoleRedactor.text(name) == name)
            Preview(target, name)
        }
    }

    fun boundTarget(account: String, id: String, grant: String, json: JSONObject): ScopedAutoApproval.Target? {
        val type = json.optString("mimeType")
        val version = json.optString("version")
        if (json.optString("id") != id || json.opt("ownedByMe") != true || json.opt("shared") != false ||
            json.opt("trashed") != false || json.optString("driveId").isNotEmpty() ||
            json.optJSONObject("capabilities")?.opt("canTrash") != true ||
            type.isEmpty() || type == "application/vnd.google-apps.folder" ||
            type == "application/vnd.google-apps.shortcut" || !version.matches(Regex("[0-9]{1,30}"))
            || !grant.matches(Regex("[a-f0-9-]{36}"))) return null

        // Fold the locally verified OAuth grant and provider version into the exact PATCH payload binding.
        val payload = "my-drive-trash-v1\n$id\n$version\n$grant\n{\"trashed\":true}"
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return try {
            ScopedAutoApproval.Target(operation, account, id, fingerprint)
        } catch (_: IllegalArgumentException) { null }
    }
}
