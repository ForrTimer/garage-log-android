package com.garagelog.app.ui.settings

import androidx.core.net.toUri
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.BuildConfig
import com.garagelog.app.data.ai.ASSISTANT_NAME
import com.garagelog.app.data.plus.BillingManager
import com.garagelog.app.data.plus.BillingStatus
import com.garagelog.app.data.plus.PlusOffer
import com.garagelog.app.data.plus.PlusState
import com.garagelog.app.ui.ai.BobViewModel
import com.garagelog.app.ui.components.ConfirmDialog
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.theme.garageColors
import java.text.DateFormat
import java.util.Date

/**
 * Bob and Garage Log Plus. In the published app Bob runs only through a shared garage's server,
 * and once Plus is enforced only for Plus garages (design doc: Tier split). Debug builds can still
 * use a key saved on this phone, encrypted on this device only.
 */
@Composable
fun ClaudeAiSection(modifier: Modifier = Modifier, bob: BobViewModel = viewModel(factory = BobViewModel.Factory)) {
    val hasKey by bob.hasApiKey.collectAsStateWithLifecycle()
    val inGarage by bob.inGarage.collectAsStateWithLifecycle()
    val plus by bob.plus.collectAsStateWithLifecycle()
    var confirmingRemove by remember { mutableStateOf(false) }
    var addingOwnKey by remember { mutableStateOf(false) }

    if (confirmingRemove) {
        ConfirmDialog(
            title = "Remove API key?",
            message = if (inGarage) "$ASSISTANT_NAME goes back to running on the garage's server."
            else "Diagnoses and chats already saved stay on this device, but you won't be able to run new ones until you add a key again.",
            confirmLabel = "Remove",
            onConfirm = { bob.clearApiKey() },
            onDismiss = { confirmingRemove = false },
        )
    }

    GarageCard(modifier = modifier) {
        Text(if (plus.enforced) "$ASSISTANT_NAME and Garage Log Plus" else ASSISTANT_NAME, style = MaterialTheme.typography.titleMedium)

        when {
            hasKey -> {
                Body("Connected with your own key ${bob.apiKeyHint() ?: ""} (debug build). Diagnose issues from the Issues tab, or ask about a vehicle from its card on Home.")
                OutlinedButton(onClick = { confirmingRemove = true }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Text("Remove key")
                }
            }
            inGarage && !plus.enforced -> {
                Body("Runs on your shared garage's server. No key is needed on this phone. Diagnose issues from the Issues tab, or ask about a vehicle from its card on Home.")
                DebugKeyOption(bob, addingOwnKey) { addingOwnKey = true }
            }
            inGarage && plus.active -> {
                PlusActive(plus, bob)
                DebugKeyOption(bob, addingOwnKey) { addingOwnKey = true }
            }
            inGarage -> {
                PlusOffer(bob)
                DebugKeyOption(bob, addingOwnKey) { addingOwnKey = true }
            }
            BuildConfig.DEBUG -> KeyEntry(
                bob,
                intro = "Debug build: paste an Anthropic API key to use $ASSISTANT_NAME without a shared garage. " +
                    "Calls are billed to that Anthropic account.",
            )
            else -> Body(
                "$ASSISTANT_NAME, the maintenance assistant, works through a shared garage. Set one up above " +
                    "(it's free), then start Garage Log Plus here.",
            )
        }
    }
}

@Composable
private fun Body(text: String, top: Int = 4) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = top.dp),
    )
}

