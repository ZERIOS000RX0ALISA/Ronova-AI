package com.example.data.local

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class QuestionVersionAttachmentWithMetadata(
    @Embedded val link: QuestionVersionAttachmentEntity,
    @Relation(
        parentColumn = "attachmentId",
        entityColumn = "attachmentId"
    )
    val attachment: AttachmentEntity
)

data class QuestionVersionWithAttachments(
    @Embedded val questionVersion: QuestionVersionEntity,
    @Relation(
        entity = QuestionVersionAttachmentEntity::class,
        parentColumn = "versionId",
        entityColumn = "questionVersionId"
    )
    val attachmentLinks: List<QuestionVersionAttachmentWithMetadata>
) {
    val orderedAttachments: List<AttachmentEntity>
        get() = attachmentLinks.sortedBy { it.link.displayOrder }.map { it.attachment }
}

data class MessageWithNormalizedDetails(
    @Embedded val message: MessageEntity,
    @Relation(
        entity = QuestionVersionEntity::class,
        parentColumn = "id",
        entityColumn = "messageId"
    )
    val questionVersions: List<QuestionVersionWithAttachments>,
    @Relation(
        parentColumn = "id",
        entityColumn = "assistantMessageId"
    )
    val answerVersions: List<AnswerVersionEntity>
)

data class DraftAttachmentWithMetadata(
    @Embedded val link: DraftAttachmentEntity,
    @Relation(
        parentColumn = "attachmentId",
        entityColumn = "attachmentId"
    )
    val attachment: AttachmentEntity
)

data class EntityDeletionResult(
    val deleted: Boolean,
    val markedForGc: List<String> = emptyList()
)

@Dao
interface EndpointProfileDao {
    @Query("SELECT * FROM endpoint_profiles ORDER BY createdAt DESC")
    fun getAllProfiles(): Flow<List<EndpointProfileEntity>>

    @Query("SELECT * FROM endpoint_profiles WHERE category = :category ORDER BY createdAt DESC")
    fun getProfilesByCategory(category: String): Flow<List<EndpointProfileEntity>>

    @Query("SELECT * FROM endpoint_profiles WHERE id = :id LIMIT 1")
    suspend fun getProfileById(id: String): EndpointProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfile(profile: EndpointProfileEntity)

    @Query("DELETE FROM endpoint_profiles WHERE id = :id")
    suspend fun deleteProfile(id: String)

    @Query("SELECT * FROM category_active_profiles")
    fun getAllActiveCategoryProfiles(): Flow<List<ActiveCategoryProfileEntity>>

