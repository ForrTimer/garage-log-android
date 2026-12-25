package com.garagelog.app.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.sync.FileSyncStore
import com.garagelog.app.data.sync.SyncFileInfo
import com.garagelog.app.ui.components.ConfirmDialog
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.components.OutlinedButton
import com.garagelog.app.ui.components.TextButton
import com.garagelog.app.ui.components.tappable
import com.garagelog.app.ui.theme.GarageChipShape
import com.garagelog.app.ui.theme.garageColors
import com.garagelog.app.util.formatDateTime
import com.garagelog.app.util.todayIso

/**
 * A place backups can go. Google Drive has its own sign-in; the others are reached through
 * Android's file picker, where their app shows up once it's installed and signed in
 * (FileSyncStore). [alwaysShown] false = offered only on phones that have the app.
 */
private enum class BackupPlace(val label: String, val packageName: String?, val alwaysShown: Boolean = true) {
    GoogleDrive("Google Drive", "com.google.android.apps.docs"),
    OneDrive("OneDrive", "com.microsoft.skydrive"),
    ProtonDrive("Proton Drive", "me.proton.android.drive", alwaysShown = false),
    Nextcloud("Nextcloud", "com.nextcloud.client", alwaysShown = false),
    Other("Another place", null),
}

private const val TILES_PER_ROW = 3

