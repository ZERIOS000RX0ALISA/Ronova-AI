package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaUserSelection
import kotlinx.coroutines.flow.toList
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaServerClientTest {

    private lateinit var mockServer: MockWebServer
    private lateinit var client: RonovaServerClient

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        client = RonovaServerClient()
    }

    @After
    fun tearDown() {
        mockServer.shutdown()
    }

    @Test
    fun parseSettingTxt_parsesAllSectionsAndIgnoresBlankLinesAndWhitespace() {
        val rawSettingTxt = """
            
            [SERVER]
              controller_port = 1234
              port_model = 8081

            [LLM_ENGINES]
              llama.cpp | /opt/ronova/engines/llama-server
              vllm|/opt/ronova/engines/vllm

            [LLM_MODELS]
              qwen2.5-7b-instruct | /models/llm/qwen2.5-7b.gguf
              deepseek-r1-14b|/models/llm/deepseek-r1-14b.gguf
              qwen3-32b-astra|/models/llm/qwen3-32b.gguf

            [IMAGE_ENGINES]
              flux-engine | /opt/ronova/engines/flux

            [IMAGE_MODELS]
              flux-dev-fp8 | /models/image/flux-dev.safetensors

            [LORA_MODELS]
              crimson-sketch-v2 | /models/lora/crimson-sketch-v2.safetensors

            [TTS_ENGINES]
              kokoro | /opt/ronova/engines/kokoro

            [TTS_MODELS]
              kokoro-en-v1 | /models/tts/kokoro-en-v1.onnx

            [STT_ENGINES]
              whisper-cpp | /opt/ronova/engines/whisper

            [STT_MODELS]
              whisper-large-v3-turbo | /models/stt/whisper-large-v3-turbo.bin

            [MUSIC_ENGINES]
              musicgen | /opt/ronova/engines/musicgen

            [MUSIC_MODELS]
              musicgen-stereo-medium | /models/music/musicgen-stereo-medium
            
        """.trimIndent()

        val catalog = RonovaServerClient.parseSettingTxt(rawSettingTxt)

        assertEquals(1234, catalog.controllerPort)
        assertEquals(8081, catalog.portModel)

        assertEquals(
            listOf(
                CatalogEntry("llama.cpp", "/opt/ronova/engines/llama-server"),
                CatalogEntry("vllm", "/opt/ronova/engines/vllm")
            ),
            catalog.llmEngines
        )
        assertEquals(
            listOf(
                CatalogEntry("qwen2.5-7b-instruct", "/models/llm/qwen2.5-7b.gguf"),
                CatalogEntry("deepseek-r1-14b", "/models/llm/deepseek-r1-14b.gguf"),
                CatalogEntry("qwen3-32b-astra", "/models/llm/qwen3-32b.gguf")
            ),
            catalog.llmModels
        )
        assertEquals(listOf(CatalogEntry("flux-engine", "/opt/ronova/engines/flux")), catalog.imageEngines)
        assertEquals(listOf(CatalogEntry("flux-dev-fp8", "/models/image/flux-dev.safetensors")), catalog.imageModels)
        assertEquals(listOf(CatalogEntry("crimson-sketch-v2", "/models/lora/crimson-sketch-v2.safetensors")), catalog.loraModels)
        assertEquals(listOf(CatalogEntry("kokoro", "/opt/ronova/engines/kokoro")), catalog.ttsEngines)
        assertEquals(listOf(CatalogEntry("kokoro-en-v1", "/models/tts/kokoro-en-v1.onnx")), catalog.ttsModels)
        assertEquals(listOf(CatalogEntry("whisper-cpp", "/opt/ronova/engines/whisper")), catalog.sttEngines)
        assertEquals(listOf(CatalogEntry("whisper-large-v3-turbo", "/models/stt/whisper-large-v3-turbo.bin")), catalog.sttModels)
        assertEquals(listOf(CatalogEntry("musicgen", "/opt/ronova/engines/musicgen")), catalog.musicEngines)
        assertEquals(listOf(CatalogEntry("musicgen-stereo-medium", "/models/music/musicgen-stereo-medium")), catalog.musicModels)
    }

    @Test
    fun serializeSettingUsTxt_autoDefaultsProduceExactIniContract() {
        val defaultSelection = RonovaUserSelection()
        val serialized = RonovaServerClient.serializeSettingUsTxt(defaultSelection)

        val expected = """
            [LLM_TIERS]
            flash=Auto
            think=Auto
            astra=Auto

            [MEDIA]
            image=Auto
            lora=Auto
            tts=Auto
            stt=Auto
            music=Auto
        """.trimIndent()

        assertEquals(expected, serialized)
    }

    @Test
    fun serializeSettingUsTxt_customSelectionsProduceExactIniContract() {
        val customSelection = RonovaUserSelection(
            flash = "qwen2.5-7b-instruct",
            think = "deepseek-r1-14b",
            astra = "qwen3-32b-astra",
            image = "flux-dev-fp8",
            lora = "crimson-sketch-v2",
            tts = "kokoro-en-v1",
            stt = "whisper-large-v3-turbo",
            music = "musicgen-stereo-medium"
        )

        val serialized = RonovaServerClient.serializeSettingUsTxt(customSelection)

        val expected = """
            [LLM_TIERS]
            flash=qwen2.5-7b-instruct
            think=deepseek-r1-14b
            astra=qwen3-32b-astra

            [MEDIA]
            image=flux-dev-fp8
            lora=crimson-sketch-v2
            tts=kokoro-en-v1
            stt=whisper-large-v3-turbo
            music=musicgen-stereo-medium
        """.trimIndent()

        assertEquals(expected, serialized)
    }

    @Test
    fun fetchSettingTxt_sendsGetAndParsesCatalog() = runTest {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    [SERVER]
                    controller_port=1234
                    port_model=9090

                    [LLM_MODELS]
                    qwen-flash|/models/qwen-flash.gguf
                    """.trimIndent()
                )
        )

        val baseUrl = mockServer.url("/").toString()
        val result = client.fetchSettingTxt(baseUrl)

        assertTrue(result.isSuccess)
        val catalog = result.getOrThrow()
        assertEquals(1234, catalog.controllerPort)
        assertEquals(9090, catalog.portModel)
        assertEquals(listOf(CatalogEntry("qwen-flash", "/models/qwen-flash.gguf")), catalog.llmModels)

        val recorded = mockServer.takeRequest()
        assertEquals("GET", recorded.method)
        assertEquals("/api/v1/setting.txt", recorded.path)
    }

    @Test
    fun pushSettingUsTxt_sendsPostWithPlainTextContentTypeAndExactBody() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody("OK"))

        val selection = RonovaUserSelection(
            flash = "qwen-flash",
            think = "deepseek-r1",
            astra = "Auto",
            image = "flux-dev",
            lora = "Auto",
            tts = "kokoro",
            stt = "Auto",
            music = "musicgen"
        )

        val baseUrl = mockServer.url("/").toString()
        val result = client.pushSettingUsTxt(baseUrl, selection)

        assertTrue(result.isSuccess)
        val recorded = mockServer.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("/api/v1/settingus.txt", recorded.path)
        assertTrue(recorded.getHeader("Content-Type")?.startsWith("text/plain") == true)
        assertEquals(RonovaServerClient.serializeSettingUsTxt(selection), recorded.body.readUtf8())
    }

    @Test
    fun resolveModelForCategory_respectsTierSelectionAndFallbacks() {
        val catalogWithModels = RonovaServerCatalog(
            controllerPort = 1234,
            portModel = 8081,
            llmModels = listOf(
                CatalogEntry("first-catalog-model", "/m/first"),
                CatalogEntry("second-catalog-model", "/m/second")
            )
        )
        val selection = RonovaUserSelection(
            flash = "flash-custom",
            think = "Auto",
            astra = "astra-custom"
        )

        assertEquals(
            "flash-custom",
            RonovaServerClient.resolveModelForCategory(ProfileCategory.FLASH, selection, catalogWithModels)
        )
        assertEquals(
            "first-catalog-model",
            RonovaServerClient.resolveModelForCategory(ProfileCategory.SYSTEM, selection, catalogWithModels)
        )
        assertEquals(
            "astra-custom",
            RonovaServerClient.resolveModelForCategory(ProfileCategory.ASTRA, selection, catalogWithModels)
        )
        assertEquals(
            "Auto",
            RonovaServerClient.resolveModelForCategory(ProfileCategory.SYSTEM, selection, RonovaServerCatalog())
        )
        assertEquals(
            "http://192.168.1.10:1234/v1",
            RonovaServerClient.buildOpenAiBaseUrl("http://192.168.1.10:1234/v1")
        )
    }

    @Test
    fun ronovaServerStore_persistsAndRestoresStateViaSharedPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_ronova_store_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

        val catalog = RonovaServerCatalog(
            controllerPort = 1234,
            portModel = 8082,
            llmModels = listOf(CatalogEntry("qwen3-32b", "/models/qwen3-32b.gguf")),
            imageModels = listOf(CatalogEntry("flux-dev", "/models/flux-dev.safetensors")),
            musicModels = listOf(CatalogEntry("musicgen", "/models/musicgen"))
        )
        val selection = RonovaUserSelection(
            flash = "qwen3-32b",
            think = "qwen3-32b",
            astra = "Auto",
            image = "flux-dev",
            music = "musicgen"
        )

        val store1 = RonovaServerStore(prefs)
        store1.saveConnection("http://192.168.1.55:1234/", isConnected = true, catalog = catalog)
        store1.saveSelection(selection)

        val store2 = RonovaServerStore(prefs)
        val restored = store2.state.value
        assertEquals("http://192.168.1.55:1234", restored.serverBaseUrl)
        assertTrue(restored.isConnected)
        assertNotNull(restored.catalog)
        assertEquals(8082, restored.catalog?.portModel)
        assertEquals(catalog.llmModels, restored.catalog?.llmModels)
        assertEquals(catalog.imageModels, restored.catalog?.imageModels)
        assertEquals(catalog.musicModels, restored.catalog?.musicModels)
        assertEquals(selection, restored.selection)

        store2.markDisconnected()
        assertFalse(store2.state.value.isConnected)
    }

    @Test
    fun sanitizeUsername_allowsOnlyAlphanumericUnderscoreAndHyphen() {
        assertEquals("ronova_user-01", RonovaServerClient.sanitizeUsername("ronova_user-01"))
        assertEquals("alice42_dev-9", RonovaServerClient.sanitizeUsername("alice@ 42!_dev-9#"))
        assertEquals("", RonovaServerClient.sanitizeUsername("   !@#\$%^&*()   "))
    }

    @Test
    fun fetchAndPush_attachRonovaIdentityHeaders_whenProvided() = runTest {
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("[SERVER]\ncontroller_port=1234\n")
        )
        mockServer.enqueue(MockResponse().setResponseCode(200).setBody("OK"))

        val baseUrl = mockServer.url("/").toString()
        val fetchResult = client.fetchSettingTxt(
            baseUrl = baseUrl,
            username = "sovereign_user-1",
            pin = "4829"
        )
        assertTrue(fetchResult.isSuccess)

        val pushResult = client.pushSettingUsTxt(
            baseUrl = baseUrl,
            selection = RonovaUserSelection(),
            username = "sovereign_user-1",
            pin = "4829"
        )
        assertTrue(pushResult.isSuccess)

        val req1 = mockServer.takeRequest()
        assertEquals("sovereign_user-1", req1.getHeader(RonovaServerClient.HEADER_RONOVA_USER))
        assertEquals("4829", req1.getHeader(RonovaServerClient.HEADER_RONOVA_PIN))

        val req2 = mockServer.takeRequest()
        assertEquals("sovereign_user-1", req2.getHeader(RonovaServerClient.HEADER_RONOVA_USER))
        assertEquals("4829", req2.getHeader(RonovaServerClient.HEADER_RONOVA_PIN))
    }

    @Test
    fun fetchAndPush_mapHttp401ToInvalidCredentialsMessage() = runTest {
        mockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        mockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))

        val baseUrl = mockServer.url("/").toString()

        val fetchRes = client.fetchSettingTxt(baseUrl, username = "bad_user", pin = "0000")
        assertTrue(fetchRes.isFailure)
        assertEquals(
            "Invalid Username or PIN for this Ronova Server",
            fetchRes.exceptionOrNull()?.message
        )

        val pushRes = client.pushSettingUsTxt(baseUrl, RonovaUserSelection(), username = "bad_user", pin = "0000")
        assertTrue(pushRes.isFailure)
        assertEquals(
            "Invalid Username or PIN for this Ronova Server",
            pushRes.exceptionOrNull()?.message
        )
    }

    @Test
    fun ronovaServerStore_saveUserCredentials_persistsAndRestoresUsernameAndPin() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_ronova_creds_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

        val store1 = RonovaServerStore(prefs)
        store1.saveUserCredentials("crimson_fox-9", "9173")

        val store2 = RonovaServerStore(prefs)
        assertEquals("crimson_fox-9", store2.state.value.username)
        assertEquals("9173", store2.state.value.pin)

        store2.saveUserCredentials("crimson_fox-9", "")
        val store3 = RonovaServerStore(prefs)
        assertEquals("crimson_fox-9", store3.state.value.username)
        assertEquals("", store3.state.value.pin)
    }

    @Test
    fun modelAdapterFactory_attachesHeadersOnlyForRonovaServer_andMaps401() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_ronova_adapter_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store = RonovaServerStore(prefs)
        val baseUrl = mockServer.url("/").toString().trimEnd('/')
        store.saveConnection(baseUrl, isConnected = true, catalog = null)
        store.saveUserCredentials("alice_01", "7788")

        // 1. Ronova Server profile sends X-Ronova-User and X-Ronova-Pin and handles 401
        val ronovaProfile = EndpointProfile(
            id = com.example.domain.ronova.RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "$baseUrl/v1",
            selectedModel = "qwen-test"
        )
        val ronovaAdapter = ModelAdapterFactory.create(ronovaProfile, store)
        val request = UnifiedChatRequest(
            messages = listOf(UnifiedMessage(role = "user", content = "Hello")),
            model = "qwen-test"
        )

        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        )

        val chunks = ronovaAdapter.streamMessage(request).toList()
        assertTrue(chunks.any { it.text == "Hi" })
        val ronovaReq = mockServer.takeRequest()
        assertEquals("alice_01", ronovaReq.getHeader(RonovaServerClient.HEADER_RONOVA_USER))
        assertEquals("7788", ronovaReq.getHeader(RonovaServerClient.HEADER_RONOVA_PIN))

        // 401 mapping on chat completions
        mockServer.enqueue(MockResponse().setResponseCode(401).setBody("Unauthorized"))
        var caughtMessage: String? = null
        try {
            ronovaAdapter.streamMessage(request).toList()
        } catch (e: Exception) {
            caughtMessage = e.message
        }
        assertEquals("Invalid Username or PIN for this Ronova Server", caughtMessage)
        mockServer.takeRequest()

        // 2. Standard external OpenAI-compatible profile does NOT attach Ronova headers
        val externalProfile = EndpointProfile(
            id = "external-openai",
            name = "OpenAI Cloud",
            category = ProfileCategory.FLASH,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = mockServer.url("/external/v1").toString(),
            apiKey = "sk-external",
            selectedModel = "gpt-4o"
        )
        val externalAdapter = ModelAdapterFactory.create(externalProfile, store)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
        )
        externalAdapter.streamMessage(request).toList()
        val externalReq = mockServer.takeRequest()
        assertNull(externalReq.getHeader(RonovaServerClient.HEADER_RONOVA_USER))
        assertNull(externalReq.getHeader(RonovaServerClient.HEADER_RONOVA_PIN))
    }

    @Test
    fun sanitizeUsernameAndPin_enforceMaxLength32AndTrim() {
        val longRaw = "a".repeat(45) + "@!#"
        assertEquals("a".repeat(32), RonovaServerClient.sanitizeUsername(longRaw))
        assertEquals("123456", RonovaServerClient.sanitizePin("  123456  "))
        assertEquals("p".repeat(32), RonovaServerClient.sanitizePin("  " + "p".repeat(40) + "  "))
    }

    @Test
    fun ronovaServerStore_persistsOnboardingAndLocalProfileAcrossInstances() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_ronova_onboarding_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

        val freshStore = RonovaServerStore(prefs)
        assertFalse(freshStore.isOnboarded)
        assertEquals(0, freshStore.state.value.avatarIndex)
        assertEquals(setOf("Technical", "Concise"), freshStore.state.value.personaTraits)

        freshStore.completeOnboarding(
            username = "Alexander@01",
            pin = " 8421 ",
            age = "27",
            email = "alex@example.com",
            avatarIndex = 3,
            personaTraits = setOf("Technical", "Analytical", "Socratic")
        )

        val reloaded = RonovaServerStore(prefs)
        assertTrue(reloaded.isOnboarded)
        assertEquals("Alexander01", reloaded.state.value.username)
        assertEquals("8421", reloaded.state.value.pin)
        assertEquals("27", reloaded.state.value.age)
        assertEquals("alex@example.com", reloaded.state.value.email)
        assertEquals(3, reloaded.state.value.avatarIndex)
        assertEquals(setOf("Technical", "Analytical", "Socratic"), reloaded.state.value.personaTraits)

        // Updating profile keeps isOnboarded = true and persists empty trait set if user clears all
        reloaded.saveUserProfile(
            username = "Alex_Updated",
            pin = "9999",
            age = "",
            email = "",
            avatarIndex = 5,
            personaTraits = emptySet()
        )
        val reloadedAfterEdit = RonovaServerStore(prefs)
        assertTrue(reloadedAfterEdit.isOnboarded)
        assertEquals("Alex_Updated", reloadedAfterEdit.state.value.username)
        assertEquals("9999", reloadedAfterEdit.state.value.pin)
        assertEquals("", reloadedAfterEdit.state.value.age)
        assertEquals("", reloadedAfterEdit.state.value.email)
        assertEquals(5, reloadedAfterEdit.state.value.avatarIndex)
        assertEquals(emptySet<String>(), reloadedAfterEdit.state.value.personaTraits)
    }
}
