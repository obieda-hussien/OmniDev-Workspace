package com.omnidev.workspace.data.autopilot

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService

internal data class ReplyActionMeta(
    val creatorMatches: Boolean,
    val sameProfile: Boolean,
    val standardAction: Boolean,
    val freeFormFields: Int,
)

internal object AutopilotReplySender {
    sealed interface Outcome {
        data object NotAllowed : Outcome
        data object NoLiveNotification : Outcome
        data object NoReplyAction : Outcome
        data object Sent : Outcome
    }

    fun chooseReplyAction(actions: List<ReplyActionMeta>): Int? {
        val qualifying = actions.indices.filter { index ->
            val action = actions[index]
            action.creatorMatches && action.sameProfile && action.standardAction && action.freeFormFields == 1
        }
        return qualifying.singleOrNull()
    }

    suspend fun send(
        service: NotificationListenerService,
        event: NotificationWakeEvent,
        decision: ReplyGate.Decision,
        text: String,
    ): Outcome {
        if (decision != ReplyGate.Decision.Allowed || text.isBlank()) return Outcome.NotAllowed
        // A listener that is no longer connected has no live notifications to read.
        val active = try {
            service.activeNotifications
        } catch (_: Exception) {
            return Outcome.NoLiveNotification
        }
        val sbn = active.firstOrNull { notification ->
            val shortcutId = notification.notification.shortcutId ?: return@firstOrNull false
            notification.packageName == event.packageName &&
                conversationKey(notification.packageName, shortcutId) == event.conversationDigest
        } ?: return Outcome.NoLiveNotification
        val replyActions = sbn.notification.actions.orEmpty()
            .filter { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY }
        val metas = replyActions.map { action ->
            val intent = action.actionIntent
            val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (action.isAuthenticationRequired || intent?.isImmutable == true)
            ReplyActionMeta(
                creatorMatches = intent?.creatorPackage == sbn.packageName,
                sameProfile = intent?.creatorUserHandle == sbn.user,
                standardAction = !action.isContextual && !restricted,
                freeFormFields = action.remoteInputs.orEmpty().count {
                    it.allowFreeFormInput && it.resultKey.isNotBlank()
                },
            )
        }
        val actionIndex = chooseReplyAction(metas) ?: return Outcome.NoReplyAction
        val action = replyActions[actionIndex]
        val remoteInputs = action.remoteInputs ?: return Outcome.NoReplyAction
        val freeForm = remoteInputs.filter { it.allowFreeFormInput && it.resultKey.isNotBlank() }
        val resultKey = freeForm.singleOrNull()?.resultKey ?: return Outcome.NoReplyAction
        val intent = android.content.Intent()
        val bundle = Bundle()
        bundle.putCharSequence(resultKey, text)
        RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
        return try {
            action.actionIntent.send(service, 0, intent)
            Outcome.Sent
        } catch (_: PendingIntent.CanceledException) {
            Outcome.NoLiveNotification
        } catch (_: SecurityException) {
            Outcome.NoLiveNotification
        }
    }
}
