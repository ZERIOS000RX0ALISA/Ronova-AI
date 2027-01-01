package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.storage.AttachmentContentAccess
import com.example.data.storage.AttachmentStorageManager
import com.example.data.storage.DefaultAttachmentContentAccess
import com.example.data.storage.LocalAttachmentStorageManager

@Database(
    entities = [
        EndpointProfileEntity::class,
        ActiveCategoryProfileEntity::class,
        WorkspaceEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        AppSettingsEntity::class,
        AttachmentEntity::class,
        QuestionVersionEntity::class,
        QuestionVersionAttachmentEntity::class,
        DraftAttachmentEntity::class,
        AnswerVersionEntity::class,
        StorageMigrationIssueEntity::class
    ],
    version = 8,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun endpointProfileDao(): EndpointProfileDao
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun settingsDao(): SettingsDao
    abstract fun attachmentDao(): AttachmentDao
    abstract fun questionVersionDao(): QuestionVersionDao
    abstract fun draftAttachmentDao(): DraftAttachmentDao
    abstract fun answerVersionDao(): AnswerVersionDao
    abstract fun migrationIssueDao(): StorageMigrationIssueDao

    companion object {
        const val DATABASE_NAME = "ronova_ai.db"
        const val DEFAULT_WORKSPACE_ID = "default-workspace-001"
        const val DEFAULT_VAULT_WORKSPACE_ID = "private-vault-workspace-001"

        internal val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN reasoningContent TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE messages ADD COLUMN thoughtDurationSeconds INTEGER DEFAULT NULL")
            }
        }

        internal val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE endpoint_profiles ADD COLUMN thinkingBudget INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE conversations ADD COLUMN isThinkingEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE messages ADD COLUMN attachmentsJson TEXT DEFAULT NULL")
                db.execSQL("CREATE TABLE IF NOT EXISTS app_settings (id INTEGER PRIMARY KEY NOT NULL, pasteToFileThreshold INTEGER NOT NULL, defaultThinkingEnabled INTEGER NOT NULL, defaultThinkingBudget INTEGER NOT NULL)")
            }
        }

        internal val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_settings ADD COLUMN language TEXT NOT NULL DEFAULT 'system'")
            }
        }

        internal val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN questionVersionsJson TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE messages ADD COLUMN activeQuestionVersionId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE messages ADD COLUMN answerHistoryJson TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE messages ADD COLUMN activeAnswerIndex INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN parentUserMessageId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE messages ADD COLUMN generationStatus TEXT NOT NULL DEFAULT 'COMPLETED'")
            }
        }

        internal val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `answer_versions_new` (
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
                        FOREIGN KEY(`questionVersionId`) REFERENCES `question_versions`(`versionId`) ON UPDATE NO ACTION ON DELETE NO ACTION
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `answer_versions_new` (
                        `answerId`, `assistantMessageId`, `questionVersionId`, `answerIndex`,
                        `questionContentSnapshot`, `content`, `reasoningContent`,
                        `thoughtDurationSeconds`, `providerType`, `modelName`,
                        `generationStatus`, `createdAt`
                    )
                    SELECT
                        `answerId`, `assistantMessageId`, `questionVersionId`, `answerIndex`,
                        `questionContentSnapshot`, `content`, `reasoningContent`,
                        `thoughtDurationSeconds`, `providerType`, `modelName`,
                        `generationStatus`, `createdAt`
                    FROM `answer_versions`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `answer_versions`")
                db.execSQL("ALTER TABLE `answer_versions_new` RENAME TO `answer_versions`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_answer_versions_assistantMessageId_answerIndex` ON `answer_versions` (`assistantMessageId`, `answerIndex`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_versions_assistantMessageId_createdAt` ON `answer_versions` (`assistantMessageId`, `createdAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_versions_questionVersionId` ON `answer_versions` (`questionVersionId`)")
            }
        }

        internal val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                var hasIsPrivate = false
                db.query("PRAGMA table_info(`workspaces`)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) {
                        if (nameIdx >= 0 && cursor.getString(nameIdx) == "isPrivate") {
                            hasIsPrivate = true
                            break
                        }
                    }
                }
                if (!hasIsPrivate) {
                    db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `isPrivate` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        /**
         * Creates the controlled Room v5 -> v6 migration wired to the Phase 1 physical storage
         * subsystem for the given [context].
         */
        fun createMigration5To6(context: Context): Migration5To6 {
            val appContext = context.applicationContext
            val storageManager = LocalAttachmentStorageManager.forApp(appContext)
            val contentAccess = DefaultAttachmentContentAccess(storageManager)
            return Migration5To6(
                storageManager = storageManager,
                contentAccess = contentAccess,
                context = appContext
            )
        }

        /**
         * Creates a Room v5 -> v6 migration backed by caller-supplied Phase 1 storage dependencies
         * (used for dependency injection and isolated migration test harnesses).
         */
        fun createMigration5To6(
            storageManager: AttachmentStorageManager,
            contentAccess: AttachmentContentAccess,
            context: Context? = null
        ): Migration5To6 {
            return Migration5To6(
                storageManager = storageManager,
                contentAccess = contentAccess,
                context = context
            )
        }

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val appContext = context.applicationContext
                val instance = buildDatabase(
                    context = appContext,
                    dbName = DATABASE_NAME,
                    migration5To6 = createMigration5To6(appContext)
                )
                INSTANCE = instance
                instance
            }
        }

        /**
         * Builds a configured [AppDatabase] instance with explicit migrations only and NO
         * destructive fallback.
         */
        internal fun buildDatabase(
            context: Context,
            dbName: String,
            migration5To6: Migration5To6,
            allowMainThreadQueries: Boolean = false
        ): AppDatabase {
            val builder = Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                dbName
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    migration5To6,
                    MIGRATION_6_7,
                    MIGRATION_7_8
                )
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        super.onCreate(db)
                        val now = System.currentTimeMillis()
                        db.execSQL(
                            "INSERT OR IGNORE INTO `workspaces` (`id`, `name`, `defaultEndpointProfileId`, `createdAt`, `isPrivate`) VALUES (?, ?, NULL, ?, 0)",
                            arrayOf<Any>(DEFAULT_WORKSPACE_ID, "Default Workspace", now)
                        )
                        db.execSQL(
                            "INSERT OR IGNORE INTO `app_settings` (`id`, `pasteToFileThreshold`, `defaultThinkingEnabled`, `defaultThinkingBudget`, `language`) VALUES (1, 15, 1, 2048, 'system')"
                        )
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        // Delete migration journal file ONLY AFTER SQLite has committed v6
                        // (never delete any referenced physical blobs).
                        if (db.version >= 6) {
                            migration5To6.journalFile?.let { file ->
                                Migration5To6Journal(file).deleteJournalFileOnly()
                            }
                        }
                    }
                })
            if (allowMainThreadQueries) {
                builder.allowMainThreadQueries()
            }
            return builder.build()
        }
    }
}