@Composable
fun BackupSection(modifier: Modifier = Modifier, account: AccountViewModel = viewModel(factory = AccountViewModel.Factory)) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val driveEmail by account.signedInEmail.collectAsStateWithLifecycle()
    val syncFile by account.syncFile.collectAsStateWithLifecycle()
    val syncStatus by account.syncStatus.collectAsStateWithLifecycle()
    var opened by remember { mutableStateOf<BackupPlace?>(null) }

    // Looked up again on every return to the app: the person may have just installed one.
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    val icons = remember(resumes) {
        BackupPlace.entries.associateWith { place -> place.packageName?.let { installedAppIcon(context, it) } }
    }
    val filePlace = remember(syncFile, resumes) { syncFile?.let { placeOf(context, it) } }

    val createFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(FileSyncStore.MIME_TYPE)) { uri ->
        uri?.let(account::connectSyncFile)
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(account::connectSyncFile)
    }

    GarageCard(modifier = modifier) {
        Text("Backup and sync", style = MaterialTheme.typography.titleMedium)
        Text(
            "Keep a copy online, and the same records on all your phones. Pick a place:",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )

        val shown = BackupPlace.entries.filter { it.alwaysShown || icons[it] != null || it == filePlace }
        shown.chunked(TILES_PER_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                row.forEach { place ->
                    PlaceTile(
                        label = place.label,
                        appIcon = icons[place],
                        fallback = if (place == BackupPlace.Other) Icons.Filled.Folder else Icons.Filled.Cloud,
                        connected = if (place == BackupPlace.GoogleDrive) driveEmail != null else place == filePlace,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (place == BackupPlace.GoogleDrive && driveEmail == null) activity?.let { account.beginSignIn(it) }
                        else opened = place
                    }
                }
                repeat(TILES_PER_ROW - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        if (driveEmail != null || syncFile != null) {
            val error = syncStatus.lastError
            Text(
                text = when {
                    syncStatus.isSyncing -> "Syncing…"
                    error != null -> "Last sync didn't finish: $error"
                    else -> "Last synced: ${formatDateTime(syncStatus.lastSyncedAt)}"
                },
                color = if (error != null && !syncStatus.isSyncing) garageColors.alarmText else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 10.dp),
            )
            OutlinedButton(onClick = { account.syncNow() }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Sync now") }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))
        BackupFile(account)
    }

    val close = { opened = null }
    when (val place = opened) {
        null -> Unit
        BackupPlace.GoogleDrive -> ConnectedDialog(
            title = "Google Drive",
            message = "Backing up records and photos to ${driveEmail.orEmpty()}.",
            onDisconnect = { account.disconnectDrive() },
            onDismiss = close,
        )
        filePlace -> ConnectedDialog(
            title = place.label,
            message = "Backing up records to ${syncFile?.name.orEmpty()}. Photos aren't included.",
            onDisconnect = { account.disconnectSyncFile() },
            onDismiss = close,
        )
        else -> if (place.packageName != null && icons[place] == null) {
            GetAppDialog(place.label, onGet = { openStore(context, place.packageName) }, onDismiss = close)
        } else {
            ChooseFileDialog(
                place = place,
                replaces = filePlace?.label,
                onNew = { createFile.launch(FileSyncStore.SUGGESTED_NAME) },
                onExisting = { openFile.launch(arrayOf(FileSyncStore.MIME_TYPE, "application/octet-stream", "text/plain")) },
                onDismiss = close,
            )
        }
    }
}

@Composable
private fun PlaceTile(
    label: String,
    appIcon: ImageBitmap?,
    fallback: ImageVector,
    connected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = GarageChipShape,
        color = colors.surfaceVariant,
        border = BorderStroke(if (connected) 2.dp else 1.dp, if (connected) garageColors.ok else colors.outline),
        modifier = modifier.clip(GarageChipShape).tappable(onClick = onClick).semantics(mergeDescendants = true) { role = Role.Button },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 6.dp, vertical = 14.dp)) {
            if (appIcon != null) {
                Image(appIcon, contentDescription = null, modifier = Modifier.size(40.dp))
            } else {
                Icon(fallback, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(40.dp))
            }
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                if (connected) "On" else "Connect",
                style = MaterialTheme.typography.bodySmall,
                color = if (connected) garageColors.ok else colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ConnectedDialog(title: String, message: String, onDisconnect: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text("$message If you disconnect, what's already there stays.") },
        confirmButton = {
            TextButton(onClick = { onDisconnect(); onDismiss() }) { Text("Disconnect", color = garageColors.alarmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun GetAppDialog(label: String, onGet: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Get $label first") },
        text = { Text("$label isn't on this phone. Install it and sign in, then come back here and tap it again.") },
        confirmButton = { TextButton(onClick = { onGet(); onDismiss() }) { Text("Get $label") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

/** Says what the file picker will ask before it opens, since it's the phone's screen and not the app's. */
@Composable
private fun ChooseFileDialog(place: BackupPlace, replaces: String?, onNew: () -> Unit, onExisting: () -> Unit, onDismiss: () -> Unit) {
    val other = place == BackupPlace.Other
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (other) "Back up to another place" else "Back up to ${place.label}") },
        text = {
            Column {
                Text(
                    if (other) "Your phone will ask where to keep the backup. Open the ☰ menu to see your storage apps, pick one, then tap Save."
                    else "Your phone will ask where to keep the backup. Open the ☰ menu, pick ${place.label}, then tap Save.",
                )
                Text("Setting up a second phone? Choose the backup your first phone made.", modifier = Modifier.padding(top = 10.dp))
                Text("Records are backed up. Photos aren't.", modifier = Modifier.padding(top = 10.dp))
                if (replaces != null) {
                    Text("This takes over from $replaces.", modifier = Modifier.padding(top = 10.dp))
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onNew(); onDismiss() }) { Text("Start a new backup") }
                TextButton(onClick = { onExisting(); onDismiss() }) { Text("Choose an existing backup") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** A one-off copy in a file, for safekeeping or moving to a new phone. */
@Composable
private fun BackupFile(account: AccountViewModel) {
    val context = LocalContext.current
    var restoring by remember { mutableStateOf<Uri?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { context.contentResolver.openOutputStream(it) }?.let { account.exportBackup(it) }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { restoring = it }

    Text("Backup file", style = MaterialTheme.typography.titleSmall)
    Hint("Save a copy of your records to keep, or to move to a new phone.")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        OutlinedButton(
            onClick = { saveLauncher.launch("garage-log-backup-${todayIso()}.json") },
            modifier = Modifier.weight(1f),
        ) { Text("Save") }
        OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("application/json")) }, modifier = Modifier.weight(1f)) { Text("Restore") }
    }

    restoring?.let { uri ->
        ConfirmDialog(
            title = "Restore this backup?",
            message = "The records on this phone are replaced with the ones in the file.",
            confirmLabel = "Restore",
            onConfirm = { context.contentResolver.openInputStream(uri)?.let { account.importBackup(it) } },
            onDismiss = { restoring = null },
        )
    }
}

/**
 * The app's own icon, as this phone shows it, or null when it isn't installed. Read from the phone
 * rather than shipped with Garage Log: Microsoft doesn't allow its icons in other apps without a
 * licence, and Google wants the Drive logo unaltered.
 */
private fun installedAppIcon(context: Context, packageName: String): ImageBitmap? = runCatching {
    context.packageManager.getApplicationIcon(packageName).toBitmap(ICON_PX, ICON_PX).asImageBitmap()
}.getOrNull()

private const val ICON_PX = 144

/** Which tile the connected file belongs to, from the app that serves it. */
private fun placeOf(context: Context, file: SyncFileInfo): BackupPlace {
    val owner = file.uri.authority?.let { context.packageManager.resolveContentProvider(it, 0)?.packageName }
    return BackupPlace.entries.find { it.packageName != null && it != BackupPlace.GoogleDrive && it.packageName == owner } ?: BackupPlace.Other
}

private fun openStore(context: Context, packageName: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Couldn't open the Play Store.", Toast.LENGTH_LONG).show()
    }
}
