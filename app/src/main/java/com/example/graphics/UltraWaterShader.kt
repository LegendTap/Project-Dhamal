package com.example.graphics

/**
 * Pure-Kotlin GLSL ES 3.20 shader source and uniform contract for ULTRA-tier UE2 sunken-basin water.
 * Extracted out of MaterialFactory.kt to keep MaterialFactory compact and enable JVM contract tests.
 *
 * Pipeline contract:
 *  - Shading.UNLIT + BlendingMode.OPAQUE + depthWrite(true)
 *  - Single `getUserWorldPosition()` read (avoids duplicate intrinsic call on mobile filamat)
 *  - Pass A (`reflectionMap`): 0.58x linear HDR (R11F_G11F_B10F -> RGBA16F -> RGBA8), fog=OFF, postProcessing=false
 *  - Pass B (`refractionMap`): 0.50x linear HDR (layers 0x01|0x04, excludes water 0x02), fog=OFF, postProcessing=false
 *  - Exact analytical basin depth (`DEPTH=ANA`) via `portal0..3` stair anchors matching FloodedBasinLayout:
 *      0.02 m submerged step lip (-0.60 m) -> 0.22 m mid step (-0.80 m) -> 0.42 m basin floor (-1.00 m)
 *  - Outputs exposed linear HDR straight into main View's single Fog + ACES/Filmic ColorGrading + Bloom pass.
 */
object UltraWaterShader {
    const val MATERIAL_NAME = "UndergroundWaterUltraPlanar"
    const val OPTIONS_SIGNATURE =
        "SURFACE|UNLIT|ULTRA_UE3_DUAL_HDR_5TAP|OPAQUE|dw=true|req=TANGENTS|hp=HIGH|PERF|dry=4|steps=6|portals=4|walls=8|depth=ANA|ue3_edge_basin=-0.58"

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
    const val UNIFORM_PORTAL_0 = "portal0" // xy=relPortalXZ, zw=dirIntoBasinXZ
    const val UNIFORM_PORTAL_1 = "portal1"
    const val UNIFORM_PORTAL_2 = "portal2"
    const val UNIFORM_PORTAL_3 = "portal3"
    const val UNIFORM_WALL_BOX_0 = "wallBox0" // xy=relCenterXZ, zw=halfWD
    const val UNIFORM_WALL_BOX_1 = "wallBox1"
    const val UNIFORM_WALL_BOX_2 = "wallBox2"
    const val UNIFORM_WALL_BOX_3 = "wallBox3"
    const val UNIFORM_WALL_BOX_4 = "wallBox4"
    const val UNIFORM_WALL_BOX_5 = "wallBox5"
    const val UNIFORM_WALL_BOX_6 = "wallBox6"
    const val UNIFORM_WALL_BOX_7 = "wallBox7"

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
        UNIFORM_STEP_RIPPLE_5,
        UNIFORM_PORTAL_0,
        UNIFORM_PORTAL_1,
        UNIFORM_PORTAL_2,
        UNIFORM_PORTAL_3,
        UNIFORM_WALL_BOX_0,
        UNIFORM_WALL_BOX_1,
        UNIFORM_WALL_BOX_2,
        UNIFORM_WALL_BOX_3,
        UNIFORM_WALL_BOX_4,
        UNIFORM_WALL_BOX_5,
        UNIFORM_WALL_BOX_6,
        UNIFORM_WALL_BOX_7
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

        // Camera-relative wall box SDF (xy=relCenterXZ, zw=halfWD) returning (dist, normalX, normalZ).
        highp vec3 uSdBoxGrad2D(highp vec2 p, highp vec4 box) {
            highp vec2 rel = p - box.xy;
            highp vec2 q = abs(rel) - box.zw;
            highp vec2 outV = max(q, vec2(0.0));
            highp float outLen = length(outV);
            highp float inDist = min(max(q.x, q.y), 0.0);
            highp float dist = max(outLen + inDist, 0.0);
            highp vec2 sgn = vec2(rel.x >= 0.0 ? 1.0 : -1.0, rel.y >= 0.0 ? 1.0 : -1.0);
            highp vec2 n;
            if (outLen > 1e-5) {
                n = (outV / outLen) * sgn;
            } else if (q.x >= q.y) {
                n = vec2(sgn.x, 0.0);
            } else {
                n = vec2(0.0, sgn.y);
            }
            return vec3(dist, n.x, n.y);
        }

