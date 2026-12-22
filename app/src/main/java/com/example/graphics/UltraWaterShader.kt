package com.example.graphics

/**
 * Pure-Kotlin GLSL ES 3.20 shader source and uniform contract for ULTRA-tier UE-grade water.
 * Extracted out of MaterialFactory.kt to keep MaterialFactory compact and enable JVM contract tests.
 *
 * Pipeline contract:
 *  - Shading.UNLIT + BlendingMode.OPAQUE + depthWrite(true)
 *  - Pass A (`reflectionMap`): half-res linear HDR (R11F_G11F_B10F -> RGBA16F -> RGBA8), postProcessing=false
 *  - Pass B (`refractionMap`): half-res linear HDR (layers 0x01|0x04, excludes water 0x02), postProcessing=false
 *  - Outputs exposed linear HDR straight into main View's single ACES/Filmic ColorGrading + Bloom pass.
 */
object UltraWaterShader {
    const val MATERIAL_NAME = "UndergroundWaterUltraPlanar"
    const val OPTIONS_SIGNATURE = "SURFACE|UNLIT|ULTRA_UE_DUAL_HDR_5TAP|OPAQUE|dw=true|req=TANGENTS|hp=HIGH|PERF|dry=4|steps=6|basin=-0.58"

    const val SAMPLER_REFLECTION = "reflectionMap"
    const val SAMPLER_REFRACTION = "refractionMap"

    const val UNIFORM_WATER_TIME = "waterTime"
    const val UNIFORM_CAM_WORLD_XZ = "camWorldXZ"
    const val UNIFORM_READY_FLAGS = "readyFlags" // x=reflectionReady, y=refractionReady, z=flashlightOn, w=inFloodedZone
    const val UNIFORM_PLAYER_STATE = "playerState" // xy=playerRelXZ, zw=playerVelXZ
    const val UNIFORM_FLASHLIGHT_DIR = "flashlightDir" // xyz=world forward dir, w=aspectRatio
    const val UNIFORM_DRY_BOX_0 = "dryBox0"
    const val UNIFORM_DRY_BOX_1 = "dryBox1"
    const val UNIFORM_DRY_BOX_2 = "dryBox2"
    const val UNIFORM_DRY_BOX_3 = "dryBox3"
    const val UNIFORM_STEP_RIPPLE_0 = "stepRipple0"
    const val UNIFORM_STEP_RIPPLE_1 = "stepRipple1"
    const val UNIFORM_STEP_RIPPLE_2 = "stepRipple2"
    const val UNIFORM_STEP_RIPPLE_3 = "stepRipple3"
    const val UNIFORM_STEP_RIPPLE_4 = "stepRipple4"
    const val UNIFORM_STEP_RIPPLE_5 = "stepRipple5"

    val ALL_UNIFORMS: List<String> = listOf(
        UNIFORM_WATER_TIME,
        UNIFORM_CAM_WORLD_XZ,
        UNIFORM_READY_FLAGS,
        UNIFORM_PLAYER_STATE,
        UNIFORM_FLASHLIGHT_DIR,
        UNIFORM_DRY_BOX_0,
        UNIFORM_DRY_BOX_1,
        UNIFORM_DRY_BOX_2,
        UNIFORM_DRY_BOX_3,
        UNIFORM_STEP_RIPPLE_0,
        UNIFORM_STEP_RIPPLE_1,
        UNIFORM_STEP_RIPPLE_2,
        UNIFORM_STEP_RIPPLE_3,
        UNIFORM_STEP_RIPPLE_4,
        UNIFORM_STEP_RIPPLE_5
    )

