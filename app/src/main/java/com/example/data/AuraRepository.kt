package com.example.data

import android.content.Context
import com.example.R
import com.example.core.OperationType
import com.example.core.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AuraRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        if (expectedUserId != null && uid != expectedUserId) {
            throw IllegalStateException("Signed-in user changed; refusing cross-user operation.")
        }
        return uid
    }

    private fun userDoc(uid: String) = db.collection("users").document(uid)

    // --- Profile Settings ---

    fun observeProfile(userId: String): Flow<AgentProfile?> = flow {
        val path = "users/$userId/profile/settings"
        emitAll(
            userDoc(userId).collection("profile").document("settings")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(AgentProfile::class.java, ServerTimestampBehavior.ESTIMATE)
                    } else {
                        null
                    }
                }
                .catch { error ->
                    logStreamErrorIfActive(userId, error, OperationType.GET, path)
                    throw error
                }
        )
    }

    suspend fun saveProfile(
        userId: String,
        agentName: String,
        languageMode: LanguageMode,
        toneMode: ToneMode,
        customBio: String?,
        exists: Boolean,
    ): Result<Unit> {
        val docPath = "users/$userId/profile/settings"
        return try {
            val uid = requireUserId(userId)
            val cleanName = agentName.trim().take(40).ifEmpty { "Aura" }
            val cleanBio = customBio?.trim()?.take(500)?.ifEmpty { null }
            val docRef = userDoc(uid).collection("profile").document("settings")
            if (exists) {
                val updates = mutableMapOf<String, Any?>(
                    "agentName" to cleanName,
                    "languageMode" to languageMode.name,
                    "toneMode" to toneMode.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                if (cleanBio != null) {
                    updates["customBio"] = cleanBio
                }
                docRef.update(updates.filterValues { it != null }).await()
            } else {
                val payload = mutableMapOf<String, Any?>(
                    "userId" to uid,
                    "agentName" to cleanName,
                    "languageMode" to languageMode.name,
                    "toneMode" to toneMode.name,
                    "customBio" to cleanBio,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                docRef.set(payload.filterValues { it != null }).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, if (exists) OperationType.UPDATE else OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // --- Conversations ---

    fun observeConversations(userId: String): Flow<List<Conversation>> = flow {
        val path = "users/$userId/conversations"
        emitAll(
            userDoc(userId).collection("conversations")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(Conversation::class.java, ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun createConversation(userId: String, initialTitle: String): Result<String> {
        var docPath = "users/$userId/conversations"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid).collection("conversations").document()
            docPath = docRef.path
            val safeTitle = initialTitle.trim().take(80).ifEmpty { "New conversation" }
            val payload = mapOf<String, Any>(
                "userId" to uid,
                "title" to safeTitle,
                "lastMessagePreview" to "",
                "messageCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateConversationMeta(
        userId: String,
        conversationId: String,
        title: String? = null,
        lastMessagePreview: String,
        newCount: Long,
    ): Result<Unit> {
        val docPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            val updates = mutableMapOf<String, Any>(
                "lastMessagePreview" to lastMessagePreview.trim().take(200),
                "messageCount" to newCount.coerceIn(0L, 50000L),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (!title.isNullOrBlank()) {
                updates["title"] = title.trim().take(80)
            }
            userDoc(uid).collection("conversations").document(conversationId)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteConversation(userId: String, conversationId: String): Result<Unit> {
        val docPath = "users/$userId/conversations/$conversationId"
        return try {
            val uid = requireUserId(userId)
            val convRef = userDoc(uid).collection("conversations").document(conversationId)
            val messages = convRef.collection("messages").get().await()
            val batch = db.batch()
            for (doc in messages.documents) {
                batch.delete(doc.reference)
            }
            batch.delete(convRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Messages ---

    fun observeMessages(userId: String, conversationId: String): Flow<List<ChatMessage>> = flow {
        val path = "users/$userId/conversations/$conversationId/messages"
        emitAll(
            userDoc(userId).collection("conversations").document(conversationId)
                .collection("messages")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(ChatMessage::class.java, ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt ?: Timestamp(0, 0) }
                }
                .catch { error ->
                    logStreamErrorIfActive(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun addMessage(
        userId: String,
        conversationId: String,
        role: String,
        text: String,
        hasImage: Boolean = false,
        suggestion: AgentActionSuggestion? = null,
    ): Result<String> {
        var docPath = "users/$userId/conversations/$conversationId/messages"
        return try {
            val uid = requireUserId(userId)
            val docRef = userDoc(uid).collection("conversations").document(conversationId)
                .collection("messages").document()
            docPath = docRef.path
            val safeText = text.trim().take(12000).ifEmpty { "(attachment)" }
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "role" to if (role == "model") "model" else "user",
                "text" to safeText,
                "hasImage" to hasImage,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            if (suggestion?.taskTitle != null && suggestion.taskTitle.isNotBlank()) {
                payload["suggestedTaskTitle"] = suggestion.taskTitle.trim().take(120)
                payload["suggestedTaskDue"] = suggestion.taskDue?.trim()?.take(60)?.ifEmpty { null }
                payload["suggestedTaskPriority"] = suggestion.taskPriority.name
                payload["suggestedTaskAccepted"] = false
            }
            if (suggestion?.memoryText != null && suggestion.memoryText.isNotBlank()) {
                payload["suggestedMemoryText"] = suggestion.memoryText.trim().take(300)
                payload["suggestedMemoryCategory"] = suggestion.memoryCategory.name
                payload["suggestedMemoryAccepted"] = false
            }
            docRef.set(payload.filterValues { it != null }).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markSuggestedTaskAccepted(
        userId: String,
        conversationId: String,
        messageId: String,
    ): Result<Unit> {
        val docPath = "users/$userId/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId(userId)
            userDoc(uid).collection("conversations").document(conversationId)
                .collection("messages").document(messageId)
                .update(mapOf("suggestedTaskAccepted" to true))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun markSuggestedMemoryAccepted(
        userId: String,
        conversationId: String,
        messageId: String,
    ): Result<Unit> {
        val docPath = "users/$userId/conversations/$conversationId/messages/$messageId"
        return try {
            val uid = requireUserId(userId)
            userDoc(uid).collection("conversations").document(conversationId)
                .collection("messages").document(messageId)
                .update(mapOf("suggestedMemoryAccepted" to true))
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    // --- Tasks ---

    fun observeTasks(userId: String): Flow<List<TaskItem>> = flow {
        val path = "users/$userId/tasks"
        emitAll(
            userDoc(userId).collection("tasks")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(TaskItem::class.java, ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareBy<TaskItem> { it.completed }
                                .thenBy { priorityRank(it.parsedPriority) }
                                .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
                        )
                }
                .catch { error ->
                    logStreamErrorIfActive(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun addTask(
        userId: String,
        title: String,
        notes: String? = null,
        dueLabel: String? = null,
        priority: TaskPriority = TaskPriority.MEDIUM,
        category: String? = null,
    ): Result<String> {
        var docPath = "users/$userId/tasks"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(120)
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty." }
            val docRef = userDoc(uid).collection("tasks").document()
            docPath = docRef.path
            val payload = mutableMapOf<String, Any?>(
                "userId" to uid,
                "title" to cleanTitle,
                "notes" to notes?.trim()?.take(500)?.ifEmpty { null },
                "dueLabel" to dueLabel?.trim()?.take(60)?.ifEmpty { null },
                "priority" to priority.name,
                "completed" to false,
                "category" to category?.trim()?.take(40)?.ifEmpty { null },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload.filterValues { it != null }).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleTaskCompleted(userId: String, taskId: String, completed: Boolean): Result<Unit> {
        val docPath = "users/$userId/tasks/$taskId"
        return try {
            val uid = requireUserId(userId)
            require(taskId.isNotBlank()) { "Task ID required" }
            userDoc(uid).collection("tasks").document(taskId)
                .update(
                    mapOf(
                        "completed" to completed,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateTask(
        userId: String,
        taskId: String,
        title: String,
        notes: String?,
        dueLabel: String?,
        priority: TaskPriority,
        category: String?,
    ): Result<Unit> {
        val docPath = "users/$userId/tasks/$taskId"
        return try {
            val uid = requireUserId(userId)
            val cleanTitle = title.trim().take(120)
            require(cleanTitle.isNotEmpty()) { "Task title cannot be empty." }
            val updates = mutableMapOf<String, Any?>(
                "title" to cleanTitle,
                "priority" to priority.name,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            notes?.trim()?.take(500)?.takeIf { it.isNotEmpty() }?.let { updates["notes"] = it }
            dueLabel?.trim()?.take(60)?.takeIf { it.isNotEmpty() }?.let { updates["dueLabel"] = it }
            category?.trim()?.take(40)?.takeIf { it.isNotEmpty() }?.let { updates["category"] = it }
            userDoc(uid).collection("tasks").document(taskId)
                .update(updates.filterValues { it != null })
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteTask(userId: String, taskId: String): Result<Unit> {
        val docPath = "users/$userId/tasks/$taskId"
        return try {
            val uid = requireUserId(userId)
            userDoc(uid).collection("tasks").document(taskId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    // --- Memories ---

    fun observeMemories(userId: String): Flow<List<MemoryNote>> = flow {
        val path = "users/$userId/memories"
        emitAll(
            userDoc(userId).collection("memories")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(MemoryNote::class.java, ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareByDescending<MemoryNote> { it.pinned }
                                .thenByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                        )
                }
                .catch { error ->
                    logStreamErrorIfActive(userId, error, OperationType.LIST, path)
                    throw error
                }
        )
    }

    suspend fun addMemory(
        userId: String,
        content: String,
        category: MemoryCategory = MemoryCategory.FACT,
        pinned: Boolean = false,
    ): Result<String> {
        var docPath = "users/$userId/memories"
        return try {
            val uid = requireUserId(userId)
            val cleanContent = content.trim().take(300)
            require(cleanContent.isNotEmpty()) { "Memory text cannot be empty." }
            val docRef = userDoc(uid).collection("memories").document()
            docPath = docRef.path
            val payload = mapOf<String, Any>(
                "userId" to uid,
                "content" to cleanContent,
                "category" to category.name,
                "pinned" to pinned,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateMemory(
        userId: String,
        memoryId: String,
        content: String,
        category: MemoryCategory,
        pinned: Boolean,
    ): Result<Unit> {
        val docPath = "users/$userId/memories/$memoryId"
        return try {
            val uid = requireUserId(userId)
            val cleanContent = content.trim().take(300)
            require(cleanContent.isNotEmpty()) { "Memory text cannot be empty." }
            userDoc(uid).collection("memories").document(memoryId)
                .update(
                    mapOf(
                        "content" to cleanContent,
                        "category" to category.name,
                        "pinned" to pinned,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun toggleMemoryPinned(userId: String, memoryId: String, pinned: Boolean): Result<Unit> {
        val docPath = "users/$userId/memories/$memoryId"
        return try {
            val uid = requireUserId(userId)
            userDoc(uid).collection("memories").document(memoryId)
                .update(
                    mapOf(
                        "pinned" to pinned,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteMemory(userId: String, memoryId: String): Result<Unit> {
        val docPath = "users/$userId/memories/$memoryId"
        return try {
            val uid = requireUserId(userId)
            userDoc(uid).collection("memories").document(memoryId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun logStreamErrorIfActive(
        uid: String,
        error: Throwable,
        op: OperationType,
        path: String,
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) return
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, op, path)
        }
    }

    private fun priorityRank(priority: TaskPriority): Int = when (priority) {
        TaskPriority.HIGH -> 0
        TaskPriority.MEDIUM -> 1
        TaskPriority.LOW -> 2
    }
}
