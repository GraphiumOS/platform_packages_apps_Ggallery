package com.graphium.gallery.ui.fragments

import com.graphium.gallery.data.model.MediaItem

/**
 * Shared contract implemented by MainActivity so the tab fragments can trigger
 * full-screen viewing, slideshows, SAF import/export, and biometric vault auth cleanly.
 */
interface GalleryHostCallbacks {
    fun openMediaViewer(items: List<MediaItem>, startIndex: Int, startSlideshow: Boolean = false)
    fun openSearchScreen()
    fun closeSearchScreen()
    fun requestSafImport()
    fun requestSafExport(items: List<MediaItem>)
    fun requestVaultAuthentication(onUnlocked: () -> Unit)
    fun isPickMode(): Boolean
    fun finishPickItem(item: MediaItem)
    fun showMessage(message: String)
}
