package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

object AttachmentAvailabilityStatus {
    const val AVAILABLE = "AVAILABLE"
    const val MISSING = "MISSING"
    const val CORRUPTED = "CORRUPTED"
    const val UNRECOVERABLE = "UNRECOVERABLE"
}

object AttachmentLifecycleState {
    const val DRAFT = "DRAFT"
    const val COMMITTED = "COMMITTED"
    const val PENDING_DELETE = "PENDING_DELETE"
    const val DELETING = "DELETING"
}

object AttachmentMediaCategory {
    const val IMAGE = "IMAGE"
    const val TEXT = "TEXT"
    const val DOCUMENT = "DOCUMENT"
    const val OTHER = "OTHER"

    fun fromMimeAndName(mimeType: String, fileName: String): String {
        val normalizedMime = mimeType.lowercase()
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            normalizedMime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp") -> IMAGE
            normalizedMime.startsWith("text/") ||
                normalizedMime == "application/json" ||
                ext in setOf("txt", "md", "csv", "json", "xml", "log", "kt", "java", "py", "js", "ts", "html", "css", "sql") -> TEXT
            normalizedMime == "application/pdf" ||
                normalizedMime.contains("word") ||
                normalizedMime.contains("opendocument") ||
                ext in setOf("pdf", "doc", "docx", "odt", "rtf") -> DOCUMENT
            else -> OTHER
        }
    }
}

@Entity(tableName = "endpoint_profiles")
data class EndpointProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: String,
    val providerType: String,
    val baseUrl: String,
    val encryptedApiKey: String?,
    val selectedModel: String,
    val chatCapability: Boolean = true,
    val visionCapability: Boolean = false,
    val toolsCapability: Boolean = false,
    val streamingCapability: Boolean = true,
    val thinkingCapability: Boolean = false,
    val contextLength: Int? = null,
    val thinkingBudget: Int? = null,
    val createdAt: String
)

@Entity(
    tableName = "category_active_profiles",
    primaryKeys = ["category"]
)
data class ActiveCategoryProfileEntity(
    val category: String,
    val endpointProfileId: String
)

@Entity(tableName = "workspaces")
data class WorkspaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val defaultEndpointProfileId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val isPrivate: Boolean = false
)

@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["workspaceId"]),
        Index(value = ["workspaceId", "updatedAt"])
    ]
)
data class ConversationEntity(
    @PrimaryKey val id: String,
    val workspaceId: String,
    val title: String,
    val endpointProfileId: String,
    val isThinkingEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentUserMessageId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["conversationId"]),
        Index(value = ["conversationId", "createdAt"]),
        Index(value = ["parentUserMessageId"]),
        Index(value = ["activeQuestionVersionId"]),
        Index(value = ["activeAnswerId"])
    ]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val reasoningContent: String? = null,
    val thoughtDurationSeconds: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val activeQuestionVersionId: String? = null,
    val activeAnswerId: String? = null,
    val activeAnswerIndex: Int = 0,
    val parentUserMessageId: String? = null,
    val generationStatus: String = "COMPLETED"
)

/**
 * Metadata-only record describing an attachment stored in Phase 1 physical storage
 * (or preserved as an unrecoverable legacy record with diagnostic notes).
 *
 * Intentionally contains NO binary blobs, NO Base64 payloads, NO extracted text dumps,
 * and NO raw absolute filesystem paths. Ownership is modeled via join tables
 * ([QuestionVersionAttachmentEntity], [DraftAttachmentEntity]) rather than a single
 * conversation FK, allowing safe sharing across versions without payload duplication.
 */
