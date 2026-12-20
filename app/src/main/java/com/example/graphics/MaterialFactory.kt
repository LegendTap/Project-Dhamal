package com.example.graphics

import android.util.Log
import com.example.world.DistrictType
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.filamat.MaterialBuilder

data class DistrictMaterialSet(
    val concreteWalls: MaterialInstance,
    val concreteFloor: MaterialInstance,
    val tileWall: MaterialInstance,
    val rustedMetal: MaterialInstance,
    val lightTube: MaterialInstance,
    val waterFilm: MaterialInstance?
)

class MaterialFactory(private val engine: Engine) {

    private val materials = mutableListOf<Material>()
    private val instances = mutableListOf<MaterialInstance>()

    val brutalistConcreteMaterial: Material
    val metroTilesMaterial: Material
    val rustedMetalMaterial: Material
    val fluorescentTubeMaterial: Material
    val silhouetteMaterial: Material
    val glassTintMaterial: Material

    val concreteInstance: MaterialInstance
    val concreteFloorInstance: MaterialInstance
    val platformCurbInstance: MaterialInstance
    val tileWallInstance: MaterialInstance
    val rustedMetalInstance: MaterialInstance
    val railMetalInstance: MaterialInstance
    val fluorescentInstance: MaterialInstance
    val emergencyLightInstance: MaterialInstance
    val statusGreenLedInstance: MaterialInstance
    val signageAmberInstance: MaterialInstance
    val signageCyanInstance: MaterialInstance
    val glassTintInstance: MaterialInstance
    val silhouetteInstance: MaterialInstance

    private val floodedConcreteWalls: MaterialInstance
    private val floodedConcreteFloor: MaterialInstance
    private val floodedTileWall: MaterialInstance
    private val floodedRustedMetal: MaterialInstance
    private val floodedLightTube: MaterialInstance
    private val floodedWaterFilm: MaterialInstance

    private val bunkerConcreteWalls: MaterialInstance
    private val bunkerConcreteFloor: MaterialInstance
    private val bunkerTileWall: MaterialInstance
    private val bunkerRustedMetal: MaterialInstance
    private val bunkerLightTube: MaterialInstance

    private val metroSet: DistrictMaterialSet
    private val floodedSet: DistrictMaterialSet
    private val bunkerSet: DistrictMaterialSet

