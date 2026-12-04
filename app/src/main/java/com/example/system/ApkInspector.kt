package com.example.system

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class InspectedApk(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Long,
    val sizeBytes: Long,
    val sha256: String,
    val appLabel: String,
    val fileName: String,
    val cachedFilePath: String = "",
    val extractedIconPath: String = "",
    val extractedIconMime: String = "image/webp",
    val extractedIconSizeBytes: Long = 0L
)

object ApkInspector {
    private const val MAX_APK_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB limit matching rules
    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    fun isValidPackageName(pkg: String): Boolean =
        pkg.length in 3..150 && PACKAGE_REGEX.matches(pkg)

    fun normalizeHttpsUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("https://", ignoreCase = true)) {
            "https://" + trimmed.substring(8)
        } else {
            trimmed
        }
    }

    fun isValidHttpsUrl(url: String): Boolean {
        val normalized = normalizeHttpsUrl(url)
        return normalized.startsWith("https://") &&
            normalized.length in 10..2048 &&
            !normalized.any { it.isWhitespace() }
    }

    fun buildSearchKeywords(appName: String, developerName: String, description: String, packageName: String): List<String> {
        val raw = "$appName $developerName $packageName $description"
        return raw.lowercase()
            .split(Regex("[^\\p{L}\\p{N}_]+"))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
            .take(40)
    }

    suspend fun inspectUri(context: Context, uri: Uri, displayName: String?): Result<InspectedApk> =
        withContext(Dispatchers.IO) {
            val uploadDir = MediaPrepHelper.pendingUploadsDir(context)
            val tempFile = File(uploadDir, "pending_apk_${System.currentTimeMillis()}.apk")
            var succeeded = false
            try {
                // Clean any older cached APKs before copying the newly selected file
                uploadDir.listFiles()
                    ?.filter { it.name.startsWith("pending_apk_") && it.absolutePath != tempFile.absolutePath }
                    ?.forEach { it.delete() }

                val resolver = context.contentResolver
                val digest = MessageDigest.getInstance("SHA-256")
                var totalBytes = 0L

                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_APK_BYTES) {
                                return@withContext Result.failure(IllegalArgumentException("APK exceeds maximum size limit"))
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                        }
                        output.flush()
                    }
                } ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file"))

                if (totalBytes < 100) {
                    return@withContext Result.failure(IllegalArgumentException("File is too small to be a valid APK"))
                }

                // 1. Magic byte check (PK\x03\x04 ZIP header — do not trust file extension alone)
                val header = ByteArray(4)
                val headerRead = tempFile.inputStream().use { it.read(header) }
                val isZipMagic = headerRead == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
                if (!isZipMagic) {
                    return@withContext Result.failure(IllegalArgumentException("Invalid APK signature (not a ZIP/APK archive)"))
                }

                // 2. Verify AndroidManifest.xml exists inside the archive
                var hasManifest = false
                ZipInputStream(tempFile.inputStream().buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (entry.name == "AndroidManifest.xml") {
                            hasManifest = true
                            break
                        }
                        entry = zis.nextEntry
                    }
                }
                if (!hasManifest) {
                    return@withContext Result.failure(IllegalArgumentException("Archive does not contain AndroidManifest.xml"))
                }

                // 3. Parse real PackageInfo via Android PackageManager
                val pm = context.packageManager
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(
                        tempFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_META_DATA.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(tempFile.absolutePath, PackageManager.GET_META_DATA)
                } ?: return@withContext Result.failure(IllegalArgumentException("Failed to parse Android package metadata"))

                val appInfo = pkgInfo.applicationInfo
                appInfo?.sourceDir = tempFile.absolutePath
                appInfo?.publicSourceDir = tempFile.absolutePath

                val packageName = pkgInfo.packageName ?: ""
                if (!isValidPackageName(packageName)) {
                    return@withContext Result.failure(IllegalArgumentException("Invalid packageName in APK: $packageName"))
                }
                val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo).coerceAtLeast(1L)
                val versionName = pkgInfo.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
                val minSdk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    (appInfo?.minSdkVersion ?: 24).toLong().coerceIn(21L, 36L)
                } else {
                    24L
                }
                val label = runCatching { appInfo?.loadLabel(pm)?.toString()?.trim().orEmpty() }.getOrDefault("")
                val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
                val extractedIcon = MediaPrepHelper.extractAppIconFromApk(
                    context = context,
                    apkPath = tempFile.absolutePath,
                    appLabelHint = label.ifBlank { packageName }
                )

                succeeded = true
                Result.success(
                    InspectedApk(
                        packageName = packageName,
                        versionName = versionName,
                        versionCode = versionCode,
                        minSdk = minSdk,
                        sizeBytes = totalBytes,
                        sha256 = sha256Hex,
                        appLabel = label,
                        fileName = displayName ?: "$packageName.apk",
                        cachedFilePath = tempFile.absolutePath,
                        extractedIconPath = extractedIcon?.file?.absolutePath.orEmpty(),
                        extractedIconMime = extractedIcon?.mimeType ?: "image/webp",
                        extractedIconSizeBytes = extractedIcon?.sizeBytes ?: 0L
                    )
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Result.failure(t)
            } finally {
                if (!succeeded) {
                    tempFile.delete()
                }
            }
        }
}
