package com.example.domain.rotevia

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder

data class ShizukuStatus(
    val isBinderAlive: Boolean = false,
    val isPermissionGranted: Boolean = false,
    val uid: Int? = null,
    val version: Int? = null
) {
    val label: String
        get() = when {
            !isBinderAlive -> "Not Running"
            !isPermissionGranted -> "Permission Needed"
            else -> "Connected (uid=${uid ?: "?"})"
        }
}

data class ShellExecutionResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val blockedReason: String? = null
) {
    val isSuccess: Boolean get() = blockedReason == null && exitCode == 0
}

/**
 * Layer 3 (rotevia_shell) Shizuku Authority Bridge.
 * Strictly gated by authority_layer_enabled == true and the hard on-device app_blacklist.
 */
class ShizukuBridge(
    private val localStore: RoTeViaLocalStore
) {
    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        _status.value = ShizukuStatus(isBinderAlive = false, isPermissionGranted = false)
    }

    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE_SHIZUKU) {
            refreshStatus()
            _lastPermissionGranted.value = grantResult == PackageManager.PERMISSION_GRANTED
        }
    }

    private val _lastPermissionGranted = MutableStateFlow<Boolean?>(null)

    fun startListening() {
        if (listenersRegistered) return
        listenersRegistered = true
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionListener)
        }
        refreshStatus()
    }

    fun stopListening() {
        if (!listenersRegistered) return
        listenersRegistered = false
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionListener)
        }
    }

    fun refreshStatus(): ShizukuStatus {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            return ShizukuStatus(isBinderAlive = false, isPermissionGranted = false).also {
                _status.value = it
            }
        }
        val granted = runCatching {
            if (Shizuku.isPreV11()) false
            else Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val uid = runCatching { Shizuku.getUid() }.getOrNull()
        val version = runCatching { Shizuku.getVersion() }.getOrNull()
        return ShizukuStatus(
            isBinderAlive = true,
            isPermissionGranted = granted,
            uid = uid,
            version = version
        ).also {
            _status.value = it
        }
    }

    fun requestPermission(): Boolean {
        val st = refreshStatus()
        if (!st.isBinderAlive || st.isPermissionGranted) return st.isPermissionGranted
        return runCatching {
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            true
        }.getOrDefault(false)
    }

    suspend fun executeShellCommand(
        command: String,
        targetPackage: String? = null
    ): ShellExecutionResult = withContext(Dispatchers.IO) {
        val settings = localStore.settings.value.rotevia
        if (!settings.authorityLayerEnabled) {
            localStore.recordLocalAudit(
                AuditLogEntry(
                    layer = "rotevia_shell",
                    action = "shell",
                    commandPreview = command.take(80),
                    classification = "write",
                    outcome = AuditOutcome.LAYER_DISABLED,
                    detail = RoTeViaConstants.LAYER_DISABLED
                )
            )
            return@withContext ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = RoTeViaConstants.LAYER_DISABLED,
                blockedReason = RoTeViaConstants.LAYER_DISABLED
            )
        }

        val blockedPkg = targetPackage?.takeIf { localStore.isPackageBlacklisted(it) }
            ?: localStore.commandTargetsBlacklistedPackage(command)
        if (blockedPkg != null) {
            localStore.recordLocalAudit(
                AuditLogEntry(
                    layer = "rotevia_shell",
                    action = "shell",
                    commandPreview = command.take(80),
                    classification = "write",
                    outcome = AuditOutcome.BLOCKED_BLACKLIST,
                    detail = "Blocked package: $blockedPkg"
                )
            )
            return@withContext ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = RoTeViaConstants.BLOCKED_BLACKLIST,
                blockedReason = RoTeViaConstants.BLOCKED_BLACKLIST
            )
        }

        val st = refreshStatus()
        if (!st.isBinderAlive || !st.isPermissionGranted) {
            return@withContext ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = "Shizuku is ${st.label}."
            )
        }

        runCatching {
            val process = invokeShizukuNewProcess(arrayOf("sh", "-c", command))
                ?: return@withContext ShellExecutionResult(
                    exitCode = -1,
                    stdout = "",
                    stderr = "Shizuku newProcess unavailable on this build."
                )
            val stdout = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val stderr = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }
            val exitCode = process.waitFor()
            process.destroy()
            ShellExecutionResult(
                exitCode = exitCode,
                stdout = stdout.trim(),
                stderr = stderr.trim()
            )
        }.getOrElse { err ->
            ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = err.localizedMessage ?: "Shizuku command failed."
            )
        }
    }

    /**
     * Zero-LLM calibrated send flow:
     * 1. Opens the target chat with pre-filled text via Android Intent.
     * 2. Resolves live button bounds via saved `resource_id` using Read-Only AccessibilityService first.
     * 3. Falls back to saved relative coordinates based on keyboard visibility.
     * 4. Executes a single direct `Shizuku` `input tap X Y`.
     */
    suspend fun executeCalibratedSend(
        context: Context,
        profile: CalibratedSendProfile,
        message: String,
        targetPhoneOrHandle: String? = null,
        screenWidth: Int,
        screenHeight: Int,
        isKeyboardOpen: Boolean,
        resolveLiveBoundsByResourceId: (pkg: String, resId: String) -> Rect?
    ): ShellExecutionResult {
        if (localStore.isPackageBlacklisted(profile.packageName)) {
            return ShellExecutionResult(
                exitCode = -1,
                stdout = "",
                stderr = RoTeViaConstants.BLOCKED_BLACKLIST,
                blockedReason = RoTeViaConstants.BLOCKED_BLACKLIST
            )
        }
        val launchIntent = buildPrefilledMessageIntent(profile.packageName, targetPhoneOrHandle, message)
        val launched = runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
        if (!launched) {
            return ShellExecutionResult(exitCode = -1, stdout = "", stderr = "Could not open ${profile.appLabel.ifBlank { profile.packageName }}.")
        }

        delay(1_100L)

        val liveRect = if (profile.resourceId.isNotBlank()) {
            resolveLiveBoundsByResourceId(profile.packageName, profile.resourceId)
        } else {
            null
        }
        val (tapX, tapY) = if (liveRect != null && liveRect.width() > 0 && liveRect.height() > 0) {
            liveRect.centerX() to liveRect.centerY()
        } else {
            val (rx, ry) = profile.resolveNormalizedPoint(isKeyboardOpen)
            (rx * screenWidth.coerceAtLeast(1)).toInt() to (ry * screenHeight.coerceAtLeast(1)).toInt()
        }

        return executeShellCommand(
            command = "input tap $tapX $tapY",
            targetPackage = profile.packageName
        )
    }

    private fun buildPrefilledMessageIntent(
        packageName: String,
        recipient: String?,
        message: String
    ): Intent {
        val cleanRecipient = recipient?.trim().orEmpty()
        return if (packageName.contains("whatsapp", ignoreCase = true) && cleanRecipient.any { it.isDigit() }) {
            val digits = cleanRecipient.filter { it.isDigit() }
            val encodedMsg = URLEncoder.encode(message, "UTF-8")
            Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=$encodedMsg")).apply {
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    private fun invokeShizukuNewProcess(cmd: Array<String>): Process? {
        return runCatching {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            method.invoke(null, cmd, null, null) as? Process
        }.getOrNull()
    }

    companion object {
        const val REQUEST_CODE_SHIZUKU = 2026

        @Volatile
        private var sharedInstance: ShizukuBridge? = null

        fun getInstance(context: Context): ShizukuBridge {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: ShizukuBridge(RoTeViaLocalStore.getInstance(context.applicationContext)).also {
                    sharedInstance = it
                }
            }
        }
    }
}
