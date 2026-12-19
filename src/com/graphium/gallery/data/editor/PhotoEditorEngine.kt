package com.graphium.gallery.data.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.graphium.gallery.data.model.FilterPreset
import com.graphium.gallery.data.model.PhotoEditState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Full non-destructive offline Photo Editor engine.
 * Supports: Crop, Rotate, Straighten, Flip, Brightness, Contrast, Saturation, Exposure,
 * Highlights, Shadows, Temperature, Sharpness, Portrait Radial Background Blur,
 * 10 Filter Presets, Red-Eye Removal, and Freehand Markup Drawing.
 */
class PhotoEditorEngine(private val context: Context) {

    suspend fun loadEditableBitmap(uri: Uri, maxDimension: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            var sampleSize = 1
            while (max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxDimension * 2) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return@withContext null

            val exifRotation = readExifRotation(uri)
            val oriented = if (exifRotation != 0) {
                val m = Matrix().apply { postRotate(exifRotation.toFloat()) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                    if (it != decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val longest = max(oriented.width, oriented.height)
            if (longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest
                Bitmap.createScaledBitmap(
                    oriented,
                    (oriented.width * scale).toInt().coerceAtLeast(1),
                    (oriented.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also {
                    if (it != oriented) oriented.recycle()
                }
            } else {
                oriented
            }
        }.getOrNull()
    }

    private fun readExifRotation(uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    suspend fun renderEditedBitmap(
        source: Bitmap,
        state: PhotoEditState,
        applyCrop: Boolean = true
    ): Bitmap = withContext(Dispatchers.Default) {
        if (!state.hasChanges) {
            return@withContext source.copy(Bitmap.Config.ARGB_8888, false)
        }

        // 1. Geometric transforms: Rotate + Straighten + Flip
        val transformed = applyGeometry(source, state)

        // 2. Crop normalized region (skipped while actively dragging crop corner markers)
        val cropped = if (applyCrop && !state.cropRect.isFull) {
            val l = (state.cropRect.left * transformed.width).toInt().coerceIn(0, transformed.width - 2)
            val t = (state.cropRect.top * transformed.height).toInt().coerceIn(0, transformed.height - 2)
            val r = (state.cropRect.right * transformed.width).toInt().coerceIn(l + 1, transformed.width)
            val b = (state.cropRect.bottom * transformed.height).toInt().coerceIn(t + 1, transformed.height)
            Bitmap.createBitmap(transformed, l, t, (r - l).coerceAtLeast(1), (b - t).coerceAtLeast(1)).also {
                if (transformed !== source) transformed.recycle()
            }
        } else {
            transformed
        }

        // 3. Color Matrix (Filter Preset + Brightness + Contrast + Saturation + Exposure + Temperature)
        val colored = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(colored)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildColorMatrix(state))
        }
        canvas.drawBitmap(cropped, 0f, 0f, paint)
        if (cropped !== source) cropped.recycle()

        // 4. Pixel-level Highlights & Shadows adjustment if non-zero
        if (state.highlights != 0f || state.shadows != 0f) {
            applyHighlightsShadowsInPlace(colored, state.highlights / 100f, state.shadows / 100f)
        }

        // 5. Sharpness (3×3 unsharp mask) if > 0
        val sharpened = if (state.sharpness > 1f) {
            applySharpness(colored, (state.sharpness / 100f) * 1.2f).also {
                colored.recycle()
            }
        } else {
            colored
        }

        // 6. Portrait Radial Background Blur if > 0
        val portraitBlurred = if (state.backgroundBlur > 1f) {
            applyRadialBackgroundBlur(sharpened, state.backgroundBlur / 100f).also {
                sharpened.recycle()
            }
        } else {
            sharpened
        }

        // 7. Red-eye removal points
        if (state.redEyePoints.isNotEmpty()) {
            applyRedEyeRemovalInPlace(portraitBlurred, state)
        }

        // 8. Freehand Markup strokes
        if (state.markupStrokes.isNotEmpty()) {
            drawMarkupStrokes(portraitBlurred, state)
        }

        // 9. Text Overlays
        if (state.textOverlays.isNotEmpty()) {
            drawTextOverlays(portraitBlurred, state)
        }

        portraitBlurred
    }

    /**
     * Generates fast square image+filter preview thumbnails for every FilterPreset.
     */
    suspend fun generateFilterThumbnails(source: Bitmap, sizePx: Int = 144): Map<FilterPreset, Bitmap> =
        withContext(Dispatchers.Default) {
            val minSide = min(source.width, source.height).coerceAtLeast(1)
            val cropX = ((source.width - minSide) / 2).coerceAtLeast(0)
            val cropY = ((source.height - minSide) / 2).coerceAtLeast(0)
            val square = Bitmap.createBitmap(source, cropX, cropY, minSide, minSide)
            val baseThumb = Bitmap.createScaledBitmap(square, sizePx, sizePx, true)
            if (square !== source) square.recycle()

            val result = LinkedHashMap<FilterPreset, Bitmap>(FilterPreset.entries.size)
            FilterPreset.entries.forEach { preset ->
                val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(filterPresetMatrix(preset))
                }
                canvas.drawBitmap(baseThumb, 0f, 0f, paint)
                result[preset] = out
            }
            baseThumb.recycle()
            result
        }

    private fun applyGeometry(source: Bitmap, state: PhotoEditState): Bitmap {
        val totalAngle = state.rotationDegrees.toFloat() + state.straightenDegrees
        if (totalAngle == 0f && !state.flipHorizontal && !state.flipVertical) {
            return source
        }
        val matrix = Matrix()
        val sx = if (state.flipHorizontal) -1f else 1f
        val sy = if (state.flipVertical) -1f else 1f
        if (sx != 1f || sy != 1f) {
            matrix.postScale(sx, sy, source.width / 2f, source.height / 2f)
        }
        if (totalAngle != 0f) {
            matrix.postRotate(totalAngle, source.width / 2f, source.height / 2f)
        }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        // If only straightened slightly, zoom-crop inner rectangle so no black corners appear
        if (state.straightenDegrees != 0f) {
            val rad = Math.toRadians(kotlin.math.abs(state.straightenDegrees).toDouble())
            val shrink = (cos(rad) - sin(rad) * 0.45).coerceIn(0.65, 1.0)
            val newW = (rotated.width * shrink).toInt().coerceAtLeast(1)
            val newH = (rotated.height * shrink).toInt().coerceAtLeast(1)
            val left = ((rotated.width - newW) / 2).coerceAtLeast(0)
            val top = ((rotated.height - newH) / 2).coerceAtLeast(0)
            return Bitmap.createBitmap(rotated, left, top, newW, newH).also {
                if (it != rotated) rotated.recycle()
            }
        }
        return rotated
    }

    fun buildColorMatrix(state: PhotoEditState): ColorMatrix {
        val combined = ColorMatrix()

        // Filter preset first
        combined.postConcat(filterPresetMatrix(state.filterPreset))

        // Exposure (multiplicative gain)
        if (state.exposure != 0f) {
            val expGain = 2f.pow(state.exposure / 70f)
            combined.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        expGain, 0f, 0f, 0f, 0f,
                        0f, expGain, 0f, 0f, 0f,
                        0f, 0f, expGain, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        // Brightness (additive offset)
        if (state.brightness != 0f) {
            val offset = state.brightness * 1.4f
            combined.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1f, 0f, 0f, 0f, offset,
                        0f, 1f, 0f, 0f, offset,
                        0f, 0f, 1f, 0f, offset,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        // Contrast
        if (state.contrast != 0f) {
            val scale = 1f + (state.contrast / 100f) * 0.85f
            val translate = (-0.5f * scale + 0.5f) * 255f
            combined.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        scale, 0f, 0f, 0f, translate,
                        0f, scale, 0f, 0f, translate,
                        0f, 0f, scale, 0f, translate,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        // Saturation
        if (state.saturation != 0f) {
            val satMatrix = ColorMatrix().apply {
                setSaturation((1f + state.saturation / 100f).coerceIn(0f, 2.2f))
            }
            combined.postConcat(satMatrix)
        }

        // Temperature (Warm / Cool)
        if (state.temperature != 0f) {
            val t = state.temperature / 100f
            val rGain = 1f + (if (t > 0) t * 0.25f else t * 0.12f)
            val bGain = 1f + (if (t < 0) -t * 0.28f else -t * 0.16f)
            combined.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        rGain, 0f, 0f, 0f, 0f,
                        0f, 1f, 0f, 0f, 0f,
                        0f, 0f, bGain, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        return combined
    }

    fun filterPresetMatrix(preset: FilterPreset): ColorMatrix {
        return when (preset) {
            FilterPreset.ORIGINAL -> ColorMatrix()
            FilterPreset.VIVID -> ColorMatrix().apply {
                setSaturation(1.42f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.08f, 0f, 0f, 0f, -6f,
                            0f, 1.08f, 0f, 0f, -6f,
                            0f, 0f, 1.08f, 0f, -6f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            FilterPreset.WARM -> ColorMatrix(
                floatArrayOf(
                    1.15f, 0.04f, 0f, 0f, 8f,
                    0f, 1.04f, 0f, 0f, 4f,
                    0f, 0f, 0.86f, 0f, -6f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilterPreset.COOL -> ColorMatrix(
                floatArrayOf(
                    0.90f, 0f, 0f, 0f, -6f,
                    0f, 1.02f, 0.04f, 0f, 0f,
                    0f, 0.04f, 1.18f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilterPreset.NOIR -> ColorMatrix().apply {
                setSaturation(0f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.28f, 0f, 0f, 0f, -26f,
                            0f, 1.28f, 0f, 0f, -26f,
                            0f, 0f, 1.28f, 0f, -26f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            FilterPreset.CHROME -> ColorMatrix(
                floatArrayOf(
                    1.22f, 0f, 0f, 0f, -14f,
                    0f, 1.16f, 0f, 0f, -10f,
                    0f, 0f, 1.26f, 0f, -14f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilterPreset.FADE -> ColorMatrix(
                floatArrayOf(
                    0.85f, 0.05f, 0.05f, 0f, 22f,
                    0.04f, 0.86f, 0.04f, 0f, 20f,
                    0.04f, 0.04f, 0.88f, 0f, 24f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilterPreset.CINEMATIC -> ColorMatrix(
                floatArrayOf(
                    1.12f, 0.04f, -0.04f, 0f, -8f,
                    0f, 1.02f, 0.02f, 0f, -4f,
                    -0.04f, 0.08f, 1.14f, 0f, 6f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilterPreset.SEPIA -> ColorMatrix(
                floatArrayOf(
                    0.393f, 0.769f, 0.189f, 0f, 0f,
                    0.349f, 0.686f, 0.168f, 0f, 0f,
                    0.272f, 0.534f, 0.131f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilterPreset.PASTEL -> ColorMatrix().apply {
                setSaturation(0.75f)
                postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            0.94f, 0f, 0f, 0f, 18f,
                            0f, 0.94f, 0f, 0f, 16f,
                            0f, 0f, 0.98f, 0f, 22f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
        }
    }

    private fun applyHighlightsShadowsInPlace(bitmap: Bitmap, highlights: Float, shadows: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = Color.alpha(c)
            var r = Color.red(c)
            var g = Color.green(c)
            var b = Color.blue(c)
            val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            val shadowWeight = (1f - lum).pow(2)
            val highlightWeight = lum.pow(2)
            val delta = (shadows * shadowWeight * 75f + highlights * highlightWeight * 75f).toInt()
            r = (r + delta).coerceIn(0, 255)
            g = (g + delta).coerceIn(0, 255)
            b = (b + delta).coerceIn(0, 255)
            pixels[i] = Color.argb(a, r, g, b)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun applySharpness(bitmap: Bitmap, amount: Float): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val src = IntArray(w * h)
        val dst = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        src.copyInto(dst)
        val center = 1f + 4f * amount
        val side = -amount
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val u = src[idx - w]
                val d = src[idx + w]
                val l = src[idx - 1]
                val r = src[idx + 1]
                val nr = (Color.red(c) * center + (Color.red(u) + Color.red(d) + Color.red(l) + Color.red(r)) * side).toInt().coerceIn(0, 255)
                val ng = (Color.green(c) * center + (Color.green(u) + Color.green(d) + Color.green(l) + Color.green(r)) * side).toInt().coerceIn(0, 255)
                val nb = (Color.blue(c) * center + (Color.blue(u) + Color.blue(d) + Color.blue(l) + Color.blue(r)) * side).toInt().coerceIn(0, 255)
                dst[idx] = Color.argb(Color.alpha(c), nr, ng, nb)
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(dst, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Radial portrait bokeh effect: keeps center subject sharp and smoothly blends
     * a downsampled-upsampled Gaussian-like blur on the outer background.
     */
    private fun applyRadialBackgroundBlur(bitmap: Bitmap, strength: Float): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val downFactor = (4 + (strength * 14).toInt()).coerceAtLeast(4)
        val small = Bitmap.createScaledBitmap(
            bitmap,
            (w / downFactor).coerceAtLeast(8),
            (h / downFactor).coerceAtLeast(8),
            true
        )
        val blurred = Bitmap.createScaledBitmap(small, w, h, true)
        small.recycle()

        val origPixels = IntArray(w * h)
        val blurPixels = IntArray(w * h)
        val outPixels = IntArray(w * h)
        bitmap.getPixels(origPixels, 0, w, 0, 0, w, h)
        blurred.getPixels(blurPixels, 0, w, 0, 0, w, h)
        blurred.recycle()

        val cx = w / 2f
        val cy = h / 2f
        val maxR = hypot(cx, cy).coerceAtLeast(1f)
        val innerSharpR = 0.28f

        for (y in 0 until h) {
            val dy = (y - cy) / maxR
            val row = y * w
            for (x in 0 until w) {
                val dx = (x - cx) / maxR
                val dist = hypot(dx, dy)
                val blend = (((dist - innerSharpR) / (0.65f - innerSharpR)).coerceIn(0f, 1f) * strength)
                val idx = row + x
                if (blend <= 0.01f) {
                    outPixels[idx] = origPixels[idx]
                } else {
                    val o = origPixels[idx]
                    val b = blurPixels[idx]
                    val inv = 1f - blend
                    val nr = (Color.red(o) * inv + Color.red(b) * blend).toInt()
                    val ng = (Color.green(o) * inv + Color.green(b) * blend).toInt()
                    val nb = (Color.blue(o) * inv + Color.blue(b) * blend).toInt()
                    outPixels[idx] = Color.argb(Color.alpha(o), nr, ng, nb)
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    private fun applyRedEyeRemovalInPlace(bitmap: Bitmap, state: PhotoEditState) {
        val w = bitmap.width
        val h = bitmap.height
        val minDim = min(w, h)
        state.redEyePoints.forEach { pt ->
            val cx = (pt.x * w).toInt().coerceIn(0, w - 1)
            val cy = (pt.y * h).toInt().coerceIn(0, h - 1)
            val radius = (pt.radiusNormalized * minDim).toInt().coerceAtLeast(6)
            val xStart = (cx - radius).coerceAtLeast(0)
            val xEnd = (cx + radius).coerceAtMost(w - 1)
            val yStart = (cy - radius).coerceAtLeast(0)
            val yEnd = (cy + radius).coerceAtMost(h - 1)

            for (y in yStart..yEnd) {
                for (x in xStart..xEnd) {
                    val d = hypot((x - cx).toFloat(), (y - cy).toFloat())
                    if (d <= radius) {
                        val c = bitmap.getPixel(x, y)
                        val r = Color.red(c)
                        val g = Color.green(c)
                        val b = Color.blue(c)
                        val avgGB = (g + b) / 2f
                        if (r > avgGB * 1.35f && r > 65) {
                            val newRed = ((g + b) / 2.2f).toInt().coerceIn(0, 255)
                            bitmap.setPixel(x, y, Color.argb(Color.alpha(c), newRed, (g * 0.75f).toInt(), (b * 0.75f).toInt()))
                        }
                    }
                }
            }
        }
    }

    private fun drawMarkupStrokes(bitmap: Bitmap, state: PhotoEditState) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val minDim = min(w, h)
        state.markupStrokes.forEach { stroke ->
            if (stroke.points.size < 2) return@forEach
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = stroke.colorArgb
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = (stroke.strokeWidthNormalized * minDim).coerceAtLeast(3f)
            }
            val path = Path()
            val first = stroke.points.first()
            path.moveTo(first.x * w, first.y * h)
            for (i in 1 until stroke.points.size) {
                val p = stroke.points[i]
                path.lineTo(p.x * w, p.y * h)
            }
            canvas.drawPath(path, paint)
        }
    }

    private fun drawTextOverlays(bitmap: Bitmap, state: PhotoEditState) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val minDim = min(w, h)
        state.textOverlays.forEach { overlay ->
            if (overlay.text.isBlank()) return@forEach
            val textSizePx = (overlay.sizeNormalized * minDim).coerceAtLeast(18f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = overlay.colorArgb
                textSize = textSizePx
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
                setShadowLayer(textSizePx * 0.14f, 0f, textSizePx * 0.06f, Color.argb(190, 0, 0, 0))
            }
            val cx = overlay.x * w
            val cy = overlay.y * h - ((paint.descent() + paint.ascent()) / 2f)
            canvas.drawText(overlay.text, cx, cy, paint)
        }
    }
}
