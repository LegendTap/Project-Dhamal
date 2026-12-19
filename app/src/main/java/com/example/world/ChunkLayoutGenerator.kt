package com.example.world

import com.example.world.blueprint.PackedReservationCell
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.WorldBlueprint
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min

/**
 * Pure-Kotlin deterministic procedural topology orchestrator for PROJECT: UNKNOWN.
 * Models live in ChunkTopologyModels.kt; canonical hashing & edge resolution in CanonicalEdgeResolver.kt;
 * prop placement in EnvironmentalPass.kt.
 * Zero Android or Filament imports so host/JVM unit tests and future servers share identical layouts.
 */
object ChunkLayoutGenerator {
    const val CHUNK_SIZE = 64.0
    const val GRID_DIM = 4
    const val CELL_SIZE = CHUNK_SIZE / GRID_DIM // 16.0 m
    const val CORRIDOR_HALF_WIDTH = 2.2
    const val CORRIDOR_HEIGHT = 3.6
    const val CHAMBER_HALF_SPAN = 11.0
    const val CHAMBER_HEIGHT = 5.2
    const val TUNNEL_ORIGIN_X = 42.5
    const val TUNNEL_ORIGIN_Z = -40.0

    const val SPINE_COL = 0
    const val SPINE_ROW = 2
    const val SIDE_OPEN_PROBABILITY = 0.45
    const val CHAMBER_2X2_PROBABILITY = 0.21
    const val STAIRWELL_PROBABILITY = 0.28
    const val ALCOVE_PROBABILITY = 0.34
    const val LOCKED_DOOR_PROBABILITY = 0.40

    // Fixed Central Metro Station & Track-Cave Exclusion Bounds
    const val STATION_MIN_X = -1.5
    const val STATION_MAX_X = 42.5
    const val STATION_MIN_Z = -36.0
    const val STATION_MAX_Z = 36.0

    const val TRACK_CAVE_MIN_X = -12.5
    const val TRACK_CAVE_MAX_X = -1.5
    const val TRACK_CAVE_MIN_Z = -76.0
    const val TRACK_CAVE_MAX_Z = 76.0

    // Wrapped North Portal Connector (x = 20.0, z = -36.0 -> (20.0, -48.0) -> (42.5, -48.0))
    const val NORTH_ANNEX_MIN_X = 17.0
    const val NORTH_ANNEX_MAX_X = 42.5
    const val NORTH_ANNEX_MIN_Z = -51.0
    const val NORTH_ANNEX_MAX_Z = -36.0

    fun splitMix64(zIn: Long): Long = CanonicalEdgeResolver.splitMix64(zIn)
    private fun hashToUnitDouble(hash: Long): Double = CanonicalEdgeResolver.hashToUnitDouble(hash)
    fun mixTuple(a: Long, b: Long, c: Long, d: Long, e: Long): Long = CanonicalEdgeResolver.mixTuple(a, b, c, d, e)
    fun chunkOriginX(cx: Int): Double = CanonicalEdgeResolver.chunkOriginX(cx)
    fun chunkOriginZ(cz: Int): Double = CanonicalEdgeResolver.chunkOriginZ(cz)
    fun chunkCoordForWorldPos(worldX: Double, worldZ: Double): ChunkCoord =
        CanonicalEdgeResolver.chunkCoordForWorldPos(worldX, worldZ)
    fun getDistrictForChunk(worldSeed: Long, cx: Int, cz: Int): DistrictType =
        CanonicalEdgeResolver.getDistrictForChunk(worldSeed, cx, cz)
    fun isCellExcluded(cx: Int, cz: Int, gx: Int, gz: Int): Boolean =
        CanonicalEdgeResolver.isCellExcluded(cx, cz, gx, gz)
    private fun overlapsOpen(
        ax0: Double, ax1: Double, az0: Double, az1: Double,
        bx0: Double, bx1: Double, bz0: Double, bz1: Double
    ): Boolean = CanonicalEdgeResolver.overlapsOpen(ax0, ax1, az0, az1, bx0, bx1, bz0, bz1)
    fun canonicalKeyForEastWest(cxA: Int, cxB: Int, cz: Int, slotIndex: Int): CanonicalSharedEdgeKey =
        CanonicalEdgeResolver.canonicalKeyForEastWest(cxA, cxB, cz, slotIndex)
    fun canonicalKeyForNorthSouth(cx: Int, czA: Int, czB: Int, slotIndex: Int): CanonicalSharedEdgeKey =
        CanonicalEdgeResolver.canonicalKeyForNorthSouth(cx, czA, czB, slotIndex)
    fun isPinnedStationPortalEdge(axis: EdgeAxis, canonicalX: Int, canonicalZ: Int, slotIndex: Int): Boolean =
        CanonicalEdgeResolver.isPinnedStationPortalEdge(axis, canonicalX, canonicalZ, slotIndex)
    private fun isStationEntryCell(cx: Int, cz: Int, gx: Int, gz: Int): Boolean =
        CanonicalEdgeResolver.isStationEntryCell(cx, cz, gx, gz)
    fun getSharedEdgePortal(
        worldSeed: Long,
        axis: EdgeAxis,
        canonicalX: Int,
        canonicalZ: Int,
        slotIndex: Int
    ): EdgePortalState = CanonicalEdgeResolver.getSharedEdgePortal(worldSeed, axis, canonicalX, canonicalZ, slotIndex)

    fun generateChunkLayout(coord: ChunkCoord, worldSeed: Long): ChunkLayout =
        generateChunkLayout(coord, worldSeed, blueprint = null, tier = RenderTier.T1)

