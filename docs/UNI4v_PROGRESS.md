# UNI 4v Progress Ledger

> Updated at each sub-gate so any continuation resumes cleanly.

## Baseline Protection
- Protected SHA-256 hashes verified byte-for-byte match at start:
  - `subway_car.glb`: `1379dff304236bbb73691238414e76e742a566ca61f94cd29fabc142d14d15d1`
  - `GoldenMasterBaselineTest.kt`: `adb91f828f0f179d2be3f47f85a86a562ee0ab0eaab6156925219cab363ca63a`
  - `SectorMapOverlay.kt`: `040ad9ed229487c8ddc3e49079dd680312ea5bdf5e4ee3ae70d5de842143cd1e`
  - `strings.xml`: `f6c6bc33ea7b847c2082b2053a2f4b12dd2932d1bc464a44b62bcf11360c93cd`
  - `GameplaySystemsTest.kt`: `8b9ad14dc086f7dd25974cdf7478baa8d9acb990e7ea937458e3163746f645d2`
  - `StalkerEntity.kt`: `7ac614cb699d90b8a71fc3e395495678caa3df8e1702bc382f655d3c3eee3dcd`
  - `StalkerRenderer.kt`: `57edacd97e5585091f863c96484d1ca9d05a2e4a7994da093bec2f0dfb18d863`
  - `app/build.gradle.kts`: `d48bcc9fc76fb57787c76fcfd625200c89f5c6399bced0ded744a6222dd45a55`
- Baseline snapshots copied to `build/uni4v_baseline/` for `SaveGameRepository.kt`, `GameSessionManager.kt`, `MainActivity.kt`, `FirstPersonController.kt`, `ChunkLayoutGenerator.kt`, `WorldChunkManager.kt`.

## Sub-Gate Status
| Sub-Gate | Status | Notes |
|---|---|---|
| 0.1 Inspect & Parity Oracle | DONE | `tools/export_atlas_parity.py` generated `app/src/test/resources/atlas_parity.json`; `REGION_ROW_MAJOR_SHA256=071339bb24c67a9ef88572e46fb9aa306c6bd99d0b92452671dd2c488acfce7d`; `validate_atlas.py` PASS (0 errors) |
| 2.1 FixedQ16, Geology, Regions, Strata | DONE | `world/blueprint/{FixedQ16,GeologyCatalog,RegionCatalog,StratumSystem}.kt` |
| 2.2 Landmarks, RouteGraph, ReservationRaster, WorldBlueprint | DONE | `BLUEPRINT_FINGERPRINT_SHA256=47ea79e470b3e3f5475056ffa27c748440d303624f2c9fe5594ab516b924ec02`; `RASTER_BYTES=2,621,440` |
| 2.3 WorldStateStore, SaveGameRepository facade, NetworkDeltaProtocol | DONE | Atomic CRC32 binary store (`world_state_v1.punk`) + sparse fog + delta protocol |
| 2.4 InfrastructureGraph, WorldQueryService, SpatialDeceptionHook | DONE | Fixed-point 11-bus power solver + vertical soft-lock audit + query/deception hooks |
| Phase 2 Gate | DONE | `./gradlew :app:testDebugUnitTest`, `./gradlew assembleDebug`, `validate_atlas.py` (`VALIDATION_ERRORS=0`) |
| Phase 3 (4A-4E) Decomposition, AssetCache, Streamer, Transit, WorldChunkManager | DONE | 4A split (`ChunkTopologyModels`, `CanonicalEdgeResolver`, `EnvironmentalPass`), 4B `SubwayCarAssetCache`, 4C `StreamingPlanner`+`WorldChunkStreamer`, 4D `TransitController`, 4E `ColliderSnapshotCache`+`StationGeometryBuilder`+`WorldChunkManager` facade (863 lines, down from 1,130), minimal `MainActivity.kt` diff (104 changed lines), `GameSessionManager.kt` & `FirstPersonController.kt` byte-identical |
| Phase 3 Gate | DONE | `61/61` unit tests PASS (`0` failures, `0` errors), `assembleDebug` PASS (`94,620,746 B`), `8/8` protected SHA-256 unchanged, `validate_atlas.py` PASS (`VALIDATION_ERRORS=0`) |

## Atlas Reconciliation (Prompt vs Docs/Validator)
- Regions: `CENTRAL_METRO_CORE=6`, `INDUSTRIAL_NETWORK=895`, `FLOODED_INFRASTRUCTURE=865`, `DEEP_BUNKER=790`, `BURIED_CITY=770`, `ABANDONED_METRO=770` — Sum `4096`, `0` gaps, `0` overlaps (MATCH)
- Landmarks: `21` (`9 TIER_1_HERO`, `12 TIER_2_MAJOR`) (MATCH)
- Geology volumes: `8` (MATCH)
- Railway graph: `V=38`, horiz `E=39, P=6, mu=7`, multi-tier `E=45, P=1, mu=8`, `39.087 km`, `METRO_MAIN=12.864 km`, max grade `3.90%`, `6` major stations (`>=48 m`), `7` vertical links (`6` active, `1` collapsed), `4` barriers (MATCH)
- Tarjan full-graph bridges: `19` total including `4` active vertical bridges (`VL_CITADEL_RAMPS`, `VL_FAULT_DROP`, `VL_SPIRE_HOIST`, `VL_VENT_STAIRS`); `VL_RESERVOIR_STAIRS` & `VL_BUNKER_LIFT` sit in cycle via `R_REST_SIPHON`.
- West track-pit strip: `6.475 m` (`x in [-12.500, -6.025]`); West underpass clearance: `5.22 m` (MATCH)

## Next Step
PROCEED TO UNI 5v (on-device profiling & geometry expansion).