@Entity(
    tableName = "attachments",
    indices = [
        Index(value = ["sha256"]),
        Index(value = ["availabilityStatus"]),
        Index(value = ["lifecycleState"]),
        Index(value = ["createdAt"])
    ]
)
data class AttachmentEntity(
    @PrimaryKey val attachmentId: String,
    val originalFileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val sha256: String? = null,
    val storageRef: String? = null,
    val attachmentType: String = AttachmentMediaCategory.OTHER,
    val lineCount: Int? = null,
    val availabilityStatus: String = AttachmentAvailabilityStatus.AVAILABLE,
    val lifecycleState: String = AttachmentLifecycleState.COMMITTED,
    val migrationNotes: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "question_versions",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["messageId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["messageId", "versionIndex"], unique = true),
        Index(value = ["messageId", "createdAt"])
    ]
)
data class QuestionVersionEntity(
    @PrimaryKey val versionId: String,
    val messageId: String,
    val versionIndex: Int,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Explicit many-to-many join table linking [QuestionVersionEntity] to [AttachmentEntity].
 *
 * Delete semantics:
 * - Deleting a question version cascades and removes only the join link.
 * - Deleting an attachment row is RESTRICTED while any question version still references it,
 *   protecting shared physical files from premature removal.
 */
@Entity(
    tableName = "question_version_attachments",
    primaryKeys = ["questionVersionId", "attachmentId"],
    foreignKeys = [
        ForeignKey(
            entity = QuestionVersionEntity::class,
            parentColumns = ["versionId"],
            childColumns = ["questionVersionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AttachmentEntity::class,
            parentColumns = ["attachmentId"],
            childColumns = ["attachmentId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["attachmentId"]),
        Index(value = ["questionVersionId", "displayOrder"])
    ]
)
data class QuestionVersionAttachmentEntity(
    val questionVersionId: String,
    val attachmentId: String,
    val displayOrder: Int = 0,
    val attachedAt: Long = System.currentTimeMillis()
)

/**
 * Explicit relationship table tracking draft (unsubmitted composer) attachments for a conversation.
 *
 * Delete semantics:
 * - Deleting a conversation removes its draft attachment links (CASCADE).
 * - Deleting an attachment row is RESTRICTED while any draft still references it.
 */
@Entity(
    tableName = "draft_attachments",
    primaryKeys = ["conversationId", "attachmentId"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AttachmentEntity::class,
            parentColumns = ["attachmentId"],
            childColumns = ["attachmentId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["attachmentId"]),
        Index(value = ["conversationId", "displayOrder"])
    ]
)
data class DraftAttachmentEntity(
    val conversationId: String,
    val attachmentId: String,
    val displayOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "answer_versions",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["assistantMessageId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = QuestionVersionEntity::class,
            parentColumns = ["versionId"],
            childColumns = ["questionVersionId"],
            onDelete = ForeignKey.NO_ACTION
        )
    ],
    indices = [
        Index(value = ["assistantMessageId", "answerIndex"], unique = true),
        Index(value = ["assistantMessageId", "createdAt"]),
        Index(value = ["questionVersionId"])
    ]
)
data class AnswerVersionEntity(
    @PrimaryKey val answerId: String,
    val assistantMessageId: String,
    val questionVersionId: String? = null,
    val answerIndex: Int,
    val questionContentSnapshot: String = "",
    val content: String,
    val reasoningContent: String? = null,
    val thoughtDurationSeconds: Int? = null,
    val providerType: String? = null,
    val modelName: String? = null,
    val generationStatus: String = "COMPLETED",
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Diagnostic audit table preserving structured records of any unrecoverable, missing,
 * or corrupted legacy attachment or message artifacts discovered during schema migration.
 */
@Entity(
    tableName = "storage_migration_issues",
    indices = [
        Index(value = ["conversationId"]),
        Index(value = ["messageId"]),
        Index(value = ["attachmentId"])
    ]
)
data class StorageMigrationIssueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val migrationVersion: Int,
    val conversationId: String? = null,
    val messageId: String? = null,
    val questionVersionId: String? = null,
    val attachmentId: String? = null,
    val originalFileName: String? = null,
    val issueCode: String,
    val detail: String,
    val recordedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val pasteToFileThreshold: Int = 15,
    val defaultThinkingEnabled: Boolean = true,
    val defaultThinkingBudget: Int = 2048,
    val language: String = "system"
)
