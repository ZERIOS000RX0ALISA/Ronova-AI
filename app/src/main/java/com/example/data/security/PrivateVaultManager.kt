package com.example.data.security

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class PrivateVaultState(
    val isConfigured: Boolean = false,
    val isUnlocked: Boolean = false,
    val biometricAvailable: Boolean = false,
    val biometricEnabled: Boolean = false,
    val isBiometricPromptActive: Boolean = false,
    val failedAttempts: Int = 0
)

/**
 * Security manager for Ronova's Private Vault mode.
 *
 * Security invariants:
 * - Passcodes/PINs are never stored in plaintext or directly logged.
 * - Passcode hashing uses PBKDF2WithHmacSHA256 (100,000 iterations, 16-byte SecureRandom salt).
 * - Derived hash & salt are encrypted at rest via KeystoreSecurityHelper (AES-256-GCM).
 * - Verification uses constant-time comparison (MessageDigest.isEqual).
 * - Auto-locks on backgrounding (unless biometric prompt is actively showing) and after 5 minutes of inactivity.
 */
class PrivateVaultManager(
    context: Context,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureRandom = SecureRandom()

    @Volatile
    private var lastActivityAtMs: Long = 0L

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<PrivateVaultState> = _state.asStateFlow()

    private fun loadInitialState(): PrivateVaultState {
        val saltEnc = prefs.getString(KEY_SALT_ENCRYPTED, null)
        val hashEnc = prefs.getString(KEY_HASH_ENCRYPTED, null)
        val isConfigured = !saltEnc.isNullOrBlank() && !hashEnc.isNullOrBlank()
        val bioAvailable = checkBiometricAvailable(appContext)
        val bioEnabled = isConfigured && bioAvailable && prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)
        return PrivateVaultState(
            isConfigured = isConfigured,
            isUnlocked = false,
            biometricAvailable = bioAvailable,
            biometricEnabled = bioEnabled,
            isBiometricPromptActive = false,
            failedAttempts = 0
        )
    }

    fun refreshAvailability() {
        val bioAvailable = checkBiometricAvailable(appContext)
        val bioEnabled = _state.value.isConfigured && bioAvailable && prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)
        _state.update {
            it.copy(
                biometricAvailable = bioAvailable,
                biometricEnabled = bioEnabled
            )
        }
    }

    fun setupPasscode(passcode: String, enableBiometric: Boolean = true): Boolean {
        val normalized = passcode.trim()
        if (normalized.length < MIN_PASSCODE_LENGTH) return false

        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val derived = deriveHash(normalized, salt)
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hashB64 = Base64.encodeToString(derived, Base64.NO_WRAP)
        val encryptedSalt = KeystoreSecurityHelper.encrypt(saltB64) ?: return false
        val encryptedHash = KeystoreSecurityHelper.encrypt(hashB64) ?: return false

        val bioAvailable = checkBiometricAvailable(appContext)
        val bioEnabled = bioAvailable && enableBiometric

        prefs.edit()
            .putString(KEY_SALT_ENCRYPTED, encryptedSalt)
            .putString(KEY_HASH_ENCRYPTED, encryptedHash)
            .putBoolean(KEY_BIOMETRIC_ENABLED, bioEnabled)
            .apply()

        lastActivityAtMs = clock()
        _state.update {
            PrivateVaultState(
                isConfigured = true,
                isUnlocked = true,
                biometricAvailable = bioAvailable,
                biometricEnabled = bioEnabled,
                isBiometricPromptActive = false,
                failedAttempts = 0
            )
        }
        return true
    }

    fun verifyPasscode(passcode: String): Boolean {
        val normalized = passcode.trim()
        if (normalized.length < MIN_PASSCODE_LENGTH) {
            _state.update { it.copy(failedAttempts = it.failedAttempts + 1) }
            return false
        }

        val saltEnc = prefs.getString(KEY_SALT_ENCRYPTED, null)
        val hashEnc = prefs.getString(KEY_HASH_ENCRYPTED, null)
        if (saltEnc.isNullOrBlank() || hashEnc.isNullOrBlank()) return false

        val saltB64 = KeystoreSecurityHelper.decrypt(saltEnc) ?: return false
        val hashB64 = KeystoreSecurityHelper.decrypt(hashEnc) ?: return false

        val salt = try {
            Base64.decode(saltB64, Base64.NO_WRAP)
        } catch (_: Throwable) {
            return false
        }
        val expectedHash = try {
            Base64.decode(hashB64, Base64.NO_WRAP)
        } catch (_: Throwable) {
            return false
        }

        val computedHash = deriveHash(normalized, salt)
        val matched = MessageDigest.isEqual(computedHash, expectedHash)
        if (matched) {
            lastActivityAtMs = clock()
            _state.update {
                it.copy(
                    isUnlocked = true,
                    failedAttempts = 0,
                    isBiometricPromptActive = false
                )
            }
        } else {
            _state.update { it.copy(failedAttempts = it.failedAttempts + 1) }
        }
        return matched
    }

    fun changePasscode(currentPasscode: String, newPasscode: String): Boolean {
        if (!verifyPasscode(currentPasscode)) return false
        return setupPasscode(newPasscode, enableBiometric = _state.value.biometricEnabled)
    }

    fun setBiometricEnabled(enabled: Boolean) {
        val bioAvailable = checkBiometricAvailable(appContext)
        val effective = _state.value.isConfigured && bioAvailable && enabled
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, effective).apply()
        _state.update {
            it.copy(
                biometricAvailable = bioAvailable,
                biometricEnabled = effective
            )
        }
    }

    fun unlockWithBiometric(): Boolean {
        if (!_state.value.isConfigured || !_state.value.biometricEnabled) return false
        lastActivityAtMs = clock()
        _state.update {
            it.copy(
                isUnlocked = true,
                failedAttempts = 0,
                isBiometricPromptActive = false
            )
        }
        return true
    }

    fun promptBiometricUnlock(
        activityContext: Context,
        title: String = "Unlock Private Vault",
        subtitle: String = "Verify your identity to access isolated workspaces",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!_state.value.isConfigured || !_state.value.biometricEnabled) {
            onError("Biometric unlock is not enabled")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            onError("Biometric prompt requires Android 9 or higher")
            return
        }
        if (!checkBiometricAvailable(activityContext)) {
            onError("No biometric credentials enrolled on this device")
            return
        }

        setBiometricPromptActive(true)
        try {
            val cancellationSignal = CancellationSignal()
            val prompt = BiometricPrompt.Builder(activityContext)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButton(
                    "Use PIN",
                    activityContext.mainExecutor
                ) { _, _ ->
                    setBiometricPromptActive(false)
                }
                .build()

            prompt.authenticate(
                cancellationSignal,
                activityContext.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        setBiometricPromptActive(false)
                        if (unlockWithBiometric()) {
                            onSuccess()
                        } else {
                            onError("Vault is not configured")
                        }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        setBiometricPromptActive(false)
                        if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        ) {
                            onError(errString?.toString() ?: "Biometric authentication failed")
                        }
                    }

                    override fun onAuthenticationFailed() {
                        // System prompt remains open for retry
                    }
                }
            )
        } catch (t: Throwable) {
            setBiometricPromptActive(false)
            onError(t.message ?: "Biometric authentication unavailable")
        }
    }

    fun setBiometricPromptActive(active: Boolean) {
        _state.update { it.copy(isBiometricPromptActive = active) }
    }

    fun onAppBackgrounded() {
        if (_state.value.isBiometricPromptActive) return
        lockVault()
    }

    fun recordUserActivity(nowMs: Long = clock()) {
        if (_state.value.isUnlocked) {
            lastActivityAtMs = nowMs
        }
    }

    fun checkInactivityTimeout(nowMs: Long = clock()): Boolean {
        val current = _state.value
        if (!current.isUnlocked) return false
        if (current.isBiometricPromptActive) return false
        if (lastActivityAtMs > 0L && (nowMs - lastActivityAtMs) >= INACTIVITY_TIMEOUT_MS) {
            lockVault()
            return true
        }
        return false
    }

    fun lockVault() {
        lastActivityAtMs = 0L
        _state.update {
            it.copy(
                isUnlocked = false,
                isBiometricPromptActive = false
            )
        }
    }

    fun clearAllForTesting() {
        prefs.edit().clear().apply()
        lastActivityAtMs = 0L
        _state.value = loadInitialState()
    }

    private fun deriveHash(passcode: String, salt: ByteArray): ByteArray {
        val chars = passcode.toCharArray()
        return try {
            val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, PBKDF2_KEY_LENGTH_BITS)
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            factory.generateSecret(spec).encoded
        } finally {
            chars.fill('\u0000')
        }
    }

    companion object {
        private const val PREFS_NAME = "ronova_private_vault_prefs"
        private const val KEY_SALT_ENCRYPTED = "vault_salt_enc"
        private const val KEY_HASH_ENCRYPTED = "vault_hash_enc"
        private const val KEY_BIOMETRIC_ENABLED = "vault_biometric_enabled"

        const val MIN_PASSCODE_LENGTH = 4
        const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val PBKDF2_ITERATIONS = 100_000
        const val PBKDF2_KEY_LENGTH_BITS = 256
        const val SALT_LENGTH_BYTES = 16
        const val INACTIVITY_TIMEOUT_MS = 5 * 60 * 1000L

        @Volatile
        private var INSTANCE: PrivateVaultManager? = null

        fun getInstance(context: Context): PrivateVaultManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: PrivateVaultManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        fun checkBiometricAvailable(context: Context): Boolean {
            return try {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                        val bm = context.getSystemService(BiometricManager::class.java)
                        val result = bm?.canAuthenticate(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                                BiometricManager.Authenticators.BIOMETRIC_WEAK
                        )
                        result == BiometricManager.BIOMETRIC_SUCCESS
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
                    }
                    else -> false
                }
            } catch (_: Throwable) {
                false
            }
        }
    }
}
