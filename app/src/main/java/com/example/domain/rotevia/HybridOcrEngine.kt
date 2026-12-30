package com.example.domain.rotevia

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class HybridOcrResult(
    val text: String,
    val usedCjkRecognizer: Boolean,
    val requiresServerFallback: Boolean,
    val fallbackReason: String? = null
)

/**
 * Hybrid on-device OCR helper (ML Kit Latin + CJK) with optional region cropping
 * (such as bottom-third dialogue cropping for Phase 3 game translation bubble reuse).
 */
class HybridOcrEngine {
    private val latinRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val cjkRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(
        bitmap: Bitmap,
        cropRegion: Rect? = null,
        preferCjk: Boolean = false,
        targetArabic: Boolean = false,
        eyeIconEnabled: Boolean = false
    ): HybridOcrResult {
        if (targetArabic || eyeIconEnabled) {
            return HybridOcrResult(
                text = "",
                usedCjkRecognizer = false,
                requiresServerFallback = true,
                fallbackReason = if (eyeIconEnabled) "vision_eye_enabled" else "arabic_target"
            )
        }

        val targetBitmap = cropBitmapSafely(bitmap, cropRegion)
        val shouldRecycleCrop = targetBitmap !== bitmap
        return try {
            val inputImage = InputImage.fromBitmap(targetBitmap, 0)
            val primaryText = if (preferCjk) {
                runRecognizer(cjkRecognizer, inputImage)
            } else {
                runRecognizer(latinRecognizer, inputImage)
            }
            if (primaryText.isNotBlank()) {
                return HybridOcrResult(
                    text = primaryText.trim(),
                    usedCjkRecognizer = preferCjk,
                    requiresServerFallback = false
                )
            }

            // Try secondary on-device script recognizer before escalating to server
            val secondaryText = if (preferCjk) {
                runRecognizer(latinRecognizer, inputImage)
            } else {
                runRecognizer(cjkRecognizer, inputImage)
            }
            if (secondaryText.isNotBlank()) {
                return HybridOcrResult(
                    text = secondaryText.trim(),
                    usedCjkRecognizer = !preferCjk,
                    requiresServerFallback = false
                )
            }

            HybridOcrResult(
                text = "",
                usedCjkRecognizer = false,
                requiresServerFallback = true,
                fallbackReason = "empty_on_device_ocr"
            )
        } finally {
            if (shouldRecycleCrop && !targetBitmap.isRecycled) {
                targetBitmap.recycle()
            }
        }
    }

    fun close() {
        runCatching { latinRecognizer.close() }
        runCatching { cjkRecognizer.close() }
    }

    private suspend fun runRecognizer(
        recognizer: TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { cont ->
        runCatching {
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text.orEmpty())
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }.onFailure {
            if (cont.isActive) cont.resume("")
        }
    }

    companion object {
        /**
         * Returns a bottom-third region rect (ignoring top HUD clutter) for Phase 3 game dialogue OCR.
         */
        fun bottomThirdCropRect(width: Int, height: Int): Rect {
            val safeW = width.coerceAtLeast(1)
            val safeH = height.coerceAtLeast(1)
            val top = ((safeH * 2f) / 3f).toInt().coerceIn(0, safeH - 1)
            return Rect(0, top, safeW, safeH)
        }

        fun needsServerFallback(
            localText: String,
            targetArabic: Boolean = false,
            eyeIconEnabled: Boolean = false
        ): Boolean {
            return targetArabic || eyeIconEnabled || localText.isBlank()
        }

        fun cropBitmapSafely(source: Bitmap, region: Rect?): Bitmap {
            if (region == null) return source
            val left = region.left.coerceIn(0, source.width.coerceAtLeast(1) - 1)
            val top = region.top.coerceIn(0, source.height.coerceAtLeast(1) - 1)
            val right = region.right.coerceIn(left + 1, source.width.coerceAtLeast(1))
            val bottom = region.bottom.coerceIn(top + 1, source.height.coerceAtLeast(1))
            if (left == 0 && top == 0 && right == source.width && bottom == source.height) {
                return source
            }
            return runCatching {
                Bitmap.createBitmap(source, left, top, right - left, bottom - top)
            }.getOrDefault(source)
        }
    }
}
