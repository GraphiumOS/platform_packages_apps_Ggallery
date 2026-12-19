package com.graphium.gallery.ui.views

import android.content.Context
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.min

/**
 * Smooth pinch-to-zoom, double-tap zoom, and pan ImageView designed to cooperate
 * cleanly with ViewPager2 horizontal swiping when unzoomed.
 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    var onSingleTap: (() -> Unit)? = null

    private val drawMatrix = Matrix()
    private val matrixValues = FloatArray(9)

    private var baseScale = 1f
    private var currentZoom = 1f
    private val minZoom = 1f
    private val maxZoom = 5f

    private var isDragging = false
    private val lastTouch = PointF()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val factor = detector.scaleFactor
                val targetZoom = (currentZoom * factor).coerceIn(minZoom, maxZoom)
                val appliedFactor = targetZoom / currentZoom
                currentZoom = targetZoom
                drawMatrix.postScale(appliedFactor, appliedFactor, detector.focusX, detector.focusY)
                clampTranslation()
                imageMatrix = drawMatrix
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentZoom > 1.2f) {
                    resetZoom()
                } else {
                    val target = 2.6f
                    val factor = target / currentZoom
                    currentZoom = target
                    drawMatrix.postScale(factor, factor, e.x, e.y)
                    clampTranslation()
                    imageMatrix = drawMatrix
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        post { fitToView() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitToView()
    }

    fun resetZoom() {
        fitToView()
    }

    private fun fitToView() {
        val d = drawable ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val dw = d.intrinsicWidth.toFloat().coerceAtLeast(1f)
        val dh = d.intrinsicHeight.toFloat().coerceAtLeast(1f)

        baseScale = min(vw / dw, vh / dh)
        currentZoom = 1f

        val scaledW = dw * baseScale
        val scaledH = dh * baseScale
        val dx = (vw - scaledW) / 2f
        val dy = (vh - scaledH) / 2f

        drawMatrix.reset()
        drawMatrix.postScale(baseScale, baseScale)
        drawMatrix.postTranslate(dx, dy)
        imageMatrix = drawMatrix
    }

    private fun clampTranslation() {
        val d = drawable ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        drawMatrix.getValues(matrixValues)
        val scaleX = matrixValues[Matrix.MSCALE_X]
        val scaleY = matrixValues[Matrix.MSCALE_Y]
        val transX = matrixValues[Matrix.MTRANS_X]
        val transY = matrixValues[Matrix.MTRANS_Y]

        val contentW = d.intrinsicWidth * scaleX
        val contentH = d.intrinsicHeight * scaleY

        val targetX = if (contentW <= vw) {
            (vw - contentW) / 2f
        } else {
            transX.coerceIn(vw - contentW, 0f)
        }

        val targetY = if (contentH <= vh) {
            (vh - contentH) / 2f
        } else {
            transY.coerceIn(vh - contentH, 0f)
        }

        drawMatrix.postTranslate(targetX - transX, targetY - transY)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        // Allow ViewPager2 to intercept horizontal swipes when unzoomed
        val zoomed = currentZoom > 1.05f || scaleDetector.isInProgress
        parent?.requestDisallowInterceptTouchEvent(zoomed)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouch.set(event.x, event.y)
                isDragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging && !scaleDetector.isInProgress && currentZoom > 1.02f) {
                    val dx = event.x - lastTouch.x
                    val dy = event.y - lastTouch.y
                    drawMatrix.postTranslate(dx, dy)
                    clampTranslation()
                    imageMatrix = drawMatrix
                    lastTouch.set(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                if (currentZoom < 1.02f) {
                    fitToView()
                }
            }
        }
        return true
    }
}
