package com.example.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.world.ChunkCoord
import com.example.world.LockedDoorPlacement
import com.example.world.blueprint.RouteType
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Coexistent Dual-Scale Sector Map Overlay (Scale A: A1–H8 regional atlas; Scale B: local neighborhood).
 * Uses inline Compose labels so res/values/strings.xml remains byte-identical, and leaves
 * SectorMapOverlay.kt completely untouched.
 */
@Composable
fun DualScaleSectorMapOverlay(
    playerWorldX: Double,
    playerWorldZ: Double,
    playerYawRad: Float,
    discoveredChunks: Set<ChunkCoord>,
    loadedDoors: List<LockedDoorPlacement>,
    lockedDoorStates: Map<String, Boolean>,
    onResetExpedition: () -> Unit,
    onDismiss: () -> Unit
) {
    var scaleMode by remember { mutableStateOf(MapScaleMode.REGIONAL) }
    var selectedSheetId by remember { mutableStateOf<String?>(null) }
    var selectedLandmarkId by remember { mutableStateOf<String?>(null) }
    var highlightedRouteId by remember { mutableStateOf<String?>(null) }
    var localFocusX by remember { mutableStateOf(playerWorldX) }
    var localFocusZ by remember { mutableStateOf(playerWorldZ) }

    val snapshot = remember(
        playerWorldX,
        playerWorldZ,
        playerYawRad,
        discoveredChunks,
        loadedDoors,
        lockedDoorStates,
        highlightedRouteId
    ) {
        DualScaleMapModel.buildSnapshot(
            playerWorldX = playerWorldX,
            playerWorldZ = playerWorldZ,
            playerYawRad = playerYawRad,
            discoveredChunks = discoveredChunks,
            loadedDoors = loadedDoors,
            lockedDoorStates = lockedDoorStates,
            highlightedRouteId = highlightedRouteId
        )
    }

    val activeSheet = selectedSheetId ?: snapshot.currentSheetId
    val selectedSector = remember(snapshot.sectors, activeSheet) {
        snapshot.sectors.firstOrNull { it.sheetId == activeSheet }
    }
    val selectedLandmark = remember(snapshot.landmarks, selectedLandmarkId) {
        snapshot.landmarks.firstOrNull { it.id == selectedLandmarkId }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xD805080B))
            .testTag("dual_scale_map_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.88f)
                .border(1.dp, Color(0xFF2E3B46), RoundedCornerShape(10.dp)),
            shape = RoundedCornerShape(10.dp),
            color = Color(0xF50B1014)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Map,
                            contentDescription = "Sector Map",
                            tint = Color(0xFF83B9D1),
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "ATLAS  •  ${snapshot.currentSheetId}  •  ${DualScaleMapModel.formatLabel(snapshot.currentRegionId)}",
                                color = Color(0xFFE2ECF2),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${snapshot.discoveredChunksCount} / 4096 CHUNKS DISCOVERED",
                                color = Color(0xFF8DA0AD),
                                fontSize = 10.sp
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = {
                                scaleMode = if (scaleMode == MapScaleMode.REGIONAL) MapScaleMode.LOCAL else MapScaleMode.REGIONAL
                                localFocusX = playerWorldX
                                localFocusZ = playerWorldZ
                            },
                            modifier = Modifier.height(48.dp).testTag("map_scale_toggle_button"),
                            border = BorderStroke(1.dp, Color(0xFF476072))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = "Toggle map scale",
                                tint = Color(0xFF83B9D1),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = if (scaleMode == MapScaleMode.REGIONAL) "SCALE B" else "SCALE A",
                                color = Color(0xFFD6E6F2),
                                fontSize = 11.sp
                            )
                        }

                        IconButton(
                            onClick = {
                                localFocusX = playerWorldX
                                localFocusZ = playerWorldZ
                                selectedSheetId = snapshot.currentSheetId
                                selectedLandmarkId = null
                            },
                            modifier = Modifier.testTag("map_recenter_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = "Recenter on player",
                                tint = Color(0xFF7BE0AD)
                            )
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("map_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close map",
                                tint = Color(0xFFD6DEE2)
                            )
                        }
                    }
                }

                // Main map viewport
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color(0xFF070A0D), RoundedCornerShape(6.dp))
                        .border(1.dp, Color(0xFF202B34), RoundedCornerShape(6.dp))
                        .pointerInput(scaleMode, snapshot, localFocusX, localFocusZ) {
                            detectTapGestures { tap ->
                                if (scaleMode == MapScaleMode.REGIONAL) {
                                    val cellW = size.width / 8f
                                    val cellH = size.height / 8f
                                    val col = (tap.x / cellW).toInt().coerceIn(0, 7)
                                    val row = (tap.y / cellH).toInt().coerceIn(0, 7)
                                    val sid = "${('A'.code + col).toChar()}${row + 1}"
                                    selectedSheetId = sid
                                    // Find nearest landmark inside tapped sheet
                                    val hitLm = snapshot.landmarks.minByOrNull { lm ->
                                        val (u, v) = DualScaleMapModel.normalizeWorldToUnit(lm.worldX, lm.worldZ)
                                        hypot(u * size.width - tap.x, v * size.height - tap.y)
                                    }
                                    if (hitLm != null) {
                                        val (u, v) = DualScaleMapModel.normalizeWorldToUnit(hitLm.worldX, hitLm.worldZ)
                                        if (hypot(u * size.width - tap.x, v * size.height - tap.y) < 38f) {
                                            selectedLandmarkId = hitLm.id
                                            highlightedRouteId = hitLm.connectedRouteIds.firstOrNull()
                                        } else {
                                            selectedLandmarkId = null
                                            highlightedRouteId = null
                                        }
                                    }
                                } else {
                                    val halfSpanM = 360.0
                                    val wx = localFocusX + ((tap.x / size.width) - 0.5) * 2.0 * halfSpanM
                                    val wz = localFocusZ + ((tap.y / size.height) - 0.5) * 2.0 * halfSpanM
                                    val hit = snapshot.landmarks.minByOrNull {
                                        hypot(it.worldX - wx, it.worldZ - wz)
                                    }
                                    if (hit != null && hypot(hit.worldX - wx, hit.worldZ - wz) <= 65.0) {
                                        selectedLandmarkId = hit.id
                                        highlightedRouteId = hit.connectedRouteIds.firstOrNull()
                                    } else {
                                        selectedLandmarkId = null
                                    }
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height

                        if (scaleMode == MapScaleMode.REGIONAL) {
                            val cellW = w / 8f
                            val cellH = h / 8f
                            for (sec in snapshot.sectors) {
                                val topLeft = Offset(sec.col * cellW, sec.row * cellH)
                                val baseCol = regionFillColor(sec.dominantRegionId)
                                val alpha = if (sec.isDiscovered) 0.52f else 0.16f
                                drawRect(
                                    color = baseCol.copy(alpha = alpha),
                                    topLeft = topLeft,
                                    size = Size(cellW, cellH)
                                )
                                drawRect(
                                    color = if (sec.sheetId == activeSheet) Color(0xFF83B9D1) else Color(0x286C8190),
                                    topLeft = topLeft,
                                    size = Size(cellW, cellH),
                                    style = Stroke(width = if (sec.sheetId == activeSheet) 2.2f else 1f)
                                )
                            }

                            // Routes
                            for (route in snapshot.routes) {
                                if (route.worldPoints.size < 2) continue
                                val path = Path()
                                route.worldPoints.forEachIndexed { idx, (wx, wz) ->
                                    val (u, v) = DualScaleMapModel.normalizeWorldToUnit(wx, wz)
                                    val pt = Offset(u * w, v * h)
                                    if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                                }
                                val rColor = when {
                                    route.highlighted -> Color(0xFFFFD166)
                                    route.type == RouteType.METRO_MAIN -> Color(0xFF6CE5B1).copy(alpha = 0.85f)
                                    else -> Color(0xFF6E8494).copy(alpha = 0.45f)
                                }
                                drawPath(
                                    path = path,
                                    color = rColor,
                                    style = Stroke(width = if (route.highlighted) 3.5f else if (route.type == RouteType.METRO_MAIN) 2.2f else 1.2f)
                                )
                            }

                            // Landmarks
                            for (lm in snapshot.landmarks) {
                                val (u, v) = DualScaleMapModel.normalizeWorldToUnit(lm.worldX, lm.worldZ)
                                val c = Offset(u * w, v * h)
                                val selected = lm.id == selectedLandmarkId
                                val color = when {
                                    lm.isMajorStation -> Color(0xFF4BE38E)
                                    lm.isDiscovered -> Color(0xFFFFB240)
                                    else -> Color(0xFF7B8E9B)
                                }
                                drawCircle(
                                    color = color.copy(alpha = if (lm.isDiscovered || lm.isMajorStation) 0.95f else 0.45f),
                                    radius = if (selected) 8f else if (lm.isMajorStation) 6f else 4f,
                                    center = c
                                )
                            }

                            // Player arrow
                            val (pu, pv) = DualScaleMapModel.normalizeWorldToUnit(snapshot.playerWorldX, snapshot.playerWorldZ)
                            drawPlayerArrow(Offset(pu * w, pv * h), snapshot.playerYawRad)
                        } else {
                            // Scale B: Local zoomed neighborhood (+/- 360m around focus)
                            val halfSpanM = 360.0
                            fun toScreen(wx: Double, wz: Double): Offset = Offset(
                                (((wx - localFocusX) / (2.0 * halfSpanM)) + 0.5).toFloat() * w,
                                (((wz - localFocusZ) / (2.0 * halfSpanM)) + 0.5).toFloat() * h
                            )

                            // Local 64m chunk grid
                            val minCx = ((localFocusX - halfSpanM) / 64.0).toInt() - 1
                            val maxCx = ((localFocusX + halfSpanM) / 64.0).toInt() + 1
                            val minCz = ((localFocusZ - halfSpanM) / 64.0).toInt() - 1
                            val maxCz = ((localFocusZ + halfSpanM) / 64.0).toInt() + 1
                            for (cx in minCx..maxCx) {
                                val x = toScreen(cx * 64.0, localFocusZ).x
                                drawLine(Color(0x22668090), Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                            }
                            for (cz in minCz..maxCz) {
                                val y = toScreen(localFocusX, cz * 64.0).y
                                drawLine(Color(0x22668090), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                            }

                            // Local routes
                            for (route in snapshot.routes) {
                                if (route.worldPoints.size < 2) continue
                                val path = Path()
                                route.worldPoints.forEachIndexed { idx, (wx, wz) ->
                                    val pt = toScreen(wx, wz)
                                    if (idx == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
                                }
                                drawPath(
                                    path = path,
                                    color = if (route.highlighted) Color(0xFFFFD166) else Color(0xFF6CE5B1).copy(alpha = 0.72f),
                                    style = Stroke(width = if (route.type == RouteType.METRO_MAIN) 3.4f else 1.8f)
                                )
                            }

                            // Vertical links
                            for (vl in snapshot.verticalLinks) {
                                val pt = toScreen(vl.worldX, vl.worldZ)
                                drawCircle(Color(0xFF83B9D1), radius = 6f, center = pt, style = Stroke(width = 2f))
                            }

                            // Doors
                            for (door in snapshot.loadedDoors) {
                                val isLocked = snapshot.lockedDoorStates[door.doorId] ?: door.isLocked
                                val pt = toScreen(door.worldX, door.worldZ)
                                drawCircle(
                                    color = if (isLocked) Color(0xFFFF6B6B) else Color(0xFF4BE38E),
                                    radius = 4f,
                                    center = pt
                                )
                            }

                            // Landmarks
                            for (lm in snapshot.landmarks) {
                                val pt = toScreen(lm.worldX, lm.worldZ)
                                if (pt.x in -20f..(w + 20f) && pt.y in -20f..(h + 20f)) {
                                    drawCircle(
                                        color = if (lm.isMajorStation) Color(0xFF4BE38E) else Color(0xFFFFB240),
                                        radius = if (lm.id == selectedLandmarkId) 10f else 7f,
                                        center = pt
                                    )
                                }
                            }

                            drawPlayerArrow(toScreen(snapshot.playerWorldX, snapshot.playerWorldZ), snapshot.playerYawRad)
                        }
                    }
                }

                // Bottom inspection & action bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val headline = when {
                            selectedLandmark != null -> "${DualScaleMapModel.formatLabel(selectedLandmark.id)}  [${selectedLandmark.sheetId}]"
                            selectedSector != null -> "SECTOR ${selectedSector.sheetId}  •  ${DualScaleMapModel.formatLabel(selectedSector.dominantRegionId)}"
                            else -> "SECTOR $activeSheet"
                        }
                        val sub = when {
                            selectedLandmark != null ->
                                if (selectedLandmark.isMajorStation) "MAJOR METRO STATION  •  ${selectedLandmark.connectedRouteIds.size} ROUTES"
                                else "LANDMARK  •  ${if (selectedLandmark.isDiscovered) "DISCOVERED" else "UNDISCOVERED"}"
                            selectedSector != null ->
                                "${selectedSector.discoveredChunkCount}/64 CHUNKS  •  ${selectedSector.landmarkCount} POIs" +
                                    if (selectedSector.hasMajorStation) "  •  STATION" else ""
                            else -> "TAP ANY SECTOR OR NODE"
                        }
                        Text(headline, color = Color(0xFFE2ECF2), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(sub, color = Color(0xFF8DA0AD), fontSize = 10.sp)
                    }

                    OutlinedButton(
                        onClick = onResetExpedition,
                        modifier = Modifier.height(48.dp).testTag("map_reset_expedition_button"),
                        border = BorderStroke(1.dp, Color(0xFF7D3B42))
                    ) {
                        Text(
                            text = "NEW EXPEDITION",
                            color = Color(0xFFFF8F99),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPlayerArrow(
    pos: Offset,
    yawRad: Float
) {
    // Yaw=0 faces +X in world space
    val fx = cos(yawRad.toDouble()).toFloat()
    val fz = sin(yawRad.toDouble()).toFloat()
    val rx = -fz
    val rz = fx
    val tip = Offset(pos.x + fx * 11f, pos.y + fz * 11f)
    val left = Offset(pos.x - fx * 6f + rx * 6f, pos.y - fz * 6f + rz * 6f)
    val right = Offset(pos.x - fx * 6f - rx * 6f, pos.y - fz * 6f - rz * 6f)
    val p = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(p, color = Color(0xFFFFFFFF))
}

private fun regionFillColor(regionId: String): Color = when (regionId) {
    "CENTRAL_METRO_CORE" -> Color(0xFF4BE38E)
    "INDUSTRIAL_NETWORK" -> Color(0xFFD99A4E)
    "FLOODED_INFRASTRUCTURE" -> Color(0xFF3FA6B8)
    "DEEP_BUNKER" -> Color(0xFFC95A4C)
    "BURIED_CITY" -> Color(0xFFA9A286)
    "ABANDONED_METRO" -> Color(0xFF5D7670)
    else -> Color(0xFF3B4854)
}
