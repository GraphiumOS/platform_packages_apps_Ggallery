package com.graphium.gallery.ui.fragments

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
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
import com.google.android.material.chip.Chip
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.SearchMediaFilter
import com.graphium.gallery.data.model.SearchSortOrder
import com.graphium.gallery.databinding.FragmentSearchBinding
import com.graphium.gallery.ui.adapters.FaceClustersAdapter
import com.graphium.gallery.ui.adapters.MediaFeedRow
import com.graphium.gallery.ui.adapters.MediaTimelineAdapter
import com.graphium.gallery.ui.state.GalleryUiState
import com.graphium.gallery.ui.state.GalleryViewModel
import com.graphium.gallery.ui.state.sortMediaItems
import kotlinx.coroutines.launch

class SearchFragment : Fragment() {

    private var _binding: FragmentSearchBinding? = null
    private val binding get() = _binding!!

    private val viewModel: GalleryViewModel by activityViewModels()
    private val host: GalleryHostCallbacks? get() = activity as? GalleryHostCallbacks

    private var lastState: GalleryUiState? = null
    private var showMap = false
    private var mapClusterItems: List<MediaItem>? = null
    private var faceClusterItems: List<MediaItem>? = null
    private var faceClusterLabel: String? = null
    private var lastTagsSignature: String = ""

    private lateinit var resultsAdapter: MediaTimelineAdapter
    private lateinit var faceAdapter: FaceClustersAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        resultsAdapter = MediaTimelineAdapter(
            onMediaClick = { item -> handleMediaClick(item) },
            onMediaLongClick = { item -> viewModel.toggleSelection(item.id) }
        )
        binding.rvSearchResults.layoutManager = GridLayoutManager(requireContext(), 3)
        binding.rvSearchResults.adapter = resultsAdapter

        faceAdapter = FaceClustersAdapter { cluster ->
            val state = lastState ?: return@FaceClustersAdapter
            val map = state.visibleMedia.associateBy { it.id }
            faceClusterItems = cluster.itemIds.mapNotNull { map[it] }
            faceClusterLabel = cluster.label
            renderState(state)
        }
        binding.rvFaceClusters.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvFaceClusters.adapter = faceAdapter

