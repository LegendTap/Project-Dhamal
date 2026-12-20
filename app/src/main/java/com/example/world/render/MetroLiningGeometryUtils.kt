package com.example.world.render

import kotlin.math.sqrt

/**
 * Pure-Kotlin vertex-layout descriptors, tangent-frame math, matte PBR material presets,
 * and atomic floor-visibility lifecycle policy for Central Metro modular lining.
 * Zero android.* or Filament imports so JVM tests verify every invariant directly.
 */
data class LiningVertexAttributeSpec(
    val name: String,
    val bufferSlot: Int,
    val componentType: String,
    val components: Int,
    val offsetBytes: Int,
    val strideBytes: Int
)

object MetroLiningVertexLayout {
    val ATTRIBUTES: List<LiningVertexAttributeSpec> = listOf(
        LiningVertexAttributeSpec("POSITION", bufferSlot = 0, componentType = "FLOAT3", components = 3, offsetBytes = 0, strideBytes = 12),
        LiningVertexAttributeSpec("TANGENTS", bufferSlot = 1, componentType = "FLOAT4", components = 4, offsetBytes = 0, strideBytes = 16),
        LiningVertexAttributeSpec("UV0", bufferSlot = 2, componentType = "FLOAT2", components = 2, offsetBytes = 0, strideBytes = 8)
    )
    const val BUFFER_COUNT = 3
    const val TOTAL_BYTES_PER_VERTEX = 36
    const val HAS_COLOR_0 = false
    const val HAS_UV_1 = false
    const val USES_GLTFIO_UBERSHADER = false
}

/**
 * Matte/satin worn metro stone PBR overrides (replaces baked glossy MR maps:
 * 0.27 floor / 0.165 wall roughness) without editing `metro_floor_wall.glb` or `wall_plain.jpg`.
 */
data class MetroLiningMaterialPreset(
    val roleGroup: String,
    val metallic: Float,
    val roughness: Float,
    val reflectance: Float,
    val normalScale: Float,
    val wrapRepeat: Boolean
)

object MetroLiningMaterialPresets {
    val FLOOR = MetroLiningMaterialPreset(
        roleGroup = "PLATFORM_FLOOR",
        metallic = 0.0f,
        roughness = 0.80f,
        reflectance = 0.25f,
        normalScale = 0.28f,
        wrapRepeat = false
    )
    val WALL_ACCENT = MetroLiningMaterialPreset(
        roleGroup = "WALL_ACCENT",
        metallic = 0.0f,
        roughness = 0.86f,
        reflectance = 0.22f,
        normalScale = 0.24f,
        wrapRepeat = true
    )
    val WALL_PLAIN = MetroLiningMaterialPreset(
        roleGroup = "WALL_PLAIN",
        metallic = 0.0f,
        roughness = 0.86f,
        reflectance = 0.22f,
        normalScale = 0.0f,
        wrapRepeat = true
    )

    // Clean zero-green, zero-wedge crop from IMG 3 (ParedesModulares 512x512) BAY2_TOP:
    // 3 full brick columns x 17 px = 51 px, 16 full brick rows x 9 px = 144 px.
    const val WALL_ACCENT_CROP_X = 114
    const val WALL_ACCENT_CROP_Y = 22
    const val WALL_ACCENT_CROP_W = 51
    const val WALL_ACCENT_CROP_H = 144

    /**
     * ESTIMATE ONLY (RGBA8 + 4/3 mip chain):
     * - SueloModular baseColor (1024x1024) + normal (1024x1024) = 2 * 5,592,405 B = 11,184,810 B
     * - ParedesModulares cropped baseColor (51x144) + normal (51x144) = 2 * 39,168 B = 78,336 B
     *   (Worst-case NPOT driver padding 64x256: 2 * 87,381 B = 174,762 B)
     * - Total GLB textures est. = 11,263,146 B (~10.74 MiB exact; skips glossy MR/AO maps IMG 1 & IMG 4).
     */
    const val ESTIMATED_GLB_TEXTURES_GPU_MIPS_BYTES = 11_263_146L
}

