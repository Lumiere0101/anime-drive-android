package com.lumiere.animedrive

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.lumiere.animedrive.data.local.AppDatabase
import com.lumiere.animedrive.data.prefs.SettingsRepository
import com.lumiere.animedrive.data.remote.AniListApiClient
import com.lumiere.animedrive.data.remote.DriveApiClient
import com.lumiere.animedrive.data.remote.GoogleDriveAuthManager
import com.lumiere.animedrive.data.remote.JikanApiClient
import com.lumiere.animedrive.data.remote.KitsuApiClient
import com.lumiere.animedrive.data.repository.AnimeRepository
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AnimeDriveApp : Application(), ImageLoaderFactory {

    lateinit var apiHttpClient: OkHttpClient
        private set

    lateinit var downloadHttpClient: OkHttpClient
        private set

    lateinit var database: AppDatabase
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var authManager: GoogleDriveAuthManager
        private set

    lateinit var driveApiClient: DriveApiClient
        private set

    lateinit var aniListApiClient: AniListApiClient
        private set

    lateinit var kitsuApiClient: KitsuApiClient
        private set

    lateinit var jikanApiClient: JikanApiClient
        private set

    lateinit var repository: AnimeRepository
        private set

    override fun onCreate() {
        super.onCreate()

        apiHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .build()

        downloadHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        database = AppDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        authManager = GoogleDriveAuthManager(this, settingsRepository, apiHttpClient)
        driveApiClient = DriveApiClient(apiHttpClient)
        aniListApiClient = AniListApiClient(apiHttpClient)
        kitsuApiClient = KitsuApiClient(apiHttpClient)
        jikanApiClient = JikanApiClient(apiHttpClient)
        repository = AnimeRepository(
            context = this,
            database = database,
            settingsRepository = settingsRepository,
            authManager = authManager,
            driveApiClient = driveApiClient,
            aniListApiClient = aniListApiClient,
            kitsuApiClient = kitsuApiClient,
            jikanApiClient = jikanApiClient,
        )
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(apiHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "jikan_posters"))
                    .maxSizeBytes(64L * 1024L * 1024L) // 64 MB local disk cache
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(true)
            .build()
    }
}
