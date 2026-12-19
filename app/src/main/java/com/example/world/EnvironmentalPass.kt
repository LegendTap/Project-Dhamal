package com.example.world

import com.example.world.blueprint.EraTag
import com.example.world.blueprint.PackedReservationCell
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RouteType
import com.example.world.blueprint.WorldBlueprint
import kotlin.math.PI

/**
 * Pure-Kotlin deterministic environmental storytelling & infrastructure prop placement pass.
 * Legacy mode reproduces exact pre-UNI-4v ChunkPropPlacement entries.
 * Blueprint mode places pumps, valves, turnstiles, buffer stops, intercoms, km markers,
 * and breaker cabinets strictly where WorldBlueprint gives them infrastructure meaning.
 */
object EnvironmentalPass {

    fun addCellProps(
        cx: Int,
        cz: Int,
        gx: Int,
        gz: Int,
        originX: Double,
        originZ: Double,
        localX: Double,
        localZ: Double,
        openN: Boolean,
        openS: Boolean,
        openW: Boolean,
        openE: Boolean,
        archetype: CellArchetype,
        alcoveSide: CardinalSide?,
        district: DistrictType,
        worldSeed: Long,
        outProps: MutableList<ChunkPropPlacement>
    ) {
        if (archetype == CellArchetype.CHAMBER_2X2) return

        val closedSides = ArrayList<CardinalSide>(4).apply {
            if (!openN) add(CardinalSide.NORTH)
            if (!openS) add(CardinalSide.SOUTH)
            if (!openW) add(CardinalSide.WEST)
            if (!openE) add(CardinalSide.EAST)
        }

        // 1. Overhead directional signage frame on junctions or portal cells
        val openCount = (if (openN) 1 else 0) + (if (openS) 1 else 0) + (if (openW) 1 else 0) + (if (openE) 1 else 0)
        if (openCount >= 3 || CanonicalEdgeResolver.isStationEntryCell(cx, cz, gx, gz)) {
            val yaw = if (openE || openW) 0f else (PI * 0.5).toFloat()
            val lx = localX
            val lz = localZ
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "sign_${cx}_${cz}_${gx}_${gz}",
                    type = PropType.CEILING_SIGN,
                    localX = lx,
                    localY = 3.05,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 3.05,
                    worldZ = originZ + lz,
                    yawRad = yaw,
                    district = district,
                    hasCollider = false
                )
            )
        }

        // 2. Wall-mounted electrical breaker cabinet on a closed face (excluding stairwell wall)
        val cabCandidates = closedSides.filter { it != alcoveSide || archetype != CellArchetype.STAIRWELL_STUB }
        if (cabCandidates.isNotEmpty()) {
            val hCab = CanonicalEdgeResolver.mixTuple(
                worldSeed, CanonicalEdgeResolver.SALT_PROP, cx.toLong(), cz.toLong(), (gx * 31 + gz).toLong()
            )
            if (CanonicalEdgeResolver.hashToUnitDouble(hCab) < 0.48) {
                val wallSide = cabCandidates[((hCab ushr 6) and 0x7FFF).toInt() % cabCandidates.size]
                val distFromCenter = if (archetype == CellArchetype.MAINTENANCE_ALCOVE && wallSide == alcoveSide) {
                    ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH + 1.45
                } else {
                    ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH - 0.14
                }
                val lx = localX + wallSide.dx * distFromCenter
                val lz = localZ + wallSide.dz * distFromCenter
                outProps.add(
                    ChunkPropPlacement(
                        entityKey = "breaker_${cx}_${cz}_${gx}_${gz}",
                        type = PropType.BREAKER_CABINET,
                        localX = lx,
                        localY = 1.45,
                        localZ = lz,
                        worldX = originX + lx,
                        worldY = 1.45,
                        worldZ = originZ + lz,
                        yawRad = wallSide.yawRad,
                        district = district,
                        hasCollider = false
                    )
                )
            }
        }

        // 3. Maintenance alcove barricade block / crate cluster tucked inside recessed bay
        if (archetype == CellArchetype.MAINTENANCE_ALCOVE && alcoveSide != null) {
            val lx = localX + alcoveSide.dx * (ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH + 0.95)
            val lz = localZ + alcoveSide.dz * (ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH + 0.95)
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "crate_${cx}_${cz}_${gx}_${gz}",
                    type = PropType.BARRICADE_CRATE,
                    localX = lx,
                    localY = 0.42,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 0.42,
                    worldZ = originZ + lz,
                    yawRad = alcoveSide.yawRad,
                    district = district,
                    hasCollider = true
                )
            )
        }
    }

    fun addChamberProps(
        cx: Int,
        cz: Int,
        chamber: Chamber2x2Spec,
        originX: Double,
        originZ: Double,
        district: DistrictType,
        worldSeed: Long,
        outProps: MutableList<ChunkPropPlacement>
    ) {
        for ((idx, offsetZ) in listOf(-2.8, 2.8).withIndex()) {
            val lx = chamber.localCenterX
            val lz = chamber.localCenterZ + offsetZ
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "chamber_bench_${cx}_${cz}_$idx",
                    type = PropType.BENCH,
                    localX = lx,
                    localY = 0.28,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 0.28,
                    worldZ = originZ + lz,
                    yawRad = 0f,
                    district = district,
                    hasCollider = true
                )
            )
        }

        outProps.add(
            ChunkPropPlacement(
                entityKey = "chamber_sign_${cx}_${cz}",
                type = PropType.CEILING_SIGN,
                localX = chamber.localCenterX,
                localY = 4.25,
                localZ = chamber.localCenterZ,
                worldX = originX + chamber.localCenterX,
                worldY = 4.25,
                worldZ = originZ + chamber.localCenterZ,
                yawRad = 0f,
                district = district,
                hasCollider = false
            )
        )

        val roll = CanonicalEdgeResolver.hashToUnitDouble(
            CanonicalEdgeResolver.mixTuple(worldSeed, CanonicalEdgeResolver.SALT_PROP, cx.toLong(), cz.toLong(), 999L)
        )
        if (roll < 0.75) {
            val lx = chamber.localCenterX - 6.8
            val lz = chamber.localCenterZ + 6.8
            outProps.add(
                ChunkPropPlacement(
                    entityKey = "chamber_crate_${cx}_${cz}",
                    type = PropType.BARRICADE_CRATE,
                    localX = lx,
                    localY = 0.42,
                    localZ = lz,
                    worldX = originX + lx,
                    worldY = 0.42,
                    worldZ = originZ + lz,
                    yawRad = 0f,
                    district = district,
                    hasCollider = true
                )
            )
        }
    }

    /**
     * Blueprint-driven infrastructure prop pass (UNI 4v 4A).
     * Every prop is justified by geology, region, route type, station/barrier flags, or era tags.
     */
    fun populateBlueprintProps(
        coord: ChunkCoord,
        tier: RenderTier,
        blueprint: WorldBlueprint,
        cells: Array<Array<TunnelCellLayout>>,
        worldSeed: Long
    ): List<BlueprintPropPlacement> {
        val out = ArrayList<BlueprintPropPlacement>(8)
        val region = blueprint.regionForChunk(coord.cx, coord.cz)
        val primaryEra = region.eraStack.firstOrNull()
        val geo = blueprint.geologyAt(coord.cx, coord.cz, tier.nominalDepthM)
        val isWetRegion = region.id == "FLOODED_INFRASTRUCTURE" || geo.hasStandingWater
        val isIndustrialOrBunker = region.id == "INDUSTRIAL_NETWORK" || region.id == "DEEP_BUNKER"
        val isRailRegion = region.id == "CENTRAL_METRO_CORE" || region.id == "ABANDONED_METRO"

        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                val cell = cells[gx][gz]
                if (!cell.isActive) continue
                val res = blueprint.reservations.getCell(tier, coord.cx, coord.cz, gx, gz)
                val era = EraTag.entries.firstOrNull { (res.eraMask and (1 shl it.ordinal)) != 0 } ?: primaryEra
                val keyBase = "${tier.id}_${coord.cx}_${coord.cz}_${gx}_$gz"
                val wx = cell.worldCenterX
                val wz = cell.worldCenterZ
                val edgeOffset = ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH - 0.20

                if (res.stationIndex > 0) {
                    out.add(
                        BlueprintPropPlacement(
                            entityKey = "turnstile_$keyBase",
                            kind = InfraPropKind.TURNSTILE,
                            worldX = wx + edgeOffset * 0.5,
                            worldY = 0.0,
                            worldZ = wz,
                            yawRad = 0f,
                            regionId = region.id,
                            eraTag = era,
                            stability = geo.stability,
                            rationale = "Major station passenger concourse gate"
                        )
                    )
                    out.add(
                        BlueprintPropPlacement(
                            entityKey = "intercom_$keyBase",
                            kind = InfraPropKind.INTERCOM,
                            worldX = wx - edgeOffset,
                            worldY = 1.4,
                            worldZ = wz,
                            yawRad = (PI * 0.5).toFloat(),
                            regionId = region.id,
                            eraTag = era,
                            stability = geo.stability,
                            rationale = "Station platform emergency intercom"
                        )
                    )
                }

                val isRouteCell = res.routeTypeCode == RouteType.METRO_MAIN.code ||
                    res.routeTypeCode == RouteType.RAIL_SECONDARY.code ||
                    res.routeTypeCode == RouteType.CARGO_ROUTE.code

                if (isRouteCell && (gx == 0 || gz == 2)) {
                    out.add(
                        BlueprintPropPlacement(
                            entityKey = "km_marker_$keyBase",
                            kind = InfraPropKind.KM_MARKER,
                            worldX = wx - edgeOffset,
                            worldY = 1.65,
                            worldZ = wz,
                            yawRad = 0f,
                            regionId = region.id,
                            eraTag = era,
                            stability = geo.stability,
                            rationale = "Active railway chainage marker (route=${res.routeTypeCode})"
                        )
                    )
                    val openCount = (if (cell.openN) 1 else 0) + (if (cell.openS) 1 else 0) +
                        (if (cell.openW) 1 else 0) + (if (cell.openE) 1 else 0)
                    if (openCount == 1) {
                        out.add(
                            BlueprintPropPlacement(
                                entityKey = "buffer_$keyBase",
                                kind = InfraPropKind.BUFFER_STOP,
                                worldX = wx,
                                worldY = 0.0,
                                worldZ = wz,
                                yawRad = 0f,
                                regionId = region.id,
                                eraTag = era,
                                stability = geo.stability,
                                rationale = "Dead-end railway spur buffer stop"
                            )
                        )
                    }
                }

                if (isWetRegion && (res.isBorderGate || cell.archetype == CellArchetype.MAINTENANCE_ALCOVE || res.hasBarrier)) {
                    out.add(
                        BlueprintPropPlacement(
                            entityKey = "pump_$keyBase",
                            kind = InfraPropKind.PUMP,
                            worldX = wx + edgeOffset * 0.65,
                            worldY = 0.0,
                            worldZ = wz,
                            yawRad = 0f,
                            regionId = region.id,
                            eraTag = era,
                            stability = geo.stability,
                            rationale = "Standing-water / seepage dewatering unit"
                        )
                    )
                }

                if (isWetRegion || isIndustrialOrBunker) {
                    val h = CanonicalEdgeResolver.mixTuple(
                        worldSeed, CanonicalEdgeResolver.SALT_PROP, coord.cx.toLong(), coord.cz.toLong(),
                        (gx * 73 + gz * 17 + tier.index).toLong()
                    )
                    if (res.isBorderGate || CanonicalEdgeResolver.hashToUnitDouble(h) < 0.22) {
                        out.add(
                            BlueprintPropPlacement(
                                entityKey = "valve_$keyBase",
                                kind = InfraPropKind.VALVE,
                                worldX = wx - edgeOffset,
                                worldY = 1.25,
                                worldZ = wz + 0.8,
                                yawRad = 0f,
                                regionId = region.id,
                                eraTag = era,
                                stability = geo.stability,
                                rationale = "Regional hydraulic/coolant isolation manifold"
                            )
                        )
                    }
                }

                if (res.isVerticalPad || res.hasBarrier || (isRailRegion && res.isBorderGate)) {
                    out.add(
                        BlueprintPropPlacement(
                            entityKey = "infra_breaker_$keyBase",
                            kind = InfraPropKind.BREAKER_CABINET,
                            worldX = wx + edgeOffset,
                            worldY = 1.45,
                            worldZ = wz,
                            yawRad = (-PI * 0.5).toFloat(),
                            regionId = region.id,
                            eraTag = era,
                            stability = geo.stability,
                            rationale = if (res.isVerticalPad) "Vertical lift drive local disconnect" else "Interlock/barrier power cabinet"
                        )
                    )
                }
            }
        }
        return out
    }
}