object MetroLiningTangentMath {
    /**
     * Converts a right-handed (T, N) frame into a unit Filament TANGENTS quaternion (x, y, z, w)
     * with matrix columns [T, B, N], where B = normalize(N x T), guaranteeing det([T,B,N]) = +1.
     */
    fun frameToTangentQuat(
        txIn: Float, tyIn: Float, tzIn: Float,
        nxIn: Float, nyIn: Float, nzIn: Float
    ): FloatArray {
        val nLen = sqrt(nxIn * nxIn + nyIn * nyIn + nzIn * nzIn).coerceAtLeast(1e-6f)
        val nx = nxIn / nLen; val ny = nyIn / nLen; val nz = nzIn / nLen

        // Gram-Schmidt orthogonalize T against N
        val dotTN = txIn * nx + tyIn * ny + tzIn * nz
        val ox = txIn - dotTN * nx
        val oy = tyIn - dotTN * ny
        val oz = tzIn - dotTN * nz
        val tLen = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-6f)
        val tx = ox / tLen; val ty = oy / tLen; val tz = oz / tLen

        val bx = ny * tz - nz * ty
        val by = nz * tx - nx * tz
        val bz = nx * ty - ny * tx

        val trace = tx + by + nz
        val qw: Float; val qx: Float; val qy: Float; val qz: Float
        when {
            trace > 0f -> {
                val s = sqrt(trace + 1f) * 2f
                qw = 0.25f * s; qx = (bz - ny) / s; qy = (nx - tz) / s; qz = (ty - bx) / s
            }
            tx > by && tx > nz -> {
                val s = sqrt(1f + tx - by - nz) * 2f
                qw = (bz - ny) / s; qx = 0.25f * s; qy = (bx + ty) / s; qz = (nx + tz) / s
            }
            by > nz -> {
                val s = sqrt(1f + by - tx - nz) * 2f
                qw = (nx - tz) / s; qx = (bx + ty) / s; qy = 0.25f * s; qz = (ny + bz) / s
            }
            else -> {
                val s = sqrt(1f + nz - tx - by) * 2f
                qw = (ty - bx) / s; qx = (nx + tz) / s; qy = (ny + bz) / s; qz = 0.25f * s
            }
        }
        val norm = sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-6f)
        return floatArrayOf(qx / norm, qy / norm, qz / norm, qw / norm)
    }
}

/**
 * Atomic visibility invariant preventing a pitch-black floor void on Activity reopen,
 * Surface recreation, `onTrimMemory` eviction, or Filament `Engine` recreation.
 */
data class FloorLiningLifecycleState(
    val engineGeneration: Long,
    val builtForEngineGeneration: Long,
    val liningEnabledPref: Boolean,
    val status: String,
    val floorEntityCount: Int,
    val allEntitiesValidAndInScene: Boolean,
    val stationHiddenForCruise: Boolean
) {
    val isLiningReadyForCurrentEngine: Boolean
        get() = liningEnabledPref &&
            status == "OK" &&
            builtForEngineGeneration == engineGeneration &&
            floorEntityCount > 0 &&
            allEntitiesValidAndInScene
}

data class FloorVisibilityDecision(
    val showModularLining: Boolean,
    val showProceduralFloor: Boolean,
    val requiresRebuild: Boolean
)

object FloorVisibilityPolicy {
    fun decide(state: FloorLiningLifecycleState): FloorVisibilityDecision {
        if (state.stationHiddenForCruise) {
            return FloorVisibilityDecision(
                showModularLining = false,
                showProceduralFloor = false,
                requiresRebuild = state.liningEnabledPref &&
                    state.builtForEngineGeneration != state.engineGeneration &&
                    state.status != "FAILED"
            )
        }
        if (state.isLiningReadyForCurrentEngine) {
            return FloorVisibilityDecision(
                showModularLining = true,
                showProceduralFloor = false,
                requiresRebuild = false
            )
        }
        val shouldRebuild = state.liningEnabledPref &&
            state.status != "FAILED" &&
            (state.builtForEngineGeneration != state.engineGeneration ||
                state.floorEntityCount == 0 ||
                !state.allEntitiesValidAndInScene)
        return FloorVisibilityDecision(
            showModularLining = false,
            showProceduralFloor = true,
            requiresRebuild = shouldRebuild
        )
    }
}

