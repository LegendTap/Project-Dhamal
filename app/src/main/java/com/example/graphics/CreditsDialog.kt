package com.example.graphics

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background

/** Central registry for third-party asset attribution required by CC-BY licenses. */
object AssetCredits {
    data class CreditEntry(
        val assetTitle: String,
        val author: String,
        val license: String,
        val sourceUrl: String,
        val modifications: String
    )

    val entries: List<CreditEntry> = listOf(
        CreditEntry(
            assetTitle = "FREE // Subway Station & R46 Subway (test_modular.glb)",
            author = "Alex Murias - Unikosplay (https://sketchfab.com/Xlay3D)",
            license = "CC-BY-4.0 (http://creativecommons.org/licenses/by/4.0/)",
            sourceUrl = "https://sketchfab.com/3d-models/free-subway-station-r46-subway-ae5aadde1c6f48a19b32b309417a669b",
            modifications = "Modified: extracted 5 modular pieces (floor, track bed, tunnel track floor, wall, ceiling) with glTF-Transform v4.5.1 for debug preview."
        ),
        CreditEntry(
            assetTitle = "FREE // Subway Station & R46 Subway (metro_train.glb)",
            author = "Alex Murias - Unikosplay (https://sketchfab.com/Xlay3D)",
            license = "CC-BY-4.0 (http://creativecommons.org/licenses/by/4.0/)",
            sourceUrl = "https://sketchfab.com/3d-models/free-subway-station-r46-subway-ae5aadde1c6f48a19b32b309417a669b",
            modifications = "Modified: extracted 2-car R46 consist; runtime split sliding side doors (32 leaves), opened inter-car gangway and lead -Z cab partition doors, added inter-car gangway bridge, shadow-casting split, and non-blooming emissiveFactor clamps. Preserves original (7) route bullet and 9174 car markings."
        ),
        CreditEntry(
            assetTitle = "FREE // Subway Station & R46 Subway (metro_floor_wall.glb, wall_plain.jpg)",
            author = "Alex Murias - Unikosplay (https://sketchfab.com/Xlay3D)",
            license = "CC-BY-4.0 (http://creativecommons.org/licenses/by/4.0/)",
            sourceUrl = "https://sketchfab.com/3d-models/free-subway-station-r46-subway-ae5aadde1c6f48a19b32b309417a669b",
            modifications = "Modified: extracted resized modular floor/wall pack plus seamless cropped wall_plain.jpg; Central Metro uses PLATFORM_EDGE_FLOOR, PLAIN_FLOOR, WALL_ACCENT, and WALL_PLAIN only (TRACK_BED and CEILING excluded)."
        )
    )
}

@Composable
fun CreditsModal(onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC8050708)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(0.88f)
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                .testTag("credits_modal"),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "ASSET CREDITS",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_credits_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close credits",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                for (entry in AssetCredits.entries) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = entry.assetTitle,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Author: ${entry.author}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "License: ${entry.license}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = entry.modifications,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Source: ${entry.sourceUrl}",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("credits_done_button"),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(text = "CLOSE")
                    }
                }
            }
        }
    }
}
