package com.graphium.gallery.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.graphium.gallery.data.model.MediaItem
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 100% offline world photo map plotting geotagged EXIF coordinates on an equirectangular
 * vector canvas without downloading any map tiles or touching the network.
 */
class OfflinePhotoMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class MapPin(
        val key: String,
        val lat: Double,
        val lon: Double,
        val items: List<MediaItem>,
        var screenX: Float = 0f,
        var screenY: Float = 0f
    )

    var onClusterSelected: ((List<MediaItem>?) -> Unit)? = null

    private var geotaggedCount: Int = 0
    private var pins: List<MapPin> = emptyList()
    private var selectedPinKey: String? = null

    private val bgRect = RectF()
    private val clipPath = Path()
    private val oceanPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 148, 163, 184)
        strokeWidth = 1.5f
    }
    private val landPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(140, 30, 58, 95)
        style = Paint.Style.FILL
    }
    private val pinGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(85, 56, 189, 248)
    }
    private val pinFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
    }
    private val pinSelectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
    }
    private val pinStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val pinCountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B132B")
        textSize = 24f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 11, 19, 43)
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 28f
        isFakeBoldText = true
    }
    private val emptyHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(200, 203, 213, 225)
        textSize = 30f
        textAlign = Paint.Align.CENTER
    }

    fun setGeotaggedMedia(items: List<MediaItem>) {
        val valid = items.filter { it.latitude != null && it.longitude != null }
        geotaggedCount = valid.size
        // Cluster coordinates to ~3-degree cells for clean pin visibility
        pins = valid.groupBy { item ->
            val rLat = ((item.latitude ?: 0.0) / 3.0).roundToInt()
            val rLon = ((item.longitude ?: 0.0) / 3.0).roundToInt()
            "$rLat:$rLon"
        }.map { (key, cluster) ->
            val avgLat = cluster.mapNotNull { it.latitude }.average()
            val avgLon = cluster.mapNotNull { it.longitude }.average()
            MapPin(key = key, lat = avgLat, lon = avgLon, items = cluster)
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bgRect.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(bgRect, 36f, 36f, Path.Direction.CW)
        oceanPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.parseColor("#0B132B"),
            Color.parseColor("#1C2541"),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.save()
        canvas.clipPath(clipPath)

        // Ocean backdrop
        canvas.drawRect(bgRect, oceanPaint)

        // Equirectangular lat/lon graticule
        for (i in 1..5) {
            val y = h * i / 6f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }
        for (i in 1..11) {
            val x = w * i / 12f
            canvas.drawLine(x, 0f, x, h, gridPaint)
        }

        // Stylized offline continent silhouettes (equirectangular approximation)
        drawLandBlob(canvas, w * 0.19f, h * 0.30f, w * 0.13f, h * 0.16f) // North America
        drawLandBlob(canvas, w * 0.29f, h * 0.66f, w * 0.07f, h * 0.18f) // South America
        drawLandBlob(canvas, w * 0.52f, h * 0.27f, w * 0.09f, h * 0.10f) // Europe
        drawLandBlob(canvas, w * 0.53f, h * 0.55f, w * 0.09f, h * 0.18f) // Africa
        drawLandBlob(canvas, w * 0.72f, h * 0.33f, w * 0.17f, h * 0.17f) // Asia
        drawLandBlob(canvas, w * 0.83f, h * 0.72f, w * 0.07f, h * 0.09f) // Oceania

        // Plot geotagged photo pins
        pins.forEach { pin ->
            val x = (((pin.lon + 180.0) / 360.0) * w).toFloat().coerceIn(24f, w - 24f)
            val y = (((90.0 - pin.lat) / 180.0) * h).toFloat().coerceIn(24f, h - 24f)
            pin.screenX = x
            pin.screenY = y

            val isSelected = pin.key == selectedPinKey
            val radius = if (isSelected) 24f else 18f

            canvas.drawCircle(x, y, radius + 12f, pinGlowPaint)
            canvas.drawCircle(x, y, radius, if (isSelected) pinSelectedPaint else pinFillPaint)
            canvas.drawCircle(x, y, radius, pinStrokePaint)

            val label = if (pin.items.size > 99) "99+" else pin.items.size.toString()
            canvas.drawText(label, x, y + 8f, pinCountPaint)
        }

        if (pins.isEmpty()) {
            canvas.drawText(
                "No EXIF GPS tags indexed yet",
                w / 2f,
                h / 2f + 10f,
                emptyHintPaint
            )
        }

        // Top-left offline map badge
        val badgeText = "Offline GPS Map • $geotaggedCount geotagged"
        val tw = badgeTextPaint.measureText(badgeText)
        val badgeRect = RectF(20f, 18f, 48f + tw, 66f)
        canvas.drawRoundRect(badgeRect, 24f, 24f, badgeBgPaint)
        canvas.drawText(badgeText, 34f, 51f, badgeTextPaint)

        canvas.restore()
    }

    private fun drawLandBlob(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float) {
        canvas.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, landPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val hit = pins.minByOrNull { hypot(it.screenX - event.x, it.screenY - event.y) }
            if (hit != null && hypot(hit.screenX - event.x, hit.screenY - event.y) <= 56f) {
                selectedPinKey = if (selectedPinKey == hit.key) null else hit.key
                onClusterSelected?.invoke(if (selectedPinKey != null) hit.items else null)
            } else {
                selectedPinKey = null
                onClusterSelected?.invoke(null)
            }
            invalidate()
            return true
        }
        return true
    }
}
