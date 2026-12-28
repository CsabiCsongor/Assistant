package hu.zseton.assistant.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Loads and compresses camera/gallery images into compact base64 JPEG data URLs
 * suitable for fast vision analysis.
 */
object ImageUtils {
    suspend fun uriToBase64DataUrl(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 1600,
        jpegQuality: Int = 88
    ): String? = withContext(Dispatchers.IO) {
        try {
            // 1. Probe dimensions without decoding full bitmap into RAM
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            var sampleSize = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sampleSize > maxDimensionPx * 2) {
                sampleSize *= 2
            }

            // 2. Decode downsampled bitmap
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return@withContext null

            // 3. Resize precisely to maxDimensionPx
            val w = decoded.width
            val h = decoded.height
            val scale = maxDimensionPx.toFloat() / max(w, h).toFloat()
            val finalBitmap = if (scale < 1f) {
                val targetW = (w * scale).roundToInt().coerceAtLeast(1)
                val targetH = (h * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val baos = ByteArrayOutputStream()
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
            finalBitmap.recycle()

            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$b64"
        } catch (_: Exception) {
            null
        }
    }
}
