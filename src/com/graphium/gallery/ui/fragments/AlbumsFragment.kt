package com.graphium.gallery.ui.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.graphium.gallery.data.model.Album
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.databinding.FragmentAlbumsBinding
import com.graphium.gallery.ui.adapters.AlbumsAdapter
import com.graphium.gallery.ui.adapters.MediaFeedRow
import com.graphium.gallery.ui.adapters.MediaTimelineAdapter
import com.graphium.gallery.ui.state.GalleryUiState
import com.graphium.gallery.ui.state.GalleryViewModel
import kotlinx.coroutines.launch

class AlbumsFragment : Fragment() {

    private enum class AlbumSortOrder(val label: String) {
        LATEST_ITEM("Latest Item First"),
        MOST_ITEMS("Most Items"),
        NAME_AZ("Name (A–Z)")
    }

    private var _binding: FragmentAlbumsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: GalleryViewModel by activityViewModels()
    private val host: GalleryHostCallbacks? get() = activity as? GalleryHostCallbacks

    private var openedAlbum: Album? = null
    private var lastState: GalleryUiState? = null
    private var albumSortOrder: AlbumSortOrder = AlbumSortOrder.LATEST_ITEM
    private var includeHiddenFolders: Boolean = false
    private var isAlbumSelectionMode: Boolean = false
    private val selectedAlbumIds = linkedSetOf<String>()

    private lateinit var smartAdapter: AlbumsAdapter
    private lateinit var customAdapter: AlbumsAdapter
    private lateinit var deviceAdapter: AlbumsAdapter
    private lateinit var detailAdapter: MediaTimelineAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAlbumsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        smartAdapter = AlbumsAdapter(
            horizontalFixedWidthDp = 128,
            onAlbumLongClick = { album -> startOrToggleAlbumSelection(album) },
            onAlbumClick = { album -> handleAlbumClick(album) }
        )
        customAdapter = AlbumsAdapter(
            onAlbumLongClick = { album -> startOrToggleAlbumSelection(album) },
            onAlbumClick = { album -> handleAlbumClick(album) }
        )
        deviceAdapter = AlbumsAdapter(
            onAlbumLongClick = { album -> startOrToggleAlbumSelection(album) },
            onAlbumClick = { album -> handleAlbumClick(album) }
        )

        binding.rvSmartAlbums.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvSmartAlbums.adapter = smartAdapter

        binding.rvCustomAlbums.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvCustomAlbums.adapter = customAdapter

        binding.rvDeviceAlbums.layoutManager = GridLayoutManager(requireContext(), 2)
        binding.rvDeviceAlbums.adapter = deviceAdapter

        detailAdapter = MediaTimelineAdapter(
            onMediaClick = { item -> handleDetailMediaClick(item) },
            onMediaLongClick = { item -> viewModel.toggleSelection(item.id) }
        )
        binding.rvAlbumDetail.layoutManager = GridLayoutManager(requireContext(), 3)
        binding.rvAlbumDetail.adapter = detailAdapter

        binding.btnAlbumBack.setOnClickListener {
            openedAlbum = null
            lastState?.let { renderState(it) }
        }

        binding.btnCreateAlbum.setOnClickListener { showCreateAlbumDialog() }
        binding.btnImportSaf.setOnClickListener { host?.requestSafImport() }
        binding.btnAlbumsOverviewMenu.setOnClickListener { anchor ->
            showOverviewMenu(anchor)
        }

        binding.btnAlbumSelClose.setOnClickListener {
            exitAlbumSelectionMode()
        }
        binding.btnAlbumSelAll.setOnClickListener {
            val allVisible = getDisplayedAlbums(lastState)
            if (allVisible.isNotEmpty() && allVisible.all { it.id in selectedAlbumIds }) {
                selectedAlbumIds.clear()
            } else {
                selectedAlbumIds.clear()
                selectedAlbumIds.addAll(allVisible.map { it.id })
            }
            lastState?.let { renderState(it) }
        }
        binding.btnAlbumSelExport.setOnClickListener {
            val items = collectMediaFromSelectedAlbums()
            if (items.isNotEmpty()) {
                host?.requestSafExport(items)
            } else {
                host?.showMessage("Select at least one album with photos to export")
            }
        }
        binding.btnAlbumSelMore.setOnClickListener { anchor ->
            if (selectedAlbumIds.isEmpty()) {
                host?.showMessage("Select at least one album first")
                return@setOnClickListener
            }
            showSelectedAlbumsMenu(anchor)
        }

