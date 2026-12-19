package com.graphium.gallery

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.graphium.gallery.data.model.Album
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.security.PrivateVaultManager
import com.graphium.gallery.ui.compose.AlbumsTabScreen
import com.graphium.gallery.ui.compose.CollectionsTabScreen
import com.graphium.gallery.ui.compose.DynamicIslandPill
import com.graphium.gallery.ui.compose.FloatingGalleryNavBar
import com.graphium.gallery.ui.compose.FloatingSelectionActionBar
import com.graphium.gallery.ui.compose.GalleryIconBadge
import com.graphium.gallery.ui.compose.GalleryTab
import com.graphium.gallery.ui.compose.GalleryTone
import com.graphium.gallery.ui.compose.GraphiumGalleryTheme
import com.graphium.gallery.ui.compose.LibrarySubPage
import com.graphium.gallery.ui.compose.PhotosTabScreen
import com.graphium.gallery.ui.compose.SearchTabScreen
import com.graphium.gallery.ui.state.GalleryEvent
import com.graphium.gallery.ui.state.GalleryViewModel
import com.graphium.gallery.ui.viewer.MediaViewerActivity
import com.graphium.gallery.ui.viewer.ViewerSessionHolder
import kotlinx.coroutines.flow.collectLatest

class MainActivity : AppCompatActivity() {

    private val viewModel: GalleryViewModel by viewModels()

    private var pickMode: Boolean = false
    private var pendingExportItems: List<MediaItem> = emptyList()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.onPermissionResult(hasMediaPermissions())
    }

    private val intentSenderLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            viewModel.refreshMedia()
        }
    }

    private val safImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importUrisFromSaf(uris, albumName = "GraphiumOS Imported")
        }
    }

    private val safExportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        val items = pendingExportItems
        pendingExportItems = emptyList()
        if (treeUri != null && items.isNotEmpty()) {
            viewModel.exportAlbumToSaf(items, treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        val granted = hasMediaPermissions()
        viewModel.onPermissionResult(granted)
        if (!granted) {
            requestMediaPermissions()
        }

        setContent {
            GalleryComposeRoot(
                viewModel = viewModel,
                isPickMode = pickMode,
                onRequestPermissions = { requestMediaPermissions() },
                onOpenViewer = { list, idx, slideshow -> openMediaViewer(list, idx, slideshow) },
                onPickItem = { item -> finishPickItem(item) },
                onShareItems = { items ->
                    val shareIntent = viewModel.buildShareIntent(items)
                    if (shareIntent != null) {
                        startActivity(Intent.createChooser(shareIntent, "Share ${items.size} item(s)"))
                    }
                },
                onRequestSafImport = { safImportLauncher.launch(arrayOf("image/*", "video/*")) },
                onRequestSafExport = { items ->
                    if (items.isNotEmpty()) {
                        pendingExportItems = items
                        safExportLauncher.launch(null)
                    }
                },
                onRequestVaultAuth = { onUnlocked ->
                    PrivateVaultManager.authenticate(
                        activity = this,
                        onSuccess = onUnlocked,
                        onError = {},
                    )
                },
                onLaunchIntentSender = { sender ->
                    intentSenderLauncher.launch(IntentSenderRequest.Builder(sender).build())
                },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_PICK, Intent.ACTION_GET_CONTENT -> {
                pickMode = true
            }
            Intent.ACTION_VIEW, "android.provider.action.REVIEW", "com.android.camera.action.REVIEW" -> {
                val dataUri: Uri? = intent.data
                if (dataUri != null) {
                    val mime = intent.type ?: contentResolver.getType(dataUri)
                    startActivity(
                        MediaViewerActivity.createExternalIntent(
                            context = this,
                            uri = dataUri,
                            mimeType = mime,
                            displayName = dataUri.lastPathSegment ?: "Media",
                        )
                    )
                }
            }
        }
    }

    private fun openMediaViewer(items: List<MediaItem>, startIndex: Int, startSlideshow: Boolean) {
        if (items.isEmpty()) return
        ViewerSessionHolder.setSession(
            list = items,
            onMutated = { viewModel.refreshMedia() },
            onTrashRequested = { trashed -> viewModel.moveItemsToTrash(listOf(trashed)) },
        )
        startActivity(MediaViewerActivity.createIntent(this, startIndex, startSlideshow))
    }

    private fun finishPickItem(item: MediaItem) {
        val result = Intent().apply {
            data = item.contentUri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        setResult(RESULT_OK, result)
        finish()
    }

    private fun requiredMediaPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.ACCESS_MEDIA_LOCATION,
        )
        else -> arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        )
    }

    private fun hasMediaPermissions(): Boolean = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        }
        else -> ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestMediaPermissions() {
        permissionLauncher.launch(requiredMediaPermissions())
    }
}

