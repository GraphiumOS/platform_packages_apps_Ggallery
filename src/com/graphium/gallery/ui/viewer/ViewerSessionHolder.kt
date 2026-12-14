package com.graphium.gallery.ui.viewer

import com.graphium.gallery.data.model.MediaItem

/**
 * Lightweight in-memory session bridge so MediaViewerActivity can page smoothly through
 * large libraries without exceeding Android's 1MB Binder Intent transaction limit.
 */
object ViewerSessionHolder {
    var items: MutableList<MediaItem> = mutableListOf()
    var onLibraryMutated: (() -> Unit)? = null
    var onTrashRequestedWithUndo: ((MediaItem) -> Unit)? = null

    fun setSession(
        list: List<MediaItem>,
        onMutated: (() -> Unit)? = null,
        onTrashRequested: ((MediaItem) -> Unit)? = null
    ) {
        items = list.toMutableList()
        onLibraryMutated = onMutated
        onTrashRequestedWithUndo = onTrashRequested
    }

    fun clear() {
        items = mutableListOf()
        onLibraryMutated = null
        onTrashRequestedWithUndo = null
    }
}
