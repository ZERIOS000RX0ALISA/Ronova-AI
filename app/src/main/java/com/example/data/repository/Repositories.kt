package com.example.data.repository

import android.database.sqlite.SQLiteConstraintException
import com.example.data.local.ActiveCategoryProfileEntity
import com.example.data.local.AnswerVersionDao
import com.example.data.local.AnswerVersionEntity
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettingsEntity
import com.example.data.local.AttachmentAvailabilityStatus
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentLifecycleState
import com.example.data.local.AttachmentMediaCategory
import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.EndpointProfileDao
import com.example.data.local.EndpointProfileEntity
import com.example.data.local.MessageDao
import com.example.data.local.MessageEntity
import com.example.data.local.MessageWithNormalizedDetails
import com.example.data.local.QuestionVersionAttachmentEntity
import com.example.data.local.QuestionVersionDao
import com.example.data.local.QuestionVersionEntity
import com.example.data.local.QuestionVersionWithAttachments
import com.example.data.local.SettingsDao
import com.example.data.local.StorageMigrationIssueDao
import com.example.data.local.WorkspaceDao
import com.example.data.local.WorkspaceEntity
import com.example.data.model.AnswerVersion
import com.example.data.model.AppSettings
import com.example.data.model.Attachment
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProfileCapabilities
import com.example.data.model.QuestionVersion
import com.example.data.model.Workspace
import com.example.data.security.KeystoreSecurityHelper
import com.example.domain.ronova.ConversationTitleDeduplicator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class EndpointRepository(
    private val endpointProfileDao: EndpointProfileDao
) {
    val allProfiles: Flow<List<EndpointProfile>> = endpointProfileDao.getAllProfiles().map { entities ->
        entities.map { it.toDomain() }
    }

    val activeCategoryProfiles: Flow<Map<String, String>> = endpointProfileDao.getAllActiveCategoryProfiles().map { list ->
        list.associate { it.category to it.endpointProfileId }
    }

    suspend fun getProfile(id: String): EndpointProfile? {
        return endpointProfileDao.getProfileById(id)?.toDomain()
    }

    suspend fun saveProfile(profile: EndpointProfile) {
        val encryptedKey = KeystoreSecurityHelper.encrypt(profile.apiKey)
        val entity = EndpointProfileEntity(
            id = profile.id,
            name = profile.name,
            category = profile.category,
            providerType = profile.providerType,
            baseUrl = profile.baseUrl,
            encryptedApiKey = encryptedKey,
            selectedModel = profile.selectedModel,
            chatCapability = profile.capabilities.chat,
            visionCapability = profile.capabilities.vision,
            toolsCapability = profile.capabilities.tools,
            streamingCapability = profile.capabilities.streaming,
            thinkingCapability = profile.capabilities.thinking,
            contextLength = profile.contextLength,
            thinkingBudget = profile.thinkingBudget,
            createdAt = profile.createdAt
        )
        endpointProfileDao.insertProfile(entity)
        endpointProfileDao.setActiveProfileForCategory(
            ActiveCategoryProfileEntity(
                category = profile.category,
                endpointProfileId = profile.id
            )
        )
    }

    suspend fun deleteProfile(id: String) {
        endpointProfileDao.deleteProfile(id)
    }

    suspend fun getActiveProfileForCategory(category: String): String? {
        return endpointProfileDao.getActiveProfileForCategory(category)?.endpointProfileId
    }

    suspend fun setActiveProfileForCategory(category: String, profileId: String) {
        endpointProfileDao.setActiveProfileForCategory(
            ActiveCategoryProfileEntity(
                category = category,
                endpointProfileId = profileId
            )
        )
    }

    private fun EndpointProfileEntity.toDomain(): EndpointProfile {
        val decryptedKey = KeystoreSecurityHelper.decrypt(encryptedApiKey)
        return EndpointProfile(
            id = id,
            name = name,
            category = category,
            providerType = providerType,
            baseUrl = baseUrl,
            apiKey = decryptedKey,
            selectedModel = selectedModel,
            capabilities = ProfileCapabilities(
                chat = chatCapability,
                vision = visionCapability,
                tools = toolsCapability,
                streaming = streamingCapability,
                thinking = thinkingCapability
            ),
            contextLength = contextLength,
            thinkingBudget = thinkingBudget,
            createdAt = createdAt
        )
    }
}

