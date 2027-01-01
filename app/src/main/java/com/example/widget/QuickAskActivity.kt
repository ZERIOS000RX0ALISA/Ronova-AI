package com.example.widget

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.core.view.WindowCompat
import com.example.data.local.AppDatabase
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.audio.AndroidVoiceRecorderController
import com.example.domain.audio.AudioApiClient
import com.example.domain.ronova.RonovaServerStore
import com.example.localization.LocalAppStrings
import com.example.localization.RonovaLocalization
import com.example.ui.screens.chat.RonovaSessionModelState
import com.example.ui.theme.AppearancePreferencesStore
import com.example.ui.theme.RonovaTheme
import java.util.Locale

class QuickAskActivity : ComponentActivity() {

    private var autoStartVoiceState by mutableStateOf(false)
    private var focusNonceState by mutableIntStateOf(0)
    private var sttRecorderController: AndroidVoiceRecorderController? = null

    private fun handleOverlayIntent(incomingIntent: Intent?) {
        val autoVoice = RonovaWidgetContract.consumeAutoStartVoice(incomingIntent)
        setIntent(incomingIntent)
        autoStartVoiceState = autoVoice
        focusNonceState++
        window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                if (autoVoice) {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                }
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOverlayIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        handleOverlayIntent(intent)

        val database = AppDatabase.getInstance(applicationContext)
        val ronovaServerStore = RonovaServerStore.getInstance(applicationContext)
        val endpointRepository = EndpointRepository(database.endpointProfileDao())
        val workspaceRepository = WorkspaceRepository(database.workspaceDao())
        val attachmentRepository = AttachmentRepository.forApp(applicationContext, database)
        val conversationRepository = ConversationRepository.create(
            database = database,
            attachmentRepository = attachmentRepository
        )
        val settingsRepository = SettingsRepository(database.settingsDao())
        val appearancePreferencesStore = AppearancePreferencesStore.getInstance(applicationContext)
        val recorder = AndroidVoiceRecorderController().also { sttRecorderController = it }
        val quickAskViewModel = QuickAskViewModel(
            ronovaServerStore = ronovaServerStore,
            endpointRepository = endpointRepository,
            conversationRepository = conversationRepository,
            workspaceRepository = workspaceRepository,
            sessionModelState = RonovaSessionModelState.shared,
            audioApiClient = AudioApiClient(),
            sttRecorderController = recorder
        )

        setContent {
            val settings by settingsRepository.settings.collectAsState(initial = AppSettings())
            val activeThemeMode by appearancePreferencesStore.themeMode.collectAsState()
            val configuration = LocalConfiguration.current
            val appLanguage = AppLanguage.fromCode(settings.language)
            val sysLocale = configuration.locales.get(0) ?: Locale.getDefault()
            val layoutDirection = RonovaLocalization.resolveLayoutDirection(appLanguage, sysLocale)
            val appStrings = remember(appLanguage, sysLocale) {
                RonovaLocalization.setActiveLanguage(appLanguage)
                RonovaLocalization.stringsFor(appLanguage, sysLocale)
            }

            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalAppStrings provides appStrings
            ) {
                RonovaTheme(themeMode = activeThemeMode, darkTheme = true) {
                    QuickAskScreen(
                        viewModel = quickAskViewModel,
                        autoStartVoice = autoStartVoiceState,
                        focusRequestNonce = focusNonceState,
                        onDismiss = { finish() },
                        onContinueToConversation = { conversationId ->
                            val openIntent = RonovaWidgetContract.createOpenConversationIntent(
                                this@QuickAskActivity,
                                conversationId
                            )
                            startActivity(openIntent)
                            finish()
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        sttRecorderController?.release()
        sttRecorderController = null
        super.onDestroy()
    }
}
