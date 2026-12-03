package com.example.system

import android.net.Uri
import android.util.Base64
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import okio.Buffer

object KyroCloudUrls {
    const val MEDIA_HOST = "kyrostore.firestore.media"
    const val APK_HOST = "kyrostore.firestore.apk"
    const val CHUNKED_MEDIA_PREFIX = "cm_"

    fun mediaUrl(mediaId: String): String = "https://$MEDIA_HOST/$mediaId"
    fun chunkedMediaUrl(manifestId: String): String = "https://$MEDIA_HOST/$CHUNKED_MEDIA_PREFIX$manifestId"
    fun apkUrl(manifestId: String): String = "https://$APK_HOST/$manifestId"

    fun extractMediaId(uri: Uri): String? {
        if (uri.scheme != "https" || uri.host != MEDIA_HOST) return null
        return uri.lastPathSegment?.takeIf { it.isNotBlank() }
    }

    fun extractChunkedMediaManifestId(mediaId: String): String? {
        if (!mediaId.startsWith(CHUNKED_MEDIA_PREFIX)) return null
        return mediaId.removePrefix(CHUNKED_MEDIA_PREFIX).takeIf { it.isNotBlank() }
    }

    fun extractApkManifestId(url: String): String? {
        val prefix = "https://$APK_HOST/"
        if (!url.startsWith(prefix)) return null
        return url.removePrefix(prefix).substringBefore('/').substringBefore('?').takeIf { it.isNotBlank() }
    }
}

class FirestoreMediaFetcher(
    private val mediaId: String,
    private val options: Options,
    private val firestore: FirebaseFirestore
) : Fetcher {

    override suspend fun fetch(): FetchResult {
        val chunkedManifestId = KyroCloudUrls.extractChunkedMediaManifestId(mediaId)
        if (chunkedManifestId != null) {
            return fetchChunkedMedia(chunkedManifestId)
        }

        val doc = firestore.collection("app_media").document(mediaId).get().await()
        if (!doc.exists()) {
            throw IllegalStateException("Media document not found: $mediaId")
        }
        val base64 = doc.getString("dataBase64")
            ?: throw IllegalStateException("Missing image payload in $mediaId")
        val mimeType = doc.getString("mimeType") ?: "image/webp"
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        val buffer = Buffer().write(bytes)
        return SourceResult(
            source = ImageSource(source = buffer, context = options.context),
            mimeType = mimeType,
            dataSource = DataSource.NETWORK
        )
    }

    private suspend fun fetchChunkedMedia(manifestId: String): FetchResult {
        val manifestRef = firestore.collection("apk_manifests").document(manifestId)
        val manifestSnap = manifestRef.get().await()
        if (!manifestSnap.exists()) {
            throw IllegalStateException("Chunked media manifest not found: $manifestId")
        }
        val chunkCount = (manifestSnap.getLong("chunkCount") ?: 0L).toInt()
        if (chunkCount <= 0) {
            throw IllegalStateException("Invalid chunk count in media manifest: $manifestId")
        }
        val fileName = manifestSnap.getString("fileName").orEmpty()
        val mimeType = when {
            fileName.endsWith(".png", ignoreCase = true) -> "image/png"
            fileName.endsWith(".jpg", ignoreCase = true) ||
                fileName.endsWith(".jpeg", ignoreCase = true) -> "image/jpeg"
            else -> "image/webp"
        }

        val decodedChunks = coroutineScope {
            (0 until chunkCount).map { idx ->
                async(Dispatchers.IO) {
                    val chunkDoc = manifestRef.collection("chunks")
                        .document(idx.toString())
                        .get()
                        .await()
                    if (!chunkDoc.exists()) {
                        throw IllegalStateException("Missing image chunk #$idx in $manifestId")
                    }
                    val b64 = chunkDoc.getString("dataBase64")
                        ?: throw IllegalStateException("Missing payload in image chunk #$idx")
                    Base64.decode(b64, Base64.DEFAULT)
                }
            }.awaitAll()
        }

        val buffer = Buffer()
        decodedChunks.forEach { bytes ->
            buffer.write(bytes)
        }
        return SourceResult(
            source = ImageSource(source = buffer, context = options.context),
            mimeType = mimeType,
            dataSource = DataSource.NETWORK
        )
    }

    class Factory(
        private val firestore: FirebaseFirestore
    ) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            val mediaId = KyroCloudUrls.extractMediaId(data) ?: return null
            return FirestoreMediaFetcher(mediaId, options, firestore)
        }
    }
}
