package com.example.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/**
 * Minimalist transit destination selector sheet backed strictly by [DualScaleMapModel]
 * and authoritative [RouteGraph] METRO_MAIN connectivity. Uses inline Compose labels
 * so res/values/strings.xml stays untouched.
 */
@Composable
fun TransitSelectorSheet(
    currentStationId: String,
    isTransitActive: Boolean,
    onSelectDestination: (String) -> Boolean,
    onDismiss: () -> Unit
) {
    var inFlight by remember { mutableStateOf(false) }
    var statusFeedback by remember { mutableStateOf<String?>(null) }

    val destinations = remember(currentStationId, isTransitActive, inFlight) {
        DualScaleMapModel.buildTransitDestinations(
            currentStationId = currentStationId,
            isTransitActive = isTransitActive,
            inFlightRequest = inFlight
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC805070A))
            .testTag("transit_selector_sheet"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth(0.90f)
                .border(1.dp, Color(0xFF334350), RoundedCornerShape(10.dp)),
            shape = RoundedCornerShape(10.dp),
            color = Color(0xF50B1014)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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
                            imageVector = Icons.Default.Train,
                            contentDescription = "Transit Dispatch",
                            tint = Color(0xFF4BE38E)
                        )
                        Column {
                            Text(
                                text = "METRO MAIN DISPATCH",
                                color = Color(0xFFE4EEF5),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "AT ${DualScaleMapModel.formatLabel(currentStationId)}",
                                color = Color(0xFF8DA0AD),
                                fontSize = 10.sp
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("transit_selector_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close transit selector",
                            tint = Color(0xFFD6DEE2)
                        )
                    }
                }

                statusFeedback?.let { msg ->
                    Text(
                        text = msg,
                        color = Color(0xFFFFB240),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0x28FFB240), RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(destinations, key = { it.stationId }) { dest ->
                        val accent = when (dest.eligibility) {
                            TransitEligibility.AVAILABLE -> Color(0xFF4BE38E)
                            TransitEligibility.CURRENT -> Color(0xFF83B9D1)
                            TransitEligibility.LOCKED,
                            TransitEligibility.DISCONNECTED -> Color(0xFFFF6B6B)
                            TransitEligibility.MID_TRANSIT,
                            TransitEligibility.DUPLICATE_REJECTED -> Color(0xFFFFB240)
                        }
                        val distText = dest.routeDistanceM?.let {
                            String.format(Locale.US, "%.2f km", it / 1000.0)
                        } ?: "--"

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF10171D), RoundedCornerShape(8.dp))
                                .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = dest.displayName,
                                    color = Color(0xFFE2ECF2),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${dest.sheetId}  •  ${DualScaleMapModel.formatLabel(dest.regionId)}  •  $distText",
                                    color = Color(0xFF8DA0AD),
                                    fontSize = 10.sp
                                )
                            }

                            if (dest.canDepart) {
                                Button(
                                    onClick = {
                                        if (inFlight || isTransitActive) {
                                            statusFeedback = "Transit request rejected: already active"
                                            return@Button
                                        }
                                        inFlight = true
                                        val started = onSelectDestination(dest.stationId)
                                        if (started) {
                                            onDismiss()
                                        } else {
                                            inFlight = false
                                            statusFeedback = "Departure rejected: board train cab console first"
                                        }
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("transit_dest_${dest.stationId.lowercase(Locale.ROOT)}"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFF1D4F39),
                                        contentColor = Color(0xFF7BE0AD)
                                    ),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(text = "DEPART", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = {
                                        statusFeedback = "${dest.displayName}: ${dest.reasonLabel}"
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("transit_dest_${dest.stationId.lowercase(Locale.ROOT)}"),
                                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(text = dest.reasonLabel, color = accent, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
