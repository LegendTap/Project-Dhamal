package com.example.world

import com.example.graphics.DistrictMaterialSet
import com.example.graphics.MaterialFactory
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import kotlin.math.abs

data class ChunkBuildOutput(
    val entities: List<WorldRenderEntity>,
    val colliders: List<AabbCollider>,
    val lightAnchors: List<Triple<Double, Double, Double>>
)

object ChunkGeometryBuilder {

    fun buildTunnelChunkGeometry(
        engine: Engine,
        scene: Scene,
        materials: MaterialFactory,
        layout: ChunkLayout,
        lockedDoorStates: Map<String, Boolean>,
        attachToScene: Boolean
    ): ChunkBuildOutput {
        val concreteBatch = MeshBatchBuilder()
        val floorBatch = MeshBatchBuilder()
        val tileBatch = MeshBatchBuilder()
        val pipeBatch = MeshBatchBuilder()
        val lightBatch = MeshBatchBuilder()
        val emergencyBatch = MeshBatchBuilder()
        val greenLedBatch = MeshBatchBuilder()
        val waterBatch = MeshBatchBuilder()

        val colliders = ArrayList<AabbCollider>(64)
        val lights = ArrayList<Triple<Double, Double, Double>>(24)

        val regionId = com.example.world.blueprint.RegionCatalog.regionForChunk(layout.coord.cx, layout.coord.cz).id
        val districtMat: DistrictMaterialSet = materials.forRegion(regionId)
        val originX = layout.chunkOriginX
        val originZ = layout.chunkOriginZ
        val isFlooded = regionId == "FLOODED_INFRASTRUCTURE" || layout.district == DistrictType.FLOODED_MAINTENANCE

        // 1. Render optional 2x2 unified chamber hall if present
        layout.chamber2x2?.let { chamber ->
            buildChamber2x2(
                chamber = chamber,
                layout = layout,
                floorBatch = floorBatch,
                concreteBatch = concreteBatch,
                tileBatch = tileBatch,
                pipeBatch = pipeBatch,
                lightBatch = lightBatch,
                waterBatch = if (isFlooded) waterBatch else null,
                colliders = colliders,
                lights = lights,
                originX = originX,
                originZ = originZ
            )
        }

        // 2. Render remaining active cells (CORRIDOR, MAINTENANCE_ALCOVE, STAIRWELL_STUB)
        for (gx in 0 until ChunkLayoutGenerator.GRID_DIM) {
            for (gz in 0 until ChunkLayoutGenerator.GRID_DIM) {
                val cell = layout.getCell(gx, gz)
                if (!cell.isActive || cell.archetype == CellArchetype.CHAMBER_2X2) continue

                buildStandardOrSpecialCell(
                    cell = cell,
                    floorBatch = floorBatch,
                    concreteBatch = concreteBatch,
                    tileBatch = tileBatch,
                    pipeBatch = pipeBatch,
                    lightBatch = lightBatch,
                    emergencyBatch = emergencyBatch,
                    waterBatch = if (isFlooded) waterBatch else null,
                    colliders = colliders,
                    lights = lights,
                    chunkOriginX = originX,
                    chunkOriginZ = originZ
                )
            }
        }

        // 3. Render LOCKED_BLAST_DOOR bulkheads & colliders (respecting persistent lockedDoorStates)
        for (door in layout.lockedDoors) {
            val isLocked = lockedDoorStates[door.doorId] ?: door.isLocked
            buildBlastDoor(
                door = door,
                isLocked = isLocked,
                concreteBatch = concreteBatch,
                pipeBatch = pipeBatch,
                emergencyBatch = emergencyBatch,
                greenLedBatch = greenLedBatch,
                colliders = colliders,
                originX = originX,
                originZ = originZ
            )
        }

        // 4. Render batched deterministic storytelling props
        for (prop in layout.props) {
            buildProp(
                prop = prop,
                concreteBatch = concreteBatch,
                pipeBatch = pipeBatch,
                lightBatch = lightBatch,
                emergencyBatch = emergencyBatch,
                greenLedBatch = greenLedBatch,
                colliders = colliders
            )
        }

        val spawned = ArrayList<WorldRenderEntity>(8)
        fun emitBatch(
            batch: MeshBatchBuilder,
            mat: MaterialInstance,
            castShadows: Boolean,
            layerMask: Int = com.example.graphics.PlanarWaterMath.WORLD_LAYER_BIT
        ) {
            if (batch.isEmpty) return
            val mesh = batch.build(engine)
            val entity = EntityManager.get().create()
            RenderableManager.Builder(1)
                .boundingBox(mesh.boundingBox)
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, mesh.vertexBuffer, mesh.indexBuffer, 0, mesh.indexCount)
                .material(0, mat)
                .castShadows(castShadows)
                .receiveShadows(true)
                .layerMask(com.example.graphics.PlanarWaterMath.MAIN_VISIBLE_LAYERS, layerMask)
                .build(engine, entity)
            if (attachToScene) {
                scene.addEntity(entity)
            }
            spawned.add(WorldRenderEntity(entity, mesh, originX, 0.0, originZ, castShadows))
        }

        val floorLayer = if (isFlooded) {
            com.example.graphics.PlanarWaterMath.SUB_WATER_FLOOR_LAYER_BIT
        } else {
            com.example.graphics.PlanarWaterMath.WORLD_LAYER_BIT
        }
        emitBatch(floorBatch, districtMat.concreteFloor, false, floorLayer)
        emitBatch(concreteBatch, districtMat.concreteWalls, true)
        emitBatch(tileBatch, districtMat.tileWall, true)
        emitBatch(pipeBatch, districtMat.rustedMetal, true)
        emitBatch(lightBatch, districtMat.lightTube, false)
        emitBatch(emergencyBatch, materials.emergencyLightInstance, false)
        emitBatch(greenLedBatch, materials.statusGreenLedInstance, false)
        districtMat.waterFilm?.let { waterMat ->
            emitBatch(waterBatch, waterMat, false, com.example.graphics.PlanarWaterMath.WATER_LAYER_BIT)
        }

