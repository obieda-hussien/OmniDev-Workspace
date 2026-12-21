package com.omnidev.workspace.data.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a mutating UI action promises to achieve, declared before it runs.
 *
 * The runtime checks it against a fresh screen. A postcondition is never "something changed": a
 * ripple, a spinner or a cursor blink is not the goal, and an action that only proved movement has
 * proved nothing. The vocabulary is the one `semantic_ui verify` already uses, so the model learns no
 * second language for the same states.
 */
sealed interface ActionPostcondition {

    data class Appears(val text: String) : ActionPostcondition
    data class Disappears(val text: String) : ActionPostcondition
    data class NodeState(val nodeId: String, val state: String) : ActionPostcondition

    /** What the goal is, in words that read correctly inside a failure sentence. */
    val expected: String
        get() = when (this) {
            is Appears -> "'$text' on screen"
            is Disappears -> "'$text' gone"
            is NodeState -> "[${nodeId.uppercase()}] $state"
        }

    /** Stable short form for the evidence ledger, so a failure and its resolution name the same goal. */
    val label: String
        get() = when (this) {
            is Appears -> "appears:$text"
            is Disappears -> "disappears:$text"
            is NodeState -> "state:${nodeId.uppercase()}=$state"
        }

    companion object {
        /** The states `semantic_ui verify` accepts for a node. */
        val STATES = setOf(
            "checked", "unchecked", "focused", "enabled", "disabled", "visible", "clickable", "editable"
        )

        val SHAPES =
            "Accepted shapes: {\"appears\":\"text that must now be on screen\"}, " +
                "{\"disappears\":\"text that must now be gone\"}, or " +
                "{\"node_state\":{\"node_id\":\"N3\",\"state\":\"checked\"}} with one of ${STATES.joinToString("/")}."

        /**
         * Reads a declared goal from the call's argument. Never guesses: a malformed or missing goal is
         * refused before anything runs, because an action whose success is undefined cannot be verified.
         */
        fun parse(raw: String?): ParseOutcome {
            if (raw.isNullOrBlank()) return ParseOutcome.Invalid("A postcondition is required for this action. $SHAPES")
            val element = try {
                Json.parseToJsonElement(raw)
            } catch (_: Exception) {
                null
            }
            val obj = element as? JsonObject
                ?: return ParseOutcome.Invalid("The postcondition must be a JSON object. $SHAPES")
            val present = listOf("appears", "disappears", "node_state").filter { it in obj }
            if (present.size != 1) {
                return ParseOutcome.Invalid(
                    "The postcondition must name exactly one goal; it named ${if (present.isEmpty()) "none" else present.joinToString()}. $SHAPES"
                )
            }
            return when (present.single()) {
                "appears" -> ParseOutcome.Parsed(Appears(primitive(obj, "appears") ?: return blank("appears")))
                "disappears" -> ParseOutcome.Parsed(Disappears(primitive(obj, "disappears") ?: return blank("disappears")))
                else -> {
                    val nested = obj["node_state"] as? JsonObject
                        ?: return ParseOutcome.Invalid("node_state must be an object with node_id and state. $SHAPES")
                    val nodeId = primitive(nested, "node_id") ?: return blank("node_state.node_id")
                    val state = primitive(nested, "state")?.lowercase() ?: return blank("node_state.state")
                    if (state !in STATES) {
                        return ParseOutcome.Invalid("Unknown state '$state'. $SHAPES")
                    }
                    ParseOutcome.Parsed(NodeState(nodeId, state))
                }
            }
        }

        private fun primitive(obj: JsonObject, key: String): String? =
            (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.take(120)

        private fun blank(key: String) = ParseOutcome.Invalid("$key must be a non-blank string. $SHAPES")
    }
}

sealed interface ParseOutcome {
    data class Parsed(val postcondition: ActionPostcondition) : ParseOutcome
    data class Invalid(val reason: String) : ParseOutcome
}

/** One node of the screen as the postcondition evaluator sees it. No Android types, so it is testable. */
data class UiNode(
    val nodeId: String?,
    val text: String,
    val description: String,
    val checked: Boolean = false,
    val focused: Boolean = false,
    val enabled: Boolean = true,
    val visible: Boolean = true,
    val clickable: Boolean = false,
    val editable: Boolean = false
) {
    fun mentions(needle: String): Boolean =
        text.contains(needle, ignoreCase = true) || description.contains(needle, ignoreCase = true)

    /** What this node currently is, in the same vocabulary as the goal. */
    fun describeState(): String {
        val flags = buildList {
            add(if (checked) "checked" else "unchecked")
            if (focused) add("focused")
            add(if (enabled) "enabled" else "disabled")
            if (!visible) add("not visible")
            if (editable) add("editable")
        }
        val label = text.ifBlank { description }.take(40)
        return if (label.isBlank()) flags.joinToString("/") else "'$label' is ${flags.joinToString("/")}"
    }
}

/** The screen a postcondition is evaluated against: the parsed node list plus where it was. */
data class UiSnapshot(
    val packageName: String?,
    val nodes: List<UiNode>
) {
    /** Short account of what the screen actually showed, for the failure sentence. */
    fun describe(): String {
        if (nodes.isEmpty()) return "no readable screen was available"
        val visible = nodes.asSequence()
            .map { it.text.ifBlank { it.description } }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)
            .joinToString(" | ")
        val where = packageName?.takeIf { it.isNotBlank() } ?: "the current screen"
        return if (visible.isBlank()) "the screen showed no readable text ($where)"
        else "$where showed: ${visible.take(160)}"
    }
}