class WorkspaceRepository(
    private val workspaceDao: WorkspaceDao
) {
    val allWorkspaces: Flow<List<Workspace>> = workspaceDao.getAllWorkspaces().map { list ->
        list.map { it.toDomain() }
    }

    val publicWorkspaces: Flow<List<Workspace>> = workspaceDao.getPublicWorkspaces().map { list ->
        list.map { it.toDomain() }
    }

    val privateWorkspaces: Flow<List<Workspace>> = workspaceDao.getPrivateWorkspaces().map { list ->
        list.map { it.toDomain() }
    }

    suspend fun getWorkspace(id: String): Workspace? {
        return workspaceDao.getWorkspaceById(id)?.toDomain()
    }

    suspend fun isWorkspacePrivate(id: String): Boolean {
        return workspaceDao.isWorkspacePrivate(id) == true
    }

    suspend fun createWorkspace(
        name: String,
        id: String = UUID.randomUUID().toString(),
        createdAt: Long = System.currentTimeMillis(),
        isPrivate: Boolean = false
    ): Workspace {
        val entity = WorkspaceEntity(
            id = id,
            name = name.trim().ifEmpty { if (isPrivate) "Private Vault" else "New Workspace" },
            defaultEndpointProfileId = null,
            createdAt = createdAt,
            isPrivate = isPrivate
        )
        workspaceDao.insertWorkspace(entity)
        return entity.toDomain()
    }

    suspend fun updateWorkspaceName(id: String, name: String): Workspace? {
        val existing = workspaceDao.getWorkspaceById(id) ?: return null
        val updated = existing.copy(name = name.trim().ifEmpty { existing.name })
        workspaceDao.updateWorkspace(updated)
        return updated.toDomain()
    }

    suspend fun upsertWorkspaceWithId(
        id: String,
        name: String,
        createdAt: Long = System.currentTimeMillis(),
        isPrivate: Boolean = false
    ): Workspace {
        val existing = workspaceDao.getWorkspaceById(id)
        val entity = if (existing != null) {
            existing.copy(
                name = name.trim().ifEmpty { existing.name },
                isPrivate = existing.isPrivate || isPrivate
            )
        } else {
            WorkspaceEntity(
                id = id,
                name = name.trim().ifEmpty { "Workspace" },
                defaultEndpointProfileId = null,
                createdAt = createdAt,
                isPrivate = isPrivate
            )
        }
        workspaceDao.insertWorkspace(entity)
        return entity.toDomain()
    }

    suspend fun replaceWorkspaceId(
        oldId: String,
        newId: String,
        name: String,
        createdAt: Long = System.currentTimeMillis()
    ): Workspace {
        val existingOld = workspaceDao.getWorkspaceById(oldId)
        val target = upsertWorkspaceWithId(
            id = newId,
            name = name,
            createdAt = createdAt,
            isPrivate = existingOld?.isPrivate == true
        )
        if (oldId != newId && oldId != AppDatabase.DEFAULT_WORKSPACE_ID && oldId != AppDatabase.DEFAULT_VAULT_WORKSPACE_ID) {
            workspaceDao.deleteWorkspace(oldId)
        }
        return target
    }

    suspend fun deleteWorkspace(id: String) {
        workspaceDao.deleteWorkspace(id)
    }

    suspend fun ensureDefaultWorkspace(): Workspace {
        val existing = workspaceDao.getWorkspaceById(AppDatabase.DEFAULT_WORKSPACE_ID)
        if (existing != null) return existing.toDomain()
        val defaultWs = WorkspaceEntity(
            id = AppDatabase.DEFAULT_WORKSPACE_ID,
            name = "Default Workspace",
            defaultEndpointProfileId = null,
            createdAt = System.currentTimeMillis(),
            isPrivate = false
        )
        workspaceDao.insertWorkspace(defaultWs)
        return defaultWs.toDomain()
    }

    suspend fun ensureDefaultVaultWorkspace(): Workspace {
        val existingList = workspaceDao.getPrivateWorkspaces().first()
        if (existingList.isNotEmpty()) return existingList.first().toDomain()
        val existing = workspaceDao.getWorkspaceById(AppDatabase.DEFAULT_VAULT_WORKSPACE_ID)
        if (existing != null) {
            val fixed = if (!existing.isPrivate) existing.copy(isPrivate = true) else existing
            if (fixed != existing) workspaceDao.updateWorkspace(fixed)
            return fixed.toDomain()
        }
        val vaultWs = WorkspaceEntity(
            id = AppDatabase.DEFAULT_VAULT_WORKSPACE_ID,
            name = "Private Vault",
            defaultEndpointProfileId = null,
            createdAt = System.currentTimeMillis(),
            isPrivate = true
        )
        workspaceDao.insertWorkspace(vaultWs)
        return vaultWs.toDomain()
    }

    private fun WorkspaceEntity.toDomain() = Workspace(
        id = id,
        name = name,
        defaultEndpointProfileId = defaultEndpointProfileId,
        createdAt = createdAt,
        isPrivate = isPrivate
    )
}

