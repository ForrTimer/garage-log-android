package com.garagelog.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.garagelog.app.data.entity.VehicleEntity
import com.garagelog.app.ui.theme.GarageCardShape
import com.garagelog.app.ui.theme.GarageChipShape
import com.garagelog.app.ui.theme.GaragePillShape
import com.garagelog.app.ui.theme.garageColors
import com.garagelog.app.ui.theme.garageSwitchColors
import kotlinx.coroutines.launch

@Composable
fun VehiclePickerRow(vehicles: List<VehicleEntity>, activeVehicleId: String?, onSelect: (String?) -> Unit) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
    ) {
        item { SelectableChip(text = "All", selected = activeVehicleId == null, onClick = { onSelect(null) }) }
        items(vehicles, key = { it.id }) { v ->
            SelectableChip(text = v.name, selected = v.id == activeVehicleId, onClick = { onSelect(v.id) })
        }
    }
}

/** A horizontally scrolling "All" + one-of-[options] chip row, e.g. category/status filters. */
@Composable
fun ChipFilterRow(options: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
        item { SelectableChip(text = "All", selected = selected == null, onClick = { onSelect(null) }) }
        items(options) { option ->
            SelectableChip(text = option, selected = option == selected, onClick = { onSelect(option) })
        }
    }
}

@Composable
private fun SelectableChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = GarageChipShape,
        color = if (selected) colors.primary else colors.surfaceVariant,
        contentColor = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outline),
        modifier = Modifier.tappable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier.defaultMinSize(minHeight = 40.dp).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}

enum class PillTone { Open, Progress, Resolved, Upcoming, Info, Neutral }

@Composable
private fun PillTone.color(): Color = when (this) {
    PillTone.Open -> garageColors.alarmText
    PillTone.Progress -> garageColors.warn
    PillTone.Resolved -> garageColors.ok
    PillTone.Upcoming -> MaterialTheme.colorScheme.onSurfaceVariant
    PillTone.Info -> garageColors.info
    PillTone.Neutral -> garageColors.textMuted
}

@Composable
fun PillBadge(text: String, tone: PillTone, modifier: Modifier = Modifier) {
    val color = tone.color()
    Surface(
        shape = GaragePillShape,
        color = color.copy(alpha = garageColors.pillTintAlpha),
        contentColor = color,
        modifier = modifier,
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
        )
    }
}

/** Who added a log or issue ("E.Forr"), as a small tag on its row and in its form. Blank shows nothing. */
@Composable
fun UserStamp(name: String, modifier: Modifier = Modifier) {
    if (name.isBlank()) return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        Icon(Icons.Filled.Person, contentDescription = "Added by", tint = garageColors.textMuted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(3.dp))
        Text(name, style = MaterialTheme.typography.labelMedium, color = garageColors.textMuted)
    }
}

/**
 * [accentColor], when set, draws a colored leading bar down the card's left edge — a quiet
 * "this needs your attention" cue that doesn't depend on the reader parsing a pill's color.
 */
@Composable
fun GarageCard(modifier: Modifier = Modifier, accentColor: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = GarageCardShape,
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            if (accentColor != null) {
                Box(modifier = Modifier.fillMaxHeight().width(4.dp).background(accentColor))
            }
            Column(modifier = Modifier.padding(20.dp).weight(1f), content = content)
        }
    }
}

