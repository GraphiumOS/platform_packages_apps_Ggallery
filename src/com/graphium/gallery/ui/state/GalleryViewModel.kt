package com.graphium.gallery.ui.state

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.graphium.gallery.GalleryApplication
import com.graphium.gallery.data.ai.OfflineIntelligenceEngine
import com.graphium.gallery.data.local.CustomAlbumEntity
import com.graphium.gallery.data.local.CustomAlbumMediaCrossRef
import com.graphium.gallery.data.local.HiddenFolderEntity
import com.graphium.gallery.data.local.MediaMetadataEntity
import com.graphium.gallery.data.local.TrashItemEntity
import com.graphium.gallery.data.model.Album
import com.graphium.gallery.data.model.AlbumSuggestion
import com.graphium.gallery.data.model.DuplicateGroup
import com.graphium.gallery.data.model.DynamicIslandTask
import com.graphium.gallery.data.model.ExifMetadata
import com.graphium.gallery.data.model.ExifRemovalMode
import com.graphium.gallery.data.model.ExifScheduleInterval
import com.graphium.gallery.data.model.FaceCluster
import com.graphium.gallery.data.model.GalleryPreferences
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MediaType
import com.graphium.gallery.data.model.MemoryHighlight
import com.graphium.gallery.data.model.SearchMediaFilter
import com.graphium.gallery.data.model.SearchSortOrder
import com.graphium.gallery.data.model.SmartCategory
import com.graphium.gallery.data.model.ThemeMode
import com.graphium.gallery.data.model.TimelineGroupBy
import com.graphium.gallery.data.model.VaultMediaItem
import com.graphium.gallery.data.security.ExifCleanupScheduler
import com.graphium.gallery.data.security.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TimelineSection(
    val key: String,
    val title: String,
    val items: List<MediaItem>
)