    init {
        MaterialBuilder.init()

        val targetApi = when (engine.backend) {
            Engine.Backend.VULKAN -> MaterialBuilder.TargetApi.VULKAN
            else -> MaterialBuilder.TargetApi.OPENGL
        }

        brutalistConcreteMaterial = compileMaterial(
            name = "BrutalistConcreteWet",
            targetApi = targetApi,
            requireUv = true,
            configure = {
                uniformParameter(MaterialBuilder.UniformType.FLOAT3, "tintColor")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "puddleCoverage")
            },
            fragmentCode = """
                float hash21(vec2 p) {
                    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                    p3 += dot(p3, p3.yzx + 33.33);
                    return fract((p3.x + p3.y) * p3.z);
                }

                float valueNoise(vec2 p) {
                    vec2 i = mod(floor(p), 64.0);
                    vec2 f = fract(p);
                    vec2 u = f * f * (3.0 - 2.0 * f);
                    float a = hash21(i);
                    float b = hash21(i + vec2(1.0, 0.0));
                    float c = hash21(i + vec2(0.0, 1.0));
                    float d = hash21(i + vec2(1.0, 1.0));
                    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
                }

                float fbm(vec2 p) {
                    float v = 0.0;
                    float amp = 0.5;
                    vec2 q = mod(p, 64.0);
                    for (int i = 0; i < 4; i++) {
                        v += amp * valueNoise(q);
                        q = mod(q * 2.03 + vec2(17.1, 31.7), 64.0);
                        amp *= 0.5;
                    }
                    return v;
                }

                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec2 uv = mod(getUV0(), 32.0);
                    vec2 pCoord = uv * 1.45;

                    float grain = fbm(pCoord * 6.5);
                    float stains = fbm(pCoord * 1.4 + vec2(4.2, 9.1));
                    float puddleNoise = fbm(uv * 0.42 + vec2(1.7, 3.3));
                    float puddleThreshold = 1.0 - clamp(materialParams.puddleCoverage, 0.0, 0.95);
                    float puddleMask = smoothstep(puddleThreshold, puddleThreshold + 0.08, puddleNoise);

                    vec2 formGrid = fract(uv * vec2(1.0, 2.0));
                    float seam = smoothstep(0.0, 0.025, formGrid.x) * smoothstep(0.0, 0.025, formGrid.y);

                    vec3 dryBase = mix(vec3(0.16, 0.17, 0.175), vec3(0.32, 0.33, 0.34), grain);
                    dryBase *= mix(0.68, 1.05, stains);
                    dryBase *= mix(0.78, 1.0, seam);
                    dryBase *= materialParams.tintColor;

                    vec3 wetBase = dryBase * 0.48;
                    material.baseColor = vec4(clamp(mix(dryBase, wetBase, puddleMask), 0.02, 0.48), 1.0);
                    material.metallic = 0.0;
                    material.roughness = clamp(mix(0.86 - grain * 0.14, 0.14, puddleMask), 0.08, 0.98);
                    material.reflectance = clamp(mix(0.35, 0.62, puddleMask), 0.05, 0.95);
                    material.ambientOcclusion = clamp(mix(0.65, 1.0, seam * stains), 0.1, 1.0);
                }
            """.trimIndent()
        )