@Composable
fun StatGrid(stats: List<Pair<String, String>>, onItemClick: ((Int) -> Unit)? = null) {
    if (onItemClick != null) {
        // Each stat reads as its own tappable tile, so they need identical, symmetric spacing on
        // every side — a shared divider between plain-text columns (below) would sit at an
        // inconsistent distance from each tile's box edge.
        //
        // Past three tiles a single row squeezes six-figure odometer values onto two lines, so
        // they wrap into rows of two instead of getting narrower.
        val perRow = if (stats.size > 3) 2 else stats.size
        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            stats.chunked(perRow).forEachIndexed { rowIndex, rowStats ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = if (rowIndex == 0) 0.dp else 8.dp),
                ) {
                    rowStats.forEachIndexed { columnIndex, (value, label) ->
                        val index = rowIndex * perRow + columnIndex
                        Column(
                            modifier = Modifier.weight(1f)
                                .clip(GarageChipShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = garageColors.pillTintAlpha))
                                .tappable { onItemClick(index) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(label, style = MaterialTheme.typography.bodySmall, color = garageColors.textMuted)
                        }
                    }
                    // Keeps a trailing odd tile the same width as the ones above it.
                    repeat(perRow - rowStats.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    } else {
        // Same wrap rule as the tappable variant above: past three, four columns are too narrow
        // for a money value and it breaks mid-number ("$1,255" / ".36").
        val perRow = if (stats.size > 3) 2 else stats.size
        Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            stats.chunked(perRow).forEachIndexed { rowIndex, rowStats ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(top = if (rowIndex == 0) 0.dp else 12.dp),
                ) {
                    rowStats.forEachIndexed { index, (value, label) ->
                        if (index != 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(1.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant),
                            )
                        }
                        Column(modifier = Modifier.weight(1f).padding(horizontal = if (index == 0) 0.dp else 14.dp)) {
                            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(label, style = MaterialTheme.typography.bodySmall, color = garageColors.textMuted)
                        }
                    }
                    repeat(perRow - rowStats.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = garageColors.textMuted,
        modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
    )
}

@Composable
fun EmptyState(text: String, icon: ImageVector? = null) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth().padding(vertical = 30.dp, horizontal = 10.dp),
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = garageColors.textMuted.copy(alpha = 0.5f),
                modifier = Modifier.size(40.dp).padding(bottom = 10.dp),
            )
        }
        Text(
            text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "Delete",
    confirmColor: Color = garageColors.alarmText,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(touch = Touch.Delete, onClick = {
                onConfirm()
                onDismiss()
            }) { Text(confirmLabel, color = confirmColor) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * Swipe-left-to-delete for a list row — reveals a red trash affordance, then gates the actual
 * delete behind the same [ConfirmDialog] every other destructive action in the app uses (rather
 * than an instant swipe-delete + undo-snackbar, a different paradigm this app doesn't use
 * elsewhere). A completed swipe opens the dialog; canceling resets the row back into view, only
 * confirming actually removes it. (confirmValueChange-as-veto is deprecated in this Material3
 * version and no longer reliably prevents the row settling into the swiped state, hence driving
 * this off currentValue + an explicit reset instead.)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToDeleteRow(
    deleteTitle: String = "Delete this entry?",
    onDelete: () -> Unit,
    // False = a plain row: this person may not delete it (shared-garage permissions).
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    var showConfirm by remember { mutableStateOf(false) }
    val dismissState = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) showConfirm = true
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(garageColors.alarmText.copy(alpha = 0.16f))
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete", tint = garageColors.alarmText)
            }
        },
    ) {
        // SwipeToDismissBox only hides backgroundContent behind whatever the foreground
        // actually paints — it isn't clipped by swipe progress. Row content here (Text/PillBadge)
        // doesn't fill its own bounds opaquely, so without this the delete icon bled through at
        // rest everywhere the row itself was "empty" space, not just while mid-swipe.
        Box(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) { content() }
    }

    if (showConfirm) {
        ConfirmDialog(
            title = deleteTitle,
            message = "This can't be undone.",
            onConfirm = {
                onDelete()
                showConfirm = false
            },
            onDismiss = {
                showConfirm = false
                scope.launch { dismissState.reset() }
            },
        )
    }
}

/**
 * A small filled color-box "button" for a secondary tap action (Edit, Update mileage, etc.) —
 * replaces plain underlined text so it's unambiguous that the label is tappable.
 */
@Composable
fun ActionLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary) {
    Surface(
        shape = GarageChipShape,
        color = tint.copy(alpha = garageColors.pillTintAlpha),
        contentColor = tint,
        modifier = modifier.tappable(onClick = onClick),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    // Lets one specific option (e.g. "Safety-critical") escalate past the normal
    // primary-fill selected look, without changing every other SegmentedControl in the app.
    // Return null for an option to keep the default styling.
    accentColorFor: (@Composable (String) -> Color?)? = null,
) {
    val colors = MaterialTheme.colorScheme
    // horizontalScroll is a no-op once every chip already fits — only kicks in for a longer
    // option list (e.g. the Log form's category picker) that would otherwise overflow/wrap badly.
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val accent = accentColorFor?.invoke(option)
            val fillColor = if (isSelected) (accent ?: colors.primary) else colors.surfaceVariant
            val textColor = if (isSelected) (if (accent != null) Color.White else colors.onPrimary) else colors.onSurfaceVariant
            Surface(
                shape = GarageChipShape,
                color = fillColor,
                contentColor = textColor,
                border = BorderStroke(1.dp, if (isSelected) fillColor else colors.outline),
                modifier = Modifier.tappable { onSelect(option) },
            ) {
                Box(
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(option, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun SearchField(query: String, onQueryChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear search") }
            }
        },
        singleLine = true,
        modifier = modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
    )
}

/** One on/off setting: the whole row is the switch, and reads as one to TalkBack. */
@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, modifier: Modifier = Modifier, onCheckedChange: (Boolean) -> Unit) {
    val feedback = rememberTouchFeedback()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch) { feedback(if (it) Touch.On else Touch.Off); onCheckedChange(it) }
            .padding(vertical = 8.dp),
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, colors = garageSwitchColors())
    }
}

@Composable
fun CheckboxRow(label: String, checked: Boolean, modifier: Modifier = Modifier, onCheckedChange: (Boolean) -> Unit) {
    val feedback = rememberTouchFeedback()
    // The whole row is the touch target, label included, and reads as one checkbox to TalkBack.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox) { feedback(if (it) Touch.On else Touch.Off); onCheckedChange(it) }
            .padding(vertical = 2.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.minimumInteractiveComponentSize())
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
