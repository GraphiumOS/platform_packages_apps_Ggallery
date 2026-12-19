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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.graphium.gallery.data.model.FaceCluster
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.SearchMediaFilter
import com.graphium.gallery.data.model.SearchSortOrder
import com.graphium.gallery.ui.state.GalleryUiState

@Composable
fun SearchTabScreen(
    state: GalleryUiState,
    bottomPadding: Dp,
    onQueryChange: (String) -> Unit,
    onFilterChange: (SearchMediaFilter) -> Unit,
    onSortChange: (SearchSortOrder) -> Unit,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
    onOpenFaceCluster: (FaceCluster) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var showSortMenu by remember { mutableStateOf(false) }

    val results = remember(state.visibleMedia, state.searchQuery, state.searchFilter, state.searchSortOrder) {
        state.filteredSearchResults
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        scheme.primaryContainer.copy(alpha = 0.22f),
                        scheme.background,
                        scheme.background,
                    )
                )
            ),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(state.preferences.gridColumns.coerceIn(3, 5)),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 10.dp,
                end = 10.dp,
                top = statusTop + 10.dp,
                bottom = bottomPadding + 28.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "search_header", span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Search", style = GalleryPageTitleStyle, color = scheme.onBackground)
                        Box {
                            Surface(
                                onClick = { showSortMenu = true },
                                shape = RoundedCornerShape(50),
                                color = scheme.surfaceContainerHigh,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort", modifier = Modifier.size(18.dp))
                                    Text(state.searchSortOrder.label, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                SearchSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = order.label,
                                                fontWeight = if (order == state.searchSortOrder) FontWeight.Bold else FontWeight.Normal,
                                                color = if (order == state.searchSortOrder) scheme.primary else scheme.onSurface,
                                            )
                                        },
                                        onClick = {
                                            onSortChange(order)
                                            showSortMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    GallerySearchPill(
                        value = state.searchQuery,
                        onValueChange = onQueryChange,
                        placeholder = "Search photos, dates, folders, tags...",
                    )

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SearchMediaFilter.entries.forEach { f ->
                            val selected = f == state.searchFilter
                            Surface(
                                onClick = { onFilterChange(f) },
                                shape = RoundedCornerShape(50),
                                color = if (selected) scheme.primary else scheme.surfaceContainerLow,
                                contentColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
                            ) {
                                Text(
                                    text = f.label,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    // Offline People / Face Clusters when query is empty
                    if (state.searchQuery.isBlank() && state.faceClusters.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GallerySectionLabel("PEOPLE (ON-DEVICE)")
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(state.faceClusters, key = { it.id }) { cluster ->
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .width(74.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { onOpenFaceCluster(cluster) }
                                            .padding(4.dp),
                                    ) {
                                        MediaThumbnail(
                                            data = cluster.representativeUri,
                                            contentDescription = cluster.label,
                                            shape = CircleShape,
                                            sizePx = 180,
                                            modifier = Modifier.size(62.dp),
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(cluster.label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }

                    // Offline Detected Smart Tags when query is empty
                    if (state.searchQuery.isBlank() && state.topDetectedTags.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            GallerySectionLabel("SMART TAGS")
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                state.topDetectedTags.take(12).forEach { (tag, count) ->
                                    FilterChip(
                                        selected = false,
                                        onClick = { onQueryChange(tag) },
                                        label = { Text("$tag ($count)") },
                                        shape = RoundedCornerShape(50),
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "${results.size} result(s)",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 6.dp, start = 4.dp),
                    )
                }
            }

            if (results.isEmpty()) {
                item(key = "empty_search", span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No matching photos or videos",
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                items(results, key = { "sr_${it.id}" }) { item ->
                    MediaGridTile(
                        item = item,
                        isSelected = item.id in state.selectedIds,
                        isSelectionMode = state.isSelectionMode,
                        onClick = { onMediaClick(item, results) },
                        onLongClick = { onMediaLongClick(item) },
                    )
                }
            }
        }
    }
}
