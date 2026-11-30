package com.scanner.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "scanner_settings")

/** User preferences (quality presets, overlay toggles, export defaults). */
class SettingsDataStore(private val context: Context) {

    enum class QualityPreset(val voxelSize: Float, val gridDim: Int, val label: String) {
        FAST(0.05f, 128, "Fast · 5 cm voxels"),
        BALANCED(0.03f, 160, "Balanced · 3 cm voxels"),
        DETAIL(0.02f, 200, "Detail · 2 cm voxels"),
    }

    data class Settings(
        val quality: QualityPreset = QualityPreset.BALANCED,
        val showRadar: Boolean = true,
        val showHud: Boolean = true,
        val autoKeyframes: Boolean = true,
        val hapticFeedback: Boolean = true,
        val exportGlb: Boolean = true,
        val exportObj: Boolean = false,
        val exportPly: Boolean = false,
        val exportUsdz: Boolean = false,
        val exportSplat: Boolean = false,
        val previewIntervalMs: Int = 2000,
        val themeDark: Boolean = true,
    ) {
        val formatsMask: Int
            get() {
                var mask = 0
                if (exportGlb) mask = mask or 0x1
                if (exportObj) mask = mask or 0x2
                if (exportPly) mask = mask or 0x4
                if (exportUsdz) mask = mask or 0x10
                if (exportSplat) mask = mask or 0x20
                return mask
            }
    }

    private object Keys {
        val quality = stringPreferencesKey("quality")
        val showRadar = booleanPreferencesKey("show_radar")
        val showHud = booleanPreferencesKey("show_hud")
        val autoKeyframes = booleanPreferencesKey("auto_keyframes")
        val haptics = booleanPreferencesKey("haptics")
        val exportGlb = booleanPreferencesKey("export_glb")
        val exportObj = booleanPreferencesKey("export_obj")
        val exportPly = booleanPreferencesKey("export_ply")
        val exportUsdz = booleanPreferencesKey("export_usdz")
        val exportSplat = booleanPreferencesKey("export_splat")
        val previewInterval = intPreferencesKey("preview_interval")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { prefs ->
        Settings(
            quality = prefs[Keys.quality]?.let { name ->
                runCatching { QualityPreset.valueOf(name) }.getOrNull()
            } ?: QualityPreset.BALANCED,
            showRadar = prefs[Keys.showRadar] ?: true,
            showHud = prefs[Keys.showHud] ?: true,
            autoKeyframes = prefs[Keys.autoKeyframes] ?: true,
            hapticFeedback = prefs[Keys.haptics] ?: true,
            exportGlb = prefs[Keys.exportGlb] ?: true,
            exportObj = prefs[Keys.exportObj] ?: false,
            exportPly = prefs[Keys.exportPly] ?: false,
            exportUsdz = prefs[Keys.exportUsdz] ?: false,
            exportSplat = prefs[Keys.exportSplat] ?: false,
            previewIntervalMs = prefs[Keys.previewInterval] ?: 2000,
        )
    }

    suspend fun setQuality(preset: QualityPreset) = context.dataStore.edit {
        it[Keys.quality] = preset.name
    }

    suspend fun setShowRadar(enabled: Boolean) = context.dataStore.edit { it[Keys.showRadar] = enabled }
    suspend fun setShowHud(enabled: Boolean) = context.dataStore.edit { it[Keys.showHud] = enabled }
    suspend fun setAutoKeyframes(enabled: Boolean) =
        context.dataStore.edit { it[Keys.autoKeyframes] = enabled }
    suspend fun setHaptics(enabled: Boolean) = context.dataStore.edit { it[Keys.haptics] = enabled }
    suspend fun setExportGlb(enabled: Boolean) = context.dataStore.edit { it[Keys.exportGlb] = enabled }
    suspend fun setExportObj(enabled: Boolean) = context.dataStore.edit { it[Keys.exportObj] = enabled }
    suspend fun setExportPly(enabled: Boolean) = context.dataStore.edit { it[Keys.exportPly] = enabled }
    suspend fun setExportUsdz(enabled: Boolean) = context.dataStore.edit { it[Keys.exportUsdz] = enabled }
    suspend fun setExportSplat(enabled: Boolean) = context.dataStore.edit { it[Keys.exportSplat] = enabled }
    suspend fun setPreviewInterval(ms: Int) = context.dataStore.edit { it[Keys.previewInterval] = ms }
}
