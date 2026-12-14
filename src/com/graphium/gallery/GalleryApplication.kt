package com.graphium.gallery

import android.app.Application
import android.os.Build
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import com.graphium.gallery.data.ai.OfflineIntelligenceEngine
import com.graphium.gallery.data.editor.PhotoEditorEngine
import com.graphium.gallery.data.local.GalleryDatabase
import com.graphium.gallery.data.preferences.GalleryPreferencesRepository
import com.graphium.gallery.data.repository.MediaStoreRepository
import com.graphium.gallery.data.security.PrivateVaultManager
import okio.Path.Companion.toOkioPath
import java.io.File

class GalleryApplication : Application(), SingletonImageLoader.Factory {

    val database: GalleryDatabase by lazy { GalleryDatabase.getInstance(this) }
    val mediaRepository: MediaStoreRepository by lazy { MediaStoreRepository(this) }
    val preferencesRepository: GalleryPreferencesRepository by lazy { GalleryPreferencesRepository(this) }
    val privateVaultManager: PrivateVaultManager by lazy { PrivateVaultManager(this, database.galleryDao()) }
    val intelligenceEngine: OfflineIntelligenceEngine by lazy { OfflineIntelligenceEngine(this, database.galleryDao()) }
    val photoEditorEngine: PhotoEditorEngine by lazy { PhotoEditorEngine(this) }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(VideoFrameDecoder.Factory())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, 0.28)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "thumbnail_disk_cache").toOkioPath())
                    .maxSizeBytes(250L * 1024L * 1024L) // 250 MB fast offline thumbnail cache
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
