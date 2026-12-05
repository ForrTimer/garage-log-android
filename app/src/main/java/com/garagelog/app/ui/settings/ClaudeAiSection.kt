package com.garagelog.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
 */
@Composable
fun ClaudeAiSection(modifier: Modifier = Modifier, bob: BobViewModel = viewModel(factory = BobViewModel.Factory)) {
    val hasKey by bob.hasApiKey.collectAsStateWithLifecycle()
    val inGarage by bob.inGarage.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    var confirmingRemove by remember { mutableStateOf(false) }

    if (confirmingRemove) {
        ConfirmDialog(
            title = "Remove API key?",
            message = if (inGarage) "$ASSISTANT_NAME keeps working through the garage's server. Only this phone's copy of the key is removed."
            else "Diagnoses and chats already saved stay on this device, but you won't be able to run new ones until you add a key again.",
            confirmLabel = "Remove",
            onConfirm = { bob.clearApiKey() },
            onDismiss = { confirmingRemove = false },
        )
    }

    GarageCard(modifier = modifier) {
        Text(ASSISTANT_NAME, style = MaterialTheme.typography.titleMedium)

        if (inGarage) {
            Text(
                "Runs on your shared garage's server, which holds the garage's Claude key. No key is needed on this phone. " +
                    "Diagnose issues from the Issues tab, or ask about a vehicle from its card on Home.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (hasKey) {
                Text(
                    "This phone still has its own key saved (${bob.apiKeyHint() ?: ""}). It isn't used while you're in the garage, so you can remove it.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
                OutlinedButton(onClick = { confirmingRemove = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Remove key from this phone")
                }
            }
        } else if (hasKey) {
            Text(
                "Connected with key ${bob.apiKeyHint() ?: ""}. Diagnose issues from the Issues tab, " +
                    "or ask about a vehicle from its card on Home.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                OutlinedButton(onClick = { confirmingRemove = true }, modifier = Modifier.weight(1f)) {
                    Text("Remove key")
                }
            }
        } else {
            Text(
                "Paste an Anthropic API key to turn on issue diagnosis and per-vehicle Q&A. Create one " +
                    "at console.anthropic.com. Calls are billed to your own Anthropic account — roughly " +
                    "a few cents to about 20 cents per answer, since each one can search the web.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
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
    }
}
