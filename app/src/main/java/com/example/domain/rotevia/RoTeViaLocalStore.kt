package com.example.domain.rotevia

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts the optional auto-unlock PIN inside Android Keystore using AES-256-GCM.
 * Falls back cleanly to refusing storage if Keystore is unavailable (never writes plaintext).
 */
class KeystorePinVault(
    private val prefs: SharedPreferences,
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) {
    fun hasStoredPin(): Boolean {
        return !prefs.getString(KEY_CIPHERTEXT, null).isNullOrBlank() &&
            !prefs.getString(KEY_IV, null).isNullOrBlank()
    }

    fun savePin(pin: String): Boolean {
        val clean = pin.trim()
        if (clean.isEmpty()) {
            clearPin()
            return true
        }
        return runCatching {
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8))
            prefs.edit()
                .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .apply()
            true
        }.getOrDefault(false)
    }

    fun decryptPinIfAllowed(serverBaseUrl: String, autoUnlockEnabled: Boolean): String? {
        if (!autoUnlockEnabled || !isLocalHomeNetworkUrl(serverBaseUrl)) return null
        val ivB64 = prefs.getString(KEY_IV, null) ?: return null
        val ctB64 = prefs.getString(KEY_CIPHERTEXT, null) ?: return null
        return runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val secretKey = keyStore.getKey(keyAlias, null) as? SecretKey ?: return@runCatching null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP))
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            String(cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP)), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun clearPin() {
        prefs.edit()
            .remove(KEY_IV)
            .remove(KEY_CIPHERTEXT)
            .apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val DEFAULT_KEY_ALIAS = "ronova_rotevia_pin_key_v1"
        private const val KEY_IV = "auto_unlock_pin_iv"
        private const val KEY_CIPHERTEXT = "auto_unlock_pin_ct"
    }
}

class RoTeViaLocalStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val pinVault: KeystorePinVault = KeystorePinVault(prefs)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<RonovaSettings> = _settings.asStateFlow()

    private val _schedules = MutableStateFlow(loadSchedules())
    val schedules: StateFlow<List<ScheduledNote>> = _schedules.asStateFlow()

    private val _localAuditLog = MutableStateFlow(loadAuditLog())
    val localAuditLog: StateFlow<List<AuditLogEntry>> = _localAuditLog.asStateFlow()

    val appBlacklist: Set<String>
        get() = _settings.value.rotevia.appBlacklist

    fun updateSettings(updated: RonovaSettings) {
        _settings.value = updated
        prefs.edit()
            .putString(KEY_SETTINGS_JSON, updated.toJsonObject().toString())
            .commit()
    }

    fun isPackageBlacklisted(packageName: String?): Boolean {
        val clean = packageName?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return _settings.value.rotevia.appBlacklist.any { it.equals(clean, ignoreCase = true) }
    }

    fun commandTargetsBlacklistedPackage(command: String): String? {
        if (command.isBlank()) return null
        val lower = command.lowercase()
        return _settings.value.rotevia.appBlacklist.firstOrNull { pkg ->
            pkg.isNotBlank() && lower.contains(pkg.lowercase())
        }
    }

    fun setAppBlacklist(packages: Set<String>) {
        val cleaned = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val current = _settings.value
        updateSettings(
            current.copy(rotevia = current.rotevia.copy(appBlacklist = cleaned))
        )
    }

    fun saveCalibratedProfile(profile: CalibratedSendProfile) {
        val current = _settings.value
        val map = current.rotevia.calibratedActions.toMutableMap()
        map[profile.packageName] = profile
        updateSettings(
            current.copy(rotevia = current.rotevia.copy(calibratedActions = map))
        )
    }

    fun removeCalibratedProfile(packageName: String) {
        val current = _settings.value
        val map = current.rotevia.calibratedActions.toMutableMap()
        map.remove(packageName)
        updateSettings(
            current.copy(rotevia = current.rotevia.copy(calibratedActions = map))
        )
    }

    fun replaceSchedules(items: List<ScheduledNote>) {
        _schedules.value = items
        val arr = JSONArray().apply { items.forEach { put(it.toJsonObject()) } }
        prefs.edit().putString(KEY_SCHEDULES_JSON, arr.toString()).apply()
    }

    fun upsertSchedule(note: ScheduledNote) {
        val updated = _schedules.value.toMutableList()
        val idx = updated.indexOfFirst { it.id == note.id }
        if (idx >= 0) updated[idx] = note else updated.add(0, note)
        replaceSchedules(updated)
    }

    fun removeSchedule(id: String) {
        replaceSchedules(_schedules.value.filterNot { it.id == id })
    }

    fun recordLocalAudit(entry: AuditLogEntry) {
        val updated = (listOf(entry) + _localAuditLog.value).take(MAX_LOCAL_AUDIT)
        _localAuditLog.value = updated
        val arr = JSONArray().apply { updated.forEach { put(it.toJsonObject()) } }
        prefs.edit().putString(KEY_AUDIT_JSON, arr.toString()).apply()
    }

    fun getLastNotifiedScheduleReports(): Set<String> {
        return prefs.getStringSet(KEY_NOTIFIED_REPORTS, emptySet())?.toSet().orEmpty()
    }

    fun markScheduleReportNotified(key: String) {
        val next = (getLastNotifiedScheduleReports() + key).toMutableSet()
        prefs.edit().putStringSet(KEY_NOTIFIED_REPORTS, next).apply()
    }

    private fun loadSettings(): RonovaSettings {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return RonovaSettings()
        return RonovaSettings.fromJson(raw) ?: RonovaSettings()
    }

    private fun loadSchedules(): List<ScheduledNote> {
        val raw = prefs.getString(KEY_SCHEDULES_JSON, null) ?: return emptyList()
        return ScheduledNote.parseList(raw)
    }

    private fun loadAuditLog(): List<AuditLogEntry> {
        val raw = prefs.getString(KEY_AUDIT_JSON, null) ?: return emptyList()
        return AuditLogEntry.parseList(raw)
    }

    companion object {
        private const val PREFS_NAME = "ronova_rotevia_store_v1"
        private const val KEY_SETTINGS_JSON = "settings_json"
        private const val KEY_SCHEDULES_JSON = "schedules_json"
        private const val KEY_AUDIT_JSON = "audit_json"
        private const val KEY_NOTIFIED_REPORTS = "notified_schedule_reports"
        private const val MAX_LOCAL_AUDIT = 120

        @Volatile
        private var sharedInstance: RoTeViaLocalStore? = null

        fun getInstance(context: Context): RoTeViaLocalStore {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: RoTeViaLocalStore(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }
}
