package com.app.assistant.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.app.assistant.model.Group
import com.app.assistant.presentation.components.BubblyBackground
import com.app.assistant.presentation.components.BubblyGlassCard
import com.app.assistant.presentation.components.BubblyPrimaryButton
import com.app.assistant.presentation.components.BubblyTopBar
import com.app.assistant.presentation.theme.BubblyColors

/**
 * Searchable conversation history screen backed by Room + Keystore AES-256-GCM encrypted messages.
 */
@Composable
fun ConversationHistoryScreen(
    groups: List<Group>,
    isDeleting: Boolean,
    onSelectGroup: (Long) -> Unit,
    onDeleteGroup: (Long) -> Unit,
    onStartNewChat: () -> Unit,
    onClearCurrentChat: () -> Unit,
    onSearchBodies: (suspend (String) -> Set<Long>)? = null,
    onBack: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var groupPendingDelete by remember { mutableStateOf<Group?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var bodyMatchIds by remember { mutableStateOf<Set<Long>?>(null) }
    var isSearchingBodies by remember { mutableStateOf(false) }

    LaunchedEffect(searchQuery, groups, onSearchBodies) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty() || onSearchBodies == null) {
            bodyMatchIds = null
            isSearchingBodies = false
            return@LaunchedEffect
        }
        isSearchingBodies = true
        delay(250)
        bodyMatchIds = try {
            onSearchBodies(trimmed)
        } catch (_: Exception) {
            null
        } finally {
            isSearchingBodies = false
        }
    }

    val filteredGroups = remember(groups, searchQuery, bodyMatchIds) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            groups
        } else {
            val matches = bodyMatchIds
            groups.filter { group ->
                group.title.contains(trimmed, ignoreCase = true) ||
                    (matches != null && group.groupId in matches)
            }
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
                title = "Conversation History",
                subtitle = "${groups.size} encrypted thread(s)",
                onBack = onBack,
                actions = {
                    if (groups.isNotEmpty()) {
                        IconButton(onClick = { showClearDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = "Clear active conversation",
                                tint = BubblyColors.CrimsonAlert
                            )
                        }
                    }
                }
            )

            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                if (isDeleting) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        color = BubblyColors.NeonCyan
                    )
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search encrypted titles & messages...") },
                    supportingText = if (isSearchingBodies) {
                        { Text("Searching encrypted threads in memory...", color = BubblyColors.NeonCyan) }
                    } else null,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = BubblyColors.NeonCyan
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BubblyColors.NeonCyan,
                        unfocusedBorderColor = BubblyColors.GlassBorder,
                        focusedContainerColor = BubblyColors.DeepCard,
                        unfocusedContainerColor = BubblyColors.DeepCard
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                BubblyPrimaryButton(
                    text = "Start New Conversation",
                    icon = Icons.Default.AddComment,
                    onClick = onStartNewChat,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(14.dp))

                if (filteredGroups.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.ChatBubbleOutline,
                                contentDescription = null,
                                tint = BubblyColors.TextMuted,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = if (groups.isEmpty()) "No saved conversations yet" else "No conversations match \"$searchQuery\"",
                                style = MaterialTheme.typography.titleMedium,
                                color = BubblyColors.TextSecondary
                            )
                            Text(
                                text = "All BUBBLY threads are encrypted with AES-256-GCM on this device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = BubblyColors.TextMuted
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(filteredGroups, key = { it.groupId }) { group ->
                            BubblyGlassCard(
                                onClick = { onSelectGroup(group.groupId) },
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ChatBubbleOutline,
                                        contentDescription = null,
                                        tint = BubblyColors.NeonCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = group.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = BubblyColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "AES-256 encrypted thread · Tap to resume",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = BubblyColors.TextMuted
                                        )
                                    }
                                    IconButton(
                                        enabled = !isDeleting,
                                        onClick = { groupPendingDelete = group }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Delete conversation",
                                            tint = BubblyColors.CrimsonAlert
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    groupPendingDelete?.let { group ->
        AlertDialog(
            onDismissRequest = { groupPendingDelete = null },
            title = { Text("Delete Conversation") },
            text = { Text("Permanently delete \"${group.title}\" and any encrypted attachments?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteGroup(group.groupId)
                        groupPendingDelete = null
                    }
                ) {
                    Text("Delete", color = BubblyColors.CrimsonAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { groupPendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear Active Conversation") },
            text = { Text("Remove all messages and encrypted files from the active thread?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClearCurrentChat()
                    }
                ) {
                    Text("Clear", color = BubblyColors.CrimsonAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
