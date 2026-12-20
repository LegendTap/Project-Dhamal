package com.example.world.render

/**
 * Pure-Kotlin builder for all 5 architectural corridor profiles + rail overlays + transition collars.
 */
enum class CorridorProfileType(
    val clearWidthM: Float,
    val clearHeightM: Float,
    val ribSpacingM: Float,
    val wallRole: MeshMaterialRole,
    val ribRole: MeshMaterialRole,
    val hasRailOverlay: Boolean,
    val hasDrainageTrough: Boolean
) {
    METRO_PASSENGER(4.4f, 3.6f, 6.0f, MeshMaterialRole.TILE_WALL, MeshMaterialRole.CONCRETE_WALL, true, false),
    INDUSTRIAL_SERVICE(5.2f, 4.6f, 5.0f, MeshMaterialRole.CONCRETE_WALL, MeshMaterialRole.RUSTED_METAL, true, false),
    FLOODED_MAINTENANCE(4.8f, 4.0f, 4.0f, MeshMaterialRole.CONCRETE_WALL, MeshMaterialRole.CONCRETE_WALL, false, true),
    REINFORCED_BUNKER(4.0f, 3.4f, 4.0f, MeshMaterialRole.CONCRETE_WALL, MeshMaterialRole.RAIL_METAL, false, false),
    BURIED_URBAN(6.0f, 5.6f, 6.0f, MeshMaterialRole.TILE_WALL, MeshMaterialRole.CONCRETE_WALL, false, false)
}

object CorridorProfileBuilder {

    fun profileForRegion(regionId: String): CorridorProfileType = when (regionId) {
        "INDUSTRIAL_NETWORK" -> CorridorProfileType.INDUSTRIAL_SERVICE
        "FLOODED_INFRASTRUCTURE" -> CorridorProfileType.FLOODED_MAINTENANCE
        "DEEP_BUNKER" -> CorridorProfileType.REINFORCED_BUNKER
        "BURIED_CITY" -> CorridorProfileType.BURIED_URBAN
        else -> CorridorProfileType.METRO_PASSENGER
    }

    fun buildCorridorBay(
        profile: CorridorProfileType,
        cx: Float,
        baseY: Float,
        cz: Float,
        lengthM: Float,
        alongZ: Boolean,
        includeRails: Boolean = profile.hasRailOverlay,
        tagPrefix: String = "corridor_${profile.name}"
    ): List<PureBox> {
        val boxes = ArrayList<PureBox>(16)
        val halfW = profile.clearWidthM * 0.5f
        val wallT = 0.40f
        val h = profile.clearHeightM

        // Floor & roof slabs
        boxes.add(
            PureBox(
                "${tagPrefix}_floor", cx, baseY - 0.15f, cz,
                sx = if (alongZ) profile.clearWidthM + wallT * 2f else lengthM,
                sy = 0.30f,
                sz = if (alongZ) lengthM else profile.clearWidthM + wallT * 2f,
                uvScale = 0.35f, role = MeshMaterialRole.CONCRETE_FLOOR, emitsCollider = false, castShadows = false
            )
        )
        boxes.add(
            PureBox(
                "${tagPrefix}_roof", cx, baseY + h + 0.15f, cz,
                sx = if (alongZ) profile.clearWidthM + wallT * 2f else lengthM,
                sy = 0.30f,
                sz = if (alongZ) lengthM else profile.clearWidthM + wallT * 2f,
                uvScale = 0.35f, role = MeshMaterialRole.CONCRETE_WALL, emitsCollider = false, castShadows = false
            )
        )

        // Side walls
        if (alongZ) {
            boxes.add(PureBox("${tagPrefix}_wall_w", cx - halfW - wallT * 0.5f, baseY + h * 0.5f, cz, wallT, h, lengthM, 0.35f, profile.wallRole, true))
            boxes.add(PureBox("${tagPrefix}_wall_e", cx + halfW + wallT * 0.5f, baseY + h * 0.5f, cz, wallT, h, lengthM, 0.35f, profile.wallRole, true))
        } else {
            boxes.add(PureBox("${tagPrefix}_wall_n", cx, baseY + h * 0.5f, cz - halfW - wallT * 0.5f, lengthM, h, wallT, 0.35f, profile.wallRole, true))
            boxes.add(PureBox("${tagPrefix}_wall_s", cx, baseY + h * 0.5f, cz + halfW + wallT * 0.5f, lengthM, h, wallT, 0.35f, profile.wallRole, true))
        }

        // Rib collars spaced along bay
        val halfLen = lengthM * 0.5f
        var off = -halfLen + profile.ribSpacingM * 0.5f
        var idx = 0
        while (off <= halfLen - 0.5f) {
            val rx = if (alongZ) cx else cx + off
            val rz = if (alongZ) cz + off else cz
            LandmarkGeometryCatalog.addRibCollar(boxes, "${tagPrefix}_rib_$idx", rx, baseY, rz, profile.clearWidthM, h, 0.45f, 0.35f, alongZ, profile.ribRole, false)
            off += profile.ribSpacingM
            idx++
        }

        // Optional rail overlay (standard gauge 1.435 m centered)
        if (includeRails) {
            val gaugeHalf = 0.72f
            if (alongZ) {
                boxes.add(PureBox("${tagPrefix}_rail_a", cx - gaugeHalf, baseY + 0.08f, cz, 0.12f, 0.16f, lengthM, 1.0f, MeshMaterialRole.RAIL_METAL, false, castShadows = false))
                boxes.add(PureBox("${tagPrefix}_rail_b", cx + gaugeHalf, baseY + 0.08f, cz, 0.12f, 0.16f, lengthM, 1.0f, MeshMaterialRole.RAIL_METAL, false, castShadows = false))
            } else {
                boxes.add(PureBox("${tagPrefix}_rail_a", cx, baseY + 0.08f, cz - gaugeHalf, lengthM, 0.16f, 0.12f, 1.0f, MeshMaterialRole.RAIL_METAL, false, castShadows = false))
                boxes.add(PureBox("${tagPrefix}_rail_b", cx, baseY + 0.08f, cz + gaugeHalf, lengthM, 0.16f, 0.12f, 1.0f, MeshMaterialRole.RAIL_METAL, false, castShadows = false))
            }
        }

        // Drainage water film for flooded maintenance corridors
        if (profile.hasDrainageTrough) {
            boxes.add(
                PureBox(
                    "${tagPrefix}_drain_water", cx, baseY + 0.05f, cz,
                    sx = if (alongZ) profile.clearWidthM * 0.65f else lengthM,
                    sy = 0.04f,
                    sz = if (alongZ) lengthM else profile.clearWidthM * 0.65f,
                    uvScale = 0.25f, role = MeshMaterialRole.WATER_FILM, emitsCollider = false, castShadows = false
                )
            )
        }
        return boxes
    }
}
