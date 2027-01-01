package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.EndpointRepository
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.agent.AgentApiClient
import com.example.domain.ronova.RonovaServerAuthCoordinator
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.ServerUrlSlot
import com.example.domain.rotevia.RoTeViaApiClient
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.ui.screens.addmodel.AddModelViewModel
import com.example.ui.screens.addmodel.ConnectionType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemoteServerAuthAndPresetsTest {

    private lateinit var context: Context
    private lateinit var localMockServer: MockWebServer
    private lateinit var remoteMockServer: MockWebServer
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        localMockServer = MockWebServer().apply { start() }
        remoteMockServer = MockWebServer().apply { start() }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        RonovaServerAuthCoordinator.currentStore?.let {
            RonovaServerAuthCoordinator.detachStore(it)
        }
        database.close()
        localMockServer.shutdown()
        remoteMockServer.shutdown()
    }

    private fun newStore(): Pair<RonovaServerStore, android.content.SharedPreferences> {
        val prefs = context.getSharedPreferences("remote_auth_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        return RonovaServerStore(prefs) to prefs
    }

    @Test
    fun localAndRemoteUrls_andCustomPresets_persistAndSwitchAcrossRestarts() {
        val prefsName = "remote_presets_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store1 = RonovaServerStore(prefs)

        val localUrl = "http://100.64.0.10:1234"
        val remoteUrl = "https://ronova-remote.example.com"

        store1.saveServerSlotUrl(ServerUrlSlot.LOCAL, "$localUrl/")
        store1.saveServerSlotUrl(ServerUrlSlot.REMOTE, "$remoteUrl/")
        val preset = store1.saveServerPreset(
            label = "Home Tailscale",
            url = "http://100.99.88.77:1234",
            slot = ServerUrlSlot.LOCAL
        )
        assertNotNull(preset)

        store1.switchActiveServerUrl(remoteUrl, ServerUrlSlot.REMOTE)
        assertEquals(remoteUrl, store1.state.value.serverBaseUrl)
        assertEquals(ServerUrlSlot.REMOTE, store1.state.value.activeServerSlot)

        // Reload in fresh store instance
        val store2 = RonovaServerStore(prefs)
        assertEquals(remoteUrl, store2.state.value.serverBaseUrl)
        assertEquals(localUrl, store2.state.value.localServerUrl)
        assertEquals(remoteUrl, store2.state.value.remoteServerUrl)
        assertEquals(ServerUrlSlot.REMOTE, store2.state.value.activeServerSlot)
        assertEquals(1, store2.state.value.savedServerPresets.size)
        assertEquals("Home Tailscale", store2.state.value.savedServerPresets.first().label)

        // Switch back to Local slot and delete preset
        store2.switchActiveServerUrl(localUrl, ServerUrlSlot.LOCAL)
        assertEquals(localUrl, store2.state.value.serverBaseUrl)
        assertEquals(ServerUrlSlot.LOCAL, store2.state.value.activeServerSlot)

        store2.deleteServerPreset(preset!!.id)
        val store3 = RonovaServerStore(prefs)
        assertTrue(store3.state.value.savedServerPresets.isEmpty())
    }

    @Test
    fun http401_triggersAuthChallengeAcrossClients_exceptSafetyPin401_andClearsOnSave() = runTest {
        val (store, _) = newStore()
        val baseUrl = remoteMockServer.url("/").toString().trimEnd('/')
        store.switchActiveServerUrl(baseUrl, ServerUrlSlot.REMOTE)

        val ronovaClient = RonovaServerClient()
        val roteviaClient = RoTeViaApiClient()
        val agentClient = AgentApiClient()
        val workspaceClient = WorkspaceApiClient()

        // 1. /api/v1/setting.txt returns 401 -> emits Server Password Required challenge once
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        val settingRes = ronovaClient.fetchSettingTxt(baseUrl)
        assertTrue(settingRes.isFailure)
        val challenge1 = store.authChallenge.value
        assertNotNull(challenge1)
        assertEquals(baseUrl, challenge1!!.normalizedServerUrl)
        assertEquals("/api/v1/setting.txt", challenge1.requestPath)
        assertFalse(challenge1.isStalePassword)

        // 2. Dismissing & resetting suppression lets other clients trigger challenge cleanly
        store.dismissAuthChallenge()
        assertNull(store.authChallenge.value)
        store.resetAuthChallengeSuppression(baseUrl)

        // /api/vision/status 401
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        ronovaClient.fetchVisionStatus(baseUrl)
        assertEquals("/api/vision/status", store.authChallenge.value?.requestPath)
        store.dismissAuthChallenge()
        store.resetAuthChallengeSuppression(baseUrl)

        // RoTeVia /api/ronova/settings 401
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        assertTrue(roteviaClient.fetchSettings(baseUrl).isFailure)
        assertEquals("/api/ronova/settings", store.authChallenge.value?.requestPath)
        store.dismissAuthChallenge()
        store.resetAuthChallengeSuppression(baseUrl)

        // Agent /api/agent/step 401
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        val agentRes = agentClient.stepAgent(
            baseUrl = baseUrl,
            sessionId = "sess-1",
            stepId = 1,
            currentPackage = "com.example",
            uiTree = emptyList(),
            screenWidth = 1080,
            screenHeight = 2400
        )
        assertTrue(agentRes.isFailure)
        assertEquals("/api/agent/step", store.authChallenge.value?.requestPath)
        store.dismissAuthChallenge()
        store.resetAuthChallengeSuppression(baseUrl)

        // Workspaces /api/workspaces 401
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        assertTrue(workspaceClient.fetchWorkspaces(baseUrl).isFailure)
        assertEquals("/api/workspaces", store.authChallenge.value?.requestPath)
        store.dismissAuthChallenge()
        store.resetAuthChallengeSuppression(baseUrl)

        // OpenAI /v1/models & /v1/chat/completions via ModelAdapterFactory 401
        val ronovaProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "$baseUrl/v1",
            selectedModel = "qwen-test"
        )
        val adapter = ModelAdapterFactory.create(ronovaProfile, store)
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        assertTrue(adapter.listModels().isFailure)
        assertEquals("/v1/models", store.authChallenge.value?.requestPath)

        // Saving password clears active authChallenge immediately
        store.savePasswordForUrl(baseUrl, "remote-pass-123")
        assertNull(store.authChallenge.value)
        assertTrue(store.state.value.hasSavedPasswordForActiveUrl)

        // 3. Safety PIN wrong-PIN 401/403 (without Bearer / server password marker) must NOT trigger Server Password dialog
        remoteMockServer.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"detail":"Invalid Safety PIN"}""")
        )
        assertTrue(
            ronovaClient.setSafetyPin(
                baseUrl = baseUrl,
                safetyPin = "9999",
                currentSafetyPin = "0000"
            ).isFailure
        )
        assertNull(store.authChallenge.value)

        // Drain recorded requests
        repeat(7) { remoteMockServer.takeRequest() }
    }

    @Test
    fun perUrlEncryptedPasswords_sendBearerOnlyToMatchingUrl_andClearRemovesHeader() = runTest {
        val prefsName = "remote_per_url_pwd_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store1 = RonovaServerStore(prefs)

        val localUrl = localMockServer.url("/").toString().trimEnd('/')
        val remoteUrl = remoteMockServer.url("/").toString().trimEnd('/')

        store1.savePasswordForUrl(localUrl, "secret-local-pw")
        store1.savePasswordForUrl(remoteUrl, "secret-remote-pw")

        // Ensure passwords are NOT persisted in plaintext in SharedPreferences
        val rawStoredJson = prefs.all.values.joinToString("\n") { it?.toString().orEmpty() }
        assertFalse(rawStoredJson.contains("secret-local-pw"))
        assertFalse(rawStoredJson.contains("secret-remote-pw"))

        // Reload store to verify encrypted persistence
        val store2 = RonovaServerStore(prefs)
        assertEquals("secret-local-pw", store2.getPasswordForUrl(localUrl))
        assertEquals("secret-remote-pw", store2.getPasswordForUrl(remoteUrl))

        val client = RonovaServerClient()
        val settingBody = """
            [SERVER]
            controller_port = 1234
            port_model = 8081
            [LLM_MODELS]
            qwen-local | /models/qwen.gguf
        """.trimIndent()

        // 1. Request to Local URL gets secret-local-pw
        localMockServer.enqueue(MockResponse().setResponseCode(200).setBody(settingBody))
        assertTrue(client.fetchSettingTxt(localUrl).isSuccess)
        val localReq = localMockServer.takeRequest()
        assertEquals("Bearer secret-local-pw", localReq.getHeader("Authorization"))

        // 2. Request to Remote URL gets secret-remote-pw
        remoteMockServer.enqueue(MockResponse().setResponseCode(200).setBody(settingBody))
        assertTrue(client.fetchSettingTxt(remoteUrl).isSuccess)
        val remoteReq = remoteMockServer.takeRequest()
        assertEquals("Bearer secret-remote-pw", remoteReq.getHeader("Authorization"))

        // 3. Chat completion via ModelAdapterFactory to Remote URL gets secret-remote-pw
        store2.switchActiveServerUrl(remoteUrl, ServerUrlSlot.REMOTE)
        val remoteProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "$remoteUrl/v1",
            selectedModel = "qwen-local"
        )
        val remoteAdapter = ModelAdapterFactory.create(remoteProfile, store2)
        remoteMockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        )
        val chunks = remoteAdapter.streamMessage(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "hi")),
                model = "qwen-local"
            )
        ).toList()
        assertTrue(chunks.any { it.text == "Hello" })
        val chatReq = remoteMockServer.takeRequest()
        assertEquals("Bearer secret-remote-pw", chatReq.getHeader("Authorization"))

        // 4. External OpenAI profile never receives saved Ronova Server passwords
        val externalProfile = EndpointProfile(
            id = "external-openai",
            name = "External OpenAI",
            category = ProfileCategory.FLASH,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = remoteMockServer.url("/external/v1").toString(),
            apiKey = "sk-ext-key",
            selectedModel = "gpt-4o"
        )
        val externalAdapter = ModelAdapterFactory.create(externalProfile, store2)
        remoteMockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Ext\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        )
        externalAdapter.streamMessage(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "hi")),
                model = "gpt-4o"
            )
        ).toList()
        val extReq = remoteMockServer.takeRequest()
        assertEquals("Bearer sk-ext-key", extReq.getHeader("Authorization"))

        // 5. Updating then clearing password for Remote URL updates/removes Bearer header
        store2.savePasswordForUrl(remoteUrl, "rotated-pw-999")
        remoteMockServer.enqueue(MockResponse().setResponseCode(200).setBody(settingBody))
        assertTrue(client.fetchSettingTxt(remoteUrl).isSuccess)
        assertEquals("Bearer rotated-pw-999", remoteMockServer.takeRequest().getHeader("Authorization"))

        store2.clearPasswordForUrl(remoteUrl)
        assertNull(store2.getPasswordForUrl(remoteUrl))
        assertFalse(store2.state.value.hasSavedPasswordForActiveUrl)
        remoteMockServer.enqueue(MockResponse().setResponseCode(200).setBody(settingBody))
        assertTrue(client.fetchSettingTxt(remoteUrl).isSuccess)
        assertNull(remoteMockServer.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun addModelViewModel_switchUrlAndSavePassword_syncsCatalogAndUpdatesEndpointProfile() = runBlocking {
        val (store, _) = newStore()
        val endpointRepo = EndpointRepository(database.endpointProfileDao())
        val localUrl = localMockServer.url("/").toString().trimEnd('/')
        val remoteUrl = remoteMockServer.url("/").toString().trimEnd('/')

        store.saveServerSlotUrl(ServerUrlSlot.LOCAL, localUrl)
        store.saveServerSlotUrl(ServerUrlSlot.REMOTE, remoteUrl)

        val viewModel = AddModelViewModel(
            endpointRepository = endpointRepo,
            ronovaServerStore = store,
            initialConnectionType = ConnectionType.LOCAL_CLOUD
        )

        // First request to remoteUrl returns 401 -> challenge fires
        remoteMockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        viewModel.switchToServerUrl(remoteUrl, ServerUrlSlot.REMOTE, syncNow = true)

        // Pump main looper while background Dispatchers.IO finishes
        for (i in 0 until 80) {
            ShadowLooper.idleMainLooper()
            if (store.authChallenge.value != null && !viewModel.uiState.value.isRonovaSyncing) break
            delay(25)
        }
        ShadowLooper.idleMainLooper()
        assertNotNull(store.authChallenge.value)
        assertEquals("$remoteUrl/v1", viewModel.uiState.value.baseUrl)

        // Now save password -> triggers authenticated sync & updates EndpointProfile
        remoteMockServer.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                [SERVER]
                controller_port = 1234
                port_model = 8081
                [LLM_MODELS]
                qwen-remote-astra | /models/qwen-remote.gguf
                """.trimIndent()
            )
        )
        remoteMockServer.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"mode":"standard","has_pin":false,"self_safety":true}""")
        )

        viewModel.saveServerPassword(remoteUrl, "my-remote-secret", connectAfterSave = true)

        for (i in 0 until 80) {
            ShadowLooper.idleMainLooper()
            if (viewModel.uiState.value.isRonovaConnected && !viewModel.uiState.value.isRonovaSyncing) break
            delay(25)
        }
        ShadowLooper.idleMainLooper()

        assertTrue(viewModel.uiState.value.isRonovaConnected)
        assertNull(store.authChallenge.value)
        assertNull(viewModel.uiState.value.ronovaError)
        assertEquals("qwen-remote-astra", viewModel.uiState.value.selectedModel)

        val savedProfiles = endpointRepo.allProfiles.first()
        val ronovaEndpoint = savedProfiles.firstOrNull { it.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID }
        assertNotNull(ronovaEndpoint)
        assertEquals("$remoteUrl/v1", ronovaEndpoint!!.baseUrl)
        assertEquals("qwen-remote-astra", ronovaEndpoint.selectedModel)

        val authSettingReq = remoteMockServer.takeRequest() // 401
        assertNull(authSettingReq.getHeader("Authorization"))
        val authedSettingReq = remoteMockServer.takeRequest() // 200 after password save
        assertEquals("Bearer my-remote-secret", authedSettingReq.getHeader("Authorization"))
    }
}
