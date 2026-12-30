package com.example.domain.overlay

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight SharedPreferences + StateFlow store for Phase 3 floating overlay preferences,
 * scheduled automated Agent tasks, and live connection/voice badges.
 */
class FloatingOverlayPreferencesStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<FloatingOverlaySettings> = _settings.asStateFlow()

    private val _scheduledTasks = MutableStateFlow(loadScheduledTasks())
    val scheduledTasks: StateFlow<List<FloatingScheduledTask>> = _scheduledTasks.asStateFlow()

    private val _companionState = MutableStateFlow(CompanionState.IDLE)
    val companionState: StateFlow<CompanionState> = _companionState.asStateFlow()

    fun updateSettings(transform: (FloatingOverlaySettings) -> FloatingOverlaySettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putString(KEY_OVERLAY_SETTINGS_JSON, next.toJsonObject().toString())
            .apply()
    }

    fun setOverlayEnabled(enabled: Boolean) {
        updateSettings { it.copy(overlayEnabled = enabled) }
    }

    fun setFloatingMode(mode: FloatingOverlayMode) {
        updateSettings { it.copy(floatingMode = mode) }
    }

    fun setQuickChatModel(model: String) {
        val clean = model.trim().ifEmpty { "Auto" }
        updateSettings { it.copy(quickChatModel = clean) }
    }

    fun setQuickChatThinkingLevel(level: QuickChatThinkingLevel) {
        updateSettings { it.copy(quickChatThinkingLevel = level) }
    }

    fun updateDockPosition(isLeft: Boolean, yFraction: Float) {
        updateSettings {
            it.copy(
                lastDockLeft = isLeft,
                lastOrbYFraction = yFraction.coerceIn(0.08f, 0.88f)
            )
        }
    }

    fun setCompanionState(state: CompanionState) {
        _companionState.value = state
    }

    fun upsertScheduledTask(task: FloatingScheduledTask): FloatingScheduledTask {
        val normalizedTime = FloatingScheduledTask.normalizeTimeHhMm(task.timeHhMm) ?: "09:00"
        val cleanPrompt = task.prompt.trim()
        val finalTask = task.copy(timeHhMm = normalizedTime, prompt = cleanPrompt)
        val current = _scheduledTasks.value.toMutableList()
        val idx = current.indexOfFirst { it.id == finalTask.id }
        if (idx >= 0) {
            current[idx] = finalTask
        } else {
            current.add(finalTask)
        }
        val sorted = current.sortedBy { it.timeHhMm }
        saveScheduledTasks(sorted)
        return finalTask
    }

    fun toggleScheduledTask(taskId: String, enabled: Boolean): FloatingScheduledTask? {
        val current = _scheduledTasks.value.toMutableList()
        val idx = current.indexOfFirst { it.id == taskId }
        if (idx < 0) return null
        val updated = current[idx].copy(enabled = enabled)
        current[idx] = updated
        saveScheduledTasks(current)
        return updated
    }

    fun deleteScheduledTask(taskId: String) {
        saveScheduledTasks(_scheduledTasks.value.filterNot { it.id == taskId })
    }

    fun markTaskExecuted(taskId: String, status: String, timestampMs: Long = System.currentTimeMillis()) {
        val current = _scheduledTasks.value.toMutableList()
        val idx = current.indexOfFirst { it.id == taskId }
        if (idx < 0) return
        current[idx] = current[idx].copy(lastRunAtMs = timestampMs, lastRunStatus = status)
        saveScheduledTasks(current)
    }

    private fun saveScheduledTasks(items: List<FloatingScheduledTask>) {
        _scheduledTasks.value = items
        prefs.edit()
            .putString(KEY_SCHEDULED_TASKS_JSON, FloatingScheduledTask.toJsonArrayString(items))
            .commit()
    }

    private fun loadSettings(): FloatingOverlaySettings {
        return FloatingOverlaySettings.fromJsonString(prefs.getString(KEY_OVERLAY_SETTINGS_JSON, null))
    }

    private fun loadScheduledTasks(): List<FloatingScheduledTask> {
        return FloatingScheduledTask.parseList(prefs.getString(KEY_SCHEDULED_TASKS_JSON, null))
    }

    companion object {
        private const val PREFS_NAME = "ronova_floating_overlay_store_v1"
        private const val KEY_OVERLAY_SETTINGS_JSON = "overlay_settings_json"
        private const val KEY_SCHEDULED_TASKS_JSON = "floating_scheduled_tasks_json"

        @Volatile
        private var sharedInstance: FloatingOverlayPreferencesStore? = null

        fun getInstance(context: Context): FloatingOverlayPreferencesStore {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: FloatingOverlayPreferencesStore(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }
}