        return ChunkBuildOutput(spawned, colliders, lights)
    }

    private fun buildChamber2x2(
        chamber: Chamber2x2Spec,
        layout: ChunkLayout,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        waterBatch: MeshBatchBuilder?,
        colliders: MutableList<AabbCollider>,
        lights: MutableList<Triple<Double, Double, Double>>,
        originX: Double,
        originZ: Double
    ) {
        val cx = chamber.localCenterX.toFloat()
        val cz = chamber.localCenterZ.toFloat()
        val halfSpan = ChunkLayoutGenerator.CHAMBER_HALF_SPAN.toFloat() // 11.0m
        val ch = ChunkLayoutGenerator.CHAMBER_HEIGHT.toFloat() // 5.2m
        val corrH = ChunkLayoutGenerator.CORRIDOR_HEIGHT.toFloat() // 3.6m
        val halfW = ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH.toFloat() // 2.2m
        val wt = 0.35f

        // Unified floor & ceiling slabs
        floorBatch.addBox(cx, -0.15f, cz, halfSpan * 2f + 0.70f, 0.30f, halfSpan * 2f + 0.70f, 0.32f)
        concreteBatch.addBox(cx, ch + 0.15f, cz, halfSpan * 2f + 0.70f, 0.30f, halfSpan * 2f + 0.70f, 0.28f)
        waterBatch?.addBox(cx, 0.019f, cz, halfSpan * 2f - 0.10f, 0.014f, halfSpan * 2f - 0.10f, 0.25f)

        // Transverse ceiling structural girders + industrial conduits
        for (beamZ in listOf(-4.5f, 4.5f)) {
            concreteBatch.addBox(cx, ch - 0.25f, cz + beamZ, halfSpan * 2f, 0.50f, 0.55f, 0.4f)
            pipeBatch.addCylinder(cx, ch - 0.65f, cz + beamZ, 0.14f, halfSpan * 2f, Axis.X, 8, 0.4f)
        }

        // 4 monumental concrete pillars inside the 2x2 hall
        for (pxSign in listOf(-1f, 1f)) {
            for (pzSign in listOf(-1f, 1f)) {
                val px = cx + pxSign * 4.5f
                val pz = cz + pzSign * 4.5f
                concreteBatch.addBox(px, ch * 0.5f, pz, 0.90f, ch, 0.90f, 0.45f)
                concreteBatch.addBox(px, 0.25f, pz, 1.15f, 0.50f, 1.15f, 0.45f)
                colliders.add(
                    AabbCollider(
                        originX + px - 0.52,
                        originX + px + 0.52,
                        originZ + pz - 0.52,
                        originZ + pz + 0.52,
                        "chamber_pillar"
                    )
                )
            }
        }

        // Center & flank fluorescent lighting fixtures
        lightBatch.addBox(cx, ch - 0.06f, cz, 0.30f, 0.08f, 3.2f, 1.0f)
        lights.add(Triple(originX + cx, originYLight(ch), originZ + cz))
        for (dx in listOf(-5.5f, 5.5f)) {
            lightBatch.addBox(cx + dx, ch - 0.06f, cz, 0.26f, 0.08f, 2.6f, 1.0f)
            lights.add(Triple(originX + cx + dx, originYLight(ch), originZ + cz))
        }

        // Corner columns at +-11.175
        for (sx in listOf(-1f, 1f)) {
            for (sz in listOf(-1f, 1f)) {
                concreteBatch.addBox(cx + sx * (halfSpan + wt * 0.5f), ch * 0.5f, cz + sz * (halfSpan + wt * 0.5f), wt, ch, wt, 0.4f)
            }
        }

        // Helper for the 2 bays on each of the 4 chamber perimeter walls
        val bx = chamber.baseGx
        val bz = chamber.baseGz
        val stubLen = 5.0f // 11.0m -> 16.0m outer cell boundary
        val stubMid = halfSpan + stubLen * 0.5f // 13.5m

        fun buildWallPairAlongX(wallZ: Float, collZMin: Double, collZMax: Double, openLeft: Boolean, openRight: Boolean, stubZ: Float, stubOpenN: Boolean, stubOpenS: Boolean) {
            // Corner jambs [-11.0..-10.2] & [10.2..11.0], center pier [-5.8..5.8]
            tileBatch.addBox(cx - 10.6f, ch * 0.5f, wallZ, 0.8f, ch, wt, 0.4f)
            colliders.add(AabbCollider(originX + cx - 11.0, originX + cx - 10.2, collZMin, collZMax, "chamber_wall"))
            tileBatch.addBox(cx, ch * 0.5f, wallZ, 11.6f, ch, wt, 0.4f)
            colliders.add(AabbCollider(originX + cx - 5.8, originX + cx + 5.8, collZMin, collZMax, "chamber_wall"))
            tileBatch.addBox(cx + 10.6f, ch * 0.5f, wallZ, 0.8f, ch, wt, 0.4f)
            colliders.add(AabbCollider(originX + cx + 10.2, originX + cx + 11.0, collZMin, collZMax, "chamber_wall"))

            // Bay -8.0 ([-10.2..-5.8])
            if (openLeft) {
                concreteBatch.addBox(cx - 8.0f, (corrH + ch) * 0.5f, wallZ, halfW * 2f, ch - corrH, wt, 0.4f)
                addTunnelSegment(
                    cx - 8.0f, stubZ, stubLen, alongZ = true, halfW = halfW,
                    floorBatch = floorBatch, concreteBatch = concreteBatch, tileBatch = tileBatch,
                    pipeBatch = pipeBatch, lightBatch = lightBatch, waterBatch = waterBatch,
                    colliders = colliders, lights = lights, originWorldX = originX, originWorldZ = originZ,
                    openNorth = stubOpenN, openSouth = stubOpenS, openEast = false, openWest = false
                )
            } else {
                tileBatch.addBox(cx - 8.0f, ch * 0.5f, wallZ, halfW * 2f, ch, wt, 0.4f)
                colliders.add(AabbCollider(originX + cx - 10.2, originX + cx - 5.8, collZMin, collZMax, "chamber_wall"))
            }

            // Bay +8.0 ([+5.8..+10.2])
            if (openRight) {
                concreteBatch.addBox(cx + 8.0f, (corrH + ch) * 0.5f, wallZ, halfW * 2f, ch - corrH, wt, 0.4f)
                addTunnelSegment(
                    cx + 8.0f, stubZ, stubLen, alongZ = true, halfW = halfW,
                    floorBatch = floorBatch, concreteBatch = concreteBatch, tileBatch = tileBatch,
                    pipeBatch = pipeBatch, lightBatch = lightBatch, waterBatch = waterBatch,
                    colliders = colliders, lights = lights, originWorldX = originX, originWorldZ = originZ,
                    openNorth = stubOpenN, openSouth = stubOpenS, openEast = false, openWest = false
                )
            } else {
                tileBatch.addBox(cx + 8.0f, ch * 0.5f, wallZ, halfW * 2f, ch, wt, 0.4f)
                colliders.add(AabbCollider(originX + cx + 5.8, originX + cx + 10.2, collZMin, collZMax, "chamber_wall"))
            }
        }

        fun buildWallPairAlongZ(wallX: Float, collXMin: Double, collXMax: Double, openNorthBay: Boolean, openSouthBay: Boolean, stubX: Float, stubOpenE: Boolean, stubOpenW: Boolean) {
            tileBatch.addBox(wallX, ch * 0.5f, cz - 10.6f, wt, ch, 0.8f, 0.4f)
            colliders.add(AabbCollider(collXMin, collXMax, originZ + cz - 11.0, originZ + cz - 10.2, "chamber_wall"))
            tileBatch.addBox(wallX, ch * 0.5f, cz, wt, ch, 11.6f, 0.4f)
            colliders.add(AabbCollider(collXMin, collXMax, originZ + cz - 5.8, originZ + cz + 5.8, "chamber_wall"))
            tileBatch.addBox(wallX, ch * 0.5f, cz + 10.6f, wt, ch, 0.8f, 0.4f)
            colliders.add(AabbCollider(collXMin, collXMax, originZ + cz + 10.2, originZ + cz + 11.0, "chamber_wall"))

            if (openNorthBay) {
                concreteBatch.addBox(wallX, (corrH + ch) * 0.5f, cz - 8.0f, wt, ch - corrH, halfW * 2f, 0.4f)
                addTunnelSegment(
                    stubX, cz - 8.0f, stubLen, alongZ = false, halfW = halfW,
                    floorBatch = floorBatch, concreteBatch = concreteBatch, tileBatch = tileBatch,
                    pipeBatch = pipeBatch, lightBatch = lightBatch, waterBatch = waterBatch,
                    colliders = colliders, lights = lights, originWorldX = originX, originWorldZ = originZ,
                    openNorth = false, openSouth = false, openEast = stubOpenE, openWest = stubOpenW
                )
            } else {
                tileBatch.addBox(wallX, ch * 0.5f, cz - 8.0f, wt, ch, halfW * 2f, 0.4f)
                colliders.add(AabbCollider(collXMin, collXMax, originZ + cz - 10.2, originZ + cz - 5.8, "chamber_wall"))
            }

            if (openSouthBay) {
                concreteBatch.addBox(wallX, (corrH + ch) * 0.5f, cz + 8.0f, wt, ch - corrH, halfW * 2f, 0.4f)
                addTunnelSegment(
                    stubX, cz + 8.0f, stubLen, alongZ = false, halfW = halfW,
                    floorBatch = floorBatch, concreteBatch = concreteBatch, tileBatch = tileBatch,
                    pipeBatch = pipeBatch, lightBatch = lightBatch, waterBatch = waterBatch,
                    colliders = colliders, lights = lights, originWorldX = originX, originWorldZ = originZ,
                    openNorth = false, openSouth = false, openEast = stubOpenE, openWest = stubOpenW
                )
            } else {
                tileBatch.addBox(wallX, ch * 0.5f, cz + 8.0f, wt, ch, halfW * 2f, 0.4f)
                colliders.add(AabbCollider(collXMin, collXMax, originZ + cz + 5.8, originZ + cz + 10.2, "chamber_wall"))
            }
        }

        // North wall
        buildWallPairAlongX(
            wallZ = cz - halfSpan - wt * 0.5f,
            collZMin = originZ + cz - halfSpan - wt,
            collZMax = originZ + cz - halfSpan,
            openLeft = layout.getCell(bx, bz).openN,
            openRight = layout.getCell(bx + 1, bz).openN,
            stubZ = cz - stubMid,
            stubOpenN = true,
            stubOpenS = true
        )
        // South wall
        buildWallPairAlongX(
            wallZ = cz + halfSpan + wt * 0.5f,
            collZMin = originZ + cz + halfSpan,
            collZMax = originZ + cz + halfSpan + wt,
            openLeft = layout.getCell(bx, bz + 1).openS,
            openRight = layout.getCell(bx + 1, bz + 1).openS,
            stubZ = cz + stubMid,
            stubOpenN = true,
            stubOpenS = true
        )
        // West wall
        buildWallPairAlongZ(
            wallX = cx - halfSpan - wt * 0.5f,
            collXMin = originX + cx - halfSpan - wt,
            collXMax = originX + cx - halfSpan,
            openNorthBay = layout.getCell(bx, bz).openW,
            openSouthBay = layout.getCell(bx, bz + 1).openW,
            stubX = cx - stubMid,
            stubOpenE = true,
            stubOpenW = true
        )
        // East wall
        buildWallPairAlongZ(
            wallX = cx + halfSpan + wt * 0.5f,
            collXMin = originX + cx + halfSpan,
            collXMax = originX + cx + halfSpan + wt,
            openNorthBay = layout.getCell(bx + 1, bz).openE,
            openSouthBay = layout.getCell(bx + 1, bz + 1).openE,
            stubX = cx + stubMid,
            stubOpenE = true,
            stubOpenW = true
        )
    }

    private fun originYLight(ch: Float): Double = (ch - 0.55f).toDouble()

    private fun buildStandardOrSpecialCell(
        cell: TunnelCellLayout,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        emergencyBatch: MeshBatchBuilder,
        waterBatch: MeshBatchBuilder?,
        colliders: MutableList<AabbCollider>,
        lights: MutableList<Triple<Double, Double, Double>>,
        chunkOriginX: Double,
        chunkOriginZ: Double
    ) {
        val localX = cell.localCenterX.toFloat()
        val localZ = cell.localCenterZ.toFloat()
        val halfW = ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH.toFloat()
        val h = ChunkLayoutGenerator.CORRIDOR_HEIGHT.toFloat()
        val wt = 0.35f
        val cellSize = ChunkLayoutGenerator.CELL_SIZE.toFloat()
        val armLen = (cellSize * 0.5f) - halfW

        floorBatch.addBox(localX, -0.15f, localZ, halfW * 2f + 0.7f, 0.30f, halfW * 2f + 0.7f, 0.4f)
        concreteBatch.addBox(localX, h + 0.15f, localZ, halfW * 2f + 0.7f, 0.30f, halfW * 2f + 0.7f, 0.4f)
        waterBatch?.addBox(localX, 0.019f, localZ, halfW * 2f - 0.06f, 0.014f, halfW * 2f - 0.06f, 0.35f)
        lightBatch.addBox(localX, h - 0.05f, localZ, 0.8f, 0.06f, 0.8f, 1.0f)
        lights.add(Triple(chunkOriginX + localX, h - 0.45, chunkOriginZ + localZ))

        fun emitClosedOrSpecial(side: CardinalSide) {
            when {
                cell.archetype == CellArchetype.STAIRWELL_STUB && cell.alcoveSide == side -> {
                    buildStairwellStub(
                        localX, localZ, side, halfW, h, wt,
                        floorBatch, concreteBatch, tileBatch, pipeBatch, emergencyBatch,
                        colliders, chunkOriginX, chunkOriginZ
                    )
                }
                cell.archetype == CellArchetype.MAINTENANCE_ALCOVE && cell.alcoveSide == side -> {
                    buildMaintenanceAlcove(
                        localX, localZ, side, halfW, h, wt,
                        floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch, waterBatch,
                        colliders, chunkOriginX, chunkOriginZ
                    )
                }
                else -> {
                    when (side) {
                        CardinalSide.NORTH -> {
                            tileBatch.addBox(localX, h * 0.5f, localZ - halfW - wt * 0.5f, halfW * 2f, h, wt, 0.4f)
                            colliders.add(AabbCollider(chunkOriginX + localX - halfW, chunkOriginX + localX + halfW, chunkOriginZ + localZ - halfW - wt, chunkOriginZ + localZ - halfW))
                        }
                        CardinalSide.SOUTH -> {
                            tileBatch.addBox(localX, h * 0.5f, localZ + halfW + wt * 0.5f, halfW * 2f, h, wt, 0.4f)
                            colliders.add(AabbCollider(chunkOriginX + localX - halfW, chunkOriginX + localX + halfW, chunkOriginZ + localZ + halfW, chunkOriginZ + localZ + halfW + wt))
                        }
                        CardinalSide.WEST -> {
                            tileBatch.addBox(localX - halfW - wt * 0.5f, h * 0.5f, localZ, wt, h, halfW * 2f, 0.4f)
                            colliders.add(AabbCollider(chunkOriginX + localX - halfW - wt, chunkOriginX + localX - halfW, chunkOriginZ + localZ - halfW, chunkOriginZ + localZ + halfW))
                        }
                        CardinalSide.EAST -> {
                            tileBatch.addBox(localX + halfW + wt * 0.5f, h * 0.5f, localZ, wt, h, halfW * 2f, 0.4f)
                            colliders.add(AabbCollider(chunkOriginX + localX + halfW, chunkOriginX + localX + halfW + wt, chunkOriginZ + localZ - halfW, chunkOriginZ + localZ + halfW))
                        }
                    }
                }
            }
        }

        if (!cell.openN) emitClosedOrSpecial(CardinalSide.NORTH) else addTunnelSegment(
            localX, localZ - halfW - armLen * 0.5f, armLen, alongZ = true, halfW = halfW,
            floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch, waterBatch,
            colliders, lights, chunkOriginX, chunkOriginZ,
            openNorth = true, openSouth = true, openEast = false, openWest = false
        )
        if (!cell.openS) emitClosedOrSpecial(CardinalSide.SOUTH) else addTunnelSegment(
            localX, localZ + halfW + armLen * 0.5f, armLen, alongZ = true, halfW = halfW,
            floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch, waterBatch,
            colliders, lights, chunkOriginX, chunkOriginZ,
            openNorth = true, openSouth = true, openEast = false, openWest = false
        )
        if (!cell.openW) emitClosedOrSpecial(CardinalSide.WEST) else addTunnelSegment(
            localX - halfW - armLen * 0.5f, localZ, armLen, alongZ = false, halfW = halfW,
            floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch, waterBatch,
            colliders, lights, chunkOriginX, chunkOriginZ,
            openNorth = false, openSouth = false, openEast = true, openWest = true
        )
        if (!cell.openE) emitClosedOrSpecial(CardinalSide.EAST) else addTunnelSegment(
            localX + halfW + armLen * 0.5f, localZ, armLen, alongZ = false, halfW = halfW,
            floorBatch, concreteBatch, tileBatch, pipeBatch, lightBatch, waterBatch,
            colliders, lights, chunkOriginX, chunkOriginZ,
            openNorth = false, openSouth = false, openEast = true, openWest = true
        )
    }

    private fun buildMaintenanceAlcove(
        lx: Float,
        lz: Float,
        side: CardinalSide,
        halfW: Float,
        h: Float,
        wt: Float,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        waterBatch: MeshBatchBuilder?,
        colliders: MutableList<AabbCollider>,
        originX: Double,
        originZ: Double
    ) {
        val depth = 2.0f
        val bayHalfW = 1.6f
        val alongZ = side == CardinalSide.NORTH || side == CardinalSide.SOUTH
        val midDist = halfW + depth * 0.5f
        val backDist = halfW + depth
        val cx = lx + side.dx * midDist
        val cz = lz + side.dz * midDist

        // Cheek pilasters narrowing 4.4m -> 3.2m
        if (alongZ) {
            concreteBatch.addBox(lx - 1.9f, h * 0.5f, lz + side.dz * (halfW + wt * 0.5f), 0.6f, h, wt, 0.4f)
            concreteBatch.addBox(lx + 1.9f, h * 0.5f, lz + side.dz * (halfW + wt * 0.5f), 0.6f, h, wt, 0.4f)
            floorBatch.addBox(cx, -0.15f, cz, bayHalfW * 2f + 0.7f, 0.30f, depth, 0.4f)
            waterBatch?.addBox(cx, 0.019f, cz, bayHalfW * 2f - 0.1f, 0.014f, depth - 0.08f, 0.35f)
            concreteBatch.addBox(cx, h - 0.15f, cz, bayHalfW * 2f + 0.7f, 0.30f, depth, 0.4f)
            tileBatch.addBox(cx - bayHalfW - wt * 0.5f, h * 0.5f, cz, wt, h, depth, 0.4f)
            tileBatch.addBox(cx + bayHalfW + wt * 0.5f, h * 0.5f, cz, wt, h, depth, 0.4f)
            tileBatch.addBox(cx, h * 0.5f, lz + side.dz * (backDist + wt * 0.5f), bayHalfW * 2f + wt * 2f, h, wt, 0.4f)
            lightBatch.addBox(cx, h - 0.34f, cz, 1.4f, 0.05f, 0.16f, 1.0f)
            pipeBatch.addCylinder(cx, h - 0.55f, cz, 0.09f, bayHalfW * 2f, Axis.X, 8, 0.5f)

            val zMin = minOf(originZ + lz + side.dz * halfW, originZ + lz + side.dz * backDist)
            val zMax = maxOf(originZ + lz + side.dz * halfW, originZ + lz + side.dz * backDist)
            colliders.add(AabbCollider(originX + cx - bayHalfW - wt, originX + cx - bayHalfW, zMin, zMax, "alcove_w"))
            colliders.add(AabbCollider(originX + cx + bayHalfW, originX + cx + bayHalfW + wt, zMin, zMax, "alcove_e"))
            val bz0 = originZ + lz + side.dz * backDist
            colliders.add(AabbCollider(originX + cx - bayHalfW - wt, originX + cx + bayHalfW + wt, minOf(bz0, bz0 + side.dz * wt), maxOf(bz0, bz0 + side.dz * wt), "alcove_back"))
        } else {
            concreteBatch.addBox(lx + side.dx * (halfW + wt * 0.5f), h * 0.5f, lz - 1.9f, wt, h, 0.6f, 0.4f)
            concreteBatch.addBox(lx + side.dx * (halfW + wt * 0.5f), h * 0.5f, lz + 1.9f, wt, h, 0.6f, 0.4f)
            floorBatch.addBox(cx, -0.15f, cz, depth, 0.30f, bayHalfW * 2f + 0.7f, 0.4f)
            waterBatch?.addBox(cx, 0.019f, cz, depth - 0.08f, 0.014f, bayHalfW * 2f - 0.1f, 0.35f)
            concreteBatch.addBox(cx, h - 0.15f, cz, depth, 0.30f, bayHalfW * 2f + 0.7f, 0.4f)
            tileBatch.addBox(cx, h * 0.5f, cz - bayHalfW - wt * 0.5f, depth, h, wt, 0.4f)
            tileBatch.addBox(cx, h * 0.5f, cz + bayHalfW + wt * 0.5f, depth, h, wt, 0.4f)
            tileBatch.addBox(lx + side.dx * (backDist + wt * 0.5f), h * 0.5f, cz, wt, h, bayHalfW * 2f + wt * 2f, 0.4f)
            lightBatch.addBox(cx, h - 0.34f, cz, 0.16f, 0.05f, 1.4f, 1.0f)
            pipeBatch.addCylinder(cx, h - 0.55f, cz, 0.09f, bayHalfW * 2f, Axis.Z, 8, 0.5f)

            val xMin = minOf(originX + lx + side.dx * halfW, originX + lx + side.dx * backDist)
            val xMax = maxOf(originX + lx + side.dx * halfW, originX + lx + side.dx * backDist)
            colliders.add(AabbCollider(xMin, xMax, originZ + cz - bayHalfW - wt, originZ + cz - bayHalfW, "alcove_n"))
            colliders.add(AabbCollider(xMin, xMax, originZ + cz + bayHalfW, originZ + cz + bayHalfW + wt, "alcove_s"))
            val bx0 = originX + lx + side.dx * backDist
            colliders.add(AabbCollider(minOf(bx0, bx0 + side.dx * wt), maxOf(bx0, bx0 + side.dx * wt), originZ + cz - bayHalfW - wt, originZ + cz + bayHalfW + wt, "alcove_back"))
        }
    }

    private fun buildStairwellStub(
        lx: Float,
        lz: Float,
        side: CardinalSide,
        halfW: Float,
        h: Float,
        wt: Float,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        emergencyBatch: MeshBatchBuilder,
        colliders: MutableList<AabbCollider>,
        originX: Double,
        originZ: Double
    ) {
        val alongZ = side == CardinalSide.NORTH || side == CardinalSide.SOUTH
        val bayHalfW = 1.65f
        val depth = 3.5f // stays within 2.2 + 3.5 = 5.7m < 8.0m cell half-size
        val midDist = halfW + depth * 0.5f
        val cx = lx + side.dx * midDist
        val cz = lz + side.dz * midDist

        // Frame jambs, side walls, dark shaft ceiling & back wall
        if (alongZ) {
            concreteBatch.addBox(lx - 1.92f, h * 0.5f, lz + side.dz * (halfW + wt * 0.5f), 0.56f, h, wt, 0.4f)
            concreteBatch.addBox(lx + 1.92f, h * 0.5f, lz + side.dz * (halfW + wt * 0.5f), 0.56f, h, wt, 0.4f)
            concreteBatch.addBox(cx, h - 0.15f, cz, bayHalfW * 2f + 0.7f, 0.30f, depth, 0.4f)
            tileBatch.addBox(cx - bayHalfW - wt * 0.5f, h * 0.5f - 0.5f, cz, wt, h + 1.0f, depth, 0.4f)
            tileBatch.addBox(cx + bayHalfW + wt * 0.5f, h * 0.5f - 0.5f, cz, wt, h + 1.0f, depth, 0.4f)
            concreteBatch.addBox(cx, h * 0.5f - 0.7f, lz + side.dz * (halfW + depth + wt * 0.5f), bayHalfW * 2f + wt * 2f, h + 1.4f, wt, 0.4f)

            // 5 descending concrete stair treads behind the grate
            for (step in 0 until 5) {
                val sd = halfW + 0.45f + step * 0.62f
                val stepY = -0.14f - step * 0.28f
                floorBatch.addBox(cx, stepY, lz + side.dz * sd, bayHalfW * 2f, 0.28f, 0.64f, 0.4f)
            }

            // Rusted metal security gate across threshold (bars + top/mid rails + red locked bar)
            val gateZ = lz + side.dz * (halfW + 0.22f)
            pipeBatch.addBox(cx, 2.75f, gateZ, bayHalfW * 2f, 0.14f, 0.12f, 0.5f)
            pipeBatch.addBox(cx, 1.35f, gateZ, bayHalfW * 2f, 0.10f, 0.10f, 0.5f)
            for (b in -3..3) {
                pipeBatch.addBox(cx + b * 0.46f, 1.40f, gateZ, 0.06f, 2.80f, 0.08f, 0.5f)
            }
            emergencyBatch.addBox(cx, 3.05f, lz + side.dz * (halfW + 0.10f), 1.6f, 0.08f, 0.10f, 1.0f)

            colliders.add(
                AabbCollider(
                    originX + cx - halfW,
                    originX + cx + halfW,
                    minOf(originZ + gateZ - 0.25, originZ + gateZ + 0.25),
                    maxOf(originZ + gateZ - 0.25, originZ + gateZ + 0.25),
                    "stairwell_grate"
                )
            )
        } else {
            concreteBatch.addBox(lx + side.dx * (halfW + wt * 0.5f), h * 0.5f, lz - 1.92f, wt, h, 0.56f, 0.4f)
            concreteBatch.addBox(lx + side.dx * (halfW + wt * 0.5f), h * 0.5f, lz + 1.92f, wt, h, 0.56f, 0.4f)
            concreteBatch.addBox(cx, h - 0.15f, cz, depth, 0.30f, bayHalfW * 2f + 0.7f, 0.4f)
            tileBatch.addBox(cx, h * 0.5f - 0.5f, cz - bayHalfW - wt * 0.5f, depth, h + 1.0f, wt, 0.4f)
            tileBatch.addBox(cx, h * 0.5f - 0.5f, cz + bayHalfW + wt * 0.5f, depth, h + 1.0f, wt, 0.4f)
            concreteBatch.addBox(lx + side.dx * (halfW + depth + wt * 0.5f), h * 0.5f - 0.7f, cz, wt, h + 1.4f, bayHalfW * 2f + wt * 2f, 0.4f)

            for (step in 0 until 5) {
                val sd = halfW + 0.45f + step * 0.62f
                val stepY = -0.14f - step * 0.28f
                floorBatch.addBox(lx + side.dx * sd, stepY, cz, 0.64f, 0.28f, bayHalfW * 2f, 0.4f)
            }

            val gateX = lx + side.dx * (halfW + 0.22f)
            pipeBatch.addBox(gateX, 2.75f, cz, 0.12f, 0.14f, bayHalfW * 2f, 0.5f)
            pipeBatch.addBox(gateX, 1.35f, cz, 0.10f, 0.10f, bayHalfW * 2f, 0.5f)
            for (b in -3..3) {
                pipeBatch.addBox(gateX, 1.40f, cz + b * 0.46f, 0.08f, 2.80f, 0.06f, 0.5f)
            }
            emergencyBatch.addBox(lx + side.dx * (halfW + 0.10f), 3.05f, cz, 0.10f, 0.08f, 1.6f, 1.0f)

            colliders.add(
                AabbCollider(
                    minOf(originX + gateX - 0.25, originX + gateX + 0.25),
                    maxOf(originX + gateX - 0.25, originX + gateX + 0.25),
                    originZ + cz - halfW,
                    originZ + cz + halfW,
                    "stairwell_grate"
                )
            )
        }
    }

    private fun buildBlastDoor(
        door: LockedDoorPlacement,
        isLocked: Boolean,
        concreteBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        emergencyBatch: MeshBatchBuilder,
        greenLedBatch: MeshBatchBuilder,
        colliders: MutableList<AabbCollider>,
        originX: Double,
        originZ: Double
    ) {
        val dx = door.localX.toFloat()
        val dz = door.localZ.toFloat()
        val h = ChunkLayoutGenerator.CORRIDOR_HEIGHT.toFloat()
        val halfW = ChunkLayoutGenerator.CORRIDOR_HALF_WIDTH.toFloat()

        if (door.axis == EdgeAxis.EAST_WEST) {
            // Heavy frame jambs & lintel spanning Z across corridor
            concreteBatch.addBox(dx, h * 0.5f, dz - halfW + 0.16f, 0.54f, h, 0.32f, 0.45f)
            concreteBatch.addBox(dx, h * 0.5f, dz + halfW - 0.16f, 0.54f, h, 0.32f, 0.45f)
            concreteBatch.addBox(dx, h - 0.25f, dz, 0.54f, 0.50f, halfW * 2f, 0.45f)

            if (isLocked) {
                pipeBatch.addBox(dx, 1.55f, dz, 0.24f, 3.10f, 3.80f, 0.45f)
                pipeBatch.addBox(dx, 1.55f, dz, 0.34f, 0.24f, 3.80f, 0.55f)
                emergencyBatch.addBox(dx, 2.55f, dz, 0.38f, 0.10f, 1.40f, 1.0f)
                colliders.add(
                    AabbCollider(
                        originX + dx - 0.26,
                        originX + dx + 0.26,
                        originZ + dz - halfW,
                        originZ + dz + halfW,
                        door.doorId
                    )
                )
            } else {
                greenLedBatch.addBox(dx, 3.25f, dz, 0.58f, 0.08f, 0.80f, 1.0f)
            }
        } else {
            concreteBatch.addBox(dx - halfW + 0.16f, h * 0.5f, dz, 0.32f, h, 0.54f, 0.45f)
            concreteBatch.addBox(dx + halfW - 0.16f, h * 0.5f, dz, 0.32f, h, 0.54f, 0.45f)
            concreteBatch.addBox(dx, h - 0.25f, dz, halfW * 2f, 0.50f, 0.54f, 0.45f)

            if (isLocked) {
                pipeBatch.addBox(dx, 1.55f, dz, 3.80f, 3.10f, 0.24f, 0.45f)
                pipeBatch.addBox(dx, 1.55f, dz, 3.80f, 0.24f, 0.34f, 0.55f)
                emergencyBatch.addBox(dx, 2.55f, dz, 1.40f, 0.10f, 0.38f, 1.0f)
                colliders.add(
                    AabbCollider(
                        originX + dx - halfW,
                        originX + dx + halfW,
                        originZ + dz - 0.26,
                        originZ + dz + 0.26,
                        door.doorId
                    )
                )
            } else {
                greenLedBatch.addBox(dx, 3.25f, dz, 0.80f, 0.08f, 0.58f, 1.0f)
            }
        }
    }

    private fun buildProp(
        prop: ChunkPropPlacement,
        concreteBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        emergencyBatch: MeshBatchBuilder,
        greenLedBatch: MeshBatchBuilder,
        colliders: MutableList<AabbCollider>
    ) {
        val lx = prop.localX.toFloat()
        val ly = prop.localY.toFloat()
        val lz = prop.localZ.toFloat()
        val alongX = abs(prop.yawRad) < 0.4f || abs(prop.yawRad - kotlin.math.PI.toFloat()) < 0.4f

        when (prop.type) {
            PropType.BENCH -> {
                addBenchProp(lx, 0f, lz, alongX = true, concreteBatch = concreteBatch, metalBatch = pipeBatch)
                if (prop.hasCollider) {
                    colliders.add(
                        AabbCollider(
                            prop.worldX - 1.15,
                            prop.worldX + 1.15,
                            prop.worldZ - 0.38,
                            prop.worldZ + 0.38,
                            prop.entityKey
                        )
                    )
                }
            }
            PropType.CEILING_SIGN -> {
                addCeilingSignProp(lx, ly, lz, spanAlongZ = !alongX, ceilingY = ly + 0.65f, metalBatch = pipeBatch, glowBatch = lightBatch)
            }
            PropType.BREAKER_CABINET -> {
                val sx = if (alongX) 0.78f else 0.24f
                val sz = if (alongX) 0.24f else 0.78f
                pipeBatch.addBox(lx, ly, lz, sx, 1.25f, sz, 0.5f)
                val ledBatch = if (prop.district == DistrictType.DEEP_BUNKER) emergencyBatch else greenLedBatch
                ledBatch.addBox(lx, ly + 0.38f, lz, sx * 0.25f + 0.04f, 0.08f, sz * 0.25f + 0.04f, 1.0f)
            }
            PropType.BARRICADE_CRATE -> {
                val sx = if (alongX) 1.25f else 0.62f
                val sz = if (alongX) 0.62f else 1.25f
                concreteBatch.addBox(lx, 0.40f, lz, sx, 0.80f, sz, 0.5f)
                pipeBatch.addBox(lx, 0.84f, lz, sx * 0.85f, 0.12f, sz * 0.85f, 0.5f)
                if (prop.hasCollider) {
                    colliders.add(
                        AabbCollider(
                            prop.worldX - sx * 0.52,
                            prop.worldX + sx * 0.52,
                            prop.worldZ - sz * 0.52,
                            prop.worldZ + sz * 0.52,
                            prop.entityKey
                        )
                    )
                }
            }
        }
    }

    fun addBenchProp(
        cx: Float,
        baseY: Float,
        cz: Float,
        alongX: Boolean,
        concreteBatch: MeshBatchBuilder,
        metalBatch: MeshBatchBuilder
    ) {
        if (alongX) {
            concreteBatch.addBox(cx - 0.78f, baseY + 0.20f, cz, 0.22f, 0.40f, 0.62f, 0.5f)
            concreteBatch.addBox(cx + 0.78f, baseY + 0.20f, cz, 0.22f, 0.40f, 0.62f, 0.5f)
            metalBatch.addBox(cx, baseY + 0.44f, cz, 2.20f, 0.08f, 0.66f, 0.5f)
        } else {
            concreteBatch.addBox(cx, baseY + 0.20f, cz - 0.78f, 0.62f, 0.40f, 0.22f, 0.5f)
            concreteBatch.addBox(cx, baseY + 0.20f, cz + 0.78f, 0.62f, 0.40f, 0.22f, 0.5f)
            metalBatch.addBox(cx, baseY + 0.44f, cz, 0.66f, 0.08f, 2.20f, 0.5f)
        }
    }

    fun addCeilingSignProp(
        cx: Float,
        cy: Float,
        cz: Float,
        spanAlongZ: Boolean,
        ceilingY: Float,
        metalBatch: MeshBatchBuilder,
        glowBatch: MeshBatchBuilder
    ) {
        val rodH = (ceilingY - cy).coerceAtLeast(0.25f)
        val rodCenterY = cy + rodH * 0.5f
        if (spanAlongZ) {
            metalBatch.addBox(cx, cy, cz, 0.08f, 0.42f, 2.20f, 0.5f)
            glowBatch.addBox(cx, cy - 0.16f, cz, 0.11f, 0.06f, 1.90f, 1.0f)
            metalBatch.addCylinder(cx, rodCenterY, cz - 0.85f, 0.03f, rodH, Axis.Y, 6, 0.5f)
            metalBatch.addCylinder(cx, rodCenterY, cz + 0.85f, 0.03f, rodH, Axis.Y, 6, 0.5f)
        } else {
            metalBatch.addBox(cx, cy, cz, 2.20f, 0.42f, 0.08f, 0.5f)
            glowBatch.addBox(cx, cy - 0.16f, cz, 1.90f, 0.06f, 0.11f, 1.0f)
            metalBatch.addCylinder(cx - 0.85f, rodCenterY, cz, 0.03f, rodH, Axis.Y, 6, 0.5f)
            metalBatch.addCylinder(cx + 0.85f, rodCenterY, cz, 0.03f, rodH, Axis.Y, 6, 0.5f)
        }
    }

    fun addTunnelSegment(
        cx: Float,
        cz: Float,
        length: Float,
        alongZ: Boolean,
        halfW: Float,
        floorBatch: MeshBatchBuilder,
        concreteBatch: MeshBatchBuilder,
        tileBatch: MeshBatchBuilder,
        pipeBatch: MeshBatchBuilder,
        lightBatch: MeshBatchBuilder,
        waterBatch: MeshBatchBuilder?,
        colliders: MutableList<AabbCollider>,
        lights: MutableList<Triple<Double, Double, Double>>,
        originWorldX: Double,
        originWorldZ: Double,
        openNorth: Boolean,
        openSouth: Boolean,
        openEast: Boolean,
        openWest: Boolean
    ) {
        val h = 3.6f
        val wallThick = 0.35f
        val width = halfW * 2f

        if (alongZ) {
            floorBatch.addBox(cx, -0.15f, cz, width + wallThick * 2f, 0.30f, length, 0.4f)
            concreteBatch.addBox(cx, h + 0.15f, cz, width + wallThick * 2f, 0.30f, length, 0.4f)
            waterBatch?.addBox(cx, 0.019f, cz, width - 0.06f, 0.014f, length, 0.35f)
            if (!openWest) {
                tileBatch.addBox(cx - halfW - wallThick * 0.5f, h * 0.5f, cz, wallThick, h, length, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx - halfW - wallThick,
                        originWorldX + cx - halfW,
                        originWorldZ + cz - length * 0.5,
                        originWorldZ + cz + length * 0.5,
                        "tunnel_w"
                    )
                )
            }
            if (!openEast) {
                tileBatch.addBox(cx + halfW + wallThick * 0.5f, h * 0.5f, cz, wallThick, h, length, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx + halfW,
                        originWorldX + cx + halfW + wallThick,
                        originWorldZ + cz - length * 0.5,
                        originWorldZ + cz + length * 0.5,
                        "tunnel_e"
                    )
                )
            }
            pipeBatch.addCylinder(cx - halfW + 0.25f, h - 0.35f, cz, 0.11f, length, Axis.Z, 8, 0.5f)
            lightBatch.addBox(cx, h - 0.05f, cz, 0.20f, 0.06f, 1.8f, 1.0f)
            lights.add(Triple(originWorldX + cx, h - 0.45, originWorldZ + cz))
        } else {
            floorBatch.addBox(cx, -0.15f, cz, length, 0.30f, width + wallThick * 2f, 0.4f)
            concreteBatch.addBox(cx, h + 0.15f, cz, length, 0.30f, width + wallThick * 2f, 0.4f)
            waterBatch?.addBox(cx, 0.019f, cz, length, 0.014f, width - 0.06f, 0.35f)
            if (!openNorth) {
                tileBatch.addBox(cx, h * 0.5f, cz - halfW - wallThick * 0.5f, length, h, wallThick, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx - length * 0.5,
                        originWorldX + cx + length * 0.5,
                        originWorldZ + cz - halfW - wallThick,
                        originWorldZ + cz - halfW,
                        "tunnel_n"
                    )
                )
            }
            if (!openSouth) {
                tileBatch.addBox(cx, h * 0.5f, cz + halfW + wallThick * 0.5f, length, h, wallThick, 0.4f)
                colliders.add(
                    AabbCollider(
                        originWorldX + cx - length * 0.5,
                        originWorldX + cx + length * 0.5,
                        originWorldZ + cz + halfW,
                        originWorldZ + cz + halfW + wallThick,
                        "tunnel_s"
                    )
                )
            }
            pipeBatch.addCylinder(cx, h - 0.35f, cz - halfW + 0.25f, 0.11f, length, Axis.X, 8, 0.5f)
            lightBatch.addBox(cx, h - 0.05f, cz, 1.8f, 0.06f, 0.20f, 1.0f)
            lights.add(Triple(originWorldX + cx, h - 0.45, originWorldZ + cz))
        }
    }
}
