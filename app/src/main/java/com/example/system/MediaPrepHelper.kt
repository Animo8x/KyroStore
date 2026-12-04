package com.example.system

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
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
    private const val MAX_ICON_PX = 256
    private const val ICON_WEBP_QUALITY = 85
    private const val MAX_SCREENSHOT_PX = 1080
    private const val SCREENSHOT_WEBP_QUALITY = 80
    private const val MAX_CLOUD_IMAGE_BYTES = 650_000L

    @Suppress("DEPRECATION")
    private fun webpCompressFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }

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
                outputFormat = webpCompressFormat(),
                quality = ICON_WEBP_QUALITY,
                extension = "webp",
                mimeType = "image/webp",
                filePrefix = "pending_icon",
                cleanOldIcons = true,
                preferArgb8888 = true
            )
        }

    fun extractAppIconFromApk(
        context: Context,
        apkPath: String,
        appLabelHint: String
    ): PreparedMedia? {
        val dir = pendingUploadsDir(context)
        dir.listFiles()?.filter { it.name.startsWith("pending_apk_icon_") }?.forEach { it.delete() }

        val pm = context.packageManager
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkPath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_META_DATA.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_META_DATA)
            }
        }.getOrNull() ?: return null

        val appInfo = pkgInfo.applicationInfo ?: return null
        if (appInfo.icon == 0) return null
        appInfo.sourceDir = apkPath
        appInfo.publicSourceDir = apkPath

        val drawable = runCatching { appInfo.loadIcon(pm) }.getOrNull() ?: return null
        val bitmap = Bitmap.createBitmap(MAX_ICON_PX, MAX_ICON_PX, Bitmap.Config.ARGB_8888)
        val outFile = File(dir, "pending_apk_icon_${System.nanoTime()}.webp")
        return try {
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)

            FileOutputStream(outFile).use { fos ->
                if (!bitmap.compress(webpCompressFormat(), ICON_WEBP_QUALITY, fos)) {
                    throw IllegalStateException("Failed to encode extracted icon")
                }
                fos.flush()
            }
            if (outFile.length() <= 0L) {
                outFile.delete()
                return null
            }
            val safeName = appLabelHint
                .trim()
                .replace(Regex("[^\\p{L}\\p{N}_-]+"), "_")
                .trim('_')
                .ifBlank { "app" }
            PreparedMedia(
                file = outFile,
                displayName = "${safeName}_icon.webp",
                sizeBytes = outFile.length(),
                mimeType = "image/webp"
            )
        } catch (_: Throwable) {
            outFile.delete()
            null
        } finally {
            bitmap.recycle()
        }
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
                    outputFormat = webpCompressFormat(),
                    quality = SCREENSHOT_WEBP_QUALITY,
                    extension = "webp",
                    mimeType = "image/webp",
                    filePrefix = "pending_screen_$index",
                    cleanOldIcons = false,
                    preferArgb8888 = false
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

    private fun decodeScaledBitmap(context: Context, uri: Uri, maxDimensionPx: Int, preferArgb8888: Boolean): Bitmap {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(resolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val srcW = info.size.width
                    val srcH = info.size.height
                    val longest = max(srcW, srcH)
                    if (longest > maxDimensionPx && longest > 0) {
                        val ratio = maxDimensionPx.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (srcW * ratio).roundToInt().coerceAtLeast(1),
                            (srcH * ratio).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, boundsOpts)
        } ?: throw IllegalStateException("Unable to open selected image")

        val srcWidth = boundsOpts.outWidth
        val srcHeight = boundsOpts.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) {
            throw IllegalArgumentException("Unsupported or unreadable image file")
        }

        val sampleSize = calculateInSampleSize(srcWidth, srcHeight, maxDimensionPx)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = if (preferArgb8888) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        }

        val rawBitmap = resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, decodeOpts)
        } ?: throw IllegalStateException("Failed to decode selected image")

        val currentMax = max(rawBitmap.width, rawBitmap.height)
        return if (currentMax > maxDimensionPx) {
            val ratio = maxDimensionPx.toFloat() / currentMax.toFloat()
            val targetW = (rawBitmap.width * ratio).roundToInt().coerceAtLeast(1)
            val targetH = (rawBitmap.height * ratio).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
            if (scaled !== rawBitmap) rawBitmap.recycle()
            scaled
        } else {
            rawBitmap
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
        cleanOldIcons: Boolean,
        preferArgb8888: Boolean
    ): Result<PreparedMedia> {
        val dir = pendingUploadsDir(context)
        if (cleanOldIcons) {
            dir.listFiles()?.filter { it.name.startsWith("pending_icon_") }?.forEach { it.delete() }
        }
        val outFile = File(dir, "${filePrefix}_${System.nanoTime()}.$extension")
        var workingBitmap: Bitmap? = null
        return try {
            workingBitmap = decodeScaledBitmap(
                context = context,
                uri = uri,
                maxDimensionPx = maxDimensionPx,
                preferArgb8888 = preferArgb8888
            )

            var finalMime = mimeType
            var finalExt = extension
            FileOutputStream(outFile).use { fos ->
                if (!workingBitmap.compress(outputFormat, quality, fos)) {
                    throw IllegalStateException("Failed to encode image")
                }
                fos.flush()
            }

            // Guarantee image payload fits comfortably inside cloud media limits (<= 650 KB)
            var finalFile = outFile
            if (finalFile.length() > MAX_CLOUD_IMAGE_BYTES) {
                val fallbackFile = File(dir, "${filePrefix}_${System.nanoTime()}.jpg")
                var jpegQuality = 85
                var compressedOk = false
                while (jpegQuality >= 45) {
                    FileOutputStream(fallbackFile).use { fos ->
                        workingBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, fos)
                        fos.flush()
                    }
                    if (fallbackFile.length() <= MAX_CLOUD_IMAGE_BYTES) {
                        compressedOk = true
                        break
                    }
                    jpegQuality -= 10
                }

                // If still oversized, progressively reduce dimensions
                var scaleAttempt = 0
                while (!compressedOk && scaleAttempt < 4) {
                    scaleAttempt++
                    val nextW = (workingBitmap!!.width * 0.75f).roundToInt().coerceAtLeast(64)
                    val nextH = (workingBitmap.height * 0.75f).roundToInt().coerceAtLeast(64)
                    val smaller = Bitmap.createScaledBitmap(workingBitmap, nextW, nextH, true)
                    if (smaller !== workingBitmap) workingBitmap.recycle()
                    workingBitmap = smaller
                    FileOutputStream(fallbackFile).use { fos ->
                        workingBitmap.compress(Bitmap.CompressFormat.JPEG, 70, fos)
                        fos.flush()
                    }
                    if (fallbackFile.length() <= MAX_CLOUD_IMAGE_BYTES) {
                        compressedOk = true
                        break
                    }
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
            workingBitmap?.recycle()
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
