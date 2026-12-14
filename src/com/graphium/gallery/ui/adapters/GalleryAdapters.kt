package com.graphium.gallery.ui.adapters

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.request.crossfade
import com.google.android.material.color.MaterialColors
import com.graphium.gallery.R
import com.graphium.gallery.data.model.Album
import com.graphium.gallery.data.model.FaceCluster
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MediaType
import com.graphium.gallery.data.model.MemoryHighlight
import com.graphium.gallery.data.repository.MediaStoreRepository
import com.graphium.gallery.databinding.ItemAlbumCardBinding
import com.graphium.gallery.databinding.ItemFaceClusterBinding
import com.graphium.gallery.databinding.ItemMediaGridBinding
import com.graphium.gallery.databinding.ItemMediaListBinding
import com.graphium.gallery.databinding.ItemMemoryCardBinding
import com.graphium.gallery.databinding.ItemSectionHeaderBinding
import com.graphium.gallery.databinding.ItemUtilityRowBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface MediaFeedRow {
    data class SectionHeader(
        val key: String,
        val title: String,
        val count: Int,
        val itemIds: List<Long> = emptyList()
    ) : MediaFeedRow
    data class MediaEntry(val item: MediaItem) : MediaFeedRow
}

/**
 * Multi-view-type RecyclerView adapter supporting Grid, Timeline (with section headers),
 * and List layouts, plus multi-select overlays and Coil 3 fast thumbnail caching.
 */
