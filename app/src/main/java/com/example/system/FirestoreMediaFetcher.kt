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
import kotlinx.coroutines.tasks.await
import okio.Buffer

object KyroCloudUrls {
    const val MEDIA_HOST = "kyrostore.firestore.media"
    const val APK_HOST = "kyrostore.firestore.apk"

    fun mediaUrl(mediaId: String): String = "https://$MEDIA_HOST/$mediaId"
    fun apkUrl(manifestId: String): String = "https://$APK_HOST/$manifestId"

    fun extractMediaId(uri: Uri): String? {
        if (uri.scheme != "https" || uri.host != MEDIA_HOST) return null
        return uri.lastPathSegment?.takeIf { it.isNotBlank() }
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
        val doc = firestore.collection("app_media").document(mediaId).get().await()
        if (!doc.exists()) {
            throw IllegalStateException("Media document not found: $mediaId")
        }
        val base64 = doc.getString("dataBase64")
            ?: throw IllegalStateException("Missing image payload in $mediaId")
        val mimeType = doc.getString("mimeType") ?: "image/png"
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        val buffer = Buffer().write(bytes)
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
