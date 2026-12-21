package com.omnidev.workspace.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.measurement.ScorecardReader
import com.omnidev.workspace.data.repository.roomTaskStateStore
import com.omnidev.workspace.domain.measurement.Scorecard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The measurement panel: the numbers from stored runs, read only.
 *
 * Every line carries its sample size, because a rate without its denominator is an opinion.
 */
@Composable
internal fun ScorecardEntry() {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Measurement") }
    if (open) ScorecardDialog { open = false }
}

@Composable
private fun ScorecardDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var card by remember { mutableStateOf<Scorecard?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(context, revision) {
        loading = true
        unavailable = false
        card = null
        try {
            card = withContext(Dispatchers.IO) {
                val database = OmniDevDatabase.getInstance(context.applicationContext)
                ScorecardReader(
                    store = roomTaskStateStore(database),
                    costOfSession = { session -> database.chatMessageDao().costForSession(session) }
                ).read()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable = true
        } finally {
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Measurement") },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Scores of finished runs, read from this phone. Nothing here starts a run or changes one.")
                val current = card
                when {
                    loading -> Text("Loading…")
                    unavailable || current == null -> Text("Run scores aren’t available.")
                    current.tasks == 0 -> Text("No finished run is recorded yet.")
                    else -> ScorecardLines(current)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { revision++ }, enabled = !loading) { Text("Refresh") } },
    )
}

@Composable
private fun ScorecardLines(card: Scorecard) {
    Text("Runs: ${card.tasks}")
    Text(
        "Verified completion: ${card.verifiedCompletions} of ${card.tasks}" +
            percentSuffix(card.verifiedCompletionRate)
    )
    Text(
        when (val rate = card.falseAcceptanceRate) {
            null -> "Accepted claims: none yet"
            else -> "False acceptance: ${percent(rate)} of ${card.acceptedClaims} accepted claims"
        }
    )
    Text(
        when (val rate = card.rejectedClaimRate) {
            null -> "Refused claims: not visible in stored runs"
            else -> "Refused claims: ${percent(rate)}"
        }
    )
    Text(
        "Work per run: median ${number(card.medianToolCalls)} calls, " +
            "${number(card.medianCycles)} cycles, ${number(card.retriesPerTask)} retries"
    )
    Text(
        when {
            card.goalBearingCalls == 0 -> "Goals: no goal-bearing call yet"
            else -> "Goals held: ${percent(card.goalHoldRate ?: 0.0)} of ${card.goalBearingCalls}" +
                medianHold(card.medianGoalHoldMs)
        }
    )
    val refusals = card.refusals.entries.sortedByDescending { it.value }
    Text(
        if (refusals.isEmpty()) "Refusals: none recorded"
        else "Refusals: " + refusals.joinToString(" · ") { "${it.key} ${it.value}" }
    )
    Text(
        when (val cost = card.costPerVerifiedTask) {
            null -> "Cost: no verified run to average over"
            else -> "Cost per verified run: $" + "%.2f".format(cost) + wallSuffix(card.medianWallMs)
        }
    )
    if (card.stagnationStops > 0 || card.infrastructureStops > 0) {
        Text("Stops: ${card.stagnationStops} stagnation, ${card.infrastructureStops} infrastructure")
    }
    Text("The same arithmetic runs over the replay suite, so a laptop number and a phone number are one number.")
}

private fun percent(rate: Double): String = "${(rate * 100).roundToInt()}%"

private fun percentSuffix(rate: Double?): String = rate?.let { " (${percent(it)})" } ?: ""

private fun number(value: Double?): String = value?.let { "%.1f".format(it) } ?: "n/a"

private fun medianHold(value: Double?): String = value?.let { ", median ${it.toLong()}ms to hold" } ?: ""

private fun wallSuffix(value: Double?): String = value?.let { ", median ${(it / 1000).toLong()}s per run" } ?: ""
