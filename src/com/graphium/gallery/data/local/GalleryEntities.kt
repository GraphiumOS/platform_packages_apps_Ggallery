package com.graphium.gallery.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "media_metadata")
data class MediaMetadataEntity(
    @PrimaryKey val mediaId: Long,
    val isFavorite: Boolean = false,
    val lastViewedAtMs: Long = 0L,
    val detectedTagsCsv: String = "",
    val blurScore: Float? = null,
    val perceptualHash: Long? = null,
    val faceCount: Int = 0,
    val faceGroupId: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationLabel: String? = null,
    val lastAnalyzedAtMs: Long = 0L,
    val hasExifMetadata: Boolean = false,
    val exifSummary: String? = null,
    val exifCleaned: Boolean = false,
    val preservedDateTakenMs: Long? = null
)

@Entity(tableName = "custom_albums")
data class CustomAlbumEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val coverUri: String? = null,
    val isHidden: Boolean = false
)

@Entity(
    tableName = "custom_album_media",
    primaryKeys = ["albumId", "mediaId"],
    indices = [Index(value = ["mediaId"])]
)
data class CustomAlbumMediaCrossRef(
    val albumId: Long,
    val mediaId: Long,
    val addedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "hidden_folders")
data class HiddenFolderEntity(
    @PrimaryKey val bucketId: Long,
    val bucketName: String,
    val hiddenAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "vault_media")
data class VaultMediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val encryptedFileName: String,
    val thumbnailFileName: String?,
    val originalDisplayName: String,
    val mimeType: String,
    val mediaType: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val dateTakenMs: Long,
    val addedAtMs: Long = System.currentTimeMillis(),
    val sizeBytes: Long,
    val originalRelativePath: String = "",
    val originalBucketName: String = "",
    val originalDateModifiedSec: Long = 0L,
    val originalCustomAlbumIdsCsv: String = "",
    val wasFavorite: Boolean = false
)

@Entity(tableName = "trash_items")
data class TrashItemEntity(
    @PrimaryKey val mediaId: Long,
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val bucketName: String,
    val sizeBytes: Long,
    val trashedAtMs: Long = System.currentTimeMillis(),
    val relativePath: String = "",
    val bucketId: Long = 0L,
    val originalDateTakenMs: Long = 0L,
    val originalDateModifiedSec: Long = 0L,
    val originalDateAddedSec: Long = 0L,
    val customAlbumIdsCsv: String = "",
    val wasFavorite: Boolean = false
)
