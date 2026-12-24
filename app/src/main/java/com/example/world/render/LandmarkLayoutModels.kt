package com.example.world.render

import com.example.world.AabbCollider
import com.example.world.blueprint.LandmarkTier

/**
 * Pure-Kotlin realized specification for any of the 21 atlas landmarks at Ring 0, 1, or 2.
 */
data class RealizedLandmarkSpec(
    val landmarkId: String,
    val tier: LandmarkTier,
    val ring: StreamingRing,
    val silhouetteTag: String,
    val regionId: String,
    val powerBusId: String,
    val linkedInfraNodeIds: List<String>,
    val preservesExistingStation: Boolean,
    val originX: Float,
    val originY: Float,
    val originZ: Float,
    val boxes: List<PureBox>,
    val cylinders: List<PureCylinder>,
    val colliders: List<AabbCollider>,
    val lightAnchors: List<PureLightAnchor>,
    val signAnchors: List<PureSignAnchor>,
    val portalOpeningsXZ: List<Pair<Double, Double>>,
    val hasStandingWaterPlane: Boolean,
    val geologyLiningRole: MeshMaterialRole,
    val extraMeshes: List<PureMesh> = emptyList(),
    val farShellMeshes: List<PureMesh> = emptyList()
) {
    fun buildBatchedMeshes(): List<PureMesh> =
        if (ring == StreamingRing.RING_2_METADATA_ONLY || preservesExistingStation) {
            emptyList()
        } else {
            val base = LandmarkGeometryCatalog.batchByRole(boxes, cylinders, labelPrefix = "${landmarkId}_${ring.name}")
            if (extraMeshes.isEmpty() && farShellMeshes.isEmpty()) base else base + extraMeshes + farShellMeshes
        }

    fun estimatedTriangles(): Int {
        var tris = boxes.size * 12
        for (c in cylinders) tris += c.segments.coerceAtLeast(6) * 2
        for (m in extraMeshes) tris += m.triangleCount
        for (m in farShellMeshes) tris += m.triangleCount
        return tris
    }
}