/**
 * Pure-Kotlin mirror of Filament 1.82.0 `Texture.Usage` bitmasks (verified via `javap` on
 * `filament-android-1.82.0-api.jar`) so JVM tests enforce mipmap usage preconditions directly.
 */
object FilamentTextureUsageFlags {
    const val COLOR_ATTACHMENT = 1
    const val UPLOADABLE = 8
    const val SAMPLEABLE = 16
    const val DEFAULT = UPLOADABLE or SAMPLEABLE // 24
    const val GEN_MIPMAPPABLE = 512 // 0x200
    const val DEFAULT_MIPMAPPABLE = DEFAULT or GEN_MIPMAPPABLE // 536
}

enum class LiningInternalFormat {
    SRGB8_A8,
    RGBA8
}

enum class LiningWrapMode {
    CLAMP_TO_EDGE,
    REPEAT
}

data class TextureUploadSpec(
    val id: String,
    val width: Int,
    val height: Int,
    val usageFlags: Int,
    val levels: Int,
    val internalFormat: LiningInternalFormat,
    val wrapMode: LiningWrapMode,
    val generateMipmaps: Boolean
)

object MetroLiningTextureSpecs {
    fun computeFullMipLevels(width: Int, height: Int): Int {
        var dim = maxOf(width, height).coerceAtLeast(1)
        var levels = 1
        while (dim > 1) {
            dim = dim ushr 1
            levels++
        }
        return levels
    }

    fun forUploadedTexture(
        id: String,
        width: Int,
        height: Int,
        srgb: Boolean,
        wrapRepeat: Boolean,
        generateMipmaps: Boolean = true
    ): TextureUploadSpec = TextureUploadSpec(
        id = id,
        width = width,
        height = height,
        usageFlags = if (generateMipmaps) FilamentTextureUsageFlags.DEFAULT_MIPMAPPABLE else FilamentTextureUsageFlags.DEFAULT,
        levels = if (generateMipmaps) computeFullMipLevels(width, height) else 1,
        internalFormat = if (srgb) LiningInternalFormat.SRGB8_A8 else LiningInternalFormat.RGBA8,
        wrapMode = if (wrapRepeat) LiningWrapMode.REPEAT else LiningWrapMode.CLAMP_TO_EDGE,
        generateMipmaps = generateMipmaps
    )

    val ALL_FIVE_TEXTURES: List<TextureUploadSpec> = listOf(
        forUploadedTexture("suelo_modular_base_color", 1024, 1024, srgb = true, wrapRepeat = false),
        forUploadedTexture("suelo_modular_normal", 1024, 1024, srgb = false, wrapRepeat = false),
        forUploadedTexture(
            "paredes_modulares_base_color",
            MetroLiningMaterialPresets.WALL_ACCENT_CROP_W,
            MetroLiningMaterialPresets.WALL_ACCENT_CROP_H,
            srgb = true,
            wrapRepeat = true
        ),
        forUploadedTexture(
            "paredes_modulares_normal",
            MetroLiningMaterialPresets.WALL_ACCENT_CROP_W,
            MetroLiningMaterialPresets.WALL_ACCENT_CROP_H,
            srgb = false,
            wrapRepeat = true
        ),
        forUploadedTexture("wall_plain_base_color", 316, 1064, srgb = true, wrapRepeat = true)
    )
}

/**
 * Pure-Kotlin attachment gating and post-attach verification policy.
 * Separates build-phase attachment (before `snapshot.status` is promoted to `"OK"`)
 * from steady-state synchronization (which strictly requires `status == "OK"`).
 */
data class LiningAttachmentCheckInput(
    val expectedEngineGeneration: Long,
    val builtForEngineGeneration: Long,
    val liningEnabled: Boolean,
    val hiddenForCruise: Boolean,
    val initiallyVisible: Boolean,
    val status: String,
    val floorEntityCount: Int,
    val floorHasRenderableCount: Int,
    val floorInSceneCount: Int,
    val attached: Boolean,
    val isBuildPhaseAttach: Boolean
)

data class LiningAttachmentCheckResult(
    val shouldAttach: Boolean,
    val verified: Boolean,
    val diagnosticMessage: String
)

