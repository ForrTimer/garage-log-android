package com.garagelog.app.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.BuildConfig
import com.garagelog.app.data.prefs.AppPrefs
import com.garagelog.app.data.prefs.ThemeMode
import com.garagelog.app.data.seed.SampleData
import com.garagelog.app.ui.GarageLogUiState
import com.garagelog.app.ui.components.ConfirmDialog
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.components.SegmentedControl
import com.garagelog.app.ui.components.SwitchRow
import com.garagelog.app.ui.components.Touch
import com.garagelog.app.ui.components.TouchFeedback
import com.garagelog.app.ui.components.openSupportEmail
import com.garagelog.app.ui.theme.GarageDimens
import com.garagelog.app.ui.theme.garageColors
import kotlinx.coroutines.flow.collectLatest

private const val PRIVACY_URL = "https://forrtimer.github.io/garage-log-android/privacy/"

/** What people change most comes first: who you are, notifications, then how the app looks and feels. */
@Composable
fun SettingsScreen(
    uiState: GarageLogUiState,
    listState: LazyListState,
    appPrefs: AppPrefs,
    onSetTheme: (ThemeMode) -> Unit,
    onSetVibration: (Boolean) -> Unit,
    onSetSounds: (Boolean) -> Unit,
    onOpenMembers: () -> Unit,
    onShowIntro: () -> Unit,
    onResetTips: () -> Unit,
    onAddSampleData: () -> Unit,
    onRemoveSampleData: () -> Unit,
) {
    DriveConsent()
    val spaced = Modifier.padding(bottom = 12.dp)
    LazyColumn(state = listState, contentPadding = GarageDimens.subScreenContentPadding) {
        item { AccountSection(modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)) }
        item { NotificationsSection(uiState.notificationPrefs, modifier = spaced) }
        item { AppearanceSection(appPrefs, onSetTheme, onSetVibration, onSetSounds, modifier = spaced) }
        item { SharedGarageSection(onOpenMembers = onOpenMembers, modifier = spaced) }
        item { BackupSection(modifier = spaced) }
        item { BobSection(modifier = spaced) }
        item {
            HelpSection(
                hasSamples = uiState.vehicles.any { SampleData.isSample(it.id) },
                onShowIntro = onShowIntro,
                onResetTips = onResetTips,
                onAddSampleData = onAddSampleData,
                onRemoveSampleData = onRemoveSampleData,
            )
        }
    }
}

/**
 * Google asks for Drive access in a screen of its own, after sign-in from the Account card or the
 * Google Drive tile. Held here, not in either card: a card scrolled out of sight stops listening.
 */
@Composable
private fun DriveConsent(account: AccountViewModel = viewModel(factory = AccountViewModel.Factory)) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        account.completeDriveConsent(result.data)
    }
    LaunchedEffect(Unit) {
        account.pendingDriveConsent.collectLatest { launcher.launch(IntentSenderRequest.Builder(it).build()) }
    }
}

@Composable
private fun AppearanceSection(
    prefs: AppPrefs,
    onSetTheme: (ThemeMode) -> Unit,
    onSetVibration: (Boolean) -> Unit,
    onSetSounds: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    GarageCard(modifier = modifier) {
        Text("Look and feel", style = MaterialTheme.typography.titleMedium)
        Text("Theme", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 10.dp))
        SegmentedControl(
            options = ThemeMode.entries.map { it.label },
            selected = prefs.theme.label,
            onSelect = { label -> ThemeMode.entries.find { it.label == label }?.let(onSetTheme) },
        )
        // Turning one on plays a sample of it, since the switch itself was pressed while it was off.
        SwitchRow("Vibration", "A light tap when you press a button", prefs.vibration, Modifier.padding(top = 8.dp)) { on ->
            onSetVibration(on)
            if (on) TouchFeedback(view, AppPrefs(vibration = true, sounds = false))(Touch.On)
        }
        SwitchRow("Sounds", "A soft click when you press a button", prefs.sounds) { on ->
            onSetSounds(on)
            if (on) TouchFeedback(view, AppPrefs(vibration = false, sounds = true))(Touch.On)
        }
    }
}

@Composable
private fun HelpSection(
    hasSamples: Boolean,
    onShowIntro: () -> Unit,
    onResetTips: () -> Unit,
    onAddSampleData: () -> Unit,
    onRemoveSampleData: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var confirmRemove by remember { mutableStateOf(false) }

    GarageCard {
        Text("Help and about", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
        LinkRow("Show the intro again", Icons.AutoMirrored.Filled.MenuBook, onShowIntro)
        LinkRow("Show the tips again", Icons.Filled.Lightbulb, onResetTips)
        LinkRow(if (hasSamples) "Remove the sample vehicles" else "Add sample vehicles to try things on", Icons.Filled.Science) {
            if (hasSamples) confirmRemove = true else onAddSampleData()
        }
        LinkRow("Send feedback", Icons.Filled.Email) {
            openSupportEmail(
                context,
                subject = "Garage Log feedback",
                body = "\n\n---\nGarage Log ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}",
            )
        }
        LinkRow("Privacy policy", Icons.Filled.PrivacyTip) { uriHandler.openUri(PRIVACY_URL) }
        Text(
            "Garage Log ${BuildConfig.VERSION_NAME}",
            style = MaterialTheme.typography.bodySmall,
            color = garageColors.textMuted,
            modifier = Modifier.padding(top = 10.dp),
        )
    }

    if (confirmRemove) {
        ConfirmDialog(
            title = "Remove the sample vehicles?",
            message = "Deletes the two sample vehicles and everything logged on them. Your own vehicles aren't touched.",
            confirmLabel = "Remove",
            onConfirm = onRemoveSampleData,
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun LinkRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).defaultMinSize(minHeight = 48.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The quieter second line under a setting. */
@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = modifier.padding(top = 4.dp),
    )
}
