package com.graphium.gallery.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface GalleryDao {

    // --- Media Metadata ---
    @Query("SELECT * FROM media_metadata")
    fun observeAllMetadata(): Flow<List<MediaMetadataEntity>>

    @Query("SELECT * FROM media_metadata WHERE mediaId = :mediaId")
    suspend fun getMetadata(mediaId: Long): MediaMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetadata(entity: MediaMetadataEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetadataAll(entities: List<MediaMetadataEntity>)

    @Query("UPDATE media_metadata SET isFavorite = :isFavorite WHERE mediaId = :mediaId")
    suspend fun setFavorite(mediaId: Long, isFavorite: Boolean)

    @Query("UPDATE media_metadata SET lastViewedAtMs = :timestamp WHERE mediaId = :mediaId")
    suspend fun markViewed(mediaId: Long, timestamp: Long)

    @Query("UPDATE media_metadata SET exifCleaned = 1, hasExifMetadata = 0 WHERE mediaId = :mediaId")
    suspend fun markExifCleaned(mediaId: Long)

    @Query("SELECT * FROM media_metadata WHERE hasExifMetadata = 1 AND exifCleaned = 0")
    suspend fun getUncleanedExifMetadata(): List<MediaMetadataEntity>

    // --- Custom Albums ---
    @Query("SELECT * FROM custom_albums ORDER BY createdAtMs DESC")
    fun observeCustomAlbums(): Flow<List<CustomAlbumEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCustomAlbum(album: CustomAlbumEntity): Long

    @Query("UPDATE custom_albums SET name = :name WHERE id = :albumId")
    suspend fun renameCustomAlbum(albumId: Long, name: String)

    @Query("UPDATE custom_albums SET isHidden = :isHidden WHERE id = :albumId")
    suspend fun setCustomAlbumHidden(albumId: Long, isHidden: Boolean)

    @Query("DELETE FROM custom_albums WHERE id = :albumId")
    suspend fun deleteCustomAlbum(albumId: Long)

    @Query("DELETE FROM custom_album_media WHERE albumId = :albumId")
    suspend fun clearCustomAlbumMedia(albumId: Long)

    @Query("SELECT id FROM custom_albums")
    suspend fun getAllCustomAlbumIds(): List<Long>

    // --- Custom Album Media Cross Refs ---
    @Query("SELECT * FROM custom_album_media")
    fun observeAllAlbumCrossRefs(): Flow<List<CustomAlbumMediaCrossRef>>

    @Query("SELECT albumId FROM custom_album_media WHERE mediaId = :mediaId")
    suspend fun getAlbumIdsForMedia(mediaId: Long): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMediaToAlbum(refs: List<CustomAlbumMediaCrossRef>)

    @Query("DELETE FROM custom_album_media WHERE albumId = :albumId AND mediaId IN (:mediaIds)")
    suspend fun removeMediaFromAlbum(albumId: Long, mediaIds: List<Long>)

    // --- Hidden Folders ---
    @Query("SELECT * FROM hidden_folders")
    fun observeHiddenFolders(): Flow<List<HiddenFolderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun hideFolder(entity: HiddenFolderEntity)

    @Query("DELETE FROM hidden_folders WHERE bucketId = :bucketId")
    suspend fun unhideFolder(bucketId: Long)

    // --- Private Encrypted Vault ---
    @Query("SELECT * FROM vault_media ORDER BY addedAtMs DESC")
    fun observeVaultMedia(): Flow<List<VaultMediaEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVaultMedia(entity: VaultMediaEntity): Long

    @Query("DELETE FROM vault_media WHERE id = :id")
    suspend fun deleteVaultMedia(id: Long)

    // --- Local Trash / Recycle Bin ---
    @Query("SELECT * FROM trash_items ORDER BY trashedAtMs DESC")
    fun observeTrashItems(): Flow<List<TrashItemEntity>>

    @Query("SELECT * FROM trash_items WHERE mediaId IN (:mediaIds)")
    suspend fun getTrashItemsByIds(mediaIds: List<Long>): List<TrashItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrashItems(items: List<TrashItemEntity>)

    @Query("DELETE FROM trash_items WHERE mediaId IN (:mediaIds)")
    suspend fun removeTrashItems(mediaIds: List<Long>)

    @Query("DELETE FROM trash_items")
    suspend fun emptyTrash()
}
