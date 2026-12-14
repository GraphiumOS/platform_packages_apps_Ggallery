package com.graphium.gallery.ui.viewer

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil3.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import com.graphium.gallery.GalleryApplication
import com.graphium.gallery.R
import com.graphium.gallery.data.local.CustomAlbumMediaCrossRef
import com.graphium.gallery.data.local.MediaMetadataEntity
import com.graphium.gallery.data.local.TrashItemEntity
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MediaType
import com.graphium.gallery.data.repository.MediaStoreRepository
import com.graphium.gallery.databinding.ActivityMediaViewerBinding
import com.graphium.gallery.databinding.ItemViewerPageBinding
import com.graphium.gallery.databinding.SheetExifDetailsBinding
import com.graphium.gallery.ui.editor.PhotoEditorActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MediaViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMediaViewerBinding
    private lateinit var app: GalleryApplication

    private val items = ArrayList<MediaItem>()
    private lateinit var pagerAdapter: ViewerPagerAdapter

    private var exoPlayer: ExoPlayer? = null
    private var activeVideoHolder: ViewerPagerAdapter.PageVH? = null
    private var videoProgressJob: Job? = null
    private var slideshowJob: Job? = null

    private var chromeVisible = true
    private var isSlideshowRunning = false
    private var isMuted = false
    private var subtitlesEnabled = true
    private var playbackSpeedIndex = 1 // 1.0x
    private val speedOptions = floatArrayOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)
    private var userSeeking = false

    private val editorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            ViewerSessionHolder.onLibraryMutated?.invoke()
            Toast.makeText(this, "Edited copy saved to Gallery", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        app = application as GalleryApplication
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMediaViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val nightFlags = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isLightSystem = nightFlags != Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLightSystem
            isAppearanceLightNavigationBars = isLightSystem
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.viewerRoot) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.viewerTopBar.setPadding(
                binding.viewerTopBar.paddingLeft,
                sys.top + dp(8),
                binding.viewerTopBar.paddingRight,
                dp(12)
            )
            binding.viewerBottomBar.setPadding(
                binding.viewerBottomBar.paddingLeft,
                dp(14),
                binding.viewerBottomBar.paddingRight,
                sys.bottom + dp(12)
            )
            insets
        }

        loadSessionItems()
        if (items.isEmpty()) {
            finish()
            return
        }

        val startIndex = intent.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, items.lastIndex)
        val autoSlideshow = intent.getBooleanExtra(EXTRA_START_SLIDESHOW, false)

        pagerAdapter = ViewerPagerAdapter()
        binding.viewerPager.adapter = pagerAdapter
        binding.viewerPager.setCurrentItem(startIndex, false)
        binding.viewerPager.offscreenPageLimit = 1

        binding.viewerPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                onCurrentPageChanged(position)
            }
        })

        setupControls()
        onCurrentPageChanged(startIndex)

        if (autoSlideshow) {
            startSlideshow()
        }
    }

    private fun loadSessionItems() {
        val externalUriStr = intent.getStringExtra(EXTRA_EXTERNAL_URI)
        if (!externalUriStr.isNullOrBlank()) {
            val uri = Uri.parse(externalUriStr)
            val mime = intent.getStringExtra(EXTRA_EXTERNAL_MIME)
                ?: contentResolver.getType(uri)
                ?: "image/*"
            val name = intent.getStringExtra(EXTRA_EXTERNAL_NAME) ?: "Media"
            val mediaType = when {
                mime.startsWith("video/") -> MediaType.VIDEO
                mime.contains("gif", ignoreCase = true) -> MediaType.GIF
                else -> MediaType.IMAGE
            }
            items.add(
                MediaItem(
                    id = -1L,
                    contentUri = uri,
                    displayName = name,
                    mimeType = mime,
                    mediaType = mediaType,
                    sizeBytes = 0L,
                    width = 0,
                    height = 0,
                    durationMs = 0L,
                    dateAddedSec = System.currentTimeMillis() / 1000L,
                    dateModifiedSec = System.currentTimeMillis() / 1000L,
                    dateTakenMs = System.currentTimeMillis(),
                    bucketId = 0L,
                    bucketName = "External",
                    relativePath = ""
                )
            )
        } else {
            items.addAll(ViewerSessionHolder.items)
        }
    }

    private fun currentItem(): MediaItem? {
        val idx = binding.viewerPager.currentItem
        return items.getOrNull(idx)
    }

    private fun setupControls() {
        binding.btnViewerBack.setOnClickListener { finish() }
        binding.tvSlideshowBanner.setOnClickListener { stopSlideshow() }

        binding.btnViewerMenu.setOnClickListener { anchor ->
            showViewerOverflowMenu(anchor)
        }

        binding.btnViewerShare.setOnClickListener {
            val item = currentItem() ?: return@setOnClickListener
            val share = app.mediaRepository.createShareIntent(listOf(item))
            if (share != null) {
                startActivity(Intent.createChooser(share, "Share via"))
            }
        }

        binding.btnViewerEdit.setOnClickListener {
            val item = currentItem() ?: return@setOnClickListener
            if (item.isVideo) {
                Toast.makeText(this, "Photo editor supports images", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            stopSlideshow()
            val editIntent = PhotoEditorActivity.createIntent(this, item.contentUri, item.displayName)
            editorLauncher.launch(editIntent)
        }

        binding.btnViewerFavorite.setOnClickListener {
            toggleCurrentFavorite()
        }

        binding.btnViewerDelete.setOnClickListener {
            val idx = binding.viewerPager.currentItem
            val item = items.getOrNull(idx) ?: return@setOnClickListener
            if (item.id < 0L) {
                finish()
                return@setOnClickListener
            }
            // If this is the last item in the viewer, hand off to MainActivity so the themed Undo Snackbar stays visible
            if (items.size <= 1 && ViewerSessionHolder.onTrashRequestedWithUndo != null) {
                ViewerSessionHolder.onTrashRequestedWithUndo?.invoke(item)
                finish()
                return@setOnClickListener
            }

            lifecycleScope.launch(Dispatchers.IO) {
                val dao = app.database.galleryDao()
                val albumIds = dao.getAlbumIdsForMedia(item.id)
                val snapshot = TrashItemEntity(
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
                dao.insertTrashItems(listOf(snapshot))
                withContext(Dispatchers.Main) {
                    removeCurrentItemFromPager(idx)
                    ViewerSessionHolder.onLibraryMutated?.invoke()
                    showThemedUndoSnackbar("Moved to Trash") {
                        undoViewerTrash(item, snapshot, idx)
                    }
                }
            }
        }

        // Video controls
        binding.btnVideoPlayPause.setOnClickListener {
            val p = exoPlayer ?: return@setOnClickListener
            if (p.isPlaying) p.pause() else p.play()
            updateVideoPlayPauseIcon()
        }

        binding.btnVideoSpeed.setOnClickListener {
            playbackSpeedIndex = (playbackSpeedIndex + 1) % speedOptions.size
            val speed = speedOptions[playbackSpeedIndex]
            exoPlayer?.setPlaybackSpeed(speed)
            binding.btnVideoSpeed.text = "${speed}x"
        }

        binding.btnVideoSubtitles.setOnClickListener {
            subtitlesEnabled = !subtitlesEnabled
            applySubtitlePreference()
            binding.btnVideoSubtitles.text = if (subtitlesEnabled) "CC: On" else "CC: Off"
        }

        binding.btnVideoMute.setOnClickListener {
            isMuted = !isMuted
            exoPlayer?.volume = if (isMuted) 0f else 1f
            binding.btnVideoMute.text = if (isMuted) "Muted" else "Sound"
        }

        binding.seekVideo.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = exoPlayer?.duration?.takeIf { it > 0L } ?: return
                    val target = (dur * progress) / 1000L
                    binding.tvVideoPos.text = MediaStoreRepository.formatDuration(target)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val dur = exoPlayer?.duration?.takeIf { it > 0L } ?: 0L
                val progress = seekBar?.progress ?: 0
                if (dur > 0L) {
                    exoPlayer?.seekTo((dur * progress) / 1000L)
                }
                userSeeking = false
            }
        })
    }

    private fun showViewerOverflowMenu(anchor: View) {
        val item = currentItem() ?: return
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, MENU_INFO, 0, "Details & EXIF")
        if (!item.isVideo) {
            popup.menu.add(0, MENU_STRIP_EXIF, 1, "Remove Location & EXIF (Clean Copy)")
        }
        if (item.id >= 0L) {
            popup.menu.add(0, MENU_VAULT, 2, "Lock in Private Vault (AES-256)")
            popup.menu.add(
                0,
                MENU_FAVORITE,
                3,
                if (item.isFavorite) "Remove from Favorites" else "Add to Favorites"
            )
        }
        popup.menu.add(
            0,
            MENU_SLIDESHOW,
            4,
            if (isSlideshowRunning) "Stop Slideshow" else "Start Slideshow"
        )
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                MENU_INFO -> {
                    showExifSheet(item)
                    true
                }
                MENU_STRIP_EXIF -> {
                    stripExifForCurrentItem(item)
                    true
                }
                MENU_VAULT -> {
                    lockCurrentItemToVault()
                    true
                }
                MENU_FAVORITE -> {
                    toggleCurrentFavorite()
                    true
                }
                MENU_SLIDESHOW -> {
                    if (isSlideshowRunning) stopSlideshow() else startSlideshow()
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun toggleCurrentFavorite() {
        val idx = binding.viewerPager.currentItem
        val item = items.getOrNull(idx) ?: return
        if (item.id < 0L) return
        val nextFav = !item.isFavorite
        items[idx] = item.copy(isFavorite = nextFav)
        updateFavoriteIcon(nextFav)
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = app.database.galleryDao()
            if (dao.getMetadata(item.id) == null) {
                dao.upsertMetadata(MediaMetadataEntity(mediaId = item.id, isFavorite = nextFav))
            } else {
                dao.setFavorite(item.id, nextFav)
            }
        }
        Toast.makeText(
            this,
            if (nextFav) "Added to Favorites" else "Removed from Favorites",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun lockCurrentItemToVault() {
        val idx = binding.viewerPager.currentItem
        val item = items.getOrNull(idx) ?: return
        if (item.id < 0L) {
            Toast.makeText(this, "Item is already in Private Vault or external", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val locked = app.privateVaultManager.lockItemToVault(item)
            if (locked != null) {
                Toast.makeText(
                    this@MediaViewerActivity,
                    "Encrypted copy stored in Private Vault (AES-256)",
                    Toast.LENGTH_SHORT
                ).show()
                removeCurrentItemFromPager(idx)
                ViewerSessionHolder.onLibraryMutated?.invoke()
            } else {
                Toast.makeText(this@MediaViewerActivity, "Vault encryption failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun stripExifForCurrentItem(item: MediaItem) {
        lifecycleScope.launch {
            val cleanUri = app.mediaRepository.stripLocationAndExifToCopy(item)
            if (cleanUri != null) {
                ViewerSessionHolder.onLibraryMutated?.invoke()
                Toast.makeText(
                    this@MediaViewerActivity,
                    "Saved clean copy without GPS/EXIF to Pictures/GraphiumOS Privacy",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(
                    this@MediaViewerActivity,
                    "Could not strip EXIF metadata",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun removeCurrentItemFromPager(index: Int) {
        releasePlayer()
        if (index in items.indices) {
            items.removeAt(index)
            pagerAdapter.notifyItemRemoved(index)
        }
        if (items.isEmpty()) {
            finish()
        } else {
            val nextIdx = binding.viewerPager.currentItem.coerceIn(0, items.lastIndex)
            onCurrentPageChanged(nextIdx)
        }
    }

    private fun undoViewerTrash(item: MediaItem, snapshot: TrashItemEntity, originalIndex: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            val dao = app.database.galleryDao()
            dao.removeTrashItems(listOf(snapshot.mediaId))
            val existingMeta = dao.getMetadata(snapshot.mediaId)
            dao.upsertMetadata(
                (existingMeta ?: MediaMetadataEntity(mediaId = snapshot.mediaId)).copy(
                    isFavorite = snapshot.wasFavorite || (existingMeta?.isFavorite == true),
                    preservedDateTakenMs = snapshot.originalDateTakenMs.takeIf { it > 0L }
                        ?: existingMeta?.preservedDateTakenMs
                )
            )
            val validAlbumIds = dao.getAllCustomAlbumIds().toSet()
            val albumRefs = snapshot.customAlbumIdsCsv
                .split(",")
                .mapNotNull { it.trim().toLongOrNull() }
                .filter { it in validAlbumIds }
                .map { albumId -> CustomAlbumMediaCrossRef(albumId, snapshot.mediaId) }
            if (albumRefs.isNotEmpty()) {
                dao.addMediaToAlbum(albumRefs)
            }
            withContext(Dispatchers.Main) {
                val insertIdx = originalIndex.coerceIn(0, items.size)
                items.add(insertIdx, item)
                pagerAdapter.notifyItemInserted(insertIdx)
                binding.viewerPager.setCurrentItem(insertIdx, false)
                onCurrentPageChanged(insertIdx)
                ViewerSessionHolder.onLibraryMutated?.invoke()
            }
        }
    }

    private fun showThemedUndoSnackbar(message: String, onUndo: () -> Unit) {
        val bg = MaterialColors.getColor(
            binding.viewerRoot,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
            Color.DKGRAY
        )
        val text = MaterialColors.getColor(
            binding.viewerRoot,
            com.google.android.material.R.attr.colorOnSurface,
            Color.WHITE
        )
        val accent = MaterialColors.getColor(
            binding.viewerRoot,
            androidx.appcompat.R.attr.colorPrimary,
            Color.parseColor("#60A5FA")
        )
        Snackbar.make(binding.viewerRoot, message, Snackbar.LENGTH_LONG)
            .setAnchorView(binding.viewerBottomBar)
            .setBackgroundTint(bg)
            .setTextColor(text)
            .setActionTextColor(accent)
            .setAction("Undo") { onUndo() }
            .show()
    }

    private fun onCurrentPageChanged(position: Int) {
        val item = items.getOrNull(position) ?: return
        binding.tvViewerName.text = item.displayName
        binding.tvViewerCounter.text = "${position + 1} / ${items.size} • ${item.bucketName}"
        updateFavoriteIcon(item.isFavorite)
        binding.btnViewerEdit.visibility = if (item.isVideo) View.GONE else View.VISIBLE

        // Record recently viewed
        if (item.id > 0L) {
            lifecycleScope.launch(Dispatchers.IO) {
                val dao = app.database.galleryDao()
                val now = System.currentTimeMillis()
                if (dao.getMetadata(item.id) == null) {
                    dao.upsertMetadata(MediaMetadataEntity(mediaId = item.id, lastViewedAtMs = now))
                } else {
                    dao.markViewed(item.id, now)
                }
            }
        }

        // Bind ExoPlayer if video, otherwise release
        if (item.isVideo) {
            binding.videoControlsBar.visibility = if (chromeVisible) View.VISIBLE else View.GONE
            binding.viewerPager.post { attachVideoToCurrentPage(position, item) }
        } else {
            releasePlayer()
            binding.videoControlsBar.visibility = View.GONE
        }
    }

    private fun attachVideoToCurrentPage(position: Int, item: MediaItem) {
        releasePlayer()
        val rv = binding.viewerPager.getChildAt(0) as? RecyclerView ?: return
        val vh = rv.findViewHolderForAdapterPosition(position) as? ViewerPagerAdapter.PageVH ?: return
        activeVideoHolder = vh

        val player = ExoPlayer.Builder(this).build().also { exoPlayer = it }
        vh.binding.playerView.player = player
        player.setMediaItem(ExoMediaItem.fromUri(item.contentUri))
        player.volume = if (isMuted) 0f else 1f
        player.setPlaybackSpeed(speedOptions[playbackSpeedIndex])
        applySubtitlePreference()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateVideoPlayPauseIcon()
            }
        })
        player.prepare()
        player.playWhenReady = true

        binding.btnVideoSpeed.text = "${speedOptions[playbackSpeedIndex]}x"
        binding.btnVideoSubtitles.text = if (subtitlesEnabled) "CC: On" else "CC: Off"
        binding.btnVideoMute.text = if (isMuted) "Muted" else "Sound"
        updateVideoPlayPauseIcon()

        videoProgressJob?.cancel()
        videoProgressJob = lifecycleScope.launch {
            while (isActive) {
                val p = exoPlayer ?: break
                val dur = p.duration.takeIf { it > 0L } ?: item.durationMs.coerceAtLeast(1L)
                val pos = p.currentPosition.coerceIn(0L, dur)
                if (!userSeeking) {
                    binding.tvVideoPos.text = MediaStoreRepository.formatDuration(pos)
                    binding.tvVideoDur.text = MediaStoreRepository.formatDuration(dur)
                    binding.seekVideo.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                }
                delay(250L)
            }
        }
    }

    private fun applySubtitlePreference() {
        val player = exoPlayer ?: return
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
            .build()
    }

    private fun updateVideoPlayPauseIcon() {
        val playing = exoPlayer?.isPlaying == true
        binding.btnVideoPlayPause.setImageResource(
            if (playing) R.drawable.ic_pause else R.drawable.ic_play
        )
    }

    private fun releasePlayer() {
        videoProgressJob?.cancel()
        videoProgressJob = null
        activeVideoHolder?.binding?.playerView?.player = null
        activeVideoHolder = null
        exoPlayer?.release()
        exoPlayer = null
    }

    private fun toggleChrome() {
        if (isSlideshowRunning) {
            stopSlideshow()
            return
        }
        chromeVisible = !chromeVisible
        val vis = if (chromeVisible) View.VISIBLE else View.GONE
        binding.viewerTopBar.visibility = vis
        binding.viewerBottomBar.visibility = vis
        val isVideo = currentItem()?.isVideo == true
        binding.videoControlsBar.visibility = if (chromeVisible && isVideo) View.VISIBLE else View.GONE

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (chromeVisible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun startSlideshow() {
        if (items.size <= 1) {
            Toast.makeText(this, "Need at least 2 items for slideshow", Toast.LENGTH_SHORT).show()
            return
        }
        isSlideshowRunning = true
        chromeVisible = false
        binding.viewerTopBar.visibility = View.GONE
        binding.viewerBottomBar.visibility = View.GONE
        binding.videoControlsBar.visibility = View.GONE
        binding.tvSlideshowBanner.visibility = View.VISIBLE

        slideshowJob?.cancel()
        slideshowJob = lifecycleScope.launch {
            while (isActive && isSlideshowRunning) {
                delay(3500L)
                val next = (binding.viewerPager.currentItem + 1) % items.size
                binding.viewerPager.setCurrentItem(next, true)
            }
        }
    }

    private fun stopSlideshow() {
        isSlideshowRunning = false
        slideshowJob?.cancel()
        slideshowJob = null
        binding.tvSlideshowBanner.visibility = View.GONE
        chromeVisible = true
        binding.viewerTopBar.visibility = View.VISIBLE
        binding.viewerBottomBar.visibility = View.VISIBLE
        if (currentItem()?.isVideo == true) {
            binding.videoControlsBar.visibility = View.VISIBLE
        }
    }

    private fun updateFavoriteIcon(isFavorite: Boolean) {
        binding.btnViewerFavorite.setImageResource(
            if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
        val tint = if (isFavorite) {
            ContextCompat.getColor(this, R.color.favorite_red)
        } else {
            MaterialColors.getColor(
                binding.btnViewerFavorite,
                com.google.android.material.R.attr.colorOnSurface
            )
        }
        binding.btnViewerFavorite.setColorFilter(tint)
    }

    private fun showExifSheet(item: MediaItem) {
        val dialog = BottomSheetDialog(this)
        val sheetBinding = SheetExifDetailsBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        sheetBinding.tvExifBody.text = "Reading local EXIF metadata..."
        sheetBinding.btnStripExif.visibility = if (item.isVideo) View.GONE else View.VISIBLE

        lifecycleScope.launch {
            val exif = app.mediaRepository.readExifMetadata(item)
            val lines = buildList {
                add("File: ${exif.fileName}")
                add("Date: ${exif.dateTaken}")
                add("Dimensions: ${exif.dimensions} (${exif.fileSizeFormatted})")
                add("Type: ${exif.mimeType}")
                add("Path: ${exif.path}")
                exif.durationFormatted?.let { add("Duration: $it") }
                exif.cameraMakeModel?.let { add("Camera: $it") }
                val optics = listOfNotNull(
                    exif.aperture,
                    exif.exposureTime,
                    exif.iso,
                    exif.focalLength
                ).joinToString(" • ")
                if (optics.isNotEmpty()) add("Optics: $optics")
                if (exif.latitude != null && exif.longitude != null) {
                    add(
                        String.format(
                            java.util.Locale.US,
                            "GPS: %.5f, %.5f",
                            exif.latitude,
                            exif.longitude
                        )
                    )
                } else {
                    add("GPS: None (No location embedded)")
                }
            }
            sheetBinding.tvExifBody.text = lines.joinToString("\n")
            sheetBinding.tvExifTags.text = if (item.detectedTags.isNotEmpty()) {
                "Offline AI Tags: ${item.detectedTags.joinToString(", ")}"
            } else {
                "Offline AI Tags: Not yet indexed"
            }
        }

        sheetBinding.btnStripExif.setOnClickListener {
            sheetBinding.btnStripExif.isEnabled = false
            sheetBinding.btnStripExif.text = "Saving clean privacy copy..."
            lifecycleScope.launch {
                val cleanUri = app.mediaRepository.stripLocationAndExifToCopy(item)
                if (cleanUri != null) {
                    ViewerSessionHolder.onLibraryMutated?.invoke()
                    Toast.makeText(
                        this@MediaViewerActivity,
                        "Saved clean copy without GPS/EXIF to Pictures/GraphiumOS Privacy",
                        Toast.LENGTH_LONG
                    ).show()
                    dialog.dismiss()
                } else {
                    sheetBinding.btnStripExif.isEnabled = true
                    sheetBinding.btnStripExif.text = "Remove Location & EXIF (Save Clean Copy)"
                    Toast.makeText(
                        this@MediaViewerActivity,
                        "Could not strip metadata",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        dialog.show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onPause() {
        super.onPause()
        exoPlayer?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopSlideshow()
        releasePlayer()
    }

    private inner class ViewerPagerAdapter : RecyclerView.Adapter<ViewerPagerAdapter.PageVH>() {

        inner class PageVH(val binding: ItemViewerPageBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
            val b = ItemViewerPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return PageVH(b)
        }

        override fun onBindViewHolder(holder: PageVH, position: Int) {
            val item = items[position]
            if (item.isVideo) {
                holder.binding.zoomableImage.visibility = View.GONE
                holder.binding.playerView.visibility = View.VISIBLE
                holder.binding.playerView.setOnClickListener { toggleChrome() }
            } else {
                holder.binding.playerView.visibility = View.GONE
                holder.binding.playerView.player = null
                holder.binding.zoomableImage.visibility = View.VISIBLE
                holder.binding.zoomableImage.resetZoom()
                holder.binding.zoomableImage.onSingleTap = { toggleChrome() }
                holder.binding.zoomableImage.load(item.contentUri)
            }
        }
    }

    companion object {
        private const val MENU_INFO = 1
        private const val MENU_STRIP_EXIF = 2
        private const val MENU_VAULT = 3
        private const val MENU_FAVORITE = 4
        private const val MENU_SLIDESHOW = 5

        private const val EXTRA_START_INDEX = "extra_start_index"
        private const val EXTRA_START_SLIDESHOW = "extra_start_slideshow"
        private const val EXTRA_EXTERNAL_URI = "extra_external_uri"
        private const val EXTRA_EXTERNAL_MIME = "extra_external_mime"
        private const val EXTRA_EXTERNAL_NAME = "extra_external_name"

        fun createIntent(
            context: Context,
            startIndex: Int,
            startSlideshow: Boolean = false
        ): Intent = Intent(context, MediaViewerActivity::class.java).apply {
            putExtra(EXTRA_START_INDEX, startIndex)
            putExtra(EXTRA_START_SLIDESHOW, startSlideshow)
        }

        fun createExternalIntent(
            context: Context,
            uri: Uri,
            mimeType: String?,
            displayName: String = "Shared Media"
        ): Intent = Intent(context, MediaViewerActivity::class.java).apply {
            putExtra(EXTRA_EXTERNAL_URI, uri.toString())
            putExtra(EXTRA_EXTERNAL_MIME, mimeType)
            putExtra(EXTRA_EXTERNAL_NAME, displayName)
        }
    }
}
