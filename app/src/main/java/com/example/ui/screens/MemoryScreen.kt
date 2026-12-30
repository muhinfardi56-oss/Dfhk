package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DataState
import com.example.data.MemoryCategory
import com.example.data.MemoryNote
import com.example.ui.components.ErrorBanner
import com.example.ui.components.IllustratedEmptyState
import com.example.ui.components.MemoryEditorDialog

@Composable
fun MemoryScreen(
    memoriesState: DataState<List<MemoryNote>>,
    onAddMemory: (String, MemoryCategory, Boolean) -> Unit,
    onUpdateMemory: (String, String, MemoryCategory, Boolean) -> Unit,
    onTogglePin: (MemoryNote) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onBackToAgent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBackToAgent)

    var selectedCategory by remember { mutableStateOf<MemoryCategory?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingMemory by remember { mutableStateOf<MemoryNote?>(null) }

    val allMemories = (memoriesState as? DataState.Success)?.data.orEmpty()
    val filteredMemories = remember(allMemories, selectedCategory) {
        if (selectedCategory == null) allMemories
        else allMemories.filter { it.parsedCategory == selectedCategory }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Header
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                tonalElevation = 1.dp,
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text(
                        text = stringResource(R.string.memory_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "${allMemories.size} saved • ${allMemories.count { it.pinned }} pinned",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Context Banner
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.memory_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            // Category Filters
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("All") },
                )
                MemoryCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        label = { Text(cat.label) },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            when (memoriesState) {
                is DataState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is DataState.Error -> {
                    ErrorBanner(
                        message = memoriesState.message,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                is DataState.Success -> {
                    if (filteredMemories.isEmpty()) {
                        IllustratedEmptyState(
                            imageRes = R.drawable.img_empty_memory,
                            title = if (allMemories.isEmpty()) "Teach Aura what matters" else "No memories in this category",
                            subtitle = if (allMemories.isEmpty()) {
                                "Save your preferences, goals, or daily routines so your assistant truly knows you."
                            } else {
                                "Switch category filters or add a new memory."
                            },
                            action = if (allMemories.isEmpty()) {
                                {
                                    Button(onClick = { showCreateDialog = true }) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.add_memory))
                                    }
                                }
                            } else null,
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(filteredMemories, key = { it.id }) { memory ->
                                MemoryCard(
                                    memory = memory,
                                    onEdit = { editingMemory = memory },
                                    onTogglePin = { onTogglePin(memory) },
                                    onDelete = { onDeleteMemory(memory.id) },
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showCreateDialog = true },
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("add_memory_fab"),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.add_memory))
        }
    }

    if (showCreateDialog) {
        MemoryEditorDialog(
            existingMemory = null,
            onDismiss = { showCreateDialog = false },
            onSave = { content, category, pinned ->
                onAddMemory(content, category, pinned)
                showCreateDialog = false
            },
        )
    }

    editingMemory?.let { memory ->
        MemoryEditorDialog(
            existingMemory = memory,
            onDismiss = { editingMemory = null },
            onSave = { content, category, pinned ->
                onUpdateMemory(memory.id, content, category, pinned)
                editingMemory = null
            },
        )
    }
}

@Composable
private fun MemoryCard(
    memory: MemoryNote,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable { onEdit() }
            .testTag("memory_item_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = 1.dp,
            color = if (memory.pinned) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
        tonalElevation = if (memory.pinned) 2.dp else 1.dp,
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (memory.pinned) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                    ) {
                        Text(
                            text = memory.parsedCategory.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (memory.pinned) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = memory.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = onTogglePin) {
                    Icon(
                        imageVector = if (memory.pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (memory.pinned) "Unpin memory" else "Pin memory",
                        tint = if (memory.pinned) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete memory",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
