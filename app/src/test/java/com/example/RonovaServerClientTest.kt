package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ProfileCategory
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaUserSelection
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
}
