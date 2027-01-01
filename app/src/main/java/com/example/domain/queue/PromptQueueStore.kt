package com.example.domain.queue

import com.example.data.model.Attachment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class QueuedPromptItem(
    val id: String = UUID.randomUUID().toString(),
    val conversationId: String,
    val text: String,
    val attachments: List<Attachment> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun displayPreview(): String {
        val compactText = text.trim().replace(Regex("\\s+"), " ")
        if (compactText.isNotEmpty()) return compactText
        if (attachments.isNotEmpty()) {
            return "Attached: ${attachments.joinToString(", ") { it.name }}"
        }
        return "Queued prompt"
    }
}

data class ChatPromptQueueState(
    val items: List<QueuedPromptItem> = emptyList(),
    val isPaused: Boolean = false,
    val pauseReason: String? = null
) {
    val isEmpty: Boolean get() = items.isEmpty()
    val size: Int get() = items.size
}

class PromptQueueStore {
    private val lock = Any()
    private val _queuesByConversation = MutableStateFlow<Map<String, ChatPromptQueueState>>(emptyMap())
    val queuesByConversation: StateFlow<Map<String, ChatPromptQueueState>> = _queuesByConversation.asStateFlow()

    fun queueFor(conversationId: String): ChatPromptQueueState {
        return _queuesByConversation.value[conversationId] ?: ChatPromptQueueState()
    }

    fun enqueue(
        conversationId: String,
        text: String,
        attachments: List<Attachment> = emptyList()
    ): QueuedPromptItem {
        val item = QueuedPromptItem(
            conversationId = conversationId,
            text = text,
            attachments = attachments
        )
        synchronized(lock) {
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: ChatPromptQueueState()
                current + (conversationId to existing.copy(items = existing.items + item))
            }
        }
        return item
    }

    fun remove(conversationId: String, itemId: String) {
        synchronized(lock) {
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: return@update current
                val remaining = existing.items.filterNot { it.id == itemId }
                if (remaining.isEmpty()) {
                    current - conversationId
                } else {
                    current + (conversationId to existing.copy(items = remaining))
                }
            }
        }
    }

    fun popForEdit(conversationId: String, itemId: String): QueuedPromptItem? {
        synchronized(lock) {
            var popped: QueuedPromptItem? = null
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: return@update current
                popped = existing.items.firstOrNull { it.id == itemId } ?: return@update current
                val remaining = existing.items.filterNot { it.id == itemId }
                if (remaining.isEmpty()) {
                    current - conversationId
                } else {
                    current + (conversationId to existing.copy(items = remaining))
                }
            }
            return popped
        }
    }

    fun moveUp(conversationId: String, itemId: String) {
        synchronized(lock) {
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: return@update current
                val idx = existing.items.indexOfFirst { it.id == itemId }
                if (idx <= 0) return@update current
                val mutable = existing.items.toMutableList()
                val item = mutable.removeAt(idx)
                mutable.add(idx - 1, item)
                current + (conversationId to existing.copy(items = mutable))
            }
        }
    }

    fun clear(conversationId: String) {
        synchronized(lock) {
            _queuesByConversation.update { current ->
                if (!current.containsKey(conversationId)) current else current - conversationId
            }
        }
    }

    fun pause(conversationId: String, reason: String? = null) {
        synchronized(lock) {
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: return@update current
                if (existing.items.isEmpty()) return@update current - conversationId
                current + (conversationId to existing.copy(isPaused = true, pauseReason = reason))
            }
        }
    }

    fun resume(conversationId: String) {
        synchronized(lock) {
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: return@update current
                if (existing.items.isEmpty()) return@update current - conversationId
                current + (conversationId to existing.copy(isPaused = false, pauseReason = null))
            }
        }
    }

    fun dequeueNextIfReady(conversationId: String): QueuedPromptItem? {
        synchronized(lock) {
            var popped: QueuedPromptItem? = null
            _queuesByConversation.update { current ->
                val existing = current[conversationId] ?: return@update current
                if (existing.isPaused || existing.items.isEmpty()) return@update current
                popped = existing.items.first()
                val remaining = existing.items.drop(1)
                if (remaining.isEmpty()) {
                    current - conversationId
                } else {
                    current + (conversationId to existing.copy(items = remaining))
                }
            }
            return popped
        }
    }

    companion object {
        val shared = PromptQueueStore()
    }
}
