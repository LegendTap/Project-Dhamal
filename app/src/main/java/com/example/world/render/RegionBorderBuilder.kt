package com.example.world.render

/**
 * Pure-Kotlin bulkhead collar builder for cross-region borders.
 * Emits distinct architectural gate frames per region borderGateType.
 */
object RegionBorderBuilder {

    fun buildBorderCollarBoxes(edge: RegionBorderEdge): List<PureBox> {
        val boxes = ArrayList<PureBox>(6)
        val alongZ = edge.dirZ != 0
        val wx = edge.collarWorldX.toFloat()
        val wz = edge.collarWorldZ.toFloat()
        val tag = "border_${edge.fromRegionId}_${edge.toRegionId}_${edge.dirX}_${edge.dirZ}"

        val (clearW, clearH, role, depth, thick) = when (edge.gateType) {
            "ROLLING_CARGO_SHUTTER" -> BorderStyle(5.2f, 4.6f, MeshMaterialRole.RUSTED_METAL, 1.1f, 0.7f)
            "FLOODGATE_SLUICE" -> BorderStyle(4.8f, 4.0f, MeshMaterialRole.RUSTED_METAL, 1.2f, 0.8f)
            "PRESSURIZED_BLAST_AIRLOCK" -> BorderStyle(4.0f, 3.4f, MeshMaterialRole.RAIL_METAL, 1.4f, 0.9f)
            "MASONRY_ARCH_CUT" -> BorderStyle(5.6f, 5.0f, MeshMaterialRole.TILE_WALL, 1.0f, 0.75f)
            "BUCKLED_SHEAR_BULKHEAD" -> BorderStyle(4.4f, 3.6f, MeshMaterialRole.CONCRETE_WALL, 1.1f, 0.65f)
            else -> BorderStyle(4.4f, 3.6f, MeshMaterialRole.RAIL_METAL, 0.9f, 0.6f)
        }

        LandmarkGeometryCatalog.addRibCollar(
            out = boxes,
            tagPrefix = tag,
            cx = wx, baseY = 0f, cz = wz,
            clearWidth = clearW, clearHeight = clearH,
            ribDepth = depth, ribThickness = thick,
            alongZ = alongZ, role = role, emitColliders = true
        )

        // Status beacon bar mounted on lintel for unmistakable visual transition readability
        val beaconY = clearH + thick * 0.6f
        val beaconRole = when (edge.gateType) {
            "PRESSURIZED_BLAST_AIRLOCK", "FLOODGATE_SLUICE" -> MeshMaterialRole.SIGNAGE_CYAN
            else -> MeshMaterialRole.SIGNAGE_AMBER
        }
        boxes.add(
            PureBox(
                tag = "${tag}_beacon",
                cx = wx, cy = beaconY, cz = wz,
                sx = if (alongZ) 2.2f else 0.16f,
                sy = 0.18f,
                sz = if (alongZ) 0.16f else 2.2f,
                uvScale = 1.0f,
                role = beaconRole,
                emitsCollider = false,
                castShadows = false
            )
        )
        return boxes
    }

    private data class BorderStyle(
        val clearW: Float,
        val clearH: Float,
        val role: MeshMaterialRole,
        val depth: Float,
        val thickness: Float
    )
}