class ConversationRepository(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val questionVersionDao: QuestionVersionDao? = null,
    private val answerVersionDao: AnswerVersionDao? = null,
    private val migrationIssueDao: StorageMigrationIssueDao? = null,
    private val attachmentRepository: AttachmentRepository? = null,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val emptyConversationMutex = Mutex()

    fun getConversations(workspaceId: String): Flow<List<Conversation>> {
        return conversationDao.getConversationsForWorkspace(workspaceId).map { list ->
            list.map { it.toDomain() }
        }
    }

    suspend fun getConversation(id: String): Conversation? {
        return conversationDao.getConversationById(id)?.toDomain()
    }

    suspend fun getLatestConversation(): Conversation? {
        return conversationDao.getLatestConversation()?.toDomain()
    }

    suspend fun getLatestPublicConversation(): Conversation? {
        return conversationDao.getLatestPublicConversation()?.toDomain()
    }

    suspend fun moveConversationToWorkspace(conversationId: String, targetWorkspaceId: String) {
        conversationDao.updateWorkspaceId(conversationId, targetWorkspaceId, clock())
    }

    suspend fun findExistingEmptyConversation(workspaceId: String): Conversation? {
        val workspaceConversations = conversationDao
            .getConversationsForWorkspace(workspaceId)
            .first()
        return workspaceConversations.firstOrNull { conv ->
            isDefaultUntitledTitle(conv.title) &&
                messageDao.getMessagesList(conv.id).isEmpty()
        }?.toDomain()
    }

    suspend fun getOrCreateEmptyConversation(
        workspaceId: String,
        profileId: String,
        title: String = "New Chat",
        isThinkingEnabled: Boolean = true
    ): Conversation = emptyConversationMutex.withLock {
        val existingEmpty = findExistingEmptyConversation(workspaceId)
        if (existingEmpty != null) {
            return@withLock existingEmpty
        }
        createConversation(
            workspaceId = workspaceId,
            title = title,
            profileId = profileId,
            isThinkingEnabled = isThinkingEnabled
        )
    }

    private fun isDefaultUntitledTitle(rawTitle: String): Boolean {
        val normalized = rawTitle.trim().lowercase()
        return normalized.isEmpty() ||
            normalized == "new chat" ||
            normalized == "new conversation"
    }

    suspend fun createConversation(
        workspaceId: String,
        title: String,
        profileId: String,
        isThinkingEnabled: Boolean = true
    ): Conversation {
        val now = clock()
        val entity = ConversationEntity(
            id = UUID.randomUUID().toString(),
            workspaceId = workspaceId,
            title = title.trim().ifEmpty { "New Conversation" },
            endpointProfileId = profileId,
            isThinkingEnabled = isThinkingEnabled,
            createdAt = now,
            updatedAt = now
        )
        conversationDao.insertConversation(entity)
        return entity.toDomain()
    }

    suspend fun updateTitle(id: String, newTitle: String): String {
        val resolvedTitle = resolveUniqueTitleForConversation(
            conversationId = id,
            desiredTitle = newTitle,
            fallbackTitle = "Chat"
        )
        conversationDao.updateTitle(id, resolvedTitle, clock())
        return resolvedTitle
    }

    private suspend fun resolveUniqueTitleForConversation(
        conversationId: String,
        desiredTitle: String,
        fallbackTitle: String = "Chat"
    ): String {
        val conv = conversationDao.getConversationById(conversationId)
            ?: return ConversationTitleDeduplicator.resolveUniqueTitle(desiredTitle, emptyList(), fallbackTitle)
        val workspaceConvs = conversationDao.getConversationsForWorkspace(conv.workspaceId).first()
        val otherTitles = workspaceConvs.filter { it.id != conversationId }.map { it.title }
        return ConversationTitleDeduplicator.resolveUniqueTitle(
            desiredTitle = desiredTitle,
            existingTitles = otherTitles,
            fallbackTitle = fallbackTitle
        )
    }

    suspend fun updateProfile(id: String, profileId: String) {
        conversationDao.updateProfileId(id, profileId, clock())
    }

    suspend fun updateThinkingEnabled(id: String, enabled: Boolean) {
        conversationDao.updateThinkingEnabled(id, enabled, clock())
    }

    /**
     * Atomically deletes a conversation (preserving FK ordering for `answer_versions`), marks
     * only newly unreferenced attachments `PENDING_DELETE`, and executes safe off-transaction
     * physical cleanup when [attachmentRepository] is configured.
     */
    suspend fun deleteConversation(id: String) {
        val markedForGc = messageDao.deleteConversationAndMarkOrphansAtomically(id)
        if (markedForGc.isNotEmpty()) {
            attachmentRepository?.deleteCandidateAttachmentsSafely(markedForGc)
        }
    }

    /**
     * Atomically deletes all conversations in [workspaceId] while respecting `answer_versions`
     * `ON DELETE NO ACTION` FK constraints and runs safe post-transaction physical cleanup.
     */
    suspend fun deleteConversationsForWorkspace(workspaceId: String) {
        val markedForGc = messageDao.deleteConversationsForWorkspaceAndMarkOrphansAtomically(workspaceId)
        if (markedForGc.isNotEmpty()) {
            attachmentRepository?.deleteCandidateAttachmentsSafely(markedForGc)
        }
    }

    suspend fun reassignWorkspaceId(oldWorkspaceId: String, newWorkspaceId: String) {
        if (oldWorkspaceId.isBlank() || newWorkspaceId.isBlank() || oldWorkspaceId == newWorkspaceId) return
        conversationDao.reassignWorkspaceId(oldWorkspaceId, newWorkspaceId)
    }

    fun getMessages(conversationId: String): Flow<List<Message>> {
        return messageDao.getMessagesWithDetailsForConversation(conversationId).map { list ->
            normalizeConversationMessages(list.map { it.toDomain() })
        }
    }

    suspend fun getMessagesList(conversationId: String): List<Message> {
        return normalizeConversationMessages(
            messageDao.getMessagesWithDetailsList(conversationId).map { it.toDomain() }
        )
    }

    suspend fun getMessageById(id: String): Message? {
        return messageDao.getMessageWithDetailsById(id)?.toDomain()
    }

    suspend fun getLastMessagePreviews(conversationIds: List<String>): Map<String, String> {
        if (conversationIds.isEmpty()) return emptyMap()
        val previews = LinkedHashMap<String, String>(conversationIds.size)
        for (convId in conversationIds) {
            val msgs = runCatching { messageDao.getMessagesList(convId) }.getOrDefault(emptyList())
            val lastNonBlank = msgs.lastOrNull {
                com.example.domain.ronova.RonovaContextWindowBuilder.stripThinkingBlocks(it.content).isNotBlank()
            }
            val cleaned = lastNonBlank?.let {
                com.example.domain.ronova.RonovaContextWindowBuilder.stripThinkingBlocks(it.content)
                    .replace('\n', ' ')
                    .replace(Regex("\\s+"), " ")
                    .trim()
            }.orEmpty()
            if (cleaned.isNotEmpty()) {
                previews[convId] = cleaned
            }
        }
        return previews
    }

    /**
     * Atomically creates a user message with its initial [QuestionVersion], promoting any staged
     * draft attachments for [conversationId] (when [promoteDraftAttachments] is true) and/or
     * linking [explicitAttachmentIds] without duplicating physical blobs, and atomically updating
     * the conversation title if this is the first user message.
     *
     * Optional [metadataOnlyAttachments] allows recording metadata-only associations for non-image
     * documents/snippets without storing binary payloads, Base64, or extracted text in Room.
     *
     * Idempotent on repeated invocation with the same [messageId] and [initialVersionId].
     */
    suspend fun createUserMessageWithAttachments(
        conversationId: String,
        content: String,
        explicitAttachmentIds: List<String> = emptyList(),
        promoteDraftAttachments: Boolean = true,
        messageId: String = UUID.randomUUID().toString(),
        initialVersionId: String = "${messageId}_qv_0",
        generationStatus: String = MessageGenerationStatus.COMPLETED,
        metadataOnlyAttachments: List<Attachment> = emptyList()
    ): Message {
        val now = clock()
        val messageEntity = MessageEntity(
            id = messageId,
            conversationId = conversationId,
            role = "user",
            content = content,
            reasoningContent = null,
            thoughtDurationSeconds = null,
            createdAt = now,
            activeQuestionVersionId = initialVersionId,
            activeAnswerId = null,
            activeAnswerIndex = 0,
            parentUserMessageId = null,
            generationStatus = generationStatus
        )
        val initialVersion = QuestionVersionEntity(
            versionId = initialVersionId,
            messageId = messageId,
            versionIndex = 0,
            content = content,
            createdAt = now
        )
        val metadataEntities = metadataOnlyAttachments.map { att ->
            att.toMetadataOnlyEntity(createdAt = now)
        }.distinctBy { it.attachmentId }

        val autoTitle = resolveUniqueTitleForConversation(
            conversationId = conversationId,
            desiredTitle = content.take(30).trim().ifEmpty { "Chat" },
            fallbackTitle = "Chat"
        )

        messageDao.createUserMessageAndPromoteDraftAtomically(
            message = messageEntity,
            initialVersion = initialVersion,
            explicitAttachmentIds = explicitAttachmentIds,
            promoteDraftAttachments = promoteDraftAttachments,
            now = now,
            metadataOnlyAttachments = metadataEntities,
            autoTitleIfFirstUserMessage = autoTitle
        )
        return requireNotNull(getMessageById(messageId)) {
            "Created user message could not be loaded: $messageId"
        }
    }

    /**
     * Atomically creates a new [QuestionVersion] for an existing user message without overwriting
     * or deleting any prior versions, reusing [retainedAttachmentIds] by identity (no blob
     * duplication) and optionally promoting newly staged draft attachments.
     *
     * Returns `null` if [messageId] does not exist as a user message in [conversationId] or if
     * [newVersionId] collides with a version belonging to another message.
     */
    suspend fun editQuestionCreateVersion(
        conversationId: String,
        messageId: String,
        newContent: String,
        retainedAttachmentIds: List<String> = emptyList(),
        promoteDraftAttachments: Boolean = false,
        newVersionId: String = UUID.randomUUID().toString(),
        generationStatus: String = MessageGenerationStatus.COMPLETED,
        metadataOnlyAttachments: List<Attachment> = emptyList()
    ): QuestionVersion? {
        val now = clock()
        val metadataEntities = metadataOnlyAttachments.map { att ->
            att.toMetadataOnlyEntity(createdAt = now)
        }.distinctBy { it.attachmentId }

        val created = messageDao.createQuestionVersionAndPromoteDraftAtomically(
            conversationId = conversationId,
            messageId = messageId,
            newVersionId = newVersionId,
            newContent = newContent,
            explicitAttachmentIds = retainedAttachmentIds,
            promoteDraftAttachments = promoteDraftAttachments,
            generationStatus = generationStatus,
            now = now,
            metadataOnlyAttachments = metadataEntities
        ) ?: return null

        return messageDao.getQuestionVersionWithAttachmentsById(created.versionId)?.toDomain()
    }

    /**
     * Atomically selects/restores an existing [QuestionVersion] for a user message without
     * modifying or destroying any other versions. Rejects cross-conversation or cross-message IDs.
     */
    suspend fun selectQuestionVersion(
        conversationId: String,
        messageId: String,
        versionId: String
    ): Boolean {
        return messageDao.selectQuestionVersionAtomically(
            conversationId = conversationId,
            messageId = messageId,
            versionId = versionId
        )
    }

    /**
     * Returns all persisted [QuestionVersion] entries (with ordered metadata-only attachments)
     * for [messageId] in ascending `versionIndex` order.
     */
    suspend fun getQuestionVersions(messageId: String): List<QuestionVersion> {
        val dao = questionVersionDao
        if (dao != null) {
            return dao.getVersionsWithAttachmentsForMessage(messageId).map { it.toDomain() }
        }
        return messageDao.getMessageWithDetailsById(messageId)?.toDomain()?.questionVersions.orEmpty()
    }

    /**
     * Deletes a single [QuestionVersion] only when no historical [AnswerVersion] still references
     * it (`ON DELETE NO ACTION` FK enforcement), reconciles the parent message's active pointer,
     * marks newly unreferenced attachments `PENDING_DELETE`, and executes safe off-transaction
     * physical cleanup when [attachmentRepository] is configured.
     *
     * Returns `false` if the version does not exist, [questionVersionDao] is unavailable, or a
     * historical answer still references it.
     */
    suspend fun deleteQuestionVersion(versionId: String): Boolean {
        val dao = questionVersionDao ?: return false
        val result = try {
            dao.deleteQuestionVersionAndMarkOrphansCheckedAtomically(versionId)
        } catch (_: SQLiteConstraintException) {
            return false
        }
        if (!result.deleted) return false
        if (result.markedForGc.isNotEmpty()) {
            attachmentRepository?.deleteCandidateAttachmentsSafely(result.markedForGc)
        }
        return true
    }

    /**
     * Atomically creates an assistant message paired with [parentUserMessageId] (validated to
     * belong to [conversationId] when supplied) and optionally persists an initial [AnswerVersion]
     * when [content] or [reasoningContent] is non-empty — all within a single Room transaction.
     *
     * Never performs destructive rollback on pre-existing message history. Returns `null` if
     * conversation, [parentUserMessageId], [questionVersionId], or ID ownership validation fails.
     */
    suspend fun createAssistantMessage(
        conversationId: String,
        parentUserMessageId: String? = null,
        content: String = "",
        reasoningContent: String? = null,
        thoughtDurationSeconds: Int? = null,
        questionVersionId: String? = null,
        questionContentSnapshot: String = "",
        providerType: String? = null,
        modelName: String? = null,
        generationStatus: String = MessageGenerationStatus.COMPLETED,
        messageId: String = UUID.randomUUID().toString(),
        initialAnswerId: String = "${messageId}_av_0"
    ): Message? {
        val created = messageDao.createAssistantMessageAtomically(
            conversationId = conversationId,
            parentUserMessageId = parentUserMessageId,
            messageId = messageId,
            initialAnswerId = initialAnswerId,
            questionVersionId = questionVersionId,
            questionContentSnapshot = questionContentSnapshot,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            providerType = providerType,
            modelName = modelName,
            generationStatus = generationStatus,
            now = clock()
        )
        if (!created) return null
        return getMessageById(messageId)
    }

    /**
     * Atomically appends a new [AnswerVersion] to an existing assistant message and selects it
     * via authoritative `activeAnswerId` (syncing `activeAnswerIndex`).
     *
     * Validation rules:
     * - If [questionVersionId] is non-null, it MUST exist and belong to the paired user message
     *   in [conversationId] (invalid or cross-message IDs are rejected with `null`).
     * - If [questionVersionId] is null, `questionVersionId` remains null and
     *   [questionContentSnapshot] is preserved verbatim without guessing an unrelated version.
     */
    suspend fun addAnswerVersion(
        conversationId: String,
        assistantMessageId: String,
        content: String,
        questionVersionId: String? = null,
        questionContentSnapshot: String = "",
        reasoningContent: String? = null,
        thoughtDurationSeconds: Int? = null,
        providerType: String? = null,
        modelName: String? = null,
        generationStatus: String = MessageGenerationStatus.COMPLETED,
        answerId: String = UUID.randomUUID().toString()
    ): AnswerVersion? {
        val appended = messageDao.appendAnswerVersionAtomically(
            conversationId = conversationId,
            assistantMessageId = assistantMessageId,
            answerId = answerId,
            questionVersionId = questionVersionId,
            questionContentSnapshot = questionContentSnapshot,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            providerType = providerType,
            modelName = modelName,
            generationStatus = generationStatus,
            createdAt = clock()
        ) ?: return null

        return appended.toDomain()
    }

    /**
     * Authoritatively selects a saved assistant answer version by [answerId], keeping
     * `activeAnswerId` and `activeAnswerIndex` synchronized inside a single Room transaction.
     *
     * When [syncPairedUserMessage] is true, synchronizes the paired user message ONLY if the
     * selected answer holds a valid `questionVersionId` owned by that paired user message.
     * Rejects cross-conversation, cross-message, or nonexistent answer IDs with `false`.
     */
    suspend fun selectAnswerVersionById(
        conversationId: String,
        assistantMessageId: String,
        answerId: String,
        syncPairedUserMessage: Boolean = true
    ): Boolean {
        return messageDao.selectAnswerByIdAtomically(
            conversationId = conversationId,
            assistantMessageId = assistantMessageId,
            answerId = answerId,
            syncPairedUserMessage = syncPairedUserMessage
        )
    }

    /**
     * Atomically resolves [targetIndex] and selects that answer version in a single Room
     * transaction, keeping `activeAnswerId`, `activeAnswerIndex`, and paired user question version
     * synchronized without check-then-act races.
     */
    suspend fun selectAnswerVersion(
        conversationId: String,
        assistantMessageId: String,
        targetIndex: Int
    ): Boolean {
        return messageDao.selectAnswerByIndexAtomically(
            conversationId = conversationId,
            assistantMessageId = assistantMessageId,
            targetIndex = targetIndex,
            syncPairedUserMessage = true
        )
    }

    /**
     * Atomically updates ONLY the persisted `generationStatus` of [messageId] within
     * [conversationId] (optionally guarded by [expectedCurrentStatus]), without rewriting
     * message content, question versions, or attachment links.
     */
    suspend fun updateMessageGenerationStatus(
        conversationId: String,
        messageId: String,
        newStatus: String,
        expectedCurrentStatus: String? = null
    ): Boolean {
        return messageDao.updateMessageGenerationStatusAtomically(
            conversationId = conversationId,
            messageId = messageId,
            newStatus = newStatus,
            expectedCurrentStatus = expectedCurrentStatus
        )
    }

    /**
     * Recovers any messages in [conversationId] that remained stuck in `GENERATING` (e.g. after
     * process death or interrupted streaming) to [targetStatus], preserving all user content,
     * question versions, and completed answer history.
     */
    suspend fun recoverInterruptedGeneratingMessages(
        conversationId: String,
        targetStatus: String = MessageGenerationStatus.FAILED
    ): Int {
        return messageDao.recoverInterruptedGeneratingMessagesAtomically(
            conversationId = conversationId,
            targetStatus = targetStatus
        )
    }

    /**
     * Returns all saved [AnswerVersion] rows for [assistantMessageId] ordered by `answerIndex`.
     */
    suspend fun getAnswerVersions(assistantMessageId: String): List<AnswerVersion> {
        val dao = answerVersionDao
        if (dao != null) {
            return dao.getAnswersForMessage(assistantMessageId).map { it.toDomain() }
        }
        return messageDao.getMessageWithDetailsById(assistantMessageId)?.toDomain()?.answerHistory.orEmpty()
    }

    /**
     * Returns the authoritative `activeAnswerId` currently persisted on [assistantMessageId].
     */
    suspend fun getActiveAnswerId(assistantMessageId: String): String? {
        return messageDao.getMessageById(assistantMessageId)?.activeAnswerId
    }

    /**
     * Deletes a single [AnswerVersion], compacts remaining indices sequentially, and reconciles
     * `activeAnswerId`, `activeAnswerIndex`, and displayed active content atomically.
     */
    suspend fun deleteAnswerVersion(answerId: String): Boolean {
        val dao = answerVersionDao ?: return false
        return dao.deleteAnswerVersionAndReconcileChecked(answerId)
    }

    /**
     * Atomically deletes a single message (preserving `ON DELETE NO ACTION` protection if
     * historical answers still reference a user message's question versions), marks only newly
     * unreferenced attachments `PENDING_DELETE`, and executes safe off-transaction cleanup.
     */
    suspend fun deleteMessage(messageId: String): Boolean {
        val result = try {
            messageDao.deleteMessageAndMarkOrphansCheckedAtomically(messageId)
        } catch (_: SQLiteConstraintException) {
            return false
        }
        if (!result.deleted) return false
        if (result.markedForGc.isNotEmpty()) {
            attachmentRepository?.deleteCandidateAttachmentsSafely(result.markedForGc)
        }
        return true
    }

    /**
     * Returns diagnostic records for any unrecoverable legacy artifacts discovered during migration.
     */
    suspend fun getStorageMigrationIssues(conversationId: String? = null): List<StorageMigrationIssue> {
        val dao = migrationIssueDao ?: return emptyList()
        val rows = if (conversationId == null) {
            dao.getAllIssues()
        } else {
            dao.getIssuesForConversation(conversationId)
        }
        return rows.map { it.toDomain() }
    }

    /**
     * Ensures backward compatibility for existing/migrated messages without synthesizing fake
     * `questionVersionId` associations onto existing persisted [AnswerVersion] rows.
     */
    private fun normalizeConversationMessages(messages: List<Message>): List<Message> {
        if (messages.isEmpty()) return messages
        var lastUserMsg: Message? = null
        return messages.map { msg ->
            if (msg.role == "user") {
                val effectiveQvs = msg.effectiveQuestionVersions
                val activeQvId = msg.activeQuestionVersionId?.takeIf { id ->
                    effectiveQvs.any { it.versionId == id }
                } ?: effectiveQvs.lastOrNull()?.versionId
                val normalizedUser = msg.copy(
                    questionVersions = effectiveQvs,
                    activeQuestionVersionId = activeQvId
                )
                lastUserMsg = normalizedUser
                normalizedUser
            } else if (msg.role == "assistant") {
                val resolvedParentId = msg.parentUserMessageId ?: lastUserMsg?.id
                val effectiveAnswers = if (msg.answerHistory.isNotEmpty()) {
                    msg.answerHistory
                } else if (msg.content.isNotEmpty() || !msg.reasoningContent.isNullOrEmpty()) {
                    listOf(
                        AnswerVersion(
                            answerId = "${msg.id}_av_0",
                            questionVersionId = lastUserMsg?.activeQuestionVersionId ?: "",
                            questionContent = lastUserMsg?.content ?: "",
                            content = msg.content,
                            reasoningContent = msg.reasoningContent,
                            thoughtDurationSeconds = msg.thoughtDurationSeconds,
                            createdAt = msg.createdAt
                        )
                    )
                } else {
                    emptyList()
                }
                val clampedIdx = if (effectiveAnswers.isEmpty()) 0 else msg.activeAnswerIndex.coerceIn(0, effectiveAnswers.lastIndex)
                msg.copy(
                    parentUserMessageId = resolvedParentId,
                    answerHistory = effectiveAnswers,
                    activeAnswerIndex = clampedIdx
                )
            } else {
                msg
            }
        }
    }

    suspend fun addMessage(
        conversationId: String,
        role: String,
        content: String,
        reasoningContent: String? = null,
        thoughtDurationSeconds: Int? = null,
        attachments: List<Attachment> = emptyList(),
        parentUserMessageId: String? = null,
        generationStatus: String = MessageGenerationStatus.COMPLETED
    ): Message {
        val msgId = UUID.randomUUID().toString()
        val now = clock()
        val questionVersions = if (role == "user") {
            listOf(
                QuestionVersion(
                    versionId = "${msgId}_qv_0",
                    content = content,
                    attachments = attachments,
                    createdAt = now
                )
            )
        } else {
            emptyList()
        }
        val activeQvId = questionVersions.firstOrNull()?.versionId

        val validatedParentUser = if (role == "assistant" && parentUserMessageId != null) {
            messageDao.getMessageById(parentUserMessageId)
                ?.takeIf { it.conversationId == conversationId && it.role == "user" }
        } else {
            null
        }
        val resolvedParentQvId = validatedParentUser?.let { parent ->
            parent.activeQuestionVersionId
                ?: messageDao.getOrderedQuestionVersionIds(parent.id).lastOrNull()
        } ?: ""

        val answerHistory = if (role == "assistant" && (content.isNotEmpty() || !reasoningContent.isNullOrEmpty())) {
            listOf(
                AnswerVersion(
                    answerId = "${msgId}_av_0",
                    questionVersionId = resolvedParentQvId,
                    questionContent = validatedParentUser?.content ?: "",
                    content = content,
                    reasoningContent = reasoningContent,
                    thoughtDurationSeconds = thoughtDurationSeconds,
                    createdAt = now
                )
            )
        } else {
            emptyList()
        }

        val activeAnswerId = answerHistory.firstOrNull()?.answerId
        val entity = MessageEntity(
            id = msgId,
            conversationId = conversationId,
            role = role,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            createdAt = now,
            activeQuestionVersionId = activeQvId,
            activeAnswerId = activeAnswerId,
            activeAnswerIndex = 0,
            parentUserMessageId = validatedParentUser?.id,
            generationStatus = generationStatus
        )
        persistNormalizedMessage(
            entity = entity,
            questionVersions = questionVersions,
            answerVersions = answerHistory,
            generationStatus = generationStatus
        )
        if (role == "user") {
            val existingCount = messageDao.countUserMessages(conversationId)
            if (existingCount <= 1) {
                val autoTitle = resolveUniqueTitleForConversation(
                    conversationId = conversationId,
                    desiredTitle = entity.content.take(30).trim().ifEmpty { "Chat" },
                    fallbackTitle = "Chat"
                )
                conversationDao.updateTitle(
                    id = conversationId,
                    newTitle = autoTitle,
                    updatedAt = now
                )
            }
        }
        return Message(
            id = msgId,
            conversationId = conversationId,
            role = role,
            content = content,
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            attachments = attachments.map { it.copy(uriString = null, base64Data = null, extractedText = null) },
            createdAt = now,
            questionVersions = questionVersions.map { qv ->
                qv.copy(
                    attachments = qv.attachments.map {
                        it.copy(uriString = null, base64Data = null, extractedText = null)
                    }
                )
            },
            activeQuestionVersionId = activeQvId,
            answerHistory = answerHistory,
            activeAnswerIndex = 0,
            parentUserMessageId = entity.parentUserMessageId,
            generationStatus = generationStatus
        )
    }

    suspend fun saveOrUpdateMessage(message: Message) {
        val effectiveQvs = if (message.role == "user") message.effectiveQuestionVersions else message.questionVersions
        val effectiveActiveQvId = if (message.role == "user") {
            message.activeQuestionVersionId?.takeIf { id -> effectiveQvs.any { it.versionId == id } }
                ?: effectiveQvs.lastOrNull()?.versionId
        } else {
            null
        }
        val effectiveAnswers = if (message.role == "assistant") message.effectiveAnswerHistory else message.answerHistory
        val clampedIdx = if (message.role == "assistant" && effectiveAnswers.isNotEmpty()) {
            message.activeAnswerIndex.coerceIn(0, effectiveAnswers.lastIndex)
        } else {
            0
        }
        val activeAnswerId = if (message.role == "assistant") {
            effectiveAnswers.getOrNull(clampedIdx)?.answerId
        } else {
            null
        }

        val entity = MessageEntity(
            id = message.id,
            conversationId = message.conversationId,
            role = message.role,
            content = message.content,
            reasoningContent = message.reasoningContent,
            thoughtDurationSeconds = message.thoughtDurationSeconds,
            createdAt = message.createdAt,
            activeQuestionVersionId = effectiveActiveQvId,
            activeAnswerId = activeAnswerId,
            activeAnswerIndex = clampedIdx,
            parentUserMessageId = message.parentUserMessageId,
            generationStatus = message.generationStatus
        )
        persistNormalizedMessage(
            entity = entity,
            questionVersions = effectiveQvs,
            answerVersions = effectiveAnswers,
            generationStatus = message.generationStatus
        )
    }

    private suspend fun persistNormalizedMessage(
        entity: MessageEntity,
        questionVersions: List<QuestionVersion>,
        answerVersions: List<AnswerVersion>,
        generationStatus: String
    ) {
        val qvEntities = questionVersions.mapIndexed { idx, qv ->
            QuestionVersionEntity(
                versionId = qv.versionId,
                messageId = entity.id,
                versionIndex = idx,
                content = qv.content,
                createdAt = qv.createdAt
            )
        }

        val metadataAttachments = mutableListOf<AttachmentEntity>()
        val joinLinks = mutableListOf<QuestionVersionAttachmentEntity>()
        for (qv in questionVersions) {
            qv.attachments.forEachIndexed { order, att ->
                metadataAttachments.add(
                    AttachmentEntity(
                        attachmentId = att.id,
                        originalFileName = att.name,
                        mimeType = att.mimeType,
                        fileSizeBytes = att.sizeBytes,
                        sha256 = null,
                        storageRef = null,
                        attachmentType = AttachmentMediaCategory.fromMimeAndName(att.mimeType, att.name),
                        lineCount = att.lineCount,
                        availabilityStatus = AttachmentAvailabilityStatus.AVAILABLE,
                        lifecycleState = AttachmentLifecycleState.COMMITTED,
                        migrationNotes = null,
                        createdAt = qv.createdAt
                    )
                )
                joinLinks.add(
                    QuestionVersionAttachmentEntity(
                        questionVersionId = qv.versionId,
                        attachmentId = att.id,
                        displayOrder = order,
                        attachedAt = qv.createdAt
                    )
                )
            }
        }

        val answerEntities = answerVersions.mapIndexed { idx, av ->
            val validQvId = resolveValidatedQuestionVersionId(
                candidateQvId = av.questionVersionId,
                conversationId = entity.conversationId,
                parentUserMessageId = entity.parentUserMessageId
            )
            AnswerVersionEntity(
                answerId = av.answerId,
                assistantMessageId = entity.id,
                questionVersionId = validQvId,
                answerIndex = idx,
                questionContentSnapshot = av.questionContent,
                content = av.content,
                reasoningContent = av.reasoningContent,
                thoughtDurationSeconds = av.thoughtDurationSeconds,
                providerType = null,
                modelName = av.modelName,
                generationStatus = generationStatus,
                createdAt = av.createdAt
            )
        }

        messageDao.persistNormalizedMessageAtomically(
            entity = entity,
            questionVersions = qvEntities,
            attachments = metadataAttachments.distinctBy { it.attachmentId },
            questionVersionAttachments = joinLinks,
            answerVersions = answerEntities
        )
    }

    private suspend fun resolveValidatedQuestionVersionId(
        candidateQvId: String,
        conversationId: String,
        parentUserMessageId: String?
    ): String? {
        if (candidateQvId.isBlank()) return null
        return if (parentUserMessageId != null) {
            if (messageDao.questionVersionBelongsToConversationUserMessage(
                    versionId = candidateQvId,
                    userMessageId = parentUserMessageId,
                    conversationId = conversationId
                )
            ) {
                candidateQvId
            } else {
                null
            }
        } else {
            val qv = messageDao.getQuestionVersionById(candidateQvId) ?: return null
            val owner = messageDao.getMessageById(qv.messageId) ?: return null
            if (owner.conversationId == conversationId && owner.role == "user") {
                candidateQvId
            } else {
                null
            }
        }
    }

    private fun ConversationEntity.toDomain() = Conversation(
        id = id,
        workspaceId = workspaceId,
        title = title,
        endpointProfileId = endpointProfileId,
        isThinkingEnabled = isThinkingEnabled,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun QuestionVersionWithAttachments.toDomain(): QuestionVersion = QuestionVersion(
        versionId = questionVersion.versionId,
        content = questionVersion.content,
        attachments = orderedAttachments.map { att -> att.toDomainAttachment() },
        createdAt = questionVersion.createdAt
    )

    private fun AnswerVersionEntity.toDomain(): AnswerVersion = AnswerVersion(
        answerId = answerId,
        questionVersionId = questionVersionId ?: "",
        questionContent = questionContentSnapshot,
        content = content,
        reasoningContent = reasoningContent,
        thoughtDurationSeconds = thoughtDurationSeconds,
        modelName = modelName,
        createdAt = createdAt
    )

    /**
     * Maps metadata-only [AttachmentEntity] to domain [Attachment] without exposing filesystem
     * paths, internal `storageRef` filenames, Base64 strings, or extracted payload dumps.
     */
    private fun AttachmentEntity.toDomainAttachment(): Attachment = Attachment(
        id = attachmentId,
        name = originalFileName,
        mimeType = mimeType,
        sizeBytes = fileSizeBytes,
        uriString = null,
        base64Data = null,
        extractedText = null,
        isImage = attachmentType == AttachmentMediaCategory.IMAGE || mimeType.startsWith("image/", ignoreCase = true),
        lineCount = lineCount
    )

    private fun Attachment.toMetadataOnlyEntity(createdAt: Long): AttachmentEntity = AttachmentEntity(
        attachmentId = id,
        originalFileName = name,
        mimeType = mimeType,
        fileSizeBytes = sizeBytes,
        sha256 = null,
        storageRef = null,
        attachmentType = if (isImage) {
            AttachmentMediaCategory.IMAGE
        } else {
            AttachmentMediaCategory.fromMimeAndName(mimeType, name)
        },
        lineCount = lineCount,
        availabilityStatus = AttachmentAvailabilityStatus.AVAILABLE,
        lifecycleState = AttachmentLifecycleState.COMMITTED,
        migrationNotes = null,
        createdAt = createdAt
    )

    private fun MessageWithNormalizedDetails.toDomain(): Message {
        val orderedQvs = questionVersions
            .sortedBy { it.questionVersion.versionIndex }
            .map { it.toDomain() }

        val orderedAnswers = answerVersions
            .sortedBy { it.answerIndex }
            .map { it.toDomain() }

        val activeQv = orderedQvs.firstOrNull { it.versionId == message.activeQuestionVersionId }
            ?: orderedQvs.lastOrNull()
        val resolvedAnswerIdx = if (orderedAnswers.isEmpty()) {
            0
        } else {
            val byId = message.activeAnswerId?.let { activeId ->
                orderedAnswers.indexOfFirst { it.answerId == activeId }
            } ?: -1
            if (byId >= 0) byId else message.activeAnswerIndex.coerceIn(0, orderedAnswers.lastIndex)
        }

        return Message(
            id = message.id,
            conversationId = message.conversationId,
            role = message.role,
            content = message.content,
            reasoningContent = message.reasoningContent,
            thoughtDurationSeconds = message.thoughtDurationSeconds,
            attachments = activeQv?.attachments.orEmpty(),
            createdAt = message.createdAt,
            questionVersions = orderedQvs,
            activeQuestionVersionId = activeQv?.versionId,
            answerHistory = orderedAnswers,
            activeAnswerIndex = resolvedAnswerIdx,
            parentUserMessageId = message.parentUserMessageId,
            generationStatus = message.generationStatus,
            modelName = orderedAnswers.getOrNull(resolvedAnswerIdx)?.modelName
                ?: orderedAnswers.firstOrNull { !it.modelName.isNullOrBlank() }?.modelName
        )
    }

    companion object {
        /**
         * Creates a fully wired [ConversationRepository] connected to all normalized Room v7 DAOs
         * and optional [AttachmentRepository] for post-transaction physical garbage collection.
         */
        fun create(
            database: AppDatabase,
            attachmentRepository: AttachmentRepository? = null,
            clock: () -> Long = { System.currentTimeMillis() }
        ): ConversationRepository = ConversationRepository(
            conversationDao = database.conversationDao(),
            messageDao = database.messageDao(),
            questionVersionDao = database.questionVersionDao(),
            answerVersionDao = database.answerVersionDao(),
            migrationIssueDao = database.migrationIssueDao(),
            attachmentRepository = attachmentRepository,
            clock = clock
        )

        @Deprecated(
            message = "Legacy compatibility helper retained only for existing migration/regression tests; Room v7 persists attachments in normalized metadata tables."
        )
        fun serializeAttachments(list: List<Attachment>): String? {
            if (list.isEmpty()) return null
            val arr = JSONArray()
            for (att in list) {
                val obj = JSONObject()
                obj.put("id", att.id)
                obj.put("name", att.name)
                obj.put("mimeType", att.mimeType)
                obj.put("sizeBytes", att.sizeBytes)
                att.uriString?.let { obj.put("uriString", it) }
                att.base64Data?.let { obj.put("base64Data", it) }
                att.extractedText?.let { obj.put("extractedText", it) }
                att.lineCount?.let { obj.put("lineCount", it) }
                arr.put(obj)
            }
            return arr.toString()
        }

        @Deprecated(
            message = "Legacy compatibility helper retained only for existing migration/regression tests; Room v7 persists attachments in normalized metadata tables."
        )
        fun deserializeAttachments(json: String?): List<Attachment> {
            if (json.isNullOrBlank()) return emptyList()
            val list = mutableListOf<Attachment>()
            try {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    list.add(
                        Attachment(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            name = obj.optString("name", "attachment"),
                            mimeType = obj.optString("mimeType", "application/octet-stream"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            uriString = if (obj.has("uriString") && !obj.isNull("uriString")) obj.getString("uriString") else null,
                            base64Data = if (obj.has("base64Data") && !obj.isNull("base64Data")) obj.getString("base64Data") else null,
                            extractedText = if (obj.has("extractedText") && !obj.isNull("extractedText")) obj.getString("extractedText") else null,
                            lineCount = if (obj.has("lineCount") && !obj.isNull("lineCount")) obj.optInt("lineCount") else null
                        )
                    )
                }
            } catch (_: Exception) {}
            return list
        }
    }
}

class SettingsRepository(
    private val settingsDao: SettingsDao
) {
    val settings: Flow<AppSettings> = settingsDao.getSettings().map { entity ->
        if (entity != null) {
            AppSettings(
                pasteToFileThreshold = entity.pasteToFileThreshold,
                defaultThinkingEnabled = entity.defaultThinkingEnabled,
                defaultThinkingBudget = entity.defaultThinkingBudget,
                language = entity.language
            )
        } else {
            AppSettings()
        }
    }

    suspend fun getSettings(): AppSettings {
        val entity = settingsDao.getSettingsDirect()
        return if (entity != null) {
            AppSettings(
                pasteToFileThreshold = entity.pasteToFileThreshold,
                defaultThinkingEnabled = entity.defaultThinkingEnabled,
                defaultThinkingBudget = entity.defaultThinkingBudget,
                language = entity.language
            )
        } else {
            AppSettings()
        }
    }

    suspend fun saveSettings(settings: AppSettings) {
        settingsDao.saveSettings(
            AppSettingsEntity(
                id = 1,
                pasteToFileThreshold = settings.pasteToFileThreshold,
                defaultThinkingEnabled = settings.defaultThinkingEnabled,
                defaultThinkingBudget = settings.defaultThinkingBudget,
                language = settings.language
            )
        )
    }
}
