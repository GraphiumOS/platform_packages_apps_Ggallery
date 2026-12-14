package com.graphium.gallery.data.model

import android.net.Uri

enum class MediaType {
    IMAGE,
    VIDEO,
    GIF,
    RAW
}

enum class SmartCategory(val displayName: String) {
    CAMERA("Camera"),
    SCREENSHOTS("Screenshots"),
    DOWNLOADS("Downloads"),
    SCREEN_RECORDINGS("Screen Recordings"),
    GIFS("GIFs"),
    RAW_PHOTOS("RAW"),
    VIDEOS("Videos"),
    OTHER("Other")
}

data class MediaItem(
    val id: Long,
    val contentUri: Uri,
    val displayName: String,
    val mimeType: String,
    val mediaType: MediaType,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long = 0L,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val dateTakenMs: Long,
    val bucketId: Long,
    val bucketName: String,
    val relativePath: String,
    val orientation: Int = 0,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val locationLabel: String? = null,
    val isFavorite: Boolean = false,
    val isTrashed: Boolean = false,
    val isHidden: Boolean = false,
    val lastViewedAtMs: Long = 0L,
    val category: SmartCategory = SmartCategory.OTHER,
    val detectedTags: List<String> = emptyList(),
    val blurScore: Float? = null,
    val perceptualHash: Long? = null,
    val faceCount: Int = 0,
    val faceGroupId: String? = null,
    val hasExifMetadata: Boolean = false,
    val exifSummary: String? = null,
    val exifCleaned: Boolean = false
) {
    val effectiveTimestampMs: Long
        get() = when {
            dateTakenMs > 0L -> dateTakenMs
            dateModifiedSec > 0L -> dateModifiedSec * 1000L
            else -> dateAddedSec * 1000L
        }

    val isVideo: Boolean get() = mediaType == MediaType.VIDEO
    val isBlurry: Boolean get() = blurScore != null && blurScore < 42f && !isVideo
}

data class Album(
    val id: String,
    val name: String,
    val coverUri: Uri?,
    val itemCount: Int,
    val totalSizeBytes: Long,
    val bucketId: Long? = null,
    val customAlbumId: Long? = null,
    val smartCategory: SmartCategory? = null,
    val isCustom: Boolean = false,
    val isHidden: Boolean = false,
    val isSmartCategory: Boolean = false,
    val lastModifiedMs: Long = 0L
)

data class MemoryHighlight(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverUri: Uri,
    val itemIds: List<Long>,
    val dateLabel: String
)

data class ExifMetadata(
    val fileName: String,
    val mimeType: String,
    val path: String,
    val fileSizeFormatted: String,
    val dimensions: String,
    val dateTaken: String,
    val cameraMakeModel: String?,
    val aperture: String?,
    val exposureTime: String?,
    val iso: String?,
    val focalLength: String?,
    val orientation: String?,
    val latitude: Double?,
    val longitude: Double?,
    val durationFormatted: String?
)

data class DuplicateGroup(
    val id: String,
    val items: List<MediaItem>,
    val similarityPercent: Int,
    val potentialSavingsBytes: Long
)

data class FaceCluster(
    val id: String,
    val label: String,
    val representativeUri: Uri,
    val itemIds: List<Long>,
    val count: Int
)

data class AlbumSuggestion(
    val id: String,
    val suggestedTitle: String,
    val reason: String,
    val coverUri: Uri,
    val itemIds: List<Long>
)

data class DynamicIslandTask(
    val title: String,
    val subtitle: String = "",
    val progress: Float? = null,
    val isComplete: Boolean = false
)

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED("AMOLED Black")
}

enum class LayoutMode(val label: String) {
    GRID("Grid"),
    TIMELINE("Timeline"),
    LIST("List")
}

enum class TimelineGroupBy(val label: String) {
    DAY("Day"),
    MONTH("Month"),
    YEAR("Year")
}

enum class SearchMediaFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    SCREENSHOTS("Screenshots"),
    FAVORITES("Favorites"),
    GIFS_RAW("GIF & RAW")
}

enum class SearchSortOrder(val label: String) {
    NEWEST_FIRST("Newest"),
    OLDEST_FIRST("Oldest"),
    LARGEST_FIRST("Largest"),
    SMALLEST_FIRST("Smallest"),
    NAME_ASC("Name A–Z"),
    NAME_DESC("Name Z–A")
}

enum class ExifRemovalMode(val label: String) {
    MANUAL("Manual"),
    AUTO("Auto"),
    SCHEDULED("Scheduled")
}

enum class ExifScheduleInterval(val label: String, val intervalMs: Long) {
    DAILY("Daily", 86_400_000L),
    EVERY_3_DAYS("Every 3 Days", 259_200_000L),
    WEEKLY("Weekly", 604_800_000L)
}

data class GalleryPreferences(
    val themeMode: ThemeMode = ThemeMode.AMOLED,
    val useDynamicColor: Boolean = true,
    val gridColumns: Int = 4,
    val layoutMode: LayoutMode = LayoutMode.GRID,
    val groupBy: TimelineGroupBy = TimelineGroupBy.DAY,
    val showHiddenAlbums: Boolean = false,
    val onDeviceAiEnabled: Boolean = true,
    val faceGroupingEnabled: Boolean = true,
    val exifRemovalMode: ExifRemovalMode = ExifRemovalMode.MANUAL,
    val exifScheduleInterval: ExifScheduleInterval = ExifScheduleInterval.DAILY,
    val lastExifCleanupMs: Long = 0L
)

data class VaultMediaItem(
    val id: Long,
    val encryptedFileName: String,
    val thumbnailFileName: String?,
    val originalDisplayName: String,
    val mimeType: String,
    val mediaType: MediaType,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val dateTakenMs: Long,
    val addedAtMs: Long,
    val sizeBytes: Long,
    val originalRelativePath: String = "",
    val originalBucketName: String = "",
    val originalDateModifiedSec: Long = 0L,
    val originalCustomAlbumIdsCsv: String = "",
    val wasFavorite: Boolean = false
)
