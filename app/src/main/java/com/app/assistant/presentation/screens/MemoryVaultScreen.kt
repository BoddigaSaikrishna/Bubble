package com.app.assistant.presentation.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.app.assistant.domain.MemoryFact
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblySecondaryButton
import com.app.assistant.presentation.components.BubblySectionHeader
import com.app.assistant.presentation.components.BubblyStatusPill
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors
import com.app.assistant.repository.LocalMemoryRepository
import com.app.assistant.viewmodel.MemoryViewModel

/**
 * Local encrypted memory, saved reminders/tasks, and frequent command usage management screen.
 * Allows owners to inspect, add, edit, and delete all locally persisted personalization data.
 */
@Composable
fun MemoryVaultScreen(
    memoryViewModel: MemoryViewModel,
    onBack: () -> Unit
) {
    val memories by memoryViewModel.memories.collectAsState()
    val reminders by memoryViewModel.reminders.collectAsState()
    val topCommands by memoryViewModel.topCommands.collectAsState()
    val statusMessage by memoryViewModel.statusMessage.collectAsState()
    val errorMessage by memoryViewModel.errorMessage.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0=Memories, 1=Reminders, 2=Frequent
    var searchQuery by remember { mutableStateOf("") }
    var editingMemory by remember { mutableStateOf<MemoryFact?>(null) }
    var showAddMemory by remember { mutableStateOf(false) }
    var showAddReminder by remember { mutableStateOf(false) }
    var showClearMemoriesConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        memoryViewModel.refreshAll()
    }

    val filteredMemories = remember(memories, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) memories else memories.filter {
            it.key.lowercase().contains(q) ||
                it.value.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }

    BubblyBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            BubblyTopBar(
                title = "Memory & Reminders",
                subtitle = "AES-256-GCM Encrypted Local Storage",
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Memories (${memories.size})", "Reminders (${reminders.size})", "Top Used").forEachIndexed { idx, label ->
                        FilterChip(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            label = { Text(label, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = BubblyColors.ElectricBlue.copy(alpha = 0.25f),
                                selectedLabelColor = BubblyColors.NeonCyan
                            )
                        )
                    }
                }

                statusMessage?.let { msg ->
                    BubblyGlassCard(accentColor = BubblyColors.EmeraldSuccess) {
                        Text(text = msg, style = MaterialTheme.typography.bodySmall, color = BubblyColors.EmeraldSuccess)
                    }
                }
                errorMessage?.let { err ->
                    BubblyGlassCard(accentColor = BubblyColors.CrimsonAlert) {
                        Text(text = err, style = MaterialTheme.typography.bodySmall, color = BubblyColors.CrimsonAlert)
                    }
                }

                when (selectedTab) {
                    0 -> {
                        BubblyGlassCard(accentColor = BubblyColors.ElectricBlue) {
                            BubblySectionHeader(
                                title = "Encrypted Personal Memory",
                                subtitle = "Excluded from cloud backup · Only PREFERENCE entries may inform chat context",
                                icon = Icons.Default.Psychology
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text("Search memories") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BubblyColors.NeonCyan,
                                    unfocusedBorderColor = BubblyColors.GlassBorder
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BubblyPrimaryButton(
                                    text = "Add Memory",
                                    icon = Icons.Default.Add,
                                    onClick = { showAddMemory = true },
                                    modifier = Modifier.weight(1f)
                                )
                                if (memories.isNotEmpty()) {
                                    BubblySecondaryButton(
                                        text = "Clear All",
                                        icon = Icons.Default.Delete,
                                        accentColor = BubblyColors.CrimsonAlert,
                                        onClick = { showClearMemoriesConfirm = true }
                                    )
                                }
                            }
                        }

                        if (filteredMemories.isEmpty()) {
                            BubblyGlassCard(accentColor = BubblyColors.GlassBorder) {
                                Text(
                                    text = if (memories.isEmpty()) {
                                        "No saved memories yet. Say \"Remember that I prefer dark mode\" or tap Add Memory."
                                    } else {
                                        "No memories match \"$searchQuery\"."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BubblyColors.TextSecondary
                                )
                            }
                        } else {
                            filteredMemories.forEach { fact ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = BubblyColors.DeepCard,
                                    border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.6f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = fact.key,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = BubblyColors.TextPrimary
                                                )
                                                BubblyStatusPill(
                                                    text = fact.category,
                                                    color = if (fact.category == LocalMemoryRepository.CATEGORY_PREFERENCE) {
                                                        BubblyColors.NeonCyan
                                                    } else {
                                                        BubblyColors.SoftLavender
                                                    },
                                                    icon = Icons.Default.Lock
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = fact.value,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = BubblyColors.TextSecondary
                                            )
                                        }
                                        IconButton(onClick = { editingMemory = fact }) {
                                            Icon(Icons.Default.Edit, contentDescription = "Edit", tint = BubblyColors.NeonCyan)
                                        }
                                        IconButton(onClick = { memoryViewModel.deleteMemory(fact.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = BubblyColors.CrimsonAlert)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        BubblyGlassCard(accentColor = BubblyColors.HyperViolet) {
                            BubblySectionHeader(
                                title = "Saved Reminders & Tasks",
                                subtitle = "Stored encrypted locally alongside Android Clock reminders",
                                icon = Icons.Default.Alarm
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                BubblyPrimaryButton(
                                    text = "Add Reminder",
                                    icon = Icons.Default.Add,
                                    onClick = { showAddReminder = true },
                                    modifier = Modifier.weight(1f)
                                )
                                if (reminders.any { it.isCompleted }) {
                                    BubblySecondaryButton(
                                        text = "Clear Done",
                                        icon = Icons.Default.Delete,
                                        accentColor = BubblyColors.AmberWarning,
                                        onClick = { memoryViewModel.clearCompletedReminders() }
                                    )
                                }
                            }
                        }

                        if (reminders.isEmpty()) {
                            BubblyGlassCard(accentColor = BubblyColors.GlassBorder) {
                                Text(
                                    text = "No saved reminders yet. Say \"Remind me to study at 8 PM\" or tap Add Reminder.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BubblyColors.TextSecondary
                                )
                            }
                        } else {
                            reminders.forEach { item ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = BubblyColors.DeepCard,
                                    border = BorderStroke(1.dp, BubblyColors.GlassBorder.copy(alpha = 0.6f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = item.isCompleted,
                                            onCheckedChange = { checked -> memoryViewModel.toggleReminder(item.id, checked) },
                                            colors = CheckboxDefaults.colors(checkedColor = BubblyColors.EmeraldSuccess)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.title,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    textDecoration = if (item.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                                                ),
                                                color = if (item.isCompleted) BubblyColors.TextMuted else BubblyColors.TextPrimary
                                            )
                                            Text(
                                                text = item.displayTime,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = BubblyColors.NeonCyan
                                            )
                                        }
                                        IconButton(onClick = { memoryViewModel.deleteReminder(item.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = BubblyColors.CrimsonAlert)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        BubblyGlassCard(accentColor = BubblyColors.NeonCyan) {
                            BubblySectionHeader(
                                title = "Frequent Commands",
                                subtitle = "Tracks action type counts only — never raw transcripts or contacts",
                                icon = Icons.Default.BarChart
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            if (topCommands.isEmpty()) {
                                Text(
                                    text = "No command usage recorded yet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = BubblyColors.TextSecondary
                                )
                            } else {
                                topCommands.forEach { stat ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = stat.actionType.replace("_", " "),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = BubblyColors.TextPrimary
                                        )
                                        BubblyStatusPill(
                                            text = "${stat.usageCount}x",
                                            color = BubblyColors.ElectricBlue
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                BubblySecondaryButton(
                                    text = "Reset Usage Stats",
                                    icon = Icons.Default.Delete,
                                    accentColor = BubblyColors.CrimsonAlert,
                                    onClick = { memoryViewModel.clearCommandStats() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showAddMemory || editingMemory != null) {
        MemoryEditorDialog(
            existing = editingMemory,
            onDismiss = {
                showAddMemory = false
                editingMemory = null
            },
            onSave = { key, value, category ->
                val target = editingMemory
                if (target != null) {
                    memoryViewModel.updateMemory(target.id, key, value, category)
                } else {
                    memoryViewModel.addMemory(key, value, category)
                }
                showAddMemory = false
                editingMemory = null
            }
        )
    }

    if (showAddReminder) {
        ReminderEditorDialog(
            onDismiss = { showAddReminder = false },
            onSave = { title, displayTime ->
                memoryViewModel.addReminder(title, displayTime)
                showAddReminder = false
            }
        )
    }

    if (showClearMemoriesConfirm) {
        AlertDialog(
            onDismissRequest = { showClearMemoriesConfirm = false },
            title = { Text("Clear All Memories") },
            text = { Text("Permanently delete every encrypted memory entry stored on this device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearMemoriesConfirm = false
                        memoryViewModel.clearAllMemories()
                    }
                ) {
                    Text("Delete All", color = BubblyColors.CrimsonAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearMemoriesConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun MemoryEditorDialog(
    existing: MemoryFact?,
    onDismiss: () -> Unit,
    onSave: (key: String, value: String, category: String) -> Unit
) {
    var key by remember(existing) { mutableStateOf(existing?.key.orEmpty()) }
    var value by remember(existing) { mutableStateOf(existing?.value.orEmpty()) }
    var category by remember(existing) { mutableStateOf(existing?.category ?: LocalMemoryRepository.CATEGORY_PREFERENCE) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Encrypted Memory" else "Edit Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("Label (e.g., Favorite Music)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Value") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LocalMemoryRepository.ALLOWED_CATEGORIES.take(3).forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.take(4)) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = value.isNotBlank(),
                onClick = { onSave(key, value, category) }
            ) {
                Text("Save", color = BubblyColors.NeonCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ReminderEditorDialog(
    onDismiss: () -> Unit,
    onSave: (title: String, displayTime: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var displayTime by remember { mutableStateOf("Today, 8:00 PM") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Local Reminder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task / Reminder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = displayTime,
                    onValueChange = { displayTime = it },
                    label = { Text("When") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onSave(title, displayTime) }
            ) {
                Text("Save", color = BubblyColors.NeonCyan)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
