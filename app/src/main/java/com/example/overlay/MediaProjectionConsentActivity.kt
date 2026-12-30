package com.example.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import com.example.domain.overlay.MediaProjectionConsentHolder

/**
 * Translucent one-shot Activity launched when Screen Capture needs runtime MediaProjection
 * approval from the user (e.g. Android < 11 or when Accessibility Service is disabled).
 */
class MediaProjectionConsentActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val intent = mgr?.createScreenCaptureIntent()
        if (intent == null) {
            MediaProjectionConsentHolder.setConsentResult(RESULT_CANCELED, null)
            finish()
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_MEDIA_PROJECTION)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_MEDIA_PROJECTION) {
            MediaProjectionConsentHolder.setConsentResult(resultCode, data)
            finish()
        }
    }

    companion object {
        private const val REQUEST_MEDIA_PROJECTION = 3092
    }
}
