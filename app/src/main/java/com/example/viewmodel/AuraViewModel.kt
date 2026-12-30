package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.friendlyErrorMessage
import com.example.data.AgentProfile
import com.example.data.AuraAiService
import com.example.data.AuraRepository
import com.example.data.ChatMessage
import com.example.data.Conversation
import com.example.data.DataState
import com.example.data.LanguageMode
import com.example.data.MemoryCategory
import com.example.data.MemoryNote
import com.example.data.TaskItem
import com.example.data.TaskPriority
import com.example.data.ToneMode
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "AuraViewModel"
private const val STOP_TIMEOUT_MS = 5000L

@OptIn(ExperimentalCoroutinesApi::class)
class AuraViewModel(
    private val repository: AuraRepository,
    private val aiService: AuraAiService,
    private val currentUserId: String,
) : ViewModel() {

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _isParsingQuickTask = MutableStateFlow(false)
    val isParsingQuickTask: StateFlow<Boolean> = _isParsingQuickTask.asStateFlow()

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    val profileState: StateFlow<DataState<AgentProfile?>> =
        repository.observeProfile(currentUserId)
            .map<AgentProfile?, DataState<AgentProfile?>> { DataState.Success(it) }
            .catch { error -> emitUnwrappedError(error, "Unable to load preferences") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DataState.Loading)

    val conversationsState: StateFlow<DataState<List<Conversation>>> =
        repository.observeConversations(currentUserId)
            .map<List<Conversation>, DataState<List<Conversation>>> { list ->
                if (_activeConversationId.value == null && list.isNotEmpty()) {
                    _activeConversationId.value = list.first().id
                }
                DataState.Success(list)
            }
            .catch { error -> emitUnwrappedError(error, "Unable to load conversations") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DataState.Loading)

    val messagesState: StateFlow<DataState<List<ChatMessage>>> =
        _activeConversationId
            .flatMapLatest { convId ->
                if (convId.isNullOrBlank()) {
                    flowOf<DataState<List<ChatMessage>>>(DataState.Success(emptyList()))
                } else {
                    repository.observeMessages(currentUserId, convId)
                        .map<List<ChatMessage>, DataState<List<ChatMessage>>> { DataState.Success(it) }
                        .catch { error -> emitUnwrappedError(error, "Unable to load messages") }
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DataState.Success(emptyList()))

    val tasksState: StateFlow<DataState<List<TaskItem>>> =
        repository.observeTasks(currentUserId)
            .map<List<TaskItem>, DataState<List<TaskItem>>> { DataState.Success(it) }
            .catch { error -> emitUnwrappedError(error, "Unable to load tasks") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DataState.Loading)

    val memoriesState: StateFlow<DataState<List<MemoryNote>>> =
        repository.observeMemories(currentUserId)
            .map<List<MemoryNote>, DataState<List<MemoryNote>>> { DataState.Success(it) }
            .catch { error -> emitUnwrappedError(error, "Unable to load memories") }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DataState.Loading)

    fun dismissAiError() {
        _aiError.value = null
    }

    fun selectConversation(conversationId: String) {
        _activeConversationId.value = conversationId
        _aiError.value = null
    }

    fun startNewConversation() {
        _activeConversationId.value = null
        _aiError.value = null
        _streamingReply.value = ""
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            val result = repository.deleteConversation(currentUserId, conversationId)
            result.onSuccess {
                if (_activeConversationId.value == conversationId) {
                    val remaining = (conversationsState.value as? DataState.Success)?.data
                        ?.firstOrNull { it.id != conversationId }
                    _activeConversationId.value = remaining?.id
                }
                _events.emit("Conversation deleted")
            }.onFailure { err ->
                _events.emit(friendlyErrorMessage(err))
            }
        }
    }

    fun sendMessage(rawPrompt: String, attachedImage: Bitmap? = null) {
        val prompt = rawPrompt.trim()
        if ((prompt.isEmpty() && attachedImage == null) || _isGenerating.value) return

        val effectivePrompt = prompt.ifEmpty { "Please analyze this image and summarize the key details." }
        _isGenerating.value = true
        _streamingReply.value = ""
        _aiError.value = null

        viewModelScope.launch {
            try {
                // Ensure conversation exists
                val isNewConv = _activeConversationId.value == null
                val convId = _activeConversationId.value ?: run {
                    val titleCandidate = effectivePrompt.replace("\n", " ").take(48)
                    val created = repository.createConversation(currentUserId, titleCandidate)
                    created.getOrThrow().also { _activeConversationId.value = it }
                }

                val existingMessages = (messagesState.value as? DataState.Success)?.data.orEmpty()
                val profile = (profileState.value as? DataState.Success)?.data
                    ?: AgentProfile(userId = currentUserId)
                val memories = (memoriesState.value as? DataState.Success)?.data.orEmpty()
                val pendingTasks = (tasksState.value as? DataState.Success)?.data
                    ?.filter { !it.completed }
                    .orEmpty()

                // Persist user message immediately
                repository.addMessage(
                    userId = currentUserId,
                    conversationId = convId,
                    role = "user",
                    text = effectivePrompt,
                    hasImage = attachedImage != null,
                ).getOrThrow()

                // Run structured action extraction in parallel with streaming chat reply
                val suggestionDeferred = async {
                    aiService.extractActionSuggestion(effectivePrompt)
                }

                val replyText = aiService.streamReply(
                    history = existingMessages,
                    userPrompt = effectivePrompt,
                    attachedImage = attachedImage,
                    profile = profile,
                    memories = memories,
                    pendingTasks = pendingTasks,
                    onChunk = { partial ->
                        _streamingReply.value = partial
                    }
                )

                val suggestion = suggestionDeferred.await()

                repository.addMessage(
                    userId = currentUserId,
                    conversationId = convId,
                    role = "model",
                    text = replyText,
                    hasImage = false,
                    suggestion = suggestion,
                ).getOrThrow()

                val newCount = existingMessages.size + 2L
                repository.updateConversationMeta(
                    userId = currentUserId,
                    conversationId = convId,
                    title = if (isNewConv) effectivePrompt.replace("\n", " ").take(48) else null,
                    lastMessagePreview = replyText.replace("\n", " ").take(140),
                    newCount = newCount,
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI generation timed out", e)
                _aiError.value = "Aura took too long to respond. Please try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send message", e)
                _aiError.value = friendlyErrorMessage(e)
            } finally {
                _streamingReply.value = ""
                _isGenerating.value = false
            }
        }
    }

    fun acceptSuggestedTask(conversationId: String, message: ChatMessage) {
        val title = message.suggestedTaskTitle ?: return
        viewModelScope.launch {
            val addResult = repository.addTask(
                userId = currentUserId,
                title = title,
                dueLabel = message.suggestedTaskDue,
                priority = message.parsedTaskPriority,
                category = "From Aura",
            )
            addResult.onSuccess {
                repository.markSuggestedTaskAccepted(currentUserId, conversationId, message.id)
                _events.emit("Added to Tasks: $title")
            }.onFailure { err ->
                _events.emit(friendlyErrorMessage(err))
            }
        }
    }

    fun acceptSuggestedMemory(conversationId: String, message: ChatMessage) {
        val memoryText = message.suggestedMemoryText ?: return
        viewModelScope.launch {
            val addResult = repository.addMemory(
                userId = currentUserId,
                content = memoryText,
                category = message.parsedMemoryCategory,
                pinned = false,
            )
            addResult.onSuccess {
                repository.markSuggestedMemoryAccepted(currentUserId, conversationId, message.id)
                _events.emit("Saved to Memory")
            }.onFailure { err ->
                _events.emit(friendlyErrorMessage(err))
            }
        }
    }

    // --- Task actions ---

    fun magicAddTask(naturalInput: String) {
        if (naturalInput.isBlank() || _isParsingQuickTask.value) return
        _isParsingQuickTask.value = true
        viewModelScope.launch {
            try {
                val parsed = aiService.parseQuickTask(naturalInput)
                repository.addTask(
                    userId = currentUserId,
                    title = parsed.title,
                    dueLabel = parsed.dueLabel,
                    priority = parsed.priority,
                    category = parsed.category,
                ).onSuccess {
                    _events.emit("Task added: ${parsed.title}")
                }.onFailure { err ->
                    _events.emit(friendlyErrorMessage(err))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Magic add failed", e)
                _events.emit(friendlyErrorMessage(e))
            } finally {
                _isParsingQuickTask.value = false
            }
        }
    }

    fun addTask(
        title: String,
        notes: String?,
        dueLabel: String?,
        priority: TaskPriority,
        category: String?,
    ) {
        viewModelScope.launch {
            repository.addTask(currentUserId, title, notes, dueLabel, priority, category)
                .onSuccess { _events.emit("Task created") }
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    fun updateTask(
        taskId: String,
        title: String,
        notes: String?,
        dueLabel: String?,
        priority: TaskPriority,
        category: String?,
    ) {
        viewModelScope.launch {
            repository.updateTask(currentUserId, taskId, title, notes, dueLabel, priority, category)
                .onSuccess { _events.emit("Task updated") }
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    fun toggleTask(task: TaskItem) {
        viewModelScope.launch {
            repository.toggleTaskCompleted(currentUserId, task.id, !task.completed)
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    fun deleteTask(taskId: String) {
        viewModelScope.launch {
            repository.deleteTask(currentUserId, taskId)
                .onSuccess { _events.emit("Task removed") }
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    // --- Memory actions ---

    fun addMemory(content: String, category: MemoryCategory, pinned: Boolean) {
        viewModelScope.launch {
            repository.addMemory(currentUserId, content, category, pinned)
                .onSuccess { _events.emit("Memory saved") }
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    fun updateMemory(memoryId: String, content: String, category: MemoryCategory, pinned: Boolean) {
        viewModelScope.launch {
            repository.updateMemory(currentUserId, memoryId, content, category, pinned)
                .onSuccess { _events.emit("Memory updated") }
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    fun toggleMemoryPin(memory: MemoryNote) {
        viewModelScope.launch {
            repository.toggleMemoryPinned(currentUserId, memory.id, !memory.pinned)
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    fun deleteMemory(memoryId: String) {
        viewModelScope.launch {
            repository.deleteMemory(currentUserId, memoryId)
                .onSuccess { _events.emit("Memory deleted") }
                .onFailure { err -> _events.emit(friendlyErrorMessage(err)) }
        }
    }

    // --- Persona settings ---

    fun savePreferences(
        agentName: String,
        languageMode: LanguageMode,
        toneMode: ToneMode,
        customBio: String?,
    ) {
        viewModelScope.launch {
            val current = (profileState.value as? DataState.Success)?.data
            repository.saveProfile(
                userId = currentUserId,
                agentName = agentName,
                languageMode = languageMode,
                toneMode = toneMode,
                customBio = customBio,
                exists = current != null,
            ).onSuccess {
                _events.emit("Preferences saved")
            }.onFailure { err ->
                _events.emit(friendlyErrorMessage(err))
            }
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.FlowCollector<DataState<T>>.emitUnwrappedError(
        error: Throwable,
        fallback: String,
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val rootError = firestoreError ?: error
        Log.w(TAG, fallback, rootError)
        emit(DataState.Error(friendlyErrorMessage(rootError)))
    }
}