@Composable
private fun PlusActive(plus: PlusState, bob: BobViewModel) {
    val context = LocalContext.current
    val isAdmin by bob.isAdmin.collectAsStateWithLifecycle()
    val date = plus.expiresAtMillis?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
    val plan = when {
        plus.comp -> "Garage Log Plus, included with this garage."
        plus.trial -> "Garage Log Plus free trial${date?.let { ", until $it" } ?: ""}."
        plus.autoRenewing -> "Garage Log Plus${date?.let { ", renews $it" } ?: ""}."
        else -> "Garage Log Plus${date?.let { ", ends $it" } ?: ""}."
    }
    Body(plan)
    Text(
        if (plus.remainingCents > 0) "$ASSISTANT_NAME this month: about ${plus.diagnosesLeft} ${if (plus.diagnosesLeft == 1) "diagnosis" else "diagnoses"} left"
        else "$ASSISTANT_NAME is paused until the 1st. Quick chats still work for a little longer.",
        style = MaterialTheme.typography.bodyMedium,
        color = if (plus.remainingCents > 0) MaterialTheme.colorScheme.onSurface else garageColors.alarmText,
        modifier = Modifier.padding(top = 10.dp),
    )
    LinearProgressIndicator(
        progress = { (plus.usedCents.toFloat() / plus.allowanceCents).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    Text(
        "The allowance resets on the 1st of each month. A quick chat uses very little; a diagnosis with web searches uses the most.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 6.dp),
    )
    if (!plus.comp && isAdmin) {
        TextButton(
            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, BillingManager.MANAGE_URL.toUri())) },
            modifier = Modifier.padding(top = 4.dp),
        ) { Text("Manage subscription in Google Play") }
    }
}

@Composable
private fun PlusOffer(bob: BobViewModel) {
    val activity = LocalActivity.current
    val isAdmin by bob.isAdmin.collectAsStateWithLifecycle()
    val offers by bob.plusOffers.collectAsStateWithLifecycle()
    val status by bob.billingStatus.collectAsStateWithLifecycle()
    Body(
        "Plus adds $ASSISTANT_NAME (diagnoses, schedule suggestions, how-to videos and chat about each vehicle) " +
            "and shares photos with everyone in the garage, for up to ${PlusState.PLUS_MEMBER_LIMIT} members. " +
            "One subscription covers the whole garage.",
    )
    if (!isAdmin) {
        Body("Ask your garage's admin about Plus.", top = 8)
        return
    }
    if (offers.isEmpty()) {
        Body("Plus isn't available from Google Play on this phone yet.", top = 8)
    }
    offers.forEach { offer -> OfferButton(offer, enabled = status !is BillingStatus.Working) { activity?.let { bob.buyPlus(it, offer) } } }
    if (offers.any { it.freeTrial }) {
        Text(
            "Starts with a 7-day free trial. Cancel any time in Google Play.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
    when (val s = status) {
        is BillingStatus.Failed -> Text(s.message, color = garageColors.alarmText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        BillingStatus.Working -> Body("Waiting for Google Play…", top = 6)
        BillingStatus.Idle -> Unit
    }
}

@Composable
private fun OfferButton(offer: PlusOffer, enabled: Boolean, onClick: () -> Unit) {
    val label = when (offer.basePlanId) {
        "yearly" -> "${offer.price} a year"
        "monthly" -> "${offer.price} a month"
        else -> offer.price
    }
    if (offer.basePlanId == "monthly") {
        Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Text("Start Plus · $label") }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Start Plus · $label") }
    }
}

@Composable
private fun DebugKeyOption(bob: BobViewModel, adding: Boolean, onAdd: () -> Unit) {
    if (!BuildConfig.DEBUG) return
    if (adding) {
        KeyEntry(bob, intro = "Debug build: your own key is used instead of the garage's server, billed to your Anthropic account.")
    } else {
        TextButton(onClick = onAdd, modifier = Modifier.padding(top = 4.dp)) { Text("Use your own API key instead (debug)") }
    }
}

@Composable
private fun KeyEntry(bob: BobViewModel, intro: String) {
    var draft by remember { mutableStateOf("") }
    Body(intro, top = 8)
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        label = { Text("API key") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
    Button(
        onClick = {
            bob.setApiKey(draft)
            draft = ""
        },
        enabled = draft.isNotBlank(),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Text("Save key")
    }
    Text(
        "Stored encrypted on this device only — never in your backup file or Drive sync.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 8.dp),
    )
}
