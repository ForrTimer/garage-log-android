package com.garagelog.app.ui.settings

import androidx.core.net.toUri
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.garagelog.app.ui.components.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.garagelog.app.ui.components.OutlinedButton
import androidx.compose.material3.Text
import com.garagelog.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.ai.ASSISTANT_NAME
import com.garagelog.app.data.plus.BillingManager
import com.garagelog.app.data.plus.BillingStatus
import com.garagelog.app.data.plus.PlusOffer
import com.garagelog.app.data.plus.PlusState
import com.garagelog.app.ui.ai.BobViewModel
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.theme.garageColors
import java.text.DateFormat
import java.util.Date

/** Bob and Garage Log Plus. Bob works only in a shared garage, and once Plus is enforced only in Plus garages. */
@Composable
fun BobSection(modifier: Modifier = Modifier, bob: BobViewModel = viewModel(factory = BobViewModel.Factory)) {
    val inGarage by bob.inGarage.collectAsStateWithLifecycle()
    val plus by bob.plus.collectAsStateWithLifecycle()

    GarageCard(modifier = modifier) {
        Text(if (plus.enforced) "$ASSISTANT_NAME and Garage Log Plus" else "$ASSISTANT_NAME, your assistant", style = MaterialTheme.typography.titleMedium)
        when {
            !inGarage -> Body(
                "$ASSISTANT_NAME can work out what's wrong, suggest a maintenance schedule and answer questions about your vehicles. " +
                    "Set up a shared garage above to get started. It's free, even if it's just you.",
            )
            !plus.enforced -> Body("$ASSISTANT_NAME is ready. Tap the sparkle on an issue, or Ask $ASSISTANT_NAME on a vehicle's card.")
            plus.active -> PlusActive(plus, bob)
            else -> PlusOffer(bob)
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
