package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.data.model.DiagramKind
import com.example.data.model.MessageBlock
import com.example.domain.overlay.ArcOrbId
import com.example.domain.overlay.PinnedBoxGeometryCalculator
import com.example.domain.overlay.RadialArcLayoutCalculator
import com.example.domain.overlay.ScreenInfoMiniOrbId
import com.example.domain.ronova.RonovaServerState
import com.example.localization.LocalAppStrings
import com.example.localization.RonovaLocalization
import com.example.ui.renderer.DiagramHtmlBuilder
import com.example.ui.renderer.MessageParser
import com.example.ui.renderer.MessageRenderer
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase5AndOverlayRefinementsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // --- PART A: Floating Overlay Refinements ---

    @Test
    fun visibleMainOrbIds_hidesNeighboringOrbsWhenSubArcExpanded() {
        val allVisible = RadialArcLayoutCalculator.visibleMainOrbIds(expandedSubArc = null)
        assertEquals(5, allVisible.size)
        assertTrue(allVisible.contains(ArcOrbId.SCHEDULED_TASKS))

        val screenExpanded = RadialArcLayoutCalculator.visibleMainOrbIds(expandedSubArc = ArcOrbId.SCREEN_INFO)
        assertEquals(setOf(ArcOrbId.SCREEN_INFO), screenExpanded)
        assertFalse(screenExpanded.contains(ArcOrbId.SCHEDULED_TASKS))
        assertFalse(screenExpanded.contains(ArcOrbId.QUICK_CHAT))

        val hubExpanded = RadialArcLayoutCalculator.visibleMainOrbIds(expandedSubArc = ArcOrbId.QUICK_HUB)
        assertEquals(setOf(ArcOrbId.QUICK_HUB), hubExpanded)
        assertFalse(hubExpanded.contains(ArcOrbId.LIVE_AGENT))
    }

    @Test
    fun screenInfoMiniOrbs_replaceSnapMicWithPinBox() {
        val ids = ScreenInfoMiniOrbId.entries
        assertEquals(
            listOf(
                ScreenInfoMiniOrbId.FULL_TRANSLATE,
                ScreenInfoMiniOrbId.REGION_TRANSLATE,
                ScreenInfoMiniOrbId.PIN_BOX
            ),
            ids
        )
        assertEquals("Pin Box", ScreenInfoMiniOrbId.PIN_BOX.label)
        assertFalse(ids.any { it.name == "SCREENSHOT_VOICE" })
    }

    @Test
    fun pinnedBoxGeometryCalculator_clampsResizesNormalizesAndDeduplicatesOcr() {
        val clamped = PinnedBoxGeometryCalculator.clampFrameBounds(
            x = -40,
            y = 1900,
            width = 1600,
            height = 120,
            screenWidthPx = 1080,
            screenHeightPx = 1920,
            minWidthPx = 220,
            minHeightPx = 140,
            marginPx = 8
        )
        assertEquals(8, clamped.x)
        assertEquals(1064, clamped.width)
        assertEquals(140, clamped.height)
        assertEquals(1920 - 140 - 8, clamped.y)

        // Bottom-right drag expands width & height within bounds
        val resizedRight = PinnedBoxGeometryCalculator.resizeFromBottomCorner(
            startX = 100,
            startY = 400,
            startWidth = 400,
            startHeight = 200,
            deltaX = 120,
            deltaY = 80,
            isBottomLeftCorner = false,
            screenWidthPx = 1080,
            screenHeightPx = 1920,
            minWidthPx = 220,
            minHeightPx = 140
        )
        assertEquals(100, resizedRight.x)
        assertEquals(520, resizedRight.width)
        assertEquals(280, resizedRight.height)

        // Bottom-left drag keeps right edge anchored
        val resizedLeft = PinnedBoxGeometryCalculator.resizeFromBottomCorner(
            startX = 200,
            startY = 400,
            startWidth = 400,
            startHeight = 200,
            deltaX = -50,
            deltaY = 60,
            isBottomLeftCorner = true,
            screenWidthPx = 1080,
            screenHeightPx = 1920,
            minWidthPx = 220,
            minHeightPx = 140
        )
        assertEquals(150, resizedLeft.x)
        assertEquals(600, resizedLeft.x + resizedLeft.width)
        assertEquals(260, resizedLeft.height)

        val crop = PinnedBoxGeometryCalculator.toNormalizedCrop(
            captureLeftPx = 108,
            captureTopPx = 480,
            captureRightPx = 972,
            captureBottomPx = 960,
            screenWidthPx = 1080,
            screenHeightPx = 1920
        )
        assertNotNull(crop)
        assertEquals(0.10f, crop!!.left, 0.001f)
        assertEquals(0.25f, crop.top, 0.001f)
        assertEquals(0.90f, crop.right, 0.001f)
        assertEquals(0.50f, crop.bottom, 0.001f)

        val fp1 = PinnedBoxGeometryCalculator.computeOcrFingerprint("  Hello   Hero! \n Ready? ")
        val fp2 = PinnedBoxGeometryCalculator.computeOcrFingerprint("hello hero! ready?")
        assertEquals(fp1, fp2)
    }

    // --- PART B: Rich Study Chat Rendering ---

    @Test
    fun messageParser_detectsMermaidChartAndSvgAsDiagramBlocks() {
        val sample = """
            Here is your diagram:
            ```mermaid
            flowchart TD
              A[Start] --> B[End]
            ```

            ```chartjs
            {"type":"bar","data":{"labels":["Q1","Q2"],"datasets":[{"label":"Sales","data":[10,25]}]}}
            ```

            ```chart
            {"type":"line","labels":["Jan","Feb"],"values":[3,9]}
            ```

            ```svg
            <svg viewBox="0 0 100 100"><circle cx="50" cy="50" r="40" fill="#DC143C"/></svg>
            ```

            ```kotlin
            fun ok() = 42
            ```
        """.trimIndent()

        val blocks = MessageParser.parse(sample)
        val diagrams = blocks.filterIsInstance<MessageBlock.Diagram>()
        val codeBlocks = blocks.filterIsInstance<MessageBlock.Code>()

        assertEquals(4, diagrams.size)
        assertEquals(DiagramKind.MERMAID, diagrams[0].kind)
        assertEquals(DiagramKind.CHART, diagrams[1].kind)
        assertEquals(DiagramKind.CHART, diagrams[2].kind)
        assertEquals(DiagramKind.SVG, diagrams[3].kind)

        assertEquals(1, codeBlocks.size)
        assertEquals("kotlin", codeBlocks[0].language)
    }

    @Test
    fun diagramHtmlBuilder_sanitizesSvgNormalizesChartsAndHasNoExternalCdns() {
        val unsafeSvg = """<svg onload="alert(1)"><script>evil()</script><rect width="10" height="10" onclick="hack()"/></svg>"""
        val cleanSvg = DiagramHtmlBuilder.sanitizeSvg(unsafeSvg)
        assertFalse(cleanSvg.contains("<script", ignoreCase = true))
        assertFalse(cleanSvg.contains("onload=", ignoreCase = true))
        assertFalse(cleanSvg.contains("onclick=", ignoreCase = true))
        assertTrue(cleanSvg.contains("<rect"))

        val compactChart = DiagramHtmlBuilder.normalizeChartSpecJson(
            """{"type":"pie","title":"Budget","labels":["A","B"],"values":[40,60]}"""
        )
        assertTrue(compactChart.contains("\"parseError\":false"))
        assertTrue(compactChart.contains("\"datasets\""))

        val mermaidHtml = DiagramHtmlBuilder.buildHtml(DiagramKind.MERMAID, "flowchart LR\nA-->B")
        val chartHtml = DiagramHtmlBuilder.buildHtml(DiagramKind.CHART, """{"type":"bar","labels":["X"],"values":[5]}""")
        val svgHtml = DiagramHtmlBuilder.buildHtml(DiagramKind.SVG, unsafeSvg)

        listOf(mermaidHtml, chartHtml, svgHtml).forEach { html ->
            assertFalse("Offline HTML must not reference external https URLs", html.contains("https://"))
            val withoutSvgNs = html.replace("http://www.w3.org/2000/svg", "")
            assertFalse("Offline HTML must not reference external http URLs", withoutSvgNs.contains("http://"))
            assertFalse("Offline HTML must not load external script tags", Regex("(?is)<script[^>]+src\\s*=").containsMatchIn(html))
        }
    }

    @Test
    fun messageRenderer_rendersLatexHorizontalScrollAndInteractiveDiagramCards() {
        val blocks = MessageParser.parse(
            """
            $$ \int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2} + \sum_{n=1}^{\infty} \frac{1}{n^2} $$

            ```mermaid
            flowchart TD
              A[Input] --> B[Output]
            ```

            ```chart
            {"type":"bar","labels":["A","B"],"values":[12,24]}
            ```

            ```svg
            <svg viewBox="0 0 80 80"><circle cx="40" cy="40" r="30" fill="#DC143C"/></svg>
            ```
            """.trimIndent()
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MessageRenderer(blocks = blocks)
                }
            }
        }

        composeTestRule.onNodeWithTag("latex_block_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("latex_horizontal_scroll").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diagram_card_mermaid").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diagram_card_chart").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("diagram_card_svg").performScrollTo().assertIsDisplayed()

        // Toggle Mermaid card from Visual to Code and verify raw Mermaid source renders
        composeTestRule.onNodeWithTag("diagram_card_mermaid").performScrollTo()
        composeTestRule.onAllNodesWithText("Code")[0].performClick()
        composeTestRule.waitForIdle()
        assertTrue(
            composeTestRule.onAllNodesWithText("A[Input] --> B[Output]", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        )
    }

    // --- PART B: 8 Global Languages & Auto RTL/LTR ---

    @Test
    fun localization_supportsAll8LanguagesAndAutoRtlLtr() {
        assertEquals(9, AppLanguage.entries.size)
        assertEquals(AppLanguage.ARABIC, AppLanguage.fromCode("ar-EG"))
        assertEquals(AppLanguage.CHINESE, AppLanguage.fromCode("zh-CN"))
        assertEquals(AppLanguage.JAPANESE, AppLanguage.fromCode("ja_JP"))
        assertEquals(AppLanguage.RUSSIAN, AppLanguage.fromCode("ru"))

        assertEquals(LayoutDirection.Rtl, RonovaLocalization.resolveLayoutDirection(AppLanguage.ARABIC))
        listOf(
            AppLanguage.ENGLISH,
            AppLanguage.FRENCH,
            AppLanguage.GERMAN,
            AppLanguage.SPANISH,
            AppLanguage.JAPANESE,
            AppLanguage.CHINESE,
            AppLanguage.RUSSIAN
        ).forEach { lang ->
            assertEquals(LayoutDirection.Ltr, RonovaLocalization.resolveLayoutDirection(lang))
            val s = RonovaLocalization.stringsFor(lang)
            assertTrue(s.settingsTitle.isNotBlank())
            assertTrue(s.newChat.isNotBlank())
            assertTrue(s.pinBoxTitle.isNotBlank())
        }

        assertEquals(
            LayoutDirection.Rtl,
            RonovaLocalization.resolveLayoutDirection(AppLanguage.SYSTEM, Locale("ar"))
        )
        assertEquals(
            LayoutDirection.Ltr,
            RonovaLocalization.resolveLayoutDirection(AppLanguage.SYSTEM, Locale.FRENCH)
        )
    }

    @Test
    fun settingsScreen_languageDialog_displaysAll8LanguagesAndSwitchesRtlLtrLive() {
        var appSettings by mutableStateOf(AppSettings(language = AppLanguage.ENGLISH.code))

        composeTestRule.setContent {
            val lang = AppLanguage.fromCode(appSettings.language)
            val direction = RonovaLocalization.resolveLayoutDirection(lang)
            val strings = RonovaLocalization.stringsFor(lang)
            CompositionLocalProvider(
                LocalLayoutDirection provides direction,
                LocalAppStrings provides strings
            ) {
                RonovaTheme(darkTheme = true) {
                    SettingsScreen(
                        currentSettings = appSettings,
                        serverState = RonovaServerState(),
                        onOpenLocalProfile = {},
                        onOpenUsageAndContext = {},
                        onOpenRonovaServer = {},
                        onSavePersonaTraits = {},
                        onSaveGenerationPreferences = { _, _ -> },
                        onSaveAppSettings = { appSettings = it },
                        onBack = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("settings_row_appearance_language").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Verify all 9 options (System + 8 languages) exist
        AppLanguage.entries.forEach { lang ->
            composeTestRule.onNodeWithTag("language_option_${lang.code}").performScrollTo().assertIsDisplayed()
        }

        // Switch to Arabic (RTL)
        composeTestRule.onNodeWithTag("language_option_ar").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("save_language_dialog_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals("ar", appSettings.language)
        assertEquals(LayoutDirection.Rtl, RonovaLocalization.resolveLayoutDirection(AppLanguage.fromCode(appSettings.language)))
        composeTestRule.onNodeWithText("الإعدادات").assertIsDisplayed()

        // Switch to Japanese (LTR)
        composeTestRule.onNodeWithTag("settings_row_appearance_language").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("language_option_ja").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("save_language_dialog_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals("ja", appSettings.language)
        assertEquals(LayoutDirection.Ltr, RonovaLocalization.resolveLayoutDirection(AppLanguage.fromCode(appSettings.language)))
        composeTestRule.onNodeWithText("設定").assertIsDisplayed()
    }
}
