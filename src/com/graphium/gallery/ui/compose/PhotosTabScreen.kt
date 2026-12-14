package com.graphium.gallery.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MemoryHighlight
import com.graphium.gallery.data.model.TimelineGroupBy
import com.graphium.gallery.ui.state.GalleryUiState

@Composable
fun PhotosTabScreen(
    state: GalleryUiState,
    bottomPadding: Dp,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
    onToggleSectionSelect: (List<Long>) -> Unit,
    onOpenMemory: (MemoryHighlight) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onGroupByChange: (TimelineGroupBy) -> Unit,
    onLayoutModeChange: (LayoutMode) -> Unit,
    onGridColumnsChange: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val prefs = state.preferences
    val columns = prefs.gridColumns.coerceIn(2, 5)
    val isListMode = prefs.layoutMode == LayoutMode.LIST
    val photoCount = remember(state.visibleMedia) { state.visibleMedia.count { !it.isVideo } }
    val videoCount = remember(state.visibleMedia) { state.visibleMedia.count { it.isVideo } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        scheme.primaryContainer.copy(alpha = 0.24f),
                        scheme.background,
                        scheme.background,
                    )
                )
            ),
    ) {
        if (state.visibleMedia.isEmpty() && !state.isLoading) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = statusTop + 12.dp, start = 20.dp, end = 20.dp),
            ) {
                PhotosTopBar(
                    isListMode = isListMode,
                    onOpenSearch = onOpenSearch,
                    onToggleLayout = {
                        onLayoutModeChange(if (isListMode) LayoutMode.GRID else LayoutMode.LIST)
                    },
                    onOpenSettings = onOpenSettings,
                )
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Surface(
                        color = scheme.surfaceContainerLow,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            GalleryIconBadge(Icons.Rounded.PhotoLibrary, GalleryTone.PRIMARY, size = 60.dp)
                            Text("No photos or videos yet", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                            Text(
                                text = "Capture photos or place media on your device to browse them offline here.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                            )
                            Button(onClick = onRefresh, shape = RoundedCornerShape(50)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Refresh")
                            }
                        }
                    }
                }
            }
            return@Box
        }

        if (isListMode) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = statusTop + 10.dp,
                    bottom = bottomPadding + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "header_list") {
                    PhotosHeaderBlock(
                        photoCount = photoCount,
                        videoCount = videoCount,
                        memories = state.memories,
                        groupBy = prefs.groupBy,
                        columns = columns,
                        isListMode = true,
                        onOpenMemory = onOpenMemory,
                        onOpenSearch = onOpenSearch,
                        onToggleLayout = { onLayoutModeChange(LayoutMode.GRID) },
                        onOpenSettings = onOpenSettings,
                        onGroupByChange = onGroupByChange,
                        onGridColumnsChange = onGridColumnsChange,
                    )
                }

                state.timelineSections.forEach { section ->
                    item(key = "sec_h_${section.key}") {
                        TimelineSectionHeaderRow(
                            title = section.title,
                            count = section.items.size,
                            allSelected = section.items.isNotEmpty() && section.items.all { it.id in state.selectedIds },
                            isSelectionMode = state.isSelectionMode,
                            onSelectSection = { onToggleSectionSelect(section.items.map { it.id }) },
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    items(section.items, key = { "list_${it.id}" }) { item ->
                        MediaListRow(
                            item = item,
                            isSelected = item.id in state.selectedIds,
                            onClick = { onMediaClick(item, state.visibleMedia) },
                            onLongClick = { onMediaLongClick(item) },
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 10.dp,
                    end = 10.dp,
                    top = statusTop + 10.dp,
                    bottom = bottomPadding + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "header_grid", span = { GridItemSpan(maxLineSpan) }) {
                    PhotosHeaderBlock(
                        photoCount = photoCount,
                        videoCount = videoCount,
                        memories = state.memories,
                        groupBy = prefs.groupBy,
                        columns = columns,
                        isListMode = false,
                        onOpenMemory = onOpenMemory,
                        onOpenSearch = onOpenSearch,
                        onToggleLayout = { onLayoutModeChange(LayoutMode.LIST) },
                        onOpenSettings = onOpenSettings,
                        onGroupByChange = onGroupByChange,
                        onGridColumnsChange = onGridColumnsChange,
                        horizontalInset = 8.dp,
                    )
                }

                state.timelineSections.forEach { section ->
                    item(key = "sec_g_${section.key}", span = { GridItemSpan(maxLineSpan) }) {
                        TimelineSectionHeaderRow(
                            title = section.title,
                            count = section.items.size,
                            allSelected = section.items.isNotEmpty() && section.items.all { it.id in state.selectedIds },
                            isSelectionMode = state.isSelectionMode,
                            onSelectSection = { onToggleSectionSelect(section.items.map { it.id }) },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                        )
                    }
                    items(section.items, key = { "grid_${it.id}" }) { item ->
                        MediaGridTile(
                            item = item,
                            isSelected = item.id in state.selectedIds,
                            isSelectionMode = state.isSelectionMode,
                            onClick = { onMediaClick(item, state.visibleMedia) },
                            onLongClick = { onMediaLongClick(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotosTopBar(
    isListMode: Boolean,
    onOpenSearch: () -> Unit,
    onToggleLayout: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(50),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text("Graphium", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GalleryHeaderCircleButton(Icons.Rounded.Search, "Search", onClick = onOpenSearch)
            GalleryHeaderCircleButton(
                icon = if (isListMode) Icons.Rounded.GridView else Icons.Rounded.ViewAgenda,
                description = "Switch layout",
                onClick = onToggleLayout,
            )
            GalleryHeaderCircleButton(
                icon = Icons.Rounded.Settings,
                description = "Settings",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                onClick = onOpenSettings,
            )
        }
    }
}

@Composable
private fun PhotosHeaderBlock(
    photoCount: Int,
    videoCount: Int,
    memories: List<MemoryHighlight>,
    groupBy: TimelineGroupBy,
    columns: Int,
    isListMode: Boolean,
    onOpenMemory: (MemoryHighlight) -> Unit,
    onOpenSearch: () -> Unit,
    onToggleLayout: () -> Unit,
    onOpenSettings: () -> Unit,
    onGroupByChange: (TimelineGroupBy) -> Unit,
    onGridColumnsChange: (Int) -> Unit,
    horizontalInset: Dp = 16.dp,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.padding(horizontal = horizontalInset)) {
            PhotosTopBar(
                isListMode = isListMode,
                onOpenSearch = onOpenSearch,
                onToggleLayout = onToggleLayout,
                onOpenSettings = onOpenSettings,
            )
        }

        Column(modifier = Modifier.padding(horizontal = horizontalInset + 2.dp)) {
            Text(
                text = "Photos",
                style = GalleryPageTitleStyle,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "$photoCount photos • $videoCount videos",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Expressive Memories Highlights Carousel
        if (memories.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = horizontalInset),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(memories, key = { it.id }) { mem ->
                    Surface(
                        onClick = { onOpenMemory(mem) },
                        shape = RoundedCornerShape(26.dp),
                        modifier = Modifier
                            .width(210.dp)
                            .height(148.dp),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            MediaThumbnail(
                                data = mem.coverUri,
                                contentDescription = mem.title,
                                shape = RoundedCornerShape(26.dp),
                                sizePx = 420,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Black.copy(alpha = 0.1f),
                                                Color.Black.copy(alpha = 0.72f),
                                            )
                                        )
                                    ),
                            )
                            Surface(
                                color = Color.Black.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color(0xFF7DD3FC), modifier = Modifier.size(13.dp))
                                    Text(mem.dateLabel, style = MaterialTheme.typography.labelSmall, color = Color.White)
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                                    .size(32.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Slideshow", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(14.dp),
                            ) {
                                Text(
                                    text = mem.title,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = mem.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.8f),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Grouping & Grid Density Pill Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = horizontalInset),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineGroupBy.entries.forEach { g ->
                val selected = g == groupBy
                Surface(
                    onClick = { onGroupByChange(g) },
                    shape = RoundedCornerShape(50),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        text = g.label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (!isListMode) {
                Spacer(Modifier.width(4.dp))
                Surface(
                    onClick = {
                        val next = when (columns) {
                            3 -> 4
                            4 -> 5
                            else -> 3
                        }
                        onGridColumnsChange(next)
                    },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = "${columns}× Grid",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TimelineSectionHeaderRow(
    title: String,
    count: Int,
    allSelected: Boolean,
    isSelectionMode: Boolean,
    onSelectSection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onSelectSection)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isSelectionMode) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Select section",
                    tint = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
