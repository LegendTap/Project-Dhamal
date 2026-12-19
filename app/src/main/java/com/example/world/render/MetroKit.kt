package com.example.world.render

import com.example.world.AabbCollider
import com.example.world.CanonicalEdgeResolver
import com.example.world.ChunkLayout
import com.example.world.ChunkPropPlacement
import com.example.world.DistrictType
import com.example.world.InfraPropKind
import com.example.world.PropType
import com.example.world.TransitController
import com.example.world.streaming.StreamingQuality

/**
 * Render-layer catalog and deterministic placement resolver for reusable Metro.glb props.
 * Consumes existing EnvironmentalPass outputs (ChunkLayout.props & blueprintMeta.infraProps) —
 * never introduces a second world prop generator or pure-Kotlin dependency on GLB assets.
 */
enum class MetroKitPart(
    val nodeNames: List<String>,
    val triangles: Int,
    val sizeX: Float,
    val sizeY: Float,
    val sizeZ: Float,
    val pivotOffsetX: Float,
    val pivotOffsetY: Float,
    val pivotOffsetZ: Float,
    val hasCollider: Boolean,
    val allowedLowQuality: Boolean,
    val allowedDistricts: Set<DistrictType>
) {
    BENCH_CHAIR(
        nodeNames = listOf("Chair"),
        triangles = 352,
        sizeX = 2.27f, sizeY = 0.95f, sizeZ = 0.54f,
        pivotOffsetX = 0.0f, pivotOffsetY = -0.05f, pivotOffsetZ = -0.08f,
        hasCollider = true,
        allowedLowQuality = true,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO, DistrictType.FLOODED_MAINTENANCE, DistrictType.DEEP_BUNKER)
    ),
    TRASH_CAN(
        nodeNames = listOf("trash_can"),
        triangles = 694,
        sizeX = 0.99f, sizeY = 1.25f, sizeZ = 0.99f,
        pivotOffsetX = 0.01f, pivotOffsetY = 0.03f, pivotOffsetZ = 0.0f,
        hasCollider = true,
        allowedLowQuality = false, // Highest tri cost among USE NOW parts
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO)
    ),
    TICKET_MACHINE(
        nodeNames = listOf("ticket_machine"),
        triangles = 22,
        sizeX = 0.97f, sizeY = 2.24f, sizeZ = 0.41f,
        pivotOffsetX = 0.0f, pivotOffsetY = 0.22f, pivotOffsetZ = 0.0f,
        hasCollider = true,
        allowedLowQuality = true,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO)
    ),
    VENDING_MACHINE(
        nodeNames = listOf("Vending_machine"),
        triangles = 68,
        sizeX = 1.50f, sizeY = 2.38f, sizeZ = 0.68f,
        pivotOffsetX = 0.0f, pivotOffsetY = -0.08f, pivotOffsetZ = 0.0f,
        hasCollider = true,
        allowedLowQuality = false,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO, DistrictType.DEEP_BUNKER)
    ),
    TICKET_GATE(
        nodeNames = listOf("automatic_ticket_gate", "automatic_ticket_gate_D"),
        triangles = 242,
        sizeX = 0.39f, sizeY = 1.09f, sizeZ = 1.42f,
        pivotOffsetX = 0.01f, pivotOffsetY = -0.02f, pivotOffsetZ = 0.0f,
        hasCollider = true,
        allowedLowQuality = true,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO)
    ),
    CEILING_LIGHT(
        nodeNames = listOf("light"),
        triangles = 76,
        sizeX = 0.37f, sizeY = 0.19f, sizeZ = 2.04f,
        pivotOffsetX = 0.0f, pivotOffsetY = -0.01f, pivotOffsetZ = 0.0f,
        hasCollider = false,
        allowedLowQuality = true,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO, DistrictType.FLOODED_MAINTENANCE, DistrictType.DEEP_BUNKER)
    ),
    METRO_MAP(
        nodeNames = listOf("metro_map"),
        triangles = 12,
        sizeX = 1.29f, sizeY = 1.58f, sizeZ = 0.08f,
        pivotOffsetX = 0.0f, pivotOffsetY = 0.0f, pivotOffsetZ = 0.0f,
        hasCollider = false,
        allowedLowQuality = true,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO)
    ),
    /** Phase 5B regional signage decal (positive scale, omitted on LOW due to 2.13 MiB Posters sheet). */
    POSTER_SIGN(
        nodeNames = listOf("Poster_01"),
        triangles = 20,
        sizeX = 0.95f, sizeY = 1.37f, sizeZ = 0.05f,
        pivotOffsetX = 0.0f, pivotOffsetY = 0.0f, pivotOffsetZ = 0.0f,
        hasCollider = false,
        allowedLowQuality = false,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO, DistrictType.FLOODED_MAINTENANCE, DistrictType.DEEP_BUNKER)
    ),
    /** Phase 5B maintenance/service doorway prop (hinge-edge pivot ctr.x=+0.57 m; omitted on LOW). */
    SERVICE_DOOR(
        nodeNames = listOf("Door_A"),
        triangles = 48,
        sizeX = 1.15f, sizeY = 2.70f, sizeZ = 0.24f,
        pivotOffsetX = 0.57f, pivotOffsetY = 0.0f, pivotOffsetZ = 0.0f,
        hasCollider = false,
        allowedLowQuality = false,
        allowedDistricts = setOf(DistrictType.ABANDONED_METRO, DistrictType.FLOODED_MAINTENANCE, DistrictType.DEEP_BUNKER)
    );

    /** Local base-seated Y offset so a prop placed at floor Y=0 rests cleanly on the ground. */
    val seatedCenterY: Double get() = (sizeY * 0.5) - pivotOffsetY

    fun colliderAt(worldX: Double, worldZ: Double, tag: String): AabbCollider {
        val hx = (sizeX * 0.5).coerceAtLeast(0.12)
        val hz = (sizeZ * 0.5).coerceAtLeast(0.12)
        return AabbCollider(worldX - hx, worldX + hx, worldZ - hz, worldZ + hz, tag)
    }
}