object MetroLiningAttachmentPolicy {
    fun shouldAttach(
        liningEnabled: Boolean,
        hiddenForCruise: Boolean,
        builtForEngineGeneration: Long,
        expectedEngineGeneration: Long,
        floorEntityCount: Int,
        status: String,
        isBuildPhaseAttach: Boolean
    ): Boolean {
        val statusAllowsAttach = isBuildPhaseAttach || status == "OK"
        return liningEnabled &&
            !hiddenForCruise &&
            statusAllowsAttach &&
            builtForEngineGeneration == expectedEngineGeneration &&
            floorEntityCount > 0
    }

    fun verify(input: LiningAttachmentCheckInput): LiningAttachmentCheckResult {
        val wantAttach = shouldAttach(
            liningEnabled = input.liningEnabled,
            hiddenForCruise = input.hiddenForCruise,
            builtForEngineGeneration = input.builtForEngineGeneration,
            expectedEngineGeneration = input.expectedEngineGeneration,
            floorEntityCount = input.floorEntityCount,
            status = input.status,
            isBuildPhaseAttach = input.isBuildPhaseAttach
        )
        val genOk = input.builtForEngineGeneration == input.expectedEngineGeneration
        val nonEmpty = input.floorEntityCount > 0
        val allHaveRm = nonEmpty && input.floorHasRenderableCount == input.floorEntityCount
        val sceneOk = !input.initiallyVisible ||
            (nonEmpty && input.floorInSceneCount == input.floorEntityCount && input.attached)
        val verified = genOk && nonEmpty && allHaveRm && sceneOk
        val msg = if (verified) {
            "OK"
        } else {
            "Floor attach verify failed: gen=${input.builtForEngineGeneration}/${input.expectedEngineGeneration} " +
                "inScene=${input.floorInSceneCount}/${input.floorEntityCount} " +
                "hasRm=${input.floorHasRenderableCount}/${input.floorEntityCount} " +
                "attached=${input.attached} cruiseHidden=${input.hiddenForCruise}"
        }
        return LiningAttachmentCheckResult(
            shouldAttach = wantAttach,
            verified = verified,
            diagnosticMessage = msg
        )
    }
}

/**
 * Pure-Kotlin state transition helper mirroring [WorldChunkManager]'s station hide/restore
 * ordering so JVM tests verify that procedural floor and modular lining floor are NEVER
 * simultaneously attached (Z-fighting) and NEVER both detached while docked.
 */
data class FloorTransitionSnapshot(
    val stationHiddenForCruise: Boolean,
    val modularLiningAttached: Boolean,
    val proceduralFloorAttached: Boolean
)

object MetroTransitFloorTransition {
    /**
     * Exact authoritative order used on every CRUISE <-> DOCKED and abort-restore transition:
     * 1. Update modular lining cruise-hide attachment FIRST (so `scene.hasEntity` is current).
     * 2. Evaluate [FloorVisibilityPolicy.decide] and sync procedural floor entities immediately.
     */
    fun applyStationHiddenState(
        hideStation: Boolean,
        engineGeneration: Long,
        builtForEngineGeneration: Long,
        liningEnabledPref: Boolean,
        status: String,
        floorEntityCount: Int,
        renderablesValid: Boolean
    ): FloorTransitionSnapshot {
        val liningAttached = !hideStation &&
            liningEnabledPref &&
            status == "OK" &&
            builtForEngineGeneration == engineGeneration &&
            floorEntityCount > 0 &&
            renderablesValid
        val decision = FloorVisibilityPolicy.decide(
            FloorLiningLifecycleState(
                engineGeneration = engineGeneration,
                builtForEngineGeneration = builtForEngineGeneration,
                liningEnabledPref = liningEnabledPref,
                status = status,
                floorEntityCount = floorEntityCount,
                allEntitiesValidAndInScene = liningAttached,
                stationHiddenForCruise = hideStation
            )
        )
        return FloorTransitionSnapshot(
            stationHiddenForCruise = hideStation,
            modularLiningAttached = liningAttached,
            proceduralFloorAttached = decision.showProceduralFloor
        )
    }
}



