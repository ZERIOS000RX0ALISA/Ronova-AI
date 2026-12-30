package com.example.domain.uitools

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists interactive checklist item checked/unchecked states locally across
 * LazyColumn scrolls, navigation, and app restarts.
 */
class ChecklistStateStore private constructor(
    private val prefs: SharedPreferences
) {
    fun isChecked(storageKey: String, defaultChecked: Boolean): Boolean {
        return if (prefs.contains(storageKey)) {
            prefs.getBoolean(storageKey, defaultChecked)
        } else {
            defaultChecked
        }
    }

    fun setChecked(storageKey: String, checked: Boolean) {
        prefs.edit().putBoolean(storageKey, checked).apply()
    }

    companion object {
        private const val PREFS_NAME = "ronova_checklist_states"

        @Volatile
        private var instance: ChecklistStateStore? = null

        fun getInstance(context: Context): ChecklistStateStore {
            return instance ?: synchronized(this) {
                instance ?: ChecklistStateStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
        }

        fun forTesting(prefs: SharedPreferences): ChecklistStateStore {
            return ChecklistStateStore(prefs)
        }

        fun itemStorageKey(
            messageKey: String,
            blockIndex: Int,
            itemId: String,
            itemIndex: Int,
            fallbackSignature: String = ""
        ): String {
            val scope = messageKey.trim().ifEmpty { fallbackSignature.hashCode().toString() }
            val stableItem = itemId.trim().ifEmpty { "idx_$itemIndex" }
            return "chk_${scope}_${blockIndex}_$stableItem"
        }
    }
}