data class MetroKitInstanceSpec(
    val entityKey: String,
    val part: MetroKitPart,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val yawRad: Float,
    val scale: Float = 1.0f,
    val collider: AabbCollider? = null
)

object MetroKit {
    const val MAX_PROPS_LOW = 4
    const val MAX_PROPS_MEDIUM = 8
    const val MAX_PROPS_HIGH = 12
    private const val SALT_METRO_KIT = 0x4D4B4954L

    fun budgetForQuality(quality: StreamingQuality): Int = when (quality) {
        StreamingQuality.LOW -> MAX_PROPS_LOW
        StreamingQuality.MEDIUM -> MAX_PROPS_MEDIUM
        StreamingQuality.HIGH -> MAX_PROPS_HIGH
    }

    /**
     * Deterministically resolves Metro.glb prop instances for a single ChunkLayout using existing
     * EnvironmentalPass placements. Enforces quality budgets, district rules, and train swept clearance.
     */
    fun resolveChunkProps(
        layout: ChunkLayout,
        quality: StreamingQuality
    ): List<MetroKitInstanceSpec> {
        val budget = budgetForQuality(quality)
        val allowHeavy = quality != StreamingQuality.LOW
        val out = ArrayList<MetroKitInstanceSpec>(budget)

        // 1. Functional blueprint infrastructure props first (e.g. TURNSTILE -> TICKET_GATE, KM_MARKER -> METRO_MAP)
        val infraProps = layout.blueprintMeta?.infraProps.orEmpty()
        for (ip in infraProps) {
            if (out.size >= budget) break
            val part = when (ip.kind) {
                InfraPropKind.TURNSTILE -> MetroKitPart.TICKET_GATE
                InfraPropKind.KM_MARKER -> if (layout.district == DistrictType.ABANDONED_METRO) MetroKitPart.METRO_MAP else MetroKitPart.POSTER_SIGN
                InfraPropKind.INTERCOM -> MetroKitPart.POSTER_SIGN
                else -> null
            } ?: continue
            if (!isAllowed(part, layout.district, allowHeavy)) continue
            val y = when (part) {
                MetroKitPart.METRO_MAP, MetroKitPart.POSTER_SIGN -> ip.worldY
                else -> ip.worldY + part.seatedCenterY
            }
            val coll = if (part.hasCollider) part.colliderAt(ip.worldX, ip.worldZ, "mk_${ip.kind.name.lowercase()}") else null
            if (coll != null && TransitController.overlapsTrainSweptVolume(coll)) continue
            out.add(MetroKitInstanceSpec(ip.entityKey, part, ip.worldX, y, ip.worldZ, ip.yawRad, collider = coll))
        }

        // 2. Existing chunk storytelling props (BENCH -> Chair, CEILING_SIGN -> light, deterministic accent bin)
        for (p in layout.props) {
            if (out.size >= budget) break
            val spec = mapLegacyProp(p, layout.worldSeed, allowHeavy) ?: continue
            if (spec.collider != null && TransitController.overlapsTrainSweptVolume(spec.collider)) continue
            out.add(spec)
        }
        return out
    }

