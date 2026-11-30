package com.scanner.app.ui.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.scanner.app.data.ScanEntity
import com.scanner.app.data.ScanStatus
import com.scanner.app.domain.ExportModelUseCase
import com.scanner.app.ui.components.EmptyState
import com.scanner.app.ui.components.HudChip
import com.scanner.app.ui.components.PillButton
import com.scanner.app.ui.theme.MonoScanPalette
import com.scanner.app.ui.icons.ScanIcons
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Module D: scan gallery. Grid of thumbnails with quick actions
 * (open / share / favourite / rename / delete) and a settings entry point.
 */
@Composable
fun GalleryScreen(
    onOpenScan: (String) -> Unit,
    onStartScan: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: GalleryViewModel = viewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var searchOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<ScanEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ScanEntity?>(null) }

    Column(modifier = Modifier.fillMaxSize().background(MonoScanPalette.Black)) {
        // Header
        Column(modifier = Modifier.statusBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        "SCANNER",
                        color = MonoScanPalette.TextPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = 4.sp,
                    )
                    Text(
                        "${ui.scans.size} scans · ${ExportModelUseCase.humanBytes(ui.totalBytes)}",
                        color = MonoScanPalette.TextSecondary,
                        fontSize = 10.sp,
                        letterSpacing = 1.2.sp,
                    )
                }
                Row {
                    IconButton(onClick = { searchOpen = !searchOpen }) {
                        Icon(Icons.Filled.Search, contentDescription = "Search", tint = MonoScanPalette.TextSecondary)
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(ScanIcons.Tune, contentDescription = "Settings", tint = MonoScanPalette.TextSecondary)
                    }
                }
            }
            if (searchOpen) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ui.query,
                    onValueChange = viewModel::setQuery,
                    placeholder = { Text("Search scans", color = MonoScanPalette.TextDisabled, fontSize = 13.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MonoScanPalette.Neon,
                        unfocusedBorderColor = MonoScanPalette.Stroke,
                        focusedTextColor = MonoScanPalette.TextPrimary,
                        unfocusedTextColor = MonoScanPalette.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip("Newest", ui.sort == GalleryViewModel.Sort.NEWEST) {
                    viewModel.setSort(GalleryViewModel.Sort.NEWEST)
                }
                FilterChip("Largest", ui.sort == GalleryViewModel.Sort.LARGEST) {
                    viewModel.setSort(GalleryViewModel.Sort.LARGEST)
                }
                FilterChip("Favourites", ui.favoritesOnly) { viewModel.toggleFavoritesOnly() }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (ui.loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = MonoScanPalette.Neon,
                        trackColor = MonoScanPalette.Stroke,
                    )
                }
            } else if (ui.scans.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = if (ui.query.isBlank()) "No scans yet" else "No matches",
                        subtitle = if (ui.query.isBlank()) {
                            "Point your phone at a room or object and sweep slowly. " +
                                "Scans appear here the moment finalisation finishes."
                        } else {
                            "Try a different name, or clear the filters."
                        },
                        action = {
                            PillButton(
                                label = "Start scanning",
                                onClick = onStartScan,
                                icon = Icons.Filled.Add,
                                filled = true,
                            )
                        },
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp, top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(ui.scans, key = { it.id }) { scan ->
                        ScanCard(
                            scan = scan,
                            thumbnail = remember(scan.id, scan.updatedAt) {
                                File(File(scan.exportDir).parentFile, "thumbnail.jpg")
                            },
                            onOpen = { onOpenScan(scan.id) },
                            onShare = { viewModel.share(scan) },
                            onFavorite = { viewModel.setFavorite(scan, !scan.favorite) },
                            onRename = { renameTarget = scan },
                            onDelete = { deleteTarget = scan },
                        )
                    }
                }
            }

            // Floating "new scan" button
            PillButton(
                label = "New scan",
                onClick = onStartScan,
                icon = Icons.Filled.Add,
                filled = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 28.dp),
            )
        }
    }

    renameTarget?.let { scan ->
        var name by remember(scan.id) { mutableStateOf(scan.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = MonoScanPalette.Surface,
            title = { Text("Rename scan", color = MonoScanPalette.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MonoScanPalette.Neon,
                        unfocusedBorderColor = MonoScanPalette.Stroke,
                        focusedTextColor = MonoScanPalette.TextPrimary,
                        unfocusedTextColor = MonoScanPalette.TextPrimary,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.rename(scan, name)
                    renameTarget = null
                }) { Text("Save", color = MonoScanPalette.Neon) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = MonoScanPalette.TextSecondary)
                }
            },
        )
    }

    deleteTarget?.let { scan ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = MonoScanPalette.Surface,
            title = { Text("Delete scan?", color = MonoScanPalette.TextPrimary) },
            text = {
                Text(
                    "“${scan.name}” and all of its exported files will be removed. This cannot be undone.",
                    color = MonoScanPalette.TextSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(scan)
                    deleteTarget = null
                }) { Text("Delete", color = MonoScanPalette.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel", color = MonoScanPalette.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label.uppercase(),
        color = if (selected) MonoScanPalette.Black else MonoScanPalette.TextSecondary,
        fontSize = 9.sp,
        letterSpacing = 1.2.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) MonoScanPalette.Neon else MonoScanPalette.Surface)
            .border(1.dp, if (selected) Color.Transparent else MonoScanPalette.Stroke, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun ScanCard(
    scan: ScanEntity,
    thumbnail: File?,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onFavorite: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MonoScanPalette.Surface)
            .border(1.dp, MonoScanPalette.Stroke, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .background(
                    Brush.radialGradient(
                        listOf(MonoScanPalette.SurfaceElevated, MonoScanPalette.Black),
                    ),
                ),
        ) {
            val file = thumbnail?.takeIf { it.exists() && it.length() > 0 }
            if (file != null) {
                AsyncImage(
                    model = file,
                    contentDescription = scan.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = if (scan.status == ScanStatus.READY) "3D" else statusLabel(scan.status),
                    color = MonoScanPalette.TextDisabled,
                    fontSize = 24.sp,
                    letterSpacing = 2.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                HudChip(
                    text = statusLabel(scan.status),
                    color = statusColor(scan.status),
                )
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More", tint = MonoScanPalette.TextPrimary)
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        modifier = Modifier.background(MonoScanPalette.SurfaceElevated),
                    ) {
                        DropdownMenuItem(
                            text = { Text("Share", color = MonoScanPalette.TextPrimary) },
                            leadingIcon = { Icon(Icons.Filled.Share, null, tint = MonoScanPalette.Neon) },
                            onClick = { menuOpen = false; onShare() },
                        )
                        DropdownMenuItem(
                            text = { Text("Rename", color = MonoScanPalette.TextPrimary) },
                            onClick = { menuOpen = false; onRename() },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MonoScanPalette.Danger) },
                            leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MonoScanPalette.Danger) },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }
        }
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    scan.name,
                    color = MonoScanPalette.TextPrimary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onFavorite, modifier = Modifier.size(26.dp)) {
                    Icon(
                        if (scan.favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = "Favourite",
                        tint = if (scan.favorite) MonoScanPalette.Neon else MonoScanPalette.TextDisabled,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = "${dateLabel(scan.createdAt)} · ${ExportModelUseCase.humanBytes(scan.sizeBytes)}",
                color = MonoScanPalette.TextSecondary,
                fontSize = 9.sp,
                letterSpacing = 0.4.sp,
            )
            if (scan.status == ScanStatus.READY) {
                Text(
                    text = "${formatCount(scan.triangleCount)} tris" +
                        (if (scan.coveragePercent > 0f) " · ${scan.coveragePercent.toInt()}%" else ""),
                    color = MonoScanPalette.TextDisabled,
                    fontSize = 9.sp,
                )
            }
        }
    }
}

private fun statusLabel(status: ScanStatus): String = when (status) {
    ScanStatus.SCANNING -> "CAPTURING"
    ScanStatus.FINALIZING -> "PROCESSING"
    ScanStatus.READY -> "READY"
    ScanStatus.FAILED -> "FAILED"
}

private fun statusColor(status: ScanStatus): Color = when (status) {
    ScanStatus.SCANNING -> MonoScanPalette.Danger
    ScanStatus.FINALIZING -> MonoScanPalette.Warning
    ScanStatus.READY -> MonoScanPalette.Success
    ScanStatus.FAILED -> MonoScanPalette.Danger
}

private fun dateLabel(timestamp: Long): String =
    SimpleDateFormat("d MMM · HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun formatCount(value: Int): String = when {
    value >= 1_000_000 -> "%.1fM".format(value / 1_000_000f)
    value >= 1_000 -> "%.0fk".format(value / 1_000f)
    else -> value.toString()
}
