package com.example.graphics

import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.filamat.MaterialBuilder

class MaterialFactory(private val engine: Engine) {

    private val materials = mutableListOf<Material>()

    val brutalistConcreteMaterial: Material
    val metroTilesMaterial: Material
    val rustedMetalMaterial: Material
    val fluorescentTubeMaterial: Material
    val silhouetteMaterial: Material

    val concreteInstance: MaterialInstance
    val concreteFloorInstance: MaterialInstance
    val tileWallInstance: MaterialInstance
    val rustedMetalInstance: MaterialInstance
    val railMetalInstance: MaterialInstance
    val fluorescentInstance: MaterialInstance
    val emergencyLightInstance: MaterialInstance
    val silhouetteInstance: MaterialInstance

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

                    vec3 dryBase = mix(vec3(0.11, 0.12, 0.125), vec3(0.24, 0.25, 0.255), grain);
                    dryBase *= mix(0.62, 1.05, stains);
                    dryBase *= mix(0.75, 1.0, seam);
                    dryBase *= materialParams.tintColor;

                    vec3 wetBase = dryBase * 0.38;
                    material.baseColor = vec4(clamp(mix(dryBase, wetBase, puddleMask), 0.01, 0.95), 1.0);
                    material.metallic = 0.0;
                    material.roughness = clamp(mix(0.88 - grain * 0.15, 0.16, puddleMask), 0.08, 0.98);
                    material.reflectance = clamp(mix(0.35, 0.55, puddleMask), 0.05, 0.95);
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
                    vec2 tileScale = vec2(8.0, 4.0);
                    vec2 tilePos = uv * tileScale;
                    vec2 tileId = mod(floor(tilePos), 64.0);
                    vec2 cell = fract(tilePos);

                    float edgeX = min(cell.x, 1.0 - cell.x);
                    float edgeY = min(cell.y, 1.0 - cell.y);
                    float grout = 1.0 - smoothstep(0.03, 0.075, min(edgeX, edgeY));

                    float perTileTone = 0.86 + 0.24 * hash21(tileId);
                    float drip = vNoise(vec2(uv.x * 9.0, uv.y * 1.4));
                    float grimeMask = clamp(drip * 0.75 + vNoise(uv * 16.0) * 0.45, 0.0, 1.0);
                    grimeMask *= clamp(materialParams.grimeAmount, 0.0, 1.0);

                    vec3 cleanTile = materialParams.tileTint * perTileTone;
                    vec3 grimeColor = vec3(0.055, 0.06, 0.05);
                    vec3 groutColor = vec3(0.04, 0.042, 0.044);

                    vec3 surface = mix(cleanTile, grimeColor, grimeMask * 0.72);
                    surface = mix(surface, groutColor, grout);

                    material.baseColor = vec4(clamp(surface, 0.01, 0.95), 1.0);
                    material.metallic = 0.0;
                    material.roughness = clamp(mix(0.22, 0.92, max(grout, grimeMask * 0.85)), 0.08, 0.98);
                    material.reflectance = clamp(mix(0.55, 0.20, grout), 0.05, 0.95);
                    material.ambientOcclusion = clamp(1.0 - grout * 0.45, 0.1, 1.0);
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
                    material.baseColor = vec4(vec3(0.75, 0.82, 0.80), 1.0);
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

        concreteInstance = brutalistConcreteMaterial.createInstance("ConcreteWalls").apply {
            setParameter("puddleCoverage", 0.22f)
            setParameter("tintColor", 0.85f, 0.88f, 0.90f)
        }
        concreteFloorInstance = brutalistConcreteMaterial.createInstance("ConcreteFloor").apply {
            setParameter("puddleCoverage", 0.56f)
            setParameter("tintColor", 0.78f, 0.82f, 0.84f)
        }
        tileWallInstance = metroTilesMaterial.createInstance("MetroTiles").apply {
            setParameter("tileTint", 0.44f, 0.48f, 0.45f)
            setParameter("grimeAmount", 0.78f)
        }
        rustedMetalInstance = rustedMetalMaterial.createInstance("RustedMetal").apply {
            setParameter("steelColor", 0.24f, 0.27f, 0.30f)
            setParameter("rustLevel", 0.58f)
        }
        railMetalInstance = rustedMetalMaterial.createInstance("RailMetal").apply {
            setParameter("steelColor", 0.36f, 0.38f, 0.40f)
            setParameter("rustLevel", 0.34f)
        }
        fluorescentInstance = fluorescentTubeMaterial.createInstance("FluorescentTube").apply {
            setParameter("emissiveColor", 0.78f, 0.95f, 0.90f)
            setParameter("flickerIntensity", 1.9f)
        }
        emergencyLightInstance = fluorescentTubeMaterial.createInstance("EmergencyLight").apply {
            setParameter("emissiveColor", 0.98f, 0.28f, 0.14f)
            setParameter("flickerIntensity", 1.5f)
        }
        silhouetteInstance = silhouetteMaterial.createInstance("RemoteSilhouette").apply {
            setParameter("anomalyGlow", 0.15f)
        }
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

    fun updateFluorescentFlicker(mainIntensity: Float, emergencyIntensity: Float) {
        fluorescentInstance.setParameter("flickerIntensity", mainIntensity)
        emergencyLightInstance.setParameter("flickerIntensity", emergencyIntensity)
    }

    fun destroy() {
        engine.destroyMaterialInstance(concreteInstance)
        engine.destroyMaterialInstance(concreteFloorInstance)
        engine.destroyMaterialInstance(tileWallInstance)
        engine.destroyMaterialInstance(rustedMetalInstance)
        engine.destroyMaterialInstance(railMetalInstance)
        engine.destroyMaterialInstance(fluorescentInstance)
        engine.destroyMaterialInstance(emergencyLightInstance)
        engine.destroyMaterialInstance(silhouetteInstance)

        materials.forEach { engine.destroyMaterial(it) }
        materials.clear()
        MaterialBuilder.shutdown()
    }

    companion object {
        private const val TAG = "MaterialFactory"
    }
}
