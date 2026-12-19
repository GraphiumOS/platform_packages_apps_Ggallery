package com.graphium.gallery.ui.fragments

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.graphium.gallery.data.local.TrashItemEntity
import com.graphium.gallery.data.model.ExifRemovalMode
import com.graphium.gallery.data.model.ExifScheduleInterval
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.VaultMediaItem
import com.graphium.gallery.data.repository.MediaStoreRepository
import com.graphium.gallery.databinding.FragmentCollectionsBinding
import com.graphium.gallery.ui.adapters.MediaFeedRow
import com.graphium.gallery.ui.adapters.MediaTimelineAdapter
import com.graphium.gallery.ui.adapters.UtilityRowAdapter
import com.graphium.gallery.ui.adapters.UtilityRowItem
import com.graphium.gallery.ui.state.GalleryUiState
import com.graphium.gallery.ui.state.GalleryViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CollectionsFragment : Fragment() {

    enum class SubPage(val title: String) {
        HUB("Configs"),
        EXIF_PRIVACY("EXIF & GPS Privacy Scanner"),
        FAVORITES("Favorites"),
        RECENTLY_VIEWED("Recently Viewed"),
        PRIVATE_VAULT("Private Vault (AES-256)"),
        DUPLICATES("Duplicate & Similar Photos"),
        BLURRY("Blurry & Low-Quality Shots"),
        HIDDEN_ALBUMS("Hidden Albums"),
        TRASH("Trash")
    }

    private var _binding: FragmentCollectionsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: GalleryViewModel by activityViewModels()
    private val host: GalleryHostCallbacks? get() = activity as? GalleryHostCallbacks

    private var activePage: SubPage = SubPage.HUB
    private var lastState: GalleryUiState? = null
    private var updatingSettingsControls = false
    private var isTrashSelectionMode = false
    private val selectedTrashIds = linkedSetOf<Long>()

    private val vaultThumbCache = HashMap<Long, Bitmap>()
    private var lastSuggestionsSignature = ""
    private val timeFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())

    private lateinit var mediaGridAdapter: MediaTimelineAdapter
    private lateinit var utilityRowAdapter: UtilityRowAdapter
    private lateinit var exifRowAdapter: UtilityRowAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCollectionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        mediaGridAdapter = MediaTimelineAdapter(
            onMediaClick = { item -> handleGridClick(item) },
            onMediaLongClick = { item -> viewModel.toggleSelection(item.id) }
        )
        utilityRowAdapter = UtilityRowAdapter()
        exifRowAdapter = UtilityRowAdapter()

        binding.rvExifPhotos.layoutManager = LinearLayoutManager(requireContext())
        binding.rvExifPhotos.adapter = exifRowAdapter

        binding.btnColBack.setOnClickListener { navigateTo(SubPage.HUB) }

        // Hub cards
        binding.cardFavorites.setOnClickListener { navigateTo(SubPage.FAVORITES) }
        binding.cardRecentlyViewed.setOnClickListener { navigateTo(SubPage.RECENTLY_VIEWED) }
        binding.cardTrash.setOnClickListener { navigateTo(SubPage.TRASH) }
        binding.cardExifScanner.setOnClickListener { navigateTo(SubPage.EXIF_PRIVACY) }
        binding.cardDuplicates.setOnClickListener { navigateTo(SubPage.DUPLICATES) }
        binding.cardBlurry.setOnClickListener { navigateTo(SubPage.BLURRY) }
        binding.cardHiddenAlbums.setOnClickListener { navigateTo(SubPage.HIDDEN_ALBUMS) }

        binding.cardPrivateVault.setOnClickListener {
            if (lastState?.isVaultUnlocked == true) {
                navigateTo(SubPage.PRIVATE_VAULT)
            } else {
                host?.requestVaultAuthentication {
                    viewModel.setVaultUnlocked(true)
                    navigateTo(SubPage.PRIVATE_VAULT)
                }
            }
        }

        setupExifScannerListeners()
        setupConfigControlsListeners()
        setupTrashSelectionListeners()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    lastState = state
                    renderState(state)
                }
            }
        }
    }

    fun handleBackPressed(): Boolean {
        if (activePage == SubPage.TRASH && (isTrashSelectionMode || selectedTrashIds.isNotEmpty())) {
            exitTrashSelectionMode()
            return true
        }
        if (activePage != SubPage.HUB) {
            exitTrashSelectionMode()
            navigateTo(SubPage.HUB)
            return true
        }
        return false
    }

    private fun exitTrashSelectionMode() {
        isTrashSelectionMode = false
        selectedTrashIds.clear()
        lastState?.let { renderState(it) }
    }

    private fun navigateTo(page: SubPage) {
        if (page != SubPage.TRASH) {
            isTrashSelectionMode = false
            selectedTrashIds.clear()
        }
        activePage = page
        lastState?.let { renderState(it) }
    }

    private fun handleGridClick(item: MediaItem) {
        val state = lastState ?: return
        if (host?.isPickMode() == true) {
            host?.finishPickItem(item)
            return
        }
        if (state.isSelectionMode) {
            viewModel.toggleSelection(item.id)
            return
        }
        val items = mediaGridAdapter.getMediaItemsOnly()
        val idx = items.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        host?.openMediaViewer(items, idx, startSlideshow = false)
    }

    private fun setupExifScannerListeners() {
        binding.chipExifManual.setOnClickListener {
            if (!updatingSettingsControls) viewModel.setExifRemovalMode(ExifRemovalMode.MANUAL)
        }
        binding.chipExifAuto.setOnClickListener {
            if (!updatingSettingsControls) viewModel.setExifRemovalMode(ExifRemovalMode.AUTO)
        }
        binding.chipExifScheduled.setOnClickListener {
            if (!updatingSettingsControls) viewModel.setExifRemovalMode(ExifRemovalMode.SCHEDULED)
        }

        binding.chipExifDaily.setOnClickListener {
            if (!updatingSettingsControls) viewModel.setExifScheduleInterval(ExifScheduleInterval.DAILY)
        }
        binding.chipExif3Days.setOnClickListener {
            if (!updatingSettingsControls) viewModel.setExifScheduleInterval(ExifScheduleInterval.EVERY_3_DAYS)
        }
        binding.chipExifWeekly.setOnClickListener {
            if (!updatingSettingsControls) viewModel.setExifScheduleInterval(ExifScheduleInterval.WEEKLY)
        }

        binding.btnExifScanNow.setOnClickListener {
            viewModel.triggerContinuousExifScan(forceRescan = true)
        }

        binding.btnExifCleanAll.setOnClickListener {
            val items = lastState?.exifMediaItems.orEmpty()
            if (items.isNotEmpty()) {
                viewModel.cleanExifItems(items, isAuto = false)
            } else {
                host?.showMessage("No EXIF photos to clean")
            }
        }
    }

    private fun setupConfigControlsListeners() {
        binding.sliderGridColumns.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val cols = value.toInt().coerceIn(2, 6)
                binding.tvGridDensityLabel.text = "Grid Density: $cols columns"
                viewModel.setGridColumns(cols)
            }
        }

        binding.switchOnDeviceAi.setOnCheckedChangeListener { _, isChecked ->
            if (!updatingSettingsControls) viewModel.setOnDeviceAiEnabled(isChecked)
        }

        binding.switchFaceGrouping.setOnCheckedChangeListener { _, isChecked ->
            if (!updatingSettingsControls) viewModel.setFaceGroupingEnabled(isChecked)
        }

        binding.btnReindexOffline.setOnClickListener {
            viewModel.triggerBackgroundIntelligence(forceReset = true)
            host?.showMessage("Running full offline AI index...")
        }
    }

    private fun setupTrashSelectionListeners() {
        binding.btnTrashSelClose.setOnClickListener {
            exitTrashSelectionMode()
        }
        binding.btnTrashSelAll.setOnClickListener {
            val allIds = lastState?.trashItems.orEmpty().map { it.mediaId }
            if (allIds.isNotEmpty() && allIds.all { it in selectedTrashIds }) {
                selectedTrashIds.clear()
            } else {
                selectedTrashIds.clear()
                selectedTrashIds.addAll(allIds)
            }
            lastState?.let { renderState(it) }
        }
        binding.btnTrashSelRestore.setOnClickListener {
            val ids = selectedTrashIds.toList()
            if (ids.isEmpty()) {
                host?.showMessage("Select items to restore")
                return@setOnClickListener
            }
            exitTrashSelectionMode()
            viewModel.restoreTrashItems(ids)
        }
        binding.btnTrashSelDelete.setOnClickListener {
            val selectedItems = lastState?.trashItems.orEmpty().filter { it.mediaId in selectedTrashIds }
            if (selectedItems.isEmpty()) {
                host?.showMessage("Select items to permanently delete")
                return@setOnClickListener
            }
            confirmPermanentTrashDelete(selectedItems)
        }
    }

    private fun confirmPermanentTrashDelete(items: List<TrashItemEntity>) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete Permanently?")
            .setMessage("Permanently delete ${items.size} item(s)? This cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                exitTrashSelectionMode()
                viewModel.permanentlyDeleteTrashItems(items)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderState(state: GalleryUiState) {
        binding.tvColTitle.text = activePage.title
        binding.btnColBack.visibility = if (activePage == SubPage.HUB) View.GONE else View.VISIBLE
        binding.btnColAction.visibility = View.GONE
        binding.btnColTrashEmpty.visibility = View.GONE

        val showTrashSelectionBar =
            activePage == SubPage.TRASH && (isTrashSelectionMode || selectedTrashIds.isNotEmpty())
        binding.colNormalHeader.visibility = if (showTrashSelectionBar) View.GONE else View.VISIBLE
        binding.trashSelectionBar.visibility = if (showTrashSelectionBar) View.VISIBLE else View.GONE

        if (activePage == SubPage.HUB) {
            binding.collectionsHubScroll.visibility = View.VISIBLE
            binding.colSubpageContainer.visibility = View.GONE
            renderHub(state)
            return
        }

        binding.collectionsHubScroll.visibility = View.GONE
        binding.colSubpageContainer.visibility = View.VISIBLE

        if (activePage == SubPage.EXIF_PRIVACY) {
            binding.rvColSubpage.visibility = View.GONE
            binding.tvColSubpageEmpty.visibility = View.GONE
            binding.exifScannerContainer.visibility = View.VISIBLE
            renderExifScannerSubpage(state)
            return
        }

        binding.exifScannerContainer.visibility = View.GONE
        binding.rvColSubpage.visibility = View.VISIBLE

        when (activePage) {
            SubPage.FAVORITES -> {
                if (state.favorites.isNotEmpty()) {
                    binding.btnColAction.visibility = View.VISIBLE
                    binding.btnColAction.text = "Select All"
                    binding.btnColAction.setOnClickListener {
                        viewModel.toggleGroupSelection(state.favorites.map { it.id })
                    }
                }
                renderMediaSubpage(
                    state.favorites,
                    state.selectedIds,
                    "Tap the heart icon on any photo or video to keep favorites here."
                )
            }
            SubPage.RECENTLY_VIEWED -> {
                if (state.recentlyViewed.isNotEmpty()) {
                    binding.btnColAction.visibility = View.VISIBLE
                    binding.btnColAction.text = "Select All"
                    binding.btnColAction.setOnClickListener {
                        viewModel.toggleGroupSelection(state.recentlyViewed.map { it.id })
                    }
                }
                renderMediaSubpage(
                    state.recentlyViewed,
                    state.selectedIds,
                    "Photos and videos you open appear in Recently Viewed."
                )
            }
            SubPage.BLURRY -> {
                if (state.blurryItems.isNotEmpty()) {
                    binding.btnColAction.visibility = View.VISIBLE
                    binding.btnColAction.text = "Select All"
                    binding.btnColAction.setOnClickListener {
                        viewModel.toggleGroupSelection(state.blurryItems.map { it.id })
                    }
                }
                renderMediaSubpage(
                    state.blurryItems,
                    state.selectedIds,
                    "Great news! No blurry shots detected by the offline Laplacian analyzer."
                )
            }
            SubPage.PRIVATE_VAULT -> renderVaultSubpage(state)
            SubPage.DUPLICATES -> renderDuplicatesSubpage(state)
            SubPage.HIDDEN_ALBUMS -> renderHiddenAlbumsSubpage(state)
            SubPage.TRASH -> renderTrashSubpage(state)
            SubPage.HUB, SubPage.EXIF_PRIVACY -> Unit
        }
    }

    private fun renderHub(state: GalleryUiState) {
        val prefs = state.preferences
        updatingSettingsControls = true
        binding.sliderGridColumns.value = prefs.gridColumns.coerceIn(2, 6).toFloat()
        binding.tvGridDensityLabel.text = "Grid Density: ${prefs.gridColumns} columns"
        binding.switchOnDeviceAi.isChecked = prefs.onDeviceAiEnabled
        binding.switchFaceGrouping.isChecked = prefs.faceGroupingEnabled
        updatingSettingsControls = false

        binding.tvFavoritesCount.text = "${state.favorites.size} items"
        binding.tvVaultCount.text = "${state.vaultItems.size} encrypted"
        binding.tvViewedCount.text = "${state.recentlyViewed.size} items"
        binding.tvTrashCount.text = "${state.trashItems.size} items"

        val exifCount = state.exifMediaItems.size
        val modeLabel = state.preferences.exifRemovalMode.label
        binding.tvExifScannerInfo.text = if (exifCount > 0) {
            "$exifCount photo(s) with EXIF/GPS detected • Mode: $modeLabel"
        } else {
            "Continuous scan active • Mode: $modeLabel • All clean"
        }

        val savingsBytes = state.duplicateGroups.sumOf { it.potentialSavingsBytes }
        binding.tvDuplicatesInfo.text = if (state.duplicateGroups.isEmpty()) {
            "No duplicates found • perceptual dHash"
        } else {
            "${state.duplicateGroups.size} groups • save ${MediaStoreRepository.formatFileSize(savingsBytes)}"
        }
        binding.tvBlurryInfo.text = "${state.blurryItems.size} flagged shots"
        binding.tvHiddenInfo.text = "${state.hiddenAlbums.size} hidden folders"

        // Automatic album suggestions
        val suggestions = state.albumSuggestions
        binding.tvSuggestionsHeader.visibility = if (suggestions.isNotEmpty()) View.VISIBLE else View.GONE
        val sig = suggestions.joinToString("|") { "${it.id}:${it.itemIds.size}" }
        if (sig != lastSuggestionsSignature) {
            lastSuggestionsSignature = sig
            binding.suggestionsContainer.removeAllViews()
            suggestions.forEach { sug ->
                val card = MaterialCardView(requireContext()).apply {
                    radius = 18f * resources.displayMetrics.density
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * resources.displayMetrics.density).toInt() }
                }
                val row = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    val p = (14 * resources.displayMetrics.density).toInt()
                    setPadding(p, p, p, p)
                }
                val textCol = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                textCol.addView(TextView(requireContext()).apply {
                    text = sug.suggestedTitle
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
                textCol.addView(TextView(requireContext()).apply {
                    text = "${sug.reason} • ${sug.itemIds.size} photos"
                    textSize = 12f
                })
                val saveBtn = MaterialButton(
                    requireContext(),
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle
                ).apply {
                    text = "Save Album"
                    setOnClickListener {
                        isEnabled = false
                        text = "Saved"
                        viewModel.createCustomAlbum(sug.suggestedTitle, sug.itemIds)
                    }
                }
                row.addView(textCol)
                row.addView(saveBtn)
                card.addView(row)
                binding.suggestionsContainer.addView(card)
            }
        }
    }

    private fun renderExifScannerSubpage(state: GalleryUiState) {
        val prefs = state.preferences
        updatingSettingsControls = true
        when (prefs.exifRemovalMode) {
            ExifRemovalMode.MANUAL -> binding.chipExifManual.isChecked = true
            ExifRemovalMode.AUTO -> binding.chipExifAuto.isChecked = true
            ExifRemovalMode.SCHEDULED -> binding.chipExifScheduled.isChecked = true
        }
        binding.exifScheduleRow.visibility =
            if (prefs.exifRemovalMode == ExifRemovalMode.SCHEDULED) View.VISIBLE else View.GONE

        when (prefs.exifScheduleInterval) {
            ExifScheduleInterval.DAILY -> binding.chipExifDaily.isChecked = true
            ExifScheduleInterval.EVERY_3_DAYS -> binding.chipExif3Days.isChecked = true
            ExifScheduleInterval.WEEKLY -> binding.chipExifWeekly.isChecked = true
        }
        updatingSettingsControls = false

        val items = state.exifMediaItems
        val lastCleanText = if (prefs.lastExifCleanupMs > 0L) {
            " • Last cleaned ${timeFormat.format(Date(prefs.lastExifCleanupMs))}"
        } else {
            ""
        }
        binding.tvExifStatusSummary.text =
            "${items.size} photo(s) with EXIF/GPS metadata$lastCleanText"
        binding.btnExifCleanAll.isEnabled = items.isNotEmpty()
        binding.btnExifCleanAll.text = if (items.isNotEmpty()) "Clean All (${items.size})" else "All Clean"

        if (items.isNotEmpty()) {
            binding.btnColAction.visibility = View.VISIBLE
            binding.btnColAction.text = "Select All"
            binding.btnColAction.setOnClickListener {
                viewModel.toggleGroupSelection(items.map { it.id })
            }
        }

        binding.tvExifEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        exifRowAdapter.submit(
            items.mapIndexed { idx, item ->
                UtilityRowItem(
                    id = "exif_${item.id}",
                    title = item.displayName,
                    subtitle = "${item.exifSummary ?: "EXIF Metadata"} • ${item.bucketName}",
                    thumbUri = item.contentUri,
                    primaryActionLabel = "Strip EXIF",
                    onPrimaryAction = { viewModel.cleanExifItems(listOf(item), isAuto = false) },
                    onRowClick = { host?.openMediaViewer(items, startIndex = idx, startSlideshow = false) }
                )
            }
        )
    }

    private fun renderMediaSubpage(
        items: List<MediaItem>,
        selectedIds: Set<Long>,
        emptyMessage: String
    ) {
        if (binding.rvColSubpage.adapter !== mediaGridAdapter) {
            binding.rvColSubpage.layoutManager = GridLayoutManager(requireContext(), 3)
            binding.rvColSubpage.adapter = mediaGridAdapter
        }
        mediaGridAdapter.submit(
            items.map { MediaFeedRow.MediaEntry(it) },
            selectedIds,
            LayoutMode.GRID
        )
        binding.tvColSubpageEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        binding.tvColSubpageEmpty.text = emptyMessage
    }

    private fun renderVaultSubpage(state: GalleryUiState) {
        binding.btnColAction.visibility = View.VISIBLE
        binding.btnColAction.text = "Lock Vault"
        binding.btnColAction.setOnClickListener {
            viewModel.setVaultUnlocked(false)
            vaultThumbCache.clear()
            navigateTo(SubPage.HUB)
            host?.showMessage("Private Vault locked")
        }

        ensureUtilityAdapter()
        val vaultItems = state.vaultItems
        if (vaultItems.isEmpty()) {
            utilityRowAdapter.submit(emptyList())
            binding.tvColSubpageEmpty.visibility = View.VISIBLE
            binding.tvColSubpageEmpty.text =
                "Private Vault is empty.\nSelect photos or videos and tap the Lock icon to encrypt them with AES-256-GCM."
            return
        }

        vaultItems.forEach { item ->
            if (!vaultThumbCache.containsKey(item.id)) {
                viewLifecycleOwner.lifecycleScope.launch {
                    val bmp = viewModel.vaultManager.decryptThumbnailBitmap(item)
                    if (bmp != null && _binding != null) {
                        vaultThumbCache[item.id] = bmp
                        if (activePage == SubPage.PRIVATE_VAULT) {
                            lastState?.let { renderVaultRows(it.vaultItems) }
                        }
                    }
                }
            }
        }
        renderVaultRows(vaultItems)
    }

    private fun renderVaultRows(vaultItems: List<VaultMediaItem>) {
        binding.tvColSubpageEmpty.visibility = View.GONE
        utilityRowAdapter.submit(
            vaultItems.map { item ->
                UtilityRowItem(
                    id = "vault_${item.id}",
                    title = item.originalDisplayName,
                    subtitle = "AES-256 Encrypted • ${MediaStoreRepository.formatFileSize(item.sizeBytes)}",
                    thumbBitmap = vaultThumbCache[item.id],
                    primaryActionLabel = "Unlock",
                    onPrimaryAction = { viewModel.unlockVaultItem(item) },
                    onSecondaryAction = { viewModel.deleteVaultItem(item) },
                    onRowClick = { openVaultItemPreview(item) }
                )
            }
        )
    }

    private fun openVaultItemPreview(item: VaultMediaItem) {
        viewLifecycleOwner.lifecycleScope.launch {
            val tempFile = viewModel.vaultManager.decryptToTempFile(item)
            if (tempFile != null) {
                val uri = Uri.fromFile(tempFile)
                val tempMedia = MediaItem(
                    id = -item.id,
                    contentUri = uri,
                    displayName = item.originalDisplayName,
                    mimeType = item.mimeType,
                    mediaType = item.mediaType,
                    sizeBytes = item.sizeBytes,
                    width = item.width,
                    height = item.height,
                    durationMs = item.durationMs,
                    dateAddedSec = item.addedAtMs / 1000L,
                    dateModifiedSec = item.addedAtMs / 1000L,
                    dateTakenMs = item.dateTakenMs,
                    bucketId = -1L,
                    bucketName = "Private Vault",
                    relativePath = "Encrypted Vault"
                )
                host?.openMediaViewer(listOf(tempMedia), startIndex = 0, startSlideshow = false)
            } else {
                host?.showMessage("Unable to decrypt preview")
            }
        }
    }

    private fun renderDuplicatesSubpage(state: GalleryUiState) {
        ensureUtilityAdapter()
        val groups = state.duplicateGroups
        binding.tvColSubpageEmpty.visibility = if (groups.isEmpty()) View.VISIBLE else View.GONE
        binding.tvColSubpageEmpty.text =
            "No duplicate or near-identical photos found.\nRun Offline AI Index from the Photos tab to analyze new photos."
        utilityRowAdapter.submit(
            groups.map { group ->
                val best = group.items.first()
                val extras = group.items.drop(1)
                UtilityRowItem(
                    id = group.id,
                    title = "${group.items.size} similar photos (${group.similarityPercent}% match)",
                    subtitle = "Save ${MediaStoreRepository.formatFileSize(group.potentialSavingsBytes)} • Keeping ${best.displayName}",
                    thumbUri = best.contentUri,
                    primaryActionLabel = "Keep Best",
                    onPrimaryAction = { viewModel.moveItemsToTrash(extras) },
                    onRowClick = { host?.openMediaViewer(group.items, 0, false) }
                )
            }
        )
    }

    private fun renderHiddenAlbumsSubpage(state: GalleryUiState) {
        ensureUtilityAdapter()
        val hidden = state.hiddenAlbums
        binding.tvColSubpageEmpty.visibility = if (hidden.isEmpty()) View.VISIBLE else View.GONE
        binding.tvColSubpageEmpty.text =
            "No hidden folders.\nOpen any device folder in Albums → overflow menu → Hide Folder."
        utilityRowAdapter.submit(
            hidden.map { album ->
                UtilityRowItem(
                    id = album.id,
                    title = album.name,
                    subtitle = "${album.itemCount} hidden items • ${MediaStoreRepository.formatFileSize(album.totalSizeBytes)}",
                    thumbUri = album.coverUri,
                    primaryActionLabel = "Unhide",
                    onPrimaryAction = {
                        album.bucketId?.let { viewModel.toggleFolderHidden(it, album.name, false) }
                    }
                )
            }
        )
    }

    private fun renderTrashSubpage(state: GalleryUiState) {
        ensureUtilityAdapter()
        val trash = state.trashItems
        val validIds = trash.map { it.mediaId }.toSet()
        selectedTrashIds.retainAll(validIds)
        if (trash.isEmpty() && isTrashSelectionMode) {
            isTrashSelectionMode = false
            selectedTrashIds.clear()
        }

        val inSelection = isTrashSelectionMode || selectedTrashIds.isNotEmpty()
        binding.colNormalHeader.visibility = if (inSelection) View.GONE else View.VISIBLE
        binding.trashSelectionBar.visibility = if (inSelection) View.VISIBLE else View.GONE

        if (inSelection) {
            val count = selectedTrashIds.size
            binding.tvTrashSelCount.text = if (count == 0) "Select items" else "$count selected"
            val hasSelected = count > 0
            binding.btnTrashSelRestore.isEnabled = hasSelected
            binding.btnTrashSelRestore.alpha = if (hasSelected) 1f else 0.38f
            binding.btnTrashSelDelete.isEnabled = hasSelected
            binding.btnTrashSelDelete.alpha = if (hasSelected) 1f else 0.38f
        } else if (trash.isNotEmpty()) {
            binding.btnColAction.visibility = View.VISIBLE
            binding.btnColAction.text = "Select"
            binding.btnColAction.setOnClickListener {
                isTrashSelectionMode = true
                lastState?.let { renderState(it) }
            }
            binding.btnColTrashEmpty.visibility = View.VISIBLE
            binding.btnColTrashEmpty.setOnClickListener {
                confirmPermanentTrashDelete(trash)
            }
        }

        binding.tvColSubpageEmpty.visibility = if (trash.isEmpty()) View.VISIBLE else View.GONE
        binding.tvColSubpageEmpty.text = "Trash is empty."
        utilityRowAdapter.submit(
            trash.map { item ->
                val isSelected = item.mediaId in selectedTrashIds
                UtilityRowItem(
                    id = "trash_${item.mediaId}",
                    title = item.displayName,
                    subtitle = "${item.bucketName} • ${MediaStoreRepository.formatFileSize(item.sizeBytes)}",
                    thumbUri = Uri.parse(item.uriString),
                    primaryActionLabel = "Restore",
                    onPrimaryAction = { viewModel.restoreTrashItems(listOf(item.mediaId)) },
                    onSecondaryAction = { confirmPermanentTrashDelete(listOf(item)) },
                    onRowClick = {
                        if (inSelection) {
                            if (!selectedTrashIds.add(item.mediaId)) {
                                selectedTrashIds.remove(item.mediaId)
                            }
                            lastState?.let { renderState(it) }
                        }
                    },
                    onRowLongClick = {
                        isTrashSelectionMode = true
                        if (!selectedTrashIds.add(item.mediaId)) {
                            selectedTrashIds.remove(item.mediaId)
                        }
                        lastState?.let { renderState(it) }
                    },
                    isSelectionMode = inSelection,
                    isSelected = isSelected
                )
            }
        )
    }

    private fun ensureUtilityAdapter() {
        if (binding.rvColSubpage.adapter !== utilityRowAdapter) {
            binding.rvColSubpage.layoutManager = LinearLayoutManager(requireContext())
            binding.rvColSubpage.adapter = utilityRowAdapter
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
