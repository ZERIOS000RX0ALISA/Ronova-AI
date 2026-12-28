package com.example.domain.collam

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class MarkupStrokeData(
    val normalizedPoints: List<Pair<Float, Float>>, // 0f..1f relative to rendered bitmap bounds
    val strokeWidthFraction: Float = 0.018f,
    val colorArgb: Int = 0x99FF3B56.toInt() // Semi-transparent HorizonFlare crimson highlighter
)

object CollamImageHelper {

    fun createAuthenticatedOkHttpClient(
        serverStore: RonovaServerStore?
    ): OkHttpClient {
        return RonovaServerClient.defaultClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .connectionSpecs(
                listOf(
                    ConnectionSpec.CLEARTEXT,
                    ConnectionSpec.MODERN_TLS,
                    ConnectionSpec.COMPATIBLE_TLS
                )
            )
            .addInterceptor { chain ->
                val original = chain.request()
                val storeState = serverStore?.state?.value
                val serverRoot = storeState?.serverBaseUrl?.let { RonovaServerClient.normalizeServerBaseUrl(it) }.orEmpty()
                val serverHttpUrl = serverRoot.toHttpUrlOrNull()
                val reqUrl = original.url.toString()
                val matchesServerHost = serverHttpUrl != null &&
                    original.url.host.equals(serverHttpUrl.host, ignoreCase = true) &&
                    original.url.port == serverHttpUrl.port
                val builder = original.newBuilder()
                // Never allow Coil/OkHttp offline cache-only directive to block local LAN image fetches
                if (original.header("Cache-Control")?.contains("only-if-cached", ignoreCase = true) == true) {
                    builder.removeHeader("Cache-Control")
                }
                if (matchesServerHost || (serverRoot.isNotEmpty() && reqUrl.startsWith(serverRoot, ignoreCase = true))) {
                    val user = RonovaServerClient.sanitizeUsername(storeState?.username.orEmpty())
                    val pin = RonovaServerClient.sanitizePin(storeState?.pin.orEmpty())
                    if (user.isNotEmpty()) builder.header(RonovaServerClient.HEADER_RONOVA_USER, user)
                    if (pin.isNotEmpty()) builder.header(RonovaServerClient.HEADER_RONOVA_PIN, pin)
                }
                chain.proceed(builder.build())
            }
            .build()
    }

    fun createAuthenticatedImageLoader(
        context: Context,
        serverStore: RonovaServerStore?
    ): ImageLoader {
        val okHttp = createAuthenticatedOkHttpClient(serverStore)

        return ImageLoader.Builder(context.applicationContext)
            .okHttpClient(okHttp)
            .networkObserverEnabled(false)
            .respectCacheHeaders(false)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .crossfade(true)
            .build()
    }

    fun buildImageRequest(
        context: Context,
        imageUrl: String,
        retryNonce: Int = 0
    ): ImageRequest {
        val isReload = retryNonce > 0
        return ImageRequest.Builder(context)
            .data(imageUrl)
            .networkCachePolicy(CachePolicy.ENABLED)
            .apply {
                if (isReload) {
                    memoryCachePolicy(CachePolicy.DISABLED)
                    diskCachePolicy(CachePolicy.DISABLED)
                    setParameter("retry", retryNonce, memoryCacheKey = null)
                } else {
                    memoryCachePolicy(CachePolicy.ENABLED)
                    diskCachePolicy(CachePolicy.ENABLED)
                }
            }
            .crossfade(true)
            .build()
    }

    suspend fun saveImageToMediaStoreGallery(
        context: Context,
        bytes: ByteArray,
        fileNameStem: String = "ronova_studio"
    ): Result<String> = withContext(Dispatchers.IO) {
        val safeStem = fileNameStem.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "ronova_studio" }
        val fileName = "${safeStem}_${System.currentTimeMillis()}.png"
        val resolver = context.contentResolver
        try {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/Ronova Studio"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(collection, values)
                ?: return@withContext Result.failure(IOException("Unable to create MediaStore entry."))

            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext Result.failure(IOException("Unable to open gallery output stream."))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            }
            Result.success(fileName)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun prepareShareImageIntent(
        context: Context,
        bytes: ByteArray,
        fileNameStem: String = "ronova_studio"
    ): Result<Intent> = withContext(Dispatchers.IO) {
        try {
            val shareDir = File(context.cacheDir, "studio_share").apply { mkdirs() }
            val safeStem = fileNameStem.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "ronova_studio" }
            val targetFile = File(shareDir, "${safeStem}_${System.currentTimeMillis()}.png")
            targetFile.writeBytes(bytes)
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetFile
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Share Studio Image").apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Result.success(chooser)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun compositeMarkupOntoImageBytes(
        sourceImageBytes: ByteArray,
        strokes: List<MarkupStrokeData>
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val decoded = BitmapFactory.decodeByteArray(sourceImageBytes, 0, sourceImageBytes.size)
                ?: return@withContext Result.failure(IOException("Unable to decode image for markup."))
            val mutable = decoded.copy(Bitmap.Config.ARGB_8888, true)
            if (mutable !== decoded) {
                decoded.recycle()
            }
            val canvas = Canvas(mutable)
            val w = mutable.width.toFloat()
            val h = mutable.height.toFloat()
            val minDim = minOf(w, h).coerceAtLeast(1f)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }

            for (stroke in strokes) {
                if (stroke.normalizedPoints.isEmpty()) continue
                paint.color = stroke.colorArgb
                paint.strokeWidth = (minDim * stroke.strokeWidthFraction).coerceAtLeast(6f)
                if (stroke.normalizedPoints.size == 1) {
                    val (nx, ny) = stroke.normalizedPoints[0]
                    canvas.drawPoint(nx * w, ny * h, paint)
                } else {
                    val path = Path()
                    val first = stroke.normalizedPoints[0]
                    path.moveTo(first.first * w, first.second * h)
                    for (i in 1 until stroke.normalizedPoints.size) {
                        val pt = stroke.normalizedPoints[i]
                        path.lineTo(pt.first * w, pt.second * h)
                    }
                    canvas.drawPath(path, paint)
                }
            }

            val out = ByteArrayOutputStream()
            mutable.compress(Bitmap.CompressFormat.PNG, 95, out)
            mutable.recycle()
            Result.success(out.toByteArray())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