class MediaTimelineAdapter(
    private val onMediaClick: (MediaItem) -> Unit,
    private val onMediaLongClick: (MediaItem) -> Unit,
    private val onSectionSelectToggle: ((List<Long>) -> Unit)? = null
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<MediaFeedRow> = emptyList()
    private var selectedIds: Set<Long> = emptySet()
    private var layoutMode: LayoutMode = LayoutMode.GRID

    private val dateFormatter = SimpleDateFormat("MMM d, yyyy • HH:mm", Locale.getDefault())

    fun submit(
        newRows: List<MediaFeedRow>,
        newSelectedIds: Set<Long>,
        newLayoutMode: LayoutMode
    ) {
        rows = newRows
        selectedIds = newSelectedIds
        layoutMode = newLayoutMode
        notifyDataSetChanged()
    }

    fun getMediaItemsOnly(): List<MediaItem> =
        rows.mapNotNull { (it as? MediaFeedRow.MediaEntry)?.item }

    fun createSpanSizeLookup(columns: Int): GridLayoutManager.SpanSizeLookup {
        return object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int {
                if (position !in rows.indices) return 1
                return when {
                    layoutMode == LayoutMode.LIST -> columns
                    rows[position] is MediaFeedRow.SectionHeader -> columns
                    else -> 1
                }
            }
        }
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int {
        return when (rows[position]) {
            is MediaFeedRow.SectionHeader -> TYPE_HEADER
            is MediaFeedRow.MediaEntry -> if (layoutMode == LayoutMode.LIST) TYPE_LIST else TYPE_GRID
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(ItemSectionHeaderBinding.inflate(inflater, parent, false))
            TYPE_LIST -> ListVH(ItemMediaListBinding.inflate(inflater, parent, false))
            else -> GridVH(ItemMediaGridBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is MediaFeedRow.SectionHeader -> (holder as HeaderVH).bind(row)
            is MediaFeedRow.MediaEntry -> {
                val isSelected = row.item.id in selectedIds
                if (holder is ListVH) {
                    holder.bind(row.item, isSelected)
                } else if (holder is GridVH) {
                    holder.bind(row.item, isSelected)
                }
            }
        }
    }

    private inner class HeaderVH(private val b: ItemSectionHeaderBinding) :
        RecyclerView.ViewHolder(b.root) {
        fun bind(header: MediaFeedRow.SectionHeader) {
            b.tvSectionTitle.text = header.title
            b.tvSectionCount.text = "${header.count}"
            val selectable = onSectionSelectToggle != null && header.itemIds.isNotEmpty()
            b.btnSelectSection.visibility = if (selectable) View.VISIBLE else View.GONE
            if (selectable) {
                val allSelected = header.itemIds.all { it in selectedIds }
                b.btnSelectSection.setImageResource(
                    if (allSelected) R.drawable.ic_check_circle else R.drawable.ic_circle_outline
                )
                val colorAttr = if (allSelected) {
                    androidx.appcompat.R.attr.colorPrimary
                } else {
                    com.google.android.material.R.attr.colorOnSurfaceVariant
                }
                val tintColor = MaterialColors.getColor(
                    b.btnSelectSection,
                    colorAttr
                )
                b.btnSelectSection.imageTintList = ColorStateList.valueOf(tintColor)
                b.btnSelectSection.contentDescription =
                    if (allSelected) "Deselect ${header.title}" else "Select all in ${header.title}"
                b.btnSelectSection.setOnClickListener {
                    onSectionSelectToggle.invoke(header.itemIds)
                }
            } else {
                b.btnSelectSection.setOnClickListener(null)
            }
        }
    }

    private inner class GridVH(private val b: ItemMediaGridBinding) :
        RecyclerView.ViewHolder(b.root) {
        fun bind(item: MediaItem, isSelected: Boolean) {
            b.ivThumb.load(item.contentUri) {
                size(360)
                crossfade(true)
            }

            b.selectionScrim.visibility = if (isSelected) View.VISIBLE else View.GONE
            b.ivSelectedCheck.visibility = if (isSelected) View.VISIBLE else View.GONE
            b.ivFavBadge.visibility = if (item.isFavorite) View.VISIBLE else View.GONE

            val badgeText = when {
                item.isVideo -> MediaStoreRepository.formatDuration(item.durationMs)
                item.mediaType == MediaType.GIF -> "GIF"
                item.mediaType == MediaType.RAW -> "RAW"
                else -> null
            }
            if (badgeText != null) {
                b.tvMediaBadge.visibility = View.VISIBLE
                b.tvMediaBadge.text = badgeText
            } else {
                b.tvMediaBadge.visibility = View.GONE
            }

            b.cardTile.scaleX = if (isSelected) 0.92f else 1f
            b.cardTile.scaleY = if (isSelected) 0.92f else 1f

            b.root.setOnClickListener { onMediaClick(item) }
            b.root.setOnLongClickListener {
                onMediaLongClick(item)
                true
            }
        }
    }

    private inner class ListVH(private val b: ItemMediaListBinding) :
        RecyclerView.ViewHolder(b.root) {
        fun bind(item: MediaItem, isSelected: Boolean) {
            b.ivListThumb.load(item.contentUri) {
                size(240)
                crossfade(true)
            }
            b.tvListTitle.text = item.displayName
            val typeTag = when {
                item.isVideo -> "Video • ${MediaStoreRepository.formatDuration(item.durationMs)}"
                item.mediaType == MediaType.GIF -> "GIF"
                item.mediaType == MediaType.RAW -> "RAW"
                else -> item.category.displayName
            }
            b.tvListSubtitle.text = "${item.bucketName} • $typeTag"
            b.tvListMeta.text =
                "${MediaStoreRepository.formatFileSize(item.sizeBytes)} • ${dateFormatter.format(Date(item.effectiveTimestampMs))}"

            b.ivListStatus.visibility = if (isSelected || item.isFavorite) View.VISIBLE else View.GONE
            b.ivListStatus.setImageResource(
                if (isSelected) R.drawable.ic_check_circle else R.drawable.ic_favorite
            )

            b.cardListRow.strokeWidth = if (isSelected) 4 else 0
            b.root.setOnClickListener { onMediaClick(item) }
            b.root.setOnLongClickListener {
                onMediaLongClick(item)
                true
            }
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_GRID = 1
        private const val TYPE_LIST = 2
    }
}

class MemoriesAdapter(
    private val onMemoryClick: (MemoryHighlight) -> Unit
) : RecyclerView.Adapter<MemoriesAdapter.VH>() {

    private var items: List<MemoryHighlight> = emptyList()

    fun submit(list: List<MemoryHighlight>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemMemoryCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(private val b: ItemMemoryCardBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(memory: MemoryHighlight) {
            b.ivMemoryCover.load(memory.coverUri) {
                size(420)
                crossfade(true)
            }
            b.tvMemoryBadge.text = memory.dateLabel
            b.tvMemoryTitle.text = memory.title
            b.tvMemorySubtitle.text = memory.subtitle
            b.root.setOnClickListener { onMemoryClick(memory) }
        }
    }
}

class AlbumsAdapter(
    private val horizontalFixedWidthDp: Int? = null,
    private val onAlbumLongClick: ((Album) -> Unit)? = null,
    private val onAlbumClick: (Album) -> Unit
) : RecyclerView.Adapter<AlbumsAdapter.VH>() {

    private var items: List<Album> = emptyList()
    private var selectedAlbumIds: Set<String> = emptySet()
    private var selectionModeActive: Boolean = false

    fun submit(
        list: List<Album>,
        selectedIds: Set<String> = emptySet(),
        isSelectionMode: Boolean = selectedIds.isNotEmpty()
    ) {
        items = list
        selectedAlbumIds = selectedIds
        selectionModeActive = isSelectionMode || selectedIds.isNotEmpty()
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemAlbumCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        if (horizontalFixedWidthDp != null) {
            val px = (horizontalFixedWidthDp * parent.resources.displayMetrics.density).toInt()
            b.root.layoutParams = RecyclerView.LayoutParams(px, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(private val b: ItemAlbumCardBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(album: Album) {
            val isSelected = album.id in selectedAlbumIds
            val density = b.root.resources.displayMetrics.density
            if (album.coverUri != null) {
                b.ivAlbumCover.load(album.coverUri) {
                    size(360)
                    crossfade(true)
                }
            } else {
                b.ivAlbumCover.setImageResource(R.drawable.ic_folder)
            }
            b.tvAlbumName.text = album.name
            b.tvAlbumMeta.text =
                "${album.itemCount} items • ${MediaStoreRepository.formatFileSize(album.totalSizeBytes)}"
            b.tvAlbumTag.visibility = when {
                album.isHidden -> View.VISIBLE
                album.isCustom -> View.VISIBLE
                else -> View.GONE
            }
            b.tvAlbumTag.text = if (album.isHidden) "Hidden" else "Custom"

            b.albumSelectionScrim.visibility = if (isSelected) View.VISIBLE else View.GONE
            b.cardAlbumCover.strokeWidth = if (isSelected) (2.5f * density).toInt() else 0
            val scale = if (isSelected) 0.96f else 1f
            b.cardAlbumCover.scaleX = scale
            b.cardAlbumCover.scaleY = scale

            if (selectionModeActive) {
                b.albumSelectBadge.visibility = View.VISIBLE
                if (isSelected) {
                    b.albumSelectBadge.setBackgroundResource(R.drawable.bg_selection_badge_circle)
                    b.ivAlbumSelectedCheck.setImageResource(R.drawable.ic_check_circle)
                    val primary = MaterialColors.getColor(
                        b.root,
                        androidx.appcompat.R.attr.colorPrimary,
                        Color.parseColor("#1A56DB")
                    )
                    ImageViewCompat.setImageTintList(
                        b.ivAlbumSelectedCheck,
                        ColorStateList.valueOf(primary)
                    )
                } else {
                    b.albumSelectBadge.setBackgroundResource(R.drawable.bg_selection_badge_unselected)
                    b.ivAlbumSelectedCheck.setImageResource(R.drawable.ic_circle_outline)
                    ImageViewCompat.setImageTintList(
                        b.ivAlbumSelectedCheck,
                        ColorStateList.valueOf(Color.WHITE)
                    )
                }
            } else {
                b.albumSelectBadge.visibility = View.GONE
            }

            b.root.setOnClickListener { onAlbumClick(album) }
            b.root.setOnLongClickListener {
                if (onAlbumLongClick != null) {
                    onAlbumLongClick.invoke(album)
                    true
                } else {
                    false
                }
            }
        }
    }
}

class FaceClustersAdapter(
    private val onClusterClick: (FaceCluster) -> Unit
) : RecyclerView.Adapter<FaceClustersAdapter.VH>() {

    private var items: List<FaceCluster> = emptyList()

    fun submit(list: List<FaceCluster>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemFaceClusterBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(private val b: ItemFaceClusterBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(cluster: FaceCluster) {
            b.ivFaceAvatar.load(cluster.representativeUri) {
                size(200)
                crossfade(true)
            }
            b.tvFaceLabel.text = cluster.label
            b.tvFaceCount.text = "${cluster.count}"
            b.root.setOnClickListener { onClusterClick(cluster) }
        }
    }
}

data class UtilityRowItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbUri: Uri? = null,
    val thumbBitmap: Bitmap? = null,
    val primaryActionLabel: String,
    val onPrimaryAction: () -> Unit,
    val onSecondaryAction: (() -> Unit)? = null,
    val onRowClick: (() -> Unit)? = null,
    val onRowLongClick: (() -> Unit)? = null,
    val isSelectionMode: Boolean = false,
    val isSelected: Boolean = false
)

class UtilityRowAdapter : RecyclerView.Adapter<UtilityRowAdapter.VH>() {

    private var items: List<UtilityRowItem> = emptyList()

    fun submit(list: List<UtilityRowItem>) {
        items = list
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemUtilityRowBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])

    inner class VH(private val b: ItemUtilityRowBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: UtilityRowItem) {
            val density = b.root.resources.displayMetrics.density
            when {
                row.thumbBitmap != null -> b.ivUtilityThumb.setImageBitmap(row.thumbBitmap)
                row.thumbUri != null -> b.ivUtilityThumb.load(row.thumbUri) {
                    size(200)
                    crossfade(true)
                }
                else -> b.ivUtilityThumb.setImageResource(R.drawable.ic_folder)
            }
            b.tvUtilityTitle.text = row.title
            b.tvUtilitySubtitle.text = row.subtitle

            if (row.isSelectionMode) {
                b.ivUtilitySelect.visibility = View.VISIBLE
                b.btnUtilityPrimary.visibility = View.GONE
                b.btnUtilitySecondary.visibility = View.GONE
                b.cardUtilityRow.strokeWidth = if (row.isSelected) (2f * density).toInt() else 0
                b.ivUtilitySelect.setImageResource(
                    if (row.isSelected) R.drawable.ic_check_circle else R.drawable.ic_circle_outline
                )
                val tintAttr = if (row.isSelected) {
                    androidx.appcompat.R.attr.colorPrimary
                } else {
                    com.google.android.material.R.attr.colorOnSurfaceVariant
                }
                val tintColor = MaterialColors.getColor(b.ivUtilitySelect, tintAttr)
                ImageViewCompat.setImageTintList(
                    b.ivUtilitySelect,
                    ColorStateList.valueOf(tintColor)
                )
            } else {
                b.ivUtilitySelect.visibility = View.GONE
                b.cardUtilityRow.strokeWidth = 0
                b.btnUtilityPrimary.visibility = View.VISIBLE
                b.btnUtilityPrimary.text = row.primaryActionLabel
                b.btnUtilityPrimary.setOnClickListener { row.onPrimaryAction() }

                if (row.onSecondaryAction != null) {
                    b.btnUtilitySecondary.visibility = View.VISIBLE
                    b.btnUtilitySecondary.setOnClickListener { row.onSecondaryAction.invoke() }
                } else {
                    b.btnUtilitySecondary.visibility = View.GONE
                }
            }

            b.root.setOnClickListener { row.onRowClick?.invoke() }
            b.root.setOnLongClickListener {
                if (row.onRowLongClick != null) {
                    row.onRowLongClick.invoke()
                    true
                } else {
                    false
                }
            }
        }
    }
}
