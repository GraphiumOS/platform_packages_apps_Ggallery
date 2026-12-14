package com.graphium.gallery.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.graphium.gallery.data.model.ExifRemovalMode
import com.graphium.gallery.data.model.ExifScheduleInterval
import com.graphium.gallery.data.model.GalleryPreferences
import com.graphium.gallery.data.model.LayoutMode
import com.graphium.gallery.data.model.ThemeMode
import com.graphium.gallery.data.model.TimelineGroupBy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.galleryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "graphium_gallery_prefs"
)

class GalleryPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val GRID_COLUMNS = intPreferencesKey("grid_columns")
        val LAYOUT_MODE = stringPreferencesKey("layout_mode")
        val GROUP_BY = stringPreferencesKey("group_by")
        val SHOW_HIDDEN = booleanPreferencesKey("show_hidden")
        val ON_DEVICE_AI = booleanPreferencesKey("on_device_ai")
        val FACE_GROUPING = booleanPreferencesKey("face_grouping")
        val EXIF_REMOVAL_MODE = stringPreferencesKey("exif_removal_mode")
        val EXIF_SCHEDULE_INTERVAL = stringPreferencesKey("exif_schedule_interval")
        val LAST_EXIF_CLEANUP_MS = longPreferencesKey("last_exif_cleanup_ms")
    }

    val preferencesFlow: Flow<GalleryPreferences> = context.galleryDataStore.data.map { prefs ->
        GalleryPreferences(
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.AMOLED,
            useDynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            gridColumns = (prefs[Keys.GRID_COLUMNS] ?: 4).coerceIn(2, 6),
            layoutMode = prefs[Keys.LAYOUT_MODE]?.let { runCatching { LayoutMode.valueOf(it) }.getOrNull() }
                ?: LayoutMode.GRID,
            groupBy = prefs[Keys.GROUP_BY]?.let { runCatching { TimelineGroupBy.valueOf(it) }.getOrNull() }
                ?: TimelineGroupBy.DAY,
            showHiddenAlbums = prefs[Keys.SHOW_HIDDEN] ?: false,
            onDeviceAiEnabled = prefs[Keys.ON_DEVICE_AI] ?: true,
            faceGroupingEnabled = prefs[Keys.FACE_GROUPING] ?: true,
            exifRemovalMode = prefs[Keys.EXIF_REMOVAL_MODE]
                ?.let { runCatching { ExifRemovalMode.valueOf(it) }.getOrNull() }
                ?: ExifRemovalMode.MANUAL,
            exifScheduleInterval = prefs[Keys.EXIF_SCHEDULE_INTERVAL]
                ?.let { runCatching { ExifScheduleInterval.valueOf(it) }.getOrNull() }
                ?: ExifScheduleInterval.DAILY,
            lastExifCleanupMs = prefs[Keys.LAST_EXIF_CLEANUP_MS] ?: 0L
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.galleryDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.galleryDataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setGridColumns(columns: Int) {
        context.galleryDataStore.edit { it[Keys.GRID_COLUMNS] = columns.coerceIn(2, 6) }
    }

    suspend fun setLayoutMode(mode: LayoutMode) {
        context.galleryDataStore.edit { it[Keys.LAYOUT_MODE] = mode.name }
    }

    suspend fun setGroupBy(groupBy: TimelineGroupBy) {
        context.galleryDataStore.edit { it[Keys.GROUP_BY] = groupBy.name }
    }

    suspend fun setShowHiddenAlbums(show: Boolean) {
        context.galleryDataStore.edit { it[Keys.SHOW_HIDDEN] = show }
    }

    suspend fun setOnDeviceAiEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { it[Keys.ON_DEVICE_AI] = enabled }
    }

    suspend fun setFaceGroupingEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { it[Keys.FACE_GROUPING] = enabled }
    }

    suspend fun setExifRemovalMode(mode: ExifRemovalMode) {
        context.galleryDataStore.edit { it[Keys.EXIF_REMOVAL_MODE] = mode.name }
    }

    suspend fun setExifScheduleInterval(interval: ExifScheduleInterval) {
        context.galleryDataStore.edit { it[Keys.EXIF_SCHEDULE_INTERVAL] = interval.name }
    }

    suspend fun setLastExifCleanupMs(timestampMs: Long) {
        context.galleryDataStore.edit { it[Keys.LAST_EXIF_CLEANUP_MS] = timestampMs }
    }
}
