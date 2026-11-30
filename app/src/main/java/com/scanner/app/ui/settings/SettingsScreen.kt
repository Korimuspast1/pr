package com.scanner.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.scanner.app.data.SettingsDataStore
import com.scanner.app.domain.ExportModelUseCase
import com.scanner.app.ui.gallery.GalleryViewModel
import com.scanner.app.ui.theme.MonoScanPalette

/** Settings: quality preset, HUD toggles, export formats, storage usage. */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: GalleryViewModel = viewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MonoScanPalette.Black)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MonoScanPalette.TextPrimary)
            }
            Text(
                "SETTINGS",
                color = MonoScanPalette.TextPrimary,
                fontSize = 13.sp,
                letterSpacing = 3.sp,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            SectionTitle("SCAN QUALITY")
            SettingsDataStore.QualityPreset.entries.forEach { preset ->
                RowItem(
                    title = preset.label,
                    subtitle = "%.0f cm voxels · grid %d³".format(
                        preset.voxelSize * 100f, minOf(preset.gridDim * 2, 256),
                    ),
                    selected = settings.quality == preset,
                    onClick = { viewModel.setQuality(preset) },
                )
            }

            SectionTitle("HUD")
            ToggleRow("Radar depth overlay", settings.showRadar, viewModel::setShowRadar)
            ToggleRow("HUD stats & coverage", settings.showHud, viewModel::setShowHud)

            SectionTitle("EXPORT FORMATS")
            ToggleRow("GLB (PBR model)", settings.exportGlb, viewModel::setExportGlb)
            ToggleRow("OBJ + MTL (zip)", settings.exportObj, viewModel::setExportObj)
            ToggleRow("PLY point cloud", settings.exportPly, viewModel::setExportPly)

            SectionTitle("STORAGE")
            InfoRow("Scans", "${ui.scans.size}")
            InfoRow("Used by scans", ExportModelUseCase.humanBytes(ui.totalBytes))
            InfoRow("Preview interval", "${settings.previewIntervalMs} ms")

            SectionTitle("ABOUT")
            InfoRow("Scanner", "Native TSDF + Surface Nets")
            InfoRow("Rendering", "OpenGL ES 3.0 · ARCore Depth API")
            InfoRow("Meshing", "Voxel-hash TSDF, marching-cubes-class extraction")
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = MonoScanPalette.TextSecondary,
        fontSize = 9.sp,
        letterSpacing = 2.sp,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun RowItem(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) MonoScanPalette.NeonSoft else MonoScanPalette.Surface)
            .border(
                1.dp,
                if (selected) MonoScanPalette.Neon.copy(alpha = 0.6f) else MonoScanPalette.Stroke,
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MonoScanPalette.TextPrimary, fontSize = 13.sp)
            Text(subtitle, color = MonoScanPalette.TextSecondary, fontSize = 10.sp)
        }
        if (selected) {
            Text("●", color = MonoScanPalette.Neon, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MonoScanPalette.Surface)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MonoScanPalette.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MonoScanPalette.Black,
                checkedTrackColor = MonoScanPalette.Neon,
                uncheckedThumbColor = MonoScanPalette.TextSecondary,
                uncheckedTrackColor = MonoScanPalette.SurfaceElevated,
                uncheckedBorderColor = MonoScanPalette.Stroke,
            ),
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MonoScanPalette.Surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = MonoScanPalette.TextSecondary, fontSize = 12.sp)
        Text(value, color = MonoScanPalette.TextPrimary, fontSize = 12.sp)
    }
}