data class GalleryUiState(
    val isLoading: Boolean = true,
    val hasStoragePermission: Boolean = false,
    val allMedia: List<MediaItem> = emptyList(),
    val visibleMedia: List<MediaItem> = emptyList(),
    val timelineSections: List<TimelineSection> = emptyList(),
    val smartAlbums: List<Album> = emptyList(),
    val deviceAlbums: List<Album> = emptyList(),
    val customAlbums: List<Album> = emptyList(),
    val hiddenAlbums: List<Album> = emptyList(),
    val customAlbumMediaMap: Map<Long, Set<Long>> = emptyMap(),
    val favorites: List<MediaItem> = emptyList(),
    val recentlyViewed: List<MediaItem> = emptyList(),
    val recentlyAdded: List<MediaItem> = emptyList(),
    val memories: List<MemoryHighlight> = emptyList(),
    val albumSuggestions: List<AlbumSuggestion> = emptyList(),
    val duplicateGroups: List<DuplicateGroup> = emptyList(),
    val blurryItems: List<MediaItem> = emptyList(),
    val exifMediaItems: List<MediaItem> = emptyList(),
    val faceClusters: List<FaceCluster> = emptyList(),
    val geotaggedItems: List<MediaItem> = emptyList(),
    val topDetectedTags: List<Pair<String, Int>> = emptyList(),
    val vaultItems: List<VaultMediaItem> = emptyList(),
    val trashItems: List<TrashItemEntity> = emptyList(),
    val isVaultUnlocked: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val searchQuery: String = "",
    val searchFilter: SearchMediaFilter = SearchMediaFilter.ALL,
    val searchSortOrder: SearchSortOrder = SearchSortOrder.NEWEST_FIRST,
    val preferences: GalleryPreferences = GalleryPreferences(),
    val dynamicIslandTask: DynamicIslandTask? = null
) {
    val isSelectionMode: Boolean get() = selectedIds.isNotEmpty()
    val filteredSearchResults: List<MediaItem>
        get() {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            val filtered = visibleMedia.filter { item ->
                val matchesType = when (searchFilter) {
                    SearchMediaFilter.ALL -> true
                    SearchMediaFilter.PHOTOS -> !item.isVideo
                    SearchMediaFilter.VIDEOS -> item.isVideo
                    SearchMediaFilter.SCREENSHOTS -> item.category == SmartCategory.SCREENSHOTS
                    SearchMediaFilter.FAVORITES -> item.isFavorite
                    SearchMediaFilter.GIFS_RAW -> item.mediaType == MediaType.GIF || item.mediaType == MediaType.RAW
                }
                if (!matchesType) return@filter false
                if (q.isEmpty()) return@filter true

                val dateText = SimpleDateFormat("yyyy MMMM MMM d EEE", Locale.US)
                    .format(Date(item.effectiveTimestampMs)).lowercase(Locale.US)
                item.displayName.lowercase(Locale.ROOT).contains(q) ||
                    item.bucketName.lowercase(Locale.ROOT).contains(q) ||
                    item.relativePath.lowercase(Locale.ROOT).contains(q) ||
                    item.category.displayName.lowercase(Locale.ROOT).contains(q) ||
                    (item.locationLabel?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                    dateText.contains(q) ||
                    item.detectedTags.any { it.contains(q) }
            }
            return sortMediaItems(filtered, searchSortOrder)
        }
}

fun sortMediaItems(items: List<MediaItem>, order: SearchSortOrder): List<MediaItem> = when (order) {
    SearchSortOrder.NEWEST_FIRST -> items.sortedByDescending { it.effectiveTimestampMs }
    SearchSortOrder.OLDEST_FIRST -> items.sortedBy { it.effectiveTimestampMs }
    SearchSortOrder.LARGEST_FIRST -> items.sortedByDescending { it.sizeBytes }
    SearchSortOrder.SMALLEST_FIRST -> items.sortedBy { it.sizeBytes }
    SearchSortOrder.NAME_ASC -> items.sortedBy { it.displayName.lowercase(Locale.ROOT) }
    SearchSortOrder.NAME_DESC -> items.sortedByDescending { it.displayName.lowercase(Locale.ROOT) }
}

sealed interface GalleryEvent {
    data class ShowMessage(val message: String) : GalleryEvent
    data class ShowUndoMessage(
        val message: String,
        val actionLabel: String = "Undo",
        val onUndo: () -> Unit
    ) : GalleryEvent
    data class LaunchIntentSender(val intentSender: IntentSender) : GalleryEvent
}

@OptIn(kotlinx.coroutines.FlowPreview::class)
class GalleryViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as GalleryApplication
    private val mediaRepo = app.mediaRepository
    private val dao = app.database.galleryDao()
    private val prefsRepo = app.preferencesRepository
    val vaultManager = app.privateVaultManager
    private val intelligenceEngine = app.intelligenceEngine

    private val rawMediaFlow = MutableStateFlow<List<MediaItem>>(emptyList())
    private val _uiState = MutableStateFlow(GalleryUiState())
    val uiState: StateFlow<GalleryUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<GalleryEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<GalleryEvent> = _events.asSharedFlow()

    private var observerJob: Job? = null
    private var indexingJob: Job? = null
    private var exifScanJob: Job? = null
    private var autoExifCleaningInFlight: Boolean = false
    private var metadataCache: Map<Long, MediaMetadataEntity> = emptyMap()

    init {
        observeCombinedState()
    }

    fun onPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(hasStoragePermission = granted) }
        if (granted) {
            startObservingMediaStore()
        } else {
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private fun startObservingMediaStore() {
        if (observerJob?.isActive == true) {
            refreshMedia()
            return
        }
        observerJob = viewModelScope.launch {
            mediaRepo.observeMediaStoreChanges()
                .debounce(250L)
                .collectLatest {
                    refreshMedia()
                }
        }
    }

    fun refreshMedia() {
        viewModelScope.launch {
            val loaded = mediaRepo.loadAllMedia()
            rawMediaFlow.value = loaded
            if (loaded.isNotEmpty()) {
                triggerContinuousExifScan(loaded)
                if (_uiState.value.preferences.onDeviceAiEnabled) {
                    triggerBackgroundIntelligence(loaded)
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun observeCombinedState() {
        viewModelScope.launch {
            combine(
                rawMediaFlow,
                dao.observeAllMetadata(),
                dao.observeCustomAlbums(),
                dao.observeAllAlbumCrossRefs(),
                dao.observeHiddenFolders(),
                dao.observeVaultMedia(),
                dao.observeTrashItems(),
                prefsRepo.preferencesFlow
            ) { values ->
                val rawMedia = values[0] as List<MediaItem>
                val metadataList = values[1] as List<MediaMetadataEntity>
                val customAlbumsRaw = values[2] as List<CustomAlbumEntity>
                val crossRefs = values[3] as List<CustomAlbumMediaCrossRef>
                val hiddenFolders = values[4] as List<HiddenFolderEntity>
                val vaultRaw = values[5] as List<com.graphium.gallery.data.local.VaultMediaEntity>
                val trashRaw = values[6] as List<TrashItemEntity>
                val prefs = values[7] as GalleryPreferences

                withContext(Dispatchers.Default) {
                    val metaMap = metadataList.associateBy { it.mediaId }
                    metadataCache = metaMap
                    val hiddenBucketIds = hiddenFolders.map { it.bucketId }.toSet()
                    val trashedIds = trashRaw.map { it.mediaId }.toSet()

                    val enriched = rawMedia.map { item ->
                        val meta = metaMap[item.id]
                        val preservedTaken = meta?.preservedDateTakenMs?.takeIf { it > 0L }
                        item.copy(
                            dateTakenMs = preservedTaken ?: item.dateTakenMs,
                            isFavorite = item.isFavorite || (meta?.isFavorite == true),
                            lastViewedAtMs = meta?.lastViewedAtMs ?: 0L,
                            detectedTags = meta?.detectedTagsCsv
                                ?.split(",")
                                ?.filter { it.isNotBlank() }
                                ?: emptyList(),
                            blurScore = meta?.blurScore,
                            perceptualHash = meta?.perceptualHash,
                            faceCount = meta?.faceCount ?: 0,
                            faceGroupId = meta?.faceGroupId,
                            latitude = meta?.latitude ?: item.latitude,
                            longitude = meta?.longitude ?: item.longitude,
                            locationLabel = meta?.locationLabel ?: item.locationLabel,
                            hasExifMetadata = meta?.hasExifMetadata ?: false,
                            exifSummary = meta?.exifSummary?.takeIf { it.isNotBlank() },
                            exifCleaned = meta?.exifCleaned ?: false,
                            isHidden = item.bucketId in hiddenBucketIds,
                            isTrashed = item.id in trashedIds
                        )
                    }.sortedByDescending { it.effectiveTimestampMs }

                    val nonTrashed = enriched.filter { !it.isTrashed }
                    val visible = if (prefs.showHiddenAlbums) {
                        nonTrashed
                    } else {
                        nonTrashed.filter { !it.isHidden }
                    }

                    val mediaById = nonTrashed.associateBy { it.id }

                    // Group timeline sections
                    val sections = buildTimelineSections(visible, prefs.groupBy)

                    // Smart auto-detected categories
                    val smartAlbums = SmartCategory.entries
                        .filter { it != SmartCategory.OTHER }
                        .mapNotNull { cat ->
                            val items = visible.filter {
                                if (cat == SmartCategory.VIDEOS) it.isVideo else it.category == cat
                            }
                            if (items.isEmpty()) null else Album(
                                id = "smart_${cat.name}",
                                name = cat.displayName,
                                coverUri = items.first().contentUri,
                                itemCount = items.size,
                                totalSizeBytes = items.sumOf { it.sizeBytes },
                                smartCategory = cat,
                                isSmartCategory = true,
                                lastModifiedMs = items.first().effectiveTimestampMs
                            )
                        }

                    // Device folders (buckets) sorted by latest item first
                    val allBuckets = nonTrashed.groupBy { it.bucketId }
                    val deviceAlbums = ArrayList<Album>()
                    val hiddenAlbums = ArrayList<Album>()
                    allBuckets.forEach { (bucketId, items) ->
                        val isHidden = bucketId in hiddenBucketIds
                        val latestTs = items.maxOfOrNull { it.effectiveTimestampMs } ?: 0L
                        val album = Album(
                            id = "bucket_$bucketId",
                            name = items.first().bucketName,
                            coverUri = items.first().contentUri,
                            itemCount = items.size,
                            totalSizeBytes = items.sumOf { it.sizeBytes },
                            bucketId = bucketId,
                            isHidden = isHidden,
                            lastModifiedMs = latestTs
                        )
                        if (isHidden) hiddenAlbums.add(album) else deviceAlbums.add(album)
                    }
                    deviceAlbums.sortByDescending { it.lastModifiedMs }
                    hiddenAlbums.sortByDescending { it.lastModifiedMs }

                    // Custom albums sorted by latest item first
                    val crossRefMap = crossRefs.groupBy({ it.albumId }, { it.mediaId })
                        .mapValues { it.value.toSet() }
                    val customAlbums = customAlbumsRaw.map { entity ->
                        val ids = crossRefMap[entity.id].orEmpty()
                        val albumItems = ids.mapNotNull { mediaById[it] }
                            .sortedByDescending { it.effectiveTimestampMs }
                        val latestTs = albumItems.firstOrNull()?.effectiveTimestampMs ?: entity.createdAtMs
                        Album(
                            id = "custom_${entity.id}",
                            name = entity.name,
                            coverUri = albumItems.firstOrNull()?.contentUri
                                ?: entity.coverUri?.let { Uri.parse(it) },
                            itemCount = albumItems.size,
                            totalSizeBytes = albumItems.sumOf { it.sizeBytes },
                            customAlbumId = entity.id,
                            isCustom = true,
                            isHidden = entity.isHidden,
                            lastModifiedMs = latestTs
                        )
                    }.sortedByDescending { it.lastModifiedMs }

                    val favorites = visible.filter { it.isFavorite }
                    val recentlyViewed = visible.filter { it.lastViewedAtMs > 0L }
                        .sortedByDescending { it.lastViewedAtMs }
                        .take(30)
                    val sevenDaysAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
                    val recentlyAdded = visible.filter { it.dateAddedSec * 1000L >= sevenDaysAgo }
                        .ifEmpty { visible.take(20) }

                    val memories = OfflineIntelligenceEngine.generateMemories(visible)
                    val existingCustomNames = customAlbumsRaw
                        .map { it.name.trim().lowercase(Locale.ROOT) }
                        .toSet()
                    val suggestions = OfflineIntelligenceEngine.generateAlbumSuggestions(visible)
                        .filter { it.suggestedTitle.trim().lowercase(Locale.ROOT) !in existingCustomNames }
                    val duplicates = OfflineIntelligenceEngine.findDuplicateGroups(visible)
                    val blurry = visible.filter { it.isBlurry }
                    val exifPhotos = visible.filter { !it.isVideo && it.hasExifMetadata && !it.exifCleaned }
                    val faces = if (prefs.faceGroupingEnabled) {
                        OfflineIntelligenceEngine.buildFaceClusters(visible)
                    } else {
                        emptyList()
                    }
                    val geotagged = visible.filter { it.latitude != null && it.longitude != null }

                    val tagCounts = HashMap<String, Int>()
                    visible.forEach { item ->
                        item.detectedTags.forEach { tag ->
                            if (tag.length >= 3 && tag != "photo" && tag != "other") {
                                tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
                            }
                        }
                    }
                    val topTags = tagCounts.entries
                        .sortedByDescending { it.value }
                        .take(18)
                        .map { it.key to it.value }

                    _uiState.value.copy(
                        isLoading = false,
                        allMedia = enriched,
                        visibleMedia = visible,
                        timelineSections = sections,
                        smartAlbums = smartAlbums,
                        deviceAlbums = deviceAlbums,
                        customAlbums = customAlbums.filter { !it.isHidden || prefs.showHiddenAlbums },
                        hiddenAlbums = hiddenAlbums + customAlbums.filter { it.isHidden },
                        customAlbumMediaMap = crossRefMap,
                        favorites = favorites,
                        recentlyViewed = recentlyViewed,
                        recentlyAdded = recentlyAdded,
                        memories = memories,
                        albumSuggestions = suggestions,
                        duplicateGroups = duplicates,
                        blurryItems = blurry,
                        exifMediaItems = exifPhotos,
                        faceClusters = faces,
                        geotaggedItems = geotagged,
                        topDetectedTags = topTags,
                        vaultItems = vaultRaw.map { it.toModel() },
                        trashItems = trashRaw,
                        preferences = prefs
                    )
                }
            }.collectLatest { newState ->
                _uiState.value = newState
                if (newState.preferences.exifRemovalMode == ExifRemovalMode.AUTO &&
                    newState.exifMediaItems.isNotEmpty() &&
                    !autoExifCleaningInFlight
                ) {
                    cleanExifItems(newState.exifMediaItems, isAuto = true)
                }
            }
        }
    }

    private fun buildTimelineSections(
        items: List<MediaItem>,
        groupBy: TimelineGroupBy
    ): List<TimelineSection> {
        if (items.isEmpty()) return emptyList()
        val pattern = when (groupBy) {
            TimelineGroupBy.DAY -> "EEE, MMM d, yyyy"
            TimelineGroupBy.MONTH -> "MMMM yyyy"
            TimelineGroupBy.YEAR -> "yyyy"
        }
        val fmt = SimpleDateFormat(pattern, Locale.getDefault())
        val todayStr = fmt.format(Date())
        val yesterdayStr = fmt.format(Date(System.currentTimeMillis() - 86_400_000L))

        return items.groupBy { fmt.format(Date(it.effectiveTimestampMs)) }
            .map { (key, list) ->
                val label = when {
                    groupBy == TimelineGroupBy.DAY && key == todayStr -> "Today"
                    groupBy == TimelineGroupBy.DAY && key == yesterdayStr -> "Yesterday"
                    else -> key
                }
                TimelineSection(key = key, title = label, items = list)
            }
    }

    fun triggerBackgroundIntelligence(items: List<MediaItem> = _uiState.value.visibleMedia, forceReset: Boolean = false) {
        if (items.isEmpty()) return
        if (indexingJob?.isActive == true && !forceReset) return
        indexingJob?.cancel()
        indexingJob = viewModelScope.launch {
            val existing = if (forceReset) emptyMap() else metadataCache
            val needsIndex = items.count { existing[it.id]?.lastAnalyzedAtMs?.let { t -> t == 0L } ?: true }
            if (needsIndex == 0 && !forceReset) return@launch

            _uiState.update {
                it.copy(
                    dynamicIslandTask = DynamicIslandTask(
                        title = "Indexing Photos Offline",
                        subtitle = "Scanning objects, blur & duplicates locally",
                        progress = 0f
                    )
                )
            }

            intelligenceEngine.indexMediaBatch(
                items = items,
                existingMetadata = existing,
                faceGroupingEnabled = _uiState.value.preferences.faceGroupingEnabled
            ) { processed, total ->
                val frac = if (total > 0) processed.toFloat() / total else 1f
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            title = "On-Device AI Indexing",
                            subtitle = "$processed / $total analyzed locally",
                            progress = frac
                        )
                    )
                }
            }

            _uiState.update {
                it.copy(
                    dynamicIslandTask = DynamicIslandTask(
                        title = "Offline Library Indexed",
                        subtitle = "100% private • 0 bytes uploaded",
                        progress = 1f,
                        isComplete = true
                    )
                )
            }
            delay(2200L)
            _uiState.update { it.copy(dynamicIslandTask = null) }
        }
    }

    // --- Selection ---
    fun toggleSelection(mediaId: Long) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(mediaId)) next.remove(mediaId)
            state.copy(selectedIds = next)
        }
    }

    fun selectItems(ids: Collection<Long>) {
        _uiState.update { it.copy(selectedIds = ids.toSet()) }
    }

    fun toggleGroupSelection(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            val allSelected = ids.all { it in next }
            if (allSelected) {
                next.removeAll(ids.toSet())
            } else {
                next.addAll(ids)
            }
            state.copy(selectedIds = next)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    // --- Search ---
    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun updateSearchFilter(filter: SearchMediaFilter) {
        _uiState.update { it.copy(searchFilter = filter) }
    }

    fun updateSearchSortOrder(order: SearchSortOrder) {
        _uiState.update { it.copy(searchSortOrder = order) }
    }

    // --- Media Actions ---
    fun toggleFavorite(items: List<MediaItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val targetFav = items.any { !it.isFavorite }
            items.forEach { item ->
                val current = dao.getMetadata(item.id)
                if (current == null) {
                    dao.upsertMetadata(MediaMetadataEntity(mediaId = item.id, isFavorite = targetFav))
                } else {
                    dao.setFavorite(item.id, targetFav)
                }
            }
            _events.emit(
                GalleryEvent.ShowMessage(
                    if (targetFav) "Added ${items.size} item(s) to Favorites" else "Removed from Favorites"
                )
            )
        }
    }

    fun markViewed(item: MediaItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val current = dao.getMetadata(item.id)
            if (current == null) {
                dao.upsertMetadata(MediaMetadataEntity(mediaId = item.id, lastViewedAtMs = now))
            } else {
                dao.markViewed(item.id, now)
            }
        }
    }

    suspend fun loadExif(item: MediaItem): ExifMetadata = mediaRepo.readExifMetadata(item)

    fun stripExifAndLocation(item: MediaItem) {
        cleanExifItems(listOf(item), isAuto = false)
    }

    fun triggerContinuousExifScan(
        items: List<MediaItem> = _uiState.value.visibleMedia,
        forceRescan: Boolean = false
    ) {
        val images = items.filter { !it.isVideo }
        if (images.isEmpty()) return
        if (exifScanJob?.isActive == true && !forceRescan) return
        exifScanJob?.cancel()
        exifScanJob = viewModelScope.launch {
            if (forceRescan) {
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            title = "Scanning EXIF & GPS Metadata",
                            subtitle = "0 / ${images.size} photos inspected",
                            progress = 0f
                        )
                    )
                }
            }
            val found = intelligenceEngine.scanExifMetadata(
                items = images,
                existingMetadata = metadataCache,
                forceRescan = forceRescan
            ) { processed, total ->
                if (forceRescan) {
                    _uiState.update {
                        it.copy(
                            dynamicIslandTask = DynamicIslandTask(
                                title = "Scanning EXIF & GPS Metadata",
                                subtitle = "$processed / $total photos inspected",
                                progress = processed.toFloat() / total.coerceAtLeast(1)
                            )
                        )
                    }
                }
            }
            if (forceRescan) {
                _uiState.update { it.copy(dynamicIslandTask = null) }
                _events.emit(
                    GalleryEvent.ShowMessage(
                        if (found > 0) "Found $found photo(s) containing EXIF/GPS metadata"
                        else "All scanned photos are free of EXIF metadata"
                    )
                )
            }
        }
    }

    fun cleanExifItems(items: List<MediaItem>, isAuto: Boolean = false) {
        val targets = items.filter { !it.isVideo }
        if (targets.isEmpty()) return
        if (isAuto && autoExifCleaningInFlight) return
        viewModelScope.launch {
            if (isAuto) autoExifCleaningInFlight = true
            try {
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            title = if (isAuto) "Auto EXIF Cleaner" else "Removing EXIF & GPS",
                            subtitle = "0 / ${targets.size} cleaned",
                            progress = 0f
                        )
                    )
                }
                var cleaned = 0
                targets.forEachIndexed { idx, item ->
                    val uri = mediaRepo.stripLocationAndExifToCopy(item)
                    if (uri != null) {
                        withContext(Dispatchers.IO) {
                            dao.markExifCleaned(item.id)
                        }
                        cleaned++
                    }
                    _uiState.update {
                        it.copy(
                            dynamicIslandTask = DynamicIslandTask(
                                title = if (isAuto) "Auto EXIF Cleaner" else "Removing EXIF & GPS",
                                subtitle = "${idx + 1} / ${targets.size} processed",
                                progress = (idx + 1).toFloat() / targets.size.coerceAtLeast(1)
                            )
                        )
                    }
                }
                if (cleaned > 0) {
                    prefsRepo.setLastExifCleanupMs(System.currentTimeMillis())
                }
                _uiState.update { it.copy(dynamicIslandTask = null) }
                if (cleaned > 0) {
                    _events.emit(
                        GalleryEvent.ShowMessage(
                            "Created $cleaned EXIF-free clean copy(s) in Pictures/GraphiumOS Privacy"
                        )
                    )
                    refreshMedia()
                } else if (!isAuto) {
                    _events.emit(GalleryEvent.ShowMessage("Could not strip EXIF metadata"))
                }
            } finally {
                if (isAuto) autoExifCleaningInFlight = false
            }
        }
    }

    // --- Albums ---
    fun getItemsForAlbum(album: Album): List<MediaItem> {
        val state = _uiState.value
        return when {
            album.isSmartCategory && album.smartCategory != null -> {
                if (album.smartCategory == SmartCategory.VIDEOS) {
                    state.visibleMedia.filter { it.isVideo }
                } else {
                    state.visibleMedia.filter { it.category == album.smartCategory }
                }
            }
            album.isCustom && album.customAlbumId != null -> {
                val ids = state.customAlbumMediaMap[album.customAlbumId].orEmpty()
                state.allMedia.filter { it.id in ids && !it.isTrashed }
            }
            album.bucketId != null -> {
                state.allMedia.filter { it.bucketId == album.bucketId && !it.isTrashed }
            }
            else -> emptyList()
        }
    }

    fun createCustomAlbum(name: String, initialMediaIds: Collection<Long> = emptyList()) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val firstUri = initialMediaIds.firstOrNull()?.let { id ->
                _uiState.value.allMedia.firstOrNull { it.id == id }?.contentUri?.toString()
            }
            val newId = dao.insertCustomAlbum(CustomAlbumEntity(name = trimmed, coverUri = firstUri))
            if (initialMediaIds.isNotEmpty()) {
                dao.addMediaToAlbum(initialMediaIds.map { CustomAlbumMediaCrossRef(newId, it) })
            }
            clearSelection()
            _events.emit(GalleryEvent.ShowMessage("Created album \"$trimmed\""))
        }
    }

    fun renameCustomAlbum(albumId: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.renameCustomAlbum(albumId, trimmed)
            _events.emit(GalleryEvent.ShowMessage("Renamed album to \"$trimmed\""))
        }
    }

    fun deleteCustomAlbum(albumId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.clearCustomAlbumMedia(albumId)
            dao.deleteCustomAlbum(albumId)
            _events.emit(GalleryEvent.ShowMessage("Deleted custom album (original photos preserved)"))
        }
    }

    fun addItemsToCustomAlbum(albumId: Long, mediaIds: Collection<Long>) {
        if (mediaIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.addMediaToAlbum(mediaIds.map { CustomAlbumMediaCrossRef(albumId, it) })
            clearSelection()
            _events.emit(GalleryEvent.ShowMessage("Added ${mediaIds.size} item(s) to album"))
        }
    }

    fun copyItemsToFolder(items: List<MediaItem>, targetFolder: String, deleteOriginalAfter: Boolean = false) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    dynamicIslandTask = DynamicIslandTask(
                        title = if (deleteOriginalAfter) "Moving Media" else "Copying Media",
                        subtitle = "To $targetFolder",
                        progress = 0f
                    )
                )
            }
            var copied = 0
            items.forEachIndexed { idx, item ->
                if (mediaRepo.copyMediaToFolder(item, targetFolder) != null) copied++
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            title = if (deleteOriginalAfter) "Moving Media" else "Copying Media",
                            subtitle = "${idx + 1} / ${items.size}",
                            progress = (idx + 1).toFloat() / items.size
                        )
                    )
                }
            }
            clearSelection()
            _uiState.update { it.copy(dynamicIslandTask = null) }
            refreshMedia()
            _events.emit(GalleryEvent.ShowMessage("Copied $copied item(s) to $targetFolder"))
            if (deleteOriginalAfter && copied > 0) {
                requestPermanentDelete(items)
            }
        }
    }

    fun toggleFolderHidden(bucketId: Long, bucketName: String, hide: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (hide) {
                dao.hideFolder(HiddenFolderEntity(bucketId, bucketName))
                _events.emit(GalleryEvent.ShowMessage("Hidden \"$bucketName\""))
            } else {
                dao.unhideFolder(bucketId)
                _events.emit(GalleryEvent.ShowMessage("Unhidden \"$bucketName\""))
            }
        }
    }

    // --- SAF Import & Export ---
    fun exportAlbumToSaf(items: List<MediaItem>, treeUri: Uri) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(dynamicIslandTask = DynamicIslandTask("Exporting Album", "0 / ${items.size}", 0f))
            }
            val count = mediaRepo.exportItemsToDirectory(items, treeUri) { done, total ->
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            "Exporting Album",
                            "$done / $total exported",
                            done.toFloat() / total.coerceAtLeast(1)
                        )
                    )
                }
            }
            _uiState.update { it.copy(dynamicIslandTask = null) }
            _events.emit(GalleryEvent.ShowMessage("Exported $count item(s) to selected folder"))
        }
    }

    fun importUrisFromSaf(uris: List<Uri>, albumName: String = "Imported") {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(dynamicIslandTask = DynamicIslandTask("Importing Media", "0 / ${uris.size}", 0f))
            }
            val count = mediaRepo.importUrisToAlbum(uris, albumName) { done, total ->
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            "Importing Media",
                            "$done / $total imported",
                            done.toFloat() / total.coerceAtLeast(1)
                        )
                    )
                }
            }
            _uiState.update { it.copy(dynamicIslandTask = null) }
            refreshMedia()
            _events.emit(GalleryEvent.ShowMessage("Imported $count item(s) into $albumName"))
        }
    }

    // --- Private Encrypted Vault ---
    fun setVaultUnlocked(unlocked: Boolean) {
        _uiState.update { it.copy(isVaultUnlocked = unlocked) }
        if (!unlocked) {
            vaultManager.clearTempDecryptedCache()
        }
    }

    fun lockItemsToPrivateVault(items: List<MediaItem>, removeOriginals: Boolean = true) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    dynamicIslandTask = DynamicIslandTask(
                        title = "Encrypting Private Vault",
                        subtitle = "AES-256-GCM hardware keystore",
                        progress = 0f
                    )
                )
            }
            val lockedItems = ArrayList<MediaItem>()
            items.forEachIndexed { idx, item ->
                val albumIds = withContext(Dispatchers.IO) { dao.getAlbumIdsForMedia(item.id) }
                if (vaultManager.lockItemToVault(item, albumIds) != null) {
                    lockedItems.add(item)
                }
                _uiState.update {
                    it.copy(
                        dynamicIslandTask = DynamicIslandTask(
                            title = "Encrypting Private Vault",
                            subtitle = "${idx + 1} / ${items.size} encrypted",
                            progress = (idx + 1).toFloat() / items.size
                        )
                    )
                }
            }
            clearSelection()
            _uiState.update { it.copy(dynamicIslandTask = null) }
            _events.emit(GalleryEvent.ShowMessage("Encrypted ${lockedItems.size} item(s) in Private Vault"))
            if (removeOriginals && lockedItems.isNotEmpty()) {
                requestPermanentDelete(lockedItems)
            }
        }
    }

    fun unlockVaultItem(item: VaultMediaItem) {
        viewModelScope.launch {
            val restoredUri = vaultManager.unlockItemBackToGallery(item)
            if (restoredUri != null) {
                val newMediaId = runCatching { android.content.ContentUris.parseId(restoredUri) }
                    .getOrNull()
                if (newMediaId != null && newMediaId > 0L) {
                    withContext(Dispatchers.IO) {
                        val existingMeta = dao.getMetadata(newMediaId)
                        dao.upsertMetadata(
                            (existingMeta ?: MediaMetadataEntity(mediaId = newMediaId)).copy(
                                isFavorite = item.wasFavorite || (existingMeta?.isFavorite == true),
                                preservedDateTakenMs = item.dateTakenMs.takeIf { it > 0L }
                            )
                        )
                        val validAlbumIds = dao.getAllCustomAlbumIds().toSet()
                        val albumRefs = item.originalCustomAlbumIdsCsv
                            .split(",")
                            .mapNotNull { it.trim().toLongOrNull() }
                            .filter { it in validAlbumIds }
                            .map { albumId -> CustomAlbumMediaCrossRef(albumId, newMediaId) }
                        if (albumRefs.isNotEmpty()) {
                            dao.addMediaToAlbum(albumRefs)
                        }
                    }
                }
                refreshMedia()
                _events.emit(GalleryEvent.ShowMessage("Restored \"${item.originalDisplayName}\" to original location with metadata preserved"))
            } else {
                _events.emit(GalleryEvent.ShowMessage("Failed to unlock item"))
            }
        }
    }

    fun deleteVaultItem(item: VaultMediaItem) {
        viewModelScope.launch {
            vaultManager.deleteVaultItem(item)
            _events.emit(GalleryEvent.ShowMessage("Permanently deleted from Private Vault"))
        }
    }

    // --- Trash & Delete ---
    fun moveItemsToTrash(items: List<MediaItem>, showUndo: Boolean = true) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            val entities = withContext(Dispatchers.IO) {
                items.map { item ->
                    val albumIds = dao.getAlbumIdsForMedia(item.id)
                    TrashItemEntity(
                        mediaId = item.id,
                        uriString = item.contentUri.toString(),
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        bucketName = item.bucketName,
                        sizeBytes = item.sizeBytes,
                        relativePath = item.relativePath,
                        bucketId = item.bucketId,
                        originalDateTakenMs = item.effectiveTimestampMs,
                        originalDateModifiedSec = item.dateModifiedSec,
                        originalDateAddedSec = item.dateAddedSec,
                        customAlbumIdsCsv = albumIds.joinToString(","),
                        wasFavorite = item.isFavorite
                    )
                }
            }
            dao.insertTrashItems(entities)
            clearSelection()
            val trashedIds = entities.map { it.mediaId }
            if (showUndo) {
                _events.emit(
                    GalleryEvent.ShowUndoMessage(
                        message = "Moved ${items.size} item(s) to Trash",
                        actionLabel = "Undo",
                        onUndo = { restoreTrashItems(trashedIds, showUndo = false) }
                    )
                )
            } else {
                _events.emit(GalleryEvent.ShowMessage("Moved ${items.size} item(s) to Trash"))
            }
        }
    }

    fun restoreTrashItems(mediaIds: List<Long>, showUndo: Boolean = true) {
        if (mediaIds.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val snapshots = dao.getTrashItemsByIds(mediaIds)
            if (snapshots.isEmpty()) return@launch
            dao.removeTrashItems(mediaIds)

            val validAlbumIds = dao.getAllCustomAlbumIds().toSet()
            snapshots.forEach { snap ->
                // Preserve exact original date/time and favorite flag in metadata
                val existingMeta = dao.getMetadata(snap.mediaId)
                val preservedTaken = snap.originalDateTakenMs.takeIf { it > 0L }
                    ?: existingMeta?.preservedDateTakenMs
                dao.upsertMetadata(
                    (existingMeta ?: MediaMetadataEntity(mediaId = snap.mediaId)).copy(
                        isFavorite = snap.wasFavorite || (existingMeta?.isFavorite == true),
                        preservedDateTakenMs = preservedTaken
                    )
                )

                // Re-attach item back to its previous custom album(s) if missing
                val albumRefs = snap.customAlbumIdsCsv
                    .split(",")
                    .mapNotNull { it.trim().toLongOrNull() }
                    .filter { it in validAlbumIds }
                    .map { albumId -> CustomAlbumMediaCrossRef(albumId, snap.mediaId) }
                if (albumRefs.isNotEmpty()) {
                    dao.addMediaToAlbum(albumRefs)
                }

                // Best-effort restore MediaStore timestamps if OS modified them
                if (snap.originalDateTakenMs > 0L || snap.originalDateModifiedSec > 0L) {
                    mediaRepo.restoreMediaStoreTimestampsIfPossible(
                        uri = Uri.parse(snap.uriString),
                        dateTakenMs = snap.originalDateTakenMs,
                        dateModifiedSec = snap.originalDateModifiedSec
                    )
                }
            }

            withContext(Dispatchers.Main) {
                refreshMedia()
            }
            if (showUndo) {
                _events.emit(
                    GalleryEvent.ShowUndoMessage(
                        message = "Restored ${snapshots.size} item(s) to original location & album",
                        actionLabel = "Undo",
                        onUndo = { reTrashSnapshots(snapshots) }
                    )
                )
            } else {
                _events.emit(
                    GalleryEvent.ShowMessage(
                        "Restored ${snapshots.size} item(s) to original location & album"
                    )
                )
            }
        }
    }

    private fun reTrashSnapshots(snapshots: List<TrashItemEntity>) {
        if (snapshots.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.insertTrashItems(snapshots)
            _events.emit(
                GalleryEvent.ShowMessage("Moved ${snapshots.size} item(s) back to Trash")
            )
        }
    }

    fun permanentlyDeleteTrashItems(items: List<TrashItemEntity>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            val uris = items.map { Uri.parse(it.uriString) }
            val sender = mediaRepo.buildDeleteIntentSender(uris)
            dao.removeTrashItems(items.map { it.mediaId })
            if (sender != null) {
                _events.emit(GalleryEvent.LaunchIntentSender(sender))
            } else {
                val deleted = mediaRepo.deleteLegacy(uris)
                refreshMedia()
                _events.emit(GalleryEvent.ShowMessage("Permanently deleted $deleted item(s)"))
            }
        }
    }

    fun requestPermanentDelete(items: List<MediaItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            val uris = items.map { it.contentUri }
            val sender = mediaRepo.buildDeleteIntentSender(uris)
            clearSelection()
            if (sender != null) {
                _events.emit(GalleryEvent.LaunchIntentSender(sender))
            } else {
                val deleted = mediaRepo.deleteLegacy(uris)
                refreshMedia()
                _events.emit(GalleryEvent.ShowMessage("Deleted $deleted item(s)"))
            }
        }
    }

    fun buildShareIntent(items: List<MediaItem>) = mediaRepo.createShareIntent(items)

    // --- Preferences ---
    fun setThemeMode(mode: ThemeMode, onSaved: (() -> Unit)? = null) = viewModelScope.launch {
        prefsRepo.setThemeMode(mode)
        onSaved?.invoke()
    }
    fun setUseDynamicColor(enabled: Boolean, onSaved: (() -> Unit)? = null) = viewModelScope.launch {
        prefsRepo.setUseDynamicColor(enabled)
        onSaved?.invoke()
    }
    fun setGridColumns(columns: Int) = viewModelScope.launch { prefsRepo.setGridColumns(columns) }
    fun setLayoutMode(mode: LayoutMode) = viewModelScope.launch { prefsRepo.setLayoutMode(mode) }
    fun setGroupBy(groupBy: TimelineGroupBy) = viewModelScope.launch { prefsRepo.setGroupBy(groupBy) }
    fun setShowHiddenAlbums(show: Boolean) = viewModelScope.launch { prefsRepo.setShowHiddenAlbums(show) }
    fun setOnDeviceAiEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setOnDeviceAiEnabled(enabled)
        if (enabled) triggerBackgroundIntelligence()
    }
    fun setFaceGroupingEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setFaceGroupingEnabled(enabled)
    }

    fun setExifRemovalMode(mode: ExifRemovalMode) = viewModelScope.launch {
        prefsRepo.setExifRemovalMode(mode)
        val interval = _uiState.value.preferences.exifScheduleInterval
        ExifCleanupScheduler.syncSchedule(app, mode, interval)
        when (mode) {
            ExifRemovalMode.MANUAL -> _events.emit(GalleryEvent.ShowMessage("EXIF removal set to Manual"))
            ExifRemovalMode.AUTO -> {
                _events.emit(GalleryEvent.ShowMessage("Auto EXIF cleaner enabled"))
                val pending = _uiState.value.exifMediaItems
                if (pending.isNotEmpty()) cleanExifItems(pending, isAuto = true)
            }
            ExifRemovalMode.SCHEDULED -> {
                _events.emit(GalleryEvent.ShowMessage("Scheduled EXIF cleanup active (${interval.label})"))
            }
        }
    }

    fun setExifScheduleInterval(interval: ExifScheduleInterval) = viewModelScope.launch {
        prefsRepo.setExifScheduleInterval(interval)
        val mode = _uiState.value.preferences.exifRemovalMode
        ExifCleanupScheduler.syncSchedule(app, mode, interval)
        if (mode == ExifRemovalMode.SCHEDULED) {
            _events.emit(GalleryEvent.ShowMessage("EXIF cleanup schedule: ${interval.label}"))
        }
    }

    override fun onCleared() {
        super.onCleared()
        vaultManager.clearTempDecryptedCache()
    }
}
