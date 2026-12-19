# UNI 5v PROGRESS — PHASE 5A, 5A.5, `test_modular.glb` PREVIEW & PHASE 5B

> **Status**: `PHASE 5B IN PROGRESS` (`test_modular.glb` isolated to `POS DBG` debug preview — NOT used in normal gameplay)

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

## `test_modular.glb` Debug Preview & Phase 5B Progress
- **`test_modular.glb` Audit**: `docs/TEST_MODULAR_AUDIT.md` (`1,086,368` B, SHA-256 `0fb5ef51ca033864b8a7d44c3b136bff2f908a2eb1511c7705f0e58403fb1876`, `5` nodes / `5` meshes / `164` tris, `12× 1024×1024` JPEG = `1.02 MiB` disk / **`~64 MiB` decoded GPU + mips**). `KHR_materials_specular` used (`SueloVias`, `Techos_Modulares`, supported); `KHR_materials_emissive_strength` declared but unused (supported).
- **Allowlist & CC-BY-4.0 Credits**: Registered `models/test_modular.glb` as `ACTIVE` in `ASSET_ALLOWLIST.json` (total `ACTIVE` = `25,161,528` B `<= 36,000,000` B); added `AssetCredits` + `CreditsModal` accessible from Settings (`CREDITS`).
- **Debug-Only Preview (NOT in normal gameplay)**: `TestModularAssetCache.kt`, `TestModularLayout.kt` (pivot recentering + `+90°` Y rotation putting `5.0 m` repeat axis on `Z`, `3` tiles end-to-end), and lazy-loading `TestModularPreviewRenderer.kt` gated strictly behind `POS DBG` with `1.0x`, `1.0667x`, `0.8x` scale selector and `OK/FAILED` + load time + memory + tri readout.
- **Phase 5B Started (Safe Slice)**:
  - **`POSTER_SIGN`** (`Poster_01`, `20` tris, `allowedLowQuality = false`) and **`SERVICE_DOOR`** (`Door_A`, `48` tris, hinge-edge pivot `+0.57 m`, `allowedLowQuality = false`) promoted in `MetroKit.kt` for `MEDIUM`/`HIGH` concourses & chambers.
  - **`Column`** (`48`) remains skipped until winding/negative scale is fixed offline.
  - **Next Phase 5B**: Wait for user's chosen scale (`1.0` / `1.0667` / `0.8`) and texture-resize decision (`512 px` recommended to drop `64 MiB` → `~16 MiB` GPU RAM) before promoting modular architectural pieces into gameplay regions/landmarks.