/**
 * The verdict as data, so a caller other than the model (the device bridge, a report) reads the
 * comparison instead of parsing the sentence written for the model.
 */
@kotlinx.serialization.Serializable
data class PostconditionReport(
    val held: Boolean,
    val expected: String,
    val observed: String,
    val elapsedMs: Long,
    val label: String
)

sealed interface PostconditionVerdict {
    data class Held(val evidence: String) : PostconditionVerdict
    data class Failed(val expected: String, val observed: String) : PostconditionVerdict
}

/** True when the node currently has the named state. Unknown names fall back to a text match, as `verify` does. */
fun nodeStateHolds(node: UiNode, state: String): Boolean = when (state.lowercase()) {
    "checked" -> node.checked
    "unchecked" -> !node.checked
    "focused" -> node.focused
    "enabled" -> node.enabled
    "disabled" -> !node.enabled
    "visible" -> node.visible
    "clickable" -> node.clickable
    "editable" -> node.editable
    else -> node.mentions(state)
}

/** The goal, checked against what the screen actually shows. Pure: no device, no model opinion. */
fun ActionPostcondition.evaluate(snapshot: UiSnapshot): PostconditionVerdict = when (this) {
    is ActionPostcondition.Appears ->
        if (snapshot.nodes.any { it.mentions(text) }) PostconditionVerdict.Held("'$text' appeared")
        else PostconditionVerdict.Failed(expected, snapshot.describe())

    is ActionPostcondition.Disappears ->
        if (snapshot.nodes.none { it.mentions(text) }) PostconditionVerdict.Held("'$text' is gone")
        else PostconditionVerdict.Failed(expected, snapshot.describe())

    is ActionPostcondition.NodeState -> {
        val node = snapshot.nodes.firstOrNull { it.nodeId?.equals(nodeId, ignoreCase = true) == true }
        when {
            node == null -> PostconditionVerdict.Failed(expected, "the node is no longer on the screen")
            nodeStateHolds(node, state) -> PostconditionVerdict.Held("[${nodeId.uppercase()}] is $state")
            else -> PostconditionVerdict.Failed(expected, node.describeState())
        }
    }
}
