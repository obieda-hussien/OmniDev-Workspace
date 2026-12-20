package com.omnidev.workspace.data.accessibility

import android.view.accessibility.AccessibilityNodeInfo
import com.omnidev.workspace.data.tools.UiNode
import com.omnidev.workspace.data.tools.UiSnapshot

/**
 * Turns the accessibility tree into the plain snapshot a postcondition is evaluated against.
 *
 * Deliberately dumb: it copies state and nothing else. All judgement lives in [ActionPostcondition]
 * and its evaluator, which are pure and covered by unit tests without a device.
 */
internal fun AccessibilityNodeInfo.toUiNode(nodeId: String?): UiNode = UiNode(
    nodeId = nodeId,
    text = text?.toString().orEmpty(),
    description = contentDescription?.toString().orEmpty(),
    checked = isChecked,
    focused = isFocused,
    enabled = isEnabled,
    visible = isVisibleToUser,
    clickable = isClickable,
    editable = isEditable
)

/** Snapshot of the tree the parser just produced, keeping its node ids so a goal can name the same node. */
internal fun SemanticTreeParser.ParseResult.toSnapshot(packageName: String?): UiSnapshot = UiSnapshot(
    packageName = packageName,
    nodes = nodeMap.map { (id, node) -> node.toUiNode(id) }
)