internal class LandmarkSpecAccumulator(
    private val placement: ResolvedLandmarkPlacement,
    private val ring: StreamingRing
) {
    val budget = LandmarkDetailProfile.budgetFor(placement.tier, ring)
    val ox = placement.centerWorldX.toFloat()
    val oy = placement.baseElevationY.toFloat()
    val oz = placement.centerWorldZ.toFloat()
    val arch = placement.architecture
    val adapt = placement.adaptation

    val boxes = ArrayList<PureBox>(48)
    val cylinders = ArrayList<PureCylinder>(16)
    val colliders = ArrayList<AabbCollider>(32)
    val lights = ArrayList<PureLightAnchor>(8)
    val signs = ArrayList<PureSignAnchor>(4)
    val portals = ArrayList<Pair<Double, Double>>(4)
    val extraMeshes = ArrayList<PureMesh>()
    val farShellMeshes = ArrayList<PureMesh>()

    fun box(
        tag: String, lx: Float, ly: Float, lz: Float,
        sx: Float, sy: Float, sz: Float,
        role: MeshMaterialRole = adapt.liningRole,
        uv: Float = 0.35f,
        collide: Boolean = false,
        shadow: Boolean = true
    ) {
        val pb = PureBox(tag, ox + lx, oy + ly, oz + lz, sx, sy, sz, uv, role, collide, "${placement.id}_$tag", shadow)
        boxes.add(pb)
        if (collide && budget.includeColliders) {
            colliders.add(pb.toCollider())
        }
    }

    fun cyl(
        tag: String, lx: Float, ly: Float, lz: Float,
        radius: Float, length: Float, axis: PureAxis,
        segs: Int = 10, role: MeshMaterialRole = MeshMaterialRole.RUSTED_METAL
    ) {
        if (!budget.includeUtilityPipes) return
        cylinders.add(PureCylinder(tag, ox + lx, oy + ly, oz + lz, radius, length, axis, segs, 0.4f, role, false))
    }

    fun propBox(
        tag: String, lx: Float, ly: Float, lz: Float,
        sx: Float, sy: Float, sz: Float,
        role: MeshMaterialRole = MeshMaterialRole.RUSTED_METAL,
        collide: Boolean = false
    ) {
        if (!budget.includeInteriorProps) return
        box(tag, lx, ly, lz, sx, sy, sz, role, 0.5f, collide, shadow = false)
    }

    fun rib(tag: String, lx: Float, baseY: Float, lz: Float, clearW: Float, clearH: Float, alongZ: Boolean = true) {
        val tmp = ArrayList<PureBox>(3)
        LandmarkGeometryCatalog.addRibCollar(
            tmp, "${placement.id}_$tag", ox + lx, oy + baseY, oz + lz,
            clearW, clearH, ribDepth = 0.65f, ribThickness = adapt.liningThicknessM.coerceAtLeast(0.45f),
            alongZ = alongZ, role = arch.ribRole, emitColliders = budget.includeColliders
        )
        boxes.addAll(tmp)
        if (budget.includeColliders) {
            for (b in tmp) if (b.emitsCollider) colliders.add(b.toCollider())
        }
    }

    fun octagon(tag: String, lx: Float, ly: Float, lz: Float, radius: Float, thickness: Float, height: Float, role: MeshMaterialRole = adapt.liningRole, collide: Boolean = true) {
        val tmp = ArrayList<PureBox>(8)
        LandmarkGeometryCatalog.addOctagonRing(
            tmp, "${placement.id}_$tag", ox + lx, oy + ly, oz + lz,
            radius, thickness, height, role, collide && budget.includeColliders
        )
        boxes.addAll(tmp)
        if (collide && budget.includeColliders) {
            for (b in tmp) colliders.add(b.toCollider())
        }
    }

    fun ramp(tag: String, lx: Float, lz: Float, y0: Float, y1: Float, width: Float, run: Float, steps: Int, alongZ: Boolean) {
        if (!budget.includeInteriorProps) return
        LandmarkGeometryCatalog.addSteppedRamp(
            boxes, "${placement.id}_$tag", ox + lx, oz + lz, oy + y0, oy + y1,
            width, run, steps, alongZ, arch.floorRole
        )
    }

    fun light(lx: Float, ly: Float, lz: Float, emergency: Boolean = false, nodeId: String? = null) {
        if (!budget.includeLightAnchors) return
        lights.add(PureLightAnchor((ox + lx).toDouble(), (oy + ly).toDouble(), (oz + lz).toDouble(), emergency, nodeId))
        boxes.add(
            PureBox(
                "${placement.id}_lt_${lights.size}",
                ox + lx, oy + ly + 0.15f, oz + lz,
                0.35f, 0.08f, 1.8f, 1.0f,
                if (emergency) MeshMaterialRole.EMERGENCY_LIGHT else MeshMaterialRole.FLUORESCENT,
                false, castShadows = false
            )
        )
    }

    fun sign(text: String, lx: Float, ly: Float, lz: Float, axis: PureAxis, positive: Boolean, alt: String? = null) {
        if (!budget.includeSignage) return
        signs.add(PureSignAnchor(text, (ox + lx).toDouble(), (oy + ly).toDouble(), (oz + lz).toDouble(), axis, positive, 0.045f, arch.signageRole, alt))
    }

    fun portal(lx: Float, lz: Float) {
        portals.add((ox + lx).toDouble() to (oz + lz).toDouble())
    }

    fun addPerimeterShell(halfW: Float, halfL: Float, height: Float, openNorth: Boolean = true, openSouth: Boolean = true, openEast: Boolean = false, openWest: Boolean = false) {
        val t = adapt.liningThicknessM.coerceAtLeast(0.50f)
        // Floor slab
        box("floor", 0f, -0.25f, 0f, halfW * 2f + t * 2f, 0.50f, halfL * 2f + t * 2f, arch.floorRole, 0.25f, false, false)
        // Roof slab
        box("roof", 0f, height + 0.25f, 0f, halfW * 2f + t * 2f, 0.50f, halfL * 2f + t * 2f, MeshMaterialRole.CONCRETE_WALL, 0.25f, false, false)

        if (adapt.hasStandingWater && budget.includeInteriorProps) {
            box("water_film", 0f, 0.06f, 0f, halfW * 1.92f, 0.04f, halfL * 1.92f, MeshMaterialRole.WATER_FILM, 0.2f, false, false)
        }

        val gateHalf = 2.6f
        if (openNorth) {
            val segW = (halfW - gateHalf).coerceAtLeast(1.0f)
            box("wall_n_w", -halfW + segW * 0.5f, height * 0.5f, -halfL, segW, height, t, collide = true)
            box("wall_n_e", halfW - segW * 0.5f, height * 0.5f, -halfL, segW, height, t, collide = true)
            box("wall_n_top", 0f, height - 1.2f, -halfL, gateHalf * 2f, 2.4f, t, collide = false)
            portal(0f, -halfL)
        } else {
            box("wall_n", 0f, height * 0.5f, -halfL, halfW * 2f + t, height, t, collide = true)
        }
        if (openSouth) {
            val segW = (halfW - gateHalf).coerceAtLeast(1.0f)
            box("wall_s_w", -halfW + segW * 0.5f, height * 0.5f, halfL, segW, height, t, collide = true)
            box("wall_s_e", halfW - segW * 0.5f, height * 0.5f, halfL, segW, height, t, collide = true)
            box("wall_s_top", 0f, height - 1.2f, halfL, gateHalf * 2f, 2.4f, t, collide = false)
            portal(0f, halfL)
        } else {
            box("wall_s", 0f, height * 0.5f, halfL, halfW * 2f + t, height, t, collide = true)
        }
        if (openEast) {
            val segL = (halfL - gateHalf).coerceAtLeast(1.0f)
            box("wall_e_n", halfW, height * 0.5f, -halfL + segL * 0.5f, t, height, segL, collide = true)
            box("wall_e_s", halfW, height * 0.5f, halfL - segL * 0.5f, t, height, segL, collide = true)
            box("wall_e_top", halfW, height - 1.2f, 0f, t, 2.4f, gateHalf * 2f, collide = false)
            portal(halfW, 0f)
        } else {
            box("wall_e", halfW, height * 0.5f, 0f, t, height, halfL * 2f + t, collide = true)
        }
        if (openWest) {
            val segL = (halfL - gateHalf).coerceAtLeast(1.0f)
            box("wall_w_n", -halfW, height * 0.5f, -halfL + segL * 0.5f, t, height, segL, collide = true)
            box("wall_w_s", -halfW, height * 0.5f, halfL - segL * 0.5f, t, height, segL, collide = true)
            box("wall_w_top", -halfW, height - 1.2f, 0f, t, 2.4f, gateHalf * 2f, collide = false)
            portal(-halfW, 0f)
        } else {
            box("wall_w", -halfW, height * 0.5f, 0f, t, height, halfL * 2f + t, collide = true)
        }
    }

    fun build(): RealizedLandmarkSpec = RealizedLandmarkSpec(
        landmarkId = placement.id,
        tier = placement.tier,
        ring = ring,
        silhouetteTag = placement.footprint.silhouetteTag,
        regionId = placement.footprint.regionId,
        powerBusId = placement.footprint.powerBus,
        linkedInfraNodeIds = placement.linkedInfraNodeIds,
        preservesExistingStation = placement.preservesExistingStation,
        originX = ox, originY = oy, originZ = oz,
        boxes = boxes,
        cylinders = cylinders,
        colliders = colliders,
        lightAnchors = lights,
        signAnchors = signs,
        portalOpeningsXZ = portals,
        hasStandingWaterPlane = adapt.hasStandingWater && budget.includeInteriorProps,
        geologyLiningRole = adapt.liningRole,
        extraMeshes = extraMeshes,
        farShellMeshes = farShellMeshes
    )
}
