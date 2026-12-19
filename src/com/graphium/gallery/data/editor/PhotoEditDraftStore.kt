package com.graphium.gallery.data.editor

import android.content.Context
import android.net.Uri
import com.graphium.gallery.data.model.CropAspectRatio
import com.graphium.gallery.data.model.CropRectNormalized
import com.graphium.gallery.data.model.FilterPreset
import com.graphium.gallery.data.model.MarkupStroke
import com.graphium.gallery.data.model.NormalizedPoint
import com.graphium.gallery.data.model.PhotoEditState
import com.graphium.gallery.data.model.RedEyePoint
import com.graphium.gallery.data.model.TextOverlay
import org.json.JSONArray
import org.json.JSONObject

/**
 * 100% offline local draft store persisting non-destructive PhotoEditState snapshots
 * keyed by media URI so users can save drafts on back-press and resume later.
 */
class PhotoEditDraftStore(context: Context) {

    private val prefs = context.getSharedPreferences("graphium_photo_edit_drafts", Context.MODE_PRIVATE)

    fun saveDraft(uri: Uri, state: PhotoEditState) {
        val json = serializeState(state)
        prefs.edit().putString(keyFor(uri), json.toString()).apply()
    }

    fun loadDraft(uri: Uri): PhotoEditState? {
        val raw = prefs.getString(keyFor(uri), null) ?: return null
        return runCatching { deserializeState(JSONObject(raw)) }.getOrNull()
    }

    fun clearDraft(uri: Uri) {
        prefs.edit().remove(keyFor(uri)).apply()
    }

    private fun keyFor(uri: Uri): String = "draft_${uri}"

