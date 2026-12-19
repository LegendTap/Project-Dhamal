# UNI 5v PROGRESS — PHASE 5A, PRE-5B VISUAL FIXES & PHASE 5A.5 (`Metro.glb`)

> **Phase Gate**: Do **not** begin Phase 5B until the user replies `PROCEED PHASE 5B`.  
> **Status**: `READY FOR PHASE 5B`

## Completed Milestones

### Pre-5B Visual Fixes (verified on JVM; visual confirmation required on phone)
- **See-through windows restored**: `WorldChunkManager.GLB_WINDOW_MASK_THRESHOLD = 0.78f` with `setPolygonOffset(0f, 0f)` on `Object_10` / `Object_11` (`tex 14`: `0.00%` `< 0.40`, `7.83%` `[0.40, 0.78)` glass, `83.29%` `>= 0.95` solid walls).
- **Invisible cave-loop wrap**: `WRAP_DISTANCE_M = 60.0` (`5 × 12.0 m` cave structure period), monotonic forward-only (`Δz <= 0`), repeating 12 m cave sleeve (`StationGeometryBuilder.buildTransitCaveSleeve`) hides station/platform & MetroKit props during `CRUISE`, `STAGING`, and early `ARRIVING` (`ARRIVE_REVEAL_PROGRESS = 0.86f`).

### Phase 5A.5 — `Metro.glb` Audit, `MetroKit`, Wrap Hitch Fix & Readiness
1. **Read-only Audit**: `docs/METRO_GLB_AUDIT.md` — `app/src/main/assets/models/Metro.glb` (`4,196,504` B, SHA-256 `2d81135fc1b26aeee5ccb96087df1e01d68ce764027fb834fb2376a7b3b28072`, glTF `2.0`, `79` nodes / `79` meshes / `139` prims / `17,342` tris / `25,956` verts / `26` materials / `26` embedded textures ≈ `17.45 MiB` decoded RGBA8+mips, `25` negative-scale shell nodes skipped, `KHR_materials_transmission` flagged unverified at runtime).
2. **Allowlist & Portability Gate**: Added `ACTIVE` entry for `models/Metro.glb` (`budgetBytes`/`sizeBudgetBytes = 6,000,000`) to `app/src/main/assets/ASSET_ALLOWLIST.json`; extended `AssetAllowlistTest.kt` to validate optional `purpose`/`sizeBudgetBytes`/`filamentNotes` and `PortabilityGateTest.kt` to forbid `Metro.glb`, `MetroAssetCache`, `MetroKit`, and `world.render` inside pure-Kotlin packages.
3. **Render-Layer `MetroAssetCache` & `MetroKit`** (`app/src/main/java/com/example/world/render/`):
   - `MetroAssetCache.kt`: direct `ByteBuffer` raw-byte cache verifying `4,196,504` B + SHA-256 (`SHA=12ms`), severe background `onTrimMemory` eviction wired in `MainActivity.kt`, no `FilamentAsset` caching across Engine recreate.
   - `MetroKit.kt`: maps the `7` `USE NOW` nodes (`Chair`, `trash_can`, `ticket_machine`, `Vending_machine`, `automatic_ticket_gate`+`automatic_ticket_gate_D`, `light`, `metro_map`) = `1,466` tris (`8.45%` of GLB), consumes existing `EnvironmentalPass` placements, enforces budgets (`LOW=4`, `MEDIUM=8`, `HIGH=12`), omits heavy `trash_can`/`Vending_machine` at `LOW`, never overlaps train swept volume or east portal opening.
   - `MetroKitRenderer.kt`: single `AssetLoader.createInstancedAsset` parse per `Engine` lifetime with fixed `POOL_SIZE = 12` shared-resource pool; only `USE NOW` entities are attached to the `Scene`.
   - `RenderTransforms.kt`: extracted matrix helpers keeping `WorldChunkManager.kt` at **`882` lines** (`< 900`).
4. **Wrap Hitch Elimination**:
   - Added `TransitController.shouldPrepareStaging()` so destination staging begins during `DEPARTING`/`CRUISE` (1 chunk op/frame: build → validate → `WorldChunkStreamer.beginStagedSwap()` / `drainOnePendingEviction()` / `installOneStagedChunk()` / `finalizeStagedSwap()`).
   - Added zero-allocation `TransitWrapTelemetry.kt` displayed strictly in `POS DBG` (`hudShowDebugCoords = false` default).
   - Verified in `Phase5A5ReadinessTest`: `WRAP #1 16.0/16.0/16.0ms ops=0` (wrap frame performs zero chunk builds/installs/destroys; real device frame-time still requires phone measurement).
5. **Phase 5B Readiness**:
   - **`BUS_IND_VENT` resolved**: added as 12th bus in `InfrastructureGraph.defaultBuses()` fed by `BUS_IND_GEN` with `BRK_IND_VENT` and `LIGHT_VENT_SHAFT`. Soft-lock audit: `120` scenarios, `0` failures; `VL_VENT_STAIRS` `emergencyOperable=true`.
   - **Cave east wall gap sealed & tested**: explicit `cave_east_wall_n` (`-1.26..-0.60, -76..-36`), `cave_east_wall_s` (`-1.26..-0.60, 36..76`), `cave_west_wall`, `cave_north_end`, `cave_south_end` colliders added to `StationGeometryBuilder.kt`; `Phase5A5ReadinessTest` confirms docked gap `0.515 m < 0.68 m` capsule diameter and sealed overlaps with `station_north_w`/`station_south`.
   - **`WorldChunkManager.kt` line count**: `882` lines.
   - **JVM Timings**: `blueprintInitMs=64.96`, `layout100ChunksMs=93.94`, `sweep20480ChunksMs=2.28` (`5` tiers × `64×64`).
   - **Tests**: `74/74` passing across `22` classes (`0` failures, `0` errors); `tools/validate_atlas.py` `VALIDATION_ERRORS=0`.
   - **APK (`app-debug.apk`)**: `98,038,658` B (`93.50 MiB` on disk); uncompressed contents: `native_libs` `58.58 MiB`, `dex` `54.89 MiB`, `assets/models` `22.96 MiB` (`subway_car.glb` + `Metro.glb`), `res` `0.71 MiB`, `other` `0.48 MiB`.
   - **Protected SHA-256 Check**: `9/9` OK (`PROTECTED_MISMATCHES=0`).

## `Metro.glb` Parts Feeding Phase 5B (`USE LATER`)
- **`Poster_01`..`Poster_08`** (`71..78`, `mat[25] Posters`): regional signage & storytelling decals in station concourses / chambers (`2.13 MiB` GPU sheet — recommend offline resize/KTX2 first).
- **`Door_A` / `Door_A_01`** (`55, 67`, `mat[22] Door_01`): maintenance/service doorway props (account for hinge-edge pivot `ctr.x = +0.57 m`).
- **`Column`** (`48`, `mat[3,5]`): concourse structural pillar (negative scale — apply scale/fix winding offline before enabling).