    fun generateChunkLayout(
        coord: ChunkCoord,
        worldSeed: Long,
        blueprint: WorldBlueprint?,
        tier: RenderTier = RenderTier.T1
    ): ChunkLayout {
        val cx = coord.cx
        val cz = coord.cz
        val originX = chunkOriginX(cx)
        val originZ = chunkOriginZ(cz)
        val district = if (blueprint == null) {
            getDistrictForChunk(worldSeed, cx, cz)
        } else {
            when (blueprint.regionForChunk(cx, cz).id) {
                "FLOODED_INFRASTRUCTURE" -> DistrictType.FLOODED_MAINTENANCE
                "DEEP_BUNKER", "INDUSTRIAL_NETWORK" -> DistrictType.DEEP_BUNKER
                else -> DistrictType.ABANDONED_METRO
            }
        }

        // 1. Resolve all 16 boundary portals exclusively via canonical shared-edge resolver
        val northPortals = BooleanArray(GRID_DIM) { gx ->
            CanonicalEdgeResolver.getSharedEdgePortal(worldSeed, EdgeAxis.NORTH_SOUTH, cx, cz - 1, gx, blueprint, tier).isOpen
        }
        val southPortals = BooleanArray(GRID_DIM) { gx ->
            CanonicalEdgeResolver.getSharedEdgePortal(worldSeed, EdgeAxis.NORTH_SOUTH, cx, cz, gx, blueprint, tier).isOpen
        }
        val westPortals = BooleanArray(GRID_DIM) { gz ->
            CanonicalEdgeResolver.getSharedEdgePortal(worldSeed, EdgeAxis.EAST_WEST, cx - 1, cz, gz, blueprint, tier).isOpen
        }
        val eastPortals = BooleanArray(GRID_DIM) { gz ->
            CanonicalEdgeResolver.getSharedEdgePortal(worldSeed, EdgeAxis.EAST_WEST, cx, cz, gz, blueprint, tier).isOpen
        }

        // 2. Excluded, spine, required-anchor, and seeded active cells
        val excluded = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz -> isCellExcluded(cx, cz, gx, gz) }
        }
        val isSpine = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz -> !excluded[gx][gz] && (gx == SPINE_COL || gz == SPINE_ROW) }
        }
        val requiredAnchor = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz ->
                if (excluded[gx][gz]) {
                    false
                } else {
                    val resReserved = blueprint?.reservations?.getCell(tier, cx, cz, gx, gz)?.isReserved == true
                    resReserved || isSpine[gx][gz] ||
                        (gz == 0 && northPortals[gx]) ||
                        (gz == GRID_DIM - 1 && southPortals[gx]) ||
                        (gx == 0 && westPortals[gz]) ||
                        (gx == GRID_DIM - 1 && eastPortals[gz])
                }
            }
        }
        val active = Array(GRID_DIM) { gx ->
            BooleanArray(GRID_DIM) { gz ->
                if (excluded[gx][gz]) {
                    false
                } else if (requiredAnchor[gx][gz]) {
                    true
                } else {
                    val h = mixTuple(worldSeed, CanonicalEdgeResolver.SALT_CELL, cx.toLong(), cz.toLong(), (gx * GRID_DIM + gz).toLong())
                    hashToUnitDouble(h) < SIDE_OPEN_PROBABILITY
                }
            }
        }

        val linkH = Array(GRID_DIM - 1) { BooleanArray(GRID_DIM) }
        val linkV = Array(GRID_DIM) { BooleanArray(GRID_DIM - 1) }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (!active[gx][gz]) continue
                if (gx < GRID_DIM - 1 && active[gx + 1][gz]) linkH[gx][gz] = true
                if (gz < GRID_DIM - 1 && active[gx][gz + 1]) linkV[gx][gz] = true
            }
        }
        // In blueprint mode, enforce directional reservation bits inside the chunk so routes can never be severed
        if (blueprint != null) {
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (excluded[gx][gz]) continue
                    val res = blueprint.reservations.getCell(tier, cx, cz, gx, gz)
                    if (res.dirMask == 0) continue
                    active[gx][gz] = true
                    if ((res.dirMask and PackedReservationCell.DIR_E) != 0 && gx < GRID_DIM - 1 && !excluded[gx + 1][gz]) {
                        active[gx + 1][gz] = true; linkH[gx][gz] = true
                    }
                    if ((res.dirMask and PackedReservationCell.DIR_W) != 0 && gx > 0 && !excluded[gx - 1][gz]) {
                        active[gx - 1][gz] = true; linkH[gx - 1][gz] = true
                    }
                    if ((res.dirMask and PackedReservationCell.DIR_S) != 0 && gz < GRID_DIM - 1 && !excluded[gx][gz + 1]) {
                        active[gx][gz + 1] = true; linkV[gx][gz] = true
                    }
                    if ((res.dirMask and PackedReservationCell.DIR_N) != 0 && gz > 0 && !excluded[gx][gz - 1]) {
                        active[gx][gz - 1] = true; linkV[gx][gz - 1] = true
                    }
                }
            }
        }

        // 3. Optional CHAMBER_2X2 carve-out (~21% of eligible chunks, strictly inside non-excluded cells)
        val chamberSpec = maybeSelectChamber2x2(
            cx = cx,
            cz = cz,
            worldSeed = worldSeed,
            district = district,
            originX = originX,
            originZ = originZ,
            excluded = excluded,
            active = active,
            linkH = linkH,
            linkV = linkV
        )

        val isInChamber = { gx: Int, gz: Int ->
            chamberSpec != null &&
                gx in chamberSpec.baseGx..(chamberSpec.baseGx + 1) &&
                gz in chamberSpec.baseGz..(chamberSpec.baseGz + 1)
        }

        // 4. Deterministic BFS reachability repair across non-excluded cells
        val root = findPrimaryRoot(active, requiredAnchor)
        var allRequiredReachable = true

        if (root != null) {
            repairConnectivity(root, active, requiredAnchor, excluded, linkH, linkV)

            val reachableFromRoot = bfsReachable(root.first, root.second, active, linkH, linkV)
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (requiredAnchor[gx][gz] && !reachableFromRoot[gx][gz]) {
                        val localConnected = bfsReachable(gx, gz, active, linkH, linkV)
                        var compCount = 0
                        for (ax in 0 until GRID_DIM) {
                            for (az in 0 until GRID_DIM) {
                                if (localConnected[ax][az]) compCount++
                            }
                        }
                        if (compCount < 2) {
                            val linked = connectSingleCellToNonExcludedNeighbor(gx, gz, active, excluded, linkH, linkV)
                            if (!linked) {
                                allRequiredReachable = false
                            }
                        }
                    }
                }
            }

            val finalReachable = bfsReachable(root.first, root.second, active, linkH, linkV)
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (active[gx][gz] && !requiredAnchor[gx][gz] && !isInChamber(gx, gz) && !finalReachable[gx][gz]) {
                        active[gx][gz] = false
                        if (gx > 0) linkH[gx - 1][gz] = false
                        if (gx < GRID_DIM - 1) linkH[gx][gz] = false
                        if (gz > 0) linkV[gx][gz - 1] = false
                        if (gz < GRID_DIM - 1) linkV[gx][gz] = false
                    }
                }
            }
        }

        // 5. Place optional LOCKED_BLAST_DOORs only on redundant non-spine internal edges so unlocked BFS remains intact
        val lockedDoors = selectLockedDoors(
            cx = cx,
            cz = cz,
            worldSeed = worldSeed,
            originX = originX,
            originZ = originZ,
            active = active,
            isSpine = isSpine,
            requiredAnchor = requiredAnchor,
            isInChamber = isInChamber,
            linkH = linkH,
            linkV = linkV
        )

        // 6. Determine cell archetypes (CHAMBER_2X2, STAIRWELL_STUB, MAINTENANCE_ALCOVE, CORRIDOR)
        val archetypes = Array(GRID_DIM) { Array(GRID_DIM) { CellArchetype.CORRIDOR } }
        val alcoveSides = Array(GRID_DIM) { arrayOfNulls<CardinalSide>(GRID_DIM) }

        if (chamberSpec != null) {
            for (gx in chamberSpec.baseGx..chamberSpec.baseGx + 1) {
                for (gz in chamberSpec.baseGz..chamberSpec.baseGz + 1) {
                    archetypes[gx][gz] = CellArchetype.CHAMBER_2X2
                }
            }
        }

        val closedSidesGrid = Array(GRID_DIM) { gx ->
            Array<List<CardinalSide>>(GRID_DIM) { gz ->
                if (!active[gx][gz] || excluded[gx][gz]) {
                    emptyList()
                } else {
                    val oN = if (gz == 0) northPortals[gx] else linkV[gx][gz - 1]
                    val oS = if (gz == GRID_DIM - 1) southPortals[gx] else linkV[gx][gz]
                    val oW = if (gx == 0) westPortals[gz] else linkH[gx - 1][gz]
                    val oE = if (gx == GRID_DIM - 1) eastPortals[gz] else linkH[gx][gz]
                    buildList(4) {
                        if (!oN) add(CardinalSide.NORTH)
                        if (!oS) add(CardinalSide.SOUTH)
                        if (!oW) add(CardinalSide.WEST)
                        if (!oE) add(CardinalSide.EAST)
                    }
                }
            }
        }

        val stairwellStubs = ArrayList<StairwellStubAnchor>(1)
        val stairRoll = hashToUnitDouble(mixTuple(worldSeed, CanonicalEdgeResolver.SALT_ARCHETYPE, cx.toLong(), cz.toLong(), 101L))
        if (stairRoll < STAIRWELL_PROBABILITY) {
            val candidates = ArrayList<Triple<Int, Int, CardinalSide>>()
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (!active[gx][gz] || excluded[gx][gz] || isInChamber(gx, gz) || isStationEntryCell(cx, cz, gx, gz)) {
                        continue
                    }
                    val closed = closedSidesGrid[gx][gz]
                    if (closed.isNotEmpty()) {
                        val pickIdx = (
                            (mixTuple(worldSeed, CanonicalEdgeResolver.SALT_ARCHETYPE, cx.toLong(), cz.toLong(), (gx * 17 + gz).toLong()) ushr 8) and 0x7FFF
                            ).toInt() % closed.size
                        candidates.add(Triple(gx, gz, closed[pickIdx]))
                    }
                }
            }
            if (candidates.isNotEmpty()) {
                val chosenIdx = (
                    (mixTuple(worldSeed, CanonicalEdgeResolver.SALT_ARCHETYPE, cx.toLong(), cz.toLong(), 777L) ushr 8) and 0x7FFF
                    ).toInt() % candidates.size
                val (sgx, sgz, side) = candidates[chosenIdx]
                archetypes[sgx][sgz] = CellArchetype.STAIRWELL_STUB
                alcoveSides[sgx][sgz] = side
                val localCellX = (sgx + 0.5) * CELL_SIZE
                val localCellZ = (sgz + 0.5) * CELL_SIZE
                stairwellStubs.add(
                    StairwellStubAnchor(
                        connectorId = "stair_${cx}_${cz}_${sgx}_${sgz}",
                        cx = cx,
                        cz = cz,
                        gx = sgx,
                        gz = sgz,
                        side = side,
                        localCellX = localCellX,
                        localCellZ = localCellZ,
                        worldX = originX + localCellX + side.dx * (CORRIDOR_HALF_WIDTH + 0.6),
                        worldY = 0.0,
                        worldZ = originZ + localCellZ + side.dz * (CORRIDOR_HALF_WIDTH + 0.6),
                        yawRad = side.yawRad,
                        targetSubLevel = -1,
                        district = district
                    )
                )
            }
        }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (!active[gx][gz] || excluded[gx][gz]) continue
                if (archetypes[gx][gz] != CellArchetype.CORRIDOR) continue
                if (isStationEntryCell(cx, cz, gx, gz)) continue
                val closed = closedSidesGrid[gx][gz]
                if (closed.isEmpty()) continue
                val roll = hashToUnitDouble(
                    mixTuple(worldSeed, CanonicalEdgeResolver.SALT_ARCHETYPE, cx.toLong(), cz.toLong(), (1000 + gx * GRID_DIM + gz).toLong())
                )
                val threshold = if (closed.size >= 3) ALCOVE_PROBABILITY * 1.65 else ALCOVE_PROBABILITY * 0.75
                if (roll < threshold) {
                    val sideIdx = (
                        (mixTuple(worldSeed, CanonicalEdgeResolver.SALT_ARCHETYPE, cx.toLong(), cz.toLong(), (2000 + gx * 8 + gz).toLong()) ushr 4) and 0x7FFF
                        ).toInt() % closed.size
                    archetypes[gx][gz] = CellArchetype.MAINTENANCE_ALCOVE
                    alcoveSides[gx][gz] = closed[sideIdx]
                }
            }
        }

        // 7. Build immutable cell structures, deterministic light anchors, and deterministic storytelling props
        val lightAnchors = ArrayList<Triple<Double, Double, Double>>(24)
        val props = ArrayList<ChunkPropPlacement>(24)

        val cells = Array(GRID_DIM) { gx ->
            Array(GRID_DIM) { gz ->
                val isCellExcluded = excluded[gx][gz]
                val isCellActive = active[gx][gz] && !isCellExcluded
                val localX = (gx + 0.5) * CELL_SIZE
                val localZ = (gz + 0.5) * CELL_SIZE
                val worldX = originX + localX
                val worldZ = originZ + localZ

                val openN = isCellActive && (if (gz == 0) northPortals[gx] else linkV[gx][gz - 1])
                val openS = isCellActive && (if (gz == GRID_DIM - 1) southPortals[gx] else linkV[gx][gz])
                val openW = isCellActive && (if (gx == 0) westPortals[gz] else linkH[gx - 1][gz])
                val openE = isCellActive && (if (gx == GRID_DIM - 1) eastPortals[gz] else linkH[gx][gz])
                val cellArch = archetypes[gx][gz]
                val cellAlcoveSide = alcoveSides[gx][gz]

                if (isCellActive) {
                    val lightY = if (cellArch == CellArchetype.CHAMBER_2X2) {
                        CHAMBER_HEIGHT - 0.55
                    } else {
                        CORRIDOR_HEIGHT - 0.45
                    }
                    lightAnchors.add(Triple(worldX, lightY, worldZ))
                    if (cellArch != CellArchetype.CHAMBER_2X2) {
                        val armOffset = (CELL_SIZE * 0.5 + CORRIDOR_HALF_WIDTH) * 0.5
                        if (openN) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ - armOffset))
                        if (openS) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ + armOffset))
                        if (openW) lightAnchors.add(Triple(worldX - armOffset, CORRIDOR_HEIGHT - 0.45, worldZ))
                        if (openE) lightAnchors.add(Triple(worldX + armOffset, CORRIDOR_HEIGHT - 0.45, worldZ))
                    } else if (chamberSpec != null) {
                        // Add a clean exterior stub anchor only for open boundary portals leaving the chamber
                        val stubMid = (CHAMBER_HALF_SPAN + CELL_SIZE) * 0.5 - (CHAMBER_HALF_SPAN - (CELL_SIZE * 0.5 - CORRIDOR_HALF_WIDTH)) * 0.0
                        val stubDistFromCell = CELL_SIZE * 0.5 - 2.5 // 5.5m from cell center (at outer 5m neck midpoint)
                        if (gz == chamberSpec.baseGz && openN) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ - stubDistFromCell))
                        if (gz == chamberSpec.baseGz + 1 && openS) lightAnchors.add(Triple(worldX, CORRIDOR_HEIGHT - 0.45, worldZ + stubDistFromCell))
                        if (gx == chamberSpec.baseGx && openW) lightAnchors.add(Triple(worldX - stubDistFromCell, CORRIDOR_HEIGHT - 0.45, worldZ))
                        if (gx == chamberSpec.baseGx + 1 && openE) lightAnchors.add(Triple(worldX + stubDistFromCell, CORRIDOR_HEIGHT - 0.45, worldZ))
                    }

                    EnvironmentalPass.addCellProps(
                        cx, cz, gx, gz, originX, originZ, localX, localZ,
                        openN, openS, openW, openE, cellArch, cellAlcoveSide,
                        district, worldSeed, props
                    )
                }

                TunnelCellLayout(
                    gx, gz, localX, localZ, worldX, worldZ,
                    isCellExcluded, isCellActive, isSpine[gx][gz],
                    openN, openS, openW, openE, cellArch, cellAlcoveSide
                )
            }
        }

        if (chamberSpec != null) {
            EnvironmentalPass.addChamberProps(
                cx, cz, chamberSpec, originX, originZ, district, worldSeed, props
            )
        }

        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                val c = cells[gx][gz]
                if (!c.isActive) continue
                if (gx == 0 && westPortals[gz] && cx == 0 && (cz == 0 || cz == -1)) {
                    val internalLinks =
                        (gz > 0 && linkV[gx][gz - 1]) ||
                            (gz < GRID_DIM - 1 && linkV[gx][gz]) ||
                            (gx < GRID_DIM - 1 && linkH[gx][gz])
                    if (!internalLinks) {
                        allRequiredReachable = false
                    }
                }
            }
        }

        val blueprintMeta = if (blueprint != null) {
            var reservedCount = 0
            var severedCount = 0
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    val res = blueprint.reservations.getCell(tier, cx, cz, gx, gz)
                    if (!res.isReserved) continue
                    reservedCount++
                    val cell = cells[gx][gz]
                    if (res.routeTypeCode > 0 && !cell.isExcluded) {
                        if (!cell.isActive) {
                            severedCount++
                        } else {
                            if ((res.dirMask and PackedReservationCell.DIR_N) != 0 && !cell.openN) severedCount++
                            if ((res.dirMask and PackedReservationCell.DIR_S) != 0 && !cell.openS) severedCount++
                            if ((res.dirMask and PackedReservationCell.DIR_W) != 0 && !cell.openW) severedCount++
                            if ((res.dirMask and PackedReservationCell.DIR_E) != 0 && !cell.openE) severedCount++
                        }
                    }
                }
            }
            if (severedCount > 0) {
                error("Blueprint reserved route severed in chunk ($cx,$cz) tier=${tier.id}: severedEdges=$severedCount")
            }
            val region = blueprint.regionForChunk(cx, cz)
            ChunkBlueprintMeta(
                tier = tier,
                regionId = region.id,
                sheetId = blueprint.sheetIdFor(cx, cz),
                primaryEra = region.eraStack.firstOrNull(),
                reservedCellCount = reservedCount,
                reservedRoutesSevered = severedCount,
                infraProps = EnvironmentalPass.populateBlueprintProps(coord, tier, blueprint, cells, worldSeed)
            )
        } else {
            null
        }

        return ChunkLayout(
            coord = coord, worldSeed = worldSeed, district = district,
            chunkOriginX = originX, chunkOriginZ = originZ,
            northPortals = northPortals, southPortals = southPortals,
            westPortals = westPortals, eastPortals = eastPortals,
            cells = cells, chamber2x2 = chamberSpec,
            lockedDoors = lockedDoors, stairwellStubs = stairwellStubs,
            props = props, lightFixtureAnchors = lightAnchors,
            allRequiredPortalsReachable = allRequiredReachable,
            blueprintMeta = blueprintMeta
        )
    }

    private fun maybeSelectChamber2x2(
        cx: Int, cz: Int, worldSeed: Long, district: DistrictType,
        originX: Double, originZ: Double,
        excluded: Array<BooleanArray>, active: Array<BooleanArray>,
        linkH: Array<BooleanArray>, linkV: Array<BooleanArray>
    ): Chamber2x2Spec? {
        if (hashToUnitDouble(mixTuple(worldSeed, CanonicalEdgeResolver.SALT_CHAMBER, cx.toLong(), cz.toLong(), 0L)) >= CHAMBER_2X2_PROBABILITY) return null
        val validStarts = ArrayList<Pair<Int, Int>>(9)
        for (bx in 0 until GRID_DIM - 1) {
            for (bz in 0 until GRID_DIM - 1) {
                if (cx == 0 && cz == 0 && bx == 0 && bz >= 1) continue
                if (cx == 0 && cz == -1 && bx == 0 && bz == 2) continue
                if (!(excluded[bx][bz] || excluded[bx + 1][bz] || excluded[bx][bz + 1] || excluded[bx + 1][bz + 1])) {
                    validStarts.add(bx to bz)
                }
            }
        }
        if (validStarts.isEmpty()) return null
        val (bx, bz) = validStarts[((mixTuple(worldSeed, CanonicalEdgeResolver.SALT_CHAMBER, cx.toLong(), cz.toLong(), 99L) ushr 8) and 0x7FFF).toInt() % validStarts.size]
        for (gx in bx..bx + 1) for (gz in bz..bz + 1) active[gx][gz] = true
        linkH[bx][bz] = true; linkH[bx][bz + 1] = true
        linkV[bx][bz] = true; linkV[bx + 1][bz] = true
        for (gx in bx..bx + 1) for (gz in bz..bz + 1) {
            if (gx > 0 && active[gx - 1][gz]) linkH[gx - 1][gz] = true
            if (gx < GRID_DIM - 1 && active[gx + 1][gz]) linkH[gx][gz] = true
            if (gz > 0 && active[gx][gz - 1]) linkV[gx][gz - 1] = true
            if (gz < GRID_DIM - 1 && active[gx][gz + 1]) linkV[gx][gz] = true
        }
        val localCenterX = (bx + 1.0) * CELL_SIZE
        val localCenterZ = (bz + 1.0) * CELL_SIZE
        return Chamber2x2Spec(bx, bz, localCenterX, localCenterZ, originX + localCenterX, originZ + localCenterZ, district)
    }

    private fun selectLockedDoors(
        cx: Int, cz: Int, worldSeed: Long, originX: Double, originZ: Double,
        active: Array<BooleanArray>, isSpine: Array<BooleanArray>,
        requiredAnchor: Array<BooleanArray>, isInChamber: (Int, Int) -> Boolean,
        linkH: Array<BooleanArray>, linkV: Array<BooleanArray>
    ): List<LockedDoorPlacement> {
        val unlockedH = Array(GRID_DIM - 1) { gx -> linkH[gx].copyOf() }
        val unlockedV = Array(GRID_DIM) { gz -> linkV[gz].copyOf() }
        val baseline = requiredConnectivitySignature(active, requiredAnchor, linkH, linkV)
        val doors = ArrayList<LockedDoorPlacement>(2)
        for (gx in 0 until GRID_DIM) {
            for (gz in 0 until GRID_DIM) {
                if (doors.size >= 2) break
                if (isInChamber(gx, gz) || isSpine[gx][gz] || isStationEntryCell(cx, cz, gx, gz)) continue
                if (gx < GRID_DIM - 1 && unlockedH[gx][gz] && !isInChamber(gx + 1, gz) && !isSpine[gx + 1][gz] && !isStationEntryCell(cx, cz, gx + 1, gz)) {
                    if (hashToUnitDouble(mixTuple(worldSeed, CanonicalEdgeResolver.SALT_DOOR, cx.toLong(), cz.toLong(), (gx * 16 + gz).toLong())) < LOCKED_DOOR_PROBABILITY) {
                        unlockedH[gx][gz] = false
                        if (requiredConnectivitySignature(active, requiredAnchor, unlockedH, unlockedV).contentEquals(baseline)) {
                            val lx = (gx + 1.0) * CELL_SIZE; val lz = (gz + 0.5) * CELL_SIZE
                            doors.add(LockedDoorPlacement("door_${cx}_${cz}_${gx}_${gz}_EW", cx, cz, gx, gz, EdgeAxis.EAST_WEST, lx, lz, originX + lx, 0.0, originZ + lz, (PI * 0.5).toFloat(), true))
                        } else unlockedH[gx][gz] = true
                    }
                }
                if (doors.size >= 2) break
                if (gz < GRID_DIM - 1 && unlockedV[gx][gz] && !isInChamber(gx, gz + 1) && !isSpine[gx][gz + 1] && !isStationEntryCell(cx, cz, gx, gz + 1)) {
                    if (hashToUnitDouble(mixTuple(worldSeed, CanonicalEdgeResolver.SALT_DOOR, cx.toLong(), cz.toLong(), (500 + gx * 16 + gz).toLong())) < LOCKED_DOOR_PROBABILITY) {
                        unlockedV[gx][gz] = false
                        if (requiredConnectivitySignature(active, requiredAnchor, unlockedH, unlockedV).contentEquals(baseline)) {
                            val lx = (gx + 0.5) * CELL_SIZE; val lz = (gz + 1.0) * CELL_SIZE
                            doors.add(LockedDoorPlacement("door_${cx}_${cz}_${gx}_${gz}_NS", cx, cz, gx, gz, EdgeAxis.NORTH_SOUTH, lx, lz, originX + lx, 0.0, originZ + lz, 0f, true))
                        } else unlockedV[gx][gz] = true
                    }
                }
            }
        }
        return doors
    }

    private fun requiredConnectivitySignature(
        active: Array<BooleanArray>, requiredAnchor: Array<BooleanArray>,
        linkH: Array<BooleanArray>, linkV: Array<BooleanArray>
    ): IntArray {
        val compIds = IntArray(GRID_DIM * GRID_DIM) { -1 }
        var nextComp = 0
        for (gx in 0 until GRID_DIM) for (gz in 0 until GRID_DIM) {
            if (!requiredAnchor[gx][gz] || !active[gx][gz] || compIds[gx * GRID_DIM + gz] != -1) continue
            val reach = bfsReachable(gx, gz, active, linkH, linkV)
            val comp = nextComp++
            for (ax in 0 until GRID_DIM) for (az in 0 until GRID_DIM) {
                if (reach[ax][az] && requiredAnchor[ax][az]) compIds[ax * GRID_DIM + az] = comp
            }
        }
        return compIds
    }

    fun verifyUnlockedPortalConnectivity(layout: ChunkLayout): Boolean {
        val lockedSet = HashSet<String>(layout.lockedDoors.size)
        layout.lockedDoors.forEach { d -> if (d.isLocked) lockedSet.add("${d.gx}_${d.gz}_${d.axis.name}") }
        val requiredList = ArrayList<Pair<Int, Int>>()
        for (gx in 0 until GRID_DIM) for (gz in 0 until GRID_DIM) {
            val cell = layout.getCell(gx, gz)
            if (!cell.isActive) continue
            val hasPortal = (gz == 0 && layout.northPortals[gx]) || (gz == GRID_DIM - 1 && layout.southPortals[gx]) ||
                (gx == 0 && layout.westPortals[gz]) || (gx == GRID_DIM - 1 && layout.eastPortals[gz])
            if (cell.isSpine || hasPortal) requiredList.add(gx to gz)
        }
        if (requiredList.isEmpty()) return true
        fun reachable(sx: Int, sz: Int, respectLocks: Boolean): Set<Pair<Int, Int>> {
            val visited = HashSet<Pair<Int, Int>>(); val q = ArrayDeque<Pair<Int, Int>>()
            visited.add(sx to sz); q.addLast(sx to sz)
            while (q.isNotEmpty()) {
                val (x, z) = q.removeFirst(); val c = layout.getCell(x, z)
                if (z > 0 && c.openN && (!respectLocks || !lockedSet.contains("${x}_${z - 1}_NORTH_SOUTH")) && layout.getCell(x, z - 1).openS && visited.add(x to z - 1)) q.addLast(x to z - 1)
                if (z < GRID_DIM - 1 && c.openS && (!respectLocks || !lockedSet.contains("${x}_${z}_NORTH_SOUTH")) && layout.getCell(x, z + 1).openN && visited.add(x to z + 1)) q.addLast(x to z + 1)
                if (x > 0 && c.openW && (!respectLocks || !lockedSet.contains("${x - 1}_${z}_EAST_WEST")) && layout.getCell(x - 1, z).openE && visited.add(x - 1 to z)) q.addLast(x - 1 to z)
                if (x < GRID_DIM - 1 && c.openE && (!respectLocks || !lockedSet.contains("${x}_${z}_EAST_WEST")) && layout.getCell(x + 1, z).openW && visited.add(x + 1 to z)) q.addLast(x + 1 to z)
            }
            return visited
        }
        val reqSet = requiredList.toSet()
        for ((rx, rz) in requiredList) {
            if (reachable(rx, rz, false).intersect(reqSet) != reachable(rx, rz, true).intersect(reqSet)) return false
        }
        return true
    }

    private fun findPrimaryRoot(active: Array<BooleanArray>, requiredAnchor: Array<BooleanArray>): Pair<Int, Int>? {
        if (active[SPINE_COL][SPINE_ROW]) return SPINE_COL to SPINE_ROW
        for (gx in 0 until GRID_DIM) for (gz in 0 until GRID_DIM) if (requiredAnchor[gx][gz] && active[gx][gz]) return gx to gz
        for (gx in 0 until GRID_DIM) for (gz in 0 until GRID_DIM) if (active[gx][gz]) return gx to gz
        return null
    }

    private fun bfsReachable(
        startX: Int, startZ: Int, active: Array<BooleanArray>,
        linkH: Array<BooleanArray>, linkV: Array<BooleanArray>
    ): Array<BooleanArray> {
        val visited = Array(GRID_DIM) { BooleanArray(GRID_DIM) }
        if (!active[startX][startZ]) return visited
        val q = ArrayDeque<Pair<Int, Int>>()
        visited[startX][startZ] = true; q.addLast(startX to startZ)
        while (q.isNotEmpty()) {
            val (gx, gz) = q.removeFirst()
            if (gz > 0 && linkV[gx][gz - 1] && active[gx][gz - 1] && !visited[gx][gz - 1]) { visited[gx][gz - 1] = true; q.addLast(gx to gz - 1) }
            if (gz < GRID_DIM - 1 && linkV[gx][gz] && active[gx][gz + 1] && !visited[gx][gz + 1]) { visited[gx][gz + 1] = true; q.addLast(gx to gz + 1) }
            if (gx > 0 && linkH[gx - 1][gz] && active[gx - 1][gz] && !visited[gx - 1][gz]) { visited[gx - 1][gz] = true; q.addLast(gx - 1 to gz) }
            if (gx < GRID_DIM - 1 && linkH[gx][gz] && active[gx + 1][gz] && !visited[gx + 1][gz]) { visited[gx + 1][gz] = true; q.addLast(gx + 1 to gz) }
        }
        return visited
    }

    private fun repairConnectivity(
        root: Pair<Int, Int>, active: Array<BooleanArray>, requiredAnchor: Array<BooleanArray>,
        excluded: Array<BooleanArray>, linkH: Array<BooleanArray>, linkV: Array<BooleanArray>
    ) {
        val unrepairable = Array(GRID_DIM) { BooleanArray(GRID_DIM) }
        while (true) {
            val reachable = bfsReachable(root.first, root.second, active, linkH, linkV)
            var nextTarget: Pair<Int, Int>? = null
            for (gx in 0 until GRID_DIM) {
                for (gz in 0 until GRID_DIM) {
                    if (requiredAnchor[gx][gz] && !reachable[gx][gz] && !unrepairable[gx][gz]) { nextTarget = gx to gz; break }
                }
                if (nextTarget != null) break
            }
            if (nextTarget == null) break
            val path = shortestPathThroughNonExcluded(nextTarget, reachable, excluded)
            if (path == null) {
                unrepairable[nextTarget.first][nextTarget.second] = true
            } else {
                for (i in path.indices) {
                    val (px, pz) = path[i]
                    active[px][pz] = true
                    if (i > 0) {
                        val (qx, qz) = path[i - 1]
                        if (px == qx + 1 && pz == qz) linkH[qx][qz] = true
                        else if (qx == px + 1 && pz == qz) linkH[px][pz] = true
                        else if (pz == qz + 1 && px == qx) linkV[qx][qz] = true
                        else if (qz == pz + 1 && px == qx) linkV[px][pz] = true
                    }
                }
            }
        }
    }

    private fun shortestPathThroughNonExcluded(
        start: Pair<Int, Int>, targets: Array<BooleanArray>, excluded: Array<BooleanArray>
    ): List<Pair<Int, Int>>? {
        val visited = Array(GRID_DIM) { BooleanArray(GRID_DIM) }
        val parent = Array(GRID_DIM) { arrayOfNulls<Pair<Int, Int>>(GRID_DIM) }
        val q = ArrayDeque<Pair<Int, Int>>()
        visited[start.first][start.second] = true; q.addLast(start)
        val dirs = arrayOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)
        var reached: Pair<Int, Int>? = null
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            if (targets[cur.first][cur.second]) { reached = cur; break }
            for ((dx, dz) in dirs) {
                val nx = cur.first + dx; val nz = cur.second + dz
                if (nx in 0 until GRID_DIM && nz in 0 until GRID_DIM && !excluded[nx][nz] && !visited[nx][nz]) {
                    visited[nx][nz] = true; parent[nx][nz] = cur; q.addLast(nx to nz)
                }
            }
        }
        val end = reached ?: return null
        val path = ArrayList<Pair<Int, Int>>()
        var trace: Pair<Int, Int>? = end
        while (trace != null) { path.add(trace); trace = parent[trace.first][trace.second] }
        return path
    }

    private fun connectSingleCellToNonExcludedNeighbor(
        gx: Int, gz: Int, active: Array<BooleanArray>, excluded: Array<BooleanArray>,
        linkH: Array<BooleanArray>, linkV: Array<BooleanArray>
    ): Boolean {
        for ((dx, dz) in arrayOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)) {
            val nx = gx + dx; val nz = gz + dz
            if (nx in 0 until GRID_DIM && nz in 0 until GRID_DIM && !excluded[nx][nz]) {
                active[nx][nz] = true
                when {
                    nx == gx + 1 -> linkH[gx][gz] = true
                    gx == nx + 1 -> linkH[nx][nz] = true
                    nz == gz + 1 -> linkV[gx][gz] = true
                    else -> linkV[nx][nz] = true
                }
                return true
            }
        }
        return false
    }

    fun verifyNeighborhood(
        seeds: List<Long> = listOf(0x554E4B4EL, 0x13572468L, -9876543210123L),
        radius: Int = 3
    ): TopologyAuditReport {
        var edgeMismatches = 0; var stationWallIntrusions = 0
        var eastOk = true; var northOk = true; var orderOk = true; var portalsOk = true
        for (seed in seeds) {
            val coords = ArrayList<ChunkCoord>((radius * 2 + 1) * (radius * 2 + 1))
            for (cx in -radius..radius) for (cz in -radius..radius) coords.add(ChunkCoord(cx, cz))
            val fwdMap = coords.associateWithTo(LinkedHashMap()) { generateChunkLayout(it, seed) }
            val revMap = coords.asReversed().associateWithTo(LinkedHashMap()) { generateChunkLayout(it, seed) }
            for (coord in coords) {
                val f = fwdMap.getValue(coord)
                if (f != revMap.getValue(coord)) orderOk = false
                if (!f.allRequiredPortalsReachable || !verifyUnlockedPortalConnectivity(f)) portalsOk = false
                for (gx in 0 until GRID_DIM) for (gz in 0 until GRID_DIM) {
                    val cell = f.getCell(gx, gz)
                    if (cell.isActive && cell.isExcluded) stationWallIntrusions++
                    if (cell.isActive) {
                        val x0 = f.chunkOriginX + gx * CELL_SIZE; val z0 = f.chunkOriginZ + gz * CELL_SIZE
                        if (overlapsOpen(x0, x0 + CELL_SIZE, z0, z0 + CELL_SIZE, STATION_MIN_X, STATION_MAX_X, STATION_MIN_Z, STATION_MAX_Z) ||
                            overlapsOpen(x0, x0 + CELL_SIZE, z0, z0 + CELL_SIZE, TRACK_CAVE_MIN_X, TRACK_CAVE_MAX_X, TRACK_CAVE_MIN_Z, TRACK_CAVE_MAX_Z) ||
                            overlapsOpen(x0, x0 + CELL_SIZE, z0, z0 + CELL_SIZE, NORTH_ANNEX_MIN_X, NORTH_ANNEX_MAX_X, NORTH_ANNEX_MIN_Z, NORTH_ANNEX_MAX_Z)
                        ) stationWallIntrusions++
                    }
                }
            }
            for (cx in -radius..radius) for (cz in -radius..radius) {
                val cur = fwdMap.getValue(ChunkCoord(cx, cz))
                if (cx < radius) {
                    val east = fwdMap.getValue(ChunkCoord(cx + 1, cz))
                    for (s in 0 until GRID_DIM) if (cur.eastPortals[s] != east.westPortals[s]) edgeMismatches++
                }
                if (cz < radius) {
                    val south = fwdMap.getValue(ChunkCoord(cx, cz + 1))
                    for (s in 0 until GRID_DIM) if (cur.southPortals[s] != south.northPortals[s]) edgeMismatches++
                }
            }
            val c00 = fwdMap.getValue(ChunkCoord(0, 0)); val c0M1 = fwdMap.getValue(ChunkCoord(0, -1))
            val ec = c00.getCell(0, 2)
            if (!c00.westPortals[2] || !ec.isActive || !ec.openW || c00.district != DistrictType.ABANDONED_METRO) eastOk = false
            val nc = c0M1.getCell(0, 3)
            if (!c0M1.westPortals[3] || !nc.isActive || !nc.openW || !nc.openS || !c00.northPortals[0] || !c00.getCell(0, 0).openN || c0M1.district != DistrictType.ABANDONED_METRO) northOk = false
        }
        return TopologyAuditReport(seeds.size, edgeMismatches, stationWallIntrusions, eastOk, northOk, orderOk, portalsOk)
    }
}
