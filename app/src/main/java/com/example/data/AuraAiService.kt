package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AuraAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

class AuraAiService {

    private val actionSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "hasTask" to Schema.boolean(description = "True only if the user explicitly asked to remind, schedule, or add a task."),
                "taskTitle" to Schema.string(description = "Concise actionable task title (under 100 chars)", nullable = true),
                "taskDue" to Schema.string(description = "Short human-readable time/date label such as 'Tomorrow 9:00 AM' or 'Tonight'", nullable = true),
                "taskPriority" to Schema.enumeration(
                    values = listOf("LOW", "MEDIUM", "HIGH"),
                    description = "Task urgency level"
                ),
                "hasMemory" to Schema.boolean(description = "True only if the user shared a durable personal preference, fact, goal, routine, or contact worth remembering."),
                "memoryText" to Schema.string(description = "Short third-person memory note (under 200 chars)", nullable = true),
                "memoryCategory" to Schema.enumeration(
                    values = listOf("PREFERENCE", "GOAL", "FACT", "ROUTINE", "CONTACT"),
                    description = "Category of the memory note"
                ),
            ),
            optionalProperties = listOf("taskTitle", "taskDue", "memoryText")
        )
    }

    private val quickTaskSchema by lazy {
        Schema.obj(
            properties = mapOf(
                "title" to Schema.string(description = "Clear concise task title under 100 characters"),
                "dueLabel" to Schema.string(description = "Short due time label if mentioned, e.g. 'Tomorrow 5 PM'", nullable = true),
                "priority" to Schema.enumeration(
                    values = listOf("LOW", "MEDIUM", "HIGH"),
                    description = "Urgency inferred from text"
                ),
                "category" to Schema.string(description = "One-word category like Work, Personal, Health, Study, Shopping", nullable = true),
            ),
            optionalProperties = listOf("dueLabel", "category")
        )
    }

    private val primaryChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackChatModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val fastActionModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = actionSchema
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val fastQuickTaskModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = quickTaskSchema
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel = primaryChatModel,
        fallback: GenerativeModel = fallbackChatModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun streamReply(
        history: List<ChatMessage>,
        userPrompt: String,
        attachedImage: Bitmap?,
        profile: AgentProfile,
        memories: List<MemoryNote>,
        pendingTasks: List<TaskItem>,
        onChunk: (String) -> Unit,
    ): String {
        val systemBrief = buildAgentContextBlock(profile, memories, pendingTasks)

        val recentHistory = mutableListOf<Content>()
        history.takeLast(12).forEach { msg ->
            if (msg.text.isNotBlank()) {
                recentHistory.add(
                    content(if (msg.fromUser) "user" else "model") {
                        text(msg.text.take(2500))
                    }
                )
            }
        }

        val currentPromptContent = content("user") {
            val composedText = if (recentHistory.isEmpty()) {
                "$systemBrief\n\nUser request:\n$userPrompt"
            } else {
                "[$systemBrief]\n\n$userPrompt"
            }
            if (attachedImage != null) {
                image(attachedImage)
            }
            text(composedText)
        }

        return runWithFallback { model ->
            val chat = model.startChat(history = recentHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(currentPromptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
            }
            val result = buffer.toString()
            if (result.isBlank()) {
                throw IllegalStateException("The AI returned an empty response. Please try again.")
            }
            result
        }
    }

    suspend fun extractActionSuggestion(userMessage: String): AgentActionSuggestion? {
        if (userMessage.isBlank() || userMessage.length < 8) return null
        return try {
            val rawJson = withTimeout(12_000L) {
                val prompt = """
                    Inspect this user message to a personal AI assistant (English, Bengali, or Banglish).
                    Extract a task/reminder ONLY if the user clearly wants to remember to do something, schedule something, or add a task.
                    Extract a personal memory ONLY if the user shares a lasting preference, fact, goal, routine, or contact.
                    Keep taskTitle/memoryText in the user's natural language (or concise English if clear).
                    User message: "$userMessage"
                """.trimIndent()
                val buffer = StringBuilder()
                fastActionModel.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (rawJson.isBlank()) return null
            val json = JSONObject(rawJson)
            val hasTask = json.optBoolean("hasTask", false)
            val hasMemory = json.optBoolean("hasMemory", false)
            if (!hasTask && !hasMemory) return null

            val taskTitle = if (hasTask && !json.isNull("taskTitle")) {
                json.optString("taskTitle").trim().takeIf { it.isNotEmpty() }
            } else null
            val taskDue = if (hasTask && !json.isNull("taskDue")) {
                json.optString("taskDue").trim().takeIf { it.isNotEmpty() }
            } else null
            val taskPriority = TaskPriority.safeValueOf(json.optString("taskPriority"))

            val memoryText = if (hasMemory && !json.isNull("memoryText")) {
                json.optString("memoryText").trim().takeIf { it.isNotEmpty() }
            } else null
            val memoryCategory = MemoryCategory.safeValueOf(json.optString("memoryCategory"))

            if (taskTitle == null && memoryText == null) null
            else AgentActionSuggestion(
                taskTitle = taskTitle,
                taskDue = taskDue,
                taskPriority = taskPriority,
                memoryText = memoryText,
                memoryCategory = memoryCategory,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Action extraction skipped: ${e.message}")
            null
        }
    }

    suspend fun parseQuickTask(rawInput: String): ParsedQuickTask {
        val cleaned = rawInput.trim()
        require(cleaned.isNotEmpty()) { "Please describe your task first." }
        return try {
            val rawJson = withTimeout(15_000L) {
                val prompt = """
                    Parse this natural-language task or reminder (may be English, Bengali, or Banglish) into structured fields.
                    Text: "$cleaned"
                """.trimIndent()
                val buffer = StringBuilder()
                fastQuickTaskModel.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (rawJson.isBlank()) {
                return ParsedQuickTask(title = cleaned.take(120))
            }
            val json = JSONObject(rawJson)
            val title = json.optString("title", cleaned).trim().take(120).ifEmpty { cleaned.take(120) }
            val dueLabel = if (!json.isNull("dueLabel")) {
                json.optString("dueLabel").trim().take(60).takeIf { it.isNotEmpty() }
            } else null
            val priority = TaskPriority.safeValueOf(json.optString("priority"))
            val category = if (!json.isNull("category")) {
                json.optString("category").trim().take(40).takeIf { it.isNotEmpty() }
            } else null
            ParsedQuickTask(title = title, dueLabel = dueLabel, priority = priority, category = category)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Quick task AI parse fallback: ${e.message}")
            ParsedQuickTask(title = cleaned.take(120))
        }
    }

    private fun buildAgentContextBlock(
        profile: AgentProfile,
        memories: List<MemoryNote>,
        pendingTasks: List<TaskItem>,
    ): String {
        val langInstruction = when (profile.parsedLanguageMode) {
            LanguageMode.AUTO ->
                "Respond in the exact language and script the user writes in (English, Bengali বাংলা, or Banglish using Latin script)."
            LanguageMode.ENGLISH ->
                "Always reply in clear, natural English."
            LanguageMode.BENGALI ->
                "Always reply in natural, polite Bengali (বাংলা script)."
            LanguageMode.BANGLISH ->
                "Always reply in natural Banglish (Bengali written cleanly in English letters)."
        }

        val toneInstruction = when (profile.parsedToneMode) {
            ToneMode.WARM -> "Be warm, calm, encouraging, and approachable."
            ToneMode.CONCISE -> "Be crisp, concise, and immediately actionable."
            ToneMode.EXECUTIVE -> "Be structured, strategic, polished, and efficient."
            ToneMode.CREATIVE -> "Be imaginative, expressive, and inspiring."
        }

        val memoryBlock = if (memories.isEmpty()) {
            "None saved yet."
        } else {
            memories.take(12).joinToString("\n") { "- [${it.category}] ${it.content}" }
        }

        val taskBlock = if (pendingTasks.isEmpty()) {
            "No open tasks."
        } else {
            pendingTasks.take(10).joinToString("\n") { task ->
                val due = if (!task.dueLabel.isNullOrBlank()) " (${task.dueLabel})" else ""
                "- [${task.priority}] ${task.title}$due"
            }
        }

        val bioBlock = if (!profile.customBio.isNullOrBlank()) {
            "\nUser bio & preferences: ${profile.customBio}"
        } else {
            ""
        }

        return """
            You are ${profile.agentName}, a thoughtful personal AI agent assistant.
            Language rule: $langInstruction
            Tone rule: $toneInstruction$bioBlock
            Format answers cleanly with short paragraphs or simple bullet points (avoid heavy raw markdown tables).

            User's saved personal memories:
            $memoryBlock

            User's current open tasks:
            $taskBlock
        """.trimIndent()
    }
}
