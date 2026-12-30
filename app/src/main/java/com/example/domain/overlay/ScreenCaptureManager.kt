package com.example.domain.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.media.projection.MediaProjectionManager
import android.util.Base64
import com.example.agent.RonovaAgentAccessibilityService
import com.example.domain.rotevia.HybridOcrEngine
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.RoTeViaReadMode
import com.example.overlay.MediaProjectionConsentActivity
import com.example.overlay.ScreenCaptureOneShotService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Holds the runtime user consent token for [android.media.projection.MediaProjection].
 */
object MediaProjectionConsentHolder {
    private val _hasConsent = MutableStateFlow(false)
    val hasConsent: StateFlow<Boolean> = _hasConsent.asStateFlow()

    @Volatile
    private var resultCode: Int? = null

    @Volatile
    private var resultData: Intent? = null

    @Volatile
    private var pendingPromptDeferred: CompletableDeferred<Boolean>? = null

    @Synchronized
    fun setConsentResult(code: Int, data: Intent?) {
        if (code == Activity.RESULT_OK && data != null) {
            resultCode = code
            resultData = data.clone() as? Intent ?: Intent(data)
            _hasConsent.value = true
            pendingPromptDeferred?.complete(true)
        } else {
            pendingPromptDeferred?.complete(false)
        }
        pendingPromptDeferred = null
    }

    @Synchronized
    fun consumeConsent(): Pair<Int, Intent>? {
        val code = resultCode ?: return null
        val data = resultData ?: return null
        // Android 14+ restricts reusing single-use consent tokens on repeated projections;
        // consume once so subsequent projections re-prompt cleanly if Accessibility screenshot isn't used.
        resultCode = null
        resultData = null
        _hasConsent.value = false
        return code to data
    }

    @Synchronized
    fun peekHasConsent(): Boolean = resultCode == Activity.RESULT_OK && resultData != null

    @Synchronized
    fun beginPromptAwait(): CompletableDeferred<Boolean> {
        pendingPromptDeferred?.cancel()
        return CompletableDeferred<Boolean>().also { pendingPromptDeferred = it }
    }

    @Synchronized
    fun clear() {
        resultCode = null
        resultData = null
        _hasConsent.value = false
        pendingPromptDeferred?.cancel()
        pendingPromptDeferred = null
    }
}