@Composable
private fun GalleryComposeRoot(
    viewModel: GalleryViewModel,
    isPickMode: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenViewer: (List<MediaItem>, Int, Boolean) -> Unit,
    onPickItem: (MediaItem) -> Unit,
    onShareItems: (List<MediaItem>) -> Unit,
    onRequestSafImport: () -> Unit,
    onRequestSafExport: (List<MediaItem>) -> Unit,
    onRequestVaultAuth: (() -> Unit) -> Unit,
    onLaunchIntentSender: (android.content.IntentSender) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by remember { mutableStateOf(GalleryTab.PHOTOS) }
    var activeAlbum by remember { mutableStateOf<Album?>(null) }
    var librarySubPage by remember { mutableStateOf(LibrarySubPage.HUB) }

    var showAddToAlbumDialog by remember { mutableStateOf(false) }
    var showMoveCopyDialog by remember { mutableStateOf(false) }
    var showVaultConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is GalleryEvent.ShowMessage -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(event.message, duration = SnackbarDuration.Short)
                }
                is GalleryEvent.ShowUndoMessage -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val res = snackbarHostState.showSnackbar(
                        message = event.message,
                        actionLabel = event.actionLabel,
                        duration = SnackbarDuration.Long,
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        event.onUndo()
                    }
                }
                is GalleryEvent.LaunchIntentSender -> onLaunchIntentSender(event.intentSender)
            }
        }
    }

    BackHandler(enabled = state.isSelectionMode || selectedTab != GalleryTab.PHOTOS) {
        when {
            state.isSelectionMode -> viewModel.clearSelection()
            selectedTab == GalleryTab.ALBUMS && activeAlbum != null -> activeAlbum = null
            selectedTab == GalleryTab.LIBRARY && librarySubPage != LibrarySubPage.HUB -> librarySubPage = LibrarySubPage.HUB
            selectedTab != GalleryTab.PHOTOS -> selectedTab = GalleryTab.PHOTOS
        }
    }

    fun handleMediaClick(item: MediaItem, list: List<MediaItem>) {
        if (state.isSelectionMode) {
            viewModel.toggleSelection(item.id)
        } else if (isPickMode) {
            onPickItem(item)
        } else {
            viewModel.markViewed(item)
            val idx = list.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
            onOpenViewer(list, idx, false)
        }
    }

    val selectedMediaItems = remember(state.allMedia, state.selectedIds) {
        state.allMedia.filter { it.id in state.selectedIds }
    }

    GraphiumGalleryTheme(preferences = state.preferences) {
        if (!state.hasStoragePermission) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(32.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        GalleryIconBadge(Icons.Rounded.PhotoLibrary, GalleryTone.PRIMARY, size = 68.dp)
                        Text(
                            text = "Welcome to Graphium Gallery",
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "Grant photo & video access to browse your media, albums, EXIF cleaner, and AES-256 Private Vault — 100% offline.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = onRequestPermissions,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                        ) {
                            Text("Allow Media Access", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            return@GraphiumGalleryTheme
        }

        val bottomPadding = 104.dp

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(200),
                label = "GalleryTabCrossfade",
            ) { tab ->
                when (tab) {
                    GalleryTab.PHOTOS -> PhotosTabScreen(
                        state = state,
                        bottomPadding = bottomPadding,
                        onMediaClick = ::handleMediaClick,
                        onMediaLongClick = { viewModel.toggleSelection(it.id) },
                        onToggleSectionSelect = { viewModel.toggleGroupSelection(it) },
                        onOpenMemory = { mem ->
                            val memItems = state.visibleMedia.filter { it.id in mem.itemIds }
                            if (memItems.isNotEmpty()) onOpenViewer(memItems, 0, true)
                        },
                        onOpenSearch = { selectedTab = GalleryTab.SEARCH },
                        onOpenSettings = {
                            librarySubPage = LibrarySubPage.SETTINGS
                            selectedTab = GalleryTab.LIBRARY
                        },
                        onGroupByChange = { viewModel.setGroupBy(it) },
                        onLayoutModeChange = { viewModel.setLayoutMode(it) },
                        onGridColumnsChange = { viewModel.setGridColumns(it) },
                        onRefresh = { viewModel.refreshMedia() },
                    )

                    GalleryTab.ALBUMS -> AlbumsTabScreen(
                        state = state,
                        bottomPadding = bottomPadding,
                        activeAlbum = activeAlbum,
                        onSelectAlbum = { activeAlbum = it },
                        getItemsForAlbum = { viewModel.getItemsForAlbum(it) },
                        onMediaClick = ::handleMediaClick,
                        onMediaLongClick = { viewModel.toggleSelection(it.id) },
                        onPlaySlideshow = { list -> if (list.isNotEmpty()) onOpenViewer(list, 0, true) },
                        onCreateAlbum = { name -> viewModel.createCustomAlbum(name) },
                        onRenameCustomAlbum = { id, name -> viewModel.renameCustomAlbum(id, name) },
                        onDeleteCustomAlbum = { id -> viewModel.deleteCustomAlbum(id) },
                        onToggleFolderHidden = { bid, name, hide -> viewModel.toggleFolderHidden(bid, name, hide) },
                        onImportSaf = onRequestSafImport,
                        onExportSaf = onRequestSafExport,
                    )

                    GalleryTab.SEARCH -> SearchTabScreen(
                        state = state,
                        bottomPadding = bottomPadding,
                        onQueryChange = { viewModel.updateSearchQuery(it) },
                        onFilterChange = { viewModel.updateSearchFilter(it) },
                        onSortChange = { viewModel.updateSearchSortOrder(it) },
                        onMediaClick = ::handleMediaClick,
                        onMediaLongClick = { viewModel.toggleSelection(it.id) },
                        onOpenFaceCluster = { cluster ->
                            val items = state.visibleMedia.filter { it.id in cluster.itemIds }
                            if (items.isNotEmpty()) onOpenViewer(items, 0, false)
                        },
                    )

                    GalleryTab.LIBRARY -> CollectionsTabScreen(
                        state = state,
                        viewModel = viewModel,
                        subPage = librarySubPage,
                        onSubPageChange = { librarySubPage = it },
                        bottomPadding = bottomPadding,
                        onMediaClick = ::handleMediaClick,
                        onMediaLongClick = { viewModel.toggleSelection(it.id) },
                        onRequestVaultAuth = onRequestVaultAuth,
                        onRequestSafImport = onRequestSafImport,
                    )
                }
            }

            // Dynamic Island Progress Pill at Top
            AnimatedVisibility(
                visible = state.dynamicIslandTask != null,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                state.dynamicIslandTask?.let { task ->
                    DynamicIslandPill(task = task)
                }
            }

            // Snackbar above floating nav / selection bar
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 96.dp, start = 16.dp, end = 16.dp),
            )

            // Floating Selection Bar vs Floating Pixel Nav Bar
            if (state.isSelectionMode) {
                FloatingSelectionActionBar(
                    selectedCount = state.selectedIds.size,
                    onClear = { viewModel.clearSelection() },
                    onShare = { onShareItems(selectedMediaItems) },
                    onFavorite = {
                        viewModel.toggleFavorite(selectedMediaItems)
                        viewModel.clearSelection()
                    },
                    onAddToAlbum = { showAddToAlbumDialog = true },
                    onMoveCopy = { showMoveCopyDialog = true },
                    onVault = { showVaultConfirmDialog = true },
                    onTrash = {
                        if (selectedMediaItems.isNotEmpty()) {
                            viewModel.moveItemsToTrash(selectedMediaItems)
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            } else {
                FloatingGalleryNavBar(
                    selectedTab = selectedTab,
                    onSelect = { tab ->
                        if (tab == selectedTab) {
                            if (tab == GalleryTab.ALBUMS) activeAlbum = null
                            if (tab == GalleryTab.LIBRARY) librarySubPage = LibrarySubPage.HUB
                        } else {
                            selectedTab = tab
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        // --- SELECTION DIALOGS ---
        if (showAddToAlbumDialog) {
            var creatingNew by remember { mutableStateOf(false) }
            var newAlbumName by remember { mutableStateOf("") }
            val ids = state.selectedIds.toList()
            AlertDialog(
                onDismissRequest = { showAddToAlbumDialog = false },
                title = { Text("Add ${ids.size} item(s) to Album") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (creatingNew) {
                            OutlinedTextField(
                                value = newAlbumName,
                                onValueChange = { newAlbumName = it },
                                label = { Text("New album name") },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Surface(
                                onClick = { creatingNew = true },
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Text("Create New Album", fontWeight = FontWeight.Bold)
                                }
                            }
                            state.customAlbums.forEach { album ->
                                Surface(
                                    onClick = {
                                        album.customAlbumId?.let { viewModel.addItemsToCustomAlbum(it, ids) }
                                        showAddToAlbumDialog = false
                                    },
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("${album.name} (${album.itemCount})", modifier = Modifier.padding(14.dp))
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    if (creatingNew) {
                        Button(
                            enabled = newAlbumName.isNotBlank(),
                            onClick = {
                                viewModel.createCustomAlbum(newAlbumName.trim(), ids)
                                showAddToAlbumDialog = false
                            },
                        ) { Text("Create & Add") }
                    } else {
                        TextButton(onClick = { showAddToAlbumDialog = false }) { Text("Close") }
                    }
                },
            )
        }

        if (showMoveCopyDialog) {
            var folderName by remember { mutableStateOf("GraphiumOS Album") }
            var isMove by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { showMoveCopyDialog = false },
                title = { Text("Copy or Move ${selectedMediaItems.size} item(s)") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = folderName,
                            onValueChange = { folderName = it },
                            label = { Text("Destination folder") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !isMove, onClick = { isMove = false }, label = { Text("Copy") }, shape = RoundedCornerShape(50))
                            FilterChip(selected = isMove, onClick = { isMove = true }, label = { Text("Move") }, shape = RoundedCornerShape(50))
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val target = folderName.trim().ifBlank { "GraphiumOS Album" }
                            viewModel.copyItemsToFolder(selectedMediaItems, target, deleteOriginalAfter = isMove)
                            showMoveCopyDialog = false
                        },
                    ) { Text("Confirm") }
                },
                dismissButton = { TextButton(onClick = { showMoveCopyDialog = false }) { Text("Cancel") } },
            )
        }

        if (showVaultConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showVaultConfirmDialog = false },
                icon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                title = { Text("Lock in Private Vault?") },
                text = {
                    Text("Encrypt ${selectedMediaItems.size} item(s) with hardware-backed AES-256-GCM inside your offline Private Vault.")
                },
                confirmButton = {
                    Button(
                        onClick = {
                            viewModel.lockItemsToPrivateVault(selectedMediaItems, removeOriginals = true)
                            showVaultConfirmDialog = false
                        },
                    ) { Text("Encrypt & Lock") }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.lockItemsToPrivateVault(selectedMediaItems, removeOriginals = false)
                                showVaultConfirmDialog = false
                            },
                        ) { Text("Copy Only") }
                        TextButton(onClick = { showVaultConfirmDialog = false }) { Text("Cancel") }
                    }
                },
            )
        }
    }
}
