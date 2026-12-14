package com.graphium.gallery.data.repository

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.graphium.gallery.data.model.ExifMetadata
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MediaType
import com.graphium.gallery.data.model.SmartCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaStoreRepository(private val context: Context) {

    private val resolver: ContentResolver = context.contentResolver

    fun observeMediaStoreChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        resolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose {
            resolver.unregisterContentObserver(observer)
        }
    }

    suspend fun loadAllMedia(): List<MediaItem> = withContext(Dispatchers.IO) {
        val items = ArrayList<MediaItem>(256)
        items.addAll(queryImages())
        items.addAll(queryVideos())
        items.sortByDescending { it.effectiveTimestampMs }
        items
    }

    private fun queryImages(): List<MediaItem> {
        val list = ArrayList<MediaItem>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.MIME_TYPE)
            add(MediaStore.Images.Media.SIZE)
            add(MediaStore.Images.Media.WIDTH)
            add(MediaStore.Images.Media.HEIGHT)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.DATE_TAKEN)
            add(MediaStore.Images.Media.BUCKET_ID)
            add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            add(MediaStore.Images.Media.ORIENTATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Images.Media.IS_FAVORITE)
                add(MediaStore.Images.Media.IS_TRASHED)
            }
        }.toTypedArray()

        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "${MediaStore.Images.Media.IS_TRASHED} = 0"
        } else {
            null
        }

        runCatching {
            resolver.query(
                collection,
                projection,
                selection,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val widthCol = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
                val addedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val bucketIdCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val orientCol = cursor.getColumnIndex(MediaStore.Images.Media.ORIENTATION)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else -1
                val favCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_FAVORITE)
                } else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else "IMG_$id"
                    val mimeType = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else "image/jpeg"
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    if (size <= 0L) continue
                    val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                    val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                    val dateAdded = if (addedCol >= 0) cursor.getLong(addedCol) else 0L
                    val dateMod = if (modCol >= 0) cursor.getLong(modCol) else 0L
                    val dateTaken = if (takenCol >= 0) cursor.getLong(takenCol) else 0L
                    val bucketId = if (bucketIdCol >= 0) cursor.getLong(bucketIdCol) else 0L
                    val bucketName = (if (bucketNameCol >= 0) cursor.getString(bucketNameCol) else null) ?: "Device"
                    val orientation = if (orientCol >= 0) cursor.getInt(orientCol) else 0
                    val relPath = (if (relPathCol >= 0) cursor.getString(relPathCol) else null).orEmpty()
                    val isFav = favCol >= 0 && cursor.getInt(favCol) == 1

                    val mediaType = classifyImageType(displayName, mimeType)
                    val category = classifyCategory(bucketName, relPath, displayName, mediaType)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

                    list.add(
                        MediaItem(
                            id = id,
                            contentUri = uri,
                            displayName = displayName,
                            mimeType = mimeType,
                            mediaType = mediaType,
                            sizeBytes = size,
                            width = width,
                            height = height,
                            durationMs = 0L,
                            dateAddedSec = dateAdded,
                            dateModifiedSec = dateMod,
                            dateTakenMs = dateTaken,
                            bucketId = bucketId,
                            bucketName = bucketName,
                            relativePath = relPath,
                            orientation = orientation,
                            isFavorite = isFav,
                            category = category
                        )
                    )
                }
            }
        }
        return list
    }

    private fun queryVideos(): List<MediaItem> {
        val list = ArrayList<MediaItem>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val projection = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.DISPLAY_NAME)
            add(MediaStore.Video.Media.MIME_TYPE)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT)
            add(MediaStore.Video.Media.DURATION)
            add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DATE_MODIFIED)
            add(MediaStore.Video.Media.DATE_TAKEN)
            add(MediaStore.Video.Media.BUCKET_ID)
            add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Video.Media.RELATIVE_PATH)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(MediaStore.Video.Media.IS_FAVORITE)
                add(MediaStore.Video.Media.IS_TRASHED)
            }
        }.toTypedArray()

        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            "${MediaStore.Video.Media.IS_TRASHED} = 0"
        } else {
            null
        }

        runCatching {
            resolver.query(
                collection,
                projection,
                selection,
                null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                val addedCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                val modCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
                val takenCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_TAKEN)
                val bucketIdCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else -1
                val favCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    cursor.getColumnIndex(MediaStore.Video.Media.IS_FAVORITE)
                } else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else "VID_$id"
                    val mimeType = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else "video/mp4"
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    if (size <= 0L) continue
                    val width = if (widthCol >= 0) cursor.getInt(widthCol) else 0
                    val height = if (heightCol >= 0) cursor.getInt(heightCol) else 0
                    val duration = if (durCol >= 0) cursor.getLong(durCol) else 0L
                    val dateAdded = if (addedCol >= 0) cursor.getLong(addedCol) else 0L
                    val dateMod = if (modCol >= 0) cursor.getLong(modCol) else 0L
                    val dateTaken = if (takenCol >= 0) cursor.getLong(takenCol) else 0L
                    val bucketId = if (bucketIdCol >= 0) cursor.getLong(bucketIdCol) else 0L
                    val bucketName = (if (bucketNameCol >= 0) cursor.getString(bucketNameCol) else null) ?: "Videos"
                    val relPath = (if (relPathCol >= 0) cursor.getString(relPathCol) else null).orEmpty()
                    val isFav = favCol >= 0 && cursor.getInt(favCol) == 1

                    val category = classifyCategory(bucketName, relPath, displayName, MediaType.VIDEO)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)

                    list.add(
                        MediaItem(
                            id = id,
                            contentUri = uri,
                            displayName = displayName,
                            mimeType = mimeType,
                            mediaType = MediaType.VIDEO,
                            sizeBytes = size,
                            width = width,
                            height = height,
                            durationMs = duration,
                            dateAddedSec = dateAdded,
                            dateModifiedSec = dateMod,
                            dateTakenMs = dateTaken,
                            bucketId = bucketId,
                            bucketName = bucketName,
                            relativePath = relPath,
                            isFavorite = isFav,
                            category = category
                        )
                    )
                }
            }
        }
        return list
    }

    private fun classifyImageType(displayName: String, mimeType: String): MediaType {
        val lowerName = displayName.lowercase(Locale.ROOT)
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        return when {
            lowerMime.contains("gif") || lowerName.endsWith(".gif") -> MediaType.GIF
            lowerMime.contains("dng") || lowerMime.contains("raw") || lowerMime.contains("x-adobe") ||
                lowerName.endsWith(".dng") || lowerName.endsWith(".cr2") || lowerName.endsWith(".nef") ||
                lowerName.endsWith(".arw") || lowerName.endsWith(".orf") || lowerName.endsWith(".rw2") -> MediaType.RAW
            else -> MediaType.IMAGE
        }
    }

    private fun classifyCategory(
        bucketName: String,
        relPath: String,
        displayName: String,
        mediaType: MediaType
    ): SmartCategory {
        val combined = "$bucketName $relPath $displayName".lowercase(Locale.ROOT)
        return when {
            combined.contains("screenrecord") || combined.contains("screen_record") ||
                combined.contains("screen recording") || (mediaType == MediaType.VIDEO && combined.contains("screen")) ->
                SmartCategory.SCREEN_RECORDINGS
            combined.contains("screenshot") || combined.contains("screen_shot") -> SmartCategory.SCREENSHOTS
            combined.contains("camera") || combined.contains("dcim") -> SmartCategory.CAMERA
            combined.contains("download") -> SmartCategory.DOWNLOADS
            mediaType == MediaType.GIF -> SmartCategory.GIFS
            mediaType == MediaType.RAW -> SmartCategory.RAW_PHOTOS
            mediaType == MediaType.VIDEO -> SmartCategory.VIDEOS
            else -> SmartCategory.OTHER
        }
    }

    suspend fun readExifMetadata(item: MediaItem): ExifMetadata = withContext(Dispatchers.IO) {
        var makeModel: String? = null
        var aperture: String? = null
        var exposure: String? = null
        var iso: String? = null
        var focal: String? = null
        var orientation: String? = null
        var lat: Double? = item.latitude
        var lng: Double? = item.longitude

        if (!item.isVideo) {
            runCatching {
                val uriToOpen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    runCatching { MediaStore.setRequireOriginal(item.contentUri) }.getOrDefault(item.contentUri)
                } else {
                    item.contentUri
                }
                resolver.openInputStream(uriToOpen)?.use { input ->
                    val exif = ExifInterface(input)
                    val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
                    val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
                    makeModel = listOfNotNull(make, model)
                        .filter { it.isNotBlank() }
                        .distinct()
                        .joinToString(" ")
                        .takeIf { it.isNotBlank() }
                    exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { aperture = "f/$it" }
                    exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { exp ->
                        exposure = if (exp > 0 && exp < 1.0) "1/${(1.0 / exp).toInt()} s" else "${exp} s"
                    }
                    exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { iso = "ISO $it" }
                    exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0)
                        .takeIf { it > 0 }?.let { focal = String.format(Locale.US, "%.1f mm", it) }
                    orientation = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> "90° CW"
                        ExifInterface.ORIENTATION_ROTATE_180 -> "180°"
                        ExifInterface.ORIENTATION_ROTATE_270 -> "270° CW"
                        else -> "Normal"
                    }
                    exif.latLong?.let { coords ->
                        lat = coords[0]
                        lng = coords[1]
                    }
                }
            }
        }

        val dateFormat = SimpleDateFormat("EEE, MMM d, yyyy • h:mm a", Locale.getDefault())
        val dateStr = dateFormat.format(Date(item.effectiveTimestampMs))
        val dims = if (item.width > 0 && item.height > 0) "${item.width} × ${item.height} px" else "Unknown"

        ExifMetadata(
            fileName = item.displayName,
            mimeType = item.mimeType,
            path = item.relativePath.ifBlank { item.bucketName },
            fileSizeFormatted = formatFileSize(item.sizeBytes),
            dimensions = dims,
            dateTaken = dateStr,
            cameraMakeModel = makeModel,
            aperture = aperture,
            exposureTime = exposure,
            iso = iso,
            focalLength = focal,
            orientation = orientation,
            latitude = lat,
            longitude = lng,
            durationFormatted = if (item.isVideo) formatDuration(item.durationMs) else null
        )
    }

    /**
     * Privacy feature: Creates a clean copy of the image with ALL GPS & EXIF metadata stripped.
     */
    suspend fun stripLocationAndExifToCopy(item: MediaItem): Uri? = withContext(Dispatchers.IO) {
        if (item.isVideo) return@withContext null
        runCatching {
            val bitmap = resolver.openInputStream(item.contentUri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: return@withContext null

            val cleanName = "CLEAN_${System.currentTimeMillis()}_${item.displayName.substringBeforeLast('.')}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, cleanName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (item.effectiveTimestampMs > 0L) {
                    put(MediaStore.Images.Media.DATE_TAKEN, item.effectiveTimestampMs)
                }
                if (item.dateModifiedSec > 0L) {
                    put(MediaStore.Images.Media.DATE_MODIFIED, item.dateModifiedSec)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GraphiumOS Privacy")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }

            val destUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null

            resolver.openOutputStream(destUri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            bitmap.recycle()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            }
            destUri
        }.getOrNull()
    }

    /**
     * Copies a media item into a target album folder under Pictures/ or Movies/.
     */
    suspend fun copyMediaToFolder(item: MediaItem, targetFolderName: String): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val safeFolder = targetFolderName.replace(Regex("[^a-zA-Z0-9 _-]"), "").ifBlank { "Album" }
            val destCollection = if (item.isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val baseDir = if (item.isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val newName = "COPY_${System.currentTimeMillis()}_${item.displayName}"

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
                put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
                if (item.effectiveTimestampMs > 0L) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, item.effectiveTimestampMs)
                }
                if (item.dateModifiedSec > 0L) {
                    put(MediaStore.MediaColumns.DATE_MODIFIED, item.dateModifiedSec)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/$safeFolder")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val destUri = resolver.insert(destCollection, values) ?: return@withContext null
            resolver.openInputStream(item.contentUri)?.use { input ->
                resolver.openOutputStream(destUri)?.use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            }
            destUri
        }.getOrNull()
    }

    /**
     * Export an entire album's items to a user-selected SAF directory tree URI.
     */
    suspend fun exportItemsToDirectory(
        items: List<MediaItem>,
        treeUri: Uri,
        onProgress: (Int, Int) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        var exported = 0
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        items.forEachIndexed { index, item ->
            runCatching {
                val created = DocumentsContract.createDocument(
                    resolver,
                    parentDocUri,
                    item.mimeType,
                    item.displayName
                )
                if (created != null) {
                    resolver.openInputStream(item.contentUri)?.use { input ->
                        resolver.openOutputStream(created)?.use { output ->
                            input.copyTo(output, 32 * 1024)
                        }
                    }
                    exported++
                }
            }
            onProgress(index + 1, items.size)
        }
        exported
    }

    /**
     * Import media files selected via SAF into Pictures/GraphiumOS Imported.
     */
    suspend fun importUrisToAlbum(
        uris: List<Uri>,
        albumName: String,
        onProgress: (Int, Int) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        var imported = 0
        val safeAlbum = albumName.replace(Regex("[^a-zA-Z0-9 _-]"), "").ifBlank { "Imported" }
        uris.forEachIndexed { index, uri ->
            runCatching {
                val mime = resolver.getType(uri) ?: "image/jpeg"
                val isVid = mime.startsWith("video/")
                val ext = mime.substringAfter("/", "jpg")
                val fileName = "IMP_${System.currentTimeMillis()}_$index.$ext"
                val collection = if (isVid) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val baseDir = if (isVid) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/$safeAlbum")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }
                val dest = resolver.insert(collection, values)
                if (dest != null) {
                    resolver.openInputStream(uri)?.use { input ->
                        resolver.openOutputStream(dest)?.use { output ->
                            input.copyTo(output, 32 * 1024)
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        resolver.update(dest, values, null, null)
                    }
                    imported++
                }
            }
            onProgress(index + 1, uris.size)
        }
        imported
    }

    fun buildDeleteIntentSender(uris: List<Uri>): IntentSender? {
        if (uris.isEmpty()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createDeleteRequest(resolver, uris).intentSender
        } else {
            null
        }
    }

    fun buildTrashIntentSender(uris: List<Uri>, isTrashed: Boolean = true): IntentSender? {
        if (uris.isEmpty()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createTrashRequest(resolver, uris, isTrashed).intentSender
        } else {
            null
        }
    }

    suspend fun deleteLegacy(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        var count = 0
        uris.forEach { uri ->
            runCatching {
                if (resolver.delete(uri, null, null) > 0) count++
            }
        }
        count
    }

    fun createShareIntent(items: List<MediaItem>): Intent? {
        if (items.isEmpty()) return null
        return if (items.size == 1) {
            val item = items.first()
            Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType
                putExtra(Intent.EXTRA_STREAM, item.contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val uriList = ArrayList<Uri>(items.map { it.contentUri })
            val allImages = items.all { !it.isVideo }
            val allVideos = items.all { it.isVideo }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = when {
                    allImages -> "image/*"
                    allVideos -> "video/*"
                    else -> "*/*"
                }
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uriList)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    suspend fun saveBitmapToGallery(
        bitmap: Bitmap,
        baseName: String,
        folderName: String = "GraphiumOS Photos"
    ): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = baseName.substringBeforeLast('.').ifBlank { "Edited" }
            val displayName = "${cleanBase}_edited_${System.currentTimeMillis()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$folderName")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val destUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext null

            resolver.openOutputStream(destUri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            }
            destUri
        }.getOrNull()
    }

    /**
     * Best-effort preservation of MediaStore DATE_TAKEN / DATE_MODIFIED after restoring an item.
     */
    suspend fun restoreMediaStoreTimestampsIfPossible(
        uri: Uri,
        dateTakenMs: Long,
        dateModifiedSec: Long
    ) = withContext(Dispatchers.IO) {
        if (dateTakenMs <= 0L && dateModifiedSec <= 0L) return@withContext
        runCatching {
            val values = ContentValues()
            if (dateTakenMs > 0L) {
                values.put(MediaStore.MediaColumns.DATE_TAKEN, dateTakenMs)
            }
            if (dateModifiedSec > 0L) {
                values.put(MediaStore.MediaColumns.DATE_MODIFIED, dateModifiedSec)
            }
            if (values.size() > 0) {
                resolver.update(uri, values, null, null)
            }
        }
    }

    suspend fun decodeTemporaryFileFromUri(uri: Uri, name: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, name)
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(file).use { out -> input.copyTo(out) }
            }
            file
        }.getOrNull()
    }

    companion object {
        fun formatFileSize(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
            return String.format(Locale.US, "%.2f GB", mb / 1024.0)
        }

        fun formatDuration(durationMs: Long): String {
            val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%d:%02d", minutes, seconds)
            }
        }
    }
}
