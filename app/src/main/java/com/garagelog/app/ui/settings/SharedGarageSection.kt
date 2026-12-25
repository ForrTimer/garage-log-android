package com.garagelog.app.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import com.garagelog.app.ui.components.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.garagelog.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.cloud.GarageCloud
import com.garagelog.app.data.cloud.GarageSetupOutcome
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.theme.garageColors

/**
 * Shared garage (Firebase): set up or join, what role this phone has, and for admins the way in to
 * members and permissions.
 */
@Composable
fun SharedGarageSection(
    onOpenMembers: () -> Unit,
    modifier: Modifier = Modifier,
    garage: SharedGarageViewModel = viewModel(factory = SharedGarageViewModel.Factory),
) {
    val activity = LocalActivity.current
    val membership by garage.membership.collectAsStateWithLifecycle()
    val running by garage.setupRunning.collectAsStateWithLifecycle()
    val lastSetup by garage.lastSetup.collectAsStateWithLifecycle()
    val pendingInvite by garage.pendingInvite.collectAsStateWithLifecycle()

    GarageCard(modifier = modifier) {
        Text("Shared garage", style = MaterialTheme.typography.titleMedium)
        val secondary = MaterialTheme.colorScheme.onSurfaceVariant
        if (membership.garageId == null) {
            Text(
                "Let family or friends log fuel, service and issues on the vehicles you choose. Been invited? Join here.",
                color = secondary,
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            val role = if (membership.role == GarageCloud.ROLE_ADMIN) "Admin" else "Standard member"
            Text("$role · ${membership.email.orEmpty()}", color = secondary, style = MaterialTheme.typography.bodyMedium)
        }

        // Only worth showing when something didn't make it across.
        lastSetup?.takeIf { it.uploaded && !it.matches }?.let { result ->
            val lines = result.local.keys.joinToString("\n") { kind ->
                val local = result.local[kind] ?: 0
                val cloud = result.cloud[kind] ?: 0
                "${kind.replaceFirstChar { it.uppercase() }}: $local on this phone, $cloud in the garage"
            }
            Text(
                "Some records didn't reach the garage. Tap Reconnect to try again.\n$lines",
                color = garageColors.alarmText,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        if (membership.isAdmin) {
            Button(onClick = onOpenMembers, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Text("Members and permissions")
            }
        }
        val connect = { activity?.let { garage.setUp(it) }; Unit }
        if (membership.garageId == null) {
            Button(onClick = connect, enabled = !running, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Text(if (running) "Working…" else "Set up or join a shared garage")
            }
        } else {
            TextButton(onClick = connect, enabled = !running) { Text(if (running) "Working…" else "Not syncing? Reconnect") }
        }
    }

    pendingInvite?.let { JoinDialog(it, garage) }
}

/**
 * The answer to an invitation. An admin's vehicles merge into the garage; a Standard member's
 * can't (they don't get to add vehicles to someone else's garage), so they're offered a backup
 * before the phone switches over to only what they were given.
 */
@Composable
private fun JoinDialog(pending: GarageSetupOutcome.Invited, garage: SharedGarageViewModel) {
    val context = LocalContext.current
    val invite = pending.invite
    val asAdmin = invite.role == GarageCloud.ROLE_ADMIN
    val garageName = invite.garageName.ifBlank { "a shared garage" }
    val from = invite.invitedByName.ifBlank { "Someone" }
    val count = pending.localVehicleCount
    val vehicles = if (count == 1) "1 vehicle" else "$count vehicles"

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val stream = uri?.let { context.contentResolver.openOutputStream(it) }
        if (stream != null) garage.acceptInvite(clearLocal = true, backupTo = stream)
    }

    AlertDialog(
        onDismissRequest = garage::dismissInvite,
        title = { Text("Join $garageName?") },
        text = {
            Column {
                Text("$from invited you as ${if (asAdmin) "an admin" else "a Standard member"}.")
                if (count > 0) {
                    Text(
                        if (asAdmin) {
                            "The $vehicles on this phone will be added to the shared garage."
                        } else {
                            "This phone will show only the vehicles shared with you. Its own $vehicles and their history will be removed from it; back them up first if you want to keep them."
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            Column {
                if (!asAdmin && count > 0) {
                    TextButton(onClick = { backupLauncher.launch("garage-log-backup.json") }) { Text("Back up, then join") }
                    TextButton(onClick = { garage.acceptInvite(clearLocal = true) }) {
                        Text("Join without a backup", color = garageColors.alarmText)
                    }
                } else {
                    TextButton(onClick = { garage.acceptInvite(clearLocal = !asAdmin) }) { Text("Join") }
                }
            }
        },
        dismissButton = { TextButton(onClick = garage::dismissInvite) { Text("Not now") } },
    )
}
