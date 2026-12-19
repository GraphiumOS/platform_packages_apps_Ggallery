package com.graphium.gallery.ui.fragments

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.TimelineGroupBy
import com.graphium.gallery.databinding.FragmentPhotosBinding
import com.graphium.gallery.ui.adapters.MediaFeedRow
import com.graphium.gallery.ui.adapters.MediaTimelineAdapter
import com.graphium.gallery.ui.adapters.MemoriesAdapter
import com.graphium.gallery.ui.state.GalleryUiState
import com.graphium.gallery.ui.state.GalleryViewModel
import kotlinx.coroutines.launch

class PhotosFragment : Fragment() {

    private enum class FeedTab { TIMELINE, RECENTLY_ADDED, RECENTLY_VIEWED }

    private var _binding: FragmentPhotosBinding? = null
    private val binding get() = _binding!!

    private val viewModel: GalleryViewModel by activityViewModels()
    private val host: GalleryHostCallbacks? get() = activity as? GalleryHostCallbacks

    private var activeFeedTab: FeedTab = FeedTab.TIMELINE
    private var currentColumns: Int = 3
    private var currentLayoutMode: LayoutMode = LayoutMode.GRID
    private var lastState: GalleryUiState? = null
    private var cumulativePinchScale = 1f

    private lateinit var mediaAdapter: MediaTimelineAdapter
    private lateinit var memoriesAdapter: MemoriesAdapter
    private lateinit var gridLayoutManager: GridLayoutManager

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPhotosBinding.inflate(inflater, container, false)
        return binding.root
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        mediaAdapter = MediaTimelineAdapter(
            onMediaClick = { item -> handleMediaClick(item) },
            onMediaLongClick = { item -> viewModel.toggleSelection(item.id) },
            onSectionSelectToggle = { ids -> viewModel.toggleGroupSelection(ids) }
        )

        memoriesAdapter = MemoriesAdapter { memory ->
            val state = lastState ?: return@MemoriesAdapter
            val byId = state.visibleMedia.associateBy { it.id }
            val items = memory.itemIds.mapNotNull { byId[it] }
            if (items.isNotEmpty()) {
                host?.openMediaViewer(items, startIndex = 0, startSlideshow = true)
            }
        }

        binding.rvMemories.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvMemories.adapter = memoriesAdapter

        gridLayoutManager = GridLayoutManager(requireContext(), currentColumns)
        gridLayoutManager.spanSizeLookup = mediaAdapter.createSpanSizeLookup(currentColumns)
        binding.rvPhotos.layoutManager = gridLayoutManager
        binding.rvPhotos.adapter = mediaAdapter
        binding.rvPhotos.itemAnimator = null

