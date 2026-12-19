package com.graphium.gallery.ui.compose

import android.graphics.Bitmap
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.graphium.gallery.data.local.TrashItemEntity
import com.graphium.gallery.data.model.ExifRemovalMode
import com.graphium.gallery.data.model.ExifScheduleInterval
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.ThemeMode
import com.graphium.gallery.data.model.TimelineGroupBy
import com.graphium.gallery.data.model.VaultMediaItem
import com.graphium.gallery.ui.state.GalleryUiState
import com.graphium.gallery.ui.state.GalleryViewModel

enum class LibrarySubPage {
    HUB,
    FAVORITES,
    RECENT,
    VAULT,
    TRASH,
    DUPLICATES,
    BLURRY,
    EXIF_CLEANER,
    SETTINGS,
}

@Composable
fun CollectionsTabScreen(
    state: GalleryUiState,
    viewModel: GalleryViewModel,
    subPage: LibrarySubPage,
    onSubPageChange: (LibrarySubPage) -> Unit,
    bottomPadding: Dp,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
    onRequestVaultAuth: (onUnlocked: () -> Unit) -> Unit,
    onRequestSafImport: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    BackHandler(enabled = subPage != LibrarySubPage.HUB) {
        onSubPageChange(LibrarySubPage.HUB)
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
        when (subPage) {
            LibrarySubPage.HUB -> LibraryHubContent(
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onOpenSubPage = { target ->
                    if (target == LibrarySubPage.VAULT && !state.isVaultUnlocked) {
                        onRequestVaultAuth {
                            viewModel.setVaultUnlocked(true)
                            onSubPageChange(LibrarySubPage.VAULT)
                        }
                    } else {
                        onSubPageChange(target)
                    }
                },
                onRequestSafImport = onRequestSafImport,
            )

            LibrarySubPage.FAVORITES -> SimpleMediaGridSubPage(
                title = "Favorites",
                subtitle = "${state.favorites.size} favorite items",
                items = state.favorites,
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                emptyText = "Tap the heart on any photo or video to save it here.",
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onMediaClick = onMediaClick,
                onMediaLongClick = onMediaLongClick,
            )

            LibrarySubPage.RECENT -> SimpleMediaGridSubPage(
                title = "Recently Viewed",
                subtitle = "${state.recentlyViewed.size} items",
                items = state.recentlyViewed,
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                emptyText = "Photos and videos you view appear here.",
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onMediaClick = onMediaClick,
                onMediaLongClick = onMediaLongClick,
            )

            LibrarySubPage.VAULT -> VaultSubPage(
                items = state.vaultItems,
                isUnlocked = state.isVaultUnlocked,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onLockVault = {
                    viewModel.setVaultUnlocked(false)
                    onSubPageChange(LibrarySubPage.HUB)
                },
                onUnlockRequest = {
                    onRequestVaultAuth { viewModel.setVaultUnlocked(true) }
                },
                onRestoreItem = { viewModel.unlockVaultItem(it) },
                onDeleteItem = { viewModel.deleteVaultItem(it) },
                decryptThumbnail = { item -> viewModel.vaultManager.decryptThumbnailBitmap(item) },
            )

            LibrarySubPage.TRASH -> TrashSubPage(
                items = state.trashItems,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onRestore = { viewModel.restoreTrashItems(listOf(it.mediaId)) },
                onRestoreAll = { viewModel.restoreTrashItems(state.trashItems.map { it.mediaId }) },
                onDeleteForever = { viewModel.permanentlyDeleteTrashItems(listOf(it)) },
                onEmptyTrash = { viewModel.permanentlyDeleteTrashItems(state.trashItems) },
            )

            LibrarySubPage.DUPLICATES -> DuplicatesSubPage(
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onMediaClick = onMediaClick,
                onMediaLongClick = onMediaLongClick,
                onTrashDuplicates = { items -> viewModel.moveItemsToTrash(items) },
            )

            LibrarySubPage.BLURRY -> SimpleMediaGridSubPage(
                title = "Blurry Photos",
                subtitle = "${state.blurryItems.size} detected offline",
                items = state.blurryItems,
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                emptyText = "No blurry photos detected.",
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onMediaClick = onMediaClick,
                onMediaLongClick = onMediaLongClick,
            )

            LibrarySubPage.EXIF_CLEANER -> ExifCleanerSubPage(
                items = state.exifMediaItems,
                state = state,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
                onCleanAll = { viewModel.cleanExifItems(state.exifMediaItems, isAuto = false) },
                onCleanSingle = { viewModel.stripExifAndLocation(it) },
            )

            LibrarySubPage.SETTINGS -> GallerySettingsSubPage(
                state = state,
                viewModel = viewModel,
                statusTop = statusTop,
                bottomPadding = bottomPadding,
                onBack = { onSubPageChange(LibrarySubPage.HUB) },
            )
        }
    }
}