    companion object {
        fun serializeState(state: PhotoEditState): JSONObject = JSONObject().apply {
            put("rotationDegrees", state.rotationDegrees)
            put("straightenDegrees", state.straightenDegrees.toDouble())
            put("flipHorizontal", state.flipHorizontal)
            put("flipVertical", state.flipVertical)
            put("cropLeft", state.cropRect.left.toDouble())
            put("cropTop", state.cropRect.top.toDouble())
            put("cropRight", state.cropRect.right.toDouble())
            put("cropBottom", state.cropRect.bottom.toDouble())
            put("aspectRatio", state.aspectRatio.name)
            put("brightness", state.brightness.toDouble())
            put("contrast", state.contrast.toDouble())
            put("saturation", state.saturation.toDouble())
            put("exposure", state.exposure.toDouble())
            put("highlights", state.highlights.toDouble())
            put("shadows", state.shadows.toDouble())
            put("temperature", state.temperature.toDouble())
            put("sharpness", state.sharpness.toDouble())
            put("backgroundBlur", state.backgroundBlur.toDouble())
            put("filterPreset", state.filterPreset.name)

            val strokesArr = JSONArray()
            state.markupStrokes.forEach { stroke ->
                val pts = JSONArray()
                stroke.points.forEach { pt ->
                    pts.put(JSONObject().put("x", pt.x.toDouble()).put("y", pt.y.toDouble()))
                }
                strokesArr.put(
                    JSONObject()
                        .put("color", stroke.colorArgb)
                        .put("width", stroke.strokeWidthNormalized.toDouble())
                        .put("points", pts)
                )
            }
            put("markupStrokes", strokesArr)

            val redEyesArr = JSONArray()
            state.redEyePoints.forEach { pt ->
                redEyesArr.put(
                    JSONObject()
                        .put("x", pt.x.toDouble())
                        .put("y", pt.y.toDouble())
                        .put("r", pt.radiusNormalized.toDouble())
                )
            }
            put("redEyePoints", redEyesArr)

            val textsArr = JSONArray()
            state.textOverlays.forEach { ov ->
                textsArr.put(
                    JSONObject()
                        .put("id", ov.id)
                        .put("text", ov.text)
                        .put("x", ov.x.toDouble())
                        .put("y", ov.y.toDouble())
                        .put("color", ov.colorArgb)
                        .put("size", ov.sizeNormalized.toDouble())
                )
            }
            put("textOverlays", textsArr)
        }

        fun deserializeState(obj: JSONObject): PhotoEditState {
            val strokes = mutableListOf<MarkupStroke>()
            val strokesArr = obj.optJSONArray("markupStrokes")
            if (strokesArr != null) {
                for (i in 0 until strokesArr.length()) {
                    val sObj = strokesArr.getJSONObject(i)
                    val ptsArr = sObj.optJSONArray("points") ?: continue
                    val pts = mutableListOf<NormalizedPoint>()
                    for (j in 0 until ptsArr.length()) {
                        val p = ptsArr.getJSONObject(j)
                        pts.add(NormalizedPoint(p.getDouble("x").toFloat(), p.getDouble("y").toFloat()))
                    }
                    strokes.add(
                        MarkupStroke(
                            points = pts,
                            colorArgb = sObj.getInt("color"),
                            strokeWidthNormalized = sObj.getDouble("width").toFloat()
                        )
                    )
                }
            }

            val redEyes = mutableListOf<RedEyePoint>()
            val redArr = obj.optJSONArray("redEyePoints")
            if (redArr != null) {
                for (i in 0 until redArr.length()) {
                    val rObj = redArr.getJSONObject(i)
                    redEyes.add(
                        RedEyePoint(
                            x = rObj.getDouble("x").toFloat(),
                            y = rObj.getDouble("y").toFloat(),
                            radiusNormalized = rObj.optDouble("r", 0.03).toFloat()
                        )
                    )
                }
            }

            val texts = mutableListOf<TextOverlay>()
            val textArr = obj.optJSONArray("textOverlays")
            if (textArr != null) {
                for (i in 0 until textArr.length()) {
                    val tObj = textArr.getJSONObject(i)
                    texts.add(
                        TextOverlay(
                            id = tObj.optLong("id", i.toLong() + 1L),
                            text = tObj.getString("text"),
                            x = tObj.optDouble("x", 0.5).toFloat(),
                            y = tObj.optDouble("y", 0.5).toFloat(),
                            colorArgb = tObj.optInt("color", 0xFFFFFFFF.toInt()),
                            sizeNormalized = tObj.optDouble("size", 0.065).toFloat()
                        )
                    )
                }
            }

            return PhotoEditState(
                rotationDegrees = obj.optInt("rotationDegrees", 0),
                straightenDegrees = obj.optDouble("straightenDegrees", 0.0).toFloat(),
                flipHorizontal = obj.optBoolean("flipHorizontal", false),
                flipVertical = obj.optBoolean("flipVertical", false),
                cropRect = CropRectNormalized(
                    left = obj.optDouble("cropLeft", 0.0).toFloat(),
                    top = obj.optDouble("cropTop", 0.0).toFloat(),
                    right = obj.optDouble("cropRight", 1.0).toFloat(),
                    bottom = obj.optDouble("cropBottom", 1.0).toFloat()
                ),
                aspectRatio = runCatching {
                    CropAspectRatio.valueOf(obj.optString("aspectRatio", CropAspectRatio.FREE.name))
                }.getOrDefault(CropAspectRatio.FREE),
                brightness = obj.optDouble("brightness", 0.0).toFloat(),
                contrast = obj.optDouble("contrast", 0.0).toFloat(),
                saturation = obj.optDouble("saturation", 0.0).toFloat(),
                exposure = obj.optDouble("exposure", 0.0).toFloat(),
                highlights = obj.optDouble("highlights", 0.0).toFloat(),
                shadows = obj.optDouble("shadows", 0.0).toFloat(),
                temperature = obj.optDouble("temperature", 0.0).toFloat(),
                sharpness = obj.optDouble("sharpness", 0.0).toFloat(),
                backgroundBlur = obj.optDouble("backgroundBlur", 0.0).toFloat(),
                filterPreset = runCatching {
                    FilterPreset.valueOf(obj.optString("filterPreset", FilterPreset.ORIGINAL.name))
                }.getOrDefault(FilterPreset.ORIGINAL),
                markupStrokes = strokes,
                redEyePoints = redEyes,
                textOverlays = texts
            )
        }
    }
}