        metroTilesMaterial = compileMaterial(
            name = "GrimeMetroTiles",
            targetApi = targetApi,
            requireUv = true,
            configure = {
                uniformParameter(MaterialBuilder.UniformType.FLOAT3, "tileTint")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "grimeAmount")
            },
            fragmentCode = """
                float hash21(vec2 p) {
                    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                    p3 += dot(p3, p3.yzx + 33.33);
                    return fract((p3.x + p3.y) * p3.z);
                }

                float vNoise(vec2 p) {
                    vec2 i = mod(floor(p), 64.0);
                    vec2 f = fract(p);
                    vec2 u = f * f * (3.0 - 2.0 * f);
                    return mix(
                        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
                        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
                        u.y
                    );
                }

                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec2 uv = mod(getUV0(), 32.0);
                    // Horizontal 2:1 running-bond metro brick (~0.42 m x 0.21 m at uvScale=0.40)
                    // aligned with concourse WALL_PLAIN bricks (0.37 m x 0.184 m).
                    vec2 tileScale = vec2(6.0, 12.0);
                    vec2 tilePos = uv * tileScale;
                    float rowIdx = floor(tilePos.y);
                    tilePos.x += mod(rowIdx, 2.0) * 0.5;
                    vec2 tileId = mod(floor(tilePos), 64.0);
                    vec2 cell = fract(tilePos);

                    float edgeX = min(cell.x, 1.0 - cell.x);
                    float edgeY = min(cell.y, 1.0 - cell.y);
                    float grout = 1.0 - smoothstep(0.02, 0.065, min(edgeX, edgeY * 2.0));

                    float perTileTone = 0.90 + 0.12 * hash21(tileId);
                    float drip = vNoise(vec2(uv.x * 3.0, uv.y * 0.9));
                    float grimeMask = clamp(drip * 0.58 + vNoise(uv * 4.5) * 0.18, 0.0, 1.0);
                    grimeMask *= clamp(materialParams.grimeAmount, 0.0, 1.0);

                    vec3 cleanTile = materialParams.tileTint * perTileTone;
                    vec3 grimeColor = vec3(0.095, 0.098, 0.090);
                    vec3 groutColor = mix(materialParams.tileTint * 0.52, vec3(0.11, 0.11, 0.105), 0.45);

                    vec3 surface = mix(cleanTile, grimeColor, grimeMask * 0.52);
                    surface = mix(surface, groutColor, grout * 0.72);

                    material.baseColor = vec4(clamp(surface, 0.015, 0.52), 1.0);
                    material.metallic = 0.0;
                    material.roughness = clamp(mix(0.68, 0.92, max(grout, grimeMask * 0.70)), 0.08, 0.98);
                    material.reflectance = clamp(mix(0.32, 0.22, grout), 0.05, 0.95);
                    material.ambientOcclusion = clamp(1.0 - grout * 0.22, 0.15, 1.0);
                }
            """.trimIndent()
        )

        rustedMetalMaterial = compileMaterial(
            name = "RustedIndustrialMetal",
            targetApi = targetApi,
            requireUv = true,
            configure = {
                uniformParameter(MaterialBuilder.UniformType.FLOAT3, "steelColor")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "rustLevel")
            },
            fragmentCode = """
                float hash21(vec2 p) {
                    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                    p3 += dot(p3, p3.yzx + 33.33);
                    return fract((p3.x + p3.y) * p3.z);
                }

                float vNoise(vec2 p) {
                    vec2 i = mod(floor(p), 64.0);
                    vec2 f = fract(p);
                    vec2 u = f * f * (3.0 - 2.0 * f);
                    return mix(
                        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
                        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
                        u.y
                    );
                }

                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec2 uv = mod(getUV0(), 32.0);
                    float brushed = vNoise(vec2(uv.x * 48.0, uv.y * 4.0));
                    float patchNoise = vNoise(uv * 5.0) * 0.65 + vNoise(uv * 17.0) * 0.35;
                    float rustMask = smoothstep(1.0 - materialParams.rustLevel, 1.08 - materialParams.rustLevel, patchNoise);

                    vec3 steel = materialParams.steelColor * (0.78 + 0.32 * brushed);
                    vec3 rust = mix(vec3(0.16, 0.055, 0.025), vec3(0.32, 0.12, 0.045), vNoise(uv * 24.0));

                    material.baseColor = vec4(clamp(mix(steel, rust, rustMask), 0.01, 0.95), 1.0);
                    material.metallic = clamp(mix(0.90, 0.12, rustMask), 0.0, 1.0);
                    material.roughness = clamp(mix(0.32 + brushed * 0.15, 0.89, rustMask), 0.08, 0.98);
                    material.ambientOcclusion = clamp(mix(0.85, 0.60, rustMask), 0.1, 1.0);
                }
            """.trimIndent()
        )

        fluorescentTubeMaterial = compileMaterial(
            name = "EmissiveFluorescentTube",
            targetApi = targetApi,
            requireUv = true,
            configure = {
                uniformParameter(MaterialBuilder.UniformType.FLOAT3, "emissiveColor")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "flickerIntensity")
            },
            fragmentCode = """
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    vec2 uv = getUV0();
                    float tubeFalloff = clamp(1.0 - abs(fract(uv.x) - 0.5) * 0.35, 0.25, 1.0);
                    float intensity = max(0.05, materialParams.flickerIntensity) * tubeFalloff;
                    material.baseColor = vec4(vec3(0.65, 0.72, 0.70), 1.0);
                    material.roughness = 0.25;
                    material.emissive = vec4(materialParams.emissiveColor * intensity, 0.0);
                }
            """.trimIndent()
        )

        silhouetteMaterial = compileMaterial(
            name = "RemotePlayerSilhouette",
            targetApi = targetApi,
            requireUv = false,
            configure = {
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "anomalyGlow")
            },
            fragmentCode = """
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    material.baseColor = vec4(0.04, 0.045, 0.05, 1.0);
                    material.roughness = 0.78;
                    material.metallic = 0.15;
                    float glow = clamp(materialParams.anomalyGlow, 0.0, 1.0);
                    material.emissive = vec4(vec3(0.55, 0.10, 0.08) * glow * 1.4, 0.0);
                }
            """.trimIndent()
        )

        glassTintMaterial = compileTransparentGlassMaterial(targetApi)

        // Base & ABANDONED_METRO MaterialInstances (muted aged tile tint & damp concrete)
        concreteInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("ConcreteWalls").apply {
                setParameter("puddleCoverage", 0.22f)
                setParameter("tintColor", 0.88f, 0.91f, 0.93f)
            }
        )
        concreteFloorInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("ConcreteFloor").apply {
                setParameter("puddleCoverage", 0.50f)
                setParameter("tintColor", 0.82f, 0.86f, 0.88f)
            }
        )
        platformCurbInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("PlatformCurbNeutral").apply {
                setParameter("puddleCoverage", 0.0f)
                setParameter("tintColor", 1.55f, 1.54f, 1.48f)
            }
        )
        tileWallInstance = registerInstance(
            metroTilesMaterial.createInstance("MetroTiles").apply {
                setParameter("tileTint", 0.30f, 0.31f, 0.29f)
                setParameter("grimeAmount", 0.55f)
            }
        )
        rustedMetalInstance = registerInstance(
            rustedMetalMaterial.createInstance("RustedMetal").apply {
                setParameter("steelColor", 0.24f, 0.27f, 0.30f)
                setParameter("rustLevel", 0.58f)
            }
        )
        railMetalInstance = registerInstance(
            rustedMetalMaterial.createInstance("RailMetal").apply {
                setParameter("steelColor", 0.36f, 0.38f, 0.40f)
                setParameter("rustLevel", 0.34f)
            }
        )
        fluorescentInstance = registerInstance(
            fluorescentTubeMaterial.createInstance("FluorescentTube").apply {
                setParameter("emissiveColor", 0.78f, 0.95f, 0.90f)
                setParameter("flickerIntensity", 1.9f)
            }
        )
        emergencyLightInstance = registerInstance(
            fluorescentTubeMaterial.createInstance("EmergencyLight").apply {
                setParameter("emissiveColor", 0.98f, 0.28f, 0.14f)
                setParameter("flickerIntensity", 1.5f)
            }
        )
        statusGreenLedInstance = registerInstance(
            fluorescentTubeMaterial.createInstance("BreakerLed").apply {
                setParameter("emissiveColor", 0.22f, 0.88f, 0.45f)
                setParameter("flickerIntensity", 1.2f)
            }
        )
        signageAmberInstance = registerInstance(
            fluorescentTubeMaterial.createInstance("SignageAmber").apply {
                setParameter("emissiveColor", 0.96f, 0.74f, 0.26f)
                setParameter("flickerIntensity", 1.35f)
            }
        )
        signageCyanInstance = registerInstance(
            fluorescentTubeMaterial.createInstance("SignageCyan").apply {
                setParameter("emissiveColor", 0.42f, 0.88f, 0.86f)
                setParameter("flickerIntensity", 1.25f)
            }
        )
        glassTintInstance = registerInstance(
            glassTintMaterial.createInstance("GlassTintBlend").apply {
                setParameter(
                    "tintColor",
                    com.example.world.render.WindowGlassPolicy.BLEND_GLASS_TINT_R,
                    com.example.world.render.WindowGlassPolicy.BLEND_GLASS_TINT_G,
                    com.example.world.render.WindowGlassPolicy.BLEND_GLASS_TINT_B
                )
                setParameter("opacity", com.example.world.render.WindowGlassPolicy.BLEND_GLASS_ALPHA)
            }
        )
        silhouetteInstance = registerInstance(
            silhouetteMaterial.createInstance("RemoteSilhouette").apply {
                setParameter("anomalyGlow", 0.15f)
            }
        )

        // FLOODED_MAINTENANCE MaterialInstance overrides (zero extra shader compilations)
        floodedConcreteWalls = registerInstance(
            brutalistConcreteMaterial.createInstance("FloodedConcreteWalls").apply {
                setParameter("puddleCoverage", 0.45f)
                setParameter("tintColor", 0.64f, 0.74f, 0.78f)
            }
        )
        floodedConcreteFloor = registerInstance(
            brutalistConcreteMaterial.createInstance("FloodedConcreteFloor").apply {
                setParameter("puddleCoverage", 0.90f)
                setParameter("tintColor", 0.52f, 0.60f, 0.64f)
            }
        )
        floodedTileWall = registerInstance(
            metroTilesMaterial.createInstance("FloodedTiles").apply {
                setParameter("tileTint", 0.19f, 0.25f, 0.26f)
                setParameter("grimeAmount", 0.90f)
            }
        )
        floodedRustedMetal = registerInstance(
            rustedMetalMaterial.createInstance("FloodedMetal").apply {
                setParameter("steelColor", 0.20f, 0.25f, 0.27f)
                setParameter("rustLevel", 0.76f)
            }
        )
        floodedLightTube = registerInstance(
            fluorescentTubeMaterial.createInstance("FloodedTube").apply {
                setParameter("emissiveColor", 0.58f, 0.88f, 0.84f)
                setParameter("flickerIntensity", 1.6f)
            }
        )
        floodedWaterFilm = registerInstance(
            brutalistConcreteMaterial.createInstance("FloodedWaterFilm").apply {
                setParameter("puddleCoverage", 0.95f)
                setParameter("tintColor", 0.14f, 0.22f, 0.25f)
            }
        )

        // DEEP_BUNKER MaterialInstance overrides (zero extra shader compilations)
        bunkerConcreteWalls = registerInstance(
            brutalistConcreteMaterial.createInstance("BunkerConcreteWalls").apply {
                setParameter("puddleCoverage", 0.12f)
                setParameter("tintColor", 0.60f, 0.57f, 0.56f)
            }
        )
        bunkerConcreteFloor = registerInstance(
            brutalistConcreteMaterial.createInstance("BunkerConcreteFloor").apply {
                setParameter("puddleCoverage", 0.18f)
                setParameter("tintColor", 0.56f, 0.54f, 0.52f)
            }
        )
        bunkerTileWall = registerInstance(
            metroTilesMaterial.createInstance("BunkerPanels").apply {
                setParameter("tileTint", 0.18f, 0.17f, 0.17f)
                setParameter("grimeAmount", 0.72f)
            }
        )
        bunkerRustedMetal = registerInstance(
            rustedMetalMaterial.createInstance("BunkerMetal").apply {
                setParameter("steelColor", 0.30f, 0.22f, 0.20f)
                setParameter("rustLevel", 0.66f)
            }
        )
        bunkerLightTube = registerInstance(
            fluorescentTubeMaterial.createInstance("BunkerTube").apply {
                setParameter("emissiveColor", 0.95f, 0.44f, 0.26f)
                setParameter("flickerIntensity", 1.4f)
            }
        )

        metroSet = DistrictMaterialSet(
            concreteWalls = concreteInstance,
            concreteFloor = concreteFloorInstance,
            tileWall = tileWallInstance,
            rustedMetal = rustedMetalInstance,
            lightTube = fluorescentInstance,
            waterFilm = null
        )
        floodedSet = DistrictMaterialSet(
            concreteWalls = floodedConcreteWalls,
            concreteFloor = floodedConcreteFloor,
            tileWall = floodedTileWall,
            rustedMetal = floodedRustedMetal,
            lightTube = floodedLightTube,
            waterFilm = floodedWaterFilm
        )
        bunkerSet = DistrictMaterialSet(
            concreteWalls = bunkerConcreteWalls,
            concreteFloor = bunkerConcreteFloor,
            tileWall = bunkerTileWall,
            rustedMetal = bunkerRustedMetal,
            lightTube = bunkerLightTube,
            waterFilm = null
        )
    }

    fun forDistrict(district: DistrictType): DistrictMaterialSet = when (district) {
        DistrictType.ABANDONED_METRO -> metroSet
        DistrictType.FLOODED_MAINTENANCE -> floodedSet
        DistrictType.DEEP_BUNKER -> bunkerSet
    }

    private fun registerInstance(inst: MaterialInstance): MaterialInstance {
        instances.add(inst)
        return inst
    }

    private fun compileMaterial(
        name: String,
        targetApi: MaterialBuilder.TargetApi,
        requireUv: Boolean,
        configure: MaterialBuilder.() -> Unit,
        fragmentCode: String
    ): Material {
        val builder = MaterialBuilder()
            .name(name)
            .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
            .shading(MaterialBuilder.Shading.LIT)
            .platform(MaterialBuilder.Platform.MOBILE)
            .targetApi(targetApi)
            .optimization(MaterialBuilder.Optimization.NONE)

        if (requireUv) {
            builder.require(MaterialBuilder.VertexAttribute.UV0)
        }
        builder.configure()
        builder.material(fragmentCode)

        val pkg = builder.build()
        check(pkg.isValid) { "Failed to compile procedural Filament material: $name" }

        val buffer = pkg.buffer
        val material = Material.Builder()
            .payload(buffer, buffer.remaining())
            .build(engine)

        Log.i(TAG, "Compiled runtime procedural PBR material: $name")
        materials.add(material)
        return material
    }

    private fun compileTransparentGlassMaterial(targetApi: MaterialBuilder.TargetApi): Material {
        val builder = MaterialBuilder()
            .name("ArchitecturalGlassBlend")
            .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
            .shading(MaterialBuilder.Shading.LIT)
            .blending(MaterialBuilder.BlendingMode.TRANSPARENT)
            .depthWrite(com.example.world.render.WindowGlassPolicy.BLEND_GLASS_DEPTH_WRITE)
            .doubleSided(true)
            .platform(MaterialBuilder.Platform.MOBILE)
            .targetApi(targetApi)
            .optimization(MaterialBuilder.Optimization.NONE)
            .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "tintColor")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "opacity")
            .material(
                """
                void material(inout MaterialInputs material) {
                    prepareMaterial(material);
                    float a = clamp(materialParams.opacity, 0.02, 0.45);
                    material.baseColor = vec4(materialParams.tintColor * a, a);
                    material.metallic = 0.0;
                    material.roughness = 0.12;
                    material.reflectance = 0.55;
                }
                """.trimIndent()
            )
        val pkg = builder.build()
        check(pkg.isValid) { "Failed to compile ArchitecturalGlassBlend" }
        val buffer = pkg.buffer
        val material = Material.Builder()
            .payload(buffer, buffer.remaining())
            .build(engine)
        Log.i(TAG, "Compiled runtime BLEND glass material (depthWrite=${com.example.world.render.WindowGlassPolicy.BLEND_GLASS_DEPTH_WRITE})")
        materials.add(material)
        return material
    }

    fun updateFluorescentFlicker(mainIntensity: Float, emergencyIntensity: Float) {
        fluorescentInstance.setParameter("flickerIntensity", mainIntensity)
        floodedLightTube.setParameter("flickerIntensity", mainIntensity * 0.85f)
        bunkerLightTube.setParameter("flickerIntensity", mainIntensity * 0.72f)
        emergencyLightInstance.setParameter("flickerIntensity", emergencyIntensity)
    }

    fun destroy() {
        instances.forEach { engine.destroyMaterialInstance(it) }
        instances.clear()

        materials.forEach { engine.destroyMaterial(it) }
        materials.clear()
        MaterialBuilder.shutdown()
    }

    companion object {
        private const val TAG = "MaterialFactory"
    }
}