    @Query("SELECT * FROM category_active_profiles WHERE category = :category LIMIT 1")
    suspend fun getActiveProfileForCategory(category: String): ActiveCategoryProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setActiveProfileForCategory(entity: ActiveCategoryProfileEntity)
}

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspaces ORDER BY createdAt ASC")
    fun getAllWorkspaces(): Flow<List<WorkspaceEntity>>

    @Query("SELECT * FROM workspaces WHERE isPrivate = 0 ORDER BY createdAt ASC")
    fun getPublicWorkspaces(): Flow<List<WorkspaceEntity>>

    @Query("SELECT * FROM workspaces WHERE isPrivate = 1 ORDER BY createdAt ASC")
    fun getPrivateWorkspaces(): Flow<List<WorkspaceEntity>>

    @Query("SELECT isPrivate FROM workspaces WHERE id = :id LIMIT 1")
    suspend fun isWorkspacePrivate(id: String): Boolean?

    @Query("SELECT * FROM workspaces WHERE id = :id LIMIT 1")
    suspend fun getWorkspaceById(id: String): WorkspaceEntity?

    @Upsert
    suspend fun insertWorkspace(workspace: WorkspaceEntity)

    @Update
    suspend fun updateWorkspace(workspace: WorkspaceEntity)

    @Query("DELETE FROM workspaces WHERE id = :id")
    suspend fun deleteWorkspace(id: String)
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE workspaceId = :workspaceId ORDER BY updatedAt DESC")
    fun getConversationsForWorkspace(workspaceId: String): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
    suspend fun getConversationById(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestConversation(): ConversationEntity?

    @Query(
        """
        SELECT c.* FROM conversations c
        INNER JOIN workspaces w ON w.id = c.workspaceId
        WHERE w.isPrivate = 0
        ORDER BY c.updatedAt DESC
        LIMIT 1
        """
    )
    suspend fun getLatestPublicConversation(): ConversationEntity?

    @Upsert
    suspend fun insertConversation(conversation: ConversationEntity)

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Query("UPDATE conversations SET title = :newTitle, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateTitle(id: String, newTitle: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET endpointProfileId = :profileId, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateProfileId(id: String, profileId: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET isThinkingEnabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateThinkingEnabled(id: String, enabled: Boolean, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE conversations SET workspaceId = :workspaceId, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateWorkspaceId(id: String, workspaceId: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    @Query("DELETE FROM conversations WHERE workspaceId = :workspaceId")
    suspend fun deleteConversationsForWorkspace(workspaceId: String)

    @Query("UPDATE conversations SET workspaceId = :newWorkspaceId WHERE workspaceId = :oldWorkspaceId")
    suspend fun reassignWorkspaceId(oldWorkspaceId: String, newWorkspaceId: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    fun getMessagesForConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    suspend fun getMessagesList(conversationId: String): List<MessageEntity>

    @Transaction
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    fun getMessagesWithDetailsForConversation(conversationId: String): Flow<List<MessageWithNormalizedDetails>>

    @Transaction
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    suspend fun getMessagesWithDetailsList(conversationId: String): List<MessageWithNormalizedDetails>

    @Transaction
    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getMessageWithDetailsById(id: String): MessageWithNormalizedDetails?

    @Query("SELECT * FROM messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: String): MessageEntity?

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId AND role = 'user'")
    suspend fun countUserMessages(conversationId: String): Int

    @Upsert
    suspend fun insertMessage(message: MessageEntity)

    @Upsert
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Upsert
    suspend fun upsertQuestionVersions(versions: List<QuestionVersionEntity>)

    @Upsert
    suspend fun upsertAnswerVersions(answers: List<AnswerVersionEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAttachmentsIfAbsent(attachments: List<AttachmentEntity>)

    @Upsert
    suspend fun upsertQuestionVersionAttachments(links: List<QuestionVersionAttachmentEntity>)

    @Transaction
    @Query("SELECT * FROM question_versions WHERE versionId = :versionId LIMIT 1")
    suspend fun getQuestionVersionWithAttachmentsById(versionId: String): QuestionVersionWithAttachments?

    @Query("SELECT * FROM question_versions WHERE versionId = :versionId LIMIT 1")
    suspend fun getQuestionVersionById(versionId: String): QuestionVersionEntity?

    @Query("SELECT * FROM answer_versions WHERE answerId = :answerId LIMIT 1")
    suspend fun getAnswerVersionById(answerId: String): AnswerVersionEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM conversations WHERE id = :conversationId)")
    suspend fun conversationExistsRaw(conversationId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM attachments WHERE attachmentId = :attachmentId)")
    suspend fun attachmentExistsRaw(attachmentId: String): Boolean

    @Query("SELECT lifecycleState FROM attachments WHERE attachmentId = :attachmentId LIMIT 1")
    suspend fun getAttachmentLifecycleStateRaw(attachmentId: String): String?

    @Query("SELECT EXISTS(SELECT 1 FROM question_versions WHERE versionId = :versionId)")
    suspend fun questionVersionExists(versionId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM question_versions WHERE versionId = :versionId AND messageId = :messageId)")
    suspend fun questionVersionBelongsToMessage(versionId: String, messageId: String): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM question_versions qv
            INNER JOIN messages m ON m.id = qv.messageId
            WHERE qv.versionId = :versionId
              AND qv.messageId = :userMessageId
              AND m.conversationId = :conversationId
              AND m.role = 'user'
        )
        """
    )
    suspend fun questionVersionBelongsToConversationUserMessage(
        versionId: String,
        userMessageId: String,
        conversationId: String
    ): Boolean

    @Query("SELECT versionId FROM question_versions WHERE messageId = :messageId ORDER BY versionIndex ASC, createdAt ASC")
    suspend fun getOrderedQuestionVersionIds(messageId: String): List<String>

    @Query("SELECT MAX(versionIndex) FROM question_versions WHERE messageId = :messageId")
    suspend fun getMaxQuestionVersionIndex(messageId: String): Int?

    @Query("SELECT answerId FROM answer_versions WHERE assistantMessageId = :assistantMessageId ORDER BY answerIndex ASC, createdAt ASC")
    suspend fun getOrderedAnswerIds(assistantMessageId: String): List<String>

    @Query("SELECT MAX(answerIndex) FROM answer_versions WHERE assistantMessageId = :assistantMessageId")
    suspend fun getMaxAnswerIndex(assistantMessageId: String): Int?

    @Query("SELECT attachmentId FROM draft_attachments WHERE conversationId = :conversationId ORDER BY displayOrder ASC")
    suspend fun getDraftAttachmentIdsForConversation(conversationId: String): List<String>

    @Query("DELETE FROM draft_attachments WHERE conversationId = :conversationId")
    suspend fun clearDraftAttachmentsForConversation(conversationId: String)

    @Query("UPDATE attachments SET lifecycleState = 'COMMITTED' WHERE attachmentId IN (:attachmentIds) AND lifecycleState != 'DELETING'")
    suspend fun markAttachmentsCommitted(attachmentIds: List<String>)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updateConversationUpdatedAt(conversationId: String, updatedAt: Long)

    @Query("UPDATE conversations SET title = :newTitle, updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun updateConversationTitleRaw(conversationId: String, newTitle: String, updatedAt: Long)

    @Query("UPDATE messages SET generationStatus = :generationStatus WHERE id = :messageId")
    suspend fun updateMessageGenerationStatusRaw(messageId: String, generationStatus: String)

    @Query("UPDATE messages SET generationStatus = :targetStatus WHERE conversationId = :conversationId AND generationStatus = 'GENERATING'")
    suspend fun recoverInterruptedGeneratingMessagesRaw(conversationId: String, targetStatus: String): Int

    @Query("SELECT id FROM conversations WHERE workspaceId = :workspaceId")
    suspend fun getConversationIdsForWorkspace(workspaceId: String): List<String>

    @Query("UPDATE messages SET activeQuestionVersionId = :versionId WHERE id = :messageId")
    suspend fun updateActiveQuestionVersionIdRaw(messageId: String, versionId: String?)

    @Query("UPDATE messages SET content = :content, activeQuestionVersionId = :versionId WHERE id = :messageId")
    suspend fun updateUserMessageSelectionRaw(messageId: String, content: String, versionId: String)

    @Query("UPDATE messages SET content = :content, activeQuestionVersionId = :versionId, generationStatus = :generationStatus WHERE id = :messageId")
    suspend fun updateUserMessageActiveRaw(
        messageId: String,
        content: String,
        versionId: String,
        generationStatus: String
    )

    @Query("UPDATE messages SET activeAnswerId = :answerId, activeAnswerIndex = :answerIndex WHERE id = :assistantMessageId")
    suspend fun updateActiveAnswerRaw(assistantMessageId: String, answerId: String?, answerIndex: Int)

    @Query(
        """
        UPDATE messages
        SET content = :content,
            reasoningContent = :reasoningContent,
            thoughtDurationSeconds = :thoughtDurationSeconds,
            activeAnswerId = :answerId,
            activeAnswerIndex = :answerIndex,
            generationStatus = :generationStatus
        WHERE id = :assistantMessageId
        """
    )
    suspend fun updateAssistantMessageActiveRaw(
        assistantMessageId: String,
        content: String,
        reasoningContent: String?,
        thoughtDurationSeconds: Int?,
        answerId: String?,
        answerIndex: Int,
        generationStatus: String
    )

    @Query(
        """
        SELECT DISTINCT attachmentId FROM (
            SELECT qva.attachmentId AS attachmentId
            FROM question_version_attachments qva
            INNER JOIN question_versions qv ON qv.versionId = qva.questionVersionId
            INNER JOIN messages m ON m.id = qv.messageId
            WHERE m.conversationId = :conversationId
            UNION
            SELECT da.attachmentId AS attachmentId
            FROM draft_attachments da
            WHERE da.conversationId = :conversationId
        )
        """
    )
    suspend fun getConversationAttachmentIds(conversationId: String): List<String>

    @Query(
        """
        SELECT DISTINCT qva.attachmentId
        FROM question_version_attachments qva
        INNER JOIN question_versions qv ON qv.versionId = qva.questionVersionId
        WHERE qv.messageId = :messageId
        """
    )
    suspend fun getMessageAttachmentIds(messageId: String): List<String>

    @Query(
        """
        SELECT (
            (SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId) +
            (SELECT COUNT(*) FROM draft_attachments WHERE attachmentId = :attachmentId)
        )
        """
    )
    suspend fun getAttachmentReferenceCountRaw(attachmentId: String): Int

    @Query("UPDATE attachments SET lifecycleState = 'PENDING_DELETE' WHERE attachmentId = :attachmentId")
    suspend fun markAttachmentPendingDeleteRaw(attachmentId: String)

    @Query("DELETE FROM answer_versions WHERE assistantMessageId IN (SELECT id FROM messages WHERE conversationId = :conversationId)")
    suspend fun deleteAnswerVersionsForConversation(conversationId: String)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteConversationRow(conversationId: String)

    /**
     * Atomically updates [MessageEntity.activeQuestionVersionId] only if [versionId] exists
     * and belongs to [messageId]. Returns `false` and makes no change otherwise.
     */
    @Transaction
    suspend fun setActiveQuestionVersion(messageId: String, versionId: String): Boolean {
        if (!questionVersionBelongsToMessage(versionId, messageId)) return false
        updateActiveQuestionVersionIdRaw(messageId, versionId)
        return true
    }

    /**
     * Atomically updates both [MessageEntity.activeAnswerId] and [MessageEntity.activeAnswerIndex]
     * only if [answerId] exists and belongs to [assistantMessageId], keeping ID and index synchronized.
     */
    @Transaction
    suspend fun setActiveAnswerById(assistantMessageId: String, answerId: String): Boolean {
        val orderedIds = getOrderedAnswerIds(assistantMessageId)
        val idx = orderedIds.indexOf(answerId)
        if (idx < 0) return false
        updateActiveAnswerRaw(assistantMessageId, answerId, idx)
        return true
    }

    /**
     * Atomically creates a user message with its initial [QuestionVersionEntity], promotes any
     * draft attachments for the conversation (when [promoteDraftAttachments] is true) and/or links
     * [explicitAttachmentIds], marks all linked attachments COMMITTED, clears promoted drafts,
     * and updates `conversations.updatedAt`.
     *
     * Idempotent on repeated calls with the same `message.id`.
     */
    @Transaction
    suspend fun createUserMessageAndPromoteDraftAtomically(
        message: MessageEntity,
        initialVersion: QuestionVersionEntity,
        explicitAttachmentIds: List<String>,
        promoteDraftAttachments: Boolean,
        now: Long,
        metadataOnlyAttachments: List<AttachmentEntity> = emptyList(),
        autoTitleIfFirstUserMessage: String? = null
    ): List<String> {
        require(message.role == "user") { "Expected user message role" }
        require(initialVersion.messageId == message.id) { "Initial version messageId mismatch" }
        require(conversationExistsRaw(message.conversationId)) {
            "Conversation does not exist: ${message.conversationId}"
        }

        val existingMessage = getMessageById(message.id)
        if (existingMessage != null) {
            require(existingMessage.conversationId == message.conversationId) {
                "Message ID collision across conversations"
            }
            require(existingMessage.role == "user") {
                "Message ID collision with non-user message: ${message.id}"
            }
            val existingQv = getQuestionVersionWithAttachmentsById(initialVersion.versionId)
            require(existingQv != null && existingQv.questionVersion.messageId == message.id) {
                "Message ID already exists with different initial version: ${message.id}"
            }
            return existingQv.orderedAttachments.map { it.attachmentId }
        }

        if (metadataOnlyAttachments.isNotEmpty()) {
            insertAttachmentsIfAbsent(metadataOnlyAttachments)
        }

        val combinedIds = buildList {
            if (promoteDraftAttachments) {
                addAll(getDraftAttachmentIdsForConversation(message.conversationId))
            }
            addAll(explicitAttachmentIds)
            addAll(metadataOnlyAttachments.map { it.attachmentId })
        }.distinct()

        for (attId in combinedIds) {
            val lifecycle = getAttachmentLifecycleStateRaw(attId)
                ?: throw IllegalArgumentException("Cannot link non-existent attachment: $attId")
            require(
                lifecycle != AttachmentLifecycleState.PENDING_DELETE &&
                    lifecycle != AttachmentLifecycleState.DELETING
            ) {
                "Cannot link attachment in $lifecycle state: $attId"
            }
        }

        insertMessage(
            message.copy(
                activeQuestionVersionId = initialVersion.versionId,
                activeAnswerId = null,
                activeAnswerIndex = 0
            )
        )
        upsertQuestionVersions(listOf(initialVersion.copy(versionIndex = 0)))

        if (combinedIds.isNotEmpty()) {
            val links = combinedIds.mapIndexed { order, attId ->
                QuestionVersionAttachmentEntity(
                    questionVersionId = initialVersion.versionId,
                    attachmentId = attId,
                    displayOrder = order,
                    attachedAt = now
                )
            }
            upsertQuestionVersionAttachments(links)
            markAttachmentsCommitted(combinedIds)
        }

        if (promoteDraftAttachments) {
            clearDraftAttachmentsForConversation(message.conversationId)
        }
        if (autoTitleIfFirstUserMessage != null && countUserMessages(message.conversationId) <= 1) {
            updateConversationTitleRaw(
                conversationId = message.conversationId,
                newTitle = autoTitleIfFirstUserMessage,
                updatedAt = now
            )
        } else {
            updateConversationUpdatedAt(message.conversationId, now)
        }
        return combinedIds
    }

    /**
     * Atomically appends a new [QuestionVersionEntity] to an existing user message without
     * overwriting or deleting prior versions, links existing/reused and/or promoted draft
     * attachments, marks linked attachments COMMITTED, and switches the message's active pointer
     * to the newly created version.
     *
     * Returns `null` if [messageId] does not exist as a user message in [conversationId] or if
     * [newVersionId] already belongs to a different message. Idempotent if [newVersionId] already
     * belongs to [messageId].
     */
    @Transaction
    suspend fun createQuestionVersionAndPromoteDraftAtomically(
        conversationId: String,
        messageId: String,
        newVersionId: String,
        newContent: String,
        explicitAttachmentIds: List<String>,
        promoteDraftAttachments: Boolean,
        generationStatus: String,
        now: Long,
        metadataOnlyAttachments: List<AttachmentEntity> = emptyList()
    ): QuestionVersionEntity? {
        val userMsg = getMessageById(messageId) ?: return null
        if (userMsg.conversationId != conversationId || userMsg.role != "user") return null

        val existingVersion = getQuestionVersionById(newVersionId)
        if (existingVersion != null) {
            if (existingVersion.messageId != messageId) return null
            updateUserMessageActiveRaw(
                messageId = messageId,
                content = existingVersion.content,
                versionId = existingVersion.versionId,
                generationStatus = generationStatus
            )
            return existingVersion
        }

        if (metadataOnlyAttachments.isNotEmpty()) {
            insertAttachmentsIfAbsent(metadataOnlyAttachments)
        }

        val combinedIds = buildList {
            addAll(explicitAttachmentIds)
            if (promoteDraftAttachments) {
                addAll(getDraftAttachmentIdsForConversation(conversationId))
            }
            addAll(metadataOnlyAttachments.map { it.attachmentId })
        }.distinct()

        for (attId in combinedIds) {
            val lifecycle = getAttachmentLifecycleStateRaw(attId)
                ?: throw IllegalArgumentException("Cannot link non-existent attachment: $attId")
            require(
                lifecycle != AttachmentLifecycleState.PENDING_DELETE &&
                    lifecycle != AttachmentLifecycleState.DELETING
            ) {
                "Cannot link attachment in $lifecycle state: $attId"
            }
        }

        val nextIndex = (getMaxQuestionVersionIndex(messageId) ?: -1) + 1
        val newVersion = QuestionVersionEntity(
            versionId = newVersionId,
            messageId = messageId,
            versionIndex = nextIndex,
            content = newContent,
            createdAt = now
        )
        upsertQuestionVersions(listOf(newVersion))

        if (combinedIds.isNotEmpty()) {
            val links = combinedIds.mapIndexed { order, attId ->
                QuestionVersionAttachmentEntity(
                    questionVersionId = newVersionId,
                    attachmentId = attId,
                    displayOrder = order,
                    attachedAt = now
                )
            }
            upsertQuestionVersionAttachments(links)
            markAttachmentsCommitted(combinedIds)
        }

        if (promoteDraftAttachments) {
            clearDraftAttachmentsForConversation(conversationId)
        }

        updateUserMessageActiveRaw(
            messageId = messageId,
            content = newContent,
            versionId = newVersionId,
            generationStatus = generationStatus
        )
        updateConversationUpdatedAt(conversationId, now)
        return newVersion
    }

    /**
     * Atomically selects an existing [QuestionVersionEntity] for a user message without
     * modifying or destroying any other version. Enforces same-conversation and same-message
     * ownership strictly.
     */
    @Transaction
    suspend fun selectQuestionVersionAtomically(
        conversationId: String,
        messageId: String,
        versionId: String
    ): Boolean {
        val userMsg = getMessageById(messageId) ?: return false
        if (userMsg.conversationId != conversationId || userMsg.role != "user") return false
        val version = getQuestionVersionById(versionId) ?: return false
        if (version.messageId != messageId) return false
        updateUserMessageSelectionRaw(
            messageId = messageId,
            content = version.content,
            versionId = version.versionId
        )
        return true
    }

    /**
     * Atomically appends a new [AnswerVersionEntity] to an assistant message, enforcing strict
     * ownership validation when [questionVersionId] is supplied:
     * - If [questionVersionId] is non-null, it MUST exist, belong to a user message in the SAME
     *   [conversationId], and match `assistantMessage.parentUserMessageId` when present.
     * - If [questionVersionId] is null, `questionVersionId` remains null and
     *   [questionContentSnapshot] is preserved without silently binding to an unrelated version.
     *
     * Authoritatively updates `activeAnswerId` and keeps `activeAnswerIndex` synchronized.
     * Idempotent if [answerId] already exists for [assistantMessageId].
     */
    @Transaction
    suspend fun appendAnswerVersionAtomically(
        conversationId: String,
        assistantMessageId: String,
        answerId: String,
        questionVersionId: String?,
        questionContentSnapshot: String,
        content: String,
        reasoningContent: String?,
        thoughtDurationSeconds: Int?,
        providerType: String?,
        modelName: String?,
        generationStatus: String,
        createdAt: Long
    ): AnswerVersionEntity? {
        val assistantMsg = getMessageById(assistantMessageId) ?: return null
        if (assistantMsg.conversationId != conversationId || assistantMsg.role != "assistant") {
            return null
        }

        val existing = getAnswerVersionById(answerId)
        if (existing != null) {
            if (existing.assistantMessageId != assistantMessageId) return null
            val orderedIds = getOrderedAnswerIds(assistantMessageId)
            val idx = orderedIds.indexOf(existing.answerId).coerceAtLeast(0)
            updateAssistantMessageActiveRaw(
                assistantMessageId = assistantMessageId,
                content = existing.content,
                reasoningContent = existing.reasoningContent,
                thoughtDurationSeconds = existing.thoughtDurationSeconds,
                answerId = existing.answerId,
                answerIndex = idx,
                generationStatus = existing.generationStatus
            )
            return existing
        }

        val resolvedQv: QuestionVersionEntity? = if (questionVersionId != null) {
            if (questionVersionId.isBlank()) return null
            val qv = getQuestionVersionById(questionVersionId) ?: return null
            val qvOwner = getMessageById(qv.messageId) ?: return null
            if (qvOwner.conversationId != conversationId || qvOwner.role != "user") return null
            if (assistantMsg.parentUserMessageId != null && qv.messageId != assistantMsg.parentUserMessageId) {
                return null
            }
            qv
        } else {
            null
        }

        val effectiveSnapshot = questionContentSnapshot.ifEmpty { resolvedQv?.content ?: "" }
        val nextIndex = (getMaxAnswerIndex(assistantMessageId) ?: -1) + 1
        val entity = AnswerVersionEntity(
            answerId = answerId,
            assistantMessageId = assistantMessageId,
            questionVersionId = resolvedQv?.versionId,
            answerIndex = nextIndex,
            questionContentSnapshot = effectiveSnapshot,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            providerType = providerType,
            modelName = modelName,
            generationStatus = generationStatus,
            createdAt = createdAt
        )
        upsertAnswerVersions(listOf(entity))

        val orderedIds = getOrderedAnswerIds(assistantMessageId)
        val authoritativeIdx = orderedIds.indexOf(answerId).coerceAtLeast(0)
        updateAssistantMessageActiveRaw(
            assistantMessageId = assistantMessageId,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            answerId = answerId,
            answerIndex = authoritativeIdx,
            generationStatus = generationStatus
        )
        updateConversationUpdatedAt(conversationId, createdAt)
        return entity
    }

    /**
     * Atomically selects an assistant answer version by its authoritative [answerId], updating
     * both `activeAnswerId` and synchronized `activeAnswerIndex`.
     *
     * When [syncPairedUserMessage] is true and the selected answer holds a valid
     * `questionVersionId` belonging to the paired user message in the same conversation, that
     * user message's active question version is synchronized in the same transaction. Never
     * guesses or falls back to an unrelated question version by index.
     */
    @Transaction
    suspend fun selectAnswerByIdAtomically(
        conversationId: String,
        assistantMessageId: String,
        answerId: String,
        syncPairedUserMessage: Boolean = true
    ): Boolean {
        val assistantMsg = getMessageById(assistantMessageId) ?: return false
        if (assistantMsg.conversationId != conversationId || assistantMsg.role != "assistant") {
            return false
        }

        val orderedIds = getOrderedAnswerIds(assistantMessageId)
        val idx = orderedIds.indexOf(answerId)
        if (idx < 0) return false

        val selectedAnswer = getAnswerVersionById(answerId) ?: return false
        if (selectedAnswer.assistantMessageId != assistantMessageId) return false

        updateAssistantMessageActiveRaw(
            assistantMessageId = assistantMessageId,
            content = selectedAnswer.content,
            reasoningContent = selectedAnswer.reasoningContent,
            thoughtDurationSeconds = selectedAnswer.thoughtDurationSeconds,
            answerId = selectedAnswer.answerId,
            answerIndex = idx,
            generationStatus = selectedAnswer.generationStatus
        )

        if (syncPairedUserMessage) {
            val linkedQvId = selectedAnswer.questionVersionId
            if (!linkedQvId.isNullOrBlank()) {
                val linkedQv = getQuestionVersionById(linkedQvId)
                if (linkedQv != null) {
                    val ownerMsg = getMessageById(linkedQv.messageId)
                    val matchesParent = assistantMsg.parentUserMessageId == null ||
                        ownerMsg?.id == assistantMsg.parentUserMessageId
                    if (ownerMsg != null &&
                        ownerMsg.conversationId == conversationId &&
                        ownerMsg.role == "user" &&
                        matchesParent
                    ) {
                        updateUserMessageSelectionRaw(
                            messageId = ownerMsg.id,
                            content = linkedQv.content,
                            versionId = linkedQv.versionId
                        )
                    }
                }
            }
        }
        return true
    }

    /**
     * Atomically creates an assistant message (and optional initial [AnswerVersionEntity]) inside a
     * single Room transaction with strict conversation/parent/question-version ownership checks.
     *
     * Idempotent on repeated calls with the same [messageId] and [initialAnswerId] without ever
     * overwriting non-assistant messages or destructively rolling back pre-existing history.
     */
    @Transaction
    suspend fun createAssistantMessageAtomically(
        conversationId: String,
        parentUserMessageId: String?,
        messageId: String,
        initialAnswerId: String,
        questionVersionId: String?,
        questionContentSnapshot: String,
        content: String,
        reasoningContent: String?,
        thoughtDurationSeconds: Int?,
        providerType: String?,
        modelName: String?,
        generationStatus: String,
        now: Long
    ): Boolean {
        if (!conversationExistsRaw(conversationId)) return false

        if (parentUserMessageId != null) {
            val parent = getMessageById(parentUserMessageId) ?: return false
            if (parent.conversationId != conversationId || parent.role != "user") return false
        }

        val hasInitialAnswer = content.isNotEmpty() || !reasoningContent.isNullOrEmpty()
        val resolvedQv: QuestionVersionEntity? = if (hasInitialAnswer && questionVersionId != null) {
            if (questionVersionId.isBlank()) return false
            val qv = getQuestionVersionById(questionVersionId) ?: return false
            val qvOwner = getMessageById(qv.messageId) ?: return false
            if (qvOwner.conversationId != conversationId || qvOwner.role != "user") return false
            if (parentUserMessageId != null && qv.messageId != parentUserMessageId) return false
            qv
        } else {
            null
        }

        val existingMessage = getMessageById(messageId)
        if (existingMessage != null) {
            if (existingMessage.conversationId != conversationId || existingMessage.role != "assistant") {
                return false
            }
            if (hasInitialAnswer) {
                val existingAnswer = getAnswerVersionById(initialAnswerId)
                if (existingAnswer != null) {
                    return existingAnswer.assistantMessageId == messageId
                }
                val appended = appendAnswerVersionAtomically(
                    conversationId = conversationId,
                    assistantMessageId = messageId,
                    answerId = initialAnswerId,
                    questionVersionId = resolvedQv?.versionId,
                    questionContentSnapshot = questionContentSnapshot,
                    content = content,
                    reasoningContent = reasoningContent,
                    thoughtDurationSeconds = thoughtDurationSeconds,
                    providerType = providerType,
                    modelName = modelName,
                    generationStatus = generationStatus,
                    createdAt = now
                )
                return appended != null
            }
            return true
        }

        if (hasInitialAnswer) {
            val existingAnswer = getAnswerVersionById(initialAnswerId)
            if (existingAnswer != null) {
                return false
            }
        }

        val effectiveSnapshot = questionContentSnapshot.ifEmpty { resolvedQv?.content ?: "" }
        insertMessage(
            MessageEntity(
                id = messageId,
                conversationId = conversationId,
                role = "assistant",
                content = content,
                reasoningContent = reasoningContent,
                thoughtDurationSeconds = thoughtDurationSeconds,
                createdAt = now,
                activeQuestionVersionId = null,
                activeAnswerId = if (hasInitialAnswer) initialAnswerId else null,
                activeAnswerIndex = 0,
                parentUserMessageId = parentUserMessageId,
                generationStatus = generationStatus
            )
        )

        if (hasInitialAnswer) {
            upsertAnswerVersions(
                listOf(
                    AnswerVersionEntity(
                        answerId = initialAnswerId,
                        assistantMessageId = messageId,
                        questionVersionId = resolvedQv?.versionId,
                        answerIndex = 0,
                        questionContentSnapshot = effectiveSnapshot,
                        content = content,
                        reasoningContent = reasoningContent,
                        thoughtDurationSeconds = thoughtDurationSeconds,
                        providerType = providerType,
                        modelName = modelName,
                        generationStatus = generationStatus,
                        createdAt = now
                    )
                )
            )
        }

        updateConversationUpdatedAt(conversationId, now)
        return true
    }

    /**
     * Atomically resolves [targetIndex] and selects that answer version in a single transaction,
     * eliminating check-then-act index races.
     */
    @Transaction
    suspend fun selectAnswerByIndexAtomically(
        conversationId: String,
        assistantMessageId: String,
        targetIndex: Int,
        syncPairedUserMessage: Boolean = true
    ): Boolean {
        if (targetIndex < 0) return false
        val orderedIds = getOrderedAnswerIds(assistantMessageId)
        val targetAnswerId = orderedIds.getOrNull(targetIndex) ?: return false
        return selectAnswerByIdAtomically(
            conversationId = conversationId,
            assistantMessageId = assistantMessageId,
            answerId = targetAnswerId,
            syncPairedUserMessage = syncPairedUserMessage
        )
    }

    /**
     * Atomically updates ONLY `generationStatus` on a message belonging to [conversationId],
     * optionally guarding on [expectedCurrentStatus], without touching content or version links.
     */
    @Transaction
    suspend fun updateMessageGenerationStatusAtomically(
        conversationId: String,
        messageId: String,
        newStatus: String,
        expectedCurrentStatus: String? = null
    ): Boolean {
        val msg = getMessageById(messageId) ?: return false
        if (msg.conversationId != conversationId) return false
        if (expectedCurrentStatus != null && msg.generationStatus != expectedCurrentStatus) {
            return false
        }
        if (msg.generationStatus != newStatus) {
            updateMessageGenerationStatusRaw(messageId, newStatus)
        }
        return true
    }

    /**
     * Recovers any messages in [conversationId] that remained stuck in `GENERATING` after an
     * interrupted process/stream without altering message content or historical versions.
     */
    @Transaction
    suspend fun recoverInterruptedGeneratingMessagesAtomically(
        conversationId: String,
        targetStatus: String = "FAILED"
    ): Int {
        return recoverInterruptedGeneratingMessagesRaw(conversationId, targetStatus)
    }

    /**
     * Reconciles active question/answer pointers on [messageId] so they never reference missing
     * or cross-message rows and so `activeAnswerId`, `activeAnswerIndex`, and displayed active
     * content always agree.
     */
    @Transaction
    suspend fun reconcileActiveVersions(messageId: String) {
        val msg = getMessageById(messageId) ?: return
        if (msg.role == "user") {
            val qvIds = getOrderedQuestionVersionIds(messageId)
            val validQvId = msg.activeQuestionVersionId?.takeIf { it in qvIds } ?: qvIds.lastOrNull()
            if (validQvId != msg.activeQuestionVersionId) {
                if (validQvId != null) {
                    val qv = getQuestionVersionById(validQvId)
                    if (qv != null) {
                        updateUserMessageSelectionRaw(messageId, qv.content, validQvId)
                    } else {
                        updateActiveQuestionVersionIdRaw(messageId, null)
                    }
                } else {
                    updateActiveQuestionVersionIdRaw(messageId, null)
                }
            }
            if (msg.activeAnswerId != null || msg.activeAnswerIndex != 0) {
                updateActiveAnswerRaw(messageId, null, 0)
            }
        } else if (msg.role == "assistant") {
            val ansIds = getOrderedAnswerIds(messageId)
            val resolvedIdx = if (ansIds.isEmpty()) {
                0
            } else {
                val byId = msg.activeAnswerId?.let { ansIds.indexOf(it) } ?: -1
                if (byId >= 0) byId else msg.activeAnswerIndex.coerceIn(0, ansIds.lastIndex)
            }
            val resolvedId = ansIds.getOrNull(resolvedIdx)
            if (resolvedId != msg.activeAnswerId || resolvedIdx != msg.activeAnswerIndex) {
                val resolvedAnswer = resolvedId?.let { getAnswerVersionById(it) }
                if (resolvedAnswer != null) {
                    updateAssistantMessageActiveRaw(
                        assistantMessageId = messageId,
                        content = resolvedAnswer.content,
                        reasoningContent = resolvedAnswer.reasoningContent,
                        thoughtDurationSeconds = resolvedAnswer.thoughtDurationSeconds,
                        answerId = resolvedAnswer.answerId,
                        answerIndex = resolvedIdx,
                        generationStatus = resolvedAnswer.generationStatus
                    )
                } else {
                    updateActiveAnswerRaw(messageId, resolvedId, resolvedIdx)
                }
            }
            if (msg.activeQuestionVersionId != null) {
                updateActiveQuestionVersionIdRaw(messageId, null)
            }
        }
    }

    @Transaction
    suspend fun persistNormalizedMessageAtomically(
        entity: MessageEntity,
        questionVersions: List<QuestionVersionEntity>,
        attachments: List<AttachmentEntity>,
        questionVersionAttachments: List<QuestionVersionAttachmentEntity>,
        answerVersions: List<AnswerVersionEntity>
    ) {
        if (questionVersionAttachments.isNotEmpty()) {
            val distinctAttIds = questionVersionAttachments.map { it.attachmentId }.distinct()
            for (attId in distinctAttIds) {
                val existingState = getAttachmentLifecycleStateRaw(attId)
                require(existingState != AttachmentLifecycleState.DELETING) {
                    "Cannot link attachment currently being physically deleted: $attId"
                }
            }
        }
        insertMessage(entity)
        if (questionVersions.isNotEmpty()) {
            upsertQuestionVersions(questionVersions)
        }
        if (attachments.isNotEmpty()) {
            // Preserve existing migrated AttachmentEntity metadata (sha256, storageRef, availabilityStatus)
            insertAttachmentsIfAbsent(attachments)
        }
        if (questionVersionAttachments.isNotEmpty()) {
            upsertQuestionVersionAttachments(questionVersionAttachments)
            markAttachmentsCommitted(questionVersionAttachments.map { it.attachmentId }.distinct())
        }
        if (answerVersions.isNotEmpty()) {
            upsertAnswerVersions(answerVersions)
        }
        reconcileActiveVersions(entity.id)
    }

    /**
     * Atomically deletes a conversation (removing answer versions first to satisfy the
     * `ON DELETE NO ACTION` FK on `answer_versions.questionVersionId` before cascading messages
     * and question versions) and marks only newly unreferenced attachments as `PENDING_DELETE`.
     *
     * Performs ZERO filesystem I/O; returns attachment IDs now marked `PENDING_DELETE` for
     * post-transaction physical cleanup.
     */
    @Transaction
    suspend fun deleteConversationAndMarkOrphansAtomically(conversationId: String): List<String> {
        val candidateIds = getConversationAttachmentIds(conversationId)
        deleteAnswerVersionsForConversation(conversationId)
        deleteConversationRow(conversationId)
        val markedForGc = mutableListOf<String>()
        for (attId in candidateIds) {
            if (getAttachmentReferenceCountRaw(attId) == 0) {
                markAttachmentPendingDeleteRaw(attId)
                markedForGc.add(attId)
            }
        }
        return markedForGc
    }

    /**
     * Atomically deletes all conversations in [workspaceId] respecting `answer_versions`
     * `ON DELETE NO ACTION` FK constraints and marks newly unreferenced attachments `PENDING_DELETE`.
     */
    @Transaction
    suspend fun deleteConversationsForWorkspaceAndMarkOrphansAtomically(workspaceId: String): List<String> {
        val convIds = getConversationIdsForWorkspace(workspaceId)
        val allMarked = LinkedHashSet<String>()
        for (convId in convIds) {
            allMarked.addAll(deleteConversationAndMarkOrphansAtomically(convId))
        }
        return allMarked.toList()
    }

    /**
     * Atomically deletes a single message (respecting `ON DELETE NO ACTION` if historical answers
     * still reference its question versions) and marks only newly unreferenced attachments as
     * `PENDING_DELETE`. Performs ZERO filesystem I/O.
     */
    @Transaction
    suspend fun deleteMessageAndMarkOrphansAtomically(messageId: String): List<String> {
        return deleteMessageAndMarkOrphansCheckedAtomically(messageId).markedForGc
    }

    /**
     * Same as [deleteMessageAndMarkOrphansAtomically] but also returns whether [messageId] existed
     * inside the transaction, eliminating check-then-act existence races.
     */
    @Transaction
    suspend fun deleteMessageAndMarkOrphansCheckedAtomically(messageId: String): EntityDeletionResult {
        if (getMessageById(messageId) == null) {
            return EntityDeletionResult(deleted = false, markedForGc = emptyList())
        }
        val candidateIds = getMessageAttachmentIds(messageId)
        deleteMessageById(messageId)
        val markedForGc = mutableListOf<String>()
        for (attId in candidateIds) {
            if (getAttachmentReferenceCountRaw(attId) == 0) {
                markAttachmentPendingDeleteRaw(attId)
                markedForGc.add(attId)
            }
        }
        return EntityDeletionResult(deleted = true, markedForGc = markedForGc)
    }

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessageById(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesForConversation(conversationId: String)
}

@Dao
interface AttachmentDao {
    @Upsert
    suspend fun upsertAttachment(attachment: AttachmentEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAttachmentIfAbsent(attachment: AttachmentEntity): Long

    @Upsert
    suspend fun upsertAttachments(attachments: List<AttachmentEntity>)

    @Query("SELECT * FROM attachments WHERE attachmentId = :attachmentId LIMIT 1")
    suspend fun getAttachmentById(attachmentId: String): AttachmentEntity?

    @Query("SELECT * FROM attachments WHERE sha256 = :sha256 AND availabilityStatus = 'AVAILABLE' LIMIT 1")
    suspend fun findAvailableBySha256(sha256: String): AttachmentEntity?

    @Query("SELECT * FROM attachments ORDER BY createdAt DESC")
    suspend fun getAllAttachments(): List<AttachmentEntity>

    @Query("SELECT attachmentId FROM attachments")
    suspend fun getAllAttachmentIds(): List<String>

    @Query("SELECT * FROM attachments WHERE availabilityStatus = :status ORDER BY createdAt DESC")
    suspend fun getAttachmentsByAvailability(status: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE lifecycleState = :state ORDER BY createdAt ASC")
    suspend fun getAttachmentsByLifecycleState(state: String): List<AttachmentEntity>

    @Query("UPDATE attachments SET availabilityStatus = :status, migrationNotes = :notes WHERE attachmentId = :attachmentId")
    suspend fun updateAvailability(attachmentId: String, status: String, notes: String? = null)

    @Query(
        """
        UPDATE attachments
        SET availabilityStatus = :status,
            migrationNotes = COALESCE(:notes, migrationNotes)
        WHERE attachmentId = :attachmentId
          AND lifecycleState NOT IN ('PENDING_DELETE', 'DELETING')
        """
    )
    suspend fun updateAvailabilityIfActive(attachmentId: String, status: String, notes: String? = null)

    @Query("UPDATE attachments SET lifecycleState = :state WHERE attachmentId = :attachmentId")
    suspend fun updateLifecycleState(attachmentId: String, state: String)

    @Query(
        """
        UPDATE attachments
        SET lifecycleState = 'COMMITTED'
        WHERE lifecycleState IN ('PENDING_DELETE', 'DELETING')
          AND EXISTS (SELECT 1 FROM question_version_attachments qva WHERE qva.attachmentId = attachments.attachmentId)
        """
    )
    suspend fun restorePendingToCommittedWhereReferenced(): Int

    @Query(
        """
        UPDATE attachments
        SET lifecycleState = 'DRAFT'
        WHERE lifecycleState IN ('PENDING_DELETE', 'DELETING')
          AND NOT EXISTS (SELECT 1 FROM question_version_attachments qva WHERE qva.attachmentId = attachments.attachmentId)
          AND EXISTS (SELECT 1 FROM draft_attachments da WHERE da.attachmentId = attachments.attachmentId)
        """
    )
    suspend fun restorePendingToDraftWhereReferenced(): Int

    @Query(
        """
        UPDATE attachments
        SET lifecycleState = 'PENDING_DELETE'
        WHERE lifecycleState = 'DELETING'
          AND NOT EXISTS (SELECT 1 FROM question_version_attachments qva WHERE qva.attachmentId = attachments.attachmentId)
          AND NOT EXISTS (SELECT 1 FROM draft_attachments da WHERE da.attachmentId = attachments.attachmentId)
        """
    )
    suspend fun recoverInterruptedDeletingToPending(): Int

    @Query(
        """
        UPDATE attachments
        SET lifecycleState = 'PENDING_DELETE'
        WHERE lifecycleState NOT IN ('PENDING_DELETE', 'DELETING')
          AND createdAt <= :cutoffEpochMs
          AND NOT EXISTS (SELECT 1 FROM question_version_attachments qva WHERE qva.attachmentId = attachments.attachmentId)
          AND NOT EXISTS (SELECT 1 FROM draft_attachments da WHERE da.attachmentId = attachments.attachmentId)
        """
    )
    suspend fun markAgedUnreferencedPendingDelete(cutoffEpochMs: Long): Int

    @Query(
        """
        SELECT a.* FROM attachments a
        WHERE a.lifecycleState = 'PENDING_DELETE'
          AND NOT EXISTS (SELECT 1 FROM question_version_attachments qva WHERE qva.attachmentId = a.attachmentId)
          AND NOT EXISTS (SELECT 1 FROM draft_attachments da WHERE da.attachmentId = a.attachmentId)
        ORDER BY a.createdAt ASC
        """
    )
    suspend fun getUnreferencedPendingDeleteAttachments(): List<AttachmentEntity>

    @Query("SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId")
    suspend fun getQuestionVersionReferenceCount(attachmentId: String): Int

    @Query("SELECT COUNT(*) FROM draft_attachments WHERE attachmentId = :attachmentId")
    suspend fun getDraftReferenceCount(attachmentId: String): Int

    @Query(
        """
        SELECT (
            (SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId) +
            (SELECT COUNT(*) FROM draft_attachments WHERE attachmentId = :attachmentId)
        )
        """
    )
    suspend fun getTotalReferenceCount(attachmentId: String): Int

    @Query(
        """
        SELECT a.* FROM attachments a
        WHERE NOT EXISTS (SELECT 1 FROM question_version_attachments qva WHERE qva.attachmentId = a.attachmentId)
          AND NOT EXISTS (SELECT 1 FROM draft_attachments da WHERE da.attachmentId = a.attachmentId)
        """
    )
    suspend fun getUnreferencedAttachments(): List<AttachmentEntity>

    @Query("DELETE FROM attachments WHERE attachmentId = :attachmentId")
    suspend fun deleteAttachmentById(attachmentId: String)

    /**
     * Atomically transitions [attachmentId] to `PENDING_DELETE` ONLY IF it currently has zero
     * references across both `question_version_attachments` and `draft_attachments`.
     */
    @Transaction
    suspend fun markPendingDeleteIfUnreferenced(attachmentId: String): Boolean {
        val existing = getAttachmentById(attachmentId) ?: return false
        if (existing.lifecycleState == AttachmentLifecycleState.DELETING) return true
        if (getTotalReferenceCount(attachmentId) > 0) return false
        if (existing.lifecycleState != AttachmentLifecycleState.PENDING_DELETE) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.PENDING_DELETE)
        }
        return true
    }

    /**
     * Atomically restores a `PENDING_DELETE` (or mismatched) attachment to `COMMITTED` or `DRAFT`
     * if a live reference exists.
     */
    @Transaction
    suspend fun restoreActiveLifecycleIfReferenced(attachmentId: String): Boolean {
        val qvRefs = getQuestionVersionReferenceCount(attachmentId)
        if (qvRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.COMMITTED)
            return true
        }
        val draftRefs = getDraftReferenceCount(attachmentId)
        if (draftRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.DRAFT)
            return true
        }
        return false
    }

    /**
     * Transactionally reconciles `PENDING_DELETE` and interrupted `DELETING` rows using set-based
     * SQL operations (avoiding N+1 query loops under SQLite write locks):
     * 1. Restores any `PENDING_DELETE`/`DELETING` attachment that acquired a live reference.
     * 2. Recovers unreferenced interrupted `DELETING` rows back to `PENDING_DELETE`.
     * 3. Optionally marks unreferenced attachments older than [sweepUnreferencedBeforeEpochMs]
     *    as `PENDING_DELETE`.
     * 4. Returns all currently unreferenced `PENDING_DELETE` rows ready for physical cleanup.
     */
    @Transaction
    suspend fun reconcileAndCollectPendingDeleteCandidates(
        sweepUnreferencedBeforeEpochMs: Long? = null
    ): List<AttachmentEntity> {
        restorePendingToCommittedWhereReferenced()
        restorePendingToDraftWhereReferenced()
        recoverInterruptedDeletingToPending()

        if (sweepUnreferencedBeforeEpochMs != null) {
            markAgedUnreferencedPendingDelete(sweepUnreferencedBeforeEpochMs)
        }

        return getUnreferencedPendingDeleteAttachments()
    }

    /**
     * Atomically claims an unreferenced `PENDING_DELETE` (or interrupted `DELETING`) attachment
     * for physical deletion by transitioning its lifecycle state to `DELETING` inside a Room
     * transaction. Because all reference-creating writers reject `DELETING` rows inside their own
     * transactions, this mathematically closes the TOCTOU race between GC and concurrent linking.
     *
     * Returns the claimed [AttachmentEntity] if eligible for physical deletion, or `null` if the
     * row was missing, not pending deletion, or acquired a live reference (in which case its
     * lifecycle state is restored to `COMMITTED` or `DRAFT`).
     */
    @Transaction
    suspend fun claimForPhysicalDeletion(attachmentId: String): AttachmentEntity? {
        val row = getAttachmentById(attachmentId) ?: return null
        val qvRefs = getQuestionVersionReferenceCount(attachmentId)
        val draftRefs = getDraftReferenceCount(attachmentId)
        if (qvRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.COMMITTED)
            return null
        }
        if (draftRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.DRAFT)
            return null
        }
        if (row.lifecycleState != AttachmentLifecycleState.PENDING_DELETE &&
            row.lifecycleState != AttachmentLifecycleState.DELETING
        ) {
            return null
        }
        if (row.lifecycleState != AttachmentLifecycleState.DELETING) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.DELETING)
        }
        return row.copy(lifecycleState = AttachmentLifecycleState.DELETING)
    }

    /**
     * Reverts a `DELETING` row back to `PENDING_DELETE` if physical deletion failed transiently,
     * preserving deterministic retry on the next GC cycle.
     */
    @Transaction
    suspend fun revertDeletingToPendingDelete(attachmentId: String) {
        val row = getAttachmentById(attachmentId) ?: return
        if (row.lifecycleState == AttachmentLifecycleState.DELETING) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.PENDING_DELETE)
        }
    }

    /**
     * Final pre-delete gate retained for compatibility. Checks eligibility without mutating to
     * `DELETING`; production GC should use [claimForPhysicalDeletion].
     */
    @Transaction
    suspend fun isEligibleForPhysicalDeletion(attachmentId: String): Boolean {
        val row = getAttachmentById(attachmentId) ?: return false
        val qvRefs = getQuestionVersionReferenceCount(attachmentId)
        val draftRefs = getDraftReferenceCount(attachmentId)
        if (qvRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.COMMITTED)
            return false
        }
        if (draftRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.DRAFT)
            return false
        }
        return row.lifecycleState == AttachmentLifecycleState.PENDING_DELETE ||
            row.lifecycleState == AttachmentLifecycleState.DELETING
    }

    /**
     * Final metadata cleanup step executed AFTER physical blob deletion completes.
     * Re-verifies inside a transaction that the row is still `DELETING` (or `PENDING_DELETE`)
     * and unreferenced; if referenced again in the meantime, restores lifecycle state and refuses
     * to delete metadata.
     */
    @Transaction
    suspend fun finalizeMetadataDeleteIfStillPendingAndUnreferenced(attachmentId: String): Boolean {
        val row = getAttachmentById(attachmentId) ?: return false
        val qvRefs = getQuestionVersionReferenceCount(attachmentId)
        val draftRefs = getDraftReferenceCount(attachmentId)
        if (qvRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.COMMITTED)
            return false
        }
        if (draftRefs > 0) {
            updateLifecycleState(attachmentId, AttachmentLifecycleState.DRAFT)
            return false
        }
        if (row.lifecycleState != AttachmentLifecycleState.DELETING &&
            row.lifecycleState != AttachmentLifecycleState.PENDING_DELETE
        ) {
            return false
        }
        deleteAttachmentById(attachmentId)
        return true
    }
}

@Dao
interface QuestionVersionDao {
    @Upsert
    suspend fun upsertQuestionVersion(version: QuestionVersionEntity)

    @Upsert
    suspend fun upsertQuestionVersions(versions: List<QuestionVersionEntity>)

    @Query("SELECT * FROM question_versions WHERE versionId = :versionId LIMIT 1")
    suspend fun getQuestionVersionById(versionId: String): QuestionVersionEntity?

    @Query("SELECT * FROM question_versions WHERE messageId = :messageId ORDER BY versionIndex ASC")
    suspend fun getVersionsForMessage(messageId: String): List<QuestionVersionEntity>

    @Transaction
    @Query("SELECT * FROM question_versions WHERE messageId = :messageId ORDER BY versionIndex ASC")
    suspend fun getVersionsWithAttachmentsForMessage(messageId: String): List<QuestionVersionWithAttachments>

    @Upsert
    suspend fun upsertQuestionVersionAttachment(link: QuestionVersionAttachmentEntity)

    @Upsert
    suspend fun upsertQuestionVersionAttachments(links: List<QuestionVersionAttachmentEntity>)

    @Query("SELECT * FROM question_version_attachments WHERE questionVersionId = :questionVersionId ORDER BY displayOrder ASC")
    suspend fun getAttachmentLinksForVersion(questionVersionId: String): List<QuestionVersionAttachmentEntity>

    @Query("SELECT attachmentId FROM question_version_attachments WHERE questionVersionId = :questionVersionId ORDER BY displayOrder ASC")
    suspend fun getAttachmentIdsForVersion(questionVersionId: String): List<String>

    @Query("SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId")
    suspend fun countReferencesToAttachment(attachmentId: String): Int

    @Query(
        """
        SELECT (
            (SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId) +
            (SELECT COUNT(*) FROM draft_attachments WHERE attachmentId = :attachmentId)
        )
        """
    )
    suspend fun getTotalReferenceCountForAttachment(attachmentId: String): Int

    @Query("UPDATE attachments SET lifecycleState = 'PENDING_DELETE' WHERE attachmentId = :attachmentId")
    suspend fun markAttachmentPendingDelete(attachmentId: String)

    @Query("DELETE FROM question_version_attachments WHERE questionVersionId = :questionVersionId AND attachmentId = :attachmentId")
    suspend fun unlinkAttachment(questionVersionId: String, attachmentId: String)

    @Query("DELETE FROM question_versions WHERE versionId = :versionId")
    suspend fun deleteQuestionVersion(versionId: String)

    @Query("SELECT versionId FROM question_versions WHERE messageId = :messageId ORDER BY versionIndex ASC, createdAt ASC")
    suspend fun getOrderedVersionIdsForMessage(messageId: String): List<String>

    @Query("SELECT activeQuestionVersionId FROM messages WHERE id = :messageId LIMIT 1")
    suspend fun getCurrentActiveQuestionVersionId(messageId: String): String?

    @Query("UPDATE messages SET activeQuestionVersionId = :versionId WHERE id = :messageId")
    suspend fun updateMessageActiveQuestionVersion(messageId: String, versionId: String?)

    @Query("UPDATE messages SET content = :content, activeQuestionVersionId = :versionId WHERE id = :messageId")
    suspend fun updateMessageActiveQuestionAndContent(messageId: String, versionId: String?, content: String)

    /**
     * Deletes [versionId] (rejected by FK NO ACTION if any historical answer still references it)
     * and reconciles the parent message's `activeQuestionVersionId` ONLY IF the deleted version
     * was active (or active pointer was missing/invalid), preserving an untouched active version.
     */
    @Transaction
    suspend fun deleteQuestionVersionAndReconcile(versionId: String) {
        val target = getQuestionVersionById(versionId) ?: return
        val previousActiveId = getCurrentActiveQuestionVersionId(target.messageId)
        deleteQuestionVersion(versionId)
        val remaining = getVersionsForMessage(target.messageId)
        val preserved = previousActiveId?.let { prev -> remaining.firstOrNull { it.versionId == prev } }
        val resolved = preserved ?: remaining.lastOrNull()
        if (resolved != null) {
            if (resolved.versionId != previousActiveId) {
                updateMessageActiveQuestionAndContent(target.messageId, resolved.versionId, resolved.content)
            }
        } else {
            updateMessageActiveQuestionVersion(target.messageId, null)
        }
    }

    /**
     * Deletes [versionId] (preserving `ON DELETE NO ACTION` protection for historical answers),
     * reconciles the parent message's active question pointer without clobbering an untouched
     * active version, and marks only newly unreferenced attachments as `PENDING_DELETE`.
     * Performs ZERO filesystem I/O.
     */
    @Transaction
    suspend fun deleteQuestionVersionAndMarkOrphansAtomically(versionId: String): List<String> {
        return deleteQuestionVersionAndMarkOrphansCheckedAtomically(versionId).markedForGc
    }

    /**
     * Same as [deleteQuestionVersionAndMarkOrphansAtomically] but also returns whether [versionId]
     * existed inside the transaction, eliminating check-then-act existence races.
     */
    @Transaction
    suspend fun deleteQuestionVersionAndMarkOrphansCheckedAtomically(versionId: String): EntityDeletionResult {
        val target = getQuestionVersionById(versionId)
            ?: return EntityDeletionResult(deleted = false, markedForGc = emptyList())
        val previousActiveId = getCurrentActiveQuestionVersionId(target.messageId)
        val candidateIds = getAttachmentIdsForVersion(versionId)
        deleteQuestionVersion(versionId)
        val remaining = getVersionsForMessage(target.messageId)
        val preserved = previousActiveId?.let { prev -> remaining.firstOrNull { it.versionId == prev } }
        val resolved = preserved ?: remaining.lastOrNull()
        if (resolved != null) {
            if (resolved.versionId != previousActiveId) {
                updateMessageActiveQuestionAndContent(target.messageId, resolved.versionId, resolved.content)
            }
        } else {
            updateMessageActiveQuestionVersion(target.messageId, null)
        }
        val markedForGc = mutableListOf<String>()
        for (attId in candidateIds) {
            if (getTotalReferenceCountForAttachment(attId) == 0) {
                markAttachmentPendingDelete(attId)
                markedForGc.add(attId)
            }
        }
        return EntityDeletionResult(deleted = true, markedForGc = markedForGc)
    }
}

@Dao
interface DraftAttachmentDao {
    @Upsert
    suspend fun upsertDraftAttachment(link: DraftAttachmentEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAttachmentRow(attachment: AttachmentEntity)

    @Query("SELECT EXISTS(SELECT 1 FROM conversations WHERE id = :conversationId)")
    suspend fun conversationExists(conversationId: String): Boolean

    @Query("SELECT * FROM attachments WHERE attachmentId = :attachmentId LIMIT 1")
    suspend fun getAttachmentById(attachmentId: String): AttachmentEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM draft_attachments WHERE conversationId = :conversationId AND attachmentId = :attachmentId)")
    suspend fun isAttachedToDraft(conversationId: String, attachmentId: String): Boolean

    @Query("SELECT MAX(displayOrder) FROM draft_attachments WHERE conversationId = :conversationId")
    suspend fun getMaxDisplayOrder(conversationId: String): Int?

    @Query("SELECT attachmentId FROM draft_attachments WHERE conversationId = :conversationId ORDER BY displayOrder ASC")
    suspend fun getDraftAttachmentIdsForConversation(conversationId: String): List<String>

    @Query("SELECT DISTINCT attachmentId FROM draft_attachments WHERE createdAt < :olderThanEpochMs")
    suspend fun getAbandonedDraftAttachmentIds(olderThanEpochMs: Long): List<String>

    @Query("DELETE FROM draft_attachments WHERE createdAt < :olderThanEpochMs")
    suspend fun deleteAbandonedDraftsBefore(olderThanEpochMs: Long): Int

    @Query("SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId")
    suspend fun getQuestionVersionReferenceCount(attachmentId: String): Int

    @Query(
        """
        SELECT (
            (SELECT COUNT(*) FROM question_version_attachments WHERE attachmentId = :attachmentId) +
            (SELECT COUNT(*) FROM draft_attachments WHERE attachmentId = :attachmentId)
        )
        """
    )
    suspend fun getTotalReferenceCountForAttachment(attachmentId: String): Int

    @Query("UPDATE attachments SET lifecycleState = :state WHERE attachmentId = :attachmentId")
    suspend fun updateAttachmentLifecycleState(attachmentId: String, state: String)

    @Transaction
    @Query("SELECT * FROM draft_attachments WHERE conversationId = :conversationId ORDER BY displayOrder ASC")
    fun observeDraftAttachments(conversationId: String): Flow<List<DraftAttachmentWithMetadata>>

    @Transaction
    @Query("SELECT * FROM draft_attachments WHERE conversationId = :conversationId ORDER BY displayOrder ASC")
    suspend fun getDraftAttachments(conversationId: String): List<DraftAttachmentWithMetadata>

    @Query("DELETE FROM draft_attachments WHERE conversationId = :conversationId AND attachmentId = :attachmentId")
    suspend fun removeDraftAttachment(conversationId: String, attachmentId: String)

    @Query("DELETE FROM draft_attachments WHERE conversationId = :conversationId")
    suspend fun clearDraftAttachments(conversationId: String)

    /**
     * Atomically attaches an already-persisted attachment to [conversationId]'s draft composer.
     * Idempotent if already attached; revives `PENDING_DELETE` safely BEFORE GC claims it, and
     * strictly rejects attachments in `DELETING` state to prevent GC TOCTOU races.
     */
    @Transaction
    suspend fun attachExistingToDraftAtomically(
        conversationId: String,
        attachmentId: String,
        now: Long
    ): Boolean {
        if (!conversationExists(conversationId)) return false
        val attachment = getAttachmentById(attachmentId) ?: return false
        if (attachment.lifecycleState == AttachmentLifecycleState.DELETING) {
            return false
        }
        if (!isAttachedToDraft(conversationId, attachmentId)) {
            val nextOrder = (getMaxDisplayOrder(conversationId) ?: -1) + 1
            upsertDraftAttachment(
                DraftAttachmentEntity(
                    conversationId = conversationId,
                    attachmentId = attachmentId,
                    displayOrder = nextOrder,
                    createdAt = now
                )
            )
        }
        if (attachment.lifecycleState == AttachmentLifecycleState.PENDING_DELETE) {
            val targetState = if (getQuestionVersionReferenceCount(attachmentId) > 0) {
                AttachmentLifecycleState.COMMITTED
            } else {
                AttachmentLifecycleState.DRAFT
            }
            updateAttachmentLifecycleState(attachmentId, targetState)
        }
        return true
    }

    /**
     * Atomically inserts a newly imported [AttachmentEntity] in `DRAFT` state and links it to
     * [conversationId]. Returns the assigned `displayOrder`, or `null` (rolling back) if the
     * conversation does not exist.
     */
    @Transaction
    suspend fun insertAndAttachDraftReturningOrderAtomically(
        attachment: AttachmentEntity,
        conversationId: String,
        now: Long
    ): Int? {
        if (!conversationExists(conversationId)) return null
        insertAttachmentRow(attachment.copy(lifecycleState = AttachmentLifecycleState.DRAFT))
        val nextOrder = (getMaxDisplayOrder(conversationId) ?: -1) + 1
        upsertDraftAttachment(
            DraftAttachmentEntity(
                conversationId = conversationId,
                attachmentId = attachment.attachmentId,
                displayOrder = nextOrder,
                createdAt = now
            )
        )
        return nextOrder
    }

    /**
     * Atomically inserts a newly imported [AttachmentEntity] in `DRAFT` state and links it to
     * [conversationId]. Returns `false` (rolling back) if the conversation does not exist.
     */
    @Transaction
    suspend fun insertAndAttachDraftAtomically(
        attachment: AttachmentEntity,
        conversationId: String,
        now: Long
    ): Boolean {
        return insertAndAttachDraftReturningOrderAtomically(attachment, conversationId, now) != null
    }

    /**
     * Atomically detaches [attachmentId] from [conversationId]'s draft and marks it
     * `PENDING_DELETE` ONLY IF it has zero remaining references across all drafts and question
     * versions. Returns `true` if marked `PENDING_DELETE`, `false` if still referenced elsewhere.
     */
    @Transaction
    suspend fun detachFromDraftAndMarkIfUnreferencedAtomically(
        conversationId: String,
        attachmentId: String
    ): Boolean {
        removeDraftAttachment(conversationId, attachmentId)
        if (getTotalReferenceCountForAttachment(attachmentId) == 0) {
            updateAttachmentLifecycleState(attachmentId, AttachmentLifecycleState.PENDING_DELETE)
            return true
        }
        return false
    }

    /**
     * Atomically clears all draft links for [conversationId] and marks only newly unreferenced
     * attachments `PENDING_DELETE`. Returns marked attachment IDs for post-transaction GC.
     */
    @Transaction
    suspend fun clearDraftAndMarkUnreferencedAtomically(conversationId: String): List<String> {
        val candidates = getDraftAttachmentIdsForConversation(conversationId)
        clearDraftAttachments(conversationId)
        val marked = mutableListOf<String>()
        for (attId in candidates) {
            if (getTotalReferenceCountForAttachment(attId) == 0) {
                updateAttachmentLifecycleState(attId, AttachmentLifecycleState.PENDING_DELETE)
                marked.add(attId)
            }
        }
        return marked
    }

    /**
     * Atomically removes abandoned draft links older than [olderThanEpochMs] and marks only
     * newly unreferenced attachments `PENDING_DELETE`. Returns marked attachment IDs.
     */
    @Transaction
    suspend fun clearAbandonedDraftsBeforeAtomically(olderThanEpochMs: Long): List<String> {
        val candidates = getAbandonedDraftAttachmentIds(olderThanEpochMs)
        if (candidates.isEmpty()) return emptyList()
        deleteAbandonedDraftsBefore(olderThanEpochMs)
        val marked = mutableListOf<String>()
        for (attId in candidates.distinct()) {
            if (getTotalReferenceCountForAttachment(attId) == 0) {
                updateAttachmentLifecycleState(attId, AttachmentLifecycleState.PENDING_DELETE)
                marked.add(attId)
            }
        }
        return marked
    }
}

@Dao
interface AnswerVersionDao {
    @Upsert
    suspend fun upsertAnswerVersion(answer: AnswerVersionEntity)

    @Upsert
    suspend fun upsertAnswerVersions(answers: List<AnswerVersionEntity>)

    @Query("SELECT * FROM answer_versions WHERE answerId = :answerId LIMIT 1")
    suspend fun getAnswerVersionById(answerId: String): AnswerVersionEntity?

    @Query("SELECT * FROM answer_versions WHERE assistantMessageId = :assistantMessageId ORDER BY answerIndex ASC")
    suspend fun getAnswersForMessage(assistantMessageId: String): List<AnswerVersionEntity>

    @Query("SELECT * FROM answer_versions WHERE questionVersionId = :questionVersionId ORDER BY createdAt ASC")
    suspend fun getAnswersForQuestionVersion(questionVersionId: String): List<AnswerVersionEntity>

    @Query("DELETE FROM answer_versions WHERE answerId = :answerId")
    suspend fun deleteAnswerVersion(answerId: String)

    @Query("UPDATE answer_versions SET answerIndex = :newIndex WHERE answerId = :answerId")
    suspend fun updateAnswerIndex(answerId: String, newIndex: Int)

    @Query("SELECT activeAnswerId FROM messages WHERE id = :assistantMessageId LIMIT 1")
    suspend fun getCurrentActiveAnswerId(assistantMessageId: String): String?

    @Query("UPDATE messages SET activeAnswerId = :answerId, activeAnswerIndex = :answerIndex WHERE id = :assistantMessageId")
    suspend fun updateMessageActiveAnswer(assistantMessageId: String, answerId: String?, answerIndex: Int)

    @Query(
        """
        UPDATE messages
        SET content = :content,
            reasoningContent = :reasoningContent,
            thoughtDurationSeconds = :thoughtDurationSeconds,
            activeAnswerId = :answerId,
            activeAnswerIndex = :answerIndex,
            generationStatus = :generationStatus
        WHERE id = :assistantMessageId
        """
    )
    suspend fun updateMessageActiveAnswerFull(
        assistantMessageId: String,
        content: String,
        reasoningContent: String?,
        thoughtDurationSeconds: Int?,
        answerId: String?,
        answerIndex: Int,
        generationStatus: String
    )

    /**
     * Deletes [answerId], compacts remaining `answerIndex` values sequentially (`0..N-1`), and
     * reconciles `activeAnswerId`, `activeAnswerIndex`, and displayed active content on the
     * parent assistant message so ID, index, and content always agree.
     */
    @Transaction
    suspend fun deleteAnswerVersionAndReconcile(answerId: String) {
        deleteAnswerVersionAndReconcileChecked(answerId)
    }

    /**
     * Same as [deleteAnswerVersionAndReconcile] but returns `false` if [answerId] did not exist
     * inside the transaction, eliminating check-then-act existence races.
     */
    @Transaction
    suspend fun deleteAnswerVersionAndReconcileChecked(answerId: String): Boolean {
        val target = getAnswerVersionById(answerId) ?: return false
        val assistantMsgId = target.assistantMessageId
        val previousActiveId = getCurrentActiveAnswerId(assistantMsgId)

        deleteAnswerVersion(answerId)

        val remaining = getAnswersForMessage(assistantMsgId)
        // Compact indices safely (shift to negative temporary values first to avoid UNIQUE collisions)
        for ((idx, ans) in remaining.withIndex()) {
            if (ans.answerIndex != idx) {
                updateAnswerIndex(ans.answerId, -(idx + 1))
            }
        }
        for ((idx, ans) in remaining.withIndex()) {
            if (ans.answerIndex != idx) {
                updateAnswerIndex(ans.answerId, idx)
            }
        }

        val resolvedIdx = if (remaining.isEmpty()) {
            0
        } else {
            val preservedIdx = previousActiveId?.let { prev -> remaining.indexOfFirst { it.answerId == prev } } ?: -1
            if (preservedIdx >= 0) preservedIdx else remaining.lastIndex
        }
        val resolvedAnswer = remaining.getOrNull(resolvedIdx)
        if (resolvedAnswer != null) {
            updateMessageActiveAnswerFull(
                assistantMessageId = assistantMsgId,
                content = resolvedAnswer.content,
                reasoningContent = resolvedAnswer.reasoningContent,
                thoughtDurationSeconds = resolvedAnswer.thoughtDurationSeconds,
                answerId = resolvedAnswer.answerId,
                answerIndex = resolvedIdx,
                generationStatus = resolvedAnswer.generationStatus
            )
        } else {
            updateMessageActiveAnswerFull(
                assistantMessageId = assistantMsgId,
                content = "",
                reasoningContent = null,
                thoughtDurationSeconds = null,
                answerId = null,
                answerIndex = 0,
                generationStatus = "COMPLETED"
            )
        }
        return true
    }
}

@Dao
interface StorageMigrationIssueDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIssue(issue: StorageMigrationIssueEntity): Long

    @Query("SELECT * FROM storage_migration_issues ORDER BY id ASC")
    suspend fun getAllIssues(): List<StorageMigrationIssueEntity>

    @Query("SELECT * FROM storage_migration_issues WHERE conversationId = :conversationId ORDER BY id ASC")
    suspend fun getIssuesForConversation(conversationId: String): List<StorageMigrationIssueEntity>

    @Query("SELECT COUNT(*) FROM storage_migration_issues")
    suspend fun countIssues(): Int
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    fun getSettings(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    suspend fun getSettingsDirect(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSettings(settings: AppSettingsEntity)
}
