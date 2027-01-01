package com.example.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.storage.AttachmentContentAccess
import com.example.data.storage.AttachmentImportRequest
import com.example.data.storage.AttachmentStorageError
import com.example.data.storage.AttachmentStorageInfo
import com.example.data.storage.AttachmentStorageManager
import com.example.data.storage.AttachmentStorageResult
import com.example.data.storage.DefaultAttachmentContentAccess
import com.example.data.storage.LocalAttachmentStorageManager
import com.example.data.storage.StagingCleanupReport
import com.example.data.storage.StoredAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomV6MigrationTest {

    private lateinit var context: Context
    private lateinit var tempRootDir: File
    private lateinit var storageRootDir: File
    private lateinit var storageManager: LocalAttachmentStorageManager
    private lateinit var contentAccess: AttachmentContentAccess
    private val createdDbNames = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempRootDir = File(context.cacheDir, "room_v6_test_${UUID.randomUUID()}").apply { mkdirs() }
        storageRootDir = File(tempRootDir, "files").apply { mkdirs() }
        storageManager = LocalAttachmentStorageManager(storageRootDir, Dispatchers.IO)
        contentAccess = DefaultAttachmentContentAccess(storageManager)
    }

    @After
    fun tearDown() {
        for (name in createdDbNames) {
            context.deleteDatabase(name)
        }
        tempRootDir.deleteRecursively()
    }

    private fun newDbName(prefix: String): String {
        val name = "${prefix}_${UUID.randomUUID()}.db"
        createdDbNames.add(name)
        return name
    }

    // -------------------------------------------------------------------------
    // 1. Fresh Room v6 Schema, Foreign Key Enforcement, and Metadata-Only Audit
    // -------------------------------------------------------------------------

    @Test
    fun testV6FreshDatabase_schemaTablesIndexesAndForeignKeyEnforcement() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            // Confirm PRAGMA foreign_keys = ON
            db.openHelper.writableDatabase.query("PRAGMA foreign_keys").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Foreign keys must be enabled in Room v6", 1, c.getInt(0))
            }

            // Confirm messages table has NO legacy payload/JSON columns
            val messageColumns = queryColumnNames(db, "messages")
            assertFalse(messageColumns.contains("attachmentsJson"))
            assertFalse(messageColumns.contains("questionVersionsJson"))
            assertFalse(messageColumns.contains("answerHistoryJson"))
            assertTrue(messageColumns.contains("activeQuestionVersionId"))
            assertTrue(messageColumns.contains("activeAnswerId"))

            // Confirm attachments table has NO payload columns
            val attachmentColumns = queryColumnNames(db, "attachments")
            assertFalse(attachmentColumns.contains("base64Data"))
            assertFalse(attachmentColumns.contains("extractedText"))
            assertFalse(attachmentColumns.contains("conversationId"))
            assertTrue(attachmentColumns.contains("storageRef"))
            assertTrue(attachmentColumns.contains("sha256"))
            assertTrue(attachmentColumns.contains("availabilityStatus"))
            assertTrue(attachmentColumns.contains("lifecycleState"))

            // Invalid FK: message referencing missing conversation must be rejected
            assertThrowsSqlConstraint {
                db.messageDao().insertMessage(
                    MessageEntity(
                        id = "orphan-msg",
                        conversationId = "non-existent-conv",
                        role = "user",
                        content = "Hello"
                    )
                )
            }

            // Invalid FK: question version referencing missing message must be rejected
            assertThrowsSqlConstraint {
                db.questionVersionDao().upsertQuestionVersion(
                    QuestionVersionEntity(
                        versionId = "qv-bad",
                        messageId = "non-existent-msg",
                        versionIndex = 0,
                        content = "Orphan question"
                    )
                )
            }

            // Setup valid conversation + user message + assistant message
            db.conversationDao().insertConversation(
                ConversationEntity(id = "c1", workspaceId = "ws-1", title = "Chat", endpointProfileId = "p1")
            )
            db.messageDao().insertMessage(
                MessageEntity(id = "u1", conversationId = "c1", role = "user", content = "Question")
            )
            db.messageDao().insertMessage(
                MessageEntity(id = "a1", conversationId = "c1", role = "assistant", content = "Answer", parentUserMessageId = "u1")
            )
            db.questionVersionDao().upsertQuestionVersion(
                QuestionVersionEntity(versionId = "qv1", messageId = "u1", versionIndex = 0, content = "Question")
            )

            // Invalid FK: question_version_attachments referencing missing attachment must be rejected
            assertThrowsSqlConstraint {
                db.questionVersionDao().upsertQuestionVersionAttachment(
                    QuestionVersionAttachmentEntity(questionVersionId = "qv1", attachmentId = "missing-att")
                )
            }

            // Invalid FK: answer_versions referencing missing questionVersionId must be rejected
            assertThrowsSqlConstraint {
                db.answerVersionDao().upsertAnswerVersion(
                    AnswerVersionEntity(
                        answerId = "av-bad",
                        assistantMessageId = "a1",
                        questionVersionId = "missing-qv",
                        answerIndex = 0,
                        content = "Bad answer"
                    )
                )
            }

            // Invalid FK: draft_attachments referencing missing conversation or attachment must be rejected
            assertThrowsSqlConstraint {
                db.draftAttachmentDao().upsertDraftAttachment(
                    DraftAttachmentEntity(conversationId = "missing-conv", attachmentId = "missing-att")
                )
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun testV6SharedAttachments_multipleQuestionVersionsDraftsAndDeleteRestrict() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            db.conversationDao().insertConversation(
                ConversationEntity(id = "c1", workspaceId = "ws-1", title = "Shared Chat", endpointProfileId = "p1")
            )
            db.messageDao().insertMessage(
                MessageEntity(id = "u1", conversationId = "c1", role = "user", content = "V2")
            )
            val sharedAtt = AttachmentEntity(
                attachmentId = UUID.randomUUID().toString(),
                originalFileName = "diagram.png",
                mimeType = "image/png",
                fileSizeBytes = 2048L,
                sha256 = "abc123",
                storageRef = "blobs/shared.blob",
                attachmentType = AttachmentMediaCategory.IMAGE,
                availabilityStatus = AttachmentAvailabilityStatus.AVAILABLE,
                lifecycleState = AttachmentLifecycleState.COMMITTED
            )
            db.attachmentDao().upsertAttachment(sharedAtt)

            // Link single attachment across 3 question versions AND a draft attachment
            for (idx in 0..2) {
                val qvId = "u1_qv_$idx"
                db.questionVersionDao().upsertQuestionVersion(
                    QuestionVersionEntity(versionId = qvId, messageId = "u1", versionIndex = idx, content = "Edit $idx")
                )
                db.questionVersionDao().upsertQuestionVersionAttachment(
                    QuestionVersionAttachmentEntity(questionVersionId = qvId, attachmentId = sharedAtt.attachmentId, displayOrder = 0)
                )
            }
            db.draftAttachmentDao().upsertDraftAttachment(
                DraftAttachmentEntity(conversationId = "c1", attachmentId = sharedAtt.attachmentId, displayOrder = 0)
            )

            assertEquals(4, db.attachmentDao().getTotalReferenceCount(sharedAtt.attachmentId))
            assertTrue(db.attachmentDao().getUnreferencedAttachments().isEmpty())

            // Deleting the shared AttachmentEntity MUST be blocked by ON DELETE RESTRICT
            assertThrowsSqlConstraint {
                db.attachmentDao().deleteAttachmentById(sharedAtt.attachmentId)
            }

            // Deleting one question version removes only its link; attachment stays intact
            db.questionVersionDao().deleteQuestionVersion("u1_qv_0")
            assertEquals(3, db.attachmentDao().getTotalReferenceCount(sharedAtt.attachmentId))
            assertNotNull(db.attachmentDao().getAttachmentById(sharedAtt.attachmentId))

            // Upserting the parent MessageEntity MUST NOT cascade-delete remaining question versions
            db.messageDao().insertMessage(
                MessageEntity(id = "u1", conversationId = "c1", role = "user", content = "Updated Display Text", activeQuestionVersionId = "u1_qv_2")
            )
            assertEquals(2, db.questionVersionDao().getVersionsForMessage("u1").size)
            assertEquals(3, db.attachmentDao().getTotalReferenceCount(sharedAtt.attachmentId))

            // Deleting the conversation cascades messages, question_versions, join links, and draft_attachments
            db.conversationDao().deleteConversation("c1")
            assertEquals(0, db.attachmentDao().getTotalReferenceCount(sharedAtt.attachmentId))
            val unreferenced = db.attachmentDao().getUnreferencedAttachments()
            assertEquals(1, unreferenced.size)
            assertEquals(sharedAtt.attachmentId, unreferenced[0].attachmentId)

            // Now that reference count is 0, deleting the AttachmentEntity succeeds cleanly
            db.attachmentDao().deleteAttachmentById(sharedAtt.attachmentId)
            assertNull(db.attachmentDao().getAttachmentById(sharedAtt.attachmentId))
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 2. Full Controlled Data-Preserving Migration (Room v5 -> v6)
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_preservesAllUserDataSettingsProfilesLogsAndConvertsAttachments() = runBlocking {
        val dbName = newDbName("mig_full_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        // Create diagnostic log sentinel files that MUST NEVER be touched by migration
        val ronovaLogsDir = File(storageRootDir, "ronova_logs").apply { mkdirs() }
        val exportedLogsDir = File(storageRootDir, "exported_logs").apply { mkdirs() }
        val logSentinel = File(ronovaLogsDir, "session.log").apply { writeText("DIAGNOSTIC_LOG_INTACT") }
        val exportSentinel = File(exportedLogsDir, "export_01.txt").apply { writeText("EXPORTED_LOG_INTACT") }

        val pngBytes = ByteArray(1024) { (it * 31 % 251).toByte() }
        val pngBase64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)
        val txtContent = "Line 1: Quadratic equation notes\nLine 2: x^2 + 1 = 0\nLine 3: x = +-i"
        val txtBytes = txtContent.toByteArray(Charsets.UTF_8)

        val sharedAttJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "legacy-att-img-1")
                put("name", "quadratic_plot.png")
                put("mimeType", "image/png; charset=binary")
                put("sizeBytes", pngBytes.size)
                put("base64Data", pngBase64)
            })
            put(JSONObject().apply {
                put("id", "legacy-att-txt-1")
                put("name", "pasted_notes.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", txtBytes.size)
                put("extractedText", txtContent)
                put("lineCount", 3)
            })
        }.toString()

        // Duplicate the exact same attachments across 3 question versions AND top-level attachmentsJson
        val questionVersionsJson = JSONArray().apply {
            for (v in 0..2) {
                put(JSONObject().apply {
                    put("versionId", "u1_qv_$v")
                    put("content", "Question edit version $v")
                    put("createdAt", 2000L + v * 100L)
                    put("attachmentsJson", sharedAttJson)
                })
            }
        }.toString()

        val answerHistoryJson = JSONArray().apply {
            for (a in 0..2) {
                put(JSONObject().apply {
                    put("answerId", "a1_av_$a")
                    put("questionVersionId", "u1_qv_$a")
                    put("questionContent", "Question edit version $a")
                    put("content", "Assistant response version $a")
                    put("reasoningContent", "Reasoning trace $a")
                    put("thoughtDurationSeconds", 5 + a)
                    put("createdAt", 2050L + a * 100L)
                })
            }
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            // Seed settings, profiles, encrypted credentials, category mappings, workspaces
            raw.execSQL(
                """
                INSERT INTO endpoint_profiles (id, name, category, providerType, baseUrl, encryptedApiKey, selectedModel,
                    chatCapability, visionCapability, toolsCapability, streamingCapability, thinkingCapability,
                    contextLength, thinkingBudget, createdAt)
                VALUES ('prof-1', 'Gemini Pro', 'ASTRA', 'GEMINI', 'https://api.example.com', 'ENC_V1_CIPHERTEXT_XYZ', 'gemini-2.5-pro',
                    1, 1, 1, 1, 1, 128000, 4096, '2026-01-01T00:00:00Z')
                """.trimIndent()
            )
            raw.execSQL("INSERT INTO category_active_profiles (category, endpointProfileId) VALUES ('ASTRA', 'prof-1')")
            raw.execSQL("INSERT INTO workspaces (id, name, defaultEndpointProfileId, createdAt) VALUES ('ws-custom', 'Math Lab', 'prof-1', 1000)")
            raw.execSQL("INSERT INTO app_settings (id, pasteToFileThreshold, defaultThinkingEnabled, defaultThinkingBudget, language) VALUES (1, 25, 0, 8192, 'en')")

            // Active conversation + empty conversation
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-1', 'ws-custom', 'Quadratic Study', 'prof-1', 1, 1500, 3000)")
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-empty', 'ws-custom', 'Empty Draft Chat', 'prof-1', 0, 1600, 1600)")

            // Turn 1: edited user message + multi-answer assistant message
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES (?, 'conv-1', 'user', 'Question edit version 1', NULL, NULL, ?, 2000, ?, 'u1_qv_1', NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf("u1", sharedAttJson, questionVersionsJson)
            )
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES (?, 'conv-1', 'assistant', 'Assistant response version 1', 'Reasoning trace 1', 6, NULL, 2050, NULL, NULL, ?, 1, 'u1', 'COMPLETED')
                """.trimIndent(),
                arrayOf("a1", answerHistoryJson)
            )

            // Turn 2: older pre-v5 style messages (NULL JSON versioning columns)
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u2', 'conv-1', 'user', 'Legacy simple question', NULL, NULL, NULL, 3000, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent()
            )
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('a2', 'conv-1', 'assistant', 'Legacy simple answer', 'Simple thought', 2, NULL, 3050, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent()
            )
        }

        var summary: Migration5To6Summary? = null
        val migration = Migration5To6(
            storageManager = storageManager,
            contentAccess = contentAccess,
            context = context,
            tempScratchDir = tempRootDir,
            onMigrationComplete = { summary = it }
        )

        val db = AppDatabase.buildDatabase(context, dbName, migration, allowMainThreadQueries = true)
        try {
            // Trigger migration and Room schema validation
            val profile = db.endpointProfileDao().getProfileById("prof-1")
            assertNotNull("Endpoint profile must be preserved", profile)
            assertEquals("ENC_V1_CIPHERTEXT_XYZ", profile?.encryptedApiKey)
            assertEquals(4096, profile?.thinkingBudget)

            val activeCat = db.endpointProfileDao().getActiveProfileForCategory("ASTRA")
            assertEquals("prof-1", activeCat?.endpointProfileId)

            val ws = db.workspaceDao().getWorkspaceById("ws-custom")
            assertEquals("Math Lab", ws?.name)

            val settings = db.settingsDao().getSettingsDirect()
            assertEquals(25, settings?.pasteToFileThreshold)
            assertEquals(false, settings?.defaultThinkingEnabled)
            assertEquals(8192, settings?.defaultThinkingBudget)
            assertEquals("en", settings?.language)

            // Both conversations preserved (including empty conversation)
            assertNotNull(db.conversationDao().getConversationById("conv-1"))
            assertNotNull(db.conversationDao().getConversationById("conv-empty"))
            assertTrue(db.messageDao().getMessagesList("conv-empty").isEmpty())

            // Messages preserved
            val migratedMessages = db.messageDao().getMessagesList("conv-1")
            assertEquals(4, migratedMessages.size)
            assertEquals("u1_qv_1", migratedMessages[0].activeQuestionVersionId)
            assertEquals("a1_av_1", migratedMessages[1].activeAnswerId)
            assertEquals(1, migratedMessages[1].activeAnswerIndex)
            assertEquals("u1", migratedMessages[1].parentUserMessageId)
            assertEquals("u2", migratedMessages[3].parentUserMessageId)

            // Question versions preserved
            val u1Versions = db.questionVersionDao().getVersionsWithAttachmentsForMessage("u1")
            assertEquals(3, u1Versions.size)
            assertEquals("Question edit version 0", u1Versions[0].questionVersion.content)
            assertEquals("Question edit version 2", u1Versions[2].questionVersion.content)

            // All 3 versions share the EXACT SAME 2 AttachmentEntity IDs (zero duplication!)
            val allAttachments = db.attachmentDao().getAllAttachments()
            assertEquals("Repeated copies across 3 versions + attachmentsJson must deduplicate to 2 rows", 2, allAttachments.size)

            val storageInfo = storageManager.getStorageInfo().getOrNull()
            assertNotNull(storageInfo)
            assertEquals("Physical blobs must contain exactly 2 deduplicated files", 2, storageInfo?.finalizedCount)

            val imgAtt = allAttachments.first { it.originalFileName == "quadratic_plot.png" }
            val txtAtt = allAttachments.first { it.originalFileName == "pasted_notes.txt" }
            assertEquals("image/png", imgAtt.mimeType)
            assertEquals(AttachmentMediaCategory.IMAGE, imgAtt.attachmentType)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, imgAtt.availabilityStatus)
            assertEquals(pngBytes.size.toLong(), imgAtt.fileSizeBytes)
            assertNotNull(imgAtt.sha256)
            assertNotNull(imgAtt.storageRef)
            assertEquals(3, db.attachmentDao().getTotalReferenceCount(imgAtt.attachmentId))

            assertEquals("text/plain", txtAtt.mimeType)
            assertEquals(AttachmentMediaCategory.TEXT, txtAtt.attachmentType)
            assertEquals(3, txtAtt.lineCount)
            assertEquals(txtBytes.size.toLong(), txtAtt.fileSizeBytes)
            assertEquals(3, db.attachmentDao().getTotalReferenceCount(txtAtt.attachmentId))

            // Verify physical bytes via Phase 1 AttachmentContentAccess
            val readPng = contentAccess.openContentStream(imgAtt.attachmentId, verifyIntegrityBeforeOpen = true)
                .getOrNull()!!.use { it.readBytes() }
            assertArrayEquals(pngBytes, readPng)

            val readTxt = contentAccess.openContentStream(txtAtt.attachmentId, verifyIntegrityBeforeOpen = true)
                .getOrNull()!!.use { it.readBytes() }
            assertArrayEquals(txtBytes, readTxt)

            // Answer versions preserved & linked to question versions
            val a1Answers = db.answerVersionDao().getAnswersForMessage("a1")
            assertEquals(3, a1Answers.size)
            assertEquals("u1_qv_0", a1Answers[0].questionVersionId)
            assertEquals("u1_qv_1", a1Answers[1].questionVersionId)
            assertEquals("Reasoning trace 2", a1Answers[2].reasoningContent)
            assertEquals(7, a1Answers[2].thoughtDurationSeconds)

            // Pre-v5 style turn 2 synthesized cleanly
            val u2Versions = db.questionVersionDao().getVersionsForMessage("u2")
            assertEquals(1, u2Versions.size)
            val a2Answers = db.answerVersionDao().getAnswersForMessage("a2")
            assertEquals(1, a2Answers.size)
            assertEquals(u2Versions[0].versionId, a2Answers[0].questionVersionId)

            // Zero migration issues recorded
            assertEquals(0, db.migrationIssueDao().countIssues())

            // Summary counters match
            assertNotNull(summary)
            assertEquals(4, summary?.messagesMigrated)
            assertEquals(2, summary?.attachmentsConverted)
            assertTrue((summary?.attachmentsDeduplicated ?: 0) >= 6)

            // Diagnostic logs completely untouched
            assertEquals("DIAGNOSTIC_LOG_INTACT", logSentinel.readText())
            assertEquals("EXPORTED_LOG_INTACT", exportSentinel.readText())
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 3. Large Oversized Legacy Attachment (> 2 MiB CursorWindow Limit)
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_largeOversizedLegacyAttachmentPayload_bypassesCursorWindowLimit() = runBlocking {
        val dbName = newDbName("mig_large_blob_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        // 2.6 MiB raw binary -> ~3.47 MiB Base64 JSON string (exceeds Android's 2 MiB CursorWindow!)
        val largeRawBytes = ByteArray(2_600_000) { i -> ((i * 17 + 13) and 0xFF).toByte() }
        val expectedSha256 = sha256Hex(largeRawBytes)
        val largeBase64 = Base64.encodeToString(largeRawBytes, Base64.NO_WRAP)

        val largeAttJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "huge-att-001")
                put("name", "highres_scan.jpg")
                put("mimeType", "image/jpeg")
                put("sizeBytes", largeRawBytes.size)
                put("base64Data", largeBase64)
            })
        }.toString()
        assertTrue("Serialized JSON must exceed 2 MiB CursorWindow limit", largeAttJson.length > 3_000_000)

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-big', 'ws-1', 'Big File Chat', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-big', 'conv-big', 'user', 'Analyze this large scan', NULL, NULL, ?, 1010, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(largeAttJson)
            )
        }

        val migration = Migration5To6(
            storageManager = storageManager,
            contentAccess = contentAccess,
            context = context,
            tempScratchDir = tempRootDir
        )

        val db = AppDatabase.buildDatabase(context, dbName, migration, allowMainThreadQueries = true)
        try {
            val attachments = db.attachmentDao().getAllAttachments()
            assertEquals(1, attachments.size)
            val migrated = attachments[0]
            assertEquals("highres_scan.jpg", migrated.originalFileName)
            assertEquals(largeRawBytes.size.toLong(), migrated.fileSizeBytes)
            assertEquals(expectedSha256, migrated.sha256)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, migrated.availabilityStatus)

            val integrity = contentAccess.verifyIntegrity(migrated.attachmentId, expectedSha256, largeRawBytes.size.toLong())
            assertTrue(integrity.isSuccess)
            assertTrue(integrity.getOrNull()?.isValid == true)
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 4. Conversations with Many Messages
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_manyMessagesInConversation_preservesOrderAndLinks() = runBlocking {
        val dbName = newDbName("mig_many_msgs_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)
        val turnCount = 60 // 120 messages total

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-long', 'ws-1', 'Long History', 'p1', 1, 1000, 99999)")
            for (t in 0 until turnCount) {
                val uId = "u-$t"
                val aId = "a-$t"
                val tBase = 10_000L + t * 100L
                val attJson = if (t % 10 == 0) {
                    JSONArray().apply {
                        put(JSONObject().apply {
                            put("id", "txt-$t")
                            put("name", "snippet_$t.txt")
                            put("mimeType", "text/plain")
                            put("sizeBytes", 16)
                            put("extractedText", "Snippet body #$t")
                            put("lineCount", 1)
                        })
                    }.toString()
                } else null

                raw.execSQL(
                    """
                    INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                        attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                        activeAnswerIndex, parentUserMessageId, generationStatus)
                    VALUES (?, 'conv-long', 'user', ?, NULL, NULL, ?, ?, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                    """.trimIndent(),
                    arrayOf<Any?>(uId, "User turn $t", attJson, tBase)
                )
                raw.execSQL(
                    """
                    INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                        attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                        activeAnswerIndex, parentUserMessageId, generationStatus)
                    VALUES (?, 'conv-long', 'assistant', ?, NULL, NULL, NULL, ?, NULL, NULL, NULL, 0, ?, 'COMPLETED')
                    """.trimIndent(),
                    arrayOf<Any>(aId, "Assistant turn $t", tBase + 50L, uId)
                )
            }
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir),
            allowMainThreadQueries = true
        )
        try {
            val msgs = db.messageDao().getMessagesList("conv-long")
            assertEquals(turnCount * 2, msgs.size)
            assertEquals("u-0", msgs.first().id)
            assertEquals("a-${turnCount - 1}", msgs.last().id)
            assertEquals(turnCount, db.messageDao().countUserMessages("conv-long"))
            assertEquals(6, db.attachmentDao().getAllAttachments().size)
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 5. Missing / Corrupt Legacy Attachments Preserved Without Fabrication
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_missingAndCorruptLegacyAttachments_preservedWithDiagnostics() = runBlocking {
        val dbName = newDbName("mig_unrecoverable_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        val brokenAttsJson = JSONArray().apply {
            // 1. Missing content completely
            put(JSONObject().apply {
                put("id", "att-missing-content")
                put("name", "lost_file.pdf")
                put("mimeType", "application/pdf")
                put("sizeBytes", 4096)
            })
            // 2. Corrupt Base64 payload
            put(JSONObject().apply {
                put("id", "att-corrupt-b64")
                put("name", "broken_image.png")
                put("mimeType", "image/png")
                put("sizeBytes", 512)
                put("base64Data", "%%%NOT_VALID_BASE64%%%!!!")
            })
            // 3. Missing file:// URI
            put(JSONObject().apply {
                put("id", "att-missing-uri")
                put("name", "vanished.docx")
                put("mimeType", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                put("sizeBytes", 8192)
                put("uriString", "file:///nonexistent/path/vanished.docx")
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-broken', 'ws-1', 'Broken Atts', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-broken', 'conv-broken', 'user', 'Check these old files', NULL, NULL, ?, 1010, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(brokenAttsJson)
            )
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir),
            allowMainThreadQueries = true
        )
        try {
            // Message itself preserved cleanly
            val msg = db.messageDao().getMessageById("u-broken")
            assertNotNull(msg)
            assertEquals("Check these old files", msg?.content)

            // All 3 attachment metadata records preserved (NOT silently dropped!)
            val attachments = db.attachmentDao().getAllAttachments()
            assertEquals(3, attachments.size)

            val byName = attachments.associateBy { it.originalFileName }
            assertEquals(AttachmentAvailabilityStatus.UNRECOVERABLE, byName["lost_file.pdf"]?.availabilityStatus)
            assertNull(byName["lost_file.pdf"]?.storageRef)
            assertNotNull(byName["lost_file.pdf"]?.migrationNotes)

            assertEquals(AttachmentAvailabilityStatus.CORRUPTED, byName["broken_image.png"]?.availabilityStatus)
            assertNull(byName["broken_image.png"]?.storageRef)

            assertEquals(AttachmentAvailabilityStatus.MISSING, byName["vanished.docx"]?.availabilityStatus)
            assertNull(byName["vanished.docx"]?.storageRef)

            // Still linked to the question version so UI/history knows they existed
            val qvs = db.questionVersionDao().getVersionsWithAttachmentsForMessage("u-broken")
            assertEquals(1, qvs.size)
            assertEquals(3, qvs[0].orderedAttachments.size)

            // Zero fabricated blobs created in physical storage
            assertEquals(0, storageManager.getStorageInfo().getOrNull()?.finalizedCount)

            // All 3 issues recorded with conversationId & messageId in storage_migration_issues
            val issues = db.migrationIssueDao().getIssuesForConversation("conv-broken")
            assertEquals(3, issues.size)
            val codes = issues.map { it.issueCode }.toSet()
            assertTrue(Migration5To6.ISSUE_MISSING_CONTENT in codes)
            assertTrue(Migration5To6.ISSUE_CORRUPT_BASE64 in codes)
            assertTrue(Migration5To6.ISSUE_MISSING_FILE_URI in codes)
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 6. Interrupted Migration, Transaction Failure Rollback, and Safe Retry
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_interruptedMigration_rollsBackCleanlyAndRetriesIdempotently() = runBlocking {
        val dbName = newDbName("mig_retry_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        val payloadBytes = "Recoverable important document content".toByteArray(Charsets.UTF_8)
        val attJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "retry-att-1")
                put("name", "important.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", payloadBytes.size)
                put("extractedText", String(payloadBytes, Charsets.UTF_8))
                put("lineCount", 1)
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-retry', 'ws-1', 'Retry Chat', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-retry', 'conv-retry', 'user', 'Please keep this safe', NULL, NULL, ?, 1010, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(attJson)
            )
        }

        // Attempt 1: Simulate DB/process failure right before commit
        val failingMigration = Migration5To6(
            storageManager = storageManager,
            contentAccess = contentAccess,
            context = context,
            tempScratchDir = tempRootDir,
            onBeforeCommitHook = { throw IllegalStateException("Simulated pre-commit crash") }
        )

        val failedDb = AppDatabase.buildDatabase(context, dbName, failingMigration, allowMainThreadQueries = true)
        var threwExpected = false
        try {
            failedDb.conversationDao().getConversationById("conv-retry")
        } catch (e: IllegalStateException) {
            threwExpected = e.message?.contains("Simulated pre-commit crash") == true
        } finally {
            failedDb.close()
        }
        assertTrue("Interrupted migration MUST fail instead of falsely reporting success", threwExpected)

        // Verify original v5 DB is completely intact at user_version = 5!
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { rawCheck ->
            assertEquals("Original DB must still be version 5 after rollback", 5, rawCheck.version)
            rawCheck.rawQuery("SELECT content, attachmentsJson FROM messages WHERE id = 'u-retry'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Please keep this safe", c.getString(0))
                assertTrue(c.getString(1).contains("important.txt"))
            }
        }

        // Verify uncommitted physical blobs were rolled back cleanly
        assertEquals(
            "Uncommitted physical blobs from failed migration must be rolled back",
            0,
            storageManager.getStorageInfo().getOrNull()?.finalizedCount
        )

        // Attempt 2: Retry migration cleanly on the exact same DB file
        val retryMigration = Migration5To6(
            storageManager = storageManager,
            contentAccess = contentAccess,
            context = context,
            tempScratchDir = tempRootDir
        )
        val recoveredDb = AppDatabase.buildDatabase(context, dbName, retryMigration, allowMainThreadQueries = true)
        try {
            val msg = recoveredDb.messageDao().getMessageById("u-retry")
            assertNotNull(msg)
            assertEquals("Please keep this safe", msg?.content)

            val atts = recoveredDb.attachmentDao().getAllAttachments()
            assertEquals(1, atts.size)
            assertEquals("important.txt", atts[0].originalFileName)
            assertEquals(1, storageManager.getStorageInfo().getOrNull()?.finalizedCount)

            val readBack = contentAccess.openContentStream(atts[0].attachmentId, verifyIntegrityBeforeOpen = true)
                .getOrNull()!!.use { it.readBytes() }
            assertArrayEquals(payloadBytes, readBack)
        } finally {
            recoveredDb.close()
        }
    }

    // -------------------------------------------------------------------------
    // 7. Filesystem Write Failure During Migration Rolls Back Cleanly
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_filesystemWriteFailure_rollsBackBlobsAndDatabase() = runBlocking {
        val dbName = newDbName("mig_fs_fail_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        val twoAttsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "fs-att-1")
                put("name", "first.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", 10)
                put("extractedText", "first-file")
            })
            put(JSONObject().apply {
                put("id", "fs-att-2")
                put("name", "second.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", 11)
                put("extractedText", "second-file")
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-fs', 'ws-1', 'FS Failure', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-fs', 'conv-fs', 'user', 'Two files', NULL, NULL, ?, 1010, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(twoAttsJson)
            )
        }

        // Delegate storage manager that succeeds on first.txt and persistently fails on second.txt (simulated disk full)
        var importCalls = 0
        val failingStorage = object : AttachmentStorageManager {
            override suspend fun initialize(): AttachmentStorageResult<AttachmentStorageInfo> = storageManager.initialize()
            override suspend fun importFromStream(inputStream: InputStream, request: AttachmentImportRequest): AttachmentStorageResult<StoredAttachment> {
                importCalls++
                return if (request.originalFileName == "second.txt") {
                    inputStream.close()
                    AttachmentStorageResult.Failure(AttachmentStorageError.IoError("Simulated ENOSPC disk full"))
                } else {
                    storageManager.importFromStream(inputStream, request)
                }
            }
            override suspend fun exists(attachmentId: String) = storageManager.exists(attachmentId)
            override suspend fun getMetadata(attachmentId: String) = storageManager.getMetadata(attachmentId)
            override suspend fun deleteAttachment(attachmentId: String) = storageManager.deleteAttachment(attachmentId)
            override suspend fun getStorageInfo() = storageManager.getStorageInfo()
            override suspend fun cleanupAbandonedStagingFiles(minAgeMs: Long): AttachmentStorageResult<StagingCleanupReport> =
                storageManager.cleanupAbandonedStagingFiles(minAgeMs)
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(failingStorage, contentAccess, context, tempRootDir),
            allowMainThreadQueries = true
        )
        var caught: Throwable? = null
        try {
            db.conversationDao().getConversationById("conv-fs")
        } catch (t: Throwable) {
            caught = t
        } finally {
            db.close()
        }

        assertTrue(
            "Filesystem write error MUST abort migration with MigrationStorageException containing ENOSPC (importCalls=$importCalls, caught=${caught?.javaClass?.name}: ${caught?.message})",
            caught is MigrationStorageException && caught.message?.contains("ENOSPC") == true
        )
        assertEquals(
            "1st blob imported before 2nd write failed MUST be rolled back",
            0,
            storageManager.getStorageInfo().getOrNull()?.finalizedCount
        )
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { rawCheck ->
            assertEquals("DB must remain cleanly at v5 after filesystem write failure", 5, rawCheck.version)
        }
    }

    // -------------------------------------------------------------------------
    // 8. Chained Migration v4 -> v5 -> v6
    // -------------------------------------------------------------------------

    @Test
    fun testChainedMigration_v4ToV6_preservesLegacyMessagesAndAttachments() = runBlocking {
        val dbName = newDbName("mig_chain_v4_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        val v4AttJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "v4-att-1")
                put("name", "v4_note.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", 14)
                put("extractedText", "From version 4")
                put("lineCount", 1)
            })
        }.toString()

        createLegacyV4Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO workspaces (id, name, defaultEndpointProfileId, createdAt) VALUES ('ws-v4', 'V4 Workspace', NULL, 500)")
            raw.execSQL("INSERT INTO app_settings (id, pasteToFileThreshold, defaultThinkingEnabled, defaultThinkingBudget, language) VALUES (1, 18, 1, 3072, 'ar')")
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-v4', 'ws-v4', 'V4 Chat', 'p-v4', 1, 600, 700)")
            raw.execSQL(
                "INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds, attachmentsJson, createdAt) VALUES ('u-v4', 'conv-v4', 'user', 'Hello from v4', NULL, NULL, ?, 610)",
                arrayOf(v4AttJson)
            )
            raw.execSQL(
                "INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds, attachmentsJson, createdAt) VALUES ('a-v4', 'conv-v4', 'assistant', 'Reply from v4', 'V4 reasoning', 4, NULL, 620)"
            )
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir),
            allowMainThreadQueries = true
        )
        try {
            assertEquals("ar", db.settingsDao().getSettingsDirect()?.language)
            val msgs = db.messageDao().getMessagesList("conv-v4")
            assertEquals(2, msgs.size)
            assertEquals("Hello from v4", msgs[0].content)
            assertEquals("Reply from v4", msgs[1].content)
            assertEquals("u-v4", msgs[1].parentUserMessageId)

            val atts = db.attachmentDao().getAllAttachments()
            assertEquals(1, atts.size)
            assertEquals("v4_note.txt", atts[0].originalFileName)
            val bytes = contentAccess.openContentStream(atts[0].attachmentId).getOrNull()!!.use { it.readBytes() }
            assertEquals("From version 4", String(bytes, Charsets.UTF_8))
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // 9. Final Verification Tests: Process-Death Journal Recovery, Active Integrity,
    //    Deletion Policy, Size Consistency, and Repository Metadata Preservation
    // -------------------------------------------------------------------------

    /**
     * Simulates abrupt process termination AFTER physical blob finalization & journal sync
     * and BEFORE SQLite commit (skipping in-process `catch` rollback), then retries migration.
     *
     * Note: Robolectric runs in a single JVM process and cannot issue a real OS SIGKILL against
     * an Android child process; [SimulatedProcessDeathException] reproduces the exact post-kill
     * on-disk state (rolled-back v5 SQLite DB + finalized uncommitted blob + durable journal).
     */
    @Test
    fun testMigration5To6_simulatedProcessDeathAfterBlobFinalization_recoversWithoutDuplicatesOrDeletingValidBlobs() = runBlocking {
        val dbName = newDbName("mig_proc_death_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)
        val journalFile = Migration5To6Journal.defaultFile(storageRootDir)

        // 1. Seed a pre-existing valid non-journaled blob that MUST NEVER be deleted by migration recovery
        val preexistingBytes = "Pre-existing valid blob outside migration".toByteArray(Charsets.UTF_8)
        val preexistingBlob = storageManager.importFromStream(
            preexistingBytes.inputStream(),
            AttachmentImportRequest("existing_valid.txt", "text/plain", preexistingBytes.size.toLong())
        ).getOrNull()!!
        assertEquals(1, storageManager.getStorageInfo().getOrNull()?.finalizedCount)

        val docABytes = "Document A finalized before simulated kill".toByteArray(Charsets.UTF_8)
        val imgBBytes = ByteArray(512) { (it * 7 % 251).toByte() }
        val docCBytes = "Document C never imported during killed attempt".toByteArray(Charsets.UTF_8)
        val threeAttsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "pd-att-a")
                put("name", "doc_a.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", docABytes.size)
                put("extractedText", String(docABytes, Charsets.UTF_8))
                put("lineCount", 1)
            })
            put(JSONObject().apply {
                put("id", "pd-att-b")
                put("name", "img_b.png")
                put("mimeType", "image/png")
                put("sizeBytes", imgBBytes.size)
                put("base64Data", Base64.encodeToString(imgBBytes, Base64.NO_WRAP))
            })
            put(JSONObject().apply {
                put("id", "pd-att-c")
                put("name", "doc_c.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", docCBytes.size)
                put("extractedText", String(docCBytes, Charsets.UTF_8))
                put("lineCount", 1)
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-pd', 'ws-1', 'Process Death Chat', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-pd', 'conv-pd', 'user', 'Survive kill', NULL, NULL, ?, 1010, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(threeAttsJson)
            )
        }

        // 2. Attempt 1: Terminate right after blob finalization & journal sync, BEFORE SQLite commits.
        //    Because SimulatedProcessDeathException bypasses `catch` rollback, finalized blobs remain on disk.
        //    Note: AndroidX FrameworkSQLiteOpenHelper internally retries onUpgrade once on failure, so
        //    doc_a.txt is finalized on internal call 1, reused from journal + img_b.png finalized on internal call 2,
        //    while doc_c.txt is never imported during Attempt 1.
        val finalizedBeforeKillIds = mutableListOf<String>()
        val killedMigration = Migration5To6(
            storageManager = storageManager,
            contentAccess = contentAccess,
            context = context,
            tempScratchDir = tempRootDir,
            journalFile = journalFile,
            onAfterBlobFinalizedHook = { finalizedId ->
                finalizedBeforeKillIds += finalizedId
                throw SimulatedProcessDeathException("Simulated kill right after finalizing $finalizedId")
            }
        )
        val killedDb = AppDatabase.buildDatabase(context, dbName, killedMigration, allowMainThreadQueries = true)
        var killedAsExpected = false
        try {
            killedDb.conversationDao().getConversationById("conv-pd")
        } catch (_: SimulatedProcessDeathException) {
            killedAsExpected = true
        } finally {
            killedDb.close()
        }
        assertTrue("Simulated process termination must abort attempt 1 before commit", killedAsExpected)
        assertTrue("At least 1 blob must have been finalized before kill", finalizedBeforeKillIds.isNotEmpty())

        // Also seed a stale journaled blob (unmatched legacy key) to verify that unreused journaled
        // blobs ARE cleaned up on retry, while the non-journaled preexistingBlob is NEVER touched.
        val staleOrphanBytes = "Orphaned blob tracked in migration journal".toByteArray(Charsets.UTF_8)
        val staleOrphanBlob = storageManager.importFromStream(
            staleOrphanBytes.inputStream(),
            AttachmentImportRequest("stale_orphan.txt", "text/plain", staleOrphanBytes.size.toLong())
        ).getOrNull()!!
        Migration5To6Journal(journalFile).appendAndSync(
            MigrationJournalEntry(
                attachmentId = staleOrphanBlob.attachmentId,
                legacyKeyFingerprint = "unmatched-legacy-key|stale_orphan.txt|text/plain|41",
                sha256 = staleOrphanBlob.sha256,
                originalFileName = staleOrphanBlob.originalFileName,
                mimeType = staleOrphanBlob.mimeType,
                fileSizeBytes = staleOrphanBlob.sizeBytes
            )
        )

        // Verify post-kill on-disk state:
        // - Original v5 DB is completely intact
        // - Durable journal exists and identifies every finalized uncommitted blob
        // - Pre-existing valid blob is still intact
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { rawCheck ->
            assertEquals("Original v5 DB must remain intact at version 5", 5, rawCheck.version)
            rawCheck.rawQuery("SELECT content FROM messages WHERE id = 'u-pd'", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("Survive kill", c.getString(0))
            }
        }
        assertTrue("Durable migration journal must exist after pre-commit termination", journalFile.exists())
        val journalEntries = Migration5To6Journal(journalFile).readEntries()
        assertTrue(
            "Journal must contain all finalized uncommitted blob IDs",
            finalizedBeforeKillIds.all { id -> journalEntries.any { it.attachmentId == id } }
        )
        assertTrue(contentAccess.verifyIntegrity(preexistingBlob.attachmentId).getOrNull()?.isValid == true)

        // 3. Attempt 2: Retry migration cleanly on the exact same DB + storage + journal
        var retrySummary: Migration5To6Summary? = null
        val retryMigration = Migration5To6(
            storageManager = storageManager,
            contentAccess = contentAccess,
            context = context,
            tempScratchDir = tempRootDir,
            journalFile = journalFile,
            onMigrationComplete = { retrySummary = it }
        )
        val recoveredDb = AppDatabase.buildDatabase(context, dbName, retryMigration, allowMainThreadQueries = true)
        try {
            val atts = recoveredDb.attachmentDao().getAllAttachments()
            assertEquals(3, atts.size)
            val docA = atts.first { it.originalFileName == "doc_a.txt" }
            val imgB = atts.first { it.originalFileName == "img_b.png" }
            val docC = atts.first { it.originalFileName == "doc_c.txt" }

            // Exact reuse: every blob finalized prior to simulated kill is reused with its exact UUID
            assertEquals(
                "Retry must reuse doc_a.txt verified blob from journal without creating duplicates",
                finalizedBeforeKillIds.first(),
                docA.attachmentId
            )
            if (finalizedBeforeKillIds.size >= 2) {
                assertEquals(
                    "Retry must reuse img_b.png verified blob from journal without creating duplicates",
                    finalizedBeforeKillIds[1],
                    imgB.attachmentId
                )
            }
            assertEquals(finalizedBeforeKillIds.size, retrySummary?.attachmentsReusedFromJournal)
            assertEquals(3 - finalizedBeforeKillIds.size, retrySummary?.attachmentsConverted)

            // Unreused journaled orphan blob MUST be cleaned up
            assertFalse(
                "Unreused journaled orphan blob must be deleted during recovery",
                storageManager.exists(staleOrphanBlob.attachmentId).getOrNull() == true
            )

            // Total physical blobs: 1 pre-existing valid + 3 migrated = 4 (ZERO duplicates!)
            assertEquals(4, storageManager.getStorageInfo().getOrNull()?.finalizedCount)

            // Pre-existing valid non-journaled blob MUST remain intact & readable
            assertTrue(contentAccess.verifyIntegrity(preexistingBlob.attachmentId).getOrNull()?.isValid == true)
            assertArrayEquals(
                preexistingBytes,
                contentAccess.openContentStream(preexistingBlob.attachmentId).getOrNull()!!.use { it.readBytes() }
            )

            // All 3 migrated attachments read back byte-for-byte intact
            assertArrayEquals(
                docABytes,
                contentAccess.openContentStream(docA.attachmentId, verifyIntegrityBeforeOpen = true).getOrNull()!!.use { it.readBytes() }
            )
            assertArrayEquals(
                imgBBytes,
                contentAccess.openContentStream(imgB.attachmentId, verifyIntegrityBeforeOpen = true).getOrNull()!!.use { it.readBytes() }
            )
            assertArrayEquals(
                docCBytes,
                contentAccess.openContentStream(docC.attachmentId, verifyIntegrityBeforeOpen = true).getOrNull()!!.use { it.readBytes() }
            )

            // Journal file must be deleted automatically AFTER SQLite committed v6 (in Callback.onOpen)
            assertFalse("Journal file must be removed after committed v6 open", journalFile.exists())
        } finally {
            recoveredDb.close()
        }
    }

    @Test
    fun testV6ActiveVersionIntegrity_crossMessageRejectionDeletionReconciliationAndIndexSync() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.conversationDao().insertConversation(
                ConversationEntity(id = "c1", workspaceId = "ws-1", title = "Integrity", endpointProfileId = "p1")
            )
            db.messageDao().insertMessage(MessageEntity(id = "u1", conversationId = "c1", role = "user", content = "U1"))
            db.messageDao().insertMessage(MessageEntity(id = "u2", conversationId = "c1", role = "user", content = "U2"))
            db.messageDao().insertMessage(
                MessageEntity(id = "a1", conversationId = "c1", role = "assistant", content = "A1", parentUserMessageId = "u1")
            )
            db.questionVersionDao().upsertQuestionVersions(
                listOf(
                    QuestionVersionEntity(versionId = "u1_qv_0", messageId = "u1", versionIndex = 0, content = "U1 v0"),
                    QuestionVersionEntity(versionId = "u2_qv_0", messageId = "u2", versionIndex = 0, content = "U2 v0")
                )
            )
            db.answerVersionDao().upsertAnswerVersions(
                listOf(
                    AnswerVersionEntity(answerId = "a1_av_0", assistantMessageId = "a1", questionVersionId = "u1_qv_0", answerIndex = 0, content = "Ans 0"),
                    AnswerVersionEntity(answerId = "a1_av_1", assistantMessageId = "a1", questionVersionId = "u1_qv_0", answerIndex = 1, content = "Ans 1"),
                    AnswerVersionEntity(answerId = "a1_av_2", assistantMessageId = "a1", questionVersionId = "u1_qv_0", answerIndex = 2, content = "Ans 2")
                )
            )

            // Cross-message activeQuestionVersionId MUST be rejected
            assertFalse(db.messageDao().setActiveQuestionVersion("u1", "u2_qv_0"))
            assertTrue(db.messageDao().setActiveQuestionVersion("u1", "u1_qv_0"))
            assertEquals("u1_qv_0", db.messageDao().getMessageById("u1")?.activeQuestionVersionId)

            // Non-existent activeAnswerId MUST be rejected; valid one updates BOTH ID and index
            assertFalse(db.messageDao().setActiveAnswerById("a1", "nonexistent_av"))
            assertTrue(db.messageDao().setActiveAnswerById("a1", "a1_av_1"))
            var a1 = db.messageDao().getMessageById("a1")!!
            assertEquals("a1_av_1", a1.activeAnswerId)
            assertEquals(1, a1.activeAnswerIndex)

            // Delete earlier answer (index 0) -> remaining indices compact to 0..1 and activeAnswerIndex stays synced to a1_av_1 (now index 0!)
            db.answerVersionDao().deleteAnswerVersionAndReconcile("a1_av_0")
            a1 = db.messageDao().getMessageById("a1")!!
            assertEquals("a1_av_1", a1.activeAnswerId)
            assertEquals("activeAnswerIndex must compact to match activeAnswerId position", 0, a1.activeAnswerIndex)
            assertEquals(listOf(0, 1), db.answerVersionDao().getAnswersForMessage("a1").map { it.answerIndex })

            // Delete currently active answer (a1_av_1) -> reconciles to remaining valid answer a1_av_2 at index 0 (never stale!)
            db.answerVersionDao().deleteAnswerVersionAndReconcile("a1_av_1")
            a1 = db.messageDao().getMessageById("a1")!!
            assertEquals("a1_av_2", a1.activeAnswerId)
            assertEquals(0, a1.activeAnswerIndex)
        } finally {
            db.close()
        }
    }

    @Test
    fun testV6QuestionVersionDeletionPolicy_blocksOrphanedAnswersWhileAllowingConversationCascade() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.conversationDao().insertConversation(
                ConversationEntity(id = "c-del", workspaceId = "ws-1", title = "Delete Policy", endpointProfileId = "p1")
            )
            db.messageDao().insertMessage(
                MessageEntity(id = "u1", conversationId = "c-del", role = "user", content = "Q2", activeQuestionVersionId = "u1_qv_1")
            )
            db.messageDao().insertMessage(
                MessageEntity(id = "a1", conversationId = "c-del", role = "assistant", content = "A1", parentUserMessageId = "u1")
            )
            db.questionVersionDao().upsertQuestionVersions(
                listOf(
                    QuestionVersionEntity(versionId = "u1_qv_0", messageId = "u1", versionIndex = 0, content = "Q1"),
                    QuestionVersionEntity(versionId = "u1_qv_1", messageId = "u1", versionIndex = 1, content = "Q2")
                )
            )
            db.answerVersionDao().upsertAnswerVersion(
                AnswerVersionEntity(answerId = "a1_av_0", assistantMessageId = "a1", questionVersionId = "u1_qv_0", answerIndex = 0, content = "Answer for Q1")
            )

            // Standalone delete of a question version referenced by historical answer MUST fail (NO ACTION prevents orphaned answer history)
            assertThrowsSqlConstraint {
                db.questionVersionDao().deleteQuestionVersion("u1_qv_0")
            }

            // Standalone delete of an unanswered question version succeeds and reconciles activeQuestionVersionId to u1_qv_0
            db.questionVersionDao().deleteQuestionVersionAndReconcile("u1_qv_1")
            assertEquals("u1_qv_0", db.messageDao().getMessageById("u1")?.activeQuestionVersionId)

            // Deleting the entire conversation cascades both u1->qv_0 and a1->av_0 cleanly in one statement
            db.conversationDao().deleteConversation("c-del")
            assertNull(db.conversationDao().getConversationById("c-del"))
            assertTrue(db.messageDao().getMessagesList("c-del").isEmpty())
            assertTrue(db.answerVersionDao().getAnswersForMessage("a1").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun testV6RepositoryBridge_preservesMigratedAttachmentMetadataOnSelectAnswerVersion() = runBlocking {
        val dbName = newDbName("mig_repo_bridge_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)

        val attJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "bridge-att-1")
                put("name", "chart.png")
                put("mimeType", "image/png")
                put("sizeBytes", 16)
                put("base64Data", Base64.encodeToString(ByteArray(16) { it.toByte() }, Base64.NO_WRAP))
            })
        }.toString()
        val qvJson = JSONArray().apply {
            put(JSONObject().apply {
                put("versionId", "u1_qv_0")
                put("content", "First question")
                put("createdAt", 1000L)
                put("attachmentsJson", attJson)
            })
            put(JSONObject().apply {
                put("versionId", "u1_qv_1")
                put("content", "Edited question")
                put("createdAt", 1100L)
                put("attachmentsJson", attJson)
            })
        }.toString()
        val avJson = JSONArray().apply {
            put(JSONObject().apply {
                put("answerId", "a1_av_0")
                put("questionVersionId", "u1_qv_0")
                put("questionContent", "First question")
                put("content", "First answer")
                put("createdAt", 1050L)
            })
            put(JSONObject().apply {
                put("answerId", "a1_av_1")
                put("questionVersionId", "u1_qv_1")
                put("questionContent", "Edited question")
                put("content", "Edited answer")
                put("createdAt", 1150L)
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-br', 'ws-1', 'Bridge Test', 'p1', 1, 900, 1200)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u1', 'conv-br', 'user', 'Edited question', NULL, NULL, ?, 1000, ?, 'u1_qv_1', NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(attJson, qvJson)
            )
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('a1', 'conv-br', 'assistant', 'Edited answer', NULL, NULL, NULL, 1050, NULL, NULL, ?, 1, 'u1', 'COMPLETED')
                """.trimIndent(),
                arrayOf(avJson)
            )
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir, Migration5To6Journal.defaultFile(storageRootDir)),
            allowMainThreadQueries = true
        )
        try {
            val migratedAttBefore = db.attachmentDao().getAllAttachments().single()
            assertNotNull(migratedAttBefore.sha256)
            assertNotNull(migratedAttBefore.storageRef)

            val repo = com.example.data.repository.ConversationRepository(db.conversationDao(), db.messageDao())
            assertTrue(repo.selectAnswerVersion("conv-br", "a1", 0))

            // Verify selectAnswerVersion synchronized both bubbles accurately
            val msgs = repo.getMessagesList("conv-br")
            assertEquals("First question", msgs[0].content)
            assertEquals("u1_qv_0", msgs[0].activeQuestionVersionId)
            assertEquals("First answer", msgs[1].content)
            assertEquals(0, msgs[1].activeAnswerIndex)

            // CRITICAL: Migrated AttachmentEntity sha256 & storageRef MUST NOT be overwritten by compatibility bridge!
            val migratedAttAfter = db.attachmentDao().getAttachmentById(migratedAttBefore.attachmentId)!!
            assertEquals(migratedAttBefore.sha256, migratedAttAfter.sha256)
            assertEquals(migratedAttBefore.storageRef, migratedAttAfter.storageRef)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, migratedAttAfter.availabilityStatus)

            // Verify existing conversation deletion still works cleanly with NO ACTION policy
            repo.deleteConversation("conv-br")
            assertNull(repo.getConversation("conv-br"))
            assertTrue(repo.getMessagesList("conv-br").isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun testMigration5To6_attachmentSizeConsistency_enforcesExactPhase1ByteLimit() = runBlocking {
        // Confirm Phase 1 default limit is exactly 50 MiB (52,428,800 bytes)
        assertEquals(52_428_800L, LocalAttachmentStorageManager.DEFAULT_MAX_FILE_SIZE_BYTES)

        val dbName = newDbName("mig_size_limit_v5_to_v6")
        val dbFile = context.getDatabasePath(dbName)
        val exactLimitBytes = 1024L
        val boundedStorage = LocalAttachmentStorageManager(storageRootDir, Dispatchers.IO, maxFileSizeBytes = exactLimitBytes)
        val boundedAccess = DefaultAttachmentContentAccess(boundedStorage)

        val atLimit = ByteArray(1024) { 0x41 }
        val overLimit = ByteArray(1025) { 0x42 }
        val attsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "att-at-limit")
                put("name", "at_limit.bin")
                put("mimeType", "application/octet-stream")
                put("sizeBytes", atLimit.size)
                put("base64Data", Base64.encodeToString(atLimit, Base64.NO_WRAP))
            })
            put(JSONObject().apply {
                put("id", "att-over-limit")
                put("name", "over_limit.bin")
                put("mimeType", "application/octet-stream")
                put("sizeBytes", overLimit.size)
                put("base64Data", Base64.encodeToString(overLimit, Base64.NO_WRAP))
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-lim', 'ws-1', 'Limit Test', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-lim', 'conv-lim', 'user', 'Size boundary', NULL, NULL, ?, 1010, NULL, NULL, NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(attsJson)
            )
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(boundedStorage, boundedAccess, context, tempRootDir, Migration5To6Journal.defaultFile(storageRootDir)),
            allowMainThreadQueries = true
        )
        try {
            val byName = db.attachmentDao().getAllAttachments().associateBy { it.originalFileName }
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, byName["at_limit.bin"]?.availabilityStatus)
            assertEquals(1024L, byName["at_limit.bin"]?.fileSizeBytes)

            assertEquals(AttachmentAvailabilityStatus.UNRECOVERABLE, byName["over_limit.bin"]?.availabilityStatus)
            assertNull(byName["over_limit.bin"]?.storageRef)
            val issues = db.migrationIssueDao().getIssuesForConversation("conv-lim")
            assertEquals(1, issues.size)
            assertEquals(Migration5To6.ISSUE_ATTACHMENT_TOO_LARGE, issues[0].issueCode)
        } finally {
            db.close()
        }
    }

    @Test
    fun testMigration6To7_upgradesExistingV6SetNullSchemaWithoutDataLoss() = runBlocking {
        val dbName = newDbName("mig_v6_to_v7")
        val dbFile = context.getDatabasePath(dbName)

        // 1. Seed a valid database, then reshape answer_versions + room_master_table + user_version
        //    to match the exact prior v6 install (ON DELETE SET NULL, hash 41a5ea39a1279832d4524b1e4ec5bb90).
        val seedDb = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir),
            allowMainThreadQueries = true
        )
        try {
            seedDb.conversationDao().insertConversation(
                ConversationEntity(id = "c-v6", workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID, title = "Existing V6 Chat", endpointProfileId = "p1")
            )
            seedDb.messageDao().insertMessage(
                MessageEntity(id = "u-v6", conversationId = "c-v6", role = "user", content = "V6 prompt", activeQuestionVersionId = "qv-v6", createdAt = 100L)
            )
            seedDb.questionVersionDao().upsertQuestionVersion(
                QuestionVersionEntity(versionId = "qv-v6", messageId = "u-v6", versionIndex = 0, content = "V6 prompt", createdAt = 100L)
            )
            seedDb.messageDao().insertMessage(
                MessageEntity(id = "a-v6", conversationId = "c-v6", role = "assistant", content = "V6 answer", activeAnswerId = "av-v6", activeAnswerIndex = 0, parentUserMessageId = "u-v6", createdAt = 200L)
            )
            seedDb.answerVersionDao().upsertAnswerVersion(
                AnswerVersionEntity(answerId = "av-v6", assistantMessageId = "a-v6", questionVersionId = "qv-v6", answerIndex = 0, questionContentSnapshot = "V6 prompt", content = "V6 answer", reasoningContent = "V6 thought", thoughtDurationSeconds = 2, createdAt = 200L)
            )
        } finally {
            seedDb.close()
        }

        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { raw ->
            raw.execSQL("PRAGMA foreign_keys=OFF")
            raw.execSQL("ALTER TABLE `answer_versions` RENAME TO `answer_versions_old`")
            raw.execSQL(
                """
                CREATE TABLE `answer_versions` (
                    `answerId` TEXT NOT NULL,
                    `assistantMessageId` TEXT NOT NULL,
                    `questionVersionId` TEXT,
                    `answerIndex` INTEGER NOT NULL,
                    `questionContentSnapshot` TEXT NOT NULL,
                    `content` TEXT NOT NULL,
                    `reasoningContent` TEXT,
                    `thoughtDurationSeconds` INTEGER,
                    `providerType` TEXT,
                    `modelName` TEXT,
                    `generationStatus` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    PRIMARY KEY(`answerId`),
                    FOREIGN KEY(`assistantMessageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`questionVersionId`) REFERENCES `question_versions`(`versionId`) ON UPDATE NO ACTION ON DELETE SET NULL
                )
                """.trimIndent()
            )
            raw.execSQL("INSERT INTO `answer_versions` SELECT * FROM `answer_versions_old`")
            raw.execSQL("DROP TABLE `answer_versions_old`")
            raw.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_answer_versions_assistantMessageId_answerIndex` ON `answer_versions` (`assistantMessageId`, `answerIndex`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_versions_assistantMessageId_createdAt` ON `answer_versions` (`assistantMessageId`, `createdAt`)")
            raw.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_versions_questionVersionId` ON `answer_versions` (`questionVersionId`)")
            raw.execSQL("INSERT OR REPLACE INTO room_master_table (id, identity_hash) VALUES (42, '41a5ea39a1279832d4524b1e4ec5bb90')")
            raw.version = 6
        }

        // 2. Open with current AppDatabase (v8): must migrate cleanly without identity-hash crash or data loss
        val upgradedDb = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir),
            allowMainThreadQueries = true
        )
        try {
            assertEquals(8, upgradedDb.openHelper.readableDatabase.version)
            val answers = upgradedDb.answerVersionDao().getAnswersForMessage("a-v6")
            assertEquals(1, answers.size)
            assertEquals("av-v6", answers[0].answerId)
            assertEquals("qv-v6", answers[0].questionVersionId)
            assertEquals("V6 answer", answers[0].content)
            assertEquals("V6 thought", answers[0].reasoningContent)

            // Verify ON DELETE NO ACTION is now enforced on upgraded v7 DB
            assertThrowsSqlConstraint {
                upgradedDb.questionVersionDao().deleteQuestionVersion("qv-v6")
            }
        } finally {
            upgradedDb.close()
        }
    }

    // -------------------------------------------------------------------------
    // 10. Final Data-Preservation Fixes: Bounded-Memory Base64 Streaming &
    //     Isolated Question-Version / Nested-Attachment Recovery
    // -------------------------------------------------------------------------

    @Test
    fun testMigration5To6_largeBase64Attachment_streamsWithoutFullStringMaterializationAndPreservesSha256() = runBlocking {
        val dbName = newDbName("mig_large_b64_stream")
        val dbFile = context.getDatabasePath(dbName)

        // 6 MiB deterministic binary payload -> ~8.39 MiB Base64 (far larger than 2 MiB CursorWindow)
        val rawSize = 6 * 1024 * 1024
        val largeBytes = ByteArray(rawSize) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
        val expectedSha256 = sha256Hex(largeBytes)
        // Include data URI prefix + JSON-escaped slashes (JSONObject escapes '/' as '\/')
        val encodedBase64 = "data:application/octet-stream;base64," + Base64.encodeToString(largeBytes, Base64.NO_WRAP)

        // Also include a >1 MiB corrupt Base64 attachment (invalid character injected deep at offset ~1,000,000)
        // to prove strict Base64 validation still works during bounded streaming without aborting sibling records.
        val corruptRaw = ByteArray(1024 * 1024) { (it and 0xFF).toByte() }
        val corruptB64Chars = Base64.encodeToString(corruptRaw, Base64.NO_WRAP).toCharArray()
        corruptB64Chars[1_000_000] = '!'
        val corruptB64 = String(corruptB64Chars)

        val topLevelAttsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "large-att-1")
                put("name", "large_archive.bin")
                put("mimeType", "application/octet-stream")
                put("sizeBytes", rawSize.toLong())
                put("base64Data", encodedBase64)
            })
            put(JSONObject().apply {
                put("id", "corrupt-large-att-2")
                put("name", "corrupt_deep.bin")
                put("mimeType", "application/octet-stream")
                put("sizeBytes", corruptRaw.size.toLong())
                put("base64Data", corruptB64)
            })
        }.toString()

        // Also place the same 6 MiB attachment inside double-escaped nested questionVersionsJson.attachmentsJson
        val nestedSingleAttJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "large-att-1")
                put("name", "large_archive.bin")
                put("mimeType", "application/octet-stream")
                put("sizeBytes", rawSize.toLong())
                put("base64Data", encodedBase64)
            })
        }.toString()

        val qvJson = JSONArray().apply {
            put(JSONObject().apply {
                put("versionId", "qv-large-0")
                put("content", "Analyze large binary")
                put("createdAt", 1000L)
                put("attachmentsJson", nestedSingleAttJson)
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-large-b64', 'ws-1', 'Large Base64 Stream', 'p1', 1, 1000, 1000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-large', 'conv-large-b64', 'user', 'Analyze large binary', NULL, NULL, ?, 1010, ?, 'qv-large-0', NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(topLevelAttsJson, qvJson)
            )
        }

        var summary: Migration5To6Summary? = null
        val journalFile = Migration5To6Journal.defaultFile(storageRootDir)
        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(
                storageManager = storageManager,
                contentAccess = contentAccess,
                context = context,
                tempScratchDir = tempRootDir,
                journalFile = journalFile,
                onMigrationComplete = { summary = it }
            ),
            allowMainThreadQueries = true
        )
        try {
            val allAtts = db.attachmentDao().getAllAttachments()
            assertNotNull(summary)
            // Proof: 8.39 MiB Base64 payload + double-escaped nested attachmentsJson NEVER materialized as a String!
            assertTrue(
                "Expected bounded metadata-only materialized strings (< 2048 chars), but observed ${summary!!.maxMaterializedJsonStringChars} chars",
                summary!!.maxMaterializedJsonStringChars < 2048
            )
            assertEquals(2, allAtts.size)

            val largeAtt = allAtts.first { it.originalFileName == "large_archive.bin" }
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, largeAtt.availabilityStatus)
            assertEquals(rawSize.toLong(), largeAtt.fileSizeBytes)
            assertEquals(expectedSha256, largeAtt.sha256)
            assertNotNull(largeAtt.storageRef)

            // Exact byte-for-byte & SHA-256 verification via Phase 1 content access
            val integrity = contentAccess.verifyIntegrity(largeAtt.attachmentId, expectedSha256, rawSize.toLong()).getOrNull()
            assertTrue("Stored large blob must pass SHA-256 integrity verification", integrity?.isValid == true)
            val recoveredBytes = contentAccess.openContentStream(largeAtt.attachmentId, verifyIntegrityBeforeOpen = true)
                .getOrNull()!!.use { it.readBytes() }
            assertArrayEquals("Recovered bytes must match original 6 MiB payload byte-for-byte", largeBytes, recoveredBytes)

            // Duplicate across attachmentsJson + nested questionVersionsJson deduplicated to 1 physical blob
            assertEquals(1, storageManager.getStorageInfo().getOrNull()?.finalizedCount)

            // Corrupt >1 MiB Base64 attachment strictly rejected and preserved as CORRUPTED + diagnostic issue
            val corruptAtt = allAtts.first { it.originalFileName == "corrupt_deep.bin" }
            assertEquals(AttachmentAvailabilityStatus.CORRUPTED, corruptAtt.availabilityStatus)
            assertNull(corruptAtt.storageRef)
            val issues = db.migrationIssueDao().getIssuesForConversation("conv-large-b64")
            assertTrue(issues.any { it.issueCode == Migration5To6.ISSUE_CORRUPT_BASE64 && it.attachmentId == corruptAtt.attachmentId })

            // Zero temporary scratch files leaked after migration
            val remainingTmp = tempRootDir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertEquals("No temporary streaming scratch files may remain after migration", 0, remainingTmp.size)
            assertFalse("Journal file must be removed after commit", journalFile.exists())
        } finally {
            db.close()
        }
    }

    @Test
    fun testMigration5To6_malformedNestedAttachmentJsonInOneVersion_preservesAllVersionsAttachmentsAndAnswerLinks() = runBlocking {
        val dbName = newDbName("mig_malformed_nested_qv")
        val dbFile = context.getDatabasePath(dbName)

        val v0Text = "Historical attachment from version 0"
        val v2PngBytes = ByteArray(256) { (it * 13 % 251).toByte() }
        val v1OkText = "Recoverable sibling attachment before corrupt entry in v1"
        val v1TailText = "Recoverable sibling attachment after corrupt entry in v1"

        val v0AttsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "att-v0")
                put("name", "v0_spec.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", v0Text.length)
                put("extractedText", v0Text)
                put("lineCount", 1)
            })
        }.toString()

        val v2AttsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "att-v2")
                put("name", "v2_final.png")
                put("mimeType", "image/png")
                put("sizeBytes", v2PngBytes.size)
                put("base64Data", Base64.encodeToString(v2PngBytes, Base64.NO_WRAP))
            })
        }.toString()

        // Message A: qv-a1 has completely unparseable nested attachmentsJson ("NOT_VALID_JSON{{{")
        val qvJsonMsgA = JSONArray().apply {
            put(JSONObject().apply {
                put("versionId", "qv-a0")
                put("content", "First historical prompt A")
                put("createdAt", 1000L)
                put("attachmentsJson", v0AttsJson)
            })
            put(JSONObject().apply {
                put("versionId", "qv-a1")
                put("content", "Second historical prompt A with corrupt nested attachments")
                put("createdAt", 2000L)
                put("attachmentsJson", "NOT_VALID_JSON{{{")
            })
            put(JSONObject().apply {
                put("versionId", "qv-a2")
                put("content", "Third active prompt A")
                put("createdAt", 3000L)
                put("attachmentsJson", v2AttsJson)
            })
        }.toString()

        // Assistant A: 3 answers mapped to qv-a0, qv-a1, qv-a2 (activeAnswerIndex = 1 -> av-a1 -> qv-a1!)
        val ansHistoryMsgA = JSONArray().apply {
            put(JSONObject().apply {
                put("answerId", "av-a0")
                put("questionVersionId", "qv-a0")
                put("questionContent", "First historical prompt A")
                put("content", "Answer for v0")
                put("createdAt", 1050L)
            })
            put(JSONObject().apply {
                put("answerId", "av-a1")
                put("questionVersionId", "qv-a1")
                put("questionContent", "Second historical prompt A with corrupt nested attachments")
                put("content", "Answer for v1 despite corrupt nested attachments")
                put("createdAt", 2050L)
            })
            put(JSONObject().apply {
                put("answerId", "av-a2")
                put("questionVersionId", "qv-a2")
                put("questionContent", "Third active prompt A")
                put("content", "Answer for v2")
                put("createdAt", 3050L)
            })
        }.toString()

        // Message B: qv-b1 has partially malformed nested attachmentsJson (valid_ok, corrupt_type_field, valid_tail)
        val partiallyMalformedNestedJson = """
            [
                {"id":"att-b1-ok","name":"v1_ok.txt","mimeType":"text/plain","sizeBytes":${v1OkText.length},"extractedText":"$v1OkText","lineCount":1},
                {"id":"att-b1-bad","name":"v1_broken.pdf","mimeType":"application/pdf","sizeBytes":999,"base64Data":12345},
                {"id":"att-b1-tail","name":"v1_tail.txt","mimeType":"text/plain","sizeBytes":${v1TailText.length},"extractedText":"$v1TailText","lineCount":1}
            ]
        """.trimIndent()

        val qvJsonMsgB = JSONArray().apply {
            put(JSONObject().apply {
                put("versionId", "qv-b0")
                put("content", "Prompt B v0")
                put("createdAt", 4000L)
                put("attachmentsJson", v0AttsJson)
            })
            put(JSONObject().apply {
                put("versionId", "qv-b1")
                put("content", "Prompt B v1 with mixed nested attachments")
                put("createdAt", 5000L)
                put("attachmentsJson", partiallyMalformedNestedJson)
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-nest', 'ws-1', 'Nested Recovery', 'p1', 1, 1000, 5000)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-nest-a', 'conv-nest', 'user', 'Third active prompt A', NULL, NULL, ?, 1000, ?, 'qv-a2', NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(v2AttsJson, qvJsonMsgA)
            )
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('a-nest-a', 'conv-nest', 'assistant', 'Answer for v1 despite corrupt nested attachments', NULL, NULL, NULL, 1050, NULL, NULL, ?, 1, 'u-nest-a', 'COMPLETED')
                """.trimIndent(),
                arrayOf(ansHistoryMsgA)
            )
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-nest-b', 'conv-nest', 'user', 'Prompt B v1 with mixed nested attachments', NULL, NULL, NULL, 4000, ?, 'qv-b1', NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(qvJsonMsgB)
            )
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir, Migration5To6Journal.defaultFile(storageRootDir)),
            allowMainThreadQueries = true
        )
        try {
            // --- Verify Message A: ALL 3 question versions preserved in exact order with timestamps ---
            val qvsA = db.questionVersionDao().getVersionsWithAttachmentsForMessage("u-nest-a")
            assertEquals("All 3 question versions of u-nest-a must be preserved (never collapsed to active)", 3, qvsA.size)
            assertEquals(listOf("qv-a0", "qv-a1", "qv-a2"), qvsA.map { it.questionVersion.versionId })
            assertEquals(listOf(0, 1, 2), qvsA.map { it.questionVersion.versionIndex })
            assertEquals(listOf(1000L, 2000L, 3000L), qvsA.map { it.questionVersion.createdAt })
            assertEquals("First historical prompt A", qvsA[0].questionVersion.content)
            assertEquals("Second historical prompt A with corrupt nested attachments", qvsA[1].questionVersion.content)
            assertEquals("Third active prompt A", qvsA[2].questionVersion.content)

            // Unaffected versions' attachments intact & readable
            assertEquals(1, qvsA[0].orderedAttachments.size)
            assertEquals("v0_spec.txt", qvsA[0].orderedAttachments[0].originalFileName)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, qvsA[0].orderedAttachments[0].availabilityStatus)
            assertEquals(
                v0Text,
                String(contentAccess.openContentStream(qvsA[0].orderedAttachments[0].attachmentId).getOrNull()!!.use { it.readBytes() })
            )
            // Corrupt version qv-a1 has NO fabricated attachments and NO copied active attachments
            assertEquals(0, qvsA[1].orderedAttachments.size)
            // Active version qv-a2 keeps v2_final.png intact
            assertEquals(1, qvsA[2].orderedAttachments.size)
            assertEquals("v2_final.png", qvsA[2].orderedAttachments[0].originalFileName)
            assertArrayEquals(
                v2PngBytes,
                contentAccess.openContentStream(qvsA[2].orderedAttachments[0].attachmentId).getOrNull()!!.use { it.readBytes() }
            )

            // Active question version pointer preserved
            assertEquals("qv-a2", db.messageDao().getMessageById("u-nest-a")?.activeQuestionVersionId)

            // Answer-version associations preserved accurately across ALL 3 question versions (including qv-a1!)
            val answersA = db.answerVersionDao().getAnswersForMessage("a-nest-a")
            assertEquals(3, answersA.size)
            assertEquals(listOf("av-a0", "av-a1", "av-a2"), answersA.map { it.answerId })
            assertEquals(listOf("qv-a0", "qv-a1", "qv-a2"), answersA.map { it.questionVersionId })
            val assistantMsgA = db.messageDao().getMessageById("a-nest-a")!!
            assertEquals("av-a1", assistantMsgA.activeAnswerId)
            assertEquals(1, assistantMsgA.activeAnswerIndex)

            // --- Verify Message B: Partial attachment recovery INSIDE qv-b1 ---
            val qvsB = db.questionVersionDao().getVersionsWithAttachmentsForMessage("u-nest-b")
            assertEquals(2, qvsB.size)
            assertEquals(listOf("qv-b0", "qv-b1"), qvsB.map { it.questionVersion.versionId })
            val b1ByName = qvsB[1].orderedAttachments.associateBy { it.originalFileName }
            assertEquals(3, b1ByName.size)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, b1ByName["v1_ok.txt"]?.availabilityStatus)
            assertEquals(AttachmentAvailabilityStatus.CORRUPTED, b1ByName["v1_broken.pdf"]?.availabilityStatus)
            assertNull(b1ByName["v1_broken.pdf"]?.storageRef)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, b1ByName["v1_tail.txt"]?.availabilityStatus)
            assertEquals(
                v1TailText,
                String(contentAccess.openContentStream(b1ByName["v1_tail.txt"]!!.attachmentId).getOrNull()!!.use { it.readBytes() })
            )

            // Precise diagnostic issues recorded for qv-a1 and qv-b1
            val issues = db.migrationIssueDao().getIssuesForConversation("conv-nest")
            assertTrue(
                "Expected nested malformed issue recorded specifically for qv-a1",
                issues.any { it.issueCode == Migration5To6.ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON && it.questionVersionId == "qv-a1" }
            )
            assertTrue(
                "Expected nested malformed issue recorded specifically for broken attachment in qv-b1",
                issues.any {
                    it.issueCode == Migration5To6.ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON &&
                        it.questionVersionId == "qv-b1" &&
                        it.originalFileName == "v1_broken.pdf"
                }
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun testMigration5To6_malformedOuterQuestionVersionsJson_recoversValidVersionsWithoutFabricatingAndPreservesAnswerIntegrity() = runBlocking {
        val dbName = newDbName("mig_malformed_outer_qv")
        val dbFile = context.getDatabasePath(dbName)

        val outerV0Text = "Valid attachment on outer v0"
        val outerV0AttsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "att-outer-v0")
                put("name", "outer_v0.txt")
                put("mimeType", "text/plain")
                put("sizeBytes", outerV0Text.length)
                put("extractedText", outerV0Text)
                put("lineCount", 1)
            })
        }.toString()

        // Outer questionVersionsJson truncated mid-string inside qv-out-1's attachmentsJson!
        // qv-out-0 is completely valid; qv-out-1 has genuinely complete versionId/content/createdAt before truncation;
        // qv-out-lost was never written due to truncation and MUST NOT be fabricated.
        val validV0Obj = JSONObject().apply {
            put("versionId", "qv-out-0")
            put("content", "Outer version 0 intact")
            put("createdAt", 1000L)
            put("attachmentsJson", outerV0AttsJson)
        }.toString()
        val truncatedOuterQvJson = """[$validV0Obj,{"versionId":"qv-out-1","content":"Outer version 1 text intact","createdAt":2000,"attachmentsJson":"[{\"id\":\"trunc"""

        // Assistant has 3 answers: av-0 -> qv-out-0, av-1 -> qv-out-1, av-2 -> qv-out-lost (unrecoverable)
        val ansHistoryJson = JSONArray().apply {
            put(JSONObject().apply {
                put("answerId", "av-out-0")
                put("questionVersionId", "qv-out-0")
                put("questionContent", "Outer version 0 intact")
                put("content", "Reply 0")
                put("createdAt", 1100L)
            })
            put(JSONObject().apply {
                put("answerId", "av-out-1")
                put("questionVersionId", "qv-out-1")
                put("questionContent", "Outer version 1 text intact")
                put("content", "Reply 1")
                put("createdAt", 2100L)
            })
            put(JSONObject().apply {
                put("answerId", "av-out-2")
                put("questionVersionId", "qv-out-lost")
                put("questionContent", "Lost version 2 text")
                put("content", "Reply 2 for unrecoverable version")
                put("createdAt", 3100L)
            })
        }.toString()

        createLegacyV5Database(dbFile) { raw ->
            raw.execSQL("INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-outer', 'ws-1', 'Outer Recovery', 'p1', 1, 1000, 3100)")
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('u-out', 'conv-outer', 'user', 'Outer version 1 text intact', NULL, NULL, NULL, 1000, ?, 'qv-out-1', NULL, 0, NULL, 'COMPLETED')
                """.trimIndent(),
                arrayOf(truncatedOuterQvJson)
            )
            raw.execSQL(
                """
                INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                    attachmentsJson, createdAt, questionVersionsJson, activeQuestionVersionId, answerHistoryJson,
                    activeAnswerIndex, parentUserMessageId, generationStatus)
                VALUES ('a-out', 'conv-outer', 'assistant', 'Reply 1', NULL, NULL, NULL, 1100, NULL, NULL, ?, 1, 'u-out', 'COMPLETED')
                """.trimIndent(),
                arrayOf(ansHistoryJson)
            )
        }

        val db = AppDatabase.buildDatabase(
            context,
            dbName,
            Migration5To6(storageManager, contentAccess, context, tempRootDir, Migration5To6Journal.defaultFile(storageRootDir)),
            allowMainThreadQueries = true
        )
        try {
            // Both qv-out-0 and genuinely parsed qv-out-1 recovered in exact order; qv-out-lost is NOT fabricated
            val qvs = db.questionVersionDao().getVersionsWithAttachmentsForMessage("u-out")
            assertEquals(2, qvs.size)
            assertEquals(listOf("qv-out-0", "qv-out-1"), qvs.map { it.questionVersion.versionId })
            assertEquals(listOf(0, 1), qvs.map { it.questionVersion.versionIndex })
            assertEquals(listOf(1000L, 2000L), qvs.map { it.questionVersion.createdAt })
            assertEquals("Outer version 0 intact", qvs[0].questionVersion.content)
            assertEquals("Outer version 1 text intact", qvs[1].questionVersion.content)

            // qv-out-0 attachment preserved & readable
            assertEquals(1, qvs[0].orderedAttachments.size)
            assertEquals("outer_v0.txt", qvs[0].orderedAttachments[0].originalFileName)
            assertEquals(AttachmentAvailabilityStatus.AVAILABLE, qvs[0].orderedAttachments[0].availabilityStatus)

            // Exact diagnostic issues recorded for BOTH outer truncation and qv-out-1's truncated nested field
            val issues = db.migrationIssueDao().getIssuesForConversation("conv-outer")
            assertTrue(
                "Expected outer questionVersionsJson malformed diagnostic",
                issues.any { it.issueCode == Migration5To6.ISSUE_MALFORMED_QUESTION_VERSIONS_JSON && it.messageId == "u-out" }
            )
            assertTrue(
                "Expected nested attachmentsJson diagnostic for qv-out-1",
                issues.any { it.issueCode == Migration5To6.ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON && it.questionVersionId == "qv-out-1" }
            )

            // Answer associations: av-out-0 -> qv-out-0, av-out-1 -> qv-out-1, av-out-2 -> null (never mislinked!)
            val answers = db.answerVersionDao().getAnswersForMessage("a-out")
            assertEquals(3, answers.size)
            assertEquals("qv-out-0", answers[0].questionVersionId)
            assertEquals("qv-out-1", answers[1].questionVersionId)
            assertNull("Answer referencing unrecoverable qv-out-lost must NOT be falsely linked to another version", answers[2].questionVersionId)
            assertEquals("Lost version 2 text", answers[2].questionContentSnapshot)
        } finally {
            db.close()
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private fun createLegacyV5Database(dbFile: File, populate: (SQLiteDatabase) -> Unit) {
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            createSharedLegacyTables(db)
            db.execSQL(
                """
                CREATE TABLE messages (
                    id TEXT PRIMARY KEY NOT NULL,
                    conversationId TEXT NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    reasoningContent TEXT DEFAULT NULL,
                    thoughtDurationSeconds INTEGER DEFAULT NULL,
                    attachmentsJson TEXT DEFAULT NULL,
                    createdAt INTEGER NOT NULL,
                    questionVersionsJson TEXT DEFAULT NULL,
                    activeQuestionVersionId TEXT DEFAULT NULL,
                    answerHistoryJson TEXT DEFAULT NULL,
                    activeAnswerIndex INTEGER NOT NULL DEFAULT 0,
                    parentUserMessageId TEXT DEFAULT NULL,
                    generationStatus TEXT NOT NULL DEFAULT 'COMPLETED'
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX index_messages_conversationId ON messages (conversationId)")
            populate(db)
            db.version = 5
        }
    }

    private fun createLegacyV4Database(dbFile: File, populate: (SQLiteDatabase) -> Unit) {
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            createSharedLegacyTables(db)
            db.execSQL(
                """
                CREATE TABLE messages (
                    id TEXT PRIMARY KEY NOT NULL,
                    conversationId TEXT NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    reasoningContent TEXT DEFAULT NULL,
                    thoughtDurationSeconds INTEGER DEFAULT NULL,
                    attachmentsJson TEXT DEFAULT NULL,
                    createdAt INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX index_messages_conversationId ON messages (conversationId)")
            populate(db)
            db.version = 4
        }
    }

    private fun createSharedLegacyTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE endpoint_profiles (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                providerType TEXT NOT NULL,
                baseUrl TEXT NOT NULL,
                encryptedApiKey TEXT,
                selectedModel TEXT NOT NULL,
                chatCapability INTEGER NOT NULL,
                visionCapability INTEGER NOT NULL,
                toolsCapability INTEGER NOT NULL,
                streamingCapability INTEGER NOT NULL,
                thinkingCapability INTEGER NOT NULL,
                contextLength INTEGER,
                thinkingBudget INTEGER,
                createdAt TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE category_active_profiles (
                category TEXT PRIMARY KEY NOT NULL,
                endpointProfileId TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE workspaces (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                defaultEndpointProfileId TEXT,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE conversations (
                id TEXT PRIMARY KEY NOT NULL,
                workspaceId TEXT NOT NULL,
                title TEXT NOT NULL,
                endpointProfileId TEXT NOT NULL,
                isThinkingEnabled INTEGER NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_conversations_workspaceId ON conversations (workspaceId)")
        db.execSQL(
            """
            CREATE TABLE app_settings (
                id INTEGER PRIMARY KEY NOT NULL,
                pasteToFileThreshold INTEGER NOT NULL,
                defaultThinkingEnabled INTEGER NOT NULL,
                defaultThinkingBudget INTEGER NOT NULL,
                language TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun queryColumnNames(db: AppDatabase, tableName: String): Set<String> {
        val cols = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("PRAGMA table_info($tableName)").use { c ->
            while (c.moveToNext()) {
                cols.add(c.getString(1))
            }
        }
        return cols
    }

    private suspend fun assertThrowsSqlConstraint(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected SQLiteConstraintException to be thrown")
        } catch (_: SQLiteConstraintException) {
            // Expected
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