        binding.btnAlbumSlideshow.setOnClickListener {
            val items = detailAdapter.getMediaItemsOnly()
            if (items.isNotEmpty()) {
                host?.openMediaViewer(items, startIndex = 0, startSlideshow = true)
            }
        }

        binding.btnAlbumMore.setOnClickListener { anchor ->
            val album = openedAlbum ?: return@setOnClickListener
            showAlbumOptionsMenu(anchor, album)
        }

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
        if (isAlbumSelectionMode || selectedAlbumIds.isNotEmpty()) {
            exitAlbumSelectionMode()
            return true
        }
        if (openedAlbum != null) {
            openedAlbum = null
            lastState?.let { renderState(it) }
            return true
        }
        return false
    }

    private fun exitAlbumSelectionMode() {
        isAlbumSelectionMode = false
        selectedAlbumIds.clear()
        lastState?.let { renderState(it) }
    }

    private fun handleAlbumClick(album: Album) {
        if (isAlbumSelectionMode || selectedAlbumIds.isNotEmpty()) {
            toggleAlbumSelection(album)
            return
        }
        openedAlbum = album
        lastState?.let { renderState(it) }
    }

    private fun startOrToggleAlbumSelection(album: Album) {
        isAlbumSelectionMode = true
        toggleAlbumSelection(album)
    }

    private fun toggleAlbumSelection(album: Album) {
        if (!selectedAlbumIds.add(album.id)) {
            selectedAlbumIds.remove(album.id)
        }
        lastState?.let { renderState(it) }
    }

    private fun handleDetailMediaClick(item: MediaItem) {
        val state = lastState ?: return
        if (host?.isPickMode() == true) {
            host?.finishPickItem(item)
            return
        }
        if (state.isSelectionMode) {
            viewModel.toggleSelection(item.id)
            return
        }
        val items = detailAdapter.getMediaItemsOnly()
        val idx = items.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        host?.openMediaViewer(items, idx, startSlideshow = false)
    }

    private fun sortAlbums(list: List<Album>): List<Album> = when (albumSortOrder) {
        AlbumSortOrder.LATEST_ITEM -> list.sortedWith(
            compareByDescending<Album> { it.lastModifiedMs }.thenBy { it.name.lowercase() }
        )
        AlbumSortOrder.MOST_ITEMS -> list.sortedWith(
            compareByDescending<Album> { it.itemCount }.thenByDescending { it.lastModifiedMs }
        )
        AlbumSortOrder.NAME_AZ -> list.sortedBy { it.name.lowercase() }
    }

    private fun getDisplayedAlbums(state: GalleryUiState?): List<Album> {
        if (state == null) return emptyList()
        val folders = if (includeHiddenFolders) {
            state.deviceAlbums + state.hiddenAlbums
        } else {
            state.deviceAlbums
        }
        return state.smartAlbums + state.customAlbums + folders
    }

    private fun collectSelectedAlbums(): List<Album> {
        val state = lastState ?: return emptyList()
        val all = state.smartAlbums + state.customAlbums + state.deviceAlbums + state.hiddenAlbums
        return all.filter { it.id in selectedAlbumIds }
    }

    private fun collectMediaFromSelectedAlbums(): List<MediaItem> {
        val seen = linkedMapOf<Long, MediaItem>()
        collectSelectedAlbums().forEach { album ->
            viewModel.getItemsForAlbum(album).forEach { media ->
                seen[media.id] = media
            }
        }
        return seen.values.toList()
    }

    private fun renderState(state: GalleryUiState) {
        val allKnown = state.smartAlbums + state.customAlbums + state.deviceAlbums + state.hiddenAlbums
        val validIds = allKnown.map { it.id }.toSet()
        selectedAlbumIds.retainAll(validIds)

        val activeAlbum = openedAlbum?.let { current ->
            allKnown.firstOrNull { it.id == current.id } ?: current
        }
        openedAlbum = activeAlbum

        if (activeAlbum != null) {
            val items = viewModel.getItemsForAlbum(activeAlbum)
            binding.albumsNormalHeader.visibility = View.VISIBLE
            binding.albumSelectionBar.visibility = View.GONE
            binding.btnAlbumBack.visibility = View.VISIBLE
            binding.btnAlbumSlideshow.visibility = View.VISIBLE
            binding.btnAlbumMore.visibility = View.VISIBLE
            binding.btnImportSaf.visibility = View.GONE
            binding.btnCreateAlbum.visibility = View.GONE
            binding.btnAlbumsOverviewMenu.visibility = View.GONE

            binding.tvAlbumsTitle.text = activeAlbum.name
            binding.tvAlbumsSubtitle.text = "${items.size} items"
            binding.albumsOverviewScroll.visibility = View.GONE
            binding.rvAlbumDetail.visibility = View.VISIBLE

            detailAdapter.submit(
                items.map { MediaFeedRow.MediaEntry(it) },
                state.selectedIds,
                LayoutMode.GRID
            )
        } else {
            val inSelection = isAlbumSelectionMode || selectedAlbumIds.isNotEmpty()
            binding.albumsNormalHeader.visibility = if (inSelection) View.GONE else View.VISIBLE
            binding.albumSelectionBar.visibility = if (inSelection) View.VISIBLE else View.GONE

            binding.btnAlbumBack.visibility = View.GONE
            binding.btnAlbumSlideshow.visibility = View.GONE
            binding.btnAlbumMore.visibility = View.GONE
            binding.btnImportSaf.visibility = View.VISIBLE
            binding.btnCreateAlbum.visibility = View.VISIBLE
            binding.btnAlbumsOverviewMenu.visibility = View.VISIBLE

            if (inSelection) {
                val count = selectedAlbumIds.size
                binding.tvAlbumSelCount.text = if (count == 0) "Select albums" else "$count selected"
                val hasItems = count > 0
                binding.btnAlbumSelExport.isEnabled = hasItems
                binding.btnAlbumSelExport.alpha = if (hasItems) 1f else 0.38f
                binding.btnAlbumSelMore.isEnabled = hasItems
                binding.btnAlbumSelMore.alpha = if (hasItems) 1f else 0.38f
            }

            val folderAlbums = sortAlbums(
                if (includeHiddenFolders) state.deviceAlbums + state.hiddenAlbums else state.deviceAlbums
            )
            val customAlbums = sortAlbums(state.customAlbums)
            val smartAlbums = sortAlbums(state.smartAlbums)

            binding.tvAlbumsTitle.text = "Albums"
            binding.tvAlbumsSubtitle.text = buildString {
                append("${smartAlbums.size} smart • ${customAlbums.size} custom • ${folderAlbums.size} folders")
                if (includeHiddenFolders && state.hiddenAlbums.isNotEmpty()) {
                    append(" (incl. hidden)")
                }
            }
            binding.albumsOverviewScroll.visibility = View.VISIBLE
            binding.rvAlbumDetail.visibility = View.GONE

            binding.tvSmartHeader.visibility =
                if (smartAlbums.isNotEmpty()) View.VISIBLE else View.GONE
            binding.rvSmartAlbums.visibility =
                if (smartAlbums.isNotEmpty()) View.VISIBLE else View.GONE
            smartAdapter.submit(smartAlbums, selectedAlbumIds, inSelection)

            binding.tvCustomHeader.visibility =
                if (customAlbums.isNotEmpty()) View.VISIBLE else View.GONE
            binding.rvCustomAlbums.visibility =
                if (customAlbums.isNotEmpty()) View.VISIBLE else View.GONE
            customAdapter.submit(customAlbums, selectedAlbumIds, inSelection)

            deviceAdapter.submit(folderAlbums, selectedAlbumIds, inSelection)
        }
    }

    private fun showOverviewMenu(anchor: View) {
        val popup = PopupMenu(requireContext(), anchor)
        popup.menu.add(0, MENU_OVERVIEW_SELECT_MODE, 0, "Select Albums")
        popup.menu.add(0, MENU_OVERVIEW_CREATE, 1, "Create Custom Album")
        popup.menu.add(0, MENU_OVERVIEW_IMPORT, 2, "Import Media (SAF)")
        popup.menu.add(
            1,
            MENU_OVERVIEW_SORT_LATEST,
            3,
            if (albumSortOrder == AlbumSortOrder.LATEST_ITEM) "✓ Sort: Latest Item First" else "   Sort: Latest Item First"
        )
        popup.menu.add(
            1,
            MENU_OVERVIEW_SORT_ITEMS,
            4,
            if (albumSortOrder == AlbumSortOrder.MOST_ITEMS) "✓ Sort: Most Items" else "   Sort: Most Items"
        )
        popup.menu.add(
            1,
            MENU_OVERVIEW_SORT_NAME,
            5,
            if (albumSortOrder == AlbumSortOrder.NAME_AZ) "✓ Sort: Name (A–Z)" else "   Sort: Name (A–Z)"
        )
        popup.menu.add(
            2,
            MENU_OVERVIEW_TOGGLE_HIDDEN,
            6,
            if (includeHiddenFolders) "Hide Hidden Folders" else "Show Hidden Folders"
        )

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_OVERVIEW_SELECT_MODE -> {
                    val displayed = getDisplayedAlbums(lastState)
                    if (displayed.isNotEmpty()) {
                        isAlbumSelectionMode = true
                        lastState?.let { renderState(it) }
                    } else {
                        host?.showMessage("No albums to select")
                    }
                    true
                }
                MENU_OVERVIEW_CREATE -> {
                    showCreateAlbumDialog()
                    true
                }
                MENU_OVERVIEW_IMPORT -> {
                    host?.requestSafImport()
                    true
                }
                MENU_OVERVIEW_SORT_LATEST -> {
                    albumSortOrder = AlbumSortOrder.LATEST_ITEM
                    lastState?.let { renderState(it) }
                    true
                }
                MENU_OVERVIEW_SORT_ITEMS -> {
                    albumSortOrder = AlbumSortOrder.MOST_ITEMS
                    lastState?.let { renderState(it) }
                    true
                }
                MENU_OVERVIEW_SORT_NAME -> {
                    albumSortOrder = AlbumSortOrder.NAME_AZ
                    lastState?.let { renderState(it) }
                    true
                }
                MENU_OVERVIEW_TOGGLE_HIDDEN -> {
                    includeHiddenFolders = !includeHiddenFolders
                    lastState?.let { renderState(it) }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showSelectedAlbumsMenu(anchor: View) {
        val selected = collectSelectedAlbums()
        val hasDeviceVisible = selected.any { it.bucketId != null && !it.isHidden }
        val hasDeviceHidden = selected.any { it.bucketId != null && it.isHidden }
        val customSelected = selected.filter { it.isCustom && it.customAlbumId != null }

        val popup = PopupMenu(requireContext(), anchor)
        popup.menu.add(0, MENU_SEL_SLIDESHOW, 0, "Play Slideshow (${selected.size} albums)")
        popup.menu.add(0, MENU_SEL_SELECT_PHOTOS, 1, "Select All Photos in Selected Albums")
        if (hasDeviceVisible) {
            popup.menu.add(0, MENU_SEL_HIDE_FOLDERS, 2, "Hide Selected Folders")
        }
        if (hasDeviceHidden) {
            popup.menu.add(0, MENU_SEL_UNHIDE_FOLDERS, 3, "Unhide Selected Folders")
        }
        if (customSelected.isNotEmpty()) {
            popup.menu.add(
                0,
                MENU_SEL_DELETE_CUSTOM,
                4,
                "Delete ${customSelected.size} Custom Album(s)"
            )
        }
        if (selected.size == 1 && customSelected.size == 1) {
            popup.menu.add(0, MENU_SEL_RENAME_CUSTOM, 5, "Rename Custom Album")
        }

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SEL_SLIDESHOW -> {
                    val items = collectMediaFromSelectedAlbums()
                    if (items.isNotEmpty()) {
                        exitAlbumSelectionMode()
                        host?.openMediaViewer(items, startIndex = 0, startSlideshow = true)
                    } else {
                        host?.showMessage("No media in selected albums")
                    }
                    true
                }
                MENU_SEL_SELECT_PHOTOS -> {
                    val ids = collectMediaFromSelectedAlbums().map { it.id }
                    exitAlbumSelectionMode()
                    if (ids.isNotEmpty()) {
                        viewModel.selectItems(ids)
                        host?.showMessage("Selected ${ids.size} items")
                    }
                    true
                }
                MENU_SEL_HIDE_FOLDERS -> {
                    selected.filter { it.bucketId != null && !it.isHidden }.forEach { album ->
                        viewModel.toggleFolderHidden(album.bucketId!!, album.name, hide = true)
                    }
                    exitAlbumSelectionMode()
                    true
                }
                MENU_SEL_UNHIDE_FOLDERS -> {
                    selected.filter { it.bucketId != null && it.isHidden }.forEach { album ->
                        viewModel.toggleFolderHidden(album.bucketId!!, album.name, hide = false)
                    }
                    exitAlbumSelectionMode()
                    true
                }
                MENU_SEL_DELETE_CUSTOM -> {
                    customSelected.forEach { album ->
                        album.customAlbumId?.let { viewModel.deleteCustomAlbum(it) }
                    }
                    exitAlbumSelectionMode()
                    true
                }
                MENU_SEL_RENAME_CUSTOM -> {
                    val target = customSelected.firstOrNull()
                    if (target?.customAlbumId != null) {
                        exitAlbumSelectionMode()
                        showRenameAlbumDialog(target.customAlbumId, target.name)
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showAlbumOptionsMenu(anchor: View, album: Album) {
        val visibleIds = detailAdapter.getMediaItemsOnly().map { it.id }
        val selectedIds = lastState?.selectedIds.orEmpty()
        val allSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

        val popup = PopupMenu(requireContext(), anchor)
        var order = 0
        if (allSelected) {
            popup.menu.add(0, MENU_DESELECT_ALL_PHOTOS, order++, "Deselect All Photos")
        } else {
            popup.menu.add(0, MENU_SELECT_ALL_PHOTOS, order++, "Select All Photos")
            if (selectedIds.isNotEmpty()) {
                popup.menu.add(0, MENU_DESELECT_ALL_PHOTOS, order++, "Clear Selection (${selectedIds.size})")
            }
        }
        popup.menu.add(0, MENU_EXPORT_SAF, order++, "Export Album to Folder (SAF)")
        if (album.isCustom && album.customAlbumId != null) {
            popup.menu.add(0, MENU_RENAME_ALBUM, order++, "Rename Album")
            popup.menu.add(0, MENU_DELETE_ALBUM, order++, "Delete Custom Album")
        }
        if (album.bucketId != null) {
            val label = if (album.isHidden) "Unhide Folder" else "Hide Folder"
            popup.menu.add(0, MENU_TOGGLE_HIDE, order, label)
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SELECT_ALL_PHOTOS -> {
                    if (visibleIds.isNotEmpty()) {
                        viewModel.selectItems(visibleIds)
                    } else {
                        host?.showMessage("Album has no photos")
                    }
                    true
                }
                MENU_DESELECT_ALL_PHOTOS -> {
                    viewModel.clearSelection()
                    true
                }
                MENU_EXPORT_SAF -> {
                    val items = viewModel.getItemsForAlbum(album)
                    host?.requestSafExport(items)
                    true
                }
                MENU_RENAME_ALBUM -> {
                    album.customAlbumId?.let { showRenameAlbumDialog(it, album.name) }
                    true
                }
                MENU_DELETE_ALBUM -> {
                    album.customAlbumId?.let { id ->
                        viewModel.deleteCustomAlbum(id)
                        openedAlbum = null
                    }
                    true
                }
                MENU_TOGGLE_HIDE -> {
                    album.bucketId?.let { bucketId ->
                        viewModel.toggleFolderHidden(bucketId, album.name, !album.isHidden)
                        if (!album.isHidden) openedAlbum = null
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun showCreateAlbumDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Album name (e.g., Roadtrip 2026)"
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Create Custom Album")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) viewModel.createCustomAlbum(name)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenameAlbumDialog(albumId: Long, currentName: String) {
        val input = EditText(requireContext()).apply {
            setText(currentName)
            setSelection(currentName.length)
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Rename Album")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) viewModel.renameCustomAlbum(albumId, name)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val MENU_SELECT_ALL_PHOTOS = 0
        private const val MENU_DESELECT_ALL_PHOTOS = 1
        private const val MENU_EXPORT_SAF = 2
        private const val MENU_RENAME_ALBUM = 3
        private const val MENU_DELETE_ALBUM = 4
        private const val MENU_TOGGLE_HIDE = 5

        private const val MENU_OVERVIEW_SELECT_MODE = 10
        private const val MENU_OVERVIEW_CREATE = 11
        private const val MENU_OVERVIEW_IMPORT = 12
        private const val MENU_OVERVIEW_SORT_LATEST = 13
        private const val MENU_OVERVIEW_SORT_ITEMS = 14
        private const val MENU_OVERVIEW_SORT_NAME = 15
        private const val MENU_OVERVIEW_TOGGLE_HIDDEN = 16

        private const val MENU_SEL_SLIDESHOW = 20
        private const val MENU_SEL_SELECT_PHOTOS = 21
        private const val MENU_SEL_HIDE_FOLDERS = 22
        private const val MENU_SEL_UNHIDE_FOLDERS = 23
        private const val MENU_SEL_DELETE_CUSTOM = 24
        private const val MENU_SEL_RENAME_CUSTOM = 25
    }
}
