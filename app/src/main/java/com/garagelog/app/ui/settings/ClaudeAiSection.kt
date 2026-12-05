package com.garagelog.app.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.ai.ASSISTANT_NAME
import com.garagelog.app.ui.ai.BobViewModel
import com.garagelog.app.ui.components.ConfirmDialog
import com.garagelog.app.ui.components.GarageCard

/**
 * API-key setup for the Claude features. The key lives in encrypted storage on this device only —
 * it is never written to the Room database, the JSON backup, or the Drive sync snapshot.
 *
 * In a shared garage Bob runs on the garage's server and needs no key here, but a key saved on this
 * phone still wins: calls then go straight to Claude, billed to whoever's key it is.
 */
@Composable
fun ClaudeAiSection(modifier: Modifier = Modifier, bob: BobViewModel = viewModel(factory = BobViewModel.Factory)) {
    val hasKey by bob.hasApiKey.collectAsStateWithLifecycle()
    val inGarage by bob.inGarage.collectAsStateWithLifecycle()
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
        Text(ASSISTANT_NAME, style = MaterialTheme.typography.titleMedium)

        when {
            hasKey -> {
                Text(
                    "Connected with your own key ${bob.apiKeyHint() ?: ""}. Diagnose issues from the Issues tab, " +
                        "or ask about a vehicle from its card on Home.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (inGarage) {
                    Text(
                        "Used instead of the garage's server, and billed to your Anthropic account. " +
                            "Remove it to go back to the garage's server.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                OutlinedButton(onClick = { confirmingRemove = true }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Text("Remove key")
                }
            }
            inGarage -> {
                Text(
                    "Runs on your shared garage's server, which holds the garage's Claude key. No key is needed on this phone. " +
                        "Diagnose issues from the Issues tab, or ask about a vehicle from its card on Home.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (addingOwnKey) {
                    KeyEntry(bob, intro = "Your own key is used instead of the garage's server, and calls are billed to your Anthropic account.")
                } else {
                    TextButton(onClick = { addingOwnKey = true }, modifier = Modifier.padding(top = 4.dp)) {
                        Text("Use your own API key instead")
                    }
                }
            }
            else -> KeyEntry(
                bob,
                intro = "Paste an Anthropic API key to turn on issue diagnosis and per-vehicle Q&A. Create one " +
                    "at console.anthropic.com. Calls are billed to your own Anthropic account — roughly " +
                    "a few cents to about 20 cents per answer, since each one can search the web.",
            )
        }
    }
}

@Composable
private fun KeyEntry(bob: BobViewModel, intro: String) {
    var draft by remember { mutableStateOf("") }
    Text(
        intro,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 8.dp),
    )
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