data class ScreenTextCaptureResult(
    val extractedText: String = "",
    val foregroundPackage: String = "",
    val screenshotBase64: String? = null,
    val blockedByBlacklist: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Unified screen capture & on-device OCR extraction helper for Orb 2 (Full Screen Translate,
 * Region Translate, Screenshot + Voice Ask). Enforces the Hard App Blacklist before any
 * screenshot or UI text is processed or transmitted.
 */
class ScreenCaptureManager(
    context: Context,
    private val ocrEngine: HybridOcrEngine = HybridOcrEngine()
) {
    private val appContext = context.applicationContext

    fun isBlacklistedForeground(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        return RoTeViaLocalStore.getInstance(appContext).isPackageBlacklisted(pkg)
    }

    suspend fun captureScreenBitmap(
        allowMediaProjectionPrompt: Boolean = true
    ): Result<Bitmap> {
        val localStore = RoTeViaLocalStore.getInstance(appContext)
        val a11yService = RonovaAgentAccessibilityService.getInstanceOrNull()
        val fgPkg = a11yService?.getForegroundPackageName().orEmpty()
        if (fgPkg.isNotBlank() && localStore.isPackageBlacklisted(fgPkg)) {
            return Result.failure(IllegalStateException("Blocked by App Blacklist ($fgPkg)"))
        }

        // Fast path: AccessibilityService.takeScreenshot on Android 11+ (API 30+)
        if (a11yService != null) {
            val a11yBitmap = a11yService.captureScreenshotBitmap(localStore.appBlacklist)
            if (a11yBitmap != null) {
                return Result.success(a11yBitmap)
            }
        }

        // Fallback: MediaProjection consent + foreground projection service
        var token = MediaProjectionConsentHolder.consumeConsent()
        if (token == null && allowMediaProjectionPrompt) {
            val granted = requestMediaProjectionConsent()
            if (granted) {
                token = MediaProjectionConsentHolder.consumeConsent()
            }
        }
        if (token == null) {
            return Result.failure(
                IllegalStateException(
                    "Enable Accessibility Service or grant Screen Capture permission first."
                )
            )
        }

        val captured = ScreenCaptureOneShotService.captureSingleBitmap(
            context = appContext,
            resultCode = token.first,
            resultData = token.second
        )
        return if (captured != null) {
            Result.success(captured)
        } else {
            Result.failure(IllegalStateException("Unable to capture screen frame."))
        }
    }

    suspend fun extractScreenText(
        normalizedCrop: RectF? = null,
        includeBase64Image: Boolean = false,
        allowMediaProjectionPrompt: Boolean = true
    ): ScreenTextCaptureResult = withContext(Dispatchers.Default) {
        val localStore = RoTeViaLocalStore.getInstance(appContext)
        val a11yService = RonovaAgentAccessibilityService.getInstanceOrNull()
        val fgPkg = a11yService?.getForegroundPackageName().orEmpty()
        if (fgPkg.isNotBlank() && localStore.isPackageBlacklisted(fgPkg)) {
            return@withContext ScreenTextCaptureResult(
                foregroundPackage = fgPkg,
                blockedByBlacklist = true,
                errorMessage = "Blocked by App Blacklist ($fgPkg)"
            )
        }

        val bmpResult = captureScreenBitmap(allowMediaProjectionPrompt = allowMediaProjectionPrompt)
        val rawBmp = bmpResult.getOrNull()
        var targetBmp: Bitmap? = null
        try {
            val ocrText = if (rawBmp != null) {
                val cropRect = normalizedCrop?.let { norm ->
                    val left = (norm.left.coerceIn(0f, 1f) * rawBmp.width).roundToInt()
                    val top = (norm.top.coerceIn(0f, 1f) * rawBmp.height).roundToInt()
                    val right = (norm.right.coerceIn(0f, 1f) * rawBmp.width).roundToInt()
                    val bottom = (norm.bottom.coerceIn(0f, 1f) * rawBmp.height).roundToInt()
                    Rect(
                        left.coerceIn(0, (rawBmp.width - 2).coerceAtLeast(0)),
                        top.coerceIn(0, (rawBmp.height - 2).coerceAtLeast(0)),
                        right.coerceIn((left + 1).coerceAtMost(rawBmp.width), rawBmp.width),
                        bottom.coerceIn((top + 1).coerceAtMost(rawBmp.height), rawBmp.height)
                    )
                }
                targetBmp = HybridOcrEngine.cropBitmapSafely(rawBmp, cropRect)
                val ocr = ocrEngine.recognize(
                    bitmap = targetBmp,
                    preferCjk = false,
                    targetArabic = false,
                    eyeIconEnabled = false
                )
                ocr.text.trim()
            } else {
                ""
            }

            // Accessibility UI tree text fallback when OCR yields nothing on standard full-screen view
            val treeText = if (ocrText.isBlank() && normalizedCrop == null && a11yService != null) {
                val (compressed, _) = a11yService.captureCompressedScreen(
                    readMode = RoTeViaReadMode.ACCESSIBILITY_TREE,
                    blacklistOverride = localStore.appBlacklist
                )
                if (compressed.blockedByBlacklist) {
                    return@withContext ScreenTextCaptureResult(
                        foregroundPackage = compressed.currentPackage,
                        blockedByBlacklist = true,
                        errorMessage = "Blocked by App Blacklist (${compressed.currentPackage})"
                    )
                }
                compressed.nodes
                    .mapNotNull { node ->
                        listOfNotNull(
                            node.text?.takeIf { it.isNotBlank() },
                            node.desc?.takeIf { it.isNotBlank() }
                        ).joinToString(" ").trim().takeIf { it.isNotEmpty() }
                    }
                    .distinct()
                    .joinToString("\n")
            } else {
                ""
            }

            val finalText = ocrText.ifBlank { treeText }
            val imageB64 = if (includeBase64Image && targetBmp != null) {
                encodeScaledJpegBase64(targetBmp, maxHeightPx = 960, quality = 78)
            } else {
                null
            }

            if (finalText.isBlank() && imageB64 == null) {
                val err = bmpResult.exceptionOrNull()?.localizedMessage
                    ?: "No readable text found in selected region."
                return@withContext ScreenTextCaptureResult(
                    foregroundPackage = fgPkg,
                    errorMessage = err
                )
            }

            ScreenTextCaptureResult(
                extractedText = finalText,
                foregroundPackage = fgPkg,
                screenshotBase64 = imageB64
            )
        } finally {
            if (targetBmp != null && targetBmp !== rawBmp && !targetBmp.isRecycled) {
                targetBmp.recycle()
            }
            if (rawBmp != null && !rawBmp.isRecycled) {
                rawBmp.recycle()
            }
        }
    }

    private suspend fun requestMediaProjectionConsent(): Boolean {
        val deferred = MediaProjectionConsentHolder.beginPromptAwait()
        withContext(Dispatchers.Main) {
            val intent = Intent(appContext, MediaProjectionConsentActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            appContext.startActivity(intent)
        }
        return withTimeoutOrNull(45_000L) {
            deferred.await()
        } ?: false
    }

    fun release() {
        ocrEngine.close()
    }

    companion object {
        fun encodeScaledJpegBase64(
            bitmap: Bitmap,
            maxHeightPx: Int = 960,
            quality: Int = 78
        ): String? {
            return runCatching {
                val scaled = if (bitmap.height > maxHeightPx && bitmap.height > 0) {
                    val ratio = maxHeightPx.toFloat() / bitmap.height.toFloat()
                    val targetW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, targetW, maxHeightPx, true)
                } else {
                    bitmap
                }
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(35, 95), out)
                if (scaled !== bitmap && !scaled.isRecycled) {
                    scaled.recycle()
                }
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }.getOrNull()
        }

        fun createProjectionConsentIntent(context: Context): Intent? {
            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            return mgr?.createScreenCaptureIntent()
        }
    }
}
