package com.graphium.gallery.ui.editor

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.graphium.gallery.data.model.FilterPreset
import com.graphium.gallery.data.model.PhotoEditState
import com.graphium.gallery.databinding.ActivityPhotoEditorBinding
import com.graphium.gallery.databinding.ItemFilterPreviewBinding
import com.graphium.gallery.ui.state.PhotoEditorUiState
import com.graphium.gallery.ui.state.PhotoEditorViewModel
import com.graphium.gallery.ui.views.EditorCanvasView
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class PhotoEditorActivity : AppCompatActivity() {

    private enum class EditorTab { CROP, ADJUST, FILTERS, MARKUP, TEXT, RED_EYE }

    private enum class AdjustParam(val label: String, val min: Float, val max: Float) {
        BRIGHTNESS("Brightness", -100f, 100f),
        CONTRAST("Contrast", -100f, 100f),
        SATURATION("Saturation", -100f, 100f),
        EXPOSURE("Exposure", -100f, 100f),
        HIGHLIGHTS("Highlights", -100f, 100f),
        SHADOWS("Shadows", -100f, 100f),
        TEMPERATURE("Warmth", -100f, 100f),
        SHARPNESS("Sharpness", 0f, 100f),
        BACKGROUND_BLUR("Bg Blur", 0f, 100f)
    }

    private lateinit var binding: ActivityPhotoEditorBinding
    private val viewModel: PhotoEditorViewModel by viewModels()

    private var activeTab: EditorTab = EditorTab.ADJUST
    private var activeAdjust: AdjustParam = AdjustParam.BRIGHTNESS
    private var comparingOriginal = false
    private var updatingSliders = false
    private var sliderCheckpoint: PhotoEditState? = null
    private var straightenDragBaseDegrees: Float = 0f
    private var isDraggingStraighten: Boolean = false
    private var lastState: PhotoEditorUiState? = null

    private var selectedMarkupColor: Int = Color.parseColor("#FF5252")
    private var selectedTextColor: Int = Color.WHITE
    private var selectedTextSizeNorm: Float = 0.065f

    private val markupSwatches = ArrayList<Pair<Int, View>>()
    private val textSwatches = ArrayList<Pair<Int, View>>()
    private lateinit var filterAdapter: FilterPreviewAdapter

    private val colorPalette = listOf(
        Color.parseColor("#FF5252"), // Red
        Color.parseColor("#FF9100"), // Orange
        Color.parseColor("#FFD740"), // Yellow
        Color.parseColor("#69F0AE"), // Green
        Color.parseColor("#40C4FF"), // Cyan
        Color.parseColor("#448AFF"), // Blue
        Color.parseColor("#E040FB"), // Purple
        Color.WHITE,
        Color.BLACK
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityPhotoEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.editorRoot) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, sys.top, 0, sys.bottom)
            insets
        }

        val uriStr = intent.getStringExtra(EXTRA_IMAGE_URI)
        if (uriStr.isNullOrBlank()) {
            finish()
            return
        }
        val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "Photo"
        viewModel.loadImage(Uri.parse(uriStr), displayName)

        setupBackConfirmDialog()
        setupTopBar()
        setupCanvas()
        setupCropPanel()
        setupAdjustPanel()
        setupFiltersPanel()
        setupMarkupPanel()
        setupTextPanel()
        setupTabBar()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    lastState = state
                    renderState(state)
                }
            }
        }
    }

    private fun setupBackConfirmDialog() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleExitRequest()
            }
        })
    }

    private fun handleExitRequest() {
        val state = lastState
        if (state == null || !state.editState.hasChanges) {
            finish()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Save Edits as Draft?")
            .setMessage("You have unsaved edits. Save them to your offline drafts to continue later, or discard your changes.")
            .setPositiveButton("Save Draft") { _, _ ->
                viewModel.saveDraft()
                Toast.makeText(this, "Saved to draft", Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton("Discard") { _, _ ->
                viewModel.discardDraft()
                finish()
            }
            .setNeutralButton("Keep Editing", null)
            .show()
    }

    private fun setupTopBar() {
        binding.btnEdClose.setOnClickListener { handleExitRequest() }
        binding.btnEdUndo.setOnClickListener { viewModel.undo() }
        binding.btnEdRedo.setOnClickListener { viewModel.redo() }
        binding.btnEdReset.setOnClickListener {
            viewModel.resetAll()
            viewModel.discardDraft()
            Toast.makeText(this, "Reset all edits", Toast.LENGTH_SHORT).show()
        }
        binding.btnEdCompare.setOnClickListener {
            comparingOriginal = !comparingOriginal
            lastState?.let { renderState(it) }
        }
        binding.btnEdSaveCopy.setOnClickListener {
            viewModel.saveEditedCopy {
                setResult(RESULT_OK)
                finish()
            }
        }
    }

    private fun setupCanvas() {
        binding.editorCanvasView.onStrokeFinished = { stroke ->
            viewModel.addMarkupStroke(stroke)
        }
        binding.editorCanvasView.onRedEyeTap = { point ->
            viewModel.addRedEyePoint(point)
            Toast.makeText(this, "Applied red-eye correction", Toast.LENGTH_SHORT).show()
        }
        binding.editorCanvasView.onCropChanged = { rect, isFinal ->
            val bmp = lastState?.renderedPreview
            if (bmp != null && !bmp.isRecycled) {
                val cw = ((rect.right - rect.left) * bmp.width).roundToInt().coerceAtLeast(1)
                val ch = ((rect.bottom - rect.top) * bmp.height).roundToInt().coerceAtLeast(1)
                binding.tvCropHint.text = if (rect.isFull) {
                    "Full frame • ${bmp.width} × ${bmp.height} px"
                } else {
                    "Crop size: $cw × $ch px"
                }
            }
            if (isFinal) {
                viewModel.setCropRect(rect, recordHistory = true)
            }
        }
        binding.editorCanvasView.onTextSelected = { id ->
            viewModel.selectTextOverlay(id)
        }
        binding.editorCanvasView.onTextDragged = { id, x, y, isFinal ->
            viewModel.moveTextOverlay(id, x, y, recordHistory = isFinal)
        }
    }

    private fun setupCropPanel() {
        // Single rotation icon (rotates 90° clockwise per tap) + 2 flip icons (horizontal & vertical)
        binding.btnRotateSingle.setOnClickListener { viewModel.rotate90(clockwise = true) }
        binding.btnFlipH.setOnClickListener { viewModel.toggleFlipHorizontal() }
        binding.btnFlipV.setOnClickListener { viewModel.toggleFlipVertical() }
        binding.btnResetCrop.setOnClickListener {
            viewModel.resetCrop()
            binding.tvCropHint.text = "Drag corner markers to crop freely"
        }

        binding.sliderStraighten.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                isDraggingStraighten = true
                sliderCheckpoint = lastState?.editState
                straightenDragBaseDegrees = lastState?.editState?.straightenDegrees ?: 0f
            }

            override fun onStopTrackingTouch(slider: Slider) {
                isDraggingStraighten = false
                val target = slider.value
                viewModel.setStraighten(target, immediateRender = true)
                sliderCheckpoint?.let { viewModel.pushHistoryCheckpoint(it) }
                sliderCheckpoint = null
                if (target == straightenDragBaseDegrees) {
                    binding.editorCanvasView.liveStraightenOffsetDegrees = 0f
                }
            }
        })
        binding.sliderStraighten.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !updatingSliders) {
                binding.tvStraightenVal.text = "Straighten ${value.roundToInt()}°"
                // Pure GPU canvas preview while dragging — zero bitmap allocations, zero lag
                binding.editorCanvasView.liveStraightenOffsetDegrees = value - straightenDragBaseDegrees
            }
        }
    }

    private fun setupAdjustPanel() {
        binding.sliderAdjust.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                sliderCheckpoint = lastState?.editState
            }

            override fun onStopTrackingTouch(slider: Slider) {
                sliderCheckpoint?.let { viewModel.pushHistoryCheckpoint(it) }
                sliderCheckpoint = null
            }
        })
        binding.sliderAdjust.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !updatingSliders) {
                binding.tvAdjustVal.text = "${activeAdjust.label}: ${value.roundToInt()}"
                when (activeAdjust) {
                    AdjustParam.BRIGHTNESS -> viewModel.updateAdjustment(brightness = value)
                    AdjustParam.CONTRAST -> viewModel.updateAdjustment(contrast = value)
                    AdjustParam.SATURATION -> viewModel.updateAdjustment(saturation = value)
                    AdjustParam.EXPOSURE -> viewModel.updateAdjustment(exposure = value)
                    AdjustParam.HIGHLIGHTS -> viewModel.updateAdjustment(highlights = value)
                    AdjustParam.SHADOWS -> viewModel.updateAdjustment(shadows = value)
                    AdjustParam.TEMPERATURE -> viewModel.updateAdjustment(temperature = value)
                    AdjustParam.SHARPNESS -> viewModel.updateAdjustment(sharpness = value)
                    AdjustParam.BACKGROUND_BLUR -> viewModel.updateAdjustment(backgroundBlur = value)
                }
            }
        }

        AdjustParam.entries.forEach { param ->
            val chip = Chip(this).apply {
                text = param.label
                isCheckable = true
                isChecked = param == activeAdjust
                setOnClickListener {
                    activeAdjust = param
                    lastState?.let { syncAdjustSlider(it.editState) }
                }
            }
            binding.chipGroupAdjust.addView(chip)
        }
    }

    private fun setupFiltersPanel() {
        filterAdapter = FilterPreviewAdapter { preset ->
            viewModel.setFilterPreset(preset)
        }
        binding.rvFilterPreviews.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvFilterPreviews.adapter = filterAdapter
    }

    private fun setupMarkupPanel() {
        buildCircularPalette(
            container = binding.markupColorRow,
            store = markupSwatches,
            initialSelected = selectedMarkupColor
        ) { color ->
            selectedMarkupColor = color
            binding.editorCanvasView.brushColorArgb = color
            updateBrushSizePreview(binding.sliderBrushSize.value)
        }

        binding.editorCanvasView.brushColorArgb = selectedMarkupColor
        updateBrushSizePreview(binding.sliderBrushSize.value)

        binding.sliderBrushSize.addOnChangeListener { _, value, _ ->
            binding.editorCanvasView.brushWidthNormalized = value / 1000f
            updateBrushSizePreview(value)
        }
    }

    private fun updateBrushSizePreview(sliderValue: Float) {
        val px = dp(sliderValue.roundToInt().coerceIn(5, 34))
        val params = binding.brushSizePreviewDot.layoutParams
        params.width = px
        params.height = px
        binding.brushSizePreviewDot.layoutParams = params
        binding.brushSizePreviewDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(selectedMarkupColor)
            setStroke(dp(1), Color.argb(180, 255, 255, 255))
        }
    }

    private fun setupTextPanel() {
        buildCircularPalette(
            container = binding.textColorRow,
            store = textSwatches,
            initialSelected = selectedTextColor
        ) { color ->
            selectedTextColor = color
            viewModel.updateSelectedTextStyle(colorArgb = color)
        }

        val submitText = {
            val txt = binding.etOverlayText.text.toString().trim()
            if (txt.isNotEmpty()) {
                viewModel.addTextOverlay(txt, selectedTextColor, selectedTextSizeNorm)
                binding.etOverlayText.setText("")
            }
        }

        binding.btnAddText.setOnClickListener { submitText() }
        binding.etOverlayText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitText()
                true
            } else false
        }

        binding.btnDeleteText.setOnClickListener {
            viewModel.removeSelectedTextOverlay()
        }

        binding.sliderTextSize.addOnChangeListener { _, value, fromUser ->
            selectedTextSizeNorm = value / 1000f
            if (fromUser) {
                viewModel.updateSelectedTextStyle(sizeNormalized = selectedTextSizeNorm)
            }
        }
    }

    private fun buildCircularPalette(
        container: LinearLayout,
        store: MutableList<Pair<Int, View>>,
        initialSelected: Int,
        onPicked: (Int) -> Unit
    ) {
        container.removeAllViews()
        store.clear()
        val sizePx = dp(30)
        val marginPx = dp(6)

        colorPalette.forEach { color ->
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginPx
                    marginStart = marginPx / 2
                }
                contentDescription = "Color swatch"
                setOnClickListener {
                    updateSwatchSelection(store, color)
                    onPicked(color)
                }
            }
            store.add(color to dot)
            container.addView(dot)
        }
        updateSwatchSelection(store, initialSelected)
    }

    private fun updateSwatchSelection(store: List<Pair<Int, View>>, selectedColor: Int) {
        store.forEach { entry ->
            val color = entry.first
            val view = entry.second
            val isSelected = color == selectedColor
            val ringColor = if (isSelected) Color.WHITE else Color.argb(95, 255, 255, 255)
            val strokePx = if (isSelected) dp(3) else dp(1)
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(strokePx, ringColor)
            }
            view.scaleX = if (isSelected) 1.16f else 1f
            view.scaleY = if (isSelected) 1.16f else 1f
        }
    }

    private fun setupTabBar() {
        binding.tabEdCrop.setOnClickListener { selectTab(EditorTab.CROP) }
        binding.tabEdAdjust.setOnClickListener { selectTab(EditorTab.ADJUST) }
        binding.tabEdFilters.setOnClickListener { selectTab(EditorTab.FILTERS) }
        binding.tabEdMarkup.setOnClickListener { selectTab(EditorTab.MARKUP) }
        binding.tabEdText.setOnClickListener { selectTab(EditorTab.TEXT) }
        binding.tabEdRedEye.setOnClickListener { selectTab(EditorTab.RED_EYE) }
        selectTab(EditorTab.ADJUST)
    }

    private fun selectTab(tab: EditorTab) {
        activeTab = tab
        binding.panelCrop.visibility = if (tab == EditorTab.CROP) View.VISIBLE else View.GONE
        binding.panelAdjust.visibility = if (tab == EditorTab.ADJUST) View.VISIBLE else View.GONE
        binding.rvFilterPreviews.visibility = if (tab == EditorTab.FILTERS) View.VISIBLE else View.GONE
        binding.panelMarkup.visibility = if (tab == EditorTab.MARKUP) View.VISIBLE else View.GONE
        binding.panelText.visibility = if (tab == EditorTab.TEXT) View.VISIBLE else View.GONE
        binding.panelRedEye.visibility = if (tab == EditorTab.RED_EYE) View.VISIBLE else View.GONE

        viewModel.setCropTabActive(tab == EditorTab.CROP)

        binding.editorCanvasView.interactionMode = when (tab) {
            EditorTab.CROP -> EditorCanvasView.InteractionMode.CROP
            EditorTab.MARKUP -> EditorCanvasView.InteractionMode.MARKUP
            EditorTab.TEXT -> EditorCanvasView.InteractionMode.TEXT
            EditorTab.RED_EYE -> EditorCanvasView.InteractionMode.RED_EYE
            else -> EditorCanvasView.InteractionMode.PREVIEW
        }
    }

    private fun syncAdjustSlider(edit: PhotoEditState) {
        updatingSliders = true
        val currentVal = when (activeAdjust) {
            AdjustParam.BRIGHTNESS -> edit.brightness
            AdjustParam.CONTRAST -> edit.contrast
            AdjustParam.SATURATION -> edit.saturation
            AdjustParam.EXPOSURE -> edit.exposure
            AdjustParam.HIGHLIGHTS -> edit.highlights
            AdjustParam.SHADOWS -> edit.shadows
            AdjustParam.TEMPERATURE -> edit.temperature
            AdjustParam.SHARPNESS -> edit.sharpness
            AdjustParam.BACKGROUND_BLUR -> edit.backgroundBlur
        }
        binding.sliderAdjust.valueFrom = activeAdjust.min
        binding.sliderAdjust.valueTo = activeAdjust.max
        binding.sliderAdjust.value = currentVal.coerceIn(activeAdjust.min, activeAdjust.max)
        binding.tvAdjustVal.text = "${activeAdjust.label}: ${currentVal.roundToInt()}"
        updatingSliders = false
    }

    private fun renderState(state: PhotoEditorUiState) {
        if (state.restoredFromDraft) {
            Toast.makeText(this, "Restored saved edit draft", Toast.LENGTH_SHORT).show()
            viewModel.consumeRestoredDraftNotice()
        }

        binding.edLoading.visibility =
            if (state.isLoading || state.isSaving) View.VISIBLE else View.GONE

        binding.btnEdUndo.isEnabled = state.canUndo
        binding.btnEdUndo.alpha = if (state.canUndo) 1f else 0.35f
        binding.btnEdRedo.isEnabled = state.canRedo
        binding.btnEdRedo.alpha = if (state.canRedo) 1f else 0.35f
        binding.btnEdReset.isEnabled = state.editState.hasChanges
        binding.btnEdReset.alpha = if (state.editState.hasChanges) 1f else 0.35f

        binding.btnEdSaveCopy.isEnabled = !state.isLoading && !state.isSaving
        binding.btnEdSaveCopy.text = if (state.isSaving) "Saving..." else "Save Copy"

        val displayBmp = if (comparingOriginal) state.originalPreview else state.renderedPreview
        binding.editorCanvasView.setBitmap(displayBmp, clearLiveStraighten = !isDraggingStraighten)
        binding.editorCanvasView.setCropRect(state.editState.cropRect)
        binding.editorCanvasView.setTextOverlays(state.editState.textOverlays, state.selectedTextOverlayId)
        binding.tvEdOriginalBadge.visibility = if (comparingOriginal) View.VISIBLE else View.GONE

        // Update filter image+filter thumbnails
        filterAdapter.submit(state.filterThumbnails, state.editState.filterPreset)

        // Sync text delete button visibility
        binding.btnDeleteText.visibility =
            if (state.editState.textOverlays.isNotEmpty()) View.VISIBLE else View.GONE

        // Sync straighten & adjust sliders (do not fight active straighten drag)
        if (!isDraggingStraighten) {
            updatingSliders = true
            binding.sliderStraighten.value = state.editState.straightenDegrees.coerceIn(-45f, 45f)
            binding.tvStraightenVal.text =
                "Straighten ${state.editState.straightenDegrees.roundToInt()}°"
            updatingSliders = false
        }
        syncAdjustSlider(state.editState)

        state.errorMessage?.let { msg ->
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private class FilterPreviewAdapter(
        private val onSelected: (FilterPreset) -> Unit
    ) : RecyclerView.Adapter<FilterPreviewAdapter.VH>() {

        private val presets = FilterPreset.entries
        private var thumbnails: Map<FilterPreset, Bitmap> = emptyMap()
        private var selectedPreset: FilterPreset = FilterPreset.ORIGINAL

        fun submit(thumbs: Map<FilterPreset, Bitmap>, active: FilterPreset) {
            val changed = thumbnails !== thumbs || selectedPreset != active
            thumbnails = thumbs
            selectedPreset = active
            if (changed) notifyDataSetChanged()
        }

        override fun getItemCount(): Int = presets.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemFilterPreviewBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val preset = presets[position]
            val bmp = thumbnails[preset]
            val isSelected = preset == selectedPreset
            if (bmp != null && !bmp.isRecycled) {
                holder.binding.ivFilterThumb.setImageBitmap(bmp)
            }
            holder.binding.tvFilterLabel.text = preset.label
            holder.binding.tvFilterLabel.setTextColor(
                if (isSelected) Color.parseColor("#38BDF8") else Color.WHITE
            )
            holder.binding.cardFilterThumb.strokeWidth =
                if (isSelected) (3 * holder.itemView.resources.displayMetrics.density).toInt() else 0
            holder.binding.cardFilterThumb.strokeColor = Color.parseColor("#38BDF8")
            holder.itemView.setOnClickListener { onSelected(preset) }
        }

        class VH(val binding: ItemFilterPreviewBinding) : RecyclerView.ViewHolder(binding.root)
    }

    companion object {
        private const val EXTRA_IMAGE_URI = "extra_image_uri"
        private const val EXTRA_DISPLAY_NAME = "extra_display_name"

        fun createIntent(context: Context, uri: Uri, displayName: String): Intent =
            Intent(context, PhotoEditorActivity::class.java).apply {
                putExtra(EXTRA_IMAGE_URI, uri.toString())
                putExtra(EXTRA_DISPLAY_NAME, displayName)
            }
    }
}
