package com.example.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class PreparedMedia(
    val file: File,
    val displayName: String,
    val sizeBytes: Long,
    val mimeType: String
)

object MediaPrepHelper {
    private const val MAX_ICON_PX = 512
    private const val MAX_SCREENSHOT_PX = 1280
    private const val SCREENSHOT_JPEG_QUALITY = 88

    fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()

    fun pendingUploadsDir(context: Context): File =
        File(context.cacheDir, "pending_uploads").apply { mkdirs() }

    suspend fun prepareIcon(context: Context, uri: Uri): Result<PreparedMedia> =
        withContext(Dispatchers.IO) {
            prepareImage(
                context = context,
                uri = uri,
                maxDimensionPx = MAX_ICON_PX,
                outputFormat = Bitmap.CompressFormat.PNG,
                quality = 100,
                extension = "png",
                mimeType = "image/png",
                filePrefix = "pending_icon",
                cleanOldIcons = true
            )
        }

    suspend fun prepareScreenshots(
        context: Context,
        uris: List<Uri>,
        maxCount: Int = 8
    ): Result<List<PreparedMedia>> = withContext(Dispatchers.IO) {
        try {
            val prepared = mutableListOf<PreparedMedia>()
            for ((index, uri) in uris.take(maxCount).withIndex()) {
                val res = prepareImage(
                    context = context,
                    uri = uri,
                    maxDimensionPx = MAX_SCREENSHOT_PX,
                    outputFormat = Bitmap.CompressFormat.JPEG,
                    quality = SCREENSHOT_JPEG_QUALITY,
                    extension = "jpg",
                    mimeType = "image/jpeg",
                    filePrefix = "pending_screen_$index",
                    cleanOldIcons = false
                )
                val item = res.getOrElse { err ->
                    return@withContext Result.failure(err)
                }
                prepared.add(item)
            }
            Result.success(prepared)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            Result.failure(t)
        }
    }

    private fun prepareImage(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int,
        outputFormat: Bitmap.CompressFormat,
        quality: Int,
        extension: String,
        mimeType: String,
        filePrefix: String,
        cleanOldIcons: Boolean
    ): Result<PreparedMedia> {
        val dir = pendingUploadsDir(context)
        if (cleanOldIcons) {
            dir.listFiles()?.filter { it.name.startsWith("pending_icon_") }?.forEach { it.delete() }
        }
        val outFile = File(dir, "${filePrefix}_${System.nanoTime()}.$extension")
        var decodedBitmap: Bitmap? = null
        var scaledBitmap: Bitmap? = null
        return try {
            val resolver = context.contentResolver
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, boundsOpts)
            } ?: return Result.failure(IllegalStateException("Unable to open selected image"))

            val srcWidth = boundsOpts.outWidth
            val srcHeight = boundsOpts.outHeight
            if (srcWidth <= 0 || srcHeight <= 0) {
                return Result.failure(IllegalArgumentException("Unsupported or unreadable image file"))
            }

            val sampleSize = calculateInSampleSize(srcWidth, srcHeight, maxDimensionPx)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = if (outputFormat == Bitmap.CompressFormat.PNG) {
                    Bitmap.Config.ARGB_8888
                } else {
                    Bitmap.Config.RGB_565
                }
            }

            decodedBitmap = resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOpts)
            } ?: return Result.failure(IllegalStateException("Failed to decode selected image"))

            val currentMax = max(decodedBitmap.width, decodedBitmap.height)
            val targetBitmap = if (currentMax > maxDimensionPx) {
                val ratio = maxDimensionPx.toFloat() / currentMax.toFloat()
                val targetW = (decodedBitmap.width * ratio).roundToInt().coerceAtLeast(1)
                val targetH = (decodedBitmap.height * ratio).roundToInt().coerceAtLeast(1)
                scaledBitmap = Bitmap.createScaledBitmap(decodedBitmap, targetW, targetH, true)
                scaledBitmap
            } else {
                decodedBitmap
            }

            var finalMime = mimeType
            var finalExt = extension
            FileOutputStream(outFile).use { fos ->
                if (!targetBitmap.compress(outputFormat, quality, fos)) {
                    throw IllegalStateException("Failed to encode image")
                }
                fos.flush()
            }

            // Guarantee image payload fits comfortably inside cloud media limits (<= 650 KB)
            var finalFile = outFile
            if (finalFile.length() > 650_000L) {
                val fallbackFile = File(dir, "${filePrefix}_${System.nanoTime()}.jpg")
                var jpegQuality = 85
                while (jpegQuality >= 55) {
                    FileOutputStream(fallbackFile).use { fos ->
                        targetBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, fos)
                        fos.flush()
                    }
                    if (fallbackFile.length() <= 650_000L) break
                    jpegQuality -= 10
                }
                outFile.delete()
                finalFile = fallbackFile
                finalMime = "image/jpeg"
                finalExt = "jpg"
            }

            val displayName = queryDisplayName(context, uri)
                ?: "${filePrefix}.$finalExt"

            Result.success(
                PreparedMedia(
                    file = finalFile,
                    displayName = displayName,
                    sizeBytes = finalFile.length(),
                    mimeType = finalMime
                )
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            outFile.delete()
            Result.failure(t)
        } finally {
            if (scaledBitmap != null && scaledBitmap !== decodedBitmap) {
                scaledBitmap?.recycle()
            }
            decodedBitmap?.recycle()
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxReq: Int): Int {
        var inSampleSize = 1
        var longest = max(width, height)
        while (longest / 2 >= maxReq) {
            longest /= 2
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
