package com.graphium.gallery.ui.viewer

import android.app.Activity
import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import kotlin.concurrent.thread

/**
 * View-only review of a single capture, reachable over the lock screen. It never lists the
 * library and has no share, edit or delete actions.
 */
class SecureReviewActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null ||
            uri.scheme != ContentResolver.SCHEME_CONTENT ||
            uri.authority != MediaStore.AUTHORITY
        ) {
            finish()
            return
        }
        val mimeType = intent.type ?: contentResolver.getType(uri)
        if (mimeType?.startsWith("video/") == true) {
            showVideo(uri)
        } else {
            showImage(uri)
        }
    }

    private fun showVideo(uri: Uri) {
        val video = VideoView(this)
        video.setMediaController(MediaController(this).apply { setAnchorView(video) })
        video.setVideoURI(uri)
        setContentView(video)
        video.start()
    }

    private fun showImage(uri: Uri) {
        val image = ImageView(this)
        setContentView(image)
        val maxSize = resources.displayMetrics.run { maxOf(widthPixels, heightPixels) }
        thread {
            val drawable = runCatching {
                ImageDecoder.decodeDrawable(
                    ImageDecoder.createSource(contentResolver, uri)
                ) { decoder, info, _ ->
                    val largest = maxOf(info.size.width, info.size.height)
                    if (largest > maxSize) {
                        decoder.setTargetSampleSize(largest / maxSize)
                    }
                }
            }.getOrNull()
            runOnUiThread {
                if (drawable == null) finish() else image.setImageDrawable(drawable)
            }
        }
    }
}