    val FRAGMENT_SOURCE: String = """
        highp float uHash21(highp vec2 p) {
            highp vec2 q = fract(p * vec2(0.1031, 0.1030));
            q += dot(q, q.yx + 33.33);
            return fract((q.x + q.y) * q.x);
        }

        // C2-continuous quintic value noise (zero derivative jumps -> zero square mosaic patches).
        highp float uNoiseC2(highp vec2 p) {
            highp vec2 i = floor(p);
            highp vec2 f = fract(p);
            highp vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
            highp float a = uHash21(i);
            highp float b = uHash21(i + vec2(1.0, 0.0));
            highp float c = uHash21(i + vec2(0.0, 1.0));
            highp float d = uHash21(i + vec2(1.0, 1.0));
            return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
        }

        highp float uSdBoxOutside(highp vec2 p, highp vec4 b) {
            highp vec2 c = (b.xy + b.zw) * 0.5;
            highp vec2 h = (b.zw - b.xy) * 0.5;
            highp vec2 d = max(abs(p - c) - h, vec2(0.0));
            return length(d);
        }

        // Single staggered ceiling-drip ring layer with smooth cell-edge fade (no square clipping).
        highp vec2 uDripRing(highp vec2 worldXZ, highp float t, highp float phaseOffset, highp float cellSizeM) {
            highp float inv = 1.0 / cellSizeM;
            highp vec2 cell = floor(worldXZ * inv);
            highp vec2 local = fract(worldXZ * inv) - 0.5;
            highp float edgeFade = smoothstep(0.49, 0.34, max(abs(local.x), abs(local.y)));
            highp float seed = uHash21(cell + vec2(phaseOffset * 13.7, -phaseOffset * 9.3));
            highp float phase = fract(t * 0.32 + seed * 7.3 + phaseOffset);
            highp vec2 center = (vec2(uHash21(cell + vec2(1.3, 4.7)), uHash21(cell + vec2(8.1, 2.9))) - 0.5) * 0.42;
            highp vec2 delta = local - center;
            highp float r = length(delta);
            highp float radius = phase * 0.42;
            highp float env = exp(-abs(r - radius) * 20.0)
                * smoothstep(0.0, 0.09, phase)
                * smoothstep(1.0, 0.72, phase)
                * edgeFade;
            highp float wave = sin((r - radius) * 56.0) * env;
            return normalize(delta + vec2(1e-4, 1e-4)) * (wave * 0.13);
        }

        // Interactive footstep impact ring (xy=relImpactXZ, z=ageSec, w=strength).
        highp vec2 uStepRipple(highp vec2 relXZ, highp vec4 rip) {
            highp float age = rip.z;
            highp float strength = rip.w;
            if (strength <= 0.001 || age < 0.0 || age > 2.4) {
                return vec2(0.0);
            }
            highp vec2 delta = relXZ - rip.xy;
            highp float r = length(delta);
            highp float front = 0.16 + age * 0.92;
            highp float band = r - front;
            highp float life = smoothstep(0.0, 0.06, age) * smoothstep(2.4, 0.25, age);
            highp float env = exp(-(band * band) * 14.0) * life * strength / (1.0 + r * 0.55);
            highp float crest = sin(band * 24.0) * env;
            return normalize(delta + vec2(1e-4, 1e-4)) * (crest * 0.18);
        }

        // Smooth C1 cellular caustic web (uses exp-smoothed Voronoi min so cell seams never step).
        highp float uCausticWeb(highp vec2 p) {
            highp vec2 i = floor(p);
            highp vec2 f = fract(p);
            highp float d1 = 8.0;
            highp float d2 = 8.0;
            for (int oz = -1; oz <= 1; oz++) {
                for (int ox = -1; ox <= 1; ox++) {
                    highp vec2 g = vec2(float(ox), float(oz));
                    highp vec2 n = i + g;
                    highp vec2 pt = g + vec2(uHash21(n), uHash21(n + vec2(7.3, 3.1))) * 0.72 - f;
                    highp float d = dot(pt, pt);
                    if (d < d1) {
                        d2 = d1;
                        d1 = d;
                    } else if (d < d2) {
                        d2 = d;
                    }
                }
            }
            highp float edge = sqrt(max(d2, 0.0)) - sqrt(max(d1, 0.0));
            return smoothstep(0.24, 0.015, edge);
        }

        // Trochoidal wave height derivative helper (sharper crests, broader calm troughs).
        highp vec2 uTrochoidSlope(highp vec2 p, highp float dirX, highp float dirY, highp float amp) {
            highp float s = sin(p.x);
            highp float c = cos(p.x);
            highp float steep = amp * (c + 0.35 * s * c);
            return vec2(dirX * steep, dirY * steep);
        }

        highp vec2 uClampRtUv(highp vec2 rawUv) {
            return clamp(uvToRenderTargetUV(clamp(rawUv, vec2(0.002), vec2(0.998))), vec2(0.002), vec2(0.998));
        }

        void material(inout MaterialInputs material) {
            prepareMaterial(material);
            // Discard vertical 1.4 cm addBox side-walls & bottom faces cleanly (zero corridor step seams).
            // Requires VertexAttribute.TANGENTS under Shading.UNLIT so HAS_ATTRIBUTE_TANGENTS is defined.
            if (getWorldGeometricNormalVector().y < 0.5) {
                discard;
            }

            highp vec2 relXZ = getUserWorldPosition().xz;
            highp vec2 worldXZ = relXZ + materialParams.camWorldXZ;
            highp float camDist = length(relXZ);
            highp float t = materialParams.waterTime;

            highp vec2 vpUv = getNormalizedViewportCoord().xy;
            highp float reflReady = materialParams.readyFlags.x;
            highp float refrReady = materialParams.readyFlags.y;
            highp float flashOn = materialParams.readyFlags.z;

            // Exact un-distorted background pixel from linear HDR refraction RT.
            highp vec2 baseRefrUv = uClampRtUv(vpUv);
            highp vec3 dryFloorHdr = texture(materialParams_refractionMap, baseRefrUv).rgb;

            // 1. Continuous 3-zone shoreline SDF against 4 nearest dry neighbor chunk boxes.
            highp float minDryDist = uSdBoxOutside(relXZ, materialParams.dryBox0);
            minDryDist = min(minDryDist, uSdBoxOutside(relXZ, materialParams.dryBox1));
            minDryDist = min(minDryDist, uSdBoxOutside(relXZ, materialParams.dryBox2));
            minDryDist = min(minDryDist, uSdBoxOutside(relXZ, materialParams.dryBox3));

            highp vec2 sWarp = vec2(
                uNoiseC2(worldXZ * 0.21 + vec2(3.1, 7.4)),
                uNoiseC2(worldXZ * 0.21 + vec2(9.2, 2.6))
            ) - 0.5;
            highp float shoreNoise = uNoiseC2((worldXZ + sWarp * 1.4) * 0.31 + vec2(6.4, 1.9)) * 0.62
                + uNoiseC2(worldXZ * 0.77 + vec2(-3.7, 9.2)) * 0.38;
            highp float shoreDist = minDryDist + (shoreNoise - 0.5) * 4.4;

            // Zone A: glistening damp concrete halo (-1.6 -> 0.4 m)
            highp float dampRim = smoothstep(-1.65, 0.35, shoreDist);
            // Zone B: thin-film meniscus (-0.25 -> 0.85 m)
            highp float meniscus = smoothstep(-0.25, 0.85, shoreDist) * (1.0 - smoothstep(0.85, 2.35, shoreDist));
            // Zone C: liquid refracted puddle (0.0 -> 2.8 m)
            highp float puddle = smoothstep(-0.20, 2.75, shoreDist);

            // 2. Domain-warped C2 liquid wave field (zero plaid grid, zero mosaic).
            highp float calm = mix(0.42, 1.25, uNoiseC2(worldXZ * 0.14 + vec2(3.7, 7.1)));
            highp vec2 warp = vec2(
                uNoiseC2(worldXZ * 0.42 + vec2(t * 0.08, -t * 0.06)),
                uNoiseC2(worldXZ * 0.42 + vec2(-t * 0.07 + 5.1, t * 0.09 + 1.8))
            ) - 0.5;
            highp vec2 wPos = worldXZ + warp * 0.55;

            highp vec2 slope = vec2(0.0);
            slope += uTrochoidSlope(vec2((wPos.x * 0.848 - wPos.y * 0.530) * 1.93 + t * 0.52, 0.0), 0.848, -0.530, 0.052);
            slope += uTrochoidSlope(vec2((wPos.x * 0.588 + wPos.y * 0.809) * 3.31 - t * 0.41, 0.0), 0.588, 0.809, 0.036);
            slope += uTrochoidSlope(vec2((wPos.x * 0.951 + wPos.y * 0.309) * 5.87 + t * 0.74, 0.0), 0.951, 0.309, 0.021);
            slope += uTrochoidSlope(vec2((-wPos.x * 0.292 + wPos.y * 0.956) * 9.73 - t * 0.91, 0.0), -0.292, 0.956, 0.012);
            slope *= calm;

            // Smooth C2 capillary micro-ripple gradient (highp - zero FP16 stepping).
            highp float cEps = 0.075;
            highp vec2 capUv = worldXZ * 6.4 + vec2(t * 0.36, -t * 0.29);
            highp float c0 = uNoiseC2(capUv);
            slope.x += (uNoiseC2(capUv + vec2(cEps, 0.0)) - c0) * 0.14 * calm;
            slope.y += (uNoiseC2(capUv + vec2(0.0, cEps)) - c0) * 0.14 * calm;

            // Two staggered cell-faded ceiling-drip ring layers.
            slope += uDripRing(worldXZ, t, 0.0, 3.5);
            slope += uDripRing(worldXZ + vec2(1.75, 1.35), t, 0.51, 4.3) * 0.85;

            // 3. Interactive footstep impact ripples (6-slot ring buffer) & trailing player V-wake.
            slope += uStepRipple(relXZ, materialParams.stepRipple0);
            slope += uStepRipple(relXZ, materialParams.stepRipple1);
            slope += uStepRipple(relXZ, materialParams.stepRipple2);
            slope += uStepRipple(relXZ, materialParams.stepRipple3);
            slope += uStepRipple(relXZ, materialParams.stepRipple4);
            slope += uStepRipple(relXZ, materialParams.stepRipple5);

            highp vec2 pVel = materialParams.playerState.zw;
            highp float pSpeed = length(pVel);
            if (pSpeed > 0.25 && materialParams.readyFlags.w > 0.5) {
                highp vec2 fwd = pVel / pSpeed;
                highp vec2 side = vec2(-fwd.y, fwd.x);
                highp vec2 fromPlayer = relXZ - materialParams.playerState.xy;
                highp float along = dot(fromPlayer, fwd); // negative behind player
                highp float across = abs(dot(fromPlayer, side));
                highp float wakeMask = smoothstep(-2.4, -0.15, along) * smoothstep(0.35, -0.10, along);
                highp float armDist = abs(across - max(-along, 0.0) * 0.52 - 0.18);
                highp float wakeEnv = exp(-(armDist * armDist) * 18.0) * wakeMask * clamp(pSpeed * 0.28, 0.0, 1.0);
                highp float wakeWave = sin(armDist * 30.0 - t * 6.5) * wakeEnv;
                slope += side * sign(dot(fromPlayer, side) + 1e-4) * (wakeWave * 0.11);
            }

            // Softly calm wave slope across thin-film fringe into damp concrete.
            slope *= mix(0.25, 1.0, puddle);
            highp float rippleEnergy = clamp(length(slope) * 4.0, 0.0, 1.0);

            highp vec3 worldN = normalize(vec3(-slope.x, 1.0, -slope.y));
            highp vec3 viewDir = normalize(getWorldViewVector());
            highp float ndv = clamp(dot(worldN, viewDir), 0.0, 1.0);
            // Physical water Schlick Fresnel (IOR ~ 1.333 => F0 = 0.02).
            highp float fresnel = 0.02 + 0.98 * pow(max(1.0 - ndv, 0.0), 5.0);

            // 4. Depth field calibrated for 0.42m recessed basin (submerged steps remain clearly legible).
            highp float depthNoise = uNoiseC2(worldXZ * 0.25 + vec2(4.1, 8.3)) * 0.55
                + uNoiseC2(worldXZ * 0.61 + vec2(-5.2, 2.9)) * 0.45;
            highp float depth01 = clamp(mix(0.22, 0.85, depthNoise) * smoothstep(0.0, 4.2, shoreDist + 0.6), 0.12, 0.92);
            highp float opticalDepth = mix(0.18, 1.15, depth01) + (1.0 - ndv) * 0.58;

            highp float refrScale = mix(0.048, 0.016, smoothstep(1.5, 18.0, camDist)) * mix(0.22, 1.0, depth01) * puddle;
            highp vec2 refrOff = slope * refrScale;
            highp float chromaAmt = (0.0008 + 0.0009 * rippleEnergy) * puddle;
            highp vec2 chromaDir = normalize(slope + vec2(1e-4, 1e-4)) * chromaAmt;

            highp vec3 refrHdr;
            if (refrReady > 0.5) {
                refrHdr.r = texture(materialParams_refractionMap, uClampRtUv(vpUv + refrOff + chromaDir)).r;
                refrHdr.g = texture(materialParams_refractionMap, uClampRtUv(vpUv + refrOff)).g;
                refrHdr.b = texture(materialParams_refractionMap, uClampRtUv(vpUv + refrOff - chromaDir)).b;
            } else {
                refrHdr = vec3(0.008, 0.016, 0.019);
            }

            // Beer-Lambert murky absorption (translucent olive-slate near steps -> murky olive-teal deep).
            highp vec3 transmittance = exp(-vec3(1.85, 1.05, 0.90) * opticalDepth);
            highp vec3 shallowTint = vec3(0.026, 0.040, 0.032);
            highp vec3 deepTint = vec3(0.005, 0.015, 0.019);
            highp vec3 scatter = mix(shallowTint, deepTint, depth01);
            highp vec3 underWaterHdr = refrHdr * transmittance + scatter * (1.0 - transmittance);

            // 5. Dual-layer C1 Voronoi caustics projected on refracted coordinates & boosted under flashlight!
            highp vec2 causticUv = worldXZ + slope * 0.42;
            highp float caust1 = uCausticWeb(causticUv * 1.35 + vec2(t * 0.16, -t * 0.11));
            highp float caust2 = uCausticWeb(causticUv * 2.05 + vec2(-t * 0.13 + 3.7, t * 0.17 - 2.1));
            highp float causticPat = clamp(min(caust1, caust2) * 1.35 + (caust1 + caust2) * 0.25, 0.0, 1.0);
            causticPat = causticPat * causticPat;

            // Dynamic eye height above water (2.02m on dry upper floor, 1.02m wading in -1.00m basin).
            highp float eyeAboveWater = clamp(1.44 - getUserWorldPosition().y, 0.35, 3.5);
            // Flashlight cone boost on floor caustics (NO diffuse grey circle painted on top!).
            highp vec3 fragFromEye = normalize(vec3(relXZ.x, -eyeAboveWater, relXZ.y));
            highp float spotCos = dot(fragFromEye, normalize(materialParams.flashlightDir.xyz));
            highp float flashCone = smoothstep(0.76, 0.96, spotCos) * flashOn * exp(-camDist * 0.075);
            highp float floorLuma = dot(refrHdr, vec3(0.2126, 0.7152, 0.0722));
            highp vec3 causticColor = vec3(0.32, 0.48, 0.44)
                * causticPat
                * transmittance
                * mix(1.0, 0.30, depth01)
                * (0.045 + 0.34 * flashCone + 0.45 * clamp(floorLuma, 0.0, 0.25))
                * puddle;
            underWaterHdr += causticColor;

            // 6. Linear HDR planar reflection with distance-aware anisotropic 5-tap blur.
            highp float distortScale = mix(0.26, 0.12, smoothstep(2.0, 22.0, camDist)) * mix(0.35, 1.0, puddle);
            highp vec2 reflBase = vec2(vpUv.x, 1.0 - vpUv.y) + slope * distortScale;
            highp float blurBase = mix(0.0014, 0.0048, smoothstep(1.5, 18.0, camDist));
            highp float blurAmp = blurBase * mix(0.75, 1.55, rippleEnergy);
            // Vertical-stretched ellipse mimicking UE standing-water grazing reflections.
            highp vec2 blurX = vec2(blurAmp * 0.68, 0.0);
            highp vec2 blurY = vec2(0.0, blurAmp * 1.45);
            highp vec3 reflHdr;
            if (reflReady > 0.5) {
                reflHdr =
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase)).rgb * 0.34 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase + blurY)).rgb * 0.20 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase - blurY)).rgb * 0.20 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase + blurX)).rgb * 0.13 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase - blurX)).rgb * 0.13;
                // Soft edge vignette so clamped screen edges never streak brightly into wall corners.
                highp float edgeSafe = smoothstep(0.0, 0.06, vpUv.x) * smoothstep(1.0, 0.94, vpUv.x)
                    * smoothstep(0.0, 0.08, vpUv.y);
                reflHdr *= mix(0.45, 1.0, edgeSafe);
            } else {
                reflHdr = vec3(0.015, 0.024, 0.028) * (0.45 + 0.55 * (1.0 - ndv));
            }

            // 7. Analytical GGX flashlight micro-glint (crisp moving liquid highlight, ZERO diffuse wash!).
            highp float rough = clamp(mix(0.06, 0.14, rippleEnergy * 0.7 + (1.0 - calm) * 0.25), 0.06, 0.16);
            highp vec3 lightVec = normalize(vec3(-relXZ.x, eyeAboveWater, -relXZ.y));
            highp vec3 halfVec = normalize(lightVec + viewDir);
            highp float ndh = max(dot(worldN, halfVec), 0.0);
            highp float a = rough * rough;
            highp float a2 = a * a;
            highp float denom = ndh * ndh * (a2 - 1.0) + 1.0;
            highp float ggx = a2 / max(3.14159265 * denom * denom, 1e-4);
            highp float specGlint = min(ggx * fresnel * flashCone * 0.22, 1.15);
            highp vec3 flashSpec = vec3(0.95, 0.93, 0.86) * specGlint * puddle;

            // 8. Subtle wall-contact darkening/AO + calm petrol oil-slick sheen + microscopic dust flecks.
            highp float floorAo = smoothstep(0.006, 0.09, floorLuma);
            highp float meniscusDark = 1.0 - meniscus * 0.26;
            highp float slickMask = smoothstep(0.64, 0.88, uNoiseC2(worldXZ * 0.39 + vec2(11.2, 5.8)))
                * smoothstep(0.82, 0.26, calm - 0.35) * puddle;
            highp vec3 oilTint = (0.5 + 0.5 * cos(6.28318 * (vec3(0.0, 0.34, 0.68) + (1.0 - ndv) * 1.5 + slope.x * 3.0)))
                * vec3(0.55, 0.85, 0.95);
            highp float dust = smoothstep(0.965, 0.992, uNoiseC2(worldXZ * 17.5 + vec2(t * 0.05, -t * 0.03))) * (0.25 + 0.75 * flashCone) * puddle;

            // Composite water surface using physical Fresnel energy conservation.
            highp float reflMix = clamp(fresnel * 1.05 + 0.14, 0.14, 0.84) * mix(0.65, 1.0, floorAo);
            highp vec3 liquidHdr = mix(underWaterHdr, reflHdr * 0.88, reflMix) * meniscusDark;
            liquidHdr += flashSpec + oilTint * slickMask * 0.024 + vec3(0.09, 0.11, 0.10) * dust * 0.12;

            // 3-zone seamless blend: dry concrete -> glistening damp darkened halo -> liquid puddle.
            highp vec3 dampHaloHdr = dryFloorHdr * mix(1.0, 0.58, dampRim)
                + reflHdr * (0.09 + 0.26 * fresnel) * dampRim;
            highp vec3 finalHdr = mix(dryFloorHdr, dampHaloHdr, dampRim);
            finalHdr = mix(finalHdr, liquidHdr, puddle);

            // Already-exposed linear HDR straight into main View's single ACES/Filmic ColorGrading pass.
            material.baseColor = vec4(max(finalHdr, vec3(0.0)), 1.0);
        }
    """.trimIndent()
}
