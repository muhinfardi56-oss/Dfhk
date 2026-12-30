package com.example.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.MemoryCategory
import com.example.data.MemoryNote

@Composable
fun MemoryEditorDialog(
    existingMemory: MemoryNote?,
    onDismiss: () -> Unit,
    onSave: (content: String, category: MemoryCategory, pinned: Boolean) -> Unit,
) {
    var content by remember(existingMemory) { mutableStateOf(existingMemory?.content.orEmpty()) }
    var category by remember(existingMemory) { mutableStateOf(existingMemory?.parsedCategory ?: MemoryCategory.FACT) }
    var pinned by remember(existingMemory) { mutableStateOf(existingMemory?.pinned ?: false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existingMemory == null) "New Memory" else "Edit Memory",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = content,
                    onValueChange = { if (it.length <= 300) content = it },
                    label = { Text("What should Aura remember?") },
                    placeholder = { Text("e.g. I work 9–5 and prefer concise Bangla replies") },
                    minLines = 3,
                    maxLines = 4,
                    supportingText = { Text("${content.length}/300") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("memory_content_input"),
                )
                Text(
                    text = "Category",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(cat.label) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pin memory",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "Prioritize in every AI response",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = pinned,
                        onCheckedChange = { pinned = it },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(content.trim(), category, pinned) },
                enabled = content.trim().isNotEmpty(),
                modifier = Modifier.testTag("save_memory_button"),
            ) {
                Text(if (existingMemory == null) "Save" else "Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
