package com.graphium.gallery.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.FaceDetector
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.graphium.gallery.data.local.GalleryDao
import com.graphium.gallery.data.local.MediaMetadataEntity
import com.graphium.gallery.data.model.AlbumSuggestion
import com.graphium.gallery.data.model.DuplicateGroup
import com.graphium.gallery.data.model.FaceCluster
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MemoryHighlight
import com.graphium.gallery.data.model.SmartCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 100% On-Device, Zero-Cloud Intelligence Engine for GraphiumOS Photos.
 * Performs:
 * 1. 64-bit Difference Hash (dHash) perceptual hashing for duplicate & similar photo detection.
 * 2. Laplacian variance edge sharpness scoring for blur & low-quality detection.
 * 3. Built-in Android FaceDetector local face detection & local facial-region clustering.
 * 4. Offline color/histogram/aspect/EXIF scene & object semantic classification.
 * 5. Automatic Memories, Highlights & Album Suggestions.
 */
class OfflineIntelligenceEngine(
    private val context: Context,
    private val dao: GalleryDao
) {

    suspend fun indexMediaBatch(
        items: List<MediaItem>,
        existingMetadata: Map<Long, MediaMetadataEntity>,
        faceGroupingEnabled: Boolean,
        onProgress: (processed: Int, total: Int) -> Unit
    ) = withContext(Dispatchers.Default) {
        val candidates = items.filter { item ->
            val meta = existingMetadata[item.id]
            meta == null || meta.lastAnalyzedAtMs == 0L
        }.take(250) // Index smoothly in bounded batches

        if (candidates.isEmpty()) return@withContext

        val batchEntities = ArrayList<MediaMetadataEntity>(32)
        candidates.forEachIndexed { index, item ->
            coroutineContext.ensureActive()
            val analyzed = analyzeSingleItem(
                item = item,
                existing = existingMetadata[item.id],
                detectFaces = faceGroupingEnabled
            )
            batchEntities.add(analyzed)
            if (batchEntities.size >= 15) {
                dao.upsertMetadataAll(batchEntities.toList())
                batchEntities.clear()
            }
            onProgress(index + 1, candidates.size)
        }
        if (batchEntities.isNotEmpty()) {
            dao.upsertMetadataAll(batchEntities)
        }
    }

    /**
     * Lightweight, continuous EXIF & GPS privacy scanner for all local images.
     * Inspects EXIF headers without decoding full bitmaps so it runs fast across large libraries.
     */
    suspend fun scanExifMetadata(
        items: List<MediaItem>,
        existingMetadata: Map<Long, MediaMetadataEntity>,
        forceRescan: Boolean = false,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(Dispatchers.IO) {
        val imageItems = items.filter { !it.isVideo }.filter { item ->
            if (forceRescan) {
                true
            } else {
                val meta = existingMetadata[item.id]
                meta == null || (meta.exifSummary == null && !meta.exifCleaned && !meta.hasExifMetadata)
            }
        }
        if (imageItems.isEmpty()) return@withContext 0

        val batch = ArrayList<MediaMetadataEntity>(32)
        var detectedCount = 0
        imageItems.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            val existing = existingMetadata[item.id]
            val isPrivacyCopy = isGraphiumPrivacyCopy(item)
            val scan = if (isPrivacyCopy) ExifScanResult(false, null, null, null) else inspectImageExif(item)
            val alreadyCleaned = (existing?.exifCleaned == true && !forceRescan) || isPrivacyCopy
            val hasExif = scan.hasExif && !alreadyCleaned
            if (hasExif) detectedCount++

            val updated = (existing ?: MediaMetadataEntity(mediaId = item.id, isFavorite = item.isFavorite)).copy(
                latitude = scan.latitude ?: existing?.latitude,
                longitude = scan.longitude ?: existing?.longitude,
                locationLabel = scan.latitude?.let { lat ->
                    scan.longitude?.let { lng -> formatOfflineGeoRegion(lat, lng) }
                } ?: existing?.locationLabel,
                hasExifMetadata = hasExif,
                exifSummary = if (hasExif) scan.summary else if (alreadyCleaned) "" else "",
                exifCleaned = alreadyCleaned
            )
            batch.add(updated)
            if (batch.size >= 25) {
                dao.upsertMetadataAll(batch.toList())
                batch.clear()
            }
            onProgress(idx + 1, imageItems.size)
        }
        if (batch.isNotEmpty()) {
            dao.upsertMetadataAll(batch)
        }
        detectedCount
    }

    private data class ExifScanResult(
        val hasExif: Boolean,
        val summary: String?,
        val latitude: Double?,
        val longitude: Double?
    )

    private fun isGraphiumPrivacyCopy(item: MediaItem): Boolean {
        return item.bucketName.contains("GraphiumOS Privacy", ignoreCase = true) ||
            item.relativePath.contains("GraphiumOS Privacy", ignoreCase = true) ||
            item.displayName.contains("_clean", ignoreCase = true)
    }

    private fun inspectImageExif(item: MediaItem): ExifScanResult {
        if (item.isVideo) return ExifScanResult(false, null, null, null)
        return runCatching {
            val uriToOpen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { MediaStore.setRequireOriginal(item.contentUri) }.getOrDefault(item.contentUri)
            } else {
                item.contentUri
            }
            context.contentResolver.openInputStream(uriToOpen)?.use { input ->
                val exif = ExifInterface(input)
                val parts = ArrayList<String>(4)
                var lat: Double? = null
                var lng: Double? = null

                exif.latLong?.let { coords ->
                    lat = coords[0]
                    lng = coords[1]
                    parts.add("GPS")
                }
                val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
                val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
                val camera = when {
                    model.isNotEmpty() && make.isNotEmpty() && !model.startsWith(make, ignoreCase = true) -> "$make $model"
                    model.isNotEmpty() -> model
                    make.isNotEmpty() -> make
                    else -> ""
                }
                if (camera.isNotEmpty()) parts.add(camera)

                val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.trim()
                val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.trim()
                val focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.trim()
                if (!fNum.isNullOrEmpty() || !iso.isNullOrEmpty() || !focal.isNullOrEmpty()) {
                    val optics = listOfNotNull(
                        fNum?.let { "f/$it" },
                        iso?.let { "ISO $it" }
                    ).joinToString(" ")
                    parts.add(optics.ifEmpty { "Optics" })
                }

                val software = exif.getAttribute(ExifInterface.TAG_SOFTWARE)?.trim()
                if (!software.isNullOrEmpty() && parts.size < 3) {
                    parts.add(software.take(24))
                }

                val dateOrig = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.trim()
                if (!dateOrig.isNullOrEmpty() && parts.isEmpty()) {
                    parts.add("Timestamp EXIF")
                }

                ExifScanResult(
                    hasExif = parts.isNotEmpty(),
                    summary = parts.take(3).joinToString(" • ").ifEmpty { null },
                    latitude = lat,
                    longitude = lng
                )
            } ?: ExifScanResult(false, null, null, null)
        }.getOrDefault(ExifScanResult(false, null, null, null))
    }

    private fun analyzeSingleItem(
        item: MediaItem,
        existing: MediaMetadataEntity?,
        detectFaces: Boolean
    ): MediaMetadataEntity {
        val tags = LinkedHashSet<String>()
        var blurScore: Float? = existing?.blurScore
        var dHash: Long? = existing?.perceptualHash
        var faceCount = existing?.faceCount ?: 0
        var faceGroupId = existing?.faceGroupId
        var lat = existing?.latitude
        var lng = existing?.longitude
        var locationLabel = existing?.locationLabel

        // Semantic tags from category, calendar date & file metadata
        tags.add(item.category.displayName.lowercase(Locale.ROOT))
        if (item.isVideo) tags.add("video") else tags.add("photo")
        if (item.category == SmartCategory.SCREENSHOTS) {
            tags.add("screenshot")
            tags.add("document")
            tags.add("screen")
        }

        val cal = Calendar.getInstance().apply { timeInMillis = item.effectiveTimestampMs }
        tags.add(cal.get(Calendar.YEAR).toString())
        tags.add(SimpleDateFormat("MMMM", Locale.US).format(Date(item.effectiveTimestampMs)).lowercase(Locale.US))
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        when (hour) {
            in 5..8 -> tags.add("morning")
            in 17..19 -> tags.add("golden hour")
            in 20..23, in 0..4 -> tags.add("night")
        }

        // Aspect ratio cues
        if (item.width > 0 && item.height > 0) {
            val ratio = max(item.width, item.height).toFloat() / min(item.width, item.height).toFloat()
            if (ratio >= 2.2f && !item.isVideo) tags.add("panorama")
        }

        var hasExifMetadata = existing?.hasExifMetadata ?: false
        var exifSummary = existing?.exifSummary
        val exifCleaned = (existing?.exifCleaned == true) || isGraphiumPrivacyCopy(item)

        if (!item.isVideo) {
            // Read EXIF GPS, camera & privacy tags offline
            val scan = if (exifCleaned) ExifScanResult(false, null, null, null) else inspectImageExif(item)
            if (scan.latitude != null && scan.longitude != null) {
                lat = scan.latitude
                lng = scan.longitude
                locationLabel = formatOfflineGeoRegion(scan.latitude, scan.longitude)
                tags.add("geotagged")
                tags.add(locationLabel!!.lowercase(Locale.ROOT))
            }
            if (scan.hasExif && !exifCleaned) {
                hasExifMetadata = true
                exifSummary = scan.summary
                scan.summary?.split(" • ")?.forEach { token ->
                    if (token.length >= 3 && token != "GPS") {
                        tags.add(token.trim().lowercase(Locale.ROOT))
                    }
                }
            } else {
                hasExifMetadata = false
                exifSummary = ""
            }

            // Decode compact thumbnail for on-device CV analysis
            val thumb = decodeAnalysisBitmap(item)
            if (thumb != null) {
                try {
                    dHash = computeDHash(thumb)
                    blurScore = computeLaplacianSharpness(thumb)
                    classifySceneAndObjects(thumb, tags)
                    if (blurScore != null && blurScore < 42f) {
                        tags.add("blurry")
                    }
                    if (detectFaces) {
                        val faceResult = detectLocalFaces(thumb)
                        faceCount = faceResult.first
                        if (faceCount > 0) {
                            tags.add("people")
                            tags.add("portrait")
                            if (faceCount > 1) tags.add("group")
                            faceGroupId = faceResult.second
                        }
                    }
                } finally {
                    thumb.recycle()
                }
            }
        }

        return MediaMetadataEntity(
            mediaId = item.id,
            isFavorite = existing?.isFavorite ?: item.isFavorite,
            lastViewedAtMs = existing?.lastViewedAtMs ?: 0L,
            detectedTagsCsv = tags.joinToString(","),
            blurScore = blurScore,
            perceptualHash = dHash,
            faceCount = faceCount,
            faceGroupId = faceGroupId,
            latitude = lat,
            longitude = lng,
            locationLabel = locationLabel,
            lastAnalyzedAtMs = System.currentTimeMillis(),
            hasExifMetadata = hasExifMetadata,
            exifSummary = exifSummary,
            exifCleaned = exifCleaned
        )
    }

    private fun decodeAnalysisBitmap(item: MediaItem): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(item.contentUri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val target = 240
            while (bounds.outWidth / sample > target * 2 && bounds.outHeight / sample > target * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(item.contentUri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull()
    }

    /**
     * 64-bit Difference Hash (dHash) on a 9×8 grayscale grid.
     * Visually identical or slightly compressed/resized copies produce Hamming distance <= 6.
     */
    private fun computeDHash(bitmap: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val left = luminance(scaled.getPixel(x, y))
                val right = luminance(scaled.getPixel(x + 1, y))
                if (left > right) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        if (scaled != bitmap) scaled.recycle()
        return hash
    }

    /**
     * Variance of 3×3 Laplacian filter on downsampled grayscale image.
     * Higher score = crisper edges; < 42 indicates motion blur or out-of-focus shot.
     */
    private fun computeLaplacianSharpness(bitmap: Bitmap): Float {
        val w = 96
        val h = 96
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val gray = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                gray[y * w + x] = luminance(small.getPixel(x, y))
            }
        }
        if (small != bitmap) small.recycle()

        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val lap = (-4 * gray[y * w + x] +
                    gray[(y - 1) * w + x] +
                    gray[(y + 1) * w + x] +
                    gray[y * w + (x - 1)] +
                    gray[y * w + (x + 1)]).toDouble()
                sum += lap
                sumSq += lap * lap
                count++
            }
        }
        if (count == 0) return 100f
        val mean = sum / count
        val variance = (sumSq / count) - (mean * mean)
        return variance.coerceAtLeast(0.0).toFloat()
    }

    /**
     * On-device color-distribution, sky/foliage/skin/document/night/sunset classifier.
     */
    private fun classifySceneAndObjects(bitmap: Bitmap, tags: MutableSet<String>) {
        val w = 48
        val h = 48
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        var total = 0
        var greenPixels = 0
        var blueTopPixels = 0
        var blueBottomPixels = 0
        var warmSunsetPixels = 0
        var darkPixels = 0
        var whitePixels = 0
        var colorfulPixels = 0
        var warmFoodPixels = 0
        val hsv = FloatArray(3)

        for (y in 0 until h) {
            for (x in 0 until w) {
                val pixel = small.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]
                total++

                if (value < 0.18f) darkPixels++
                if (value > 0.88f && sat < 0.12f) whitePixels++
                if (sat > 0.20f) colorfulPixels++
                if (hue in 75f..165f && sat > 0.25f && value > 0.2f) greenPixels++
                if (hue in 185f..250f && sat > 0.22f && value > 0.35f) {
                    if (y < h / 2) blueTopPixels++ else blueBottomPixels++
                }
                if ((hue in 0f..42f || hue >= 335f) && sat > 0.45f && value > 0.35f) {
                    warmSunsetPixels++
                }
                if (hue in 15f..55f && sat > 0.35f && value > 0.45f) {
                    warmFoodPixels++
                }
            }
        }
        if (small != bitmap) small.recycle()
        if (total == 0) return

        val greenRatio = greenPixels.toFloat() / total
        val skyRatio = blueTopPixels.toFloat() / (total / 2f)
        val waterRatio = blueBottomPixels.toFloat() / (total / 2f)
        val sunsetRatio = warmSunsetPixels.toFloat() / total
        val darkRatio = darkPixels.toFloat() / total
        val whiteRatio = whitePixels.toFloat() / total
        val colorfulRatio = colorfulPixels.toFloat() / total
        val foodRatio = warmFoodPixels.toFloat() / total

        if (greenRatio > 0.22f) {
            tags.add("nature")
            tags.add("outdoors")
            tags.add("trees")
        }
        if (skyRatio > 0.26f) {
            tags.add("sky")
            tags.add("outdoors")
        }
        if (waterRatio > 0.22f && skyRatio > 0.15f) {
            tags.add("beach")
            tags.add("ocean")
            tags.add("water")
        }
        if (sunsetRatio > 0.26f) {
            tags.add("sunset")
            tags.add("warm")
        }
        if (darkRatio > 0.55f) {
            tags.add("night")
            tags.add("low light")
        }
        if (whiteRatio > 0.58f && colorfulRatio < 0.25f) {
            tags.add("document")
            tags.add("text")
            tags.add("notes")
        }
        if (colorfulRatio < 0.05f) {
            tags.add("monochrome")
            tags.add("black and white")
        }
        if (foodRatio > 0.30f && greenRatio < 0.15f && skyRatio < 0.10f) {
            tags.add("food")
        }
        if (skyRatio < 0.12f && greenRatio < 0.12f && darkRatio < 0.55f && whiteRatio < 0.50f) {
            tags.add("indoors")
        }
    }

    /**
     * Uses Android's built-in offline FaceDetector (requires RGB_565 even width).
     * Computes a local quantized face-region signature to group recurring faces locally.
     */
    private fun detectLocalFaces(bitmap: Bitmap): Pair<Int, String?> {
        return runCatching {
            val evenWidth = (bitmap.width / 2) * 2
            val evenHeight = (bitmap.height / 2) * 2
            if (evenWidth < 32 || evenHeight < 32) return 0 to null
            val rgb565 = if (bitmap.config == Bitmap.Config.RGB_565 &&
                bitmap.width == evenWidth && bitmap.height == evenHeight
            ) {
                bitmap
            } else {
                val cropped = Bitmap.createBitmap(bitmap, 0, 0, evenWidth, evenHeight)
                cropped.copy(Bitmap.Config.RGB_565, false).also {
                    if (cropped != bitmap) cropped.recycle()
                }
            }

            val maxFaces = 5
            val faces = arrayOfNulls<FaceDetector.Face>(maxFaces)
            val detector = FaceDetector(rgb565.width, rgb565.height, maxFaces)
            val found = detector.findFaces(rgb565, faces)
            var groupId: String? = null
            if (found > 0) {
                val primary = faces[0]
                if (primary != null && primary.confidence() >= 0.35f) {
                    val mid = android.graphics.PointF()
                    primary.getMidPoint(mid)
                    val eyes = primary.eyesDistance().coerceAtLeast(8f)
                    val cx = mid.x.toInt().coerceIn(0, rgb565.width - 1)
                    val cy = mid.y.toInt().coerceIn(0, rgb565.height - 1)
                    val sampleR = (eyes * 0.6f).toInt().coerceAtLeast(4)
                    var rSum = 0L
                    var gSum = 0L
                    var bSum = 0L
                    var c = 0
                    for (y in (cy - sampleR).coerceAtLeast(0)..(cy + sampleR).coerceAtMost(rgb565.height - 1)) {
                        for (x in (cx - sampleR).coerceAtLeast(0)..(cx + sampleR).coerceAtMost(rgb565.width - 1)) {
                            val px = rgb565.getPixel(x, y)
                            rSum += Color.red(px)
                            gSum += Color.green(px)
                            bSum += Color.blue(px)
                            c++
                        }
                    }
                    if (c > 0) {
                        // Quantize local face region tone + aspect into stable local cluster ID
                        val rBucket = (rSum / c / 48).coerceIn(0, 5)
                        val gBucket = (gSum / c / 48).coerceIn(0, 5)
                        val bBucket = (bSum / c / 48).coerceIn(0, 5)
                        groupId = "person_${rBucket}_${gBucket}_${bBucket}"
                    }
                }
            }
            if (rgb565 != bitmap) rgb565.recycle()
            found to groupId
        }.getOrDefault(0 to null)
    }

    private fun luminance(pixel: Int): Int {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (0.299 * r + 0.587 * g + 0.114 * b).toInt()
    }

    companion object {
        fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

        fun formatOfflineGeoRegion(lat: Double, lng: Double): String {
            val ns = if (lat >= 0) "N" else "S"
            val ew = if (lng >= 0) "E" else "W"
            return String.format(Locale.US, "%.2f°%s, %.2f°%s", abs(lat), ns, abs(lng), ew)
        }

        fun findDuplicateGroups(items: List<MediaItem>, maxHammingDistance: Int = 5): List<DuplicateGroup> {
            val hashed = items.filter { it.perceptualHash != null && !it.isVideo }
            if (hashed.size < 2) return emptyList()

            val visited = HashSet<Long>()
            val groups = ArrayList<DuplicateGroup>()

            for (i in hashed.indices) {
                val base = hashed[i]
                if (base.id in visited) continue
                val baseHash = base.perceptualHash ?: continue
                val cluster = ArrayList<MediaItem>()
                cluster.add(base)
                var maxDist = 0

                for (j in i + 1 until hashed.size) {
                    val other = hashed[j]
                    if (other.id in visited) continue
                    val otherHash = other.perceptualHash ?: continue
                    val dist = hammingDistance(baseHash, otherHash)
                    if (dist <= maxHammingDistance) {
                        cluster.add(other)
                        visited.add(other.id)
                        if (dist > maxDist) maxDist = dist
                    }
                }

                if (cluster.size >= 2) {
                    visited.add(base.id)
                    val sorted = cluster.sortedByDescending { it.width * it.height }
                    val savings = sorted.drop(1).sumOf { it.sizeBytes }
                    val similarity = ((64 - maxDist) * 100 / 64).coerceIn(85, 100)
                    groups.add(
                        DuplicateGroup(
                            id = "dup_${base.id}",
                            items = sorted,
                            similarityPercent = similarity,
                            potentialSavingsBytes = savings
                        )
                    )
                }
            }
            return groups.sortedByDescending { it.potentialSavingsBytes }
        }

        fun buildFaceClusters(items: List<MediaItem>): List<FaceCluster> {
            val grouped = items.filter { !it.faceGroupId.isNullOrBlank() && it.faceCount > 0 }
                .groupBy { it.faceGroupId!! }
            var personIndex = 1
            return grouped.entries
                .sortedByDescending { it.value.size }
                .map { (groupId, groupItems) ->
                    FaceCluster(
                        id = groupId,
                        label = "Person ${personIndex++}",
                        representativeUri = groupItems.first().contentUri,
                        itemIds = groupItems.map { it.id },
                        count = groupItems.size
                    )
                }
        }

        fun generateMemories(items: List<MediaItem>): List<MemoryHighlight> {
            if (items.isEmpty()) return emptyList()
            val memories = ArrayList<MemoryHighlight>()
            val now = Calendar.getInstance()
            val todayMonth = now.get(Calendar.MONTH)
            val todayDay = now.get(Calendar.DAY_OF_MONTH)
            val todayYear = now.get(Calendar.YEAR)

            // 1. On This Day in previous years
            val onThisDay = items.filter { item ->
                val c = Calendar.getInstance().apply { timeInMillis = item.effectiveTimestampMs }
                c.get(Calendar.MONTH) == todayMonth &&
                    c.get(Calendar.DAY_OF_MONTH) == todayDay &&
                    c.get(Calendar.YEAR) < todayYear
            }
            if (onThisDay.isNotEmpty()) {
                memories.add(
                    MemoryHighlight(
                        id = "mem_on_this_day",
                        title = "On This Day",
                        subtitle = "${onThisDay.size} memories from past years",
                        coverUri = onThisDay.first().contentUri,
                        itemIds = onThisDay.map { it.id },
                        dateLabel = SimpleDateFormat("MMM d", Locale.getDefault()).format(Date())
                    )
                )
            }

            // 2. Recent Highlights (last 14 days non-screenshots)
            val twoWeeksAgo = System.currentTimeMillis() - 14L * 24 * 60 * 60 * 1000
            val recent = items.filter {
                it.effectiveTimestampMs >= twoWeeksAgo && it.category != SmartCategory.SCREENSHOTS
            }.take(15)
            if (recent.size >= 2) {
                memories.add(
                    MemoryHighlight(
                        id = "mem_recent",
                        title = "Recent Highlights",
                        subtitle = "${recent.size} moments",
                        coverUri = recent.first().contentUri,
                        itemIds = recent.map { it.id },
                        dateLabel = "Past 2 Weeks"
                    )
                )
            }

            // 3. Favorites Spotlight
            val favs = items.filter { it.isFavorite }
            if (favs.isNotEmpty()) {
                memories.add(
                    MemoryHighlight(
                        id = "mem_favorites",
                        title = "Your Favorites",
                        subtitle = "${favs.size} loved moments",
                        coverUri = favs.first().contentUri,
                        itemIds = favs.map { it.id },
                        dateLabel = "Curated"
                    )
                )
            }

            // 4. Golden Hour / Nature / People Spotlight
            val natureItems = items.filter { "nature" in it.detectedTags || "sunset" in it.detectedTags }
            if (natureItems.size >= 2) {
                memories.add(
                    MemoryHighlight(
                        id = "mem_nature",
                        title = "Outdoors & Golden Hour",
                        subtitle = "${natureItems.size} scenic shots",
                        coverUri = natureItems.first().contentUri,
                        itemIds = natureItems.take(20).map { it.id },
                        dateLabel = "On-Device AI"
                    )
                )
            }

            // 5. Fallback Monthly Highlight if library has items
            if (memories.isEmpty()) {
                val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
                val topGroup = items.groupBy { monthFmt.format(Date(it.effectiveTimestampMs)) }
                    .maxByOrNull { it.value.size }
                if (topGroup != null && topGroup.value.isNotEmpty()) {
                    memories.add(
                        MemoryHighlight(
                            id = "mem_month_${topGroup.key}",
                            title = "Best of ${topGroup.key}",
                            subtitle = "${topGroup.value.size} items",
                            coverUri = topGroup.value.first().contentUri,
                            itemIds = topGroup.value.take(20).map { it.id },
                            dateLabel = topGroup.key
                        )
                    )
                }
            }

            return memories
        }

        fun generateAlbumSuggestions(items: List<MediaItem>): List<AlbumSuggestion> {
            if (items.isEmpty()) return emptyList()
            val suggestions = ArrayList<AlbumSuggestion>()
            val monthFmt = SimpleDateFormat("MMMM yyyy", Locale.getDefault())

            // Suggest albums for photo bursts on a single day (>= 5 camera shots)
            val dayFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
            val cameraPhotos = items.filter { it.category == SmartCategory.CAMERA }
            cameraPhotos.groupBy { dayFmt.format(Date(it.effectiveTimestampMs)) }
                .entries
                .filter { it.value.size >= 5 }
                .take(2)
                .forEach { (dayLabel, dayItems) ->
                    suggestions.add(
                        AlbumSuggestion(
                            id = "sug_day_$dayLabel",
                            suggestedTitle = "Moments • $dayLabel",
                            reason = "${dayItems.size} camera captures from one day",
                            coverUri = dayItems.first().contentUri,
                            itemIds = dayItems.map { it.id }
                        )
                    )
                }

            // Suggest Nature / Outdoors album if detected
            val outdoors = items.filter { "nature" in it.detectedTags || "beach" in it.detectedTags }
            if (outdoors.size >= 3) {
                suggestions.add(
                    AlbumSuggestion(
                        id = "sug_outdoors",
                        suggestedTitle = "Nature & Outdoors",
                        reason = "${outdoors.size} scenic photos detected offline",
                        coverUri = outdoors.first().contentUri,
                        itemIds = outdoors.map { it.id }
                    )
                )
            }

            // Suggest Documents / Receipts album if detected
            val docs = items.filter { "document" in it.detectedTags && it.category != SmartCategory.SCREENSHOTS }
            if (docs.size >= 2) {
                suggestions.add(
                    AlbumSuggestion(
                        id = "sug_documents",
                        suggestedTitle = "Documents & Notes",
                        reason = "${docs.size} document photos detected offline",
                        coverUri = docs.first().contentUri,
                        itemIds = docs.map { it.id }
                    )
                )
            }

            // Monthly digest suggestion
            val recentMonth = items.firstOrNull()?.let { monthFmt.format(Date(it.effectiveTimestampMs)) }
            if (recentMonth != null) {
                val monthItems = items.filter { monthFmt.format(Date(it.effectiveTimestampMs)) == recentMonth }
                if (monthItems.size >= 4) {
                    suggestions.add(
                        AlbumSuggestion(
                            id = "sug_month_$recentMonth",
                            suggestedTitle = "$recentMonth Digest",
                            reason = "${monthItems.size} photos & videos from this month",
                            coverUri = monthItems.first().contentUri,
                            itemIds = monthItems.map { it.id }
                        )
                    )
                }
            }

            return suggestions.take(4)
        }
    }
}
