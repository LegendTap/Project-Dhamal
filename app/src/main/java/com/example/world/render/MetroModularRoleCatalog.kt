package com.example.world.render

/**
 * Pure-Kotlin Piece Role Catalog for Central Metro modular GLB + cropped texture assets.
 *
 * Strictly resolves roles by node, mesh, or material NAME — NEVER by array or node index.
 * Unrecognized pieces resolve to [ModularPieceRole.UNKNOWN] and are never placed in gameplay.
 *
 * Verified geometry vs. texture split:
 * - `SueloModular` (20 tris): yellow tactile strip + curb/riser/underside ARE separate geometry
 *   (16 tris, v in [0.7029, 0.9710], 92-96% yellow). Clean light tile floor is 4 tris
 *   (v in [0.0375, 0.6922], 0.0% yellow). [PLAIN_FLOOR] drops strip faces cleanly.
 * - `ParedesModulares` (4 tris): green base strip & 3 vertical posts are texture-only on the GLB
 *   panel; therefore `ParedesModulares` is used ONLY as [WALL_ACCENT] at station mouths.
 * - `textures/wall_plain.jpg` (316x1064, 35,340 B, 0.00% green): offline-cropped seamless plain
 *   wall texture backing [WALL_PLAIN] for long runs with repeating UVs.
 */
enum class ModularPieceRole(
    val allowedInGameplay: Boolean,
    val requiresOfflineTextureCrop: Boolean = false
) {
    /** Rail-edge floor with yellow tactile strip; rail-facing platform edges only (never near doorways/portals). */
    PLATFORM_EDGE_FLOOR(allowedInGameplay = true),

    /** Clean light tiled floor (strip faces dropped; v in [0.0375, 0.6922], 0.0% yellow) for everywhere else. */
    PLAIN_FLOOR(allowedInGameplay = true),

    /** Full ParedesModulares panel with green posts & base strip; platform back walls & station mouths only. */
    WALL_ACCENT(allowedInGameplay = true),

    /** Seamless plain wall tile backed by allowlisted `textures/wall_plain.jpg` (0.00% green) for long runs. */
    WALL_PLAIN(allowedInGameplay = true, requiresOfflineTextureCrop = false),

    /** SueloVias (2 pieces) — track bed / tunnel bed. Excluded from gameplay. */
    TRACK_BED(allowedInGameplay = false),

    /** Techos_Modulares — station ceiling module. Excluded from gameplay. */
    CEILING(allowedInGameplay = false),

    /** Unmapped or unexpected piece. Never placed in gameplay. */
    UNKNOWN(allowedInGameplay = false)
}

/** Facing direction of a rail-facing platform edge so island platforms can mirror the tactile strip. */
enum class PlatformEdgeSide {
    /** Rails lie on the -X (west) side of the platform (e.g., Central Metro main platform at x = -1.50). */
    WEST_FACING_RAILS,

    /** Rails lie on the +X (east) side of the platform (mirrored for the far side of island platforms). */
    EAST_FACING_RAILS
}

data class ModularRoleBinding(
    val role: ModularPieceRole,
    val nodeName: String?,
    val meshName: String?,
    val materialName: String?
)

object MetroModularRoleCatalog {
    const val KEY_PLATFORM_FLOOR = "SueloModular"
    const val KEY_WALL_TILE_MAT = "ParedesModulares"
    const val KEY_WALL_TILE_MESH = "ParedModular"
    const val KEY_WALL_PLAIN = "wall_plain"
    const val KEY_TRACK_BED = "SueloVias"
    const val KEY_CEILING_UNDERSCORE = "Techos_Modulares"
    const val KEY_CEILING_SPACE = "Techos Modulares"
    const val KEY_CEILING_MESH = "TechoModular"

    /**
     * Resolves a source asset piece's role purely from node, mesh, and material names.
     * Index order is never consulted. Unknown or blank names always yield [ModularPieceRole.UNKNOWN].
     */
    fun resolveRole(
        nodeName: String? = null,
        meshName: String? = null,
        materialName: String? = null
    ): ModularPieceRole {
        val haystacks = listOfNotNull(materialName, meshName, nodeName)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (haystacks.isEmpty()) return ModularPieceRole.UNKNOWN

        for (name in haystacks) {
            when {
                name.contains(KEY_TRACK_BED, ignoreCase = true) -> return ModularPieceRole.TRACK_BED
                name.contains(KEY_CEILING_UNDERSCORE, ignoreCase = true) ||
                    name.contains(KEY_CEILING_SPACE, ignoreCase = true) ||
                    name.contains(KEY_CEILING_MESH, ignoreCase = true) -> return ModularPieceRole.CEILING
            }
        }
        for (name in haystacks) {
            when {
                name.contains(KEY_WALL_PLAIN, ignoreCase = true) -> return ModularPieceRole.WALL_PLAIN
                name.contains(KEY_PLATFORM_FLOOR, ignoreCase = true) -> return ModularPieceRole.PLATFORM_EDGE_FLOOR
                name.contains(KEY_WALL_TILE_MAT, ignoreCase = true) ||
                    name.contains(KEY_WALL_TILE_MESH, ignoreCase = true) -> return ModularPieceRole.WALL_ACCENT
            }
        }
        return ModularPieceRole.UNKNOWN
    }

    /** Convenience check: only active gameplay roles return true. */
    fun isAllowedInGameplay(role: ModularPieceRole): Boolean = role.allowedInGameplay

    /** Filters a list of bindings down to roles permitted in normal gameplay. */
    fun filterGameplayAllowed(bindings: List<ModularRoleBinding>): List<ModularRoleBinding> =
        bindings.filter { isAllowedInGameplay(it.role) }

    val METRO_FLOOR_WALL_CATALOG: List<ModularRoleBinding> = listOf(
        ModularRoleBinding(
            role = ModularPieceRole.PLATFORM_EDGE_FLOOR,
            nodeName = null,
            meshName = "SueloModularModular_LP_SueloModular_0",
            materialName = "SueloModular"
        ),
        ModularRoleBinding(
            role = ModularPieceRole.WALL_ACCENT,
            nodeName = null,
            meshName = "ParedModular_LP_ParedesModulares_0",
            materialName = "ParedesModulares"
        )
    )

    val METRO_MODULES_CATALOG: List<ModularRoleBinding> = listOf(
        ModularRoleBinding(ModularPieceRole.PLATFORM_EDGE_FLOOR, null, "SueloModularModular_LP_SueloModular_0", "SueloModular"),
        ModularRoleBinding(ModularPieceRole.TRACK_BED, null, "SueloVias_LP_SueloVias_0", "SueloVias"),
        ModularRoleBinding(ModularPieceRole.TRACK_BED, null, "SueloViasTunel_LP.010_SueloVias_0", "SueloVias"),
        ModularRoleBinding(ModularPieceRole.WALL_ACCENT, null, "ParedModular_LP_ParedesModulares_0", "ParedesModulares"),
        ModularRoleBinding(ModularPieceRole.CEILING, null, "TechoModularVias_LP_Techos Modulares_0", "Techos_Modulares")
    )
}
