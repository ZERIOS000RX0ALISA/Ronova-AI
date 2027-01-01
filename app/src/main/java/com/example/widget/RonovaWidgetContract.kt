package com.example.widget

import android.content.Context
import android.content.Intent
import com.example.MainActivity

enum class WidgetLaunchAction(
    val wireValue: String,
    val requestCode: Int
) {
    OPEN_LAST_CHAT("open_last_chat", 4101),
    NEW_CHAT_FOCUS("new_chat_focus", 4102),
    VOICE_INPUT("voice_input", 4103);

    companion object {
        fun fromWireValue(value: String?): WidgetLaunchAction? {
            if (value.isNullOrBlank()) return null
            return entries.firstOrNull { it.wireValue == value }
        }
    }
}

object RonovaWidgetContract {
    const val EXTRA_WIDGET_ACTION = "com.example.widget.EXTRA_ACTION"
    const val EXTRA_AUTO_START_VOICE = "com.example.widget.EXTRA_AUTO_START_VOICE"
    const val EXTRA_OPEN_CONVERSATION_ID = "com.example.widget.EXTRA_OPEN_CONVERSATION_ID"
    private const val ACTION_PREFIX = "com.example.widget.LAUNCH_"
    private const val ACTION_QUICK_ASK = "com.example.widget.QUICK_ASK"
    private const val ACTION_QUICK_ASK_VOICE = "com.example.widget.QUICK_ASK_VOICE"
    private const val ACTION_OPEN_CONVERSATION = "com.example.widget.OPEN_CONVERSATION"

    fun createLaunchIntent(context: Context, action: WidgetLaunchAction): Intent {
        return Intent(context, MainActivity::class.java).apply {
            this.action = ACTION_PREFIX + action.name
            putExtra(EXTRA_WIDGET_ACTION, action.wireValue)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
    }

    fun createQuickAskIntent(context: Context, autoStartVoice: Boolean): Intent {
        return Intent(context, QuickAskActivity::class.java).apply {
            this.action = if (autoStartVoice) ACTION_QUICK_ASK_VOICE else ACTION_QUICK_ASK
            putExtra(EXTRA_AUTO_START_VOICE, autoStartVoice)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
    }

    fun createOpenConversationIntent(context: Context, conversationId: String): Intent {
        return Intent(context, MainActivity::class.java).apply {
            this.action = ACTION_OPEN_CONVERSATION
            putExtra(EXTRA_OPEN_CONVERSATION_ID, conversationId)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
    }

    fun extractWidgetAction(intent: Intent?): WidgetLaunchAction? {
        if (intent == null) return null
        val fromExtra = WidgetLaunchAction.fromWireValue(intent.getStringExtra(EXTRA_WIDGET_ACTION))
        if (fromExtra != null) return fromExtra
        val rawAction = intent.action ?: return null
        if (!rawAction.startsWith(ACTION_PREFIX)) return null
        val suffix = rawAction.removePrefix(ACTION_PREFIX)
        return WidgetLaunchAction.entries.firstOrNull { it.name == suffix }
    }

    fun consumeWidgetAction(intent: Intent?): WidgetLaunchAction? {
        if (intent == null) return null
        val action = extractWidgetAction(intent) ?: return null
        intent.removeExtra(EXTRA_WIDGET_ACTION)
        if (intent.action?.startsWith(ACTION_PREFIX) == true) {
            intent.action = null
        }
        return action
    }

    fun extractAutoStartVoice(intent: Intent?): Boolean {
        if (intent == null) return false
        return intent.getBooleanExtra(EXTRA_AUTO_START_VOICE, false) ||
            intent.action == ACTION_QUICK_ASK_VOICE
    }

    fun consumeAutoStartVoice(intent: Intent?): Boolean {
        if (intent == null) return false
        val value = extractAutoStartVoice(intent)
        intent.removeExtra(EXTRA_AUTO_START_VOICE)
        if (intent.action == ACTION_QUICK_ASK_VOICE || intent.action == ACTION_QUICK_ASK) {
            intent.action = null
        }
        return value
    }

    fun extractOpenConversationId(intent: Intent?): String? {
        if (intent == null) return null
        return intent.getStringExtra(EXTRA_OPEN_CONVERSATION_ID)?.takeIf { it.isNotBlank() }
    }

    fun consumeOpenConversationId(intent: Intent?): String? {
        if (intent == null) return null
        val id = extractOpenConversationId(intent) ?: return null
        intent.removeExtra(EXTRA_OPEN_CONVERSATION_ID)
        if (intent.action == ACTION_OPEN_CONVERSATION) {
            intent.action = null
        }
        return id
    }
}
