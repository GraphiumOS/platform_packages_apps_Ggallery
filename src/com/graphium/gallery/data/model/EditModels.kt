package com.graphium.gallery.data.model

enum class FilterPreset(val label: String) {
    ORIGINAL("Original"),
    VIVID("Vivid"),
    WARM("Golden"),
    COOL("Arctic"),
    NOIR("Noir"),
    CHROME("Chrome"),
    FADE("Fade"),
    CINEMATIC("Cinema"),
    SEPIA("Sepia"),
    PASTEL("Pastel")
}

enum class CropAspectRatio(val label: String, val ratio: Float?) {
    FREE("Free", null),
    SQUARE("1:1", 1f),
    FOUR_THREE("4:3", 4f / 3f),
    THREE_FOUR("3:4", 3f / 4f),
    SIXTEEN_NINE("16:9", 16f / 9f),
    NINE_SIXTEEN("9:16", 9f / 16f)
}

data class CropRectNormalized(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val isFull: Boolean
        get() = left <= 0.005f && top <= 0.005f && right >= 0.995f && bottom >= 0.995f
}

data class NormalizedPoint(val x: Float, val y: Float)

data class MarkupStroke(
    val points: List<NormalizedPoint>,
    val colorArgb: Int,
    val strokeWidthNormalized: Float
)

data class RedEyePoint(
    val x: Float,
    val y: Float,
    val radiusNormalized: Float = 0.03f
)

data class TextOverlay(
    val id: Long,
    val text: String,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val sizeNormalized: Float = 0.065f
)

data class PhotoEditState(
    val rotationDegrees: Int = 0,
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropRect: CropRectNormalized = CropRectNormalized(),
    val aspectRatio: CropAspectRatio = CropAspectRatio.FREE,
    val brightness: Float = 0f,       // -100..100
    val contrast: Float = 0f,         // -100..100
    val saturation: Float = 0f,       // -100..100
    val exposure: Float = 0f,         // -100..100
    val highlights: Float = 0f,       // -100..100
    val shadows: Float = 0f,          // -100..100
    val temperature: Float = 0f,      // -100..100
    val sharpness: Float = 0f,        // 0..100
    val backgroundBlur: Float = 0f,   // 0..100 (radial portrait bokeh)
    val filterPreset: FilterPreset = FilterPreset.ORIGINAL,
    val markupStrokes: List<MarkupStroke> = emptyList(),
    val redEyePoints: List<RedEyePoint> = emptyList(),
    val textOverlays: List<TextOverlay> = emptyList()
) {
    val hasChanges: Boolean
        get() = this != PhotoEditState()
}
