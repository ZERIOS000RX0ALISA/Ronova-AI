package com.example

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.EndpointProfile
import com.example.data.model.MessageBlock
import com.example.data.model.ProfileCategory
import com.example.data.model.ReasoningMode
import com.example.data.model.Workspace
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.data.security.PrivateVaultManager
import com.example.domain.agent.AgentSessionUiState
import com.example.domain.agent.AgentStepLogEntry
import com.example.domain.agent.AgentStepStatus
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.overlay.ArcOrbId
import com.example.domain.overlay.RadialArcLayoutCalculator
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaUserSelection
import com.example.domain.ronova.VisionStatusResponse
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.ui.agent.AgentScreen
import com.example.ui.renderer.LatexBlockView
import com.example.ui.renderer.isRtlText
import com.example.ui.renderer.parseInlineMarkdown
import com.example.ui.screens.chat.ChatInputBar
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.RonovaEmptyChatBackdrop
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.theme.AppearancePreferencesStore
import com.example.ui.theme.RonovaTheme
import com.example.ui.theme.RonovaThemeMode
import com.example.ui.theme.paletteForMode
import com.example.ui.vault.MoveToWorkspaceDialog
import com.example.ui.vault.PrivateVaultSetupDialog
import com.example.ui.vault.PrivateVaultUnlockDialog
import com.example.ui.workspaces.WorkspaceDetailScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.hypot

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaPolishThemeAndVaultTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        AppearancePreferencesStore.resetInstanceForTesting()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        AppearancePreferencesStore.resetInstanceForTesting()
    }

    // =========================================================================
    // Deliverable 1: UI & UX Polish
    // =========================================================================

    @Test
    fun radialArcLayoutCalculator_usesWideNonOverlappingSpacingAndBackdropScrim() {
        assertEquals(0x8C000000.toInt(), RadialArcLayoutCalculator.ARC_BACKDROP_ARGB)
        assertTrue(RadialArcLayoutCalculator.DEFAULT_MAIN_ARC_RADIUS_DP >= 138f)
        assertTrue(RadialArcLayoutCalculator.DEFAULT_SUB_ARC_RADIUS_DP >= 114f)

        val mainPositions = RadialArcLayoutCalculator.computeMainArcPositions(
            isDockedLeft = true,
            anchorCenterX = 60,
            anchorCenterY = 600,
            radiusPx = 414f,
            count = 5
        )
        assertEquals(5, mainPositions.size)
        for (i in 0 until mainPositions.size - 1) {
            val a = mainPositions[i]
            val b = mainPositions[i + 1]
            val dist = hypot((b.centerX - a.centerX).toDouble(), (b.centerY - a.centerY).toDouble())
            assertTrue("Adjacent main orbs must have clear spacing (was $dist px)", dist >= 120.0)
        }

        val subPositions = RadialArcLayoutCalculator.computeSubArcPositions(
            isDockedLeft = true,
            parentCenterX = mainPositions[1].centerX,
            parentCenterY = mainPositions[1].centerY,
            radiusPx = 342f,
            count = 3
        )
        assertEquals(3, subPositions.size)
        for (i in 0 until subPositions.size - 1) {
            val a = subPositions[i]
            val b = subPositions[i + 1]
            val dist = hypot((b.centerX - a.centerX).toDouble(), (b.centerY - a.centerY).toDouble())
            assertTrue("Adjacent sub-orbs must not overlap (was $dist px)", dist >= 120.0)
        }

        assertEquals(ArcOrbId.entries.toSet(), RadialArcLayoutCalculator.visibleMainOrbIds(null))
        assertEquals(setOf(ArcOrbId.SCREEN_INFO), RadialArcLayoutCalculator.visibleMainOrbIds(ArcOrbId.SCREEN_INFO))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun chatInputBar_rendersNonClippingModePillSemanticsAndShortEffortLabel() {
        composeTestRule.setContent {
            RonovaTheme(themeMode = RonovaThemeMode.CRIMSON) {
                ChatInputBar(
                    inputText = "",
                    attachments = emptyList(),
                    pasteNotice = null,
                    onInputChanged = {},
                    onSend = {},
                    onCancel = {},
                    onAttachClick = {},
                    onRemoveAttachment = {},
                    onDismissPasteNotice = {},
                    isGenerating = false,
                    activeCategory = ProfileCategory.SYSTEM,
                    selectedReasoningMode = ReasoningMode.HIGH,
                    effectiveReasoningMode = ReasoningMode.HIGH,
                    enabledToolsCount = 0,
                    visionStatus = VisionStatusResponse(available = false, enabled = false),
                    isTogglingVision = false,
                    onToggleVision = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("composer_model_switcher_pill").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Think • High").assertIsDisplayed()
        composeTestRule.onNodeWithText("High", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun agentScreen_hidesRawJsonPayloadUntilCodeToggleClicked() {
        val rawJson = """{"status":"ok","package":"com.android.settings"}"""
        val uiState = AgentSessionUiState(
            goal = "Open Wi-Fi settings",
            isRunning = false,
            currentStep = 1,
            maxSteps = 8,
            logs = listOf(
                AgentStepLogEntry(
                    stepId = 1,
                    thought = "Launching device Settings app cleanly.",
                    actionLabel = "Open App",
                    status = AgentStepStatus.SUCCEEDED,
                    detail = rawJson
                )
            )
        )

        composeTestRule.setContent {
            RonovaTheme(themeMode = RonovaThemeMode.CRIMSON) {
                AgentScreen(
                    uiState = uiState,
                    serverState = RonovaServerState(),
                    onGoalChange = {},
                    onSafetyModeChange = {},
                    onStartTask = {},
                    onStopTask = {},
                    onApprovePending = {},
                    onDenyPending = {},
                    onDismissError = {},
                    onOpenPermissions = {},
                    onOpenChat = {},
                    accessibilityGrantedOverride = true,
                    overlayGrantedOverride = true,
                    batteryExemptOverride = true
                )
            }
        }

        composeTestRule.onNodeWithTag("agent_step_log_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("agent_step_json_toggle_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("agent_step_json_payload_1").assertCountEquals(0)

        composeTestRule.onNodeWithTag("agent_step_json_toggle_1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("agent_step_json_payload_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText(rawJson, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun latexBlockView_andRtlHelper_preserveLtrFormulaInsideArabicContext() {
        assertTrue(isRtlText("المعادلة التربيعية:"))
        assertFalse(isRtlText("E = mc^2"))
        val arabicInline = parseInlineMarkdown("حل المعادلة \$x^2 + 1 = 0\$").text
        val englishInline = parseInlineMarkdown("Solve \$x^2 + 1 = 0\$").text
        assertTrue(arabicInline.contains('\u2066') && arabicInline.contains('\u2069'))
        assertFalse(englishInline.contains('\u2066') || englishInline.contains('\u2069'))

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                RonovaTheme(themeMode = RonovaThemeMode.CRIMSON) {
                    LatexBlockView(
                        block = MessageBlock.LatexBlock(
                            content = "\\frac{a}{b} = c",
                            displayMode = true
                        )
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("latex_block_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("latex_horizontal_scroll").assertIsDisplayed()
    }

    // =========================================================================
    // Deliverable 2: Theme Engine & Welcome Stealth Mode
    // =========================================================================

    @Test
    fun appearancePreferencesStore_persistsAllFiveThemesAndMonochromeDisablesGlow() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("ronova_appearance_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        AppearancePreferencesStore.resetInstanceForTesting()

        val store = AppearancePreferencesStore.getInstance(context)
        assertEquals(RonovaThemeMode.CRIMSON, store.themeMode.value)
        assertTrue(store.showWelcomeArtwork.value)

        RonovaThemeMode.entries.forEach { mode ->
            store.setThemeMode(mode)
            assertEquals(mode, store.themeMode.value)

            AppearancePreferencesStore.resetInstanceForTesting()
            val reloaded = AppearancePreferencesStore.getInstance(context)
            assertEquals(mode, reloaded.themeMode.value)
        }

        val monoPalette = paletteForMode(RonovaThemeMode.PURE_MONOCHROME)
        assertFalse(monoPalette.glowEnabled)
        assertEquals(0f, monoPalette.glowAlpha, 0.0001f)
        assertTrue(paletteForMode(RonovaThemeMode.CRIMSON).glowEnabled)

        store.setShowWelcomeArtwork(false)
        assertFalse(store.showWelcomeArtwork.value)
        AppearancePreferencesStore.resetInstanceForTesting()
        assertFalse(AppearancePreferencesStore.getInstance(context).showWelcomeArtwork.value)

        prefs.edit().clear().commit()
    }

    @Test
    fun ronovaEmptyChatBackdrop_togglesEyeArtworkVisibility() {
        var showArtwork by mutableStateOf(true)

        composeTestRule.setContent {
            RonovaTheme(themeMode = RonovaThemeMode.ABYSSAL_VIOLET) {
                RonovaEmptyChatBackdrop(showWelcomeArtwork = showArtwork)
            }
        }

        composeTestRule.onNodeWithTag("empty_chat_eye_artwork").assertIsDisplayed()

        showArtwork = false
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("empty_chat_eye_artwork").assertCountEquals(0)
    }

    // =========================================================================
    // Deliverable 3: Private Vault Security, Migration & Strict Isolation
    // =========================================================================

    @Test
    fun privateVaultManager_hashesWithPbkdf2AndEnforcesBackgroundAndInactivityAutoLock() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = context.getSharedPreferences("ronova_private_vault_prefs", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()

        var nowMs = 1_000_000L
        val manager = PrivateVaultManager(context, clock = { nowMs })
        manager.clearAllForTesting()

        // Short passcodes must be rejected
        assertFalse(manager.setupPasscode("123", enableBiometric = false))
        assertFalse(manager.state.value.isConfigured)

        // Setup valid passcode & ensure no plaintext credential hits SharedPreferences
        assertTrue(manager.setupPasscode("849201", enableBiometric = false))
        assertTrue(manager.state.value.isConfigured)
        assertTrue(manager.state.value.isUnlocked)
        val storedSerialized = rawPrefs.all.values.joinToString("|") { it?.toString().orEmpty() }
        assertFalse(storedSerialized.contains("849201"))

        // Wrong vs correct passcode verification
        manager.lockVault()
        assertFalse(manager.state.value.isUnlocked)
        assertFalse(manager.verifyPasscode("000000"))
        assertEquals(1, manager.state.value.failedAttempts)
        assertTrue(manager.verifyPasscode("849201"))
        assertTrue(manager.state.value.isUnlocked)
        assertEquals(0, manager.state.value.failedAttempts)

        // Backgrounding skips lock only while biometric prompt is active
        manager.setBiometricPromptActive(true)
        manager.onAppBackgrounded()
        assertTrue(manager.state.value.isUnlocked)

        manager.setBiometricPromptActive(false)
        manager.onAppBackgrounded()
        assertFalse(manager.state.value.isUnlocked)

        // Inactivity auto-lock at 5 minutes
        assertTrue(manager.verifyPasscode("849201"))
        nowMs += 4 * 60 * 1000L
        assertFalse(manager.checkInactivityTimeout(nowMs))
        assertTrue(manager.state.value.isUnlocked)

        manager.recordUserActivity(nowMs)
        nowMs += 4 * 60 * 1000L
        assertFalse(manager.checkInactivityTimeout(nowMs))
        assertTrue(manager.state.value.isUnlocked)

        nowMs += 5 * 60 * 1000L + 1L
        assertTrue(manager.checkInactivityTimeout(nowMs))
        assertFalse(manager.state.value.isUnlocked)

        manager.clearAllForTesting()
    }

    @Test
    fun roomMigration7To8_addsIsPrivateColumnPreservingExistingWorkspaces() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_7_8_test_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)

        // Create a v7 workspaces table using FrameworkSQLiteOpenHelperFactory
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `workspaces` (
                                `id` TEXT NOT NULL,
                                `name` TEXT NOT NULL,
                                `defaultEndpointProfileId` TEXT,
                                `createdAt` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO `workspaces` (`id`, `name`, `defaultEndpointProfileId`, `createdAt`) VALUES ('ws-legacy', 'Legacy Public', NULL, 12345)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val writable = helper.writableDatabase
        AppDatabase.MIGRATION_7_8.migrate(writable)

        val cursor = writable.query("SELECT id, name, isPrivate FROM workspaces WHERE id = 'ws-legacy'")
        assertTrue(cursor.moveToFirst())
        assertEquals("ws-legacy", cursor.getString(0))
        assertEquals("Legacy Public", cursor.getString(1))
        assertEquals(0, cursor.getInt(2))
        cursor.close()
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun homeViewModel_enforcesVaultPartitioningAndBlocksAllCloudSyncForPrivateWorkspaces() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("vault_home_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val serverStore = RonovaServerStore(prefs)
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().removeSuffix("/")

            val workspaceRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository.create(db)
            val endpointRepo = EndpointRepository(db.endpointProfileDao())

            val publicWs = workspaceRepo.ensureDefaultWorkspace()
            val vaultWs = workspaceRepo.ensureDefaultVaultWorkspace()
            val publicChat = convRepo.createConversation(publicWs.id, "Public Chat", "p1")
            val privateChat = convRepo.createConversation(vaultWs.id, "Vault Secret Chat", "p1")

            val vm = HomeViewModel(
                workspaceRepository = workspaceRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = serverStore
            )
            val initDeadline = System.currentTimeMillis() + 3000L
            while (vm.uiState.value.currentWorkspace == null && System.currentTimeMillis() < initDeadline) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()

            // Locked: only public workspaces visible
            assertFalse(vm.uiState.value.isVaultUnlocked)
            assertTrue(vm.uiState.value.workspaces.none { it.isPrivate })
            assertEquals(publicWs.id, vm.uiState.value.currentWorkspace?.id)

            // Unlock: only private workspaces visible
            vm.setVaultUnlocked(true)
            val unlockDeadline = System.currentTimeMillis() + 3000L
            while (!vm.uiState.value.isVaultUnlocked && System.currentTimeMillis() < unlockDeadline) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isVaultUnlocked)
            assertTrue(vm.uiState.value.workspaces.isNotEmpty())
            assertTrue(vm.uiState.value.workspaces.all { it.isPrivate })
            assertEquals(vaultWs.id, vm.uiState.value.currentWorkspace?.id)

            // Now connect Ronova Server; private upload, indexing, and deleteConversation must NOT issue requests
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"workspaces":[]}""")
            )
            serverStore.saveConnection(
                serverBaseUrl = baseUrl,
                isConnected = true,
                catalog = RonovaServerCatalog()
            )
            val syncDeadline = System.currentTimeMillis() + 2000L
            while (server.requestCount == 0 && System.currentTimeMillis() < syncDeadline) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            val baselineCount = server.requestCount

            vm.uploadWorkspaceSource(vaultWs.id, "secret.txt", "text/plain", "secret".toByteArray())
            vm.triggerWorkspaceIndexing(vaultWs.id)
            vm.deleteConversation(privateChat.id)
            advanceUntilIdle()
            Thread.sleep(40)
            advanceUntilIdle()
            assertEquals(baselineCount, server.requestCount)
            assertEquals(null, db.conversationDao().getConversationById(privateChat.id))

            // syncWorkspacesFromServer must skip pushing private workspaces and filter private IDs
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "workspaces": [
                            {"id":"remote-pub-1","name":"Remote Work","icon":"folder","color":"charcoal","system_prompt":"","strict_memory_isolation":true},
                            {"id":"${AppDatabase.DEFAULT_VAULT_WORKSPACE_ID}","name":"Should Be Ignored","icon":"shield","color":"crimson","system_prompt":"","strict_memory_isolation":true}
                          ]
                        }
                        """.trimIndent()
                    )
            )
            vm.syncWorkspacesFromServer()
            advanceUntilIdle()
            // Remote GET + push for publicWs only (no private workspace created on server)
            val allPrivate = workspaceRepo.privateWorkspaces.first()
            assertTrue(allPrivate.none { it.name == "Should Be Ignored" })
            assertEquals(1, allPrivate.size)

            // Move public chat into newly created private workspace
            vm.createPrivateWorkspaceAndMove("Tax Vault", publicChat.id)
            val moveDeadline = System.currentTimeMillis() + 3000L
            while (db.conversationDao().getConversationById(publicChat.id)?.workspaceId == publicWs.id &&
                System.currentTimeMillis() < moveDeadline
            ) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            val moved = db.conversationDao().getConversationById(publicChat.id)
            assertNotNull(moved)
            assertTrue(workspaceRepo.isWorkspacePrivate(moved!!.workspaceId))
            assertTrue(serverStore.state.value.memorySettingsForChat(publicChat.id).excludeFromMemory)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun chatViewModel_inPrivateVault_forcesMiyoOffExcludesMemoryAndOmitsWorkspaceHeaders() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("vault_chat_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val serverStore = RonovaServerStore(prefs)
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().removeSuffix("/")
            serverStore.saveConnection(
                serverBaseUrl = baseUrl,
                isConnected = true,
                catalog = RonovaServerCatalog(
                    llmModels = listOf(CatalogEntry("model-flash", "/flash.gguf"))
                )
            )
            serverStore.saveSelection(RonovaUserSelection(flash = "model-flash"))
            serverStore.setMiyoEnabled(true)

            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            val workspaceRepo = WorkspaceRepository(db.workspaceDao())
            val attachmentRepo = AttachmentRepository.forApp(context, db)
            val convRepo = ConversationRepository.create(db, attachmentRepository = attachmentRepo)
            val vaultWs = workspaceRepo.ensureDefaultVaultWorkspace()
            serverStore.saveWorkspaceMetadata(
                WorkspaceMetadata(
                    localWorkspaceId = vaultWs.id,
                    serverWorkspaceId = "leaked-server-id",
                    name = "Vault",
                    strictMemoryIsolation = false
                )
            )
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                category = ProfileCategory.FLASH,
                baseUrl = "$baseUrl/v1",
                selectedModel = "model-flash"
            )
            endpointRepo.saveProfile(profile)
            val conv = convRepo.createConversation(vaultWs.id, "Secret Conv", profile.id)
            serverStore.saveChatMemorySettings(
                conversationId = conv.id,
                excludeFromMemory = false,
                pinnedNote = "Sensitive Note"
            )

            // Queue SSE completion response for /v1/chat/completions
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        "data: {\"id\":\"1\",\"choices\":[{\"delta\":{\"content\":\"Vault reply\"},\"finish_reason\":\"stop\"}]}\n\n" +
                            "data: [DONE]\n\n"
                    )
            )

            val vm = ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                attachmentRepository = attachmentRepo,
                ronovaServerStore = serverStore,
                generationManager = RonovaGenerationManager(dispatcher = testDispatcher),
                workspaceRepository = workspaceRepo
            )
            val deadline = System.currentTimeMillis() + 3000L
            while (vm.uiState.value.currentProfile == null && System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            assertTrue(vm.uiState.value.isCurrentWorkspacePrivate)

            vm.updateInputText("Private vault prompt")
            vm.sendMessage()
            val recordedRequests = mutableListOf<okhttp3.mockwebserver.RecordedRequest>()
            val reqDeadline = System.currentTimeMillis() + 5000L
            while (System.currentTimeMillis() < reqDeadline) {
                advanceUntilIdle()
                val next = server.takeRequest(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (next != null) {
                    recordedRequests.add(next)
                    if (next.path?.endsWith("/chat/completions") == true) {
                        // Give any stray post-stream requests a brief window to confirm none are sent
                        Thread.sleep(50)
                        advanceUntilIdle()
                        while (true) {
                            val trailing = server.takeRequest(10, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                            recordedRequests.add(trailing)
                        }
                        break
                    }
                }
            }

            // Never post chat metadata, workspaces, or Collam uploads from a Private Vault chat
            assertTrue(
                "No chat meta / workspace / collam endpoints may be called for Private Vault",
                recordedRequests.none { req ->
                    val p = req.path.orEmpty()
                    p.contains("/chat/meta") || p.contains("/workspaces") || p.contains("/collam")
                }
            )
            val completionReq = recordedRequests.firstOrNull { it.path?.endsWith("/chat/completions") == true }
            assertNotNull("Expected /chat/completions request", completionReq)
            assertEquals(null, completionReq!!.getHeader(RonovaServerClient.HEADER_CHAT_ID))
            assertEquals(null, completionReq.getHeader(RonovaServerClient.HEADER_WORKSPACE_ID))

            val body = JSONObject(completionReq.body.readUtf8())
            assertFalse(body.getBoolean("ronova_miyo_enabled"))
            assertTrue(body.getBoolean("ronova_exclude_memory"))
            assertTrue(body.getBoolean("ronova_strict_memory_isolation"))
            assertFalse(body.has("ronova_workspace_id"))
            assertFalse(body.has("ronova_chat_id"))
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun privateVaultDialogs_andWorkspaceDetailScreen_enforceValidationAndDisableSilverPlace() {
        var setupResult: Pair<String, Boolean>? = null
        var verifiedPin: String? = null
        var movedTargetWs: Workspace? = null

        val privateWs = Workspace(
            id = AppDatabase.DEFAULT_VAULT_WORKSPACE_ID,
            name = "Vault",
            isPrivate = true
        )
        val extraVaultWs = Workspace(
            id = "vault-2",
            name = "Finance Vault",
            isPrivate = true
        )

        var mode by mutableStateOf(0)
        composeTestRule.setContent {
            RonovaTheme(themeMode = RonovaThemeMode.OBSIDIAN_GOLD) {
                when (mode) {
                    0 -> PrivateVaultSetupDialog(
                        biometricAvailable = true,
                        onConfirmSetup = { pin, bio ->
                            setupResult = pin to bio
                            true
                        },
                        onDismiss = {}
                    )
                    1 -> PrivateVaultUnlockDialog(
                        biometricAvailable = true,
                        biometricEnabled = true,
                        failedAttempts = 0,
                        onVerifyPasscode = { pin ->
                            verifiedPin = pin
                            pin == "2468"
                        },
                        onRequestBiometric = {},
                        onDismiss = {}
                    )
                    2 -> MoveToWorkspaceDialog(
                        conversationTitle = "Tax Notes",
                        movingToPrivateVault = true,
                        targetWorkspaces = listOf(privateWs, extraVaultWs),
                        currentWorkspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
                        onSelectWorkspace = { movedTargetWs = it },
                        onCreatePrivateWorkspaceAndMove = {},
                        onDismiss = {}
                    )
                    3 -> WorkspaceDetailScreen(
                        workspace = privateWs,
                        metadata = WorkspaceMetadata(
                            localWorkspaceId = privateWs.id,
                            name = privateWs.name,
                            strictMemoryIsolation = true
                        ),
                        conversations = emptyList(),
                        conversationPreviews = emptyMap(),
                        pinnedConversationIds = emptySet(),
                        sources = emptyList(),
                        isPrivateVaultMode = true,
                        onBack = {},
                        onSelectConversation = {},
                        onNewChatInWorkspace = {},
                        onTogglePinConversation = {},
                        onRenameConversation = {},
                        onDeleteConversation = {},
                        onSaveSystemPrompt = {},
                        onToggleStrictIsolation = {},
                        onEditWorkspace = {},
                        onDeleteWorkspace = {},
                        onUploadSource = { _, _, _ -> },
                        onDeleteSource = {}
                    )
                }
            }
        }

        // 1. Setup dialog validates mismatch and accepts matching 4+ char passcode
        composeTestRule.onNodeWithTag("vault_setup_pin_input").performTextInput("2468")
        composeTestRule.onNodeWithTag("vault_setup_confirm_input").performTextInput("9999")
        composeTestRule.onNodeWithTag("vault_setup_submit_button").performClick()
        composeTestRule.onNodeWithTag("vault_setup_error").assertIsDisplayed()

        composeTestRule.onNodeWithTag("vault_setup_confirm_input").performTextReplacement("2468")
        composeTestRule.onNodeWithTag("vault_setup_submit_button").performClick()
        assertEquals("2468", setupResult?.first)
        assertTrue(setupResult?.second == true)
        mode = 1
        composeTestRule.waitForIdle()

        // 2. Unlock dialog shows error on wrong PIN and verifies correct PIN
        composeTestRule.onNodeWithTag("vault_unlock_pin_input").performTextInput("1111")
        composeTestRule.onNodeWithTag("vault_unlock_submit_button").performClick()
        composeTestRule.onNodeWithTag("vault_unlock_error").assertIsDisplayed()
        assertEquals("1111", verifiedPin)

        // 3. Move dialog triggers target workspace selection
        mode = 2
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("move_workspace_item_vault-2").performClick()
        assertEquals("vault-2", movedTargetWs?.id)

        // 4. Private WorkspaceDetailScreen disables SilverPlace Sources tab
        mode = 3
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_tab_sources").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_vault_sources_disabled_notice").assertIsDisplayed()
    }
}
