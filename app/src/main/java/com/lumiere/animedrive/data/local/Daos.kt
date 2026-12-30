package com.lumiere.animedrive.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EpisodeFileDao {
    @Query("SELECT * FROM episode_files ORDER BY downloadedAtEpochMs DESC, anime ASC, episodeNum DESC")
    fun observeAll(): Flow<List<EpisodeFileEntity>>

    @Query(
        "SELECT * FROM episode_files " +
            "WHERE downloadedAtEpochMs >= :sinceEpochMs " +
            "ORDER BY downloadedAtEpochMs DESC, anime ASC"
    )
    fun observeLatestSince(sinceEpochMs: Long): Flow<List<EpisodeFileEntity>>

    @Query("SELECT * FROM episode_files WHERE downloadStatus = 'OFFLINE_READY' ORDER BY anime ASC, episodeNum ASC")
    fun observeOfflineFiles(): Flow<List<EpisodeFileEntity>>

    @Query("SELECT * FROM episode_files WHERE animeSlug = :animeSlug ORDER BY episodeNum ASC, resolution ASC")
    fun observeByAnime(animeSlug: String): Flow<List<EpisodeFileEntity>>

    @Query("SELECT * FROM episode_files WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): EpisodeFileEntity?

    @Query("SELECT * FROM episode_files")
    suspend fun getAllSnapshot(): List<EpisodeFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<EpisodeFileEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: EpisodeFileEntity)

    @Query(
        "UPDATE episode_files SET downloadStatus = :status, downloadedBytes = :downloadedBytes, " +
            "sizeBytes = CASE WHEN :totalBytes > 0 THEN :totalBytes ELSE sizeBytes END, " +
            "errorMessage = :errorMessage WHERE id = :id"
    )
    suspend fun updateDownloadProgress(
        id: String,
        status: String,
        downloadedBytes: Long,
        totalBytes: Long,
        errorMessage: String? = null,
    )

    @Query(
        "UPDATE episode_files SET downloadStatus = 'OFFLINE_READY', localPath = :localPath, " +
            "downloadedBytes = :finalSizeBytes, sizeBytes = CASE WHEN :finalSizeBytes > 0 THEN :finalSizeBytes ELSE sizeBytes END, " +
            "errorMessage = NULL WHERE id = :id"
    )
    suspend fun markOfflineReady(id: String, localPath: String, finalSizeBytes: Long)

    @Query(
        "UPDATE episode_files SET downloadStatus = 'ONLINE', localPath = NULL, " +
            "downloadedBytes = 0, errorMessage = NULL WHERE id = :id"
    )
    suspend fun markOnlineOnly(id: String)

    @Query("UPDATE episode_files SET driveFileId = :driveFileId WHERE id = :id")
    suspend fun updateDriveFileId(id: String, driveFileId: String)
}

@Dao
interface AnimeMetadataDao {
    @Query("SELECT * FROM anime_metadata")
    fun observeAll(): Flow<List<AnimeMetadataEntity>>

    @Query("SELECT * FROM anime_metadata")
    suspend fun getAllSnapshot(): List<AnimeMetadataEntity>

    @Query("SELECT * FROM anime_metadata WHERE animeSlug = :animeSlug LIMIT 1")
    suspend fun getBySlug(animeSlug: String): AnimeMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AnimeMetadataEntity)
}

@Dao
interface SyncStatusDao {
    @Query("SELECT * FROM sync_status WHERE id = 1 LIMIT 1")
    fun observeStatus(): Flow<SyncStatusEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(status: SyncStatusEntity)
}
