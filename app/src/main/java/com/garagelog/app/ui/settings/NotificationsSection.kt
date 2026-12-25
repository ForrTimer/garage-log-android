package com.garagelog.app.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.entity.NotificationPrefsEntity
import com.garagelog.app.data.entity.ReminderCadence
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.components.ReadOnlyDropdownField
import com.garagelog.app.ui.components.SegmentedControl
import com.garagelog.app.ui.components.SwitchRow
import com.garagelog.app.ui.components.TextButton
import com.garagelog.app.ui.components.TimeField
import com.garagelog.app.ui.theme.garageColors
import com.garagelog.app.util.dayOfWeekName
import com.garagelog.app.util.monthName
import java.util.Calendar

private val weekdayOrder = listOf(
    Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
    Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY,
)

/** The mileage reminder, saved as it's changed, and the way to the phone's own notification settings. */
@Composable
fun NotificationsSection(
    saved: NotificationPrefsEntity,
    modifier: Modifier = Modifier,
    account: AccountViewModel = viewModel(factory = AccountViewModel.Factory),
) {
    val context = LocalContext.current
    var prefs by remember(saved) { mutableStateOf(saved) }
    fun save(changed: NotificationPrefsEntity) {
        prefs = changed
        account.saveNotificationPrefs(context, changed)
    }

    // Re-read on every return to the app, which is when it can have changed.
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose { }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }

    GarageCard(modifier = modifier) {
        Text("Notifications", style = MaterialTheme.typography.titleMedium)
        SwitchRow("Mileage reminder", "A nudge to update your mileage", prefs.enabled, Modifier.padding(top = 4.dp)) { on ->
            save(prefs.copy(enabled = on))
            if (on && Build.VERSION.SDK_INT >= 33) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (prefs.enabled) {
            FieldLabel("How often")
            SegmentedControl(
                options = ReminderCadence.entries.map { it.name },
                selected = prefs.cadence,
                onSelect = { save(prefs.copy(cadence = it)) },
            )
            when (ReminderCadence.valueOf(prefs.cadence)) {
                ReminderCadence.Weekly -> {
                    FieldLabel("Which day")
                    SegmentedControl(
                        options = weekdayOrder.map { dayOfWeekName(it).take(3) },
                        selected = dayOfWeekName(prefs.dayOfWeek).take(3),
                        onSelect = { abbrev -> weekdayOrder.find { dayOfWeekName(it).take(3) == abbrev }?.let { save(prefs.copy(dayOfWeek = it)) } },
                    )
                }
                ReminderCadence.Monthly -> DayOfMonthField(prefs.dayOfMonth) { save(prefs.copy(dayOfMonth = it)) }
                ReminderCadence.Yearly -> {
                    FieldLabel("Which month")
                    ReadOnlyDropdownField(
                        displayValue = monthName(prefs.month),
                        options = 0..11,
                        optionLabel = { monthName(it) },
                        onSelect = { save(prefs.copy(month = it)) },
                    )
                    DayOfMonthField(prefs.dayOfMonth) { save(prefs.copy(dayOfMonth = it)) }
                }
                ReminderCadence.Daily -> Unit
            }
            TimeField("Time", prefs.hour, prefs.minute) { h, m -> save(prefs.copy(hour = h, minute = m)) }
        }

        if (prefs.enabled && !allowed) {
            Text(
                "Reminders can't show: notifications are off for Garage Log on this phone.",
                color = garageColors.alarmText,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        TextButton(onClick = { openNotificationSettings(context) }, modifier = Modifier.padding(top = 4.dp)) {
            Text(if (allowed) "More notification options" else "Turn on notifications")
        }
    }
}

private fun openNotificationSettings(context: Context) = context.startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
)

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun DayOfMonthField(day: Int, onChange: (Int) -> Unit) {
    FieldLabel("Day of the month")
    ReadOnlyDropdownField(
        displayValue = day.toString(),
        options = 1..31,
        optionLabel = { it.toString() },
        onSelect = onChange,
    )
    if (day > 28) Hint("In shorter months, the last day is used.")
}
