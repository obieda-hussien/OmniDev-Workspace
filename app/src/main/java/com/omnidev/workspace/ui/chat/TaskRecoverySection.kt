package com.omnidev.workspace.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import com.omnidev.workspace.R
import com.omnidev.workspace.domain.engine.ConversationLanguage
import com.omnidev.workspace.domain.taskstate.*

@Composable
internal fun TaskRecoverySection(
    tasks: List<TaskRecoverySummary>,
    loading: Boolean,
    error: String?,
    actionsEnabled: Boolean,
    onResume: (String, String?) -> Unit,
    additionalInstruction: String = "",
    onReconcile: (String, String, InvocationStatus, String) -> Unit,
    onDismiss: (String) -> Unit,
    onCancel: (String) -> Unit = {}
) {
    if (tasks.isEmpty() && !loading && error.isNullOrBlank()) return
    // The card speaks the language of the request it is showing, not the device's: the person may hold
    // an Arabic conversation on an English phone.
    val language = ConversationLanguage.of(tasks.firstOrNull()?.originalRequest)
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (tasks.isNotEmpty()) {
            Text(conversationString(language, R.string.recovery_title), style = MaterialTheme.typography.titleMedium)
            tasks.forEach { task ->
                TaskRecoveryCard(task, actionsEnabled, onResume, additionalInstruction, onReconcile, onDismiss, onCancel, language)
            }
        }
        if (loading) Text(conversationString(language, R.string.recovery_loading), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!error.isNullOrBlank()) {
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp)) {
                Text(error, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The status a person reads, not the enum name: a ceiling stop says it stopped, not "INTERRUPTED". */
@StringRes
private fun taskStatusLabel(status: TaskStatus): Int = when (status) {
    TaskStatus.CREATED -> R.string.recovery_status_created
    TaskStatus.RUNNING -> R.string.recovery_status_running
    TaskStatus.INTERRUPTED -> R.string.recovery_status_interrupted
    TaskStatus.AWAITING_APPROVAL -> R.string.recovery_status_awaiting_approval
    TaskStatus.BLOCKED -> R.string.recovery_status_blocked
    TaskStatus.INCOMPLETE -> R.string.recovery_status_incomplete
    TaskStatus.COMPLETED -> R.string.recovery_status_completed
    TaskStatus.FAILED -> R.string.recovery_status_failed
    TaskStatus.CANCELLED -> R.string.recovery_status_cancelled
}

@StringRes
private fun invocationStatusLabel(status: InvocationStatus): Int = when (status) {
    InvocationStatus.PENDING -> R.string.recovery_invocation_pending
    InvocationStatus.RUNNING -> R.string.recovery_invocation_running
    InvocationStatus.SUCCEEDED -> R.string.recovery_invocation_succeeded
    InvocationStatus.FAILED -> R.string.recovery_invocation_failed
    InvocationStatus.CANCELLED -> R.string.recovery_invocation_cancelled
    InvocationStatus.INTERRUPTED -> R.string.recovery_invocation_interrupted
    InvocationStatus.UNKNOWN -> R.string.recovery_invocation_unknown
}

@Composable
private fun TaskRecoveryCard(
    task: TaskRecoverySummary,
    actionsEnabled: Boolean,
    onResume: (String, String?) -> Unit,
    additionalInstruction: String,
    onReconcile: (String, String, InvocationStatus, String) -> Unit,
    onDismiss: (String) -> Unit,
    onCancel: (String) -> Unit,
    language: ConversationLanguage
) {
    var expanded by rememberSaveable(task.taskId) { mutableStateOf(false) }
    var confirmCancel by rememberSaveable(task.taskId) { mutableStateOf(false) }
    val lastActivity = remember(task.latestActivityAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault())
            .format(Date(task.latestActivityAt))
    }
    var selectedInvocation by remember(task.taskId) { mutableStateOf<RecoveryInvocationSummary?>(null) }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(conversationString(language, taskStatusLabel(task.status)), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                TextButton(onClick = { onDismiss(task.taskId) }, enabled = actionsEnabled) {
                    Text(conversationString(language, R.string.recovery_dismiss), maxLines = 1, softWrap = false)
                }
            }
            Text(task.originalRequest, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (task.objective != task.originalRequest) {
                Text(conversationString(language, R.string.recovery_objective, task.objective), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(conversationString(language, R.string.recovery_steps, task.completedSteps.toString(), task.totalSteps.toString(),
                task.planRevision.toString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(conversationString(language, R.string.recovery_counts, task.counts.cycles.toString(), task.counts.succeeded.toString(),
                task.counts.failed.toString(), task.counts.unresolved.toString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(conversationString(language, R.string.recovery_last_activity, isolateRun(lastActivity)), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (task.decision == RecoveryDecision.REQUIRES_RECONCILIATION) {
                Text(conversationString(language, R.string.recovery_reconcile_required),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            } else task.reasons.firstOrNull()?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // A label that wraps mid-word ("Can / cel / task") is unreadable, so every action keeps its
            // own line and the ending action gets a row to itself instead of sharing the width.
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { expanded = !expanded }, enabled = actionsEnabled) {
                        Text(conversationString(language, if (expanded) R.string.recovery_review_hide else R.string.recovery_review_show),
                            maxLines = 1, softWrap = false)
                    }
                    if (task.canResume) {
                        Button(onClick = { onResume(task.taskId, null) }, enabled = actionsEnabled) {
                            Text(conversationString(language, R.string.recovery_resume), maxLines = 1, softWrap = false)
                        }
                        if (additionalInstruction.isNotBlank()) {
                            OutlinedButton(onClick = { onResume(task.taskId, additionalInstruction.trim()) }, enabled = actionsEnabled) {
                                Text(conversationString(language, R.string.recovery_resume_draft), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    else if (task.decision == RecoveryDecision.REQUIRES_RECONCILIATION) {
                        Text(conversationString(language, R.string.recovery_resume_unavailable), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                    }
                }
                // A task that cannot continue must still be endable from here, or it stays on the screen for ever.
                if (task.canCancel) {
                    TextButton(onClick = { confirmCancel = true }, enabled = actionsEnabled,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(conversationString(language, R.string.recovery_cancel), maxLines = 1, softWrap = false)
                    }
                }
            }
            task.plan?.activeKey?.let {
                Text(conversationString(language, R.string.recovery_active_step, ltrRun(it)), style = MaterialTheme.typography.labelLarge)
            }
            if (expanded) {
                task.plan?.let { TaskPlanDetails(it) }
                Text(conversationString(language, R.string.recovery_completed_steps), style = MaterialTheme.typography.titleSmall)
                if (task.completedStepDescriptions.isEmpty()) {
                    Text(conversationString(language, R.string.recovery_no_completed), style = MaterialTheme.typography.bodySmall)
                }
                task.completedStepDescriptions.forEach { description ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("✓", style = MaterialTheme.typography.bodySmall)
                        Text(description, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(conversationString(language, R.string.recovery_remaining_steps), style = MaterialTheme.typography.titleSmall)
                if (task.openSteps.isEmpty()) {
                    Text(conversationString(language, R.string.recovery_no_open), style = MaterialTheme.typography.bodySmall)
                }
                task.openSteps.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                if (task.unresolvedInvocations.isNotEmpty()) {
                    Text(conversationString(language, R.string.recovery_unresolved_ops), style = MaterialTheme.typography.titleSmall)
                    task.unresolvedInvocations.forEach { invocation ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(conversationString(language, R.string.recovery_tool_status, ltrRun(invocation.toolName),
                                conversationString(language, invocationStatusLabel(invocation.status))),
                                style = MaterialTheme.typography.bodyMedium)
                            Text(conversationString(language, R.string.recovery_invocation, ltrRun(invocation.invocationId)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (invocation.target.isNotBlank()) {
                                Text(conversationString(language, R.string.recovery_target, ltrRun(invocation.target)), style = MaterialTheme.typography.bodySmall)
                            }
                            if (invocation.resultSummary.isNotBlank()) Text(invocation.resultSummary, style = MaterialTheme.typography.bodySmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(invocation.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (invocation.requiresReconciliation) {
                                TextButton(onClick = { selectedInvocation = invocation }, enabled = actionsEnabled) {
                                    Text(conversationString(language, R.string.recovery_reconcile_op))
                                }
                            }
                        }
                    }
                }
                Text(conversationString(language, R.string.recovery_latest_cycle,
                    task.latestCycle?.toString() ?: conversationString(language, R.string.recovery_none)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(conversationString(language, R.string.recovery_cancel_title)) },
            text = { Text(conversationString(language, R.string.recovery_cancel_body)) },
            confirmButton = {
                Button(onClick = { confirmCancel = false; onCancel(task.taskId) }) {
                    Text(conversationString(language, R.string.recovery_cancel_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) { Text(conversationString(language, R.string.recovery_cancel_keep)) }
            }
        )
    }
    selectedInvocation?.let { invocation ->
        ReconcileInvocationDialog(task.taskId, invocation, language,
            onDismiss = { selectedInvocation = null },
            onConfirm = { outcome, verification ->
                onReconcile(task.taskId, invocation.invocationId, outcome, verification)
                selectedInvocation = null
            })
    }
}

@Composable
private fun ReconcileInvocationDialog(
    taskId: String,
    invocation: RecoveryInvocationSummary,
    language: ConversationLanguage,
    onDismiss: () -> Unit,
    onConfirm: (InvocationStatus, String) -> Unit
) {
    var outcome by remember(invocation.invocationId) { mutableStateOf<InvocationStatus?>(null) }
    var verification by rememberSaveable(invocation.invocationId) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(conversationString(language, R.string.recovery_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(conversationString(language, R.string.recovery_dialog_task, ltrRun(taskId)), style = MaterialTheme.typography.bodySmall)
                Text(conversationString(language, R.string.recovery_dialog_op, ltrRun(invocation.invocationId)), style = MaterialTheme.typography.bodySmall)
                Text(conversationString(language, R.string.recovery_tool_status, ltrRun(invocation.toolName),
                    conversationString(language, invocationStatusLabel(invocation.status))), style = MaterialTheme.typography.bodyMedium)
                Text(conversationString(language, R.string.recovery_dialog_choose),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(
                    InvocationStatus.SUCCEEDED to R.string.recovery_invocation_succeeded,
                    InvocationStatus.FAILED to R.string.recovery_invocation_failed,
                    InvocationStatus.CANCELLED to R.string.recovery_invocation_cancelled
                ).forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = outcome == value, onClick = { outcome = value })
                        Text(conversationString(language, label), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                OutlinedTextField(value = verification, onValueChange = { verification = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    label = { Text(conversationString(language, R.string.recovery_dialog_statement)) },
                    placeholder = { Text(conversationString(language, R.string.recovery_dialog_placeholder)) },
                    supportingText = { Text(conversationString(language, R.string.recovery_dialog_support)) })
            }
        },
        confirmButton = {
            Button(onClick = { outcome?.let { onConfirm(it, verification.trim()) } },
                enabled = outcome != null && verification.isNotBlank()) {
                Text(conversationString(language, R.string.recovery_dialog_record))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(conversationString(language, R.string.recovery_dialog_cancel)) } }
    )
}
