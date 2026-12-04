package com.garagelog.app.ui.schedule

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.garagelog.app.data.entity.MaintenanceScheduleEntity
import com.garagelog.app.data.entity.VehicleEntity
import com.garagelog.app.ui.components.CheckboxRow
import com.garagelog.app.ui.components.DateField
import com.garagelog.app.ui.components.FormSheetScaffold
import com.garagelog.app.ui.components.LabeledTextField
import com.garagelog.app.ui.components.MileageField
import com.garagelog.app.ui.components.VehicleDropdown
import com.garagelog.app.ui.components.capitalizeWords
import com.garagelog.app.ui.theme.garageColors
import java.util.UUID

private data class ScheduleFormState(
    val vehicleId: String,
    val taskName: String,
    val intervalMiles: String,
    val intervalMonths: String,
    val lastDoneMileage: String,
    val lastDoneDate: String,
    val severe: Boolean,
    val severeMiles: String,
    val severeMonths: String,
)

@Composable
fun ScheduleFormSheet(
    schedule: MaintenanceScheduleEntity?,
    vehicles: List<VehicleEntity>,
    defaultVehicleId: String?,
    onDismiss: () -> Unit,
    onSave: (MaintenanceScheduleEntity) -> Unit,
    onDelete: (String) -> Unit,
    /** See FormSheetScaffold; null = editable. */
    lockedReason: String? = null,
    canDelete: Boolean = true,
) {
    var form by remember(schedule?.id) {
        mutableStateOf(
            ScheduleFormState(
                vehicleId = schedule?.vehicleId ?: defaultVehicleId ?: "",
                taskName = schedule?.taskName ?: "",
                intervalMiles = schedule?.intervalMiles?.toString() ?: "",
                intervalMonths = schedule?.intervalMonths?.toString() ?: "",
                lastDoneMileage = schedule?.lastDoneMileage?.toString() ?: "",
                lastDoneDate = schedule?.lastDoneDate ?: "",
                severe = schedule?.hasSevereInterval == true,
                severeMiles = schedule?.severeIntervalMiles?.toString() ?: "",
                severeMonths = schedule?.severeIntervalMonths?.toString() ?: "",
            ),
        )
    }
    val vehicleIsSevere = vehicles.firstOrNull { it.id == form.vehicleId }?.isSevereDuty == true

    FormSheetScaffold(
        title = if (schedule == null) "New maintenance interval" else "Edit maintenance interval",
        onDismiss = onDismiss,
        showDelete = schedule != null && canDelete,
        lockedReason = lockedReason,
        deleteTitle = "Delete maintenance interval?",
        onDelete = { schedule?.let { onDelete(it.id) } },
        onSave = {
            onSave(
                MaintenanceScheduleEntity(
                    id = schedule?.id ?: UUID.randomUUID().toString(),
                    vehicleId = form.vehicleId,
                    taskName = form.taskName.trim().ifBlank { "Untitled schedule" },
                    intervalMiles = form.intervalMiles.trim().toIntOrNull(),
                    intervalMonths = form.intervalMonths.trim().toIntOrNull(),
                    lastDoneMileage = form.lastDoneMileage.trim().toIntOrNull(),
                    lastDoneDate = form.lastDoneDate.ifBlank { null },
                    severeIntervalMiles = form.severeMiles.trim().toIntOrNull()?.takeIf { form.severe },
                    severeIntervalMonths = form.severeMonths.trim().toIntOrNull()?.takeIf { form.severe },
                ),
            )
        },
    ) {
        VehicleDropdown("Vehicle", vehicles, form.vehicleId) { form = form.copy(vehicleId = it) }
        LabeledTextField(
            "Task",
            form.taskName,
            { form = form.copy(taskName = capitalizeWords(it)) },
            capitalization = KeyboardCapitalization.Words,
        )
        MileageField("Interval (miles)", form.intervalMiles, { form = form.copy(intervalMiles = it) })
        LabeledTextField("Interval (months)", form.intervalMonths, { form = form.copy(intervalMonths = it) }, keyboardType = KeyboardType.Number)

        CheckboxRow("Severe conditions", form.severe, modifier = Modifier.padding(top = 10.dp)) { checked ->
            // Ticking it starts the severe interval at half the normal one, the usual manual rule;
            // the owner changes it where their manual differs.
            form = if (checked && form.severeMiles.isBlank() && form.severeMonths.isBlank()) {
                form.copy(severe = true, severeMiles = halfOf(form.intervalMiles), severeMonths = halfOf(form.intervalMonths))
            } else {
                form.copy(severe = checked)
            }
        }
        if (form.severe) {
            Text(
                if (vehicleIsSevere) "This vehicle has severe-duty conditions ticked, so this shorter interval is the one in use."
                else "Used instead of the normal interval once a severe-duty condition is ticked on the vehicle.",
                style = MaterialTheme.typography.bodySmall,
                color = garageColors.textMuted,
            )
            MileageField("Severe interval (miles)", form.severeMiles, { form = form.copy(severeMiles = it) })
            LabeledTextField("Severe interval (months)", form.severeMonths, { form = form.copy(severeMonths = it) }, keyboardType = KeyboardType.Number)
        }

        MileageField("Last done — mileage", form.lastDoneMileage, { form = form.copy(lastDoneMileage = it) })
        DateField("Last done — date", form.lastDoneDate) { form = form.copy(lastDoneDate = it) }
    }
}

/** Half of a typed interval, at least 1; blank when there's nothing to halve. */
internal fun halfOf(interval: String): String =
    interval.trim().toIntOrNull()?.takeIf { it > 0 }?.let { maxOf(1, it / 2).toString() }.orEmpty()
