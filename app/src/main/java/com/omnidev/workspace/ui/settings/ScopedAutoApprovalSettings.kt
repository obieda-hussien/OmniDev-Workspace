package com.omnidev.workspace.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.core.policy.AndroidScopedAutoApprovalSession
import com.omnidev.workspace.core.policy.ScopedAutoApproval

@Composable
internal fun ScopedAutoApprovalSettings(
    rules: ScopedAutoApproval = AndroidScopedAutoApprovalSession.rules,
    showRename: Boolean = true,
    onChanged: () -> Unit = {}
) {
    val rename = ScopedAutoApproval.Operation.DRIVE_RENAME_PRIVATE_FILE
    val trash = ScopedAutoApproval.Operation.DRIVE_TRASH_PRIVATE_FILE
    var renamesOn by remember(rules) { mutableStateOf(rules.isEnabled(rename)) }
    var trashOn by remember(rules) { mutableStateOf(rules.isEnabled(trash)) }
    var active by remember(rules) { mutableStateOf(rules.viewForNativeUi()) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Scoped automatic approvals")
        Text("These switches never approve an action. Add each rule from its local review, for a specific account and file. Rules expire within 15 minutes or on app process restart.")
        if (showRename) ScopedApprovalSwitch("Private Drive file rename", renamesOn) {
            rules.setFromNativeUi(rename, it)
            renamesOn = rules.isEnabled(rename)
            active = rules.viewForNativeUi()
        }
        ScopedApprovalSwitch("Move private Drive files to trash", trashOn) {
            rules.setFromNativeUi(trash, it)
            trashOn = rules.isEnabled(trash)
            active = rules.viewForNativeUi()
            onChanged()
        }
        Text("Trash is recoverable. Permanent deletion and sharing always require manual review.")
        if (active.isEmpty()) Text("No active rules.")
        for (rule in active.filter { showRename || it.operation == trash }) {
            val label = if (rule.operation == trash) "Move to trash" else "Rename"
            Text("$label: ${rule.account}, Drive file ${rule.resource}; ${rule.remaining} use(s) at last refresh.")
            TextButton(onClick = {
                rules.revokeFromNativeUi(rule.id)
                active = rules.viewForNativeUi()
            }) { Text("Revoke $label for file ${rule.resource}") }
        }
        TextButton(onClick = {
            renamesOn = rules.isEnabled(rename)
            trashOn = rules.isEnabled(trash)
            active = rules.viewForNativeUi()
        }) { Text("Refresh active rules") }
    }
}

@Composable
private fun ScopedApprovalSwitch(label: String, enabled: Boolean, setEnabled: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = setEnabled,
            modifier = Modifier.semantics { contentDescription = label })
    }
}
