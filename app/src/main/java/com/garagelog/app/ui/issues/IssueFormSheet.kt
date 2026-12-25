package com.garagelog.app.ui.issues

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.garagelog.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.entity.IssueEntity
import com.garagelog.app.data.entity.IssuePriority
import com.garagelog.app.data.entity.IssueStatus
import com.garagelog.app.data.entity.PhotoOwnerType
import com.garagelog.app.data.entity.VehicleEntity
import com.garagelog.app.ui.RecordsViewModel
import com.garagelog.app.ui.components.DateField
import com.garagelog.app.ui.components.FormSheetScaffold
import com.garagelog.app.ui.components.LabeledTextField
import com.garagelog.app.ui.components.PhotoGridSection
import com.garagelog.app.ui.components.SegmentedControl
import com.garagelog.app.ui.components.UserStamp
import com.garagelog.app.ui.components.VehicleDropdown
import com.garagelog.app.ui.theme.garageColors
import com.garagelog.app.util.todayIso
import java.util.UUID

private data class IssueFormState(
    val vehicleId: String,
    val title: String,
    val status: String,
    val priority: String,
    val dateOpened: String,
    val dateResolved: String,
    val description: String,
)

@Composable
fun IssueFormSheet(
    issue: IssueEntity?,
    vehicles: List<VehicleEntity>,
    defaultVehicleId: String?,
    records: RecordsViewModel = viewModel(factory = RecordsViewModel.Factory),
    onDismiss: () -> Unit,
    onSave: (IssueEntity) -> Unit,
    onDelete: (String) -> Unit,
    /** See FormSheetScaffold; null = editable. */
    lockedReason: String? = null,
    canDelete: Boolean = true,
    // Called instead of onSave when the user opts to log how a newly-Resolved issue was fixed —
    // saves the issue AND opens a pre-filled log entry for it, mirroring how marking a
    // maintenance schedule done opens a pre-filled log entry for that.
    onResolvedWithLog: (IssueEntity) -> Unit,
    // Who added it ("E.Forr"), shown at the top; null in a solo garage or for a new issue.
    stamp: String? = null,
) {
    // Minted up front (not at Save) so photos can attach to a brand-new issue before its first
    // save — same approach as LogFormSheet.
    val stableId = remember(issue?.id) { issue?.id ?: UUID.randomUUID().toString() }

    var form by remember(issue?.id) {
        mutableStateOf(
            IssueFormState(
                vehicleId = issue?.vehicleId ?: defaultVehicleId ?: "",
                title = issue?.title ?: "",
                status = issue?.status ?: IssueStatus.Open.label,
                priority = issue?.priority ?: IssuePriority.Normal.label,
                dateOpened = issue?.dateOpened ?: todayIso(),
                dateResolved = issue?.dateResolved ?: "",
                description = issue?.description ?: "",
            ),
        )
    }

    // The issue was already Resolved coming in (editing an already-fixed issue) vs. this save is
    // the moment it's *becoming* Resolved — only the latter is worth prompting about, since the
    // former already has whatever log entry it was going to get.
    val wasAlreadyResolved = issue?.status == IssueStatus.Resolved.label
    var pendingResolvedIssue by remember { mutableStateOf<IssueEntity?>(null) }

    FormSheetScaffold(
        title = if (issue == null) "New issue" else "Edit issue",
        onDismiss = {
            // Closing a never-saved issue orphans any photos already attached to stableId.
            if (issue == null) records.discardPhotosForOwner(PhotoOwnerType.ISSUE, stableId)
            onDismiss()
        },
        showDelete = issue != null && canDelete,
        lockedReason = lockedReason,
        deleteTitle = "Delete issue?",
        onDelete = { issue?.let { onDelete(it.id) } },
        onSave = {
            val entity = IssueEntity(
                id = stableId,
                vehicleId = form.vehicleId,
                title = form.title.trim().ifBlank { "Untitled issue" },
                status = form.status,
                priority = form.priority,
                dateOpened = form.dateOpened.ifBlank { todayIso() },
                dateResolved = form.dateResolved,
                description = form.description.trim(),
            )
            if (!wasAlreadyResolved && form.status == IssueStatus.Resolved.label) {
                pendingResolvedIssue = entity
            } else {
                onSave(entity)
            }
        },
    ) {
        stamp?.takeIf { it.isNotBlank() }?.let { UserStamp("Added by $it", modifier = Modifier.padding(bottom = 6.dp)) }
        VehicleDropdown("Vehicle", vehicles, form.vehicleId) { form = form.copy(vehicleId = it) }
        LabeledTextField("Title", form.title, { form = form.copy(title = it) })

        Text("Status", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp))
        SegmentedControl(
            options = listOf(IssueStatus.Open.label, IssueStatus.InProgress.label, IssueStatus.Resolved.label),
            selected = form.status,
            onSelect = { newStatus ->
                form = form.copy(
                    status = newStatus,
                    dateResolved = if (newStatus == IssueStatus.Resolved.label) form.dateResolved.ifBlank { todayIso() } else "",
                )
            },
        )

        Text("Priority", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 14.dp))
        SegmentedControl(
            options = listOf(IssuePriority.Normal.label, IssuePriority.SafetyCritical.label),
            selected = form.priority,
            onSelect = { form = form.copy(priority = it) },
            accentColorFor = { option -> if (option == IssuePriority.SafetyCritical.label) garageColors.alarm else null },
        )

        DateField("Date opened", form.dateOpened) { form = form.copy(dateOpened = it) }
        LabeledTextField("Description / diagnosis notes", form.description, { form = form.copy(description = it) }, singleLine = false, minLines = 3)

        PhotoGridSection(records = records, ownerType = PhotoOwnerType.ISSUE, ownerId = stableId)
    }

    // A plain AlertDialog rather than the shared ConfirmDialog — that component always fires
    // its onDismiss right after onConfirm (harmless when onDismiss is just "close the dialog",
    // which is all its other callers use it for), but here the two outcomes are genuinely
    // different real actions (save-only vs. save-and-open-a-log), so onConfirm firing onDismiss
    // too would save twice.
    pendingResolvedIssue?.let { resolved ->
        AlertDialog(
            onDismissRequest = { onSave(resolved); pendingResolvedIssue = null },
            title = { Text("Log how this was fixed?") },
            text = { Text("\"${resolved.title}\" is being marked resolved. Log the repair that fixed it?") },
            confirmButton = {
                TextButton(onClick = { onResolvedWithLog(resolved); pendingResolvedIssue = null }) {
                    Text("Log it", color = garageColors.ok)
                }
            },
            dismissButton = {
                TextButton(onClick = { onSave(resolved); pendingResolvedIssue = null }) { Text("Just save") }
            },
        )
    }
}
