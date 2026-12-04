package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.example.data.local.DownloadDatabase
import com.example.data.repository.PublisherRepository
import com.example.data.repository.StoreRepository
import com.example.download.ApkDownloadService
import com.example.download.DownloadController
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.system.ConnectivityObserver
import com.example.system.FirestoreMediaFetcher
import com.example.ui.theme.ThemePreferences
import com.example.upload.ApkUploadService
import com.example.upload.UploadController
import com.google.firebase.firestore.FirebaseFirestore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class KyroContainer(context: Context) {
    private val appContext = context.applicationContext

    val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance(appContext.getString(R.string.firestore_database_id))
    }

    val downloadHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val req = if (original.header("User-Agent") == null) {
                    original.newBuilder()
                        .header(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                        )
                        .build()
                } else {
                    original
                }
                chain.proceed(req)
            }
            .build()
    }

    val downloadDatabase: DownloadDatabase by lazy {
        Room.databaseBuilder(
            appContext,
            DownloadDatabase::class.java,
            "kyrostore_downloads.db"
        )
            .addMigrations(
                DownloadDatabase.MIGRATION_1_2,
                DownloadDatabase.MIGRATION_2_3,
                DownloadDatabase.MIGRATION_3_4
            )
            .build()
    }

    val themePreferences: ThemePreferences by lazy {
        ThemePreferences(appContext)
    }

    val connectivityObserver: ConnectivityObserver by lazy {
        ConnectivityObserver(appContext)
    }

    val storeRepository: StoreRepository by lazy {
        StoreRepository(firestore)
    }

    val publisherRepository: PublisherRepository by lazy {
        PublisherRepository(firestore, downloadHttpClient, appContext)
    }

    val downloadController: DownloadController by lazy {
        DownloadController(appContext, downloadDatabase.downloadDao())
    }

    val uploadController: UploadController by lazy {
        UploadController(appContext, downloadDatabase.uploadDao())
    }
}

class KyroStoreApp : Application(), ImageLoaderFactory {
    val container: KyroContainer by lazy { KyroContainer(this) }

    override fun onCreate() {
        super.onCreate()
        ApkDownloadService.ensureChannel(this)
        ApkUploadService.ensureChannel(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(container.downloadHttpClient)
            .components {
                add(FirestoreMediaFetcher.Factory(container.firestore))
            }
            .crossfade(true)
            .build()
}
