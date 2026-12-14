package com.graphium.gallery.ui.views

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.graphium.gallery.data.model.CropRectNormalized
import com.graphium.gallery.data.model.MarkupStroke
import com.graphium.gallery.data.model.NormalizedPoint
import com.graphium.gallery.data.model.RedEyePoint
import com.graphium.gallery.data.model.TextOverlay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive non-destructive photo editor preview canvas supporting:
 * - Custom draggable 4-corner Crop markers (+ smooth zoom-to-new-size on drop)
 * - GPU-smooth live Straighten rotation preview while dragging the slider
 * - Freehand Markup strokes
 * - Draggable Text overlays with selection indicator
 * - Red-eye pupil tap correction
 */
class EditorCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class InteractionMode {
        PREVIEW,
        CROP,
        MARKUP,
        TEXT,
        RED_EYE
    }

    private enum class CropHandle {
        NONE,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        MOVE_BOX
    }

    var interactionMode: InteractionMode = InteractionMode.PREVIEW
        set(value) {
            if (field == value) return
            field = value
            if (value == InteractionMode.CROP && !cropRect.isFull) {
                animateCropZoomTo(1f)
            } else if (value != InteractionMode.CROP) {
                cancelCropZoom()
                cropZoomProgress = 0f
            }
            invalidate()
        }

    var brushColorArgb: Int = Color.parseColor("#FF5252")
    var brushWidthNormalized: Float = 0.012f

    /**
     * Real-time visual rotation delta (in degrees) applied on GPU during straighten slider drag
     * so straightening runs at 60–120 FPS with zero bitmap allocations.
     */
    var liveStraightenOffsetDegrees: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var onStrokeFinished: ((MarkupStroke) -> Unit)? = null
    var onRedEyeTap: ((RedEyePoint) -> Unit)? = null
    var onCropChanged: ((CropRectNormalized, Boolean) -> Unit)? = null
    var onTextSelected: ((Long) -> Unit)? = null
    var onTextDragged: ((Long, Float, Float, Boolean) -> Unit)? = null

    private var previewBitmap: Bitmap? = null
    private val baseImageRect = RectF()
    private val drawnImageRect = RectF()
    private var cropRect = CropRectNormalized()
    private var activeCropHandle = CropHandle.NONE
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    // Smooth zoom animation when releasing crop handles so photo settles into the new cropped size
    private var cropZoomProgress: Float = 0f
    private var cropZoomTargetRect = CropRectNormalized()
    private var cropZoomAnimator: ValueAnimator? = null
    private val lockedDragImageRect = RectF()

    private var textOverlays: List<TextOverlay> = emptyList()
    private var selectedTextId: Long? = null
    private var draggingTextId: Long? = null

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(60, 255, 255, 255)
    }

    // Crop paints
    private val cropScrimPaint = Paint().apply {
        color = Color.argb(165, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val cropGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val cropCornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 9f
        strokeCap = Paint.Cap.ROUND
    }
    private val cropKnobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }

    // Markup paints
    private val activeStrokePoints = ArrayList<NormalizedPoint>()
    private val activePath = Path()
    private val activeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    // Selected text indicator paint
    private val textSelectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }

    private var lastRedEyeFeedback: Pair<Float, Float>? = null
    private val redEyeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#FF5252")
    }

    fun setBitmap(bitmap: Bitmap?, clearLiveStraighten: Boolean = false) {
        val isNewBitmap = bitmap !== previewBitmap
        previewBitmap = bitmap
        if (clearLiveStraighten && isNewBitmap) {
            liveStraightenOffsetDegrees = 0f
        }
        updateBaseImageRect()
        invalidate()
    }

    fun setCropRect(rect: CropRectNormalized) {
        if (activeCropHandle == CropHandle.NONE && cropRect != rect) {
            cropRect = rect
            if (interactionMode == InteractionMode.CROP) {
                if (rect.isFull) {
                    animateCropZoomTo(0f)
                } else {
                    cropZoomTargetRect = rect
                    animateCropZoomTo(1f)
                }
            }
            invalidate()
        }
    }

    fun setTextOverlays(overlays: List<TextOverlay>, selectedId: Long?) {
        textOverlays = overlays
        selectedTextId = selectedId
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateBaseImageRect()
    }

    private fun updateBaseImageRect() {
        val bmp = previewBitmap ?: return
        if (width <= 0 || height <= 0) return

        val pad = 16f * resources.displayMetrics.density
        val vw = (width - pad * 2f).coerceAtLeast(1f)
        val vh = (height - pad * 2f).coerceAtLeast(1f)
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)

        val scale = min(vw / bw, vh / bh)
        val drawW = bw * scale
        val drawH = bh * scale
        val left = (width - drawW) / 2f
        val top = (height - drawH) / 2f
        baseImageRect.set(left, top, left + drawW, top + drawH)
    }

    private fun computeZoomedImageRect(target: CropRectNormalized): RectF {
        val bmp = previewBitmap ?: return RectF(baseImageRect)
        if (target.isFull || width <= 0 || height <= 0) return RectF(baseImageRect)

        val pad = 22f * resources.displayMetrics.density
        val availW = (width - pad * 2f).coerceAtLeast(1f)
        val availH = (height - pad * 2f).coerceAtLeast(1f)

        val cropWNorm = (target.right - target.left).coerceAtLeast(0.05f)
        val cropHNorm = (target.bottom - target.top).coerceAtLeast(0.05f)
        val cropPxW = cropWNorm * bmp.width.toFloat().coerceAtLeast(1f)
        val cropPxH = cropHNorm * bmp.height.toFloat().coerceAtLeast(1f)

        val scale = min(availW / cropPxW, availH / cropPxH)
        val fullW = bmp.width * scale
        val fullH = bmp.height * scale
        val targetCropW = cropPxW * scale
        val targetCropH = cropPxH * scale
        val targetCropLeft = (width - targetCropW) / 2f
        val targetCropTop = (height - targetCropH) / 2f

        val fullLeft = targetCropLeft - target.left * fullW
        val fullTop = targetCropTop - target.top * fullH
        return RectF(fullLeft, fullTop, fullLeft + fullW, fullTop + fullH)
    }

    private fun resolveDrawnImageRect(): RectF {
        if (!lockedDragImageRect.isEmpty) {
            drawnImageRect.set(lockedDragImageRect)
            return drawnImageRect
        }
        if (interactionMode != InteractionMode.CROP || cropZoomProgress <= 0.001f || cropZoomTargetRect.isFull) {
            drawnImageRect.set(baseImageRect)
            return drawnImageRect
        }
        val zoomed = computeZoomedImageRect(cropZoomTargetRect)
        val t = cropZoomProgress.coerceIn(0f, 1f)
        drawnImageRect.set(
            baseImageRect.left + (zoomed.left - baseImageRect.left) * t,
            baseImageRect.top + (zoomed.top - baseImageRect.top) * t,
            baseImageRect.right + (zoomed.right - baseImageRect.right) * t,
            baseImageRect.bottom + (zoomed.bottom - baseImageRect.bottom) * t
        )
        return drawnImageRect
    }

    private fun cropScreenRectFor(imgRect: RectF): RectF {
        return RectF(
            imgRect.left + cropRect.left * imgRect.width(),
            imgRect.top + cropRect.top * imgRect.height(),
            imgRect.left + cropRect.right * imgRect.width(),
            imgRect.top + cropRect.bottom * imgRect.height()
        )
    }

    private fun animateCropZoomTo(targetProgress: Float) {
        cancelCropZoom()
        if (abs(cropZoomProgress - targetProgress) < 0.01f) {
            cropZoomProgress = targetProgress
            invalidate()
            return
        }
        cropZoomAnimator = ValueAnimator.ofFloat(cropZoomProgress, targetProgress).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                cropZoomProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun cancelCropZoom() {
        cropZoomAnimator?.cancel()
        cropZoomAnimator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = previewBitmap ?: return
        if (bmp.isRecycled) return
        if (baseImageRect.isEmpty) updateBaseImageRect()

        val imgRect = resolveDrawnImageRect()
        val cropScreen = cropScreenRectFor(imgRect)

        // Draw bitmap with optional live GPU straighten preview (60–120 FPS, zero allocation)
        canvas.save()
        if (interactionMode == InteractionMode.CROP && cropZoomProgress > 0.01f && activeCropHandle == CropHandle.NONE) {
            // Smoothly clip outside area as it settles into the new cropped size
            val padOut = (1f - cropZoomProgress) * maxOf(width, height).toFloat()
            canvas.clipRect(
                cropScreen.left - padOut,
                cropScreen.top - padOut,
                cropScreen.right + padOut,
                cropScreen.bottom + padOut
            )
        }
        if (abs(liveStraightenOffsetDegrees) > 0.05f) {
            val clipTarget = if (interactionMode == InteractionMode.CROP) cropScreen else imgRect
            canvas.clipRect(clipTarget)
            val cx = imgRect.centerX()
            val cy = imgRect.centerY()
            val zoomFactor = 1f + abs(liveStraightenOffsetDegrees) * 0.015f
            canvas.scale(zoomFactor, zoomFactor, cx, cy)
            canvas.rotate(liveStraightenOffsetDegrees, cx, cy)
        }
        canvas.drawBitmap(bmp, null, imgRect, bitmapPaint)
        canvas.restore()

        if (interactionMode != InteractionMode.CROP) {
            canvas.drawRect(imgRect, borderPaint)
        } else {
            drawCropOverlay(canvas, imgRect, cropScreen)
        }

        // Live in-progress markup stroke
        if (activeStrokePoints.size >= 2) {
            activeStrokePaint.color = brushColorArgb
            activeStrokePaint.strokeWidth =
                (brushWidthNormalized * min(imgRect.width(), imgRect.height())).coerceAtLeast(3f)
            canvas.drawPath(activePath, activeStrokePaint)
        }

        // Subtle dashed handle around selected text in TEXT mode
        if (interactionMode == InteractionMode.TEXT && selectedTextId != null) {
            textOverlays.firstOrNull { it.id == selectedTextId }?.let { ov ->
                val cx = imgRect.left + ov.x * imgRect.width()
                val cy = imgRect.top + ov.y * imgRect.height()
                val estHalfW =
                    (ov.text.length * ov.sizeNormalized * min(imgRect.width(), imgRect.height()) * 0.34f)
                        .coerceIn(56f, imgRect.width() * 0.48f)
                val estHalfH =
                    (ov.sizeNormalized * min(imgRect.width(), imgRect.height()) * 0.8f)
                        .coerceAtLeast(30f)
                canvas.drawRoundRect(
                    RectF(cx - estHalfW, cy - estHalfH, cx + estHalfW, cy + estHalfH),
                    14f,
                    14f,
                    textSelectionPaint
                )
            }
        }

        // Brief visual ring where red-eye was tapped
        lastRedEyeFeedback?.let { pt ->
            canvas.drawCircle(pt.first, pt.second, 26f, redEyeRingPaint)
        }
    }

    private fun drawCropOverlay(canvas: Canvas, imgRect: RectF, c: RectF) {
        // Dimmed outside regions (fade deeper when settled into cropped view)
        val scrimAlpha = if (activeCropHandle != CropHandle.NONE) 150 else (150 + (cropZoomProgress * 95f).toInt())
        cropScrimPaint.color = Color.argb(scrimAlpha.coerceIn(140, 245), 0, 0, 0)

        val boundLeft = min(0f, imgRect.left)
        val boundTop = min(0f, imgRect.top)
        val boundRight = maxOf(width.toFloat(), imgRect.right)
        val boundBottom = maxOf(height.toFloat(), imgRect.bottom)

        canvas.drawRect(boundLeft, boundTop, boundRight, c.top, cropScrimPaint)
        canvas.drawRect(boundLeft, c.bottom, boundRight, boundBottom, cropScrimPaint)
        canvas.drawRect(boundLeft, c.top, c.left, c.bottom, cropScrimPaint)
        canvas.drawRect(c.right, c.top, boundRight, c.bottom, cropScrimPaint)

        // Rule-of-thirds interior grid
        val thirdW = c.width() / 3f
        val thirdH = c.height() / 3f
        canvas.drawLine(c.left + thirdW, c.top, c.left + thirdW, c.bottom, cropGridPaint)
        canvas.drawLine(c.left + 2f * thirdW, c.top, c.left + 2f * thirdW, c.bottom, cropGridPaint)
        canvas.drawLine(c.left, c.top + thirdH, c.right, c.top + thirdH, cropGridPaint)
        canvas.drawLine(c.left, c.top + 2f * thirdH, c.right, c.top + 2f * thirdH, cropGridPaint)

        // Crop frame border
        canvas.drawRect(c, cropBorderPaint)

        // Bold L-shaped corner markers + accent dots
        val arm = min(44f, min(c.width(), c.height()) * 0.32f)

        // Top-Left
        canvas.drawLine(c.left, c.top, c.left + arm, c.top, cropCornerPaint)
        canvas.drawLine(c.left, c.top, c.left, c.top + arm, cropCornerPaint)
        canvas.drawCircle(c.left, c.top, 9f, cropKnobPaint)

        // Top-Right
        canvas.drawLine(c.right, c.top, c.right - arm, c.top, cropCornerPaint)
        canvas.drawLine(c.right, c.top, c.right, c.top + arm, cropCornerPaint)
        canvas.drawCircle(c.right, c.top, 9f, cropKnobPaint)

        // Bottom-Left
        canvas.drawLine(c.left, c.bottom, c.left + arm, c.bottom, cropCornerPaint)
        canvas.drawLine(c.left, c.bottom, c.left, c.bottom - arm, cropCornerPaint)
        canvas.drawCircle(c.left, c.bottom, 9f, cropKnobPaint)

        // Bottom-Right
        canvas.drawLine(c.right, c.bottom, c.right - arm, c.bottom, cropCornerPaint)
        canvas.drawLine(c.right, c.bottom, c.right, c.bottom - arm, cropCornerPaint)
        canvas.drawCircle(c.right, c.bottom, 9f, cropKnobPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bmp = previewBitmap ?: return false
        if (bmp.isRecycled || baseImageRect.isEmpty) return false

        when (interactionMode) {
            InteractionMode.PREVIEW -> return false
            InteractionMode.CROP -> return handleCropTouch(event)
            InteractionMode.TEXT -> return handleTextTouch(event)
            InteractionMode.MARKUP -> return handleMarkupTouch(event)
            InteractionMode.RED_EYE -> {
                val imgRect = resolveDrawnImageRect()
                if (event.actionMasked == MotionEvent.ACTION_UP && imgRect.contains(event.x, event.y)) {
                    val nx = ((event.x - imgRect.left) / imgRect.width()).coerceIn(0f, 1f)
                    val ny = ((event.y - imgRect.top) / imgRect.height()).coerceIn(0f, 1f)
                    lastRedEyeFeedback = event.x to event.y
                    invalidate()
                    postDelayed({
                        lastRedEyeFeedback = null
                        invalidate()
                    }, 450L)
                    onRedEyeTap?.invoke(RedEyePoint(x = nx, y = ny, radiusNormalized = 0.035f))
                }
                return true
            }
        }
    }

    private fun handleCropTouch(event: MotionEvent): Boolean {
        val hitRadius = 72f
        val minNorm = 0.12f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelCropZoom()
                val currentImgRect = resolveDrawnImageRect()
                val c = cropScreenRectFor(currentImgRect)
                parent?.requestDisallowInterceptTouchEvent(true)
                lastTouchX = event.x
                lastTouchY = event.y
                activeCropHandle = when {
                    hypot(event.x - c.left, event.y - c.top) <= hitRadius -> CropHandle.TOP_LEFT
                    hypot(event.x - c.right, event.y - c.top) <= hitRadius -> CropHandle.TOP_RIGHT
                    hypot(event.x - c.left, event.y - c.bottom) <= hitRadius -> CropHandle.BOTTOM_LEFT
                    hypot(event.x - c.right, event.y - c.bottom) <= hitRadius -> CropHandle.BOTTOM_RIGHT
                    c.contains(event.x, event.y) -> CropHandle.MOVE_BOX
                    else -> CropHandle.NONE
                }
                if (activeCropHandle != CropHandle.NONE) {
                    // Lock the current visual image rect so handles stay 100% glued to the finger
                    lockedDragImageRect.set(currentImgRect)
                    invalidate()
                }
                return activeCropHandle != CropHandle.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeCropHandle == CropHandle.NONE) return false
                val ref = lockedDragImageRect
                val nx = ((event.x - ref.left) / ref.width()).coerceIn(0f, 1f)
                val ny = ((event.y - ref.top) / ref.height()).coerceIn(0f, 1f)

                cropRect = when (activeCropHandle) {
                    CropHandle.TOP_LEFT -> cropRect.copy(
                        left = nx.coerceAtMost(cropRect.right - minNorm),
                        top = ny.coerceAtMost(cropRect.bottom - minNorm)
                    )
                    CropHandle.TOP_RIGHT -> cropRect.copy(
                        right = nx.coerceAtLeast(cropRect.left + minNorm),
                        top = ny.coerceAtMost(cropRect.bottom - minNorm)
                    )
                    CropHandle.BOTTOM_LEFT -> cropRect.copy(
                        left = nx.coerceAtMost(cropRect.right - minNorm),
                        bottom = ny.coerceAtLeast(cropRect.top + minNorm)
                    )
                    CropHandle.BOTTOM_RIGHT -> cropRect.copy(
                        right = nx.coerceAtLeast(cropRect.left + minNorm),
                        bottom = ny.coerceAtLeast(cropRect.top + minNorm)
                    )
                    CropHandle.MOVE_BOX -> {
                        val dx = (event.x - lastTouchX) / ref.width()
                        val dy = (event.y - lastTouchY) / ref.height()
                        val boxW = cropRect.right - cropRect.left
                        val boxH = cropRect.bottom - cropRect.top
                        val newL = (cropRect.left + dx).coerceIn(0f, 1f - boxW)
                        val newT = (cropRect.top + dy).coerceIn(0f, 1f - boxH)
                        cropRect.copy(left = newL, top = newT, right = newL + boxW, bottom = newT + boxH)
                    }
                    CropHandle.NONE -> cropRect
                }
                lastTouchX = event.x
                lastTouchY = event.y
                invalidate()
                onCropChanged?.invoke(cropRect, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (activeCropHandle != CropHandle.NONE) {
                    activeCropHandle = CropHandle.NONE
                    // Smoothly animate from the dropped frame into the newly cropped size
                    val startRect = RectF(lockedDragImageRect)
                    lockedDragImageRect.setEmpty()
                    cropZoomTargetRect = cropRect
                    if (cropRect.isFull) {
                        cropZoomProgress = 0f
                        invalidate()
                    } else {
                        animateFromRectToZoomedCrop(startRect, cropRect)
                    }
                    onCropChanged?.invoke(cropRect, true)
                }
                return true
            }
        }
        return false
    }

    private fun animateFromRectToZoomedCrop(startRect: RectF, targetCrop: CropRectNormalized) {
        cancelCropZoom()
        val endRect = computeZoomedImageRect(targetCrop)
        cropZoomTargetRect = targetCrop
        cropZoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 230L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                cropZoomProgress = f
                lockedDragImageRect.set(
                    startRect.left + (endRect.left - startRect.left) * f,
                    startRect.top + (endRect.top - startRect.top) * f,
                    startRect.right + (endRect.right - startRect.right) * f,
                    startRect.bottom + (endRect.bottom - startRect.bottom) * f
                )
                if (f >= 0.999f) {
                    lockedDragImageRect.setEmpty()
                    cropZoomProgress = 1f
                }
                invalidate()
            }
            start()
        }
    }

    private fun handleTextTouch(event: MotionEvent): Boolean {
        if (textOverlays.isEmpty()) return false
        val imgRect = resolveDrawnImageRect()
        val nx = ((event.x - imgRect.left) / imgRect.width()).coerceIn(0.05f, 0.95f)
        val ny = ((event.y - imgRect.top) / imgRect.height()).coerceIn(0.05f, 0.95f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val nearest = textOverlays.minByOrNull { ov ->
                    val ox = imgRect.left + ov.x * imgRect.width()
                    val oy = imgRect.top + ov.y * imgRect.height()
                    hypot(ox - event.x, oy - event.y)
                }
                if (nearest != null) {
                    draggingTextId = nearest.id
                    selectedTextId = nearest.id
                    onTextSelected?.invoke(nearest.id)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val id = draggingTextId ?: return false
                onTextDragged?.invoke(id, nx, ny, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val id = draggingTextId
                draggingTextId = null
                if (id != null) {
                    onTextDragged?.invoke(id, nx, ny, true)
                }
                return true
            }
        }
        return false
    }

    private fun handleMarkupTouch(event: MotionEvent): Boolean {
        val imgRect = resolveDrawnImageRect()
        val nx = ((event.x - imgRect.left) / imgRect.width()).coerceIn(0f, 1f)
        val ny = ((event.y - imgRect.top) / imgRect.height()).coerceIn(0f, 1f)
        val px = imgRect.left + nx * imgRect.width()
        val py = imgRect.top + ny * imgRect.height()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                activeStrokePoints.clear()
                activePath.reset()
                activeStrokePoints.add(NormalizedPoint(nx, ny))
                activePath.moveTo(px, py)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                activeStrokePoints.add(NormalizedPoint(nx, ny))
                activePath.lineTo(px, py)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (activeStrokePoints.size >= 2) {
                    onStrokeFinished?.invoke(
                        MarkupStroke(
                            points = activeStrokePoints.toList(),
                            colorArgb = brushColorArgb,
                            strokeWidthNormalized = brushWidthNormalized
                        )
                    )
                }
                activeStrokePoints.clear()
                activePath.reset()
                invalidate()
                return true
            }
        }
        return false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelCropZoom()
    }
}