@Composable
private fun LibraryHubContent(
    state: GalleryUiState,
    statusTop: Dp,
    bottomPadding: Dp,
    onOpenSubPage: (LibrarySubPage) -> Unit,
    onRequestSafImport: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = statusTop + 10.dp,
            bottom = bottomPadding + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item(key = "lib_hdr") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("Library", style = GalleryPageTitleStyle, color = scheme.onBackground)
                    Text("Collections, Vault, Privacy Cleanup & Settings", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                GalleryHeaderCircleButton(
                    icon = Icons.Rounded.Settings,
                    description = "Settings",
                    containerColor = scheme.primaryContainer,
                    contentColor = scheme.onPrimaryContainer,
                    onClick = { onOpenSubPage(LibrarySubPage.SETTINGS) },
                )
            }
            Spacer(Modifier.height(6.dp))
        }

        // COLLECTIONS GROUP
        item { GallerySectionLabel("COLLECTIONS") }
        item {
            GallerySegmentedRow(
                title = "Favorites",
                subtitle = "${state.favorites.size} loved photos & videos",
                shape = gallerySegmentedShape(0, 4),
                leading = { GalleryIconBadge(Icons.Rounded.Favorite, GalleryTone.ERROR) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.FAVORITES) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "Recently Viewed",
                subtitle = "${state.recentlyViewed.size} items in history",
                shape = gallerySegmentedShape(1, 4),
                leading = { GalleryIconBadge(Icons.Rounded.History, GalleryTone.SECONDARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.RECENT) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "Private Vault",
                subtitle = "${state.vaultItems.size} AES-256 encrypted items • ${if (state.isVaultUnlocked) "Unlocked" else "Locked"}",
                shape = gallerySegmentedShape(2, 4),
                leading = { GalleryIconBadge(if (state.isVaultUnlocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock, GalleryTone.PRIMARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.VAULT) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "Trash",
                subtitle = "${state.trashItems.size} deleted items",
                shape = gallerySegmentedShape(3, 4),
                leading = { GalleryIconBadge(Icons.Rounded.Delete, GalleryTone.TERTIARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.TRASH) },
            )
        }

        // CLEANUP & PRIVACY GROUP
        item { GallerySectionLabel("SMART CLEANUP & PRIVACY (100% OFFLINE)") }
        item {
            GallerySegmentedRow(
                title = "EXIF & GPS Privacy Cleaner",
                subtitle = if (state.exifMediaItems.isEmpty()) "All scanned media clean" else "${state.exifMediaItems.size} items contain camera/GPS metadata",
                shape = gallerySegmentedShape(0, 3),
                leading = { GalleryIconBadge(Icons.Rounded.Shield, GalleryTone.TERTIARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.EXIF_CLEANER) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "Duplicate Photos",
                subtitle = "${state.duplicateGroups.size} similar group(s) detected",
                shape = gallerySegmentedShape(1, 3),
                leading = { GalleryIconBadge(Icons.Rounded.ContentCopy, GalleryTone.SECONDARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.DUPLICATES) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "Blurry Photos",
                subtitle = "${state.blurryItems.size} low-sharpness shots detected",
                shape = gallerySegmentedShape(2, 3),
                leading = { GalleryIconBadge(Icons.Rounded.BlurOn, GalleryTone.PRIMARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.BLURRY) },
            )
        }

        // TOOLS & SETTINGS GROUP
        item { GallerySectionLabel("TOOLS & PREFERENCES") }
        item {
            GallerySegmentedRow(
                title = "Import Media from Storage",
                subtitle = "Import images or videos via system document picker",
                shape = gallerySegmentedShape(0, 2),
                leading = { GalleryIconBadge(Icons.Rounded.FileUpload, GalleryTone.SECONDARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = onRequestSafImport,
            )
        }
        item {
            GallerySegmentedRow(
                title = "Gallery Settings",
                subtitle = "${state.preferences.themeMode.label} • ${state.preferences.gridColumns}× Grid • EXIF ${state.preferences.exifRemovalMode.label}",
                shape = gallerySegmentedShape(1, 2),
                leading = { GalleryIconBadge(Icons.Rounded.Settings, GalleryTone.PRIMARY) },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = { onOpenSubPage(LibrarySubPage.SETTINGS) },
            )
        }
    }
}

@Composable
private fun SubPageHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(42.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
        trailing?.invoke()
    }
}

@Composable
private fun SimpleMediaGridSubPage(
    title: String,
    subtitle: String,
    items: List<MediaItem>,
    state: GalleryUiState,
    statusTop: Dp,
    bottomPadding: Dp,
    emptyText: String,
    onBack: () -> Unit,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(state.preferences.gridColumns.coerceIn(3, 5)),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = statusTop + 10.dp, bottom = bottomPadding + 28.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            SubPageHeader(title = title, subtitle = subtitle, onBack = onBack)
        }
        if (items.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    Text(emptyText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(items, key = { "sub_${it.id}" }) { item ->
                MediaGridTile(
                    item = item,
                    isSelected = item.id in state.selectedIds,
                    isSelectionMode = state.isSelectionMode,
                    onClick = { onMediaClick(item, items) },
                    onLongClick = { onMediaLongClick(item) },
                )
            }
        }
    }
}

@Composable
private fun VaultSubPage(
    items: List<VaultMediaItem>,
    isUnlocked: Boolean,
    statusTop: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onLockVault: () -> Unit,
    onUnlockRequest: () -> Unit,
    onRestoreItem: (VaultMediaItem) -> Unit,
    onDeleteItem: (VaultMediaItem) -> Unit,
    decryptThumbnail: suspend (VaultMediaItem) -> Bitmap?,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 10.dp, bottom = bottomPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SubPageHeader(
                title = "Private Vault",
                subtitle = "${items.size} AES-256 encrypted items",
                onBack = onBack,
                trailing = {
                    if (isUnlocked) {
                        FilledTonalButton(onClick = onLockVault, shape = RoundedCornerShape(50)) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Lock")
                        }
                    }
                },
            )
        }
        if (!isUnlocked) {
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        GalleryIconBadge(Icons.Rounded.Lock, GalleryTone.PRIMARY, size = 60.dp)
                        Text("Vault is Locked", style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
                        Text("Authenticate with biometrics or device PIN to view encrypted media.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onUnlockRequest, shape = RoundedCornerShape(50)) { Text("Unlock Vault") }
                    }
                }
            }
        } else if (items.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    Text("Long-press any photo or video and tap the Lock icon to encrypt it here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(items, key = { it.id }) { item ->
                val decryptedBmp = produceState<Bitmap?>(initialValue = null, item.id) {
                    value = decryptThumbnail(item)
                }
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            val bmp = decryptedBmp.value
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = item.originalDisplayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.originalDisplayName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Formatter.formatShortFileSize(context, item.sizeBytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onRestoreItem(item) }) {
                            Icon(Icons.Rounded.LockOpen, contentDescription = "Restore to gallery", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { onDeleteItem(item) }) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = "Delete permanently", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrashSubPage(
    items: List<TrashItemEntity>,
    statusTop: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onRestore: (TrashItemEntity) -> Unit,
    onRestoreAll: () -> Unit,
    onDeleteForever: (TrashItemEntity) -> Unit,
    onEmptyTrash: () -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 10.dp, bottom = bottomPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SubPageHeader(title = "Trash", subtitle = "${items.size} items", onBack = onBack)
        }
        if (items.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(onClick = onRestoreAll, shape = RoundedCornerShape(50), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore All")
                    }
                    Button(
                        onClick = onEmptyTrash,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Empty Trash")
                    }
                }
            }
        }
        if (items.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    Text("Trash is empty.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(items, key = { it.mediaId }) { item ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        MediaThumbnail(
                            data = runCatching { Uri.parse(item.uriString) }.getOrNull(),
                            contentDescription = item.displayName,
                            shape = RoundedCornerShape(14.dp),
                            sizePx = 180,
                            modifier = Modifier.size(54.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.displayName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${item.bucketName} • ${Formatter.formatShortFileSize(context, item.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onRestore(item) }) {
                            Icon(Icons.Rounded.RestoreFromTrash, contentDescription = "Restore", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { onDeleteForever(item) }) {
                            Icon(Icons.Rounded.DeleteForever, contentDescription = "Delete forever", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicatesSubPage(
    state: GalleryUiState,
    statusTop: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onMediaClick: (MediaItem, List<MediaItem>) -> Unit,
    onMediaLongClick: (MediaItem) -> Unit,
    onTrashDuplicates: (List<MediaItem>) -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 10.dp, bottom = bottomPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SubPageHeader(
                title = "Duplicate Photos",
                subtitle = "${state.duplicateGroups.size} similar groups",
                onBack = onBack,
            )
        }
        if (state.duplicateGroups.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    Text("No duplicate photos detected.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(state.duplicateGroups, key = { it.id }) { group ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("${group.items.size} similar items • ${group.similarityPercent}% match", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                                Text("Save ${Formatter.formatShortFileSize(context, group.potentialSavingsBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                            if (group.items.size > 1) {
                                FilledTonalButton(
                                    onClick = { onTrashDuplicates(group.items.drop(1)) },
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text("Keep Best")
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            group.items.take(4).forEach { item ->
                                MediaGridTile(
                                    item = item,
                                    isSelected = item.id in state.selectedIds,
                                    isSelectionMode = state.isSelectionMode,
                                    onClick = { onMediaClick(item, group.items) },
                                    onLongClick = { onMediaLongClick(item) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExifCleanerSubPage(
    items: List<MediaItem>,
    state: GalleryUiState,
    statusTop: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit,
    onCleanAll: () -> Unit,
    onCleanSingle: (MediaItem) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 10.dp, bottom = bottomPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SubPageHeader(
                title = "EXIF Privacy Cleaner",
                subtitle = "${items.size} items with metadata",
                onBack = onBack,
            )
        }
        if (items.isNotEmpty()) {
            item {
                Button(
                    onClick = onCleanAll,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Strip EXIF & GPS from All (${items.size})", fontWeight = FontWeight.Bold)
                }
            }
        }
        if (items.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    Text("All scanned photos are already clean of EXIF/GPS metadata.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(items, key = { it.id }) { item ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        MediaThumbnail(item.contentUri, item.displayName, shape = RoundedCornerShape(14.dp), sizePx = 160, modifier = Modifier.size(52.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.displayName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.exifSummary ?: "Camera & EXIF tags present", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        FilledTonalButton(onClick = { onCleanSingle(item) }, shape = RoundedCornerShape(50)) {
                            Text("Clean")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GallerySettingsSubPage(
    state: GalleryUiState,
    viewModel: GalleryViewModel,
    statusTop: Dp,
    bottomPadding: Dp,
    onBack: () -> Unit,
) {
    val prefs = state.preferences
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 10.dp, bottom = bottomPadding + 28.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item {
            SubPageHeader(
                title = "Gallery Settings",
                subtitle = "Appearance, grid density & offline intelligence",
                onBack = onBack,
            )
        }

        // APPEARANCE
        item { GallerySectionLabel("APPEARANCE") }
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = gallerySegmentedShape(0, 3),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GalleryIconBadge(Icons.Rounded.Palette, GalleryTone.TERTIARY)
                        Text("Theme Mode", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = { Text(mode.label) },
                                shape = RoundedCornerShape(50),
                            )
                        }
                    }
                }
            }
        }
        item {
            GallerySegmentedRow(
                title = "Dynamic Wallpaper Color",
                subtitle = "Follow Android Material You wallpaper palette",
                shape = gallerySegmentedShape(1, 3),
                leading = { GalleryIconBadge(Icons.Rounded.Wallpaper, GalleryTone.PRIMARY) },
                trailing = { GalleryExpressiveSwitch(prefs.useDynamicColor) { viewModel.setUseDynamicColor(it) } },
                onClick = { viewModel.setUseDynamicColor(!prefs.useDynamicColor) },
            )
        }
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = gallerySegmentedShape(2, 3),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GalleryIconBadge(Icons.Rounded.GridView, GalleryTone.SECONDARY)
                        Text("Grid Columns & Grouping", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3, 4, 5).forEach { cols ->
                            FilterChip(
                                selected = prefs.gridColumns == cols,
                                onClick = { viewModel.setGridColumns(cols) },
                                label = { Text("${cols} columns") },
                                shape = RoundedCornerShape(50),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimelineGroupBy.entries.forEach { g ->
                            FilterChip(
                                selected = prefs.groupBy == g,
                                onClick = { viewModel.setGroupBy(g) },
                                label = { Text("By ${g.label}") },
                                shape = RoundedCornerShape(50),
                            )
                        }
                    }
                }
            }
        }

        // PRIVACY & OFFLINE AI
        item { GallerySectionLabel("PRIVACY & OFFLINE INTELLIGENCE") }
        item {
            GallerySegmentedRow(
                title = "Show Hidden Folders",
                subtitle = "Display hidden device albums inside the Albums tab",
                shape = gallerySegmentedShape(0, 4),
                leading = { GalleryIconBadge(Icons.Rounded.VisibilityOff, GalleryTone.SECONDARY) },
                trailing = { GalleryExpressiveSwitch(prefs.showHiddenAlbums) { viewModel.setShowHiddenAlbums(it) } },
                onClick = { viewModel.setShowHiddenAlbums(!prefs.showHiddenAlbums) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "On-Device Smart Indexing",
                subtitle = "Detect duplicates, blurry shots & smart tags offline",
                shape = gallerySegmentedShape(1, 4),
                leading = { GalleryIconBadge(Icons.Rounded.AutoAwesome, GalleryTone.PRIMARY) },
                trailing = { GalleryExpressiveSwitch(prefs.onDeviceAiEnabled) { viewModel.setOnDeviceAiEnabled(it) } },
                onClick = { viewModel.setOnDeviceAiEnabled(!prefs.onDeviceAiEnabled) },
            )
        }
        item {
            GallerySegmentedRow(
                title = "On-Device Face Grouping",
                subtitle = "Cluster people locally without uploading anything",
                shape = gallerySegmentedShape(2, 4),
                leading = { GalleryIconBadge(Icons.Rounded.Face, GalleryTone.TERTIARY) },
                trailing = { GalleryExpressiveSwitch(prefs.faceGroupingEnabled) { viewModel.setFaceGroupingEnabled(it) } },
                onClick = { viewModel.setFaceGroupingEnabled(!prefs.faceGroupingEnabled) },
            )
        }
        item {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = gallerySegmentedShape(3, 4),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GalleryIconBadge(Icons.Rounded.Shield, GalleryTone.TERTIARY)
                        Text("EXIF Metadata Removal Mode", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExifRemovalMode.entries.forEach { mode ->
                            FilterChip(
                                selected = prefs.exifRemovalMode == mode,
                                onClick = { viewModel.setExifRemovalMode(mode) },
                                label = { Text(mode.label) },
                                shape = RoundedCornerShape(50),
                            )
                        }
                    }
                    if (prefs.exifRemovalMode == ExifRemovalMode.SCHEDULED) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ExifScheduleInterval.entries.forEach { interval ->
                                FilterChip(
                                    selected = prefs.exifScheduleInterval == interval,
                                    onClick = { viewModel.setExifScheduleInterval(interval) },
                                    label = { Text(interval.label) },
                                    shape = RoundedCornerShape(50),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