        // Pinch-to-zoom grid density (2..6 columns)
        val scaleDetector = ScaleGestureDetector(
            requireContext(),
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    cumulativePinchScale = 1f
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    cumulativePinchScale *= detector.scaleFactor
                    if (cumulativePinchScale > 1.24f) {
                        val next = (currentColumns - 1).coerceIn(2, 6)
                        if (next != currentColumns) {
                            viewModel.setGridColumns(next)
                            host?.showMessage("Grid density: $next columns")
                        }
                        cumulativePinchScale = 1f
                    } else if (cumulativePinchScale < 0.78f) {
                        val next = (currentColumns + 1).coerceIn(2, 6)
                        if (next != currentColumns) {
                            viewModel.setGridColumns(next)
                            host?.showMessage("Grid density: $next columns")
                        }
                        cumulativePinchScale = 1f
                    }
                    return true
                }
            }
        )

        binding.rvPhotos.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            scaleDetector.isInProgress
        }

        // Filter & view chips
        binding.chipTimeline.setOnClickListener {
            activeFeedTab = FeedTab.TIMELINE
            lastState?.let { renderState(it) }
        }
        binding.chipRecent.setOnClickListener {
            activeFeedTab = FeedTab.RECENTLY_ADDED
            lastState?.let { renderState(it) }
        }
        binding.chipViewed.setOnClickListener {
            activeFeedTab = FeedTab.RECENTLY_VIEWED
            lastState?.let { renderState(it) }
        }
        binding.chipGroupDay.setOnClickListener {
            val current = lastState?.preferences?.groupBy ?: TimelineGroupBy.DAY
            val next = when (current) {
                TimelineGroupBy.DAY -> TimelineGroupBy.MONTH
                TimelineGroupBy.MONTH -> TimelineGroupBy.YEAR
                TimelineGroupBy.YEAR -> TimelineGroupBy.DAY
            }
            viewModel.setGroupBy(next)
        }
        binding.btnPhotosSearch.setOnClickListener {
            host?.openSearchScreen()
        }
        binding.btnPhotosMenu.setOnClickListener { anchor ->
            showPhotosMenu(anchor)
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

    private fun handleMediaClick(item: MediaItem) {
        val state = lastState ?: return
        if (host?.isPickMode() == true) {
            host?.finishPickItem(item)
            return
        }
        if (state.isSelectionMode) {
            viewModel.toggleSelection(item.id)
            return
        }
        val list = mediaAdapter.getMediaItemsOnly()
        val index = list.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        host?.openMediaViewer(list, index, startSlideshow = false)
    }

    private fun renderState(state: GalleryUiState) {
        val prefs = state.preferences
        currentLayoutMode = prefs.layoutMode

        val desiredColumns = prefs.gridColumns.coerceIn(2, 6)
        if (desiredColumns != currentColumns) {
            currentColumns = desiredColumns
            gridLayoutManager.spanCount = currentColumns
        }
        gridLayoutManager.spanSizeLookup = mediaAdapter.createSpanSizeLookup(currentColumns)

        binding.chipGroupDay.text = "Group: ${prefs.groupBy.label}"
        binding.chipGroupDay.visibility =
            if (activeFeedTab == FeedTab.TIMELINE && prefs.layoutMode != LayoutMode.GRID) {
                View.VISIBLE
            } else {
                View.GONE
            }

        // Memories carousel only on main timeline tab
        val showMemories = activeFeedTab == FeedTab.TIMELINE && state.memories.isNotEmpty()
        binding.memoriesContainer.visibility = if (showMemories) View.VISIBLE else View.GONE
        if (showMemories) {
            memoriesAdapter.submit(state.memories)
        }

        val rows: List<MediaFeedRow> = when (activeFeedTab) {
            FeedTab.TIMELINE -> when (prefs.layoutMode) {
                LayoutMode.GRID -> state.visibleMedia.map { MediaFeedRow.MediaEntry(it) }
                LayoutMode.TIMELINE, LayoutMode.LIST -> buildSectionedRows(state)
            }
            FeedTab.RECENTLY_ADDED -> state.recentlyAdded.map { MediaFeedRow.MediaEntry(it) }
            FeedTab.RECENTLY_VIEWED -> state.recentlyViewed.map { MediaFeedRow.MediaEntry(it) }
        }

        mediaAdapter.submit(rows, state.selectedIds, prefs.layoutMode)

        binding.photosLoading.visibility =
            if (state.isLoading && state.visibleMedia.isEmpty()) View.VISIBLE else View.GONE
        binding.tvPhotosEmpty.visibility =
            if (!state.isLoading && rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun buildSectionedRows(state: GalleryUiState): List<MediaFeedRow> {
        val out = ArrayList<MediaFeedRow>(state.visibleMedia.size + state.timelineSections.size)
        state.timelineSections.forEach { section ->
            out.add(
                MediaFeedRow.SectionHeader(
                    key = section.key,
                    title = section.title,
                    count = section.items.size,
                    itemIds = section.items.map { it.id }
                )
            )
            section.items.forEach { item ->
                out.add(MediaFeedRow.MediaEntry(item))
            }
        }
        return out
    }

    private fun showPhotosMenu(anchor: View) {
        val visibleIds = mediaAdapter.getMediaItemsOnly().map { it.id }
        val selectedIds = lastState?.selectedIds.orEmpty()
        val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

        val popup = PopupMenu(requireContext(), anchor)
        var order = 0
        if (allVisibleSelected) {
            popup.menu.add(0, MENU_DESELECT_ALL, order++, "Deselect All Photos")
        } else {
            popup.menu.add(0, MENU_SELECT_ALL, order++, "Select All Visible Photos")
            if (selectedIds.isNotEmpty()) {
                popup.menu.add(0, MENU_DESELECT_ALL, order++, "Clear Selection (${selectedIds.size})")
            }
        }

        val gridPrefix = if (currentLayoutMode == LayoutMode.GRID) "✓ " else "   "
        val timelinePrefix = if (currentLayoutMode == LayoutMode.TIMELINE) "✓ " else "   "
        val listPrefix = if (currentLayoutMode == LayoutMode.LIST) "✓ " else "   "
        popup.menu.add(1, MENU_LAYOUT_GRID, order++, "${gridPrefix}Grid View")
        popup.menu.add(1, MENU_LAYOUT_TIMELINE, order++, "${timelinePrefix}Timeline View")
        popup.menu.add(1, MENU_LAYOUT_LIST, order++, "${listPrefix}List View")

        popup.menu.add(2, MENU_SLIDESHOW, order++, "Start Slideshow")
        popup.menu.add(2, MENU_AI_INDEX, order, "Run Offline AI Index")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_SELECT_ALL -> {
                    if (visibleIds.isNotEmpty()) {
                        viewModel.selectItems(visibleIds)
                    } else {
                        host?.showMessage("No photos to select")
                    }
                    true
                }
                MENU_DESELECT_ALL -> {
                    viewModel.clearSelection()
                    true
                }
                MENU_LAYOUT_GRID -> {
                    viewModel.setLayoutMode(LayoutMode.GRID)
                    host?.showMessage("Switched to Grid View")
                    true
                }
                MENU_LAYOUT_TIMELINE -> {
                    viewModel.setLayoutMode(LayoutMode.TIMELINE)
                    host?.showMessage("Switched to Timeline View")
                    true
                }
                MENU_LAYOUT_LIST -> {
                    viewModel.setLayoutMode(LayoutMode.LIST)
                    host?.showMessage("Switched to List View")
                    true
                }
                MENU_SLIDESHOW -> {
                    val items = mediaAdapter.getMediaItemsOnly()
                    if (items.isNotEmpty()) {
                        host?.openMediaViewer(items, startIndex = 0, startSlideshow = true)
                    } else {
                        host?.showMessage("No photos available for slideshow")
                    }
                    true
                }
                MENU_AI_INDEX -> {
                    viewModel.triggerBackgroundIntelligence(forceReset = true)
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val MENU_SELECT_ALL = 0
        private const val MENU_DESELECT_ALL = 1
        private const val MENU_LAYOUT_GRID = 2
        private const val MENU_LAYOUT_TIMELINE = 3
        private const val MENU_LAYOUT_LIST = 4
        private const val MENU_SLIDESHOW = 5
        private const val MENU_AI_INDEX = 6
    }
}
