package com.graphium.gallery.ui.state

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.graphium.gallery.GalleryApplication
import com.graphium.gallery.data.editor.PhotoEditDraftStore
import com.graphium.gallery.data.model.CropAspectRatio
import com.graphium.gallery.data.model.CropRectNormalized
import com.graphium.gallery.data.model.FilterPreset
import com.graphium.gallery.data.model.MarkupStroke
import com.graphium.gallery.data.model.PhotoEditState
import com.graphium.gallery.data.model.RedEyePoint
import com.graphium.gallery.data.model.TextOverlay
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PhotoEditorUiState(
    val sourceUri: Uri? = null,
    val displayName: String = "Photo",
    val originalPreview: Bitmap? = null,
    val renderedPreview: Bitmap? = null,
    val filterThumbnails: Map<FilterPreset, Bitmap> = emptyMap(),
    val editState: PhotoEditState = PhotoEditState(),
    val selectedTextOverlayId: Long? = null,
    val isCropTabActive: Boolean = false,
    val restoredFromDraft: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isLoading: Boolean = true,
    val isRendering: Boolean = false,
    val isSaving: Boolean = false,
    val savedUri: Uri? = null,
    val errorMessage: String? = null
)

class PhotoEditorViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as GalleryApplication
    private val engine = app.photoEditorEngine
    private val mediaRepo = app.mediaRepository
    private val draftStore = PhotoEditDraftStore(application)

    private val _uiState = MutableStateFlow(PhotoEditorUiState())
    val uiState: StateFlow<PhotoEditorUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<PhotoEditState>()
    private val redoStack = ArrayDeque<PhotoEditState>()
    private var renderJob: Job? = null

    fun loadImage(uri: Uri, displayName: String) {
        if (_uiState.value.sourceUri == uri && _uiState.value.originalPreview != null) return
        undoStack.clear()
        redoStack.clear()
        _uiState.value = PhotoEditorUiState(sourceUri = uri, displayName = displayName, isLoading = true)
        viewModelScope.launch {
            val bmp = engine.loadEditableBitmap(uri, maxDimension = 1280)
            if (bmp == null) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Unable to decode this image format") }
                return@launch
            }
            val savedDraft = draftStore.loadDraft(uri)
            val initialState = savedDraft ?: PhotoEditState()
            val initialRendered = if (initialState.hasChanges) {
                engine.renderEditedBitmap(bmp, initialState, applyCrop = true)
            } else {
                bmp
            }
            _uiState.update {
                it.copy(
                    originalPreview = bmp,
                    renderedPreview = initialRendered,
                    editState = initialState,
                    selectedTextOverlayId = initialState.textOverlays.lastOrNull()?.id,
                    restoredFromDraft = savedDraft != null && savedDraft.hasChanges,
                    isLoading = false
                )
            }
            // Generate image+filter preview thumbnails asynchronously
            val thumbs = engine.generateFilterThumbnails(bmp)
            _uiState.update { it.copy(filterThumbnails = thumbs) }
        }
    }

    fun consumeRestoredDraftNotice() {
        _uiState.update { it.copy(restoredFromDraft = false) }
    }

    fun setCropTabActive(active: Boolean) {
        if (_uiState.value.isCropTabActive == active) return
        _uiState.update { it.copy(isCropTabActive = active) }
        schedulePreviewRender(_uiState.value.editState, immediate = true)
    }

    private fun commitEdit(recordHistory: Boolean = true, transform: (PhotoEditState) -> PhotoEditState) {
        val current = _uiState.value.editState
        val next = transform(current)
        if (next == current) return
        if (recordHistory) {
            undoStack.addLast(current)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
        }
        _uiState.update {
            it.copy(
                editState = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        schedulePreviewRender(next)
    }

    private fun schedulePreviewRender(state: PhotoEditState, immediate: Boolean = false) {
        val src = _uiState.value.originalPreview ?: return
        val applyCrop = !_uiState.value.isCropTabActive
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            if (!immediate) delay(40L)
            _uiState.update { it.copy(isRendering = true) }
            val rendered = engine.renderEditedBitmap(src, state, applyCrop = applyCrop)
            _uiState.update { it.copy(renderedPreview = rendered, isRendering = false) }
        }
    }

    fun rotate90(clockwise: Boolean = true) = commitEdit {
        val delta = if (clockwise) 90 else -90
        it.copy(rotationDegrees = (it.rotationDegrees + delta + 360) % 360)
    }

    fun setStraighten(degrees: Float, immediateRender: Boolean = true) {
        val current = _uiState.value.editState
        val next = current.copy(straightenDegrees = degrees.coerceIn(-45f, 45f))
        if (next == current) return
        _uiState.update {
            it.copy(
                editState = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        schedulePreviewRender(next, immediate = immediateRender)
    }

    fun pushHistoryCheckpoint(previousState: PhotoEditState) {
        if (previousState != _uiState.value.editState) {
            undoStack.addLast(previousState)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
            _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = false) }
        }
    }

    fun toggleFlipHorizontal() = commitEdit { it.copy(flipHorizontal = !it.flipHorizontal) }
    fun toggleFlipVertical() = commitEdit { it.copy(flipVertical = !it.flipVertical) }

    fun setCropRect(rect: CropRectNormalized, recordHistory: Boolean = true) {
        val current = _uiState.value.editState
        val next = current.copy(cropRect = rect, aspectRatio = CropAspectRatio.FREE)
        if (next == current) return
        if (recordHistory) {
            undoStack.addLast(current)
            if (undoStack.size > 40) undoStack.removeFirst()
            redoStack.clear()
        }
        _uiState.update {
            it.copy(
                editState = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        // Only re-render bitmap when leaving/outside Crop tab; Crop tab animates GPU crop smoothly
        if (!_uiState.value.isCropTabActive) {
            schedulePreviewRender(next, immediate = true)
        }
    }

    fun resetCrop() {
        val current = _uiState.value.editState
        val next = current.copy(cropRect = CropRectNormalized(), aspectRatio = CropAspectRatio.FREE)
        if (next == current) return
        undoStack.addLast(current)
        if (undoStack.size > 40) undoStack.removeFirst()
        redoStack.clear()
        _uiState.update {
            it.copy(
                editState = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false
            )
        }
        if (!_uiState.value.isCropTabActive) {
            schedulePreviewRender(next, immediate = true)
        }
    }

    fun updateAdjustment(
        brightness: Float? = null,
        contrast: Float? = null,
        saturation: Float? = null,
        exposure: Float? = null,
        highlights: Float? = null,
        shadows: Float? = null,
        temperature: Float? = null,
        sharpness: Float? = null,
        backgroundBlur: Float? = null
    ) = commitEdit(recordHistory = false) { s ->
        s.copy(
            brightness = brightness ?: s.brightness,
            contrast = contrast ?: s.contrast,
            saturation = saturation ?: s.saturation,
            exposure = exposure ?: s.exposure,
            highlights = highlights ?: s.highlights,
            shadows = shadows ?: s.shadows,
            temperature = temperature ?: s.temperature,
            sharpness = sharpness ?: s.sharpness,
            backgroundBlur = backgroundBlur ?: s.backgroundBlur
        )
    }

    fun setFilterPreset(preset: FilterPreset) = commitEdit { it.copy(filterPreset = preset) }

    fun addMarkupStroke(stroke: MarkupStroke) = commitEdit {
        it.copy(markupStrokes = it.markupStrokes + stroke)
    }

    fun addRedEyePoint(point: RedEyePoint) = commitEdit {
        it.copy(redEyePoints = it.redEyePoints + point)
    }

    // --- Text Overlays ---
    fun addTextOverlay(text: String, colorArgb: Int, sizeNormalized: Float) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val newId = System.currentTimeMillis()
        commitEdit { state ->
            val offset = (state.textOverlays.size % 5) * 0.05f
            val overlay = TextOverlay(
                id = newId,
                text = trimmed,
                x = 0.5f,
                y = (0.45f + offset).coerceIn(0.15f, 0.85f),
                colorArgb = colorArgb,
                sizeNormalized = sizeNormalized
            )
            state.copy(textOverlays = state.textOverlays + overlay)
        }
        _uiState.update { it.copy(selectedTextOverlayId = newId) }
    }

    fun selectTextOverlay(id: Long?) {
        _uiState.update { it.copy(selectedTextOverlayId = id) }
    }

    fun moveTextOverlay(id: Long, x: Float, y: Float, recordHistory: Boolean = false) {
        commitEdit(recordHistory = recordHistory) { state ->
            state.copy(
                textOverlays = state.textOverlays.map { ov ->
                    if (ov.id == id) ov.copy(x = x.coerceIn(0.05f, 0.95f), y = y.coerceIn(0.05f, 0.95f)) else ov
                }
            )
        }
    }

    fun updateSelectedTextStyle(colorArgb: Int? = null, sizeNormalized: Float? = null) {
        val targetId = _uiState.value.selectedTextOverlayId
            ?: _uiState.value.editState.textOverlays.lastOrNull()?.id
            ?: return
        commitEdit(recordHistory = false) { state ->
            state.copy(
                textOverlays = state.textOverlays.map { ov ->
                    if (ov.id == targetId) {
                        ov.copy(
                            colorArgb = colorArgb ?: ov.colorArgb,
                            sizeNormalized = sizeNormalized ?: ov.sizeNormalized
                        )
                    } else ov
                }
            )
        }
    }

    fun removeSelectedTextOverlay() {
        val targetId = _uiState.value.selectedTextOverlayId
            ?: _uiState.value.editState.textOverlays.lastOrNull()?.id
            ?: return
        commitEdit { state ->
            state.copy(textOverlays = state.textOverlays.filterNot { it.id == targetId })
        }
        _uiState.update { it.copy(selectedTextOverlayId = it.editState.textOverlays.lastOrNull()?.id) }
    }

    // --- Drafts ---
    fun saveDraft() {
        val uri = _uiState.value.sourceUri ?: return
        val state = _uiState.value.editState
        if (state.hasChanges) {
            draftStore.saveDraft(uri, state)
        } else {
            draftStore.clearDraft(uri)
        }
    }

    fun discardDraft() {
        val uri = _uiState.value.sourceUri ?: return
        draftStore.clearDraft(uri)
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_uiState.value.editState)
        _uiState.update {
            it.copy(
                editState = prev,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        schedulePreviewRender(prev, immediate = true)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_uiState.value.editState)
        _uiState.update {
            it.copy(
                editState = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        schedulePreviewRender(next, immediate = true)
    }

    fun resetAll() = commitEdit { PhotoEditState() }

    /**
     * Renders full high-resolution copy and saves it cleanly to MediaStore while preserving original.
     */
    fun saveEditedCopy(onSaved: (Uri) -> Unit) {
        val uri = _uiState.value.sourceUri ?: return
        val state = _uiState.value.editState
        val name = _uiState.value.displayName
        _uiState.update { it.copy(isSaving = true, errorMessage = null) }
        viewModelScope.launch {
            val highRes = engine.loadEditableBitmap(uri, maxDimension = 3072)
            if (highRes == null) {
                _uiState.update { it.copy(isSaving = false, errorMessage = "Failed to load full resolution image") }
                return@launch
            }
            val finalBitmap = engine.renderEditedBitmap(highRes, state, applyCrop = true)
            if (finalBitmap !== highRes) highRes.recycle()
            val saved = mediaRepo.saveBitmapToGallery(finalBitmap, name)
            finalBitmap.recycle()
            if (saved != null) {
                draftStore.clearDraft(uri)
                _uiState.update { it.copy(isSaving = false, savedUri = saved) }
                onSaved(saved)
            } else {
                _uiState.update { it.copy(isSaving = false, errorMessage = "Could not save edited copy") }
            }
        }
    }
}
