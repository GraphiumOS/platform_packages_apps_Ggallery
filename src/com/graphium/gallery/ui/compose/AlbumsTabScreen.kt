package com.graphium.gallery.ui.compose

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.graphium.gallery.data.model.Album
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.ui.state.GalleryUiState

@Composable
fun AlbumsTabScreen(
    state: GalleryUiState,
    bottomPadding: Dp,
    activeAlbum: Album?,
    onSelectAlbum: (Album?) -> Unit,
    getItemsForAlbum: (Album) -> List<MediaItem>,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
    onPlaySlideshow: (List<MediaItem>) -> Unit,
    onCreateAlbum: (String) -> Unit,
    onRenameCustomAlbum: (Long, String) -> Unit,
    onDeleteCustomAlbum: (Long) -> Unit,
    onToggleFolderHidden: (Long, String, Boolean) -> Unit,
    onImportSaf: () -> Unit,
    onExportSaf: (List<MediaItem>) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var showCreateDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = activeAlbum != null) {
        onSelectAlbum(null)
    }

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
        if (activeAlbum != null) {
            AlbumDetailContent(
                album = activeAlbum,
                items = getItemsForAlbum(activeAlbum),
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onBack = { onSelectAlbum(null) },
                onMediaClick = onMediaClick,
                onMediaLongClick = onMediaLongClick,
                onPlaySlideshow = onPlaySlideshow,
                onRenameCustomAlbum = onRenameCustomAlbum,
                onDeleteCustomAlbum = { id ->
                    onDeleteCustomAlbum(id)
                    onSelectAlbum(null)
                },
                onToggleFolderHidden = { bucketId, name, hide ->
                    onToggleFolderHidden(bucketId, name, hide)
                    onSelectAlbum(null)
                },
                onExportSaf = onExportSaf,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = statusTop + 10.dp,
                    bottom = bottomPadding + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Header + New Album + Import SAF
                item(key = "albums_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text("Albums", style = GalleryPageTitleStyle, color = scheme.onBackground)
                                Text(
                                    text = "${state.deviceAlbums.size} folders • ${state.customAlbums.size} custom",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GalleryHeaderCircleButton(Icons.Rounded.FileUpload, "Import media", onClick = onImportSaf)
                                GalleryHeaderCircleButton(
                                    icon = Icons.Rounded.Add,
                                    description = "New album",
                                    containerColor = scheme.primaryContainer,
                                    contentColor = scheme.onPrimaryContainer,
                                    onClick = { showCreateDialog = true },
                                )
                            }
                        }
                    }
                }

                // Smart Categories Horizontal Carousel
                if (state.smartAlbums.isNotEmpty()) {
                    item(key = "smart_cats") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            GallerySectionLabel("SMART CATEGORIES", modifier = Modifier.padding(horizontal = 16.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(state.smartAlbums, key = { it.id }) { smart ->
                                    Surface(
                                        onClick = { onSelectAlbum(smart) },
                                        shape = RoundedCornerShape(22.dp),
                                        color = scheme.surfaceContainer,
                                        modifier = Modifier.width(136.dp),
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            MediaThumbnail(
                                                data = smart.coverUri,
                                                contentDescription = smart.name,
                                                shape = RoundedCornerShape(16.dp),
                                                sizePx = 260,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(92.dp),
                                            )
                                            Spacer(Modifier.height(8.dp))
                                            Text(smart.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${smart.itemCount} items", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Custom Albums Grid (2-column)
                if (state.customAlbums.isNotEmpty()) {
                    item(key = "custom_albums") {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            GallerySectionLabel("MY ALBUMS")
                            AlbumTwoColumnGrid(state.customAlbums, onSelectAlbum)
                        }
                    }
                }

                // Device Folders Grid (2-column)
                if (state.deviceAlbums.isNotEmpty()) {
                    item(key = "device_albums") {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            GallerySectionLabel("ON THIS DEVICE")
                            AlbumTwoColumnGrid(state.deviceAlbums, onSelectAlbum)
                        }
                    }
                }

                // Hidden Albums when enabled
                if (state.hiddenAlbums.isNotEmpty() && state.preferences.showHiddenAlbums) {
                    item(key = "hidden_albums") {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            GallerySectionLabel("HIDDEN FOLDERS")
                            AlbumTwoColumnGrid(state.hiddenAlbums, onSelectAlbum)
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Album") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Album name") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onCreateAlbum(name.trim())
                        showCreateDialog = false
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AlbumTwoColumnGrid(
    albums: List<Album>,
    onSelect: (Album) -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        albums.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                pair.forEach { album ->
                    val sizeText = remember(album.totalSizeBytes) { Formatter.formatShortFileSize(context, album.totalSizeBytes) }
                    Surface(
                        onClick = { onSelect(album) },
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
                                MediaThumbnail(
                                    data = album.coverUri,
                                    contentDescription = album.name,
                                    shape = RoundedCornerShape(16.dp),
                                    sizePx = 320,
                                    placeholderIcon = Icons.Rounded.Folder,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (album.isHidden) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.65f),
                                        shape = CircleShape,
                                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Rounded.VisibilityOff, contentDescription = "Hidden", tint = Color.White, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(album.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${album.itemCount} items • $sizeText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AlbumDetailContent(
    album: Album,
    items: List<MediaItem>,
    state: GalleryUiState,
    statusTop: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
    onPlaySlideshow: (List<MediaItem>) -> Unit,
    onRenameCustomAlbum: (Long, String) -> Unit,
    onDeleteCustomAlbum: (Long) -> Unit,
    onToggleFolderHidden: (Long, String, Boolean) -> Unit,
    onExportSaf: (List<MediaItem>) -> Unit,
) {
    val context = LocalContext.current
    var showRename by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val sizeText = remember(album.totalSizeBytes) { Formatter.formatShortFileSize(context, album.totalSizeBytes) }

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
        item(key = "detail_hdr", span = { GridItemSpan(maxLineSpan) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(42.dp)) {
                            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(album.name, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${items.size} items • $sizeText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (album.isCustom && album.customAlbumId != null) {
                            IconButton(onClick = { showRename = true }) { Icon(Icons.Rounded.Edit, contentDescription = "Rename") }
                            IconButton(onClick = { showDeleteConfirm = true }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                            }
                        } else if (album.bucketId != null) {
                            IconButton(onClick = { onToggleFolderHidden(album.bucketId, album.name, !album.isHidden) }) {
                                Icon(
                                    imageVector = if (album.isHidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                    contentDescription = if (album.isHidden) "Unhide folder" else "Hide folder",
                                )
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        enabled = items.isNotEmpty(),
                        onClick = { onPlaySlideshow(items) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Slideshow", fontWeight = FontWeight.Bold)
                    }
                    FilledTonalButton(
                        enabled = items.isNotEmpty(),
                        onClick = { onExportSaf(items) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        items(items, key = { "alb_${it.id}" }) { item ->
            MediaGridTile(
                item = item,
                isSelected = item.id in state.selectedIds,
                isSelectionMode = state.isSelectionMode,
                onClick = { onMediaClick(item, items) },
                onLongClick = { onMediaLongClick(item) },
            )
        }
    }

    if (showRename && album.customAlbumId != null) {
        var nextName by remember { mutableStateOf(album.name) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Rename Album") },
            text = {
                OutlinedTextField(
                    value = nextName,
                    onValueChange = { nextName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = nextName.isNotBlank(),
                    onClick = {
                        onRenameCustomAlbum(album.customAlbumId, nextName.trim())
                        showRename = false
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("Cancel") } },
        )
    }

    if (showDeleteConfirm && album.customAlbumId != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete album?") },
            text = { Text("Delete custom album \"${album.name}\"? Your photos and videos will not be deleted.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteCustomAlbum(album.customAlbumId)
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } },
        )
    }
}