        binding.etSearchQuery.requestFocus()
        binding.etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString().orEmpty()
                faceClusterItems = null
                faceClusterLabel = null
                binding.btnClearSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                viewModel.updateSearchQuery(query)
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })

        binding.btnSearchBack.setOnClickListener {
            host?.closeSearchScreen()
        }

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchQuery.setText("")
            faceClusterItems = null
            faceClusterLabel = null
            mapClusterItems = null
            viewModel.updateSearchQuery("")
            viewModel.updateSearchSortOrder(SearchSortOrder.NEWEST_FIRST)
        }

        binding.btnSearchSort.setOnClickListener { anchor -> showSortMenu(anchor) }
        binding.btnSortResults.setOnClickListener { anchor -> showSortMenu(anchor) }
        binding.btnSelectAllSearch.setOnClickListener {
            val ids = resultsAdapter.getMediaItemsOnly().map { it.id }
            if (ids.isNotEmpty()) {
                viewModel.toggleGroupSelection(ids)
            }
        }

        binding.chipFilterAll.setOnClickListener {
            faceClusterItems = null
            viewModel.updateSearchFilter(SearchMediaFilter.ALL)
        }
        binding.chipFilterPhotos.setOnClickListener {
            faceClusterItems = null
            viewModel.updateSearchFilter(SearchMediaFilter.PHOTOS)
        }
        binding.chipFilterVideos.setOnClickListener {
            faceClusterItems = null
            viewModel.updateSearchFilter(SearchMediaFilter.VIDEOS)
        }
        binding.chipFilterScreenshots.setOnClickListener {
            faceClusterItems = null
            viewModel.updateSearchFilter(SearchMediaFilter.SCREENSHOTS)
        }
        binding.chipFilterFavorites.setOnClickListener {
            faceClusterItems = null
            viewModel.updateSearchFilter(SearchMediaFilter.FAVORITES)
        }

        binding.chipToggleOfflineMap.setOnClickListener {
            showMap = !showMap
            binding.chipToggleOfflineMap.isChecked = showMap
            if (!showMap) mapClusterItems = null
            lastState?.let { renderState(it) }
        }

        binding.offlineMapView.onClusterSelected = { clusterItems ->
            mapClusterItems = clusterItems
            lastState?.let { renderState(it) }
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
        val list = resultsAdapter.getMediaItemsOnly()
        val idx = list.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        host?.openMediaViewer(list, idx, startSlideshow = false)
    }

    private fun renderState(state: GalleryUiState) {
        binding.offlineMapView.visibility = if (showMap) View.VISIBLE else View.GONE
        if (showMap) {
            binding.offlineMapView.setGeotaggedMedia(state.geotaggedItems)
        }

        // Update People / Faces strip
        val hasFaces = state.faceClusters.isNotEmpty()
        binding.tvPeopleHeader.visibility = if (hasFaces) View.VISIBLE else View.GONE
        binding.rvFaceClusters.visibility = if (hasFaces) View.VISIBLE else View.GONE
        if (hasFaces) {
            faceAdapter.submit(state.faceClusters)
        }

        // Rebuild detected semantic tags chips only when tag list changes
        val tagsSig = state.topDetectedTags.joinToString(",") { "${it.first}:${it.second}" }
        if (tagsSig != lastTagsSignature) {
            lastTagsSignature = tagsSig
            binding.chipGroupDetectedTags.removeAllViews()
            state.topDetectedTags.forEach { (tag, count) ->
                val chip = Chip(requireContext()).apply {
                    text = "$tag ($count)"
                    isCheckable = false
                    setOnClickListener {
                        binding.etSearchQuery.setText(tag)
                        binding.etSearchQuery.setSelection(tag.length)
                    }
                }
                binding.chipGroupDetectedTags.addView(chip)
            }
        }
        binding.tvNoTagsHint.visibility =
            if (state.topDetectedTags.isEmpty()) View.VISIBLE else View.GONE

        binding.btnSortResults.text = "Sort: ${state.searchSortOrder.label}"

        val activeList: List<MediaItem>? = when {
            mapClusterItems != null -> sortMediaItems(mapClusterItems!!, state.searchSortOrder)
            faceClusterItems != null -> sortMediaItems(faceClusterItems!!, state.searchSortOrder)
            state.searchQuery.isNotBlank() ||
                state.searchFilter != SearchMediaFilter.ALL ||
                state.searchSortOrder != SearchSortOrder.NEWEST_FIRST ->
                state.filteredSearchResults
            else -> null
        }

        if (activeList != null) {
            binding.searchDiscoveryContainer.visibility = View.GONE
            binding.searchResultsContainer.visibility = View.VISIBLE
            binding.tvSearchResultCount.text = when {
                mapClusterItems != null -> "${activeList.size} geotagged photos at selected GPS pin"
                faceClusterLabel != null -> "$faceClusterLabel • ${activeList.size} photos"
                else -> "${activeList.size} results"
            }
            resultsAdapter.submit(
                activeList.map { MediaFeedRow.MediaEntry(it) },
                state.selectedIds,
                LayoutMode.GRID
            )
        } else {
            binding.searchDiscoveryContainer.visibility = View.VISIBLE
            binding.searchResultsContainer.visibility = View.GONE
        }
    }

    private fun showSortMenu(anchor: View) {
        val currentOrder = lastState?.searchSortOrder ?: SearchSortOrder.NEWEST_FIRST
        val popup = PopupMenu(requireContext(), anchor)
        SearchSortOrder.entries.forEachIndexed { index, order ->
            val label = if (order == currentOrder) "✓ ${order.label}" else order.label
            popup.menu.add(0, index, index, label)
        }
        popup.setOnMenuItemClickListener { item ->
            val chosen = SearchSortOrder.entries.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener false
            viewModel.updateSearchSortOrder(chosen)
            true
        }
        popup.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
