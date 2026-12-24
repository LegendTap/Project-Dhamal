package com.example.graphics

import android.util.Log
import com.example.world.DistrictType
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.filamat.MaterialBuilder
import java.util.concurrent.atomic.AtomicBoolean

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
    val undergroundWaterMaterial: Material
    val undergroundWaterOpaqueMaterial: Material
    val undergroundWaterUltraMaterial: Material?
    var ultraCompileFailureReason: String? = null
        private set
    val isUltraWaterCompiled: Boolean
        get() = undergroundWaterUltraMaterial != null && ultraPlanarWaterInstance != null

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
    val basaltRockInstance: MaterialInstance
    val brecciaRockInstance: MaterialInstance
    val dampBasaltInstance: MaterialInstance
    val cavernSteelInstance: MaterialInstance
    val signBackplateInstance: MaterialInstance

    val dampWaterFilmInstance: MaterialInstance
    val shallowWaterInstance: MaterialInstance
    val standingWaterInstance: MaterialInstance
    val deepWaterInstance: MaterialInstance
    val lowOpaqueWaterInstance: MaterialInstance
    val ultraPlanarWaterInstance: MaterialInstance?

    // Keyed by Filament nativeObject pointer because RenderableManager.getMaterialInstanceAt()
    // allocates a new Java wrapper instance on every call in Filament 1.82.0.
    private val waterInstanceNativePtrs = HashMap<Long, WaterSurfaceVariant>(8)
    private val floodedWallInstances = ArrayList<MaterialInstance>(4)
    private val reflectionSampler = TextureSampler(
        TextureSampler.MinFilter.LINEAR,
        TextureSampler.MagFilter.LINEAR,
        TextureSampler.WrapMode.CLAMP_TO_EDGE
    )

    @Volatile
    private var activeWaterPreset: String = "MEDIUM"

    @Volatile
    private var ultraPlanarActive: Boolean = false

    @Volatile
    private var boundReflectionTex: Texture? = null
    @Volatile
    private var boundRefractionTex: Texture? = null
    @Volatile
    private var lastReadyFlagX: Int = 0
    @Volatile
    private var lastReadyFlagY: Int = 0
    private var lastStdWaterTime: Float = 0f

    @Volatile
    private var isDestroyed: Boolean = false

    val waterFilmInstance: MaterialInstance
        get() = when {
            activeWaterPreset.equals("LOW", ignoreCase = true) -> lowOpaqueWaterInstance
            ultraPlanarActive -> ultraPlanarWaterInstance ?: shallowWaterInstance
            else -> shallowWaterInstance
        }

    private val floodedConcreteWalls: MaterialInstance
    private val floodedConcreteFloor: MaterialInstance
    private val floodedTileWall: MaterialInstance
    private val floodedRustedMetal: MaterialInstance
    private val floodedLightTube: MaterialInstance

    private val bunkerConcreteWalls: MaterialInstance
    private val bunkerConcreteFloor: MaterialInstance
    private val bunkerTileWall: MaterialInstance
    private val bunkerRustedMetal: MaterialInstance
    private val bunkerLightTube: MaterialInstance

    private val metroSet: DistrictMaterialSet
    private val floodedSet: DistrictMaterialSet
    private val bunkerSet: DistrictMaterialSet
    private val regionSets = HashMap<String, DistrictMaterialSet>()

    init {
        ensureMaterialBuilderInitialized()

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
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "wetBandStrength")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "waterLineRelY")
                uniformParameter(MaterialBuilder.UniformType.FLOAT2, "camWorldXZ")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "waterTime")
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
                    vec3 baseCol = mix(dryBase, wetBase, puddleMask);
                    float roughVal = mix(0.86 - grain * 0.14, 0.14, puddleMask);
                    float reflVal = mix(0.35, 0.62, puddleMask);
                    if (materialParams.wetBandStrength > 0.001) {
                        // Use API-level user world position so camera eyeHeight (1.44m), shake, and reflectionCamera never shift waterline.
                        vec3 uPos = getUserWorldPosition();
                        float hAbove = uPos.y - materialParams.waterLineRelY;
                        vec2 wallXZ = uPos.xz + materialParams.camWorldXZ;
                        float wickNoise = valueNoise(wallXZ * 0.85 + vec2(2.3, 5.7)) * 0.65 + valueNoise(wallXZ * 2.1 + vec2(9.1, 1.4)) * 0.35;
                        float bandTop = mix(0.24, 0.36, wickNoise);
                        float wBand = (1.0 - smoothstep(0.0, bandTop, hAbove)) * clamp(materialParams.wetBandStrength, 0.0, 1.0);
                        baseCol *= mix(1.0, 0.52, wBand);
                        roughVal = mix(roughVal, 0.18, wBand);
                        reflVal = mix(reflVal, 0.62, wBand);
                        float wt = materialParams.waterTime;
                        float lapWave = sin(wallXZ.x * 3.1 + wallXZ.y * 2.7 + wt * 2.4) * 0.010
                            + sin(wallXZ.x * 7.3 - wallXZ.y * 5.9 - wt * 3.8) * 0.006;
                        float lapTop = clamp(0.024 + lapWave, 0.008, 0.042);
                        float wLap = (1.0 - smoothstep(0.0, lapTop, hAbove)) * step(-0.02, hAbove)
                            * clamp(materialParams.wetBandStrength, 0.0, 1.0);
                        baseCol *= mix(1.0, 0.78, wLap);
                        roughVal = mix(roughVal, 0.14, wLap);
                        reflVal = mix(reflVal, 0.72, wLap);
                    }
                    material.baseColor = vec4(clamp(baseCol, 0.02, 0.48), 1.0);
                    material.metallic = 0.0;
                    material.roughness = clamp(roughVal, 0.08, 0.98);
                    material.reflectance = clamp(reflVal, 0.05, 0.95);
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
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "wetBandStrength")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "waterLineRelY")
                uniformParameter(MaterialBuilder.UniformType.FLOAT2, "camWorldXZ")
                uniformParameter(MaterialBuilder.UniformType.FLOAT, "waterTime")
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
                    float tileRough = mix(0.68, 0.92, max(grout, grimeMask * 0.70));
                    float tileRefl = mix(0.32, 0.22, grout);
                    if (materialParams.wetBandStrength > 0.001) {
                        // Use API-level user world position so camera eyeHeight (1.44m), shake, and reflectionCamera never shift waterline.
                        vec3 uPos = getUserWorldPosition();
                        float hAbove = uPos.y - materialParams.waterLineRelY;
                        vec2 wallXZ = uPos.xz + materialParams.camWorldXZ;
                        float wickNoise = vNoise(wallXZ * 0.85 + vec2(2.3, 5.7)) * 0.65 + vNoise(wallXZ * 2.1 + vec2(9.1, 1.4)) * 0.35;
                        float bandTop = mix(0.24, 0.36, wickNoise);
                        float wBand = (1.0 - smoothstep(0.0, bandTop, hAbove)) * clamp(materialParams.wetBandStrength, 0.0, 1.0);
                        surface *= mix(1.0, 0.52, wBand);
                        tileRough = mix(tileRough, 0.18, wBand);
                        tileRefl = mix(tileRefl, 0.64, wBand);
                        float wt = materialParams.waterTime;
                        float lapWave = sin(wallXZ.x * 3.1 + wallXZ.y * 2.7 + wt * 2.4) * 0.010
                            + sin(wallXZ.x * 7.3 - wallXZ.y * 5.9 - wt * 3.8) * 0.006;
                        float lapTop = clamp(0.024 + lapWave, 0.008, 0.042);
                        float wLap = (1.0 - smoothstep(0.0, lapTop, hAbove)) * step(-0.02, hAbove)
                            * clamp(materialParams.wetBandStrength, 0.0, 1.0);
                        surface *= mix(1.0, 0.78, wLap);
                        tileRough = mix(tileRough, 0.14, wLap);
                        tileRefl = mix(tileRefl, 0.74, wLap);
                    }

                    material.baseColor = vec4(clamp(surface, 0.015, 0.52), 1.0);
                    material.metallic = 0.0;
                    material.roughness = clamp(tileRough, 0.08, 0.98);
                    material.reflectance = clamp(tileRefl, 0.05, 0.95);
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
        undergroundWaterMaterial = compileUndergroundWaterMaterial(targetApi, opaqueFallback = false)
        undergroundWaterOpaqueMaterial = compileUndergroundWaterMaterial(targetApi, opaqueFallback = true)
        undergroundWaterUltraMaterial = compileUltraPlanarWaterMaterial(targetApi)

        // Base & ABANDONED_METRO MaterialInstances (muted aged tile tint & damp concrete)
        concreteInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("ConcreteWalls").apply {
                setParameter("puddleCoverage", 0.22f)
                setParameter("tintColor", 0.88f, 0.91f, 0.93f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        concreteFloorInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("ConcreteFloor").apply {
                setParameter("puddleCoverage", 0.50f)
                setParameter("tintColor", 0.82f, 0.86f, 0.88f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        platformCurbInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("PlatformCurbNeutral").apply {
                setParameter("puddleCoverage", 0.0f)
                setParameter("tintColor", 1.55f, 1.54f, 1.48f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        tileWallInstance = registerInstance(
            metroTilesMaterial.createInstance("MetroTiles").apply {
                setParameter("tileTint", 0.30f, 0.31f, 0.29f)
                setParameter("grimeAmount", 0.55f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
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
                    BLEND_GLASS_TINT_R,
                    BLEND_GLASS_TINT_G,
                    BLEND_GLASS_TINT_B
                )
                setParameter("opacity", BLEND_GLASS_ALPHA)
            }
        )
        silhouetteInstance = registerInstance(
            silhouetteMaterial.createInstance("RemoteSilhouette").apply {
                setParameter("anomalyGlow", 0.15f)
            }
        )
        // Phase 5E-1a FAULTLINE_CAVERN zero-shader MaterialInstances (dark weathered basalt / muted breccia / matte steel)
        basaltRockInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("CavernBasaltRock").apply {
                setParameter("puddleCoverage", 0.04f)
                setParameter("tintColor", 0.50f, 0.53f, 0.58f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        brecciaRockInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("CavernBrecciaRock").apply {
                setParameter("puddleCoverage", 0.08f)
                setParameter("tintColor", 0.52f, 0.45f, 0.41f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        dampBasaltInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("CavernDampBasalt").apply {
                setParameter("puddleCoverage", 0.36f)
                setParameter("tintColor", 0.32f, 0.36f, 0.40f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        cavernSteelInstance = registerInstance(
            rustedMetalMaterial.createInstance("CavernWeatheredSteel").apply {
                setParameter("steelColor", 0.28f, 0.31f, 0.35f)
                setParameter("rustLevel", 0.80f)
            }
        )
        signBackplateInstance = registerInstance(
            brutalistConcreteMaterial.createInstance("SignBackplate").apply {
                setParameter("puddleCoverage", 0.0f)
                setParameter("tintColor", 0.14f, 0.16f, 0.18f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )

        // FLOODED_MAINTENANCE MaterialInstance overrides (zero extra shader compilations)
        floodedConcreteWalls = registerInstance(
            brutalistConcreteMaterial.createInstance("FloodedConcreteWalls").apply {
                setParameter("puddleCoverage", 0.45f)
                setParameter("tintColor", 0.64f, 0.74f, 0.78f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        ).also { floodedWallInstances.add(it) }
        floodedConcreteFloor = registerInstance(
            brutalistConcreteMaterial.createInstance("FloodedConcreteFloor").apply {
                setParameter("puddleCoverage", 0.90f)
                setParameter("tintColor", 0.52f, 0.60f, 0.64f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        ).also { floodedWallInstances.add(it) }
        floodedTileWall = registerInstance(
            metroTilesMaterial.createInstance("FloodedTiles").apply {
                setParameter("tileTint", 0.19f, 0.25f, 0.26f)
                setParameter("grimeAmount", 0.90f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        ).also { floodedWallInstances.add(it) }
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
        dampWaterFilmInstance = registerWaterInstance(
            undergroundWaterMaterial.createInstance("WaterDampFilm"),
            WaterSurfaceVariant.DAMP_FILM
        )
        shallowWaterInstance = registerWaterInstance(
            undergroundWaterMaterial.createInstance("WaterShallow"),
            WaterSurfaceVariant.SHALLOW_WATER
        )
        standingWaterInstance = registerWaterInstance(
            undergroundWaterMaterial.createInstance("WaterStanding"),
            WaterSurfaceVariant.STANDING_WATER
        )
        deepWaterInstance = registerWaterInstance(
            undergroundWaterMaterial.createInstance("WaterDeep"),
            WaterSurfaceVariant.FLOODED_DEEP
        )
        lowOpaqueWaterInstance = registerInstance(
            undergroundWaterOpaqueMaterial.createInstance("WaterLowOpaque").apply {
                setPolygonOffset(
                    WaterMaterialPolicy.POLYGON_OFFSET_FACTOR,
                    WaterMaterialPolicy.POLYGON_OFFSET_UNITS
                )
                applyWaterParams(
                    this,
                    WaterMaterialPolicy.resolveParams(WaterSurfaceVariant.SHALLOW_WATER, "LOW"),
                    includeOpacity = false
                )
            }
        ).also { waterInstanceNativePtrs[it.nativeObject] = WaterSurfaceVariant.SHALLOW_WATER }
        ultraPlanarWaterInstance = undergroundWaterUltraMaterial?.let { ultraMat ->
            try {
                registerInstance(
                    ultraMat.createInstance("WaterUltraPlanar").apply {
                        setParameter(UltraWaterShader.UNIFORM_WATER_TIME, 0f)
                        setParameter(UltraWaterShader.UNIFORM_CAM_WORLD_XZ, 0f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_READY_FLAGS, 0f, 0f, 1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_PLAYER_STATE, 0f, 0f, 0f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_FLASHLIGHT_DIR, 0f, -0.2f, -0.98f, 1.777f)
                        setParameter(UltraWaterShader.UNIFORM_DRY_BOX_0, 10_000f, 10_000f, 10_001f, 10_001f)
                        setParameter(UltraWaterShader.UNIFORM_DRY_BOX_1, 10_000f, 10_000f, 10_001f, 10_001f)
                        setParameter(UltraWaterShader.UNIFORM_DRY_BOX_2, 10_000f, 10_000f, 10_001f, 10_001f)
                        setParameter(UltraWaterShader.UNIFORM_DRY_BOX_3, 10_000f, 10_000f, 10_001f, 10_001f)
                        setParameter(UltraWaterShader.UNIFORM_STEP_RIPPLE_0, 0f, 0f, -1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_STEP_RIPPLE_1, 0f, 0f, -1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_STEP_RIPPLE_2, 0f, 0f, -1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_STEP_RIPPLE_3, 0f, 0f, -1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_STEP_RIPPLE_4, 0f, 0f, -1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_STEP_RIPPLE_5, 0f, 0f, -1f, 0f)
                        setParameter(UltraWaterShader.UNIFORM_PORTAL_0, 10_000f, 10_000f, 0f, 1f)
                        setParameter(UltraWaterShader.UNIFORM_PORTAL_1, 10_000f, 10_000f, 0f, 1f)
                        setParameter(UltraWaterShader.UNIFORM_PORTAL_2, 10_000f, 10_000f, 0f, 1f)
                        setParameter(UltraWaterShader.UNIFORM_PORTAL_3, 10_000f, 10_000f, 0f, 1f)
                        for (slot in 0 until PlanarWaterMath.MAX_WALL_BOX_UNIFORMS) {
                            val wb = WallBoxUniformData.INACTIVE
                            setParameter("wallBox$slot", wb.relCenterX, wb.relCenterZ, wb.halfW, wb.halfD)
                        }
                    }
                ).also { waterInstanceNativePtrs[it.nativeObject] = WaterSurfaceVariant.SHALLOW_WATER }
            } catch (t: Throwable) {
                ultraCompileFailureReason = "ULTRA_COMPILE_FAIL: ${PlanarWaterMath.sanitizeFallbackReason(t.message ?: t.javaClass.simpleName)}"
                Log.e(TAG, "Failed to create WaterUltraPlanar instance; falling back to WATER: STD", t)
                null
            }
        }

        // DEEP_BUNKER MaterialInstance overrides (zero extra shader compilations)
        bunkerConcreteWalls = registerInstance(
            brutalistConcreteMaterial.createInstance("BunkerConcreteWalls").apply {
                setParameter("puddleCoverage", 0.12f)
                setParameter("tintColor", 0.60f, 0.57f, 0.56f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        bunkerConcreteFloor = registerInstance(
            brutalistConcreteMaterial.createInstance("BunkerConcreteFloor").apply {
                setParameter("puddleCoverage", 0.18f)
                setParameter("tintColor", 0.56f, 0.54f, 0.52f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
            }
        )
        bunkerTileWall = registerInstance(
            metroTilesMaterial.createInstance("BunkerPanels").apply {
                setParameter("tileTint", 0.18f, 0.17f, 0.17f)
                setParameter("grimeAmount", 0.72f)
                setParameter("wetBandStrength", 0f)
                setParameter("waterLineRelY", -100f)
                setParameter("camWorldXZ", 0f, 0f)
                setParameter("waterTime", 0f)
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
            waterFilm = shallowWaterInstance
        )
        bunkerSet = DistrictMaterialSet(
            concreteWalls = bunkerConcreteWalls,
            concreteFloor = bunkerConcreteFloor,
            tileWall = bunkerTileWall,
            rustedMetal = bunkerRustedMetal,
            lightTube = bunkerLightTube,
            waterFilm = null
        )

        // Populate all 6 authoritative region material sets (zero extra shader compilations)
        for (profile in com.example.world.render.EnvironmentProfileCatalog.regions) {
            val baseWater = profile.waterVariant?.let { waterInstanceForVariant(it) }
            val rTiles = registerInstance(
                metroTilesMaterial.createInstance("RegionTiles_${profile.regionId}").apply {
                    setParameter("tileTint", profile.wallTintR, profile.wallTintG, profile.wallTintB)
                    setParameter("grimeAmount", profile.grimeAmount)
                    setParameter("wetBandStrength", 0f)
                    setParameter("waterLineRelY", -100f)
                    setParameter("camWorldXZ", 0f, 0f)
                    setParameter("waterTime", 0f)
                }
            ).also {
                if (profile.waterVariant != null || profile.compatibleDistrict == DistrictType.FLOODED_MAINTENANCE) {
                    floodedWallInstances.add(it)
                }
            }
            val rFloor = registerInstance(
                brutalistConcreteMaterial.createInstance("RegionFloor_${profile.regionId}").apply {
                    setParameter("puddleCoverage", profile.floorPuddleCoverage)
                    setParameter("tintColor", 0.62f + profile.wallTintR * 0.65f, 0.62f + profile.wallTintG * 0.65f, 0.62f + profile.wallTintB * 0.65f)
                    setParameter("wetBandStrength", 0f)
                    setParameter("waterLineRelY", -100f)
                    setParameter("camWorldXZ", 0f, 0f)
                    setParameter("waterTime", 0f)
                }
            ).also {
                if (profile.waterVariant != null || profile.compatibleDistrict == DistrictType.FLOODED_MAINTENANCE) {
                    floodedWallInstances.add(it)
                }
            }
            val rLight = registerInstance(
                fluorescentTubeMaterial.createInstance("RegionTube_${profile.regionId}").apply {
                    setParameter("emissiveColor", profile.fixtureR, profile.fixtureG, profile.fixtureB)
                    setParameter("flickerIntensity", 1.7f * profile.fixtureIntensityScale)
                }
            )
            val baseWalls = when (profile.compatibleDistrict) {
                DistrictType.FLOODED_MAINTENANCE -> floodedConcreteWalls
                DistrictType.DEEP_BUNKER -> bunkerConcreteWalls
                DistrictType.ABANDONED_METRO -> concreteInstance
            }
            val baseMetal = when (profile.compatibleDistrict) {
                DistrictType.FLOODED_MAINTENANCE -> floodedRustedMetal
                DistrictType.DEEP_BUNKER -> bunkerRustedMetal
                DistrictType.ABANDONED_METRO -> rustedMetalInstance
            }
            regionSets[profile.regionId] = DistrictMaterialSet(
                concreteWalls = baseWalls,
                concreteFloor = rFloor,
                tileWall = rTiles,
                rustedMetal = baseMetal,
                lightTube = rLight,
                waterFilm = baseWater
            )
        }
    }

    fun forDistrict(district: DistrictType): DistrictMaterialSet = when (district) {
        DistrictType.ABANDONED_METRO -> metroSet
        DistrictType.FLOODED_MAINTENANCE -> floodedSet.copy(waterFilm = waterFilmInstance)
        DistrictType.DEEP_BUNKER -> bunkerSet
    }

    fun forRegion(regionId: String): DistrictMaterialSet {
        val set = regionSets[regionId] ?: metroSet
        if (set.waterFilm == null) return set
        return when {
            activeWaterPreset.equals("LOW", ignoreCase = true) -> set.copy(waterFilm = lowOpaqueWaterInstance)
            ultraPlanarActive -> ultraPlanarWaterInstance?.let { set.copy(waterFilm = it) } ?: set
            else -> set
        }
    }

    fun isWaterMaterialInstance(mi: MaterialInstance?): Boolean =
        mi != null && mi.nativeObject != 0L && waterInstanceNativePtrs.containsKey(mi.nativeObject)

    fun isSameMaterialInstance(a: MaterialInstance?, b: MaterialInstance?): Boolean =
        a != null && b != null && a.nativeObject != 0L && a.nativeObject == b.nativeObject

    val readyFlagX: Int get() = lastReadyFlagX
    val readyFlagY: Int get() = lastReadyFlagY

    fun waterInstanceForVariant(variant: WaterSurfaceVariant): MaterialInstance {
        if (activeWaterPreset.equals("LOW", ignoreCase = true)) return lowOpaqueWaterInstance
        if (ultraPlanarActive) {
            ultraPlanarWaterInstance?.let { return it }
        }
        return when (variant) {
            WaterSurfaceVariant.DAMP_FILM -> dampWaterFilmInstance
            WaterSurfaceVariant.SHALLOW_WATER -> shallowWaterInstance
            WaterSurfaceVariant.STANDING_WATER -> standingWaterInstance
            WaterSurfaceVariant.FLOODED_DEEP -> deepWaterInstance
        }
    }

    fun waterInstanceForEffectiveTier(tier: EffectiveWaterTier, variant: WaterSurfaceVariant): MaterialInstance =
        when (tier) {
            EffectiveWaterTier.LOW_OPAQUE -> lowOpaqueWaterInstance
            EffectiveWaterTier.ULTRA_PLANAR -> ultraPlanarWaterInstance ?: shallowWaterInstance
            EffectiveWaterTier.STANDARD_TRANSPARENT -> when (variant) {
                WaterSurfaceVariant.DAMP_FILM -> dampWaterFilmInstance
                WaterSurfaceVariant.SHALLOW_WATER -> shallowWaterInstance
                WaterSurfaceVariant.STANDING_WATER -> standingWaterInstance
                WaterSurfaceVariant.FLOODED_DEEP -> deepWaterInstance
            }
        }

    /** Ensures `ultraPlanarWaterInstance` samplers are never left unbound prior to first pass. */
    fun ensureUltraSamplersInitialized(fallbackTex: Texture) {
        if (isDestroyed) return
        val ultraInst = ultraPlanarWaterInstance ?: return
        if (boundReflectionTex == null) {
            ultraInst.setParameter(UltraWaterShader.SAMPLER_REFLECTION, fallbackTex, reflectionSampler)
            boundReflectionTex = fallbackTex
        }
        if (boundRefractionTex == null) {
            ultraInst.setParameter(UltraWaterShader.SAMPLER_REFRACTION, fallbackTex, reflectionSampler)
            boundRefractionTex = fallbackTex
        }
    }

    fun setUltraPlanarWaterState(
        presetName: String,
        userMode: UltraWaterMode,
        rtAvailable: Boolean,
        reflectionTex: Texture,
        refractionTex: Texture = reflectionTex,
        refractionReady: Boolean = false,
        reflectionReady: Boolean = rtAvailable,
        forceRebindSamplers: Boolean = false
    ) {
        if (isDestroyed) return
        activeWaterPreset = presetName
        val ultraInst = ultraPlanarWaterInstance
        val effective = PlanarWaterMath.resolveEffectiveWaterTier(
            presetName = presetName,
            userMode = userMode,
            renderTargetAvailable = rtAvailable,
            ultraMaterialCompiled = ultraInst != null
        )
        ultraPlanarActive = effective == EffectiveWaterTier.ULTRA_PLANAR && ultraInst != null
        val reflFlag = if (ultraPlanarActive && reflectionReady) 1.0f else 0.0f
        val refrFlag = if (ultraPlanarActive && refractionReady) 1.0f else 0.0f
        lastReadyFlagX = if (reflFlag > 0.5f) 1 else 0
        lastReadyFlagY = if (refrFlag > 0.5f) 1 else 0
        if (ultraInst != null) {
            if (forceRebindSamplers || boundReflectionTex?.nativeObject != reflectionTex.nativeObject) {
                ultraInst.setParameter(UltraWaterShader.SAMPLER_REFLECTION, reflectionTex, reflectionSampler)
                boundReflectionTex = reflectionTex
            }
            if (forceRebindSamplers || boundRefractionTex?.nativeObject != refractionTex.nativeObject) {
                ultraInst.setParameter(UltraWaterShader.SAMPLER_REFRACTION, refractionTex, reflectionSampler)
                boundRefractionTex = refractionTex
            }
            ultraInst.setParameter(UltraWaterShader.UNIFORM_READY_FLAGS, reflFlag, refrFlag, 1.0f, 0.0f)
        }
        val wetStrength = if (ultraPlanarActive && reflectionReady) 1.0f else 0.0f
        for (i in floodedWallInstances.indices) {
            floodedWallInstances[i].setParameter("wetBandStrength", wetStrength)
            if (wetStrength <= 0f && floodedWallInstances[i].material.hasParameter("waterTime")) {
                floodedWallInstances[i].setParameter("waterTime", 0f)
            }
        }
    }

    fun updateUltraWaterCameraAndTime(
        timeSec: Float,
        camWorldX: Double,
        camWorldY: Double,
        camWorldZ: Double,
        dryNeighborBoxes: List<RelativeBox2D> = emptyList(),
        refractionReady: Boolean = false,
        reflectionReady: Boolean = true,
        flashlightOn: Boolean = true,
        inFloodedZone: Boolean = false,
        playerVelX: Float = 0f,
        playerVelZ: Float = 0f,
        flashDirX: Float = 0f,
        flashDirY: Float = -0.2f,
        flashDirZ: Float = -0.98f,
        viewportAspect: Float = 1.777f,
        stepRipples: List<FootstepRipple> = emptyList(),
        portals: List<PortalUniformData> = emptyList(),
        wallBoxes: List<WallBoxUniformData> = emptyList()
    ) {
        val ultraInst = ultraPlanarWaterInstance ?: return
        if (isDestroyed || !ultraPlanarActive) return
        val wrappedTime = timeSec % 628.3185f
        ultraInst.setParameter(UltraWaterShader.UNIFORM_WATER_TIME, wrappedTime)
        val cx = camWorldX.toFloat()
        val cz = camWorldZ.toFloat()
        ultraInst.setParameter(UltraWaterShader.UNIFORM_CAM_WORLD_XZ, cx, cz)
        lastReadyFlagX = if (reflectionReady) 1 else 0
        lastReadyFlagY = if (refractionReady) 1 else 0
        ultraInst.setParameter(
            UltraWaterShader.UNIFORM_READY_FLAGS,
            if (reflectionReady) 1.0f else 0.0f,
            if (refractionReady) 1.0f else 0.0f,
            if (flashlightOn) 1.0f else 0.0f,
            if (inFloodedZone) 1.0f else 0.0f
        )
        ultraInst.setParameter(
            UltraWaterShader.UNIFORM_PLAYER_STATE,
            0f, 0f, playerVelX, playerVelZ
        )
        ultraInst.setParameter(
            UltraWaterShader.UNIFORM_FLASHLIGHT_DIR,
            flashDirX, flashDirY, flashDirZ, viewportAspect
        )
        for (slot in 0 until PlanarWaterMath.MAX_DRY_BORDER_BOXES) {
            val box = dryNeighborBoxes.getOrNull(slot) ?: RelativeBox2D.INACTIVE
            ultraInst.setParameter("dryBox$slot", box.minX, box.minZ, box.maxX, box.maxZ)
        }
        // Pack newest ripples first so stepRipple0..1 are always the 2 most recent for wall bounce.
        val newestRipples = if (stepRipples.size > 1) stepRipples.sortedBy { it.ageSec } else stepRipples
        for (slot in 0 until FootstepRippleRingBuffer.MAX_SLOTS) {
            val rip = newestRipples.getOrNull(slot)
            if (rip != null) {
                ultraInst.setParameter(
                    "stepRipple$slot",
                    (rip.worldX - camWorldX).toFloat(),
                    (rip.worldZ - camWorldZ).toFloat(),
                    rip.ageSec,
                    rip.strength
                )
            } else {
                ultraInst.setParameter("stepRipple$slot", 0f, 0f, -1f, 0f)
            }
        }
        for (slot in 0 until PlanarWaterMath.MAX_PORTAL_UNIFORMS) {
            val p = portals.getOrNull(slot) ?: PortalUniformData.INACTIVE
            ultraInst.setParameter("portal$slot", p.relX, p.relZ, p.dirX, p.dirZ)
        }
        for (slot in 0 until PlanarWaterMath.MAX_WALL_BOX_UNIFORMS) {
            val wb = wallBoxes.getOrNull(slot) ?: WallBoxUniformData.INACTIVE
            ultraInst.setParameter("wallBox$slot", wb.relCenterX, wb.relCenterZ, wb.halfW, wb.halfD)
        }
        // API-level user world position is relative to playerController.worldY (independent of eyeHeightOffset & reflection camera).
        val waterLineRelY = (PlanarWaterMath.WATER_PLANE_Y_M - camWorldY).toFloat()
        for (i in floodedWallInstances.indices) {
            floodedWallInstances[i].setParameter("waterLineRelY", waterLineRelY)
            floodedWallInstances[i].setParameter("camWorldXZ", cx, cz)
            if (floodedWallInstances[i].material.hasParameter("waterTime")) {
                floodedWallInstances[i].setParameter("waterTime", wrappedTime)
            }
        }
    }

    /** Clears cached reflection texture reference before destroying PlanarWaterReflectionController textures. */
    fun unbindReflectionTexture() {
        boundReflectionTex = null
        ultraPlanarActive = false
    }

    /** Clears cached refraction texture reference before destroying PlanarWaterReflectionController textures. */
    fun unbindRefractionTexture() {
        boundRefractionTex = null
        ultraPlanarActive = false
    }

    fun updateWaterQuality(presetName: String, preserveTime: Boolean = false) {
        if (isDestroyed) return
        activeWaterPreset = presetName
        if (!presetName.equals("ULTRA", ignoreCase = true)) {
            ultraPlanarActive = false
            for (i in floodedWallInstances.indices) {
                floodedWallInstances[i].setParameter("wetBandStrength", 0.0f)
                if (floodedWallInstances[i].material.hasParameter("waterTime")) {
                    floodedWallInstances[i].setParameter("waterTime", 0.0f)
                }
            }
        }
        val t = if (preserveTime) lastStdWaterTime else 0f
        applyWaterParams(dampWaterFilmInstance, WaterMaterialPolicy.resolveParams(WaterSurfaceVariant.DAMP_FILM, presetName), rippleTime = t)
        applyWaterParams(shallowWaterInstance, WaterMaterialPolicy.resolveParams(WaterSurfaceVariant.SHALLOW_WATER, presetName), rippleTime = t)
        applyWaterParams(standingWaterInstance, WaterMaterialPolicy.resolveParams(WaterSurfaceVariant.STANDING_WATER, presetName), rippleTime = t)
        applyWaterParams(deepWaterInstance, WaterMaterialPolicy.resolveParams(WaterSurfaceVariant.FLOODED_DEEP, presetName), rippleTime = t)
        applyWaterParams(
            lowOpaqueWaterInstance,
            WaterMaterialPolicy.resolveParams(WaterSurfaceVariant.SHALLOW_WATER, "LOW"),
            includeOpacity = false,
            rippleTime = 0f
        )
    }

    fun updateWaterTime(timeSec: Float) {
        if (isDestroyed) return
        val wrapped = timeSec % 628.3185f
        lastStdWaterTime = wrapped
        if (activeWaterPreset.equals("LOW", ignoreCase = true)) return
        dampWaterFilmInstance.setParameter("rippleTime", wrapped)
        shallowWaterInstance.setParameter("rippleTime", wrapped)
        standingWaterInstance.setParameter("rippleTime", wrapped)
        deepWaterInstance.setParameter("rippleTime", wrapped)
    }

    private fun registerWaterInstance(
        inst: MaterialInstance,
        variant: WaterSurfaceVariant
    ): MaterialInstance {
        inst.setPolygonOffset(
            WaterMaterialPolicy.POLYGON_OFFSET_FACTOR,
            WaterMaterialPolicy.POLYGON_OFFSET_UNITS
        )
        applyWaterParams(inst, WaterMaterialPolicy.resolveParams(variant, activeWaterPreset))
        waterInstanceNativePtrs[inst.nativeObject] = variant
        return registerInstance(inst)
    }

    private fun applyWaterParams(
        inst: MaterialInstance,
        p: ResolvedWaterShaderParams,
        includeOpacity: Boolean = true,
        rippleTime: Float = 0f
    ) {
        inst.setParameter("waterTint", p.tintR, p.tintG, p.tintB)
        if (includeOpacity) {
            inst.setParameter("opacity", p.opacity)
        }
        inst.setParameter("roughnessVal", p.roughness)
        inst.setParameter("reflectanceVal", p.reflectance)
        inst.setParameter("rippleStrength", p.rippleStrength)
        inst.setParameter("rippleFreq", p.rippleFreq)
        inst.setParameter("fresnelBoost", p.fresnelBoost)
        inst.setParameter("rippleTime", rippleTime)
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
        val cacheKey = RuntimeMaterialCache.keyFor(
            backend = targetApi.name,
            materialName = name,
            optionsSignature = "SURFACE|LIT|MOBILE|PERF|uv=$requireUv|ue3_lap=1",
            fragmentSource = fragmentCode,
            targetApi = targetApi.name,
            platform = MaterialBuilder.Platform.MOBILE.name
        )
        val material = RuntimeMaterialCache.shared.loadOrCompileWithFallback(
            key = cacheKey,
            compile = {
                val builder = MaterialBuilder()
                    .name(name)
                    .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .platform(MaterialBuilder.Platform.MOBILE)
                    .targetApi(targetApi)
                    .optimization(MaterialBuilder.Optimization.PERFORMANCE)

                if (requireUv) {
                    builder.require(MaterialBuilder.VertexAttribute.UV0)
                }
                builder.configure()
                builder.material(fragmentCode)

                val pkg = builder.build()
                check(pkg.isValid) { "Failed to compile procedural Filament material: $name" }
                pkg.buffer
            },
            build = { buffer ->
                Material.Builder()
                    .payload(buffer, buffer.remaining())
                    .build(engine)
            }
        )

        Log.i(TAG, "Loaded/compiled runtime procedural PBR material: $name")
        materials.add(material)
        return material
    }

    private fun compileTransparentGlassMaterial(targetApi: MaterialBuilder.TargetApi): Material {
        val frag = """
            void material(inout MaterialInputs material) {
                prepareMaterial(material);
                float a = clamp(materialParams.opacity, 0.02, 0.45);
                material.baseColor = vec4(materialParams.tintColor * a, a);
                material.metallic = 0.0;
                material.roughness = 0.12;
                material.reflectance = 0.55;
            }
        """.trimIndent()
        val cacheKey = RuntimeMaterialCache.keyFor(
            backend = targetApi.name,
            materialName = "ArchitecturalGlassBlend",
            optionsSignature = "SURFACE|LIT|TRANSPARENT|dw=$BLEND_GLASS_DEPTH_WRITE|ds=true|PERF",
            fragmentSource = frag,
            targetApi = targetApi.name,
            platform = MaterialBuilder.Platform.MOBILE.name
        )
        val material = RuntimeMaterialCache.shared.loadOrCompileWithFallback(
            key = cacheKey,
            compile = {
                val pkg = MaterialBuilder()
                    .name("ArchitecturalGlassBlend")
                    .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .blending(MaterialBuilder.BlendingMode.TRANSPARENT)
                    .depthWrite(BLEND_GLASS_DEPTH_WRITE)
                    .doubleSided(true)
                    .platform(MaterialBuilder.Platform.MOBILE)
                    .targetApi(targetApi)
                    .optimization(MaterialBuilder.Optimization.PERFORMANCE)
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "tintColor")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "opacity")
                    .material(frag)
                    .build()
                check(pkg.isValid) { "Failed to compile ArchitecturalGlassBlend" }
                pkg.buffer
            },
            build = { buffer ->
                Material.Builder()
                    .payload(buffer, buffer.remaining())
                    .build(engine)
            }
        )
        Log.i(TAG, "Loaded/compiled BLEND glass material (depthWrite=$BLEND_GLASS_DEPTH_WRITE)")
        materials.add(material)
        return material
    }

    private fun compileUndergroundWaterMaterial(
        targetApi: MaterialBuilder.TargetApi,
        opaqueFallback: Boolean
    ): Material {
        val matName = if (opaqueFallback) "UndergroundWaterOpaque" else "UndergroundWaterSurface"
        val frag = """
            void material(inout MaterialInputs material) {
                vec2 uv = getUV0() * max(0.5, materialParams.rippleFreq);
                float t = materialParams.rippleTime;
                float rAmp = clamp(materialParams.rippleStrength, 0.0, 0.25);
                float wx = sin(uv.x * 5.2 + t * 1.15 + cos(uv.y * 3.7 - t * 0.72));
                float wy = cos(uv.y * 4.8 - t * 0.95 + sin(uv.x * 3.1 + t * 0.64));
                material.normal = normalize(vec3(wx * rAmp, wy * rAmp, 1.0));
                prepareMaterial(material);

                vec3 viewDir = normalize(getWorldViewVector());
                vec3 surfN = normalize(getWorldNormalVector());
                float ndv = clamp(dot(surfN, viewDir), 0.0, 1.0);
                // Guard base > 0 to avoid SPIR-V/Vulkan NaN from pow(0.0, 3.5) at straight-down angles.
                float fresnel = pow(max(1.0 - ndv, 1e-4), 3.5) * clamp(materialParams.fresnelBoost, 0.0, 1.0);

                float alpha = ${if (opaqueFallback) "1.0" else "clamp(mix(materialParams.opacity, 0.90, fresnel * 0.35), 0.42, 0.92)"};
                vec3 mineralBase = max(materialParams.waterTint, vec3(0.018, 0.036, 0.042));
                vec3 skyTint = vec3(0.10, 0.16, 0.18) * fresnel;
                vec3 color = clamp(mineralBase + skyTint, 0.024, 0.42);

                material.baseColor = vec4(color * alpha, alpha);
                material.metallic = 0.0;
                // Slightly broader roughness floor keeps overhead tubes and flashlight visible without IBL cubemap.
                material.roughness = clamp(materialParams.roughnessVal + 0.055, 0.095, 0.28);
                material.reflectance = clamp(materialParams.reflectanceVal, 0.55, 0.96);
                // Subtle murky water body floor prevents pitch-black slabs when switching out of ULTRA/PLANAR.
                material.emissive = vec4((mineralBase * 0.32 + skyTint * 0.45) * alpha, 0.0);
            }
        """.trimIndent()
        val cacheKey = RuntimeMaterialCache.keyFor(
            backend = targetApi.name,
            materialName = matName,
            optionsSignature = "SURFACE|LIT|opaque=$opaqueFallback|PERF|uv=true|ue3_std=1",
            fragmentSource = frag,
            targetApi = targetApi.name,
            platform = MaterialBuilder.Platform.MOBILE.name
        )
        val material = RuntimeMaterialCache.shared.loadOrCompileWithFallback(
            key = cacheKey,
            compile = {
                val builder = MaterialBuilder()
                    .name(matName)
                    .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .platform(MaterialBuilder.Platform.MOBILE)
                    .targetApi(targetApi)
                    .optimization(MaterialBuilder.Optimization.PERFORMANCE)
                    .require(MaterialBuilder.VertexAttribute.UV0)
                    .require(MaterialBuilder.VertexAttribute.TANGENTS)
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "waterTint")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughnessVal")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "reflectanceVal")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "rippleStrength")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "rippleFreq")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "fresnelBoost")
                    .uniformParameter(MaterialBuilder.UniformType.FLOAT, "rippleTime")
                    .material(frag)
                if (!opaqueFallback) {
                    builder.uniformParameter(MaterialBuilder.UniformType.FLOAT, "opacity")
                    builder.blending(MaterialBuilder.BlendingMode.TRANSPARENT)
                    builder.depthWrite(false)
                }
                val pkg = builder.build()
                check(pkg.isValid) { "Failed to compile $matName" }
                pkg.buffer
            },
            build = { buffer ->
                Material.Builder()
                    .payload(buffer, buffer.remaining())
                    .build(engine)
            }
        )
        Log.i(TAG, "Loaded/compiled underground water material: $matName")
        materials.add(material)
        return material
    }

    private fun compileUltraPlanarWaterMaterial(targetApi: MaterialBuilder.TargetApi): Material? {
        val matName = UltraWaterShader.MATERIAL_NAME
        val frag = UltraWaterShader.FRAGMENT_SOURCE
        return try {
            val cacheKey = RuntimeMaterialCache.keyFor(
                backend = targetApi.name,
                materialName = matName,
                optionsSignature = UltraWaterShader.OPTIONS_SIGNATURE,
                fragmentSource = frag,
                targetApi = targetApi.name,
                platform = MaterialBuilder.Platform.MOBILE.name
            )
            val material = RuntimeMaterialCache.shared.loadOrCompileWithFallback(
                key = cacheKey,
                compile = {
                    val builder = MaterialBuilder()
                        .name(matName)
                        .materialDomain(MaterialBuilder.MaterialDomain.SURFACE)
                        .shading(MaterialBuilder.Shading.UNLIT)
                        // Required so Filament defines HAS_ATTRIBUTE_TANGENTS for getWorldGeometricNormalVector().
                        .require(MaterialBuilder.VertexAttribute.TANGENTS)
                        .blending(MaterialBuilder.BlendingMode.OPAQUE)
                        .depthWrite(true)
                        .platform(MaterialBuilder.Platform.MOBILE)
                        .targetApi(targetApi)
                        .optimization(MaterialBuilder.Optimization.PERFORMANCE)
                        .samplerParameter(
                            MaterialBuilder.SamplerType.SAMPLER_2D,
                            MaterialBuilder.SamplerFormat.FLOAT,
                            MaterialBuilder.ParameterPrecision.DEFAULT,
                            UltraWaterShader.SAMPLER_REFLECTION
                        )
                        .samplerParameter(
                            MaterialBuilder.SamplerType.SAMPLER_2D,
                            MaterialBuilder.SamplerFormat.FLOAT,
                            MaterialBuilder.ParameterPrecision.DEFAULT,
                            UltraWaterShader.SAMPLER_REFRACTION
                        )
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_WATER_TIME)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT2, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_CAM_WORLD_XZ)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_READY_FLAGS)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_PLAYER_STATE)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_FLASHLIGHT_DIR)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_DRY_BOX_0)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_DRY_BOX_1)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_DRY_BOX_2)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_DRY_BOX_3)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_STEP_RIPPLE_0)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_STEP_RIPPLE_1)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_STEP_RIPPLE_2)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_STEP_RIPPLE_3)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_STEP_RIPPLE_4)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_STEP_RIPPLE_5)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_PORTAL_0)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_PORTAL_1)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_PORTAL_2)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_PORTAL_3)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_WALL_BOX_0)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_WALL_BOX_1)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_WALL_BOX_2)
                        .uniformParameter(MaterialBuilder.UniformType.FLOAT4, MaterialBuilder.ParameterPrecision.HIGH, UltraWaterShader.UNIFORM_WALL_BOX_3)
                        .material(frag)
                    val pkg = builder.build()
                    check(pkg.isValid) { "Failed to compile $matName" }
                    pkg.buffer
                },
                build = { buffer ->
                    Material.Builder()
                        .payload(buffer, buffer.remaining())
                        .build(engine)
                }
            )
            ultraCompileFailureReason = null
            Log.i(TAG, "Loaded/compiled ULTRA UE dual-RT linear HDR water material: $matName")
            materials.add(material)
            material
        } catch (t: Throwable) {
            val shortReason = PlanarWaterMath.sanitizeFallbackReason(t.message ?: t.javaClass.simpleName)
            ultraCompileFailureReason = "ULTRA_COMPILE_FAIL: $shortReason"
            Log.e(TAG, "Non-fatal fallback: failed to compile $matName ($shortReason); using WATER: STD", t)
            null
        }
    }

    fun updateFluorescentFlicker(mainIntensity: Float, emergencyIntensity: Float) {
        if (isDestroyed) return
        fluorescentInstance.setParameter("flickerIntensity", mainIntensity)
        floodedLightTube.setParameter("flickerIntensity", mainIntensity * 0.85f)
        bunkerLightTube.setParameter("flickerIntensity", mainIntensity * 0.72f)
        emergencyLightInstance.setParameter("flickerIntensity", emergencyIntensity)
    }

    fun destroy(shutdownMaterialBuilder: Boolean = true) {
        if (isDestroyed) return
        isDestroyed = true
        boundReflectionTex = null
        boundRefractionTex = null
        floodedWallInstances.clear()
        waterInstanceNativePtrs.clear()
        instances.forEach { engine.destroyMaterialInstance(it) }
        instances.clear()

        materials.forEach { engine.destroyMaterial(it) }
        materials.clear()
        if (shutdownMaterialBuilder) {
            shutdownMaterialBuilderIfInitialized()
        }
    }

    companion object {
        private const val TAG = "MaterialFactory"
        private val materialBuilderInitialized = AtomicBoolean(false)

        fun ensureMaterialBuilderInitialized() {
            if (materialBuilderInitialized.compareAndSet(false, true)) {
                MaterialBuilder.init()
            }
        }

        fun shutdownMaterialBuilderIfInitialized() {
            if (materialBuilderInitialized.compareAndSet(true, false)) {
                MaterialBuilder.shutdown()
            }
        }

        const val BLEND_GLASS_TINT_R = 0.42f
        const val BLEND_GLASS_TINT_G = 0.50f
        const val BLEND_GLASS_TINT_B = 0.48f
        const val BLEND_GLASS_ALPHA = 0.14f
        const val BLEND_GLASS_DEPTH_WRITE = false
    }
}
