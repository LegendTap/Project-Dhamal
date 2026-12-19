package com.example.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.world.ChunkLayoutGenerator
import com.example.world.DistrictType
import com.example.world.LockedDoorPlacement
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun SectorMapModal(
    worldSeed: Long,
    sectorNumber: Int,
    bestSector: Int,
    totalRestoredCareer: Int,
    totalExtractions: Int,
    totalDeaths: Int,
    playerWorldX: Double,
    playerWorldZ: Double,
    playerYawRad: Float,
    breakers: List<BreakerObjective>,
    discoveredChunks: Set<String>,
    loadedDoors: List<LockedDoorPlacement>,
    lockedDoorStates: Map<String, Boolean>,
    stalkerWorldX: Double,
    stalkerWorldZ: Double,
    stalkerBlipVisible: Boolean,
    stalkerState: StalkerState,
    elapsedTime: Float,
    getDistrictAtChunk: (Int, Int) -> DistrictType,
    onResetExpedition: () -> Unit,
    onDismiss: () -> Unit
) {
    var confirmReset by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xCC06090C))
            .padding(horizontal = 24.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xF00B0F14),
            border = BorderStroke(1.dp, Color(0xFF2D3C48)),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .testTag("sector_map_modal")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "LIVE SECTOR MAP  •  SECTOR #$sectorNumber",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "SEED 0x${java.lang.Long.toHexString(worldSeed).uppercase().take(8)}  |  EXPLORED: ${discoveredChunks.size} CHUNKS",
                            color = Color(0xFF9FB2BD),
                            fontSize = 10.sp
                        )
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFF151C24),
                        border = BorderStroke(1.dp, Color(0xFF334350)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("sector_map_close_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close map", tint = Color(0xFFD6DEE2), modifier = Modifier.size(16.dp))
                            Text("CLOSE", color = Color(0xFFD6DEE2), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Interactive tactical map canvas covering [-160m..+240m] X and [-160m..+160m] Z
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1.45f)
                            .fillMaxSize()
                            .background(Color(0xFF070A0D), RoundedCornerShape(8.dp))
                            .border(1.dp, Color(0xFF23303B), RoundedCornerShape(8.dp))
                            .padding(6.dp)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val minWorldX = -86.0
                            val maxWorldX = 234.0
                            val minWorldZ = -160.0
                            val maxWorldZ = 160.0
                            val spanX = maxWorldX - minWorldX
                            val spanZ = maxWorldZ - minWorldZ

                            fun toScreen(wx: Double, wz: Double): Offset = Offset(
                                x = ((wx - minWorldX) / spanX * size.width).toFloat(),
                                y = ((wz - minWorldZ) / spanZ * size.height).toFloat()
                            )

                            // Draw discovered vs faint undiscovered 64m chunks
                            for (cx in -2..2) {
                                for (cz in -2..2) {
                                    val ox = ChunkLayoutGenerator.TUNNEL_ORIGIN_X + cx * ChunkLayoutGenerator.CHUNK_SIZE
                                    val oz = ChunkLayoutGenerator.TUNNEL_ORIGIN_Z + cz * ChunkLayoutGenerator.CHUNK_SIZE
                                    val topLeft = toScreen(ox, oz)
                                    val bottomRight = toScreen(
                                        ox + ChunkLayoutGenerator.CHUNK_SIZE,
                                        oz + ChunkLayoutGenerator.CHUNK_SIZE
                                    )
                                    val w = bottomRight.x - topLeft.x
                                    val h = bottomRight.y - topLeft.y
                                    val discovered = "${cx},${cz}" in discoveredChunks
                                    val district = getDistrictAtChunk(cx, cz)
                                    val baseTint = when (district) {
                                        DistrictType.ABANDONED_METRO -> Color(0xFF3E4C52)
                                        DistrictType.FLOODED_MAINTENANCE -> Color(0xFF1F5864)
                                        DistrictType.DEEP_BUNKER -> Color(0xFF5D3428)
                                    }
                                    drawRect(
                                        color = baseTint.copy(alpha = if (discovered) 0.50f else 0.12f),
                                        topLeft = topLeft,
                                        size = Size(w, h)
                                    )
                                    drawRect(
                                        color = Color(0xFF283742),
                                        topLeft = topLeft,
                                        size = Size(w, h),
                                        style = Stroke(width = 1f)
                                    )
                                }
                            }

                            // Central Metro Station + Train HQ sanctuary rectangle
                            val stTL = toScreen(-12.6, -36.2)
                            val stBR = toScreen(42.6, 36.2)
                            drawRect(
                                color = Color(0xFF26333D),
                                topLeft = stTL,
                                size = Size(stBR.x - stTL.x, stBR.y - stTL.y)
                            )
                            drawRect(
                                color = Color(0xFFE59838),
                                topLeft = stTL,
                                size = Size(stBR.x - stTL.x, stBR.y - stTL.y),
                                style = Stroke(width = 1.6f)
                            )

                            // Train HQ silhouette strip
                            val trTL = toScreen(-6.2, -19.7)
                            val trBR = toScreen(-1.6, 19.7)
                            drawRect(
                                color = Color(0xFF83B9D1),
                                topLeft = trTL,
                                size = Size(trBR.x - trTL.x, trBR.y - trTL.y)
                            )

                            // East & North portal indicators
                            val eastPortal = toScreen(42.6, 8.0)
                            drawCircle(Color(0xFFE59838), radius = 4f, center = eastPortal)
                            val northPortal = toScreen(16.0, -36.2)
                            drawCircle(Color(0xFFE59838), radius = 4f, center = northPortal)

                            // Loaded blast doors
                            for (door in loadedDoors) {
                                val p = toScreen(door.worldX, door.worldZ)
                                val locked = lockedDoorStates[door.doorId] ?: door.isLocked
                                drawRect(
                                    color = if (locked) Color(0xFFD9383A) else Color(0xFF56D496),
                                    topLeft = Offset(p.x - 3f, p.y - 3f),
                                    size = Size(6f, 6f)
                                )
                            }

                            // 3 Breaker Beacons
                            val pulse = 0.5f + 0.5f * sin(elapsedTime * 5f)
                            for (brk in breakers) {
                                val p = toScreen(brk.worldX, brk.worldZ)
                                val col = if (brk.restored) Color(0xFF4BE38E) else Color(0xFFFFB240)
                                if (!brk.restored) {
                                    drawCircle(
                                        color = col.copy(alpha = 0.25f + pulse * 0.28f),
                                        radius = 6f + pulse * 6f,
                                        center = p
                                    )
                                }
                                drawCircle(color = col, radius = 4.5f, center = p)
                            }

                            // Stalker motion-tracker echo
                            if (stalkerBlipVisible) {
                                val sp = toScreen(stalkerWorldX, stalkerWorldZ)
                                val ringAlpha = if (stalkerState == StalkerState.CHASE) 0.72f else 0.36f
                                drawCircle(
                                    color = Color(0xFFFF3848).copy(alpha = ringAlpha * (0.4f + pulse * 0.6f)),
                                    radius = 9f + pulse * 9f,
                                    center = sp
                                )
                                drawCircle(color = Color(0xFFFF3848), radius = 4.2f, center = sp)
                            }

                            // Player directional arrow
                            val pp = toScreen(playerWorldX, playerWorldZ)
                            val fx = cos(playerYawRad)
                            val fz = sin(playerYawRad)
                            val rx = -fz
                            val rz = fx
                            val arrow = Path().apply {
                                moveTo(pp.x + fx * 9f, pp.y + fz * 9f)
                                lineTo(pp.x - fx * 6f + rx * 5f, pp.y - fz * 6f + rz * 5f)
                                lineTo(pp.x - fx * 6f - rx * 5f, pp.y - fz * 6f - rz * 5f)
                                close()
                            }
                            drawPath(arrow, color = Color.White)
                        }
                    }

                    // Legend & Persistent Career Stats Column
                    Column(
                        modifier = Modifier
                            .weight(0.95f)
                            .fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("LEGEND", color = Color(0xFF9FB2BD), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            LegendRow(Color(0xFF83B9D1), "Train HQ (Safe Sanctuary)")
                            LegendRow(Color(0xFFFFB240), "Breaker Offline")
                            LegendRow(Color(0xFF4BE38E), "Breaker Online / Open Door")
                            LegendRow(Color(0xFFD9383A), "Locked Blast Door")
                            LegendRow(Color(0xFFFF3848), "Motion Echo (Stalker)")
                            Spacer(modifier = Modifier.height(2.dp))
                            Text("DISTRICTS", color = Color(0xFF9FB2BD), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            LegendRow(Color(0xFF3E4C52), "Abandoned Metro")
                            LegendRow(Color(0xFF1F5864), "Flooded Maintenance")
                            LegendRow(Color(0xFF5D3428), "Deep Bunker")
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF11171D), RoundedCornerShape(6.dp))
                                .border(1.dp, Color(0xFF26333F), RoundedCornerShape(6.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "BEST SECTOR #$bestSector  •  EXTRACTED: $totalExtractions",
                                color = Color(0xFF7BE0AD),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "CAREER BREAKERS: $totalRestoredCareer  •  MIA: $totalDeaths",
                                color = Color(0xFFC5D1D8),
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                // Bottom footer with Reset Expedition control
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (breakers.all { it.restored }) {
                            "ALL BREAKERS RESTORED — RETURN TO CAR 1 CONSOLE"
                        } else {
                            "RESTORE ${breakers.count { !it.restored }} REMAINING BREAKERS TO POWER EXTRACTION"
                        },
                        color = if (breakers.all { it.restored }) Color(0xFF4BE38E) else Color(0xFFFFB240),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Surface(
                        onClick = {
                            if (confirmReset) {
                                confirmReset = false
                                onResetExpedition()
                            } else {
                                confirmReset = true
                            }
                        },
                        shape = RoundedCornerShape(6.dp),
                        color = if (confirmReset) Color(0x44D9383A) else Color(0xFF171E26),
                        border = BorderStroke(1.dp, if (confirmReset) Color(0xFFD9383A) else Color(0xFF334350)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("reset_expedition_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reset expedition", tint = Color(0xFFFFB2B2), modifier = Modifier.size(16.dp))
                            Text(
                                text = if (confirmReset) "TAP AGAIN TO RESET" else "RESET SAVE",
                                color = Color(0xFFFFB2B2),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendRow(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Text(text = label, color = Color(0xFFD6DEE2), fontSize = 10.sp)
    }
}

@Composable
fun OutcomeOverlay(
    phase: SessionPhase,
    sectorNumber: Int,
    bestSector: Int,
    breakersRestored: Int,
    breakersTotal: Int,
    elapsedSeconds: Float,
    totalDeaths: Int,
    totalExtractions: Int,
    onPrimaryAction: () -> Unit
) {
    val isVictory = phase == SessionPhase.SECTOR_CLEARED
    val accent = if (isVictory) Color(0xFF4BE38E) else Color(0xFFD9383A)
    val title = if (isVictory) "SECTOR #$sectorNumber CLEARED" else "SIGNAL LOST"
    val subtitle = if (isVictory) {
        "TRAIN HQ POWER RESTORED • TRANSITING DEEPER INTO THE NETWORK"
    } else {
        "BODYCAM LINK TERMINATED • ENTITY CONTACT IN SECTOR #$sectorNumber"
    }
    val cta = if (isVictory) "ENTER SECTOR #${sectorNumber + 1}" else "REDEPLOY TO TRAIN HQ"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xD805070A)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xF50B0F14),
            border = BorderStroke(1.5.dp, accent),
            modifier = Modifier
                .width(420.dp)
                .testTag(if (isVictory) "sector_cleared_overlay" else "signal_lost_overlay")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = title,
                    color = accent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = subtitle,
                    color = Color(0xFFC8D4DB),
                    fontSize = 11.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF10151C), RoundedCornerShape(6.dp))
                        .padding(vertical = 10.dp, horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    StatCell("BREAKERS", "$breakersRestored/$breakersTotal")
                    StatCell("TIME", "${elapsedSeconds.toInt()}s")
                    StatCell("BEST", "#$bestSector")
                    StatCell(if (isVictory) "EXTRACTS" else "MIA", "${if (isVictory) totalExtractions else totalDeaths}")
                }
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    onClick = onPrimaryAction,
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.24f),
                    border = BorderStroke(1.dp, accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("outcome_primary_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(text = cta, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, color = Color(0xFF8EA1AE), fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        Text(text = value, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}
