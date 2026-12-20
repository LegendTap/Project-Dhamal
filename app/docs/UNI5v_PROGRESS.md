# UNI 5v PROGRESS — PROJECT: UNKNOWN

## Status

| Phase | Status | Gate Summary |
|---|---|---|
| Phase 0 — Train & Wall Fix | DONE (device QA pending) | East cave wall/piers/portal columns shifted outward (`>= 0.50 m` clearance at peak sway); monotonic forward-only `60.0 m` (`5 × 12.0 m`) period-locked cave-loop wrap with repeating scrolling cave sleeve hiding station during `CRUISE`/`STAGING`/wrap; `Object_10`/`Object_11` restored to `maskThreshold=0.78f` + polygon offset `(0,0)` so windows stay see-through; swept AABB overlap check; POS DBG-only clearance readout |
| Phase 5A — Foundation & Asset Governance | DONE | `ASSET_ALLOWLIST.json` + `AssetAllowlistTest`; `PortabilityGateTest` asset-isolation locks; `docs/ASSET_PIPELINE.md`; `SubwayCarAssetCache` deprecation fix + SHA-256 timing; `SubwayCarAssetCacheTest` (Robolectric); expanded `InfrastructureGraphTest` |
| Pre-5B Corrective Pass | DONE (device QA pending) | Destination-specific vertical connection resolution (`TransitController.kt` + `VerticalRouteIntegrityTest.kt`); graph-backed soft-lock audit separating `POWERED_PASS`/`EMERGENCY_PASS`/`PHYSICAL_ACCESS_PASS`/`SOFTLOCK_PASS` (`InfrastructureGraph.kt`, 174 scenarios, 0 failures); single-source `StationGeometryLayout.kt` + `StationGeometryAuditTest.kt`; authoritative `TrainPose` wrap continuity & diagnostics (`TransitWrapTelemetry.kt`, `FirstPersonController.kt`, `WorldChunkManager.kt`, `MainActivity.kt`, `TransitWrapContinuityTest.kt`) |
| Phase 5B — Next | PENDING | Waiting for user authorization after corrective pass review |

## Verified Baseline & Gate Output

- **Unit Tests (`--rerun-tasks --no-daemon`)**: `TEST_CLASSES=26 TESTS=112 FAILURES=0 ERRORS=0 SKIPPED=0` (`BUILD SUCCESSFUL in 1m 12s`, 33/33 tasks executed)
- **Debug APK (`:app:assembleDebug --no-daemon`)**: `app/build/outputs/apk/debug/app-debug.apk` (`95,738,422` B, `BUILD SUCCESSFUL in 20s`)
- **Atlas Validator**: `python3 tools/validate_atlas.py` -> `VALIDATION_ERRORS=0`, `STATUS=PASS`
- **Landmark AABB Min Gap**: `230.8 m` between `SUNKEN_WATER_CONTROL` and `SUBMERGED_FREIGHT_PORT` (21/21 landmarks parsed)
- **File Sizes**: `WorldChunkManager.kt` = `882` lines (`<= 900`), `ChunkLayoutGenerator.kt` = `766` lines (unchanged)
- **Infra Audit**: `total=174 POWERED_PASS=153 EMERGENCY_PASS=174 PHYSICAL_ACCESS_PASS=174 SOFTLOCK_PASS=174 FAILURES=0`
- **Cache Test**: `GLB=18MB L=2 R=1 T=1 F=0 SHA=58ms`
- **Runtime Mode**: `BLUEPRINT` (`ChunkLayoutGenerator.generateChunkLayout(coord, worldSeed, worldBlueprint, currentTier)`, `eagerRasterAllTiers = false`)

## Protected SHA-256 Verification (All Byte-Identical)

- `app/src/main/assets/models/subway_car.glb`: `1379dff304236bbb73691238414e76e742a566ca61f94cd29fabc142d14d15d1`
- `app/src/test/java/com/example/GoldenMasterBaselineTest.kt`: `adb91f828f0f179d2be3f47f85a86a562ee0ab0eaab6156925219cab363ca63a`
- `app/src/main/res/values/strings.xml`: `f6c6bc33ea7b847c2082b2053a2f4b12dd2932d1bc464a44b62bcf11360c93cd`
- `app/src/test/java/com/example/GameplaySystemsTest.kt`: `8b9ad14dc086f7dd25974cdf7478baa8d9acb990e7ea937458e3163746f645d2`
- `app/src/main/java/com/example/game/StalkerEntity.kt`: `7ac614cb699d90b8a71fc3e395495678caa3df8e1702bc382f655d3c3eee3dcd`
- `app/src/main/java/com/example/game/StalkerRenderer.kt`: `57edacd97e5585091f863c96484d1ca9d05a2e4a7994da093bec2f0dfb18d863`
- `app/build.gradle.kts`: `d48bcc9fc76fb57787c76fcfd625200c89f5c6399bced0ded744a6222dd45a55`
- `app/src/main/java/com/example/game/SectorMapOverlay.kt`: `040ad9ed229487c8ddc3e49079dd680312ea5bdf5e4ee3ae70d5de842143cd1e`

## 6-Bridge Vertical Soft-Lock Audit (`108` Scenarios, `0` Failures)

| Vertical Link | Power Bus | Full Bridge | No-Restricted Bridge | Manual Bypass | Emergency Operable | Passed |
|---|---|---|---|---|---|---|
| `VL_SPIRE_HOIST` | `BUS_SPIRE_SPINE` | `true` | `true` | `true` | `true` | `true` |
| `VL_RESERVOIR_STAIRS` | `BUS_FLOOD_NORTH` | `false` | `true` | `true` | `true` | `true` |
| `VL_BUNKER_LIFT` | `BUS_BUNKER_MAIN` | `false` | `true` | `true` | `true` | `true` |
| `VL_VENT_STAIRS` | `BUS_IND_VENT` | `true` | `true` | `true` | `false` (unmodeled bus!) | `true` |
| `VL_FAULT_DROP` | `BUS_BUNKER_RIFT` | `true` | `true` | `true` | `true` | `true` |
| `VL_CITADEL_RAMPS` | `BUS_CITY_CORE` | `true` | `true` | `true` | `true` | `true` |

## Open Notes / Device QA Required

1. Visually verify on a physical device: (a) train east side clearance through the widened North/South track cave mouth, (b) non-reversing forward-only cave-loop transit wrap, (c) softened window cutout edges on `SubwayCar_Internal_2` (`Object_10`/`Object_11`).
2. `BUS_IND_VENT` is referenced by `StratumSystem.kt`, `LandmarkCatalog.kt`, and `RouteGraph.kt` but is not in `InfrastructureGraph.defaultBuses()` (11 buses). Add or alias in Phase 5B so `VL_VENT_STAIRS` reports accurate power state.
3. No emulator/ADB in this environment; JVM/unit tests and APK build pass, physical FPS/visuals remain unverified.
