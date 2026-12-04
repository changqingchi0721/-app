package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedImageAttachment(
    val previewUri: Uri,
    val base64Jpeg: String,
    val dataUrl: String,
    val width: Int,
    val height: Int,
    val sizeKb: Int
)

/**
 * Scales picked images to longest side <= 1280px and compresses as JPEG Base64 on IO dispatcher.
 */
object ImageCompressor {
    private const val MAX_DIMENSION = 1280
    private const val JPEG_QUALITY = 85

    suspend fun compress(context: Context, uri: Uri): Result<PreparedImageAttachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                val decoded = decodeBitmap(context, uri)
                    ?: throw IllegalStateException("无法读取所选图片")

                val longest = max(decoded.width, decoded.height)
                val scaled = if (longest > MAX_DIMENSION) {
                    val ratio = MAX_DIMENSION.toFloat() / longest.toFloat()
                    val targetW = (decoded.width * ratio).roundToInt().coerceAtLeast(1)
                    val targetH = (decoded.height * ratio).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }

                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                val bytes = out.toByteArray()
                val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val result = PreparedImageAttachment(
                    previewUri = uri,
                    base64Jpeg = base64,
                    dataUrl = "data:image/jpeg;base64,$base64",
                    width = scaled.width,
                    height = scaled.height,
                    sizeKb = (bytes.size / 1024).coerceAtLeast(1)
                )
                scaled.recycle()
                result
            }
        }

    private fun decodeBitmap(context: Context, uri: Uri): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > MAX_DIMENSION) {
                    val ratio = MAX_DIMENSION.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * ratio).roundToInt().coerceAtLeast(1),
                        (info.size.height * ratio).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            var sampleSize = 1
            val longest = max(boundsOpts.outWidth, boundsOpts.outHeight)
            while (longest / sampleSize > MAX_DIMENSION * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            }
        }
    }
}
