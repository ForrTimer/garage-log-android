package com.garagelog.app.ui.log

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garagelog.app.data.entity.LogCategory
import com.garagelog.app.data.entity.LogEntryEntity
import com.garagelog.app.ui.GarageLogUiState
import com.garagelog.app.ui.components.ChipFilterRow
import com.garagelog.app.ui.components.EmptyState
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.components.PillBadge
import com.garagelog.app.ui.components.PillTone
import com.garagelog.app.ui.components.SearchField
import com.garagelog.app.ui.components.SwipeToDeleteRow
import com.garagelog.app.ui.components.UserStamp
import com.garagelog.app.ui.theme.GarageDimens
import com.garagelog.app.util.formatDate
import com.garagelog.app.util.formatMiles
import com.garagelog.app.util.formatMoney

// Log entries are always things already done, not open problems — Repair shouldn't wear the
// same alarm red as an overdue/open issue. Upgrade gets its own blue so it reads as its own kind
// of entry rather than reusing the neutral "upcoming" gray.
private fun categoryTone(category: String): PillTone = when (category) {
    LogCategory.Routine.name -> PillTone.Resolved
    LogCategory.Repair.name -> PillTone.Neutral
    LogCategory.Upgrade.name -> PillTone.Info
    else -> PillTone.Progress
}

@Composable
fun LogScreen(
    uiState: GarageLogUiState,
    onItemClick: (LogEntryEntity) -> Unit,
    onDelete: (LogEntryEntity) -> Unit,
    canDelete: (LogEntryEntity) -> Boolean = { true },
    // "Added by" stamps on rows: only in a shared garage (Access.showsStamps).
    showStamps: Boolean = false,
) {
    var categoryFilter by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val logs = uiState.logsFor(uiState.activeVehicleId)
        .filter { categoryFilter == null || it.category == categoryFilter }
        // Fuel/Mileage entries are logged for the Trends charts, not for browsing here — showing
        // them by default would bury the maintenance history under routine fill-ups and odometer
        // bumps. Selecting their chip explicitly still reveals them, same as any other category.
        .filter {
            categoryFilter != null ||
                (it.category != LogCategory.Fuel.name && it.category != LogCategory.Mileage.name)
        }
        .filter { entry ->
            query.isBlank() ||
                entry.task.contains(query, ignoreCase = true) ||
                entry.parts.contains(query, ignoreCase = true) ||
                entry.notes.contains(query, ignoreCase = true)
        }
        // Unfinished jobs first, so the one waiting to be finished is easy to find.
        .sortedWith(compareByDescending<LogEntryEntity> { it.inProgress }.thenByDescending { it.date })

    LazyColumn(contentPadding = GarageDimens.listContentPaddingWithFab) {
        item {
            SearchField(query, onQueryChange = { query = it }, placeholder = "Search log entries…")
            ChipFilterRow(
                options = LogCategory.entries.map { it.name },
                selected = categoryFilter,
                onSelect = { categoryFilter = it },
            )
        }
        item {
            GarageCard(modifier = Modifier.padding(top = 12.dp)) {
                if (logs.isEmpty()) {
                    EmptyState(
                        when {
                            query.isNotBlank() -> "No entries match \"$query\"."
                            categoryFilter != null -> "No $categoryFilter entries."
                            else -> "No maintenance entries yet. Tap + to log a service."
                        },
                        icon = Icons.Filled.Receipt,
                    )
                } else {
                    logs.forEachIndexed { index, entry ->
                        LogRow(entry, uiState, onClick = { onItemClick(entry) }, onDelete = { onDelete(entry) }, deletable = canDelete(entry), showStamp = showStamps)
                        if (index != logs.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun LogRow(entry: LogEntryEntity, uiState: GarageLogUiState, onClick: () -> Unit, onDelete: () -> Unit, deletable: Boolean, showStamp: Boolean) {
    SwipeToDeleteRow(deleteTitle = "Delete this log entry?", onDelete = onDelete, enabled = deletable) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 11.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(entry.task, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (entry.inProgress) {
                        PillBadge(text = "In progress", tone = PillTone.Progress, modifier = Modifier.padding(end = 6.dp))
                    }
                    PillBadge(text = entry.category, tone = categoryTone(entry.category))
                }
                val subtitleParts = buildList {
                    if (uiState.activeVehicleId == null) add(uiState.vehicleName(entry.vehicleId))
                    add(formatDate(entry.date))
                    add(formatMiles(entry.mileage))
                    if (entry.cost != null) add(formatMoney(entry.cost))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        subtitleParts.joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (showStamp) UserStamp(entry.createdByName, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}