        // Aligned with PlanarWaterMath.computeEdgeLapHeight & MaterialFactory flooded-wall strip.
        highp float uEdgeLapWave(highp vec2 worldXZ, highp float t) {
            highp float waveA = sin(worldXZ.x * 3.1 + worldXZ.y * 2.7 + t * 2.4);
            highp float waveB = sin(worldXZ.x * 7.3 - worldXZ.y * 5.9 - t * 3.8);
            return waveA * 0.62 + waveB * 0.38;
        }

        // Exact stair-aware analytical basin depth from one camera-relative StairPortalAnchor.
        highp float uPortalStepDepth(highp vec2 relXZ, highp vec4 portal) {
            highp vec2 d = relXZ - portal.xy;
            highp vec2 dir = portal.zw;
            highp float along = dot(d, dir);
            highp float across = abs(d.x * (-dir.y) + d.y * dir.x);
            if (across > 2.55 || along < -0.25 || along > 1.35) {
                return 0.42;
            }
            if (along < 0.60) {
                return 0.01;
            }
            highp float b1 = smoothstep(0.87, 0.93, along);
            highp float b2 = smoothstep(1.17, 1.23, along);
            highp float depth = mix(0.02, 0.22, b1);
            return mix(depth, 0.42, b2);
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

        // Dispersive footstep wave packet (longer faster leading crest + tighter trailing ripples).
        highp vec2 uStepRipple(highp vec2 relXZ, highp vec4 rip) {
            highp float age = rip.z;
            highp float strength = rip.w;
            if (strength <= 0.001 || age < 0.0 || age > 2.4) {
                return vec2(0.0);
            }
            highp vec2 delta = relXZ - rip.xy;
            highp float r = length(delta);
            highp float front = 0.14 + age * 1.02;
            highp float behind = front - r;
            if (behind < -0.25 || behind > 1.35) {
                return vec2(0.0);
            }
            highp float life = smoothstep(0.0, 0.05, age) * smoothstep(2.4, 0.28, age);
            highp float trail = max(behind, 0.0);
            highp float env = exp(-(behind * behind) * 4.8 - trail * 1.8) * life * strength / (1.0 + r * 0.55);
            highp float leadMask = smoothstep(-0.22, 0.08, behind);
            highp float crest = sin(behind * (18.0 + 14.0 * trail)) * env * leadMask;
            return normalize(delta + vec2(1e-4, 1e-4)) * (crest * 0.19);
        }

        // Method-of-images Neumann wall bounce: mirrors ripple center across nearest wall plane.
        highp vec2 uMirrorRippleAcrossWall(highp vec2 relXZ, highp vec4 rip, highp vec2 wallPt, highp vec2 wallN) {
            if (rip.w <= 0.001 || rip.z < 0.0 || rip.z > 2.4) {
                return vec2(0.0);
            }
            highp float signedD = dot(rip.xy - wallPt, wallN);
            highp vec2 mirroredCenter = rip.xy - wallN * (2.0 * signedD);
            highp vec4 bounced = vec4(mirroredCenter.x, mirroredCenter.y, rip.z, rip.w * 0.48);
            return uStepRipple(relXZ, bounced);
        }

        // Smooth C1 cellular caustic web (Voronoi edge delta avoids hard cell seams).
        highp float uCausticWeb(highp vec2 p) {
            highp vec2 i = floor(p);
            highp vec2 f = fract(p);
            highp float d1 = 8.0;
            highp float d2 = 8.0;
            for (int oz = -1; oz <= 1; oz++) {
                for (int ox = -1; ox <= 1; ox++) {
                    highp vec2 g = vec2(float(ox), float(oz));
                    highp vec2 n = i + g;
                    highp vec2 pt = g + vec2(uHash21(n), uHash21(n + vec2(7.3, 3.1))) * 0.78 - f;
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
            return smoothstep(0.085, 0.008, edge);
        }

        // Trochoidal wave height derivative helper (sharper crests, broader calm troughs).
        highp vec2 uTrochoidSlope(highp float phase, highp float dirX, highp float dirY, highp float amp) {
            highp float s = sin(phase);
            highp float c = cos(phase);
            highp float steep = amp * (c + 0.38 * s * c);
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

            // Single user-world read (avoids duplicate intrinsic call across mobile filamat backends).
            highp vec3 userPos = getUserWorldPosition();
            highp vec2 relXZ = userPos.xz;
            highp vec2 worldXZ = relXZ + materialParams.camWorldXZ;
            highp float camDist = length(relXZ);
            highp float t = materialParams.waterTime;
            highp float eyeAboveWater = clamp(1.44 - userPos.y, 0.35, 3.5);

            highp vec2 vpUv = getNormalizedViewportCoord().xy;
            highp float reflReady = materialParams.readyFlags.x;
            highp float refrReady = materialParams.readyFlags.y;
            highp float flashOn = materialParams.readyFlags.z;

            // Exact un-distorted background pixel from linear HDR refraction RT.
            highp vec2 baseRefrUv = uClampRtUv(vpUv);
            highp vec3 dryFloorHdr = texture(materialParams_refractionMap, baseRefrUv).rgb;
            highp float dryLuma = dot(dryFloorHdr, vec3(0.2126, 0.7152, 0.0722));

            // 1. Continuous 3-zone shoreline SDF against dry neighbor boxes (inactive in sunken basin).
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
            highp float dampRim = smoothstep(-1.65, 0.35, shoreDist);
            highp float meniscus = smoothstep(-0.25, 0.85, shoreDist) * (1.0 - smoothstep(0.85, 2.35, shoreDist));
            highp float puddle = smoothstep(-0.20, 2.75, shoreDist);

            // 2. Real stair-aware physical water-column depth (0.02m lip -> 0.22m step -> 0.42m basin floor).
            highp float stepDepthM = uPortalStepDepth(relXZ, materialParams.portal0);
            stepDepthM = min(stepDepthM, uPortalStepDepth(relXZ, materialParams.portal1));
            stepDepthM = min(stepDepthM, uPortalStepDepth(relXZ, materialParams.portal2));
            stepDepthM = min(stepDepthM, uPortalStepDepth(relXZ, materialParams.portal3));
            highp float siltVar = (uNoiseC2(worldXZ * 0.31 + vec2(4.1, 8.3)) - 0.5) * 0.055;
            highp float waterDepthM = clamp(stepDepthM + siltVar * smoothstep(0.05, 0.30, stepDepthM), 0.01, 0.46);
            highp float depth01 = clamp(waterDepthM / 0.42, 0.02, 1.0);

            // 3. Curl/domain-advected C2 capillary-gravity wave field (zero static shimmer, zero mosaic).
            highp float calm = mix(0.40, 1.22, uNoiseC2(worldXZ * 0.14 + vec2(3.7, 7.1)));
            highp vec2 advect = vec2(
                uNoiseC2(worldXZ * 0.28 + vec2(t * 0.09, -t * 0.06)) - 0.5,
                uNoiseC2(worldXZ * 0.28 + vec2(-t * 0.08 + 5.1, t * 0.10 + 1.8)) - 0.5
            );
            highp vec2 curlFlow = vec2(-advect.y, advect.x) * 0.62;
            highp vec2 wPos = worldXZ + curlFlow;

            highp vec2 slope = vec2(0.0);
            slope += uTrochoidSlope((wPos.x * 0.848 - wPos.y * 0.530) * 1.93 + t * 0.54, 0.848, -0.530, 0.050);
            slope += uTrochoidSlope((wPos.x * 0.588 + wPos.y * 0.809) * 3.31 - t * 0.42, 0.588, 0.809, 0.035);
            slope += uTrochoidSlope((wPos.x * 0.951 + wPos.y * 0.309) * 5.87 + t * 0.76, 0.951, 0.309, 0.021);
            slope += uTrochoidSlope((-wPos.x * 0.292 + wPos.y * 0.956) * 9.73 - t * 0.94, -0.292, 0.956, 0.012);
            slope *= calm;

            // Smooth C2 capillary micro-ripple gradient advected slowly along corridor flow.
            highp float cEps = 0.075;
            highp vec2 capUv = wPos * 6.2 + vec2(t * 0.34, -t * 0.28);
            highp float c0 = uNoiseC2(capUv);
            slope.x += (uNoiseC2(capUv + vec2(cEps, 0.0)) - c0) * 0.14 * calm;
            slope.y += (uNoiseC2(capUv + vec2(0.0, cEps)) - c0) * 0.14 * calm;

            // Two staggered cell-faded ceiling-drip ring layers.
            slope += uDripRing(worldXZ, t, 0.0, 3.5);
            slope += uDripRing(worldXZ + vec2(1.75, 1.35), t, 0.51, 4.3) * 0.85;

            // 4. Dispersive footstep wave packets (6-slot ring buffer) & trailing player V-wake.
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
                highp float along = dot(fromPlayer, fwd);
                highp float across = abs(dot(fromPlayer, side));
                highp float wakeMask = smoothstep(-2.4, -0.15, along) * smoothstep(0.35, -0.10, along);
                highp float armDist = abs(across - max(-along, 0.0) * 0.52 - 0.18);
                highp float wakeEnv = exp(-(armDist * armDist) * 18.0) * wakeMask * clamp(pSpeed * 0.28, 0.0, 1.0);
                highp float wakeWave = sin(armDist * 30.0 - t * 6.5) * wakeEnv;
                slope += side * sign(dot(fromPlayer, side) + 1e-4) * (wakeWave * 0.12);
            }

            // 4b. Fragment-space wall-edge physics (wallBox0..7): slosh, corner interference, bounce, meniscus.
            highp vec3 w0 = uSdBoxGrad2D(relXZ, materialParams.wallBox0);
            highp vec3 w1 = uSdBoxGrad2D(relXZ, materialParams.wallBox1);
            highp vec3 w2 = uSdBoxGrad2D(relXZ, materialParams.wallBox2);
            highp vec3 w3 = uSdBoxGrad2D(relXZ, materialParams.wallBox3);
            highp vec3 w4 = uSdBoxGrad2D(relXZ, materialParams.wallBox4);
            highp vec3 w5 = uSdBoxGrad2D(relXZ, materialParams.wallBox5);
            highp vec3 w6 = uSdBoxGrad2D(relXZ, materialParams.wallBox6);
            highp vec3 w7 = uSdBoxGrad2D(relXZ, materialParams.wallBox7);

            highp vec3 nearW = w0;
            highp float dWall2 = 999.0;
            if (w1.x < nearW.x) { dWall2 = nearW.x; nearW = w1; } else { dWall2 = min(dWall2, w1.x); }
            if (w2.x < nearW.x) { dWall2 = nearW.x; nearW = w2; } else { dWall2 = min(dWall2, w2.x); }
            if (w3.x < nearW.x) { dWall2 = nearW.x; nearW = w3; } else { dWall2 = min(dWall2, w3.x); }
            if (w4.x < nearW.x) { dWall2 = nearW.x; nearW = w4; } else { dWall2 = min(dWall2, w4.x); }
            if (w5.x < nearW.x) { dWall2 = nearW.x; nearW = w5; } else { dWall2 = min(dWall2, w5.x); }
            if (w6.x < nearW.x) { dWall2 = nearW.x; nearW = w6; } else { dWall2 = min(dWall2, w6.x); }
            if (w7.x < nearW.x) { dWall2 = nearW.x; nearW = w7; } else { dWall2 = min(dWall2, w7.x); }

            highp float dWall = nearW.x;
            highp vec2 nWall = nearW.yz;
            highp vec2 tWall = vec2(-nWall.y, nWall.x);
            highp float wallValid = step(dWall, 28.0);
            highp float wallProx = (1.0 - smoothstep(0.0, 0.65, dWall)) * wallValid;
            highp float cornerFactor = wallProx * (1.0 - smoothstep(0.05, 0.58, dWall2)) * wallValid;
            highp float lapWave = uEdgeLapWave(worldXZ, t);

            // Method-of-images wall-bounce ripples for the 3 newest active footstep impacts.
            if (wallValid > 0.5 && dWall < 4.5) {
                highp vec2 wallPt = relXZ - nWall * dWall;
                highp float bounceFade = 1.0 - smoothstep(0.8, 4.5, dWall);
                highp vec2 bounced = uMirrorRippleAcrossWall(relXZ, materialParams.stepRipple0, wallPt, nWall);
                bounced += uMirrorRippleAcrossWall(relXZ, materialParams.stepRipple1, wallPt, nWall);
                bounced += uMirrorRippleAcrossWall(relXZ, materialParams.stepRipple2, wallPt, nWall);
                slope += bounced * bounceFade;
            }

            // Gentle along-wall capillary slosh (~0.18-0.40 m wavelength) + 90-degree corner cross-ripples.
            if (wallProx > 0.001) {
                highp float alongCoord = dot(worldXZ, tWall);
                highp float slosh = sin(dWall * 22.0 - t * 2.5 + alongCoord * 4.2) * 0.60
                    + sin(dWall * 34.0 + t * 3.1 - alongCoord * 6.8) * 0.40;
                highp float crossRipple = sin(dWall * 28.0 + dWall2 * 24.0 - t * 2.8) * cornerFactor;
                slope += nWall * ((slosh * 0.030 + crossRipple * 0.022) * wallProx);
                slope += tWall * (cos(alongCoord * 9.5 + t * 2.4) * 0.014 * wallProx);
            }

            // Animated concave capillary meniscus curving smoothly up brick walls (dWall < 0.14 m).
            highp float wallMeniscusZone = (1.0 - smoothstep(0.0, 0.14, dWall)) * wallValid;
            highp float wallMeniscusBreath = 0.72 + 0.28 * lapWave;
            if (wallMeniscusZone > 0.001) {
                slope -= nWall * (wallMeniscusZone * wallMeniscusZone * 0.24 * wallMeniscusBreath);
            }

            // Calm wave amplitude subtly at ultra-shallow submerged step lip (-0.60 m).
            highp float lipCalm = mix(0.38, 1.0, smoothstep(0.015, 0.14, waterDepthM));
            slope *= mix(0.25, 1.0, puddle) * lipCalm;
            highp float rippleEnergy = clamp(length(slope) * 4.0, 0.0, 1.0);

            highp vec3 worldN = normalize(vec3(-slope.x, 1.0, -slope.y));
            highp vec3 viewDir = normalize(getWorldViewVector());
            highp float ndv = clamp(dot(worldN, viewDir), 0.0, 1.0);
            // Physical water Schlick Fresnel (IOR ~ 1.333 => F0 = 0.02).
            highp float fresnel = 0.02 + 0.98 * pow(max(1.0 - ndv, 0.0), 5.0);

            // 5. Snell optical path length through real 0.42 m basin column + UE5 above-water refraction mask!
            highp float opticalPath = clamp(waterDepthM / max(abs(viewDir.y), 0.18), 0.01, 2.5);
            highp float screenEdgeSafe = smoothstep(0.0, 0.048, vpUv.x) * smoothstep(1.0, 0.952, vpUv.x)
                * smoothstep(0.0, 0.055, vpUv.y) * smoothstep(1.0, 0.945, vpUv.y);

            highp float refrScale = mix(0.044, 0.014, smoothstep(1.5, 18.0, camDist))
                * mix(0.14, 1.0, smoothstep(0.02, 0.36, waterDepthM))
                * puddle
                * screenEdgeSafe;
            highp vec2 refrOff = slope * refrScale;
            highp float chromaAmt = (0.0007 + 0.0008 * rippleEnergy) * smoothstep(0.06, 0.30, waterDepthM) * puddle * screenEdgeSafe;
            highp vec2 chromaDir = normalize(slope + vec2(1e-4, 1e-4)) * chromaAmt;

            highp vec3 refrHdr;
            if (refrReady > 0.5) {
                highp vec3 dispHdr;
                dispHdr.r = texture(materialParams_refractionMap, uClampRtUv(vpUv + refrOff + chromaDir)).r;
                dispHdr.g = texture(materialParams_refractionMap, uClampRtUv(vpUv + refrOff)).g;
                dispHdr.b = texture(materialParams_refractionMap, uClampRtUv(vpUv + refrOff - chromaDir)).b;
                // Above-water / silhouette anti-bleed guard: reject dry-wall/pillar jumps across edge.
                highp float dispLuma = dot(dispHdr, vec3(0.2126, 0.7152, 0.0722));
                highp float jumpMask = 1.0 - smoothstep(0.06, 0.22, abs(dispLuma - dryLuma));
                highp float lipMask = smoothstep(0.015, 0.075, waterDepthM);
                highp float refrMask = jumpMask * lipMask * screenEdgeSafe;
                refrHdr = mix(dryFloorHdr, dispHdr, refrMask);
            } else {
                refrHdr = vec3(0.006, 0.013, 0.016);
            }

            // Beer-Lambert optical absorption driven directly by real Snell path length:
            //   0.02m lip -> nearly crystal-clear | 0.22m step -> olive-slate | 0.42m+ -> dark murky olive-teal
            highp float opticalDepth = opticalPath * 1.48;
            highp vec3 transmittance = exp(-vec3(1.95, 1.08, 0.92) * opticalDepth);
            highp vec3 shallowTint = vec3(0.024, 0.038, 0.030);
            highp vec3 deepTint = vec3(0.004, 0.012, 0.015);
            highp vec3 scatter = mix(shallowTint, deepTint, smoothstep(0.05, 0.40, waterDepthM));
            highp vec3 underWaterHdr = refrHdr * transmittance + scatter * (1.0 - transmittance);

            // 6. Flashlight beam geometry + turbid Mie volumetric backscatter + sharp refracted Voronoi caustics!
            highp vec3 fragFromEye = normalize(vec3(relXZ.x, -eyeAboveWater, relXZ.y));
            highp float spotCos = dot(fragFromEye, normalize(materialParams.flashlightDir.xyz));
            highp float flashCone = smoothstep(0.76, 0.96, spotCos) * flashOn * exp(-camDist * 0.075);

            // Subtle murky olive-teal volumetric scatter inside the water column (NO flat grey circle on top).
            highp float mieDepth = smoothstep(0.06, 0.40, waterDepthM) * (1.0 - exp(-opticalPath * 1.8));
            highp vec3 mieBackscatter = vec3(0.010, 0.018, 0.016) * flashCone * mieDepth * (0.6 + 0.4 * (1.0 - ndv));
            underWaterHdr += mieBackscatter;

            // Fine domain-warped Voronoi caustics (~2.5-2.6x freq), gated onto flashlight cone & shallow steps.
            highp vec2 causticWarp = vec2(
                uNoiseC2(wPos * 1.9 + vec2(t * 0.06, -t * 0.04)) - 0.5,
                uNoiseC2(wPos * 1.9 + vec2(-t * 0.05 + 4.3, t * 0.07 + 1.9)) - 0.5
            ) * 0.18;
            highp vec2 causticUv = wPos + causticWarp + slope * mix(0.16, 0.36, depth01);
            highp float caust1 = uCausticWeb(causticUv * 3.60 + vec2(t * 0.14, -t * 0.10));
            highp float caust2 = uCausticWeb(causticUv * 5.65 + vec2(-t * 0.12 + 3.7, t * 0.15 - 2.1));
            highp float causticPat = clamp(min(caust1, caust2) * 0.85 + max(caust1, caust2) * 0.32, 0.0, 1.0);
            causticPat = causticPat * causticPat * (0.42 + 0.58 * causticPat);
            // Peaks on submerged step nosings (0.03-0.24 m), fading smoothly via turbidity into the -1.00 m basin floor.
            highp float causticDepthMask = smoothstep(0.012, 0.045, waterDepthM) * mix(1.0, 0.18, smoothstep(0.20, 0.42, waterDepthM));
            highp float floorLuma = dot(refrHdr, vec3(0.2126, 0.7152, 0.0722));
            highp float causticLightMask = 0.008 + 0.30 * flashCone
                + 0.05 * clamp(floorLuma, 0.0, 0.20) * (0.20 + 0.80 * flashCone);
            highp vec3 causticColor = vec3(0.20, 0.27, 0.23)
                * causticPat
                * transmittance
                * causticDepthMask
                * causticLightMask
                * puddle;
            underWaterHdr += causticColor;

            // 7. Linear HDR planar reflection with distance-aware anisotropic 5-tap blur & corner vignette.
            highp float distortScale = mix(0.24, 0.11, smoothstep(2.0, 22.0, camDist)) * mix(0.35, 1.0, puddle) * lipCalm;
            highp vec2 reflBase = vec2(vpUv.x, 1.0 - vpUv.y) + slope * distortScale;
            highp float blurBase = mix(0.0010, 0.0044, smoothstep(1.5, 18.0, camDist));
            highp float blurAmp = blurBase * mix(0.70, 1.45, rippleEnergy);
            highp vec2 blurX = vec2(blurAmp * 0.36, 0.0);
            highp vec2 blurY = vec2(0.0, blurAmp * 1.42);
            highp vec3 reflHdr;
            if (reflReady > 0.5) {
                reflHdr =
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase)).rgb * 0.44 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase + blurY)).rgb * 0.19 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase - blurY)).rgb * 0.19 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase + blurX)).rgb * 0.09 +
                    texture(materialParams_reflectionMap, uClampRtUv(reflBase - blurX)).rgb * 0.09;
                highp float edgeSafe = smoothstep(0.0, 0.07, vpUv.x) * smoothstep(1.0, 0.93, vpUv.x)
                    * smoothstep(0.0, 0.09, vpUv.y);
                reflHdr *= mix(0.42, 1.0, edgeSafe);
            } else {
                reflHdr = vec3(0.012, 0.020, 0.024) * (0.45 + 0.55 * (1.0 - ndv));
            }

            // 8. Analytical GGX flashlight micro-glint (crisp moving liquid highlight, ZERO diffuse wash).
            highp float rough = clamp(mix(0.055, 0.135, rippleEnergy * 0.72 + (1.0 - calm) * 0.22), 0.055, 0.155);
            highp vec3 lightVec = normalize(vec3(-relXZ.x, eyeAboveWater, -relXZ.y));
            highp vec3 halfVec = normalize(lightVec + viewDir);
            highp float ndh = max(dot(worldN, halfVec), 0.0);
            highp float a = rough * rough;
            highp float a2 = a * a;
            highp float denom = ndh * ndh * (a2 - 1.0) + 1.0;
            highp float ggx = a2 / max(3.14159265 * denom * denom, 1e-4);
            highp float specGlint = min(ggx * fresnel * flashCone * 0.22, 1.15);
            highp vec3 flashSpec = vec3(0.95, 0.93, 0.86) * specGlint * puddle;

            // 9. Capillary meniscus / faint murky mineral ring at step lips & wall contact AO.
            highp float floorAo = smoothstep(0.006, 0.09, floorLuma);
            highp float lipMeniscus = smoothstep(0.0, 0.022, waterDepthM) * (1.0 - smoothstep(0.022, 0.075, waterDepthM));
            highp float scumNoise = uNoiseC2(worldXZ * 3.8 + vec2(7.1, 2.4));
            highp vec3 meniscusScum = vec3(0.040, 0.044, 0.036) * lipMeniscus * smoothstep(0.35, 0.85, scumNoise) * 0.35;
            highp float wallContactDark = wallMeniscusZone * (0.20 + 0.08 * clamp(lapWave, -1.0, 1.0));
            highp float meniscusDark = 1.0 - meniscus * 0.26 - lipMeniscus * 0.14 - wallContactDark;

            // Very faint dark-mineral eddy wisps hugging calm walls/corners (dWall < 0.22 m, zero milky foam).
            highp float edgeEddyMask = (1.0 - smoothstep(0.02, 0.22, dWall)) * wallValid
                * (0.35 + 0.65 * cornerFactor);
            highp float edgeEddyNoise = uNoiseC2(worldXZ * 9.5 + vec2(t * 0.12, -t * 0.09))
                * uNoiseC2(worldXZ * 17.0 + vec2(-t * 0.08 + 2.7, t * 0.11 + 6.3));
            highp vec3 edgeEddy = vec3(0.024, 0.032, 0.030)
                * edgeEddyMask
                * smoothstep(0.34, 0.82, edgeEddyNoise)
                * (0.12 + 0.88 * max(flashCone, rippleEnergy * 0.55));

            // Restrained dark petrol/graphite thin-film streaks near calm corners (~46% lower than 96458.jpg).
            highp float calmWallBias = smoothstep(0.84, 0.28, calm - 0.34);
            highp float slickMask = smoothstep(0.70, 0.92, uNoiseC2(worldXZ * 0.44 + vec2(11.2, 5.8)))
                * calmWallBias * smoothstep(0.10, 0.38, waterDepthM) * puddle;
            highp vec3 petrolTint = mix(
                vec3(0.14, 0.20, 0.22),
                vec3(0.28, 0.36, 0.34) * (0.65 + 0.35 * cos(6.28318 * (vec3(0.08, 0.38, 0.62) + (1.0 - ndv) * 1.1 + slope.x * 2.4))),
                0.55
            );

            // Soft organic floating dust/rust flecks (rotated dual-octave avoids grid-aligned squares).
            highp vec2 dustUv1 = worldXZ * 14.0 + vec2(t * 0.035, -t * 0.022);
            highp vec2 dustUv2 = vec2(worldXZ.x * 0.8 - worldXZ.y * 0.6, worldXZ.x * 0.6 + worldXZ.y * 0.8) * 19.5
                + vec2(-t * 0.028 + 3.1, t * 0.019 + 5.7);
            highp float dustField = uNoiseC2(dustUv1) * uNoiseC2(dustUv2);
            highp float dust = smoothstep(0.76, 0.94, dustField)
                * smoothstep(8.5, 1.5, camDist) * (0.08 + 0.92 * flashCone) * puddle;

            // Composite water surface using physical Fresnel energy conservation.
            highp float reflMix = clamp(fresnel * 1.06 + 0.12, 0.12, 0.85) * mix(0.66, 1.0, floorAo) * smoothstep(0.01, 0.08, waterDepthM);
            highp vec3 liquidHdr = mix(underWaterHdr, reflHdr * 0.90, reflMix) * meniscusDark;
            liquidHdr += flashSpec + meniscusScum + edgeEddy + petrolTint * slickMask * 0.013 + vec3(0.09, 0.085, 0.072) * dust * 0.04;

            // 3-zone seamless blend: dry concrete -> glistening damp darkened halo -> liquid puddle.
            highp vec3 dampHaloHdr = dryFloorHdr * mix(1.0, 0.58, dampRim)
                + reflHdr * (0.09 + 0.26 * fresnel) * dampRim;
            highp vec3 finalHdr = mix(dryFloorHdr, dampHaloHdr, dampRim);
            finalHdr = mix(finalHdr, liquidHdr, puddle);

            // Already-exposed linear HDR straight into main View's single Fog + ACES/Filmic ColorGrading pass.
            material.baseColor = vec4(max(finalHdr, vec3(0.0)), 1.0);
        }
    """.trimIndent()
}
