package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class LanguageMode(val label: String, val subtitle: String) {
    AUTO("Auto", "Match my language (EN / বাংলা / Banglish)"),
    ENGLISH("English", "Always reply in clear English"),
    BENGALI("বাংলা", "সব সময় বাংলায় উত্তর দাও"),
    BANGLISH("Banglish", "Natural Bangla in English letters");

    companion object {
        fun safeValueOf(raw: String?): LanguageMode =
            entries.firstOrNull { it.name == raw } ?: AUTO
    }
}

enum class ToneMode(val label: String, val description: String) {
    WARM("Warm", "Friendly, empathetic & supportive"),
    CONCISE("Concise", "Direct, brief & action-focused"),
    EXECUTIVE("Executive", "Structured, polished & strategic"),
    CREATIVE("Creative", "Expressive, inspiring & vivid");

    companion object {
        fun safeValueOf(raw: String?): ToneMode =
            entries.firstOrNull { it.name == raw } ?: WARM
    }
}

enum class TaskPriority(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low");

    companion object {
        fun safeValueOf(raw: String?): TaskPriority =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

enum class MemoryCategory(val label: String) {
    PREFERENCE("Preference"),
    GOAL("Goal"),
    FACT("Fact"),
    ROUTINE("Routine"),
    CONTACT("Contact");

    companion object {
        fun safeValueOf(raw: String?): MemoryCategory =
            entries.firstOrNull { it.name == raw } ?: FACT
    }
}

@Keep
@IgnoreExtraProperties
data class AgentProfile(
    @DocumentId val id: String = "settings",
    val userId: String = "",
    val agentName: String = "Aura",
    val languageMode: String = LanguageMode.AUTO.name,
    val toneMode: String = ToneMode.WARM.name,
    val customBio: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedLanguageMode: LanguageMode get() = LanguageMode.safeValueOf(languageMode)
    val parsedToneMode: ToneMode get() = ToneMode.safeValueOf(toneMode)
}

@Keep
@IgnoreExtraProperties
data class Conversation(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New conversation",
    val lastMessagePreview: String = "",
    val messageCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "user",
    val text: String = "",
    val hasImage: Boolean = false,
    val suggestedTaskTitle: String? = null,
    val suggestedTaskDue: String? = null,
    val suggestedTaskPriority: String? = null,
    val suggestedTaskAccepted: Boolean? = null,
    val suggestedMemoryText: String? = null,
    val suggestedMemoryCategory: String? = null,
    val suggestedMemoryAccepted: Boolean? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
) {
    val fromUser: Boolean get() = role == "user"
    val parsedTaskPriority: TaskPriority get() = TaskPriority.safeValueOf(suggestedTaskPriority)
    val parsedMemoryCategory: MemoryCategory get() = MemoryCategory.safeValueOf(suggestedMemoryCategory)
}

@Keep
@IgnoreExtraProperties
data class TaskItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val notes: String? = null,
    val dueLabel: String? = null,
    val priority: String = TaskPriority.MEDIUM.name,
    val completed: Boolean = false,
    val category: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedPriority: TaskPriority get() = TaskPriority.safeValueOf(priority)
}

@Keep
@IgnoreExtraProperties
data class MemoryNote(
    @DocumentId val id: String = "",
    val userId: String = "",
    val content: String = "",
    val category: String = MemoryCategory.FACT.name,
    val pinned: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    val parsedCategory: MemoryCategory get() = MemoryCategory.safeValueOf(category)
}

data class AgentActionSuggestion(
    val taskTitle: String? = null,
    val taskDue: String? = null,
    val taskPriority: TaskPriority = TaskPriority.MEDIUM,
    val memoryText: String? = null,
    val memoryCategory: MemoryCategory = MemoryCategory.FACT,
)

data class ParsedQuickTask(
    val title: String,
    val dueLabel: String? = null,
    val priority: TaskPriority = TaskPriority.MEDIUM,
    val category: String? = null,
)

sealed interface DataState<out T> {
    data object Loading : DataState<Nothing>
    data class Success<T>(val data: T) : DataState<T>
    data class Error(val message: String) : DataState<Nothing>
}