    /**
     * Static, deterministic concourse prop dressing for Central Metro Station (well outside the
     * central walking corridor and train doorway bays).
     */
    fun resolveStationProps(quality: StreamingQuality): List<MetroKitInstanceSpec> {
        val budget = budgetForQuality(quality)
        val allowHeavy = quality != StreamingQuality.LOW
        val candidates = ArrayList<MetroKitInstanceSpec>(12)

        // Ticketing kiosks & route maps near East & North concourse portals
        candidates.add(makeStationSpec("st_ticket_e1", MetroKitPart.TICKET_MACHINE, 38.6, 0.0, -5.8, (-Math.PI * 0.5).toFloat()))
        candidates.add(makeStationSpec("st_ticket_e2", MetroKitPart.TICKET_MACHINE, 38.6, 0.0, 5.8, (-Math.PI * 0.5).toFloat()))
        candidates.add(makeStationSpec("st_map_north", MetroKitPart.METRO_MAP, 15.2, 1.85, -35.65, 0f))
        candidates.add(makeStationSpec("st_map_east", MetroKitPart.METRO_MAP, 42.15, 1.85, 8.6, (-Math.PI * 0.5).toFloat()))

        // Turnstile gates flanking the east entrance mouth (outside the x=42.5, z=-2.2..2.2 doorway clear path)
        candidates.add(makeStationSpec("st_gate_n", MetroKitPart.TICKET_GATE, 36.2, 0.0, -3.2, (Math.PI * 0.5).toFloat()))
        candidates.add(makeStationSpec("st_gate_s", MetroKitPart.TICKET_GATE, 36.2, 0.0, 3.2, (Math.PI * 0.5).toFloat()))

        // Benches flanking existing concourse islands (already outside main paths)
        candidates.add(makeStationSpec("st_bench_n1", MetroKitPart.BENCH_CHAIR, 17.6, 0.0, -18.0, (Math.PI * 0.5).toFloat()))
        candidates.add(makeStationSpec("st_bench_s1", MetroKitPart.BENCH_CHAIR, 17.6, 0.0, 18.0, (Math.PI * 0.5).toFloat()))

        if (allowHeavy) {
            candidates.add(makeStationSpec("st_vending_1", MetroKitPart.VENDING_MACHINE, 25.0, 0.0, 34.4, Math.PI.toFloat()))
            candidates.add(makeStationSpec("st_vending_2", MetroKitPart.VENDING_MACHINE, 14.0, 0.0, 34.4, Math.PI.toFloat()))
            candidates.add(makeStationSpec("st_bin_1", MetroKitPart.TRASH_CAN, 38.4, 0.0, -7.4, 0f))
            candidates.add(makeStationSpec("st_bin_2", MetroKitPart.TRASH_CAN, 38.4, 0.0, 7.4, 0f))
        }

        return candidates.filter { spec ->
            spec.collider == null || !TransitController.overlapsTrainSweptVolume(spec.collider)
        }.take(budget)
    }

    private fun makeStationSpec(
        key: String,
        part: MetroKitPart,
        x: Double,
        floorY: Double,
        z: Double,
        yawRad: Float
    ): MetroKitInstanceSpec {
        val y = if (part == MetroKitPart.METRO_MAP || part == MetroKitPart.CEILING_LIGHT) floorY else floorY + part.seatedCenterY
        val coll = if (part.hasCollider) part.colliderAt(x, z, "mk_$key") else null
        return MetroKitInstanceSpec(key, part, x, y, z, yawRad, collider = coll)
    }

    private fun mapLegacyProp(
        prop: ChunkPropPlacement,
        worldSeed: Long,
        allowHeavy: Boolean
    ): MetroKitInstanceSpec? {
        val part = when (prop.type) {
            PropType.BENCH -> MetroKitPart.BENCH_CHAIR
            PropType.CEILING_SIGN -> MetroKitPart.CEILING_LIGHT
            PropType.BARRICADE_CRATE -> {
                val h = CanonicalEdgeResolver.mixTuple(
                    worldSeed, SALT_METRO_KIT, prop.worldX.toLong(), prop.worldZ.toLong(), prop.entityKey.hashCode().toLong()
                )
                if (CanonicalEdgeResolver.hashToUnitDouble(h) < 0.45) MetroKitPart.TRASH_CAN else null
            }
            PropType.BREAKER_CABINET -> null
        } ?: return null

        if (!isAllowed(part, prop.district, allowHeavy)) return null
        val y = if (part == MetroKitPart.CEILING_LIGHT) prop.worldY else part.seatedCenterY
        val coll = if (part.hasCollider && prop.hasCollider) {
            part.colliderAt(prop.worldX, prop.worldZ, "mk_${prop.type.name.lowercase()}")
        } else {
            null
        }
        return MetroKitInstanceSpec(prop.entityKey, part, prop.worldX, y, prop.worldZ, prop.yawRad, collider = coll)
    }

    private fun isAllowed(part: MetroKitPart, district: DistrictType, allowHeavy: Boolean): Boolean {
        if (!allowHeavy && !part.allowedLowQuality) return false
        return district in part.allowedDistricts
    }
}
